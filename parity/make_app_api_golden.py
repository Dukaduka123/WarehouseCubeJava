"""Reference sessions for the API layer and the job runner.

Run with the original application's interpreter, its ``src`` on the path and a fresh data folder:

    WAREHOUSECUBE_DATA_DIR=<empty temporary folder> PYTHONPATH=../WarehouseCubeApp/src \
        ../WarehouseCubeApp/.venv/Scripts/python.exe parity/make_app_api_golden.py [session ...]

Writes ``src/test/resources/golden/app/<session>.json.gz``. A session is a list of steps, replayed
in order against one ``Api`` object:

``call``    ``method``, ``params`` (or ``raw``: the text sent instead of an object) and the complete
            ``answer``. ``dialogs`` lists what the window's file dialogs were asked and what they
            answered (desktop sessions). ``file`` describes the file a call saved.
``wait``    ``job_id``: ``job_status`` is asked until the job no longer runs; ``answer`` is the final
            status. Every status seen while it runs has the shape of ``RUNNING`` below (how many
            there are and what they say depends on the clock and is not recorded).
``write``   a file the session needs (``path`` under the work folder, ``b64``).
``jobs``    the job runner without the API: ``request``, what ``prepare`` gives and, when asked,
            every event of ``run`` and its result.

Every session has its own work folder (written ``<WORK>`` in the file; exported files go to
``<WORK>\\out``) and its own data folder ``<WORK>\\data``. A parameter ``{"$file_b64": path}``
stands for the base64 text of that file at the moment of the call.

What differs from run to run and is therefore not compared literally by the replay: random
identifiers (lines, plans, jobs, imports, consolidations, saved trucks) are matched one to one as
they first appear; time stamps and run times are skipped (also the seconds named in the sentence about
a search). Sessions marked ``random_ids`` get the
identifiers of their freight from an import, so fingerprints that cover them are matched the same
way; in every other session fingerprints must be equal.

Searches: every optimization gets a time limit far above what it needs (600 s, 1500 s for Maximum
Cube) and the script refuses a plan whose search was cut short (``variants_run`` below
``variants_total``, freight left for the reason ``time``, a run time above 40 % of the limit).
"""

from __future__ import annotations

import base64
import copy
import gzip
import json
import os
import re
import shutil
import sys
import tempfile
import time
import traceback
from datetime import datetime
from pathlib import Path

ORIGINAL = Path(__file__).resolve().parents[2] / "WarehouseCubeApp"
sys.path.insert(0, str(ORIGINAL / "tests"))
sys.path.insert(0, str(Path(__file__).resolve().parent))

import manifests as M  # noqa: E402
import pallet_scenarios as S  # noqa: E402
import pdf_describe  # noqa: E402
import xlsx_describe  # noqa: E402
from wcapp import exports, importer, jobs  # noqa: E402
from wcapp import planner as P  # noqa: E402
from wcapp.api import Api  # noqa: E402

OUT = Path(__file__).resolve().parents[1] / "src" / "test" / "resources" / "golden" / "app"
NAN, INF = float("nan"), float("inf")
RUNNING = {"ok": "bool", "job_id": "str", "state": "str", "progress": "float", "stage": "str", "elapsed_s": "float",
           "best": "dict or null", "error": "null", "result": "null"}
BEST = {"truck": "int", "cube_utilization": "float", "loaded_units": "int", "total_units": "int"}
LONG = {"time_limit_s": 600}
COUNTS = {"calls": 0, "sessions": 0, "jobs": 0}


class _Clock:
    """The time printed on reports stands still (2026-01-31 09:05), as in the reports' own reference files."""

    @staticmethod
    def now(tz=None):
        return datetime(2026, 1, 31, 9, 5, 7)


def kind_of(v) -> str:
    return {bool: "bool", int: "int", float: "float", str: "str", dict: "dict", list: "list", type(None): "null"}[type(v)]


def check_running(st: dict) -> None:
    assert list(st) == list(RUNNING), st
    assert st["ok"] is True and st["state"] == "running" and st["error"] is None and st["result"] is None, st
    assert isinstance(st["progress"], float) and 0.0 <= st["progress"] <= 1.0, st
    assert isinstance(st["elapsed_s"], float) and isinstance(st["stage"], str), st
    if st["best"] is not None:
        assert {k: kind_of(v) for k, v in st["best"].items()} == BEST, st["best"]


def check_search(plan: dict) -> None:
    """Refuse a plan the clock had a hand in."""
    s = plan["summary"]
    limit = plan["settings"]["time_limit_s"]
    assert limit is not None and limit >= 600, "give every optimization a long time limit"
    assert s["variants_run"] == s["variants_total"], s
    assert not any(u["reason"] == "time" for u in plan["unplaced"]), "freight left for the reason time"
    assert "not reached in time" not in s["result_statement"]
    assert s["runtime_s"] < 0.4 * limit * (0.06 if plan["settings"]["mode"] == "max_cube" else 1.0), s["runtime_s"]


class Window:
    """A window whose file dialogs answer what the session scripted."""

    def __init__(self, session):
        self.session = session
        self.answers: list = []

    def create_file_dialog(self, code, save_filename="", file_types=()):
        import webview
        kind = "SAVE" if code == webview.FileDialog.SAVE else "OPEN" if code == webview.FileDialog.OPEN else str(code)
        answer = self.answers.pop(0)
        real = None if answer is None else self.session.real(answer)
        self.session.dialogs.append({"kind": kind, "filename": save_filename, "types": list(file_types), "returns": answer})
        return real


class Session:
    def __init__(self, name: str, *, desktop: bool = False, out: bool = True, random_ids: bool = False):
        self.name = name
        self.work = Path(tempfile.mkdtemp(prefix="wcgold-")).resolve()
        os.environ["WAREHOUSECUBE_DATA_DIR"] = str(self.work / "data")
        self.api = Api(desktop=desktop, output_dir=str(self.work / "out") if out else None)
        self.window = None
        if desktop:
            self.window = Window(self)
            self.api.window = self.window
        self.dialogs: list = []
        self.steps: list = []
        self.doc = {"name": name, "desktop": desktop, "output": out, "random_ids": random_ids, "steps": self.steps}
        print(f"session {name}", flush=True)

    # ---- paths
    def real(self, text: str) -> str:
        return text.replace("<WORK>", str(self.work))

    def _resolve(self, v):
        if isinstance(v, dict):
            if set(v) == {"$file_b64"}:
                return base64.b64encode(Path(self.real(v["$file_b64"])).read_bytes()).decode()
            return {k: self._resolve(x) for k, x in v.items()}
        if isinstance(v, list):
            return [self._resolve(x) for x in v]
        if isinstance(v, str):
            return self.real(v)
        return v

    def _neutral(self, value):
        text = json.dumps(value)
        text = text.replace(json.dumps(str(self.work))[1:-1], "<WORK>")
        assert str(self.work).replace("\\", "/") not in text and self.work.name not in text, "a path was left in"
        return json.loads(text)

    # ---- steps
    def dialog(self, *answers) -> None:
        """What the next file dialogs answer: a path, or None when the user closes the dialog."""
        self.window.answers.extend(answers)

    def _answer(self, method: str, sent, step: dict) -> dict:
        self.dialogs = []
        answer = json.loads(self.api.call(method, sent))
        COUNTS["calls"] += 1
        step["answer"] = self._neutral(answer)
        if self.dialogs:
            step["dialogs"] = self.dialogs
        if isinstance(answer, dict) and answer.get("saved"):
            step["file"] = self._neutral(describe_file(Path(answer["saved"])))
        self.steps.append(step)
        return answer

    def call(self, method: str, **params) -> dict:
        return self._answer(method, json.dumps(self._resolve(params)),
                            {"op": "call", "method": method, "params": self._neutral(params)})

    def call_params(self, method: str, params) -> dict:
        """A call whose parameters are not an object, or have keys that are no names."""
        return self._answer(method, json.dumps(self._resolve(params)), {"op": "call", "method": method, "params": params})

    def raw(self, method, text) -> dict:
        return self._answer(method, text, {"op": "call", "method": method, "raw": text})

    def wait(self, job_id: str, timeout: float = 900) -> dict:
        end = time.time() + timeout
        seen = 0
        while True:
            st = json.loads(self.api.call("job_status", json.dumps({"job_id": job_id})))
            if st.get("state") != "running":
                break
            check_running(st)
            seen += 1
            assert time.time() < end, "the job did not finish"
            time.sleep(0.05)
        COUNTS["calls"] += 1
        COUNTS["jobs"] += 1
        for plan in (st.get("result") or {}).get("plans") or []:
            check_search(plan)
        self.steps.append({"op": "wait", "job_id": job_id, "running": RUNNING, "best": BEST, "answer": self._neutral(st)})
        return st

    def optimize(self, **params) -> dict:
        """Start an optimization and wait for it; the result."""
        started = self.call("optimize_start", **params)
        assert started["ok"], started
        st = self.wait(started["job_id"])
        assert st["state"] == "done", st
        return st["result"]

    def write(self, rel: str, data: bytes) -> str:
        path = self.work / rel
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(data)
        self.steps.append({"op": "write", "path": "<WORK>\\" + rel.replace("/", "\\"), "b64": base64.b64encode(data).decode()})
        return "<WORK>\\" + rel.replace("/", "\\")

    def close(self) -> None:
        self.api.shutdown()
        OUT.mkdir(parents=True, exist_ok=True)
        text = json.dumps(self.doc, separators=(",", ":"))
        with gzip.GzipFile(OUT / f"{self.name}.json.gz", "wb", mtime=0) as f:
            f.write(text.encode("utf-8"))
        COUNTS["sessions"] += 1
        print(f"  {len(self.steps)} steps, {len(text) / 1e6:.2f} MB", flush=True)
        shutil.rmtree(self.work, ignore_errors=True)


def describe_file(path: Path) -> dict:
    data = path.read_bytes()
    ext = path.suffix.lower()
    if ext == ".warehousecube" or data[:10] == b'{"format":':
        return {"kind": "json", "doc": json.loads(data.decode("utf-8")), "ascii": all(b < 128 for b in data)}
    if ext == ".csv":
        return {"kind": "text", "b64": base64.b64encode(data).decode()}
    if ext == ".xlsx":
        return {"kind": "xlsx", "doc": xlsx_describe.describe(data)}
    if ext == ".pdf":
        d = pdf_describe.describe(data)
        return {"kind": "pdf", "page_count": d["page_count"],
                "pages": [{"size": p["size"], "images": len(p["images"]) if isinstance(p["images"], list) else p["images"]}
                          for p in d["pages"]],
                "b64": base64.b64encode(data).decode()}
    return {"kind": "bytes", "b64": base64.b64encode(data).decode()}


def b64(data: bytes) -> str:
    return base64.b64encode(data).decode()


def small() -> list[dict]:
    """Four kinds of freight, 44 units: enough for every rule, small enough to finish at once."""
    return [M.line("CTN", 60.0, 40.0, 40.0, 24, 11.0), M.line("TALL", 50.0, 50.0, 120.0, 6, 40.0, rotation="upright"),
            M.line("PAL", 121.92, 101.6, 110.0, 4, 350.0, freight_type="pallet", rotation="upright", max_stack=2,
                   max_load_kg=400.0),
            M.line("FLAT", 100.0, 80.0, 20.0, 10, 18.0, stackable=False)]


PNG = b"\x89PNG\r\n\x1a\n" + b"0" * 20


# ------------------------------------------------------------------------------ sessions
def s_basics() -> None:
    s = Session("basics")
    boot = s.call("bootstrap")
    assert boot["ok"]
    s.call("no_such_method")
    s.call("")
    s.call("m_bootstrap")
    s.call("call")
    s.call("_save")
    for text in ("{not json", "", "   ", "\n\t ", "[1, 2]", "5", '"text"', "null", "true", '{"a": NaN}', "{}", '{"dirty": 1} trailing',
                 "\ufeff{}"):
        s.raw("set_dirty", text)
    s.raw("bootstrap", "[]")
    s.raw("check_truck", '{"truck": {"length_cm": 1e999}}')
    for value in (True, False, 1, 0, "yes", "", None, [], [0], {}):
        s.call("set_dirty", dirty=value)
    s.call("set_dirty")

    # ---- preferences
    s.call("set_prefs", prefs={"theme": "dark"})
    s.call("set_prefs", prefs={"units": {"length": "cm"}})
    s.call("set_prefs", prefs={"units": {"weight": "kg", "length": "furlong"}, "viewer": {"labels": True}, "other": 1})
    s.call("set_prefs", prefs={"viewer": {"grid": False}, "theme": "neon"})
    s.call("set_prefs", prefs={"units": "metric"})
    s.call("set_prefs", prefs={"viewer": [1, 2]})
    s.call("set_prefs", prefs={})
    s.call("set_prefs")
    for bad in ([1], "dark", 5, True, [["theme", "dark"]]):
        s.call("set_prefs", prefs=bad)
    s.call("set_prefs", prefs={"theme": "light", "units": {"length": "in", "weight": "lb"}, "viewer": {}})
    s.call("bootstrap")

    # ---- saved trucks
    truck = boot["presets"][0]["truck"]
    first = s.call("save_custom_truck", label="  Yard trailer  ", truck=truck)
    key = first["custom_trucks"][0]["key"]
    s.call("save_custom_truck", label="Yard trailer 2", truck={**truck, "length_cm": 1200}, key=key)
    s.call("save_custom_truck", label="Second", truck=M.truck("pup_28"), key="mine")
    s.call("save_custom_truck", label="Third", truck=M.truck("box_26"), key=7)
    s.call("save_custom_truck", label="x" * 120, truck=M.truck("box_26"), key="long")
    s.call("save_custom_truck", label="", truck=truck)
    s.call("save_custom_truck", label="   ", truck=truck)
    s.call("save_custom_truck", truck=truck)
    s.call("save_custom_truck", label="No truck")
    s.call("save_custom_truck", label="Bad truck", truck={**truck, "length_cm": -4})
    s.call("save_custom_truck", label="Bad truck", truck={**truck, "width_cm": "wide"})
    s.call("save_custom_truck", label=5, truck=truck)
    s.call("save_custom_truck", label=["a"], truck=truck)
    s.call("save_custom_truck", label=0, truck=truck)
    s.call("save_custom_truck", label="List truck", truck=[1, 2])
    s.call("save_custom_truck", label="Text truck", truck="trailer")
    s.call("save_custom_truck", label="", truck=[1, 2])
    s.call("bootstrap")
    s.call("delete_custom_truck", key="mine")
    s.call("delete_custom_truck", key="nothing")
    s.call("delete_custom_truck", key=7)
    s.call("delete_custom_truck")
    s.call("delete_custom_truck", key=key)

    # ---- one truck
    s.call("check_truck", truck=truck)
    s.call("check_truck", truck=M.truck())
    s.call("check_truck", truck=M.truck("box_26", clearance_top_cm=20, clearance_rear_cm=30))
    s.call("check_truck", truck={})
    s.call("check_truck")
    s.call("check_truck", truck=None)
    s.call("check_truck", truck={**M.truck(), "length_cm": 0})
    s.call("check_truck", truck={**M.truck(), "length_cm": "long", "width_cm": None, "door_width_cm": 900})
    s.call("check_truck", truck={**M.truck(), "length_cm": "1600.2", "axle_count": "3", "max_payload_kg": ""})
    s.call("check_truck", truck={**M.truck(), "structures": [{"name": "Wheel well", "kind": "wheel_well", "x_cm": 300, "y_cm": 0,
                                                              "z_cm": 0, "length_cm": 120, "width_cm": 30, "height_cm": 25}]})
    s.call("check_truck", truck={**M.truck(), "structures": [{"name": "Odd", "kind": "trapdoor"}]})
    s.call("check_truck", truck={**M.truck(), "structures": "none"})
    s.call("check_truck", truck={**M.truck(), "structures": [5]})
    for bad in ([1, 2], "trailer", 5, True, [["length_cm", 5]]):
        s.call("check_truck", truck=bad)
    s.call("check_truck", truck={**M.truck(), "length_cm": NAN})
    s.call("check_truck", truck={**M.truck(), "height_cm": INF})

    # ---- templates
    for units in ("metric", "imperial", None, "other"):
        for fmt in ("xlsx", "csv", None):
            s.call("template", units=units, format=fmt)
    s.call("template")
    s.call("recent_remove", path="C:\\nowhere\\x.warehousecube")
    s.call("recent_remove")
    s.call("recent_remove", path=5)
    s.close()

    s = Session("nowhere", out=False)
    s.call("bootstrap")
    s.call("template", units="metric", format="csv")
    s.call("export_png", image="data:image/png;base64," + b64(PNG), suggested_name="t")
    s.call("project_open")
    s.call("project_open", path="")
    s.call("project_save", project={"name": "Nowhere"})
    s.call("project_save", project={"name": "Somewhere"}, path="<WORK>\\deep\\er\\somewhere.warehousecube")
    s.call("project_open", path="<WORK>\\deep\\er\\somewhere.warehousecube")
    s.close()


def s_import() -> None:
    s = Session("import", random_ids=True)
    template = importer.template_xlsx("imperial")
    prev = s.call("import_open", filename="template.xlsx", data_b64=b64(template))
    assert prev["ok"] and prev["needs"] == []
    s.call("import_preview", token=prev["token"])
    s.call("import_preview", token=prev["token"], length_unit="cm", weight_unit="kg")
    s.call("import_preview", token=prev["token"], length_unit="parsec")
    s.call("import_preview", token=prev["token"], weight_unit="stone")
    s.call("import_preview", token=prev["token"], length_unit="in", weight_unit="lb", sheet=prev["sheet"])
    s.call("import_preview", token=prev["token"], sheet="No such sheet")
    s.call("import_preview", token=prev["token"], sheet=5)
    s.call("import_preview", token=prev["token"], mapping={"sku": None})
    s.call("import_preview", token=prev["token"], mapping={"sku": prev["mapping"]["sku"], "bogus": "X"})
    s.call("import_preview", token=prev["token"], mapping={"length": "No such column"})
    s.call("import_preview", token=prev["token"], mapping=[1])
    s.call("import_preview", token=prev["token"], mapping="sku")
    s.call("import_preview", token=prev["token"], overrides={"2": {"quantity": "7", "bogus": "x", "length": None}, "x": {"sku": "A"}})
    s.call("import_preview", token=prev["token"], overrides={"2": {"quantity": "many"}})
    s.call("import_commit", token=prev["token"])
    s.call("import_commit", token=prev["token"], skip_invalid=True)
    s.call("import_preview", token=prev["token"], overrides={})
    s.call("import_preview", token=prev["token"], overrides=[1])
    done = s.call("import_commit", token=prev["token"], skip_invalid=False)
    assert done["ok"] and len(done["lines"]) == 4
    s.call("check_lines", lines=done["lines"])
    s.call("input_hash", trucks=[M.truck()], lines=done["lines"], settings={"mode": "quick"})
    s.call("import_commit", token=prev["token"], skip_invalid="yes")

    # ---- unknown and missing tokens
    for token in ("imp-000000000000", None, 5, ["x"], ""):
        s.call("import_preview", token=token)
        s.call("import_commit", token=token)
    s.call("import_preview")
    s.call("import_commit")

    # ---- other files
    fixtures = ORIGINAL / "frontend" / "e2e" / "fixtures"
    no_units = (fixtures / "freight-no-units.csv").read_bytes()
    prev2 = s.call("import_open", filename="freight-no-units.csv", data_b64=b64(no_units))
    assert prev2["ok"] and prev2["needs"]
    s.call("import_commit", token=prev2["token"])
    s.call("import_preview", token=prev2["token"], length_unit="in")
    s.call("import_preview", token=prev2["token"], weight_unit="lb")
    s.call("import_commit", token=prev2["token"], skip_invalid=False)
    manifest = (fixtures / "pallet-manifest.csv").read_bytes()
    prev3 = s.call("import_open", filename="pallet-manifest.csv", data_b64="data:text/csv;base64," + b64(manifest))
    assert prev3["ok"]
    s.call("import_commit", token=prev3["token"], skip_invalid=True)
    for name in ("example-freight.csv", "example-freight.xlsx", "example-pallet-manifest.xlsx"):
        prev4 = s.call("import_open", filename=name, data_b64=b64((ORIGINAL / "examples" / name).read_bytes()))
        assert prev4["ok"], prev4
        s.call("import_commit", token=prev4["token"], skip_invalid=True)
    # the first files have been closed by now: at most four stay open
    s.call("import_preview", token=prev["token"])
    s.call("import_preview", token=prev2["token"])
    s.call("import_preview", token=prev3["token"])
    s.call("import_preview", token=prev4["token"])

    # ---- what cannot be read
    text = b"SKU,Quantity,Length,Width,Height\nA,2,10,10,10\n"
    s.call("import_open", filename="plain.csv", data_b64=b64(text))
    s.call("import_open", filename="plain.txt", data_b64=b64(text))
    s.call("import_open", filename="", data_b64=b64(text))
    s.call("import_open", data_b64=b64(text))
    s.call("import_open", filename=5, data_b64=b64(text))
    s.call("import_open", filename=["a.csv"], data_b64=b64(text))
    s.call("import_open", filename="plain.csv")
    s.call("import_open", filename="plain.csv", data_b64="")
    s.call("import_open", filename="plain.csv", data_b64=None)
    s.call("import_open", filename="plain.csv", data_b64=5)
    s.call("import_open", filename="plain.csv", data_b64=[b64(text)])
    s.call("import_open", filename="plain.csv", data_b64={"a": 1})
    s.call("import_open", filename="plain.csv", data_b64="!!!!")
    s.call("import_open", filename="plain.csv", data_b64="QQ")
    s.call("import_open", filename="plain.csv", data_b64="Q")
    s.call("import_open", filename="plain.csv", data_b64="QUJD=")
    s.call("import_open", filename="plain.csv", data_b64=b64(text)[:-1])
    s.call("import_open", filename="plain.csv", data_b64=b64(text)[:-2])
    s.call("import_open", filename="plain.csv", data_b64=b64(text)[:-3])
    s.call("import_open", filename="plain.csv", data_b64=" " + b64(text)[:20] + "\n" + b64(text)[20:] + " ")
    s.call("import_open", filename="plain.csv", data_b64=b64(text) + "=" * 3 + "QUJD")
    s.call("import_open", filename="plain.csv", data_b64="U0tV=LFF1YW50aXR5")
    s.call("import_open", filename="plain.csv", data_b64="U0=tVLFF1YW50aXR5")
    s.call("import_open", filename="plain.csv", data_b64="data:text/csv;base64")
    s.call("import_open", filename="plain.csv", data_b64="data:," + b64(text))
    s.call("import_open", filename="plain.csv", data_b64="data:" + b64(text))
    s.call("import_open", filename="plain.csv", data_b64=b64(text) + "\u00e9")
    s.call("import_open", filename="plain.csv", data_b64="\u00e9")
    s.call("import_open", filename="book.xlsx", data_b64=b64(text))
    s.call("import_open", filename="book.xls", data_b64=b64(text))
    s.call("import_open", filename="book.xlsx", data_b64=b64(template[:200]))
    s.call("import_open", filename="picture.png", data_b64=b64(PNG))
    s.call("import_open", filename="empty.csv", data_b64=b64(b"\n\n"))
    s.call("import_open", filename="header-only.csv", data_b64=b64(b"SKU,Quantity,Length,Width,Height\n"))
    s.close()


def s_freight() -> None:
    s = Session("freight")
    lines = M.mixed()
    s.call("check_lines", lines=lines)
    s.call("check_lines", lines=small())
    s.call("check_lines", lines=[])
    s.call("check_lines")
    s.call("check_lines", lines=None)
    bad = [M.line("BAD", None, 10, 10, 3), M.line("NEG", -5, 10, 10, 3), M.line("ZERO", 10, 10, 10, 0),
           M.line("FRAC", 10, 10, 10, 2.5), M.line("TEXT", "ten", 10, 10, 1), M.line("HUGE", 5000, 10, 10, 1),
           M.line("MANY", 10, 10, 10, 200000), M.line("HEAVY", 10, 10, 10, 1, 500000.0),
           M.line("ROT", 10, 10, 10, 1, rotation="sideways"), M.line("TYPE", 10, 10, 10, 1, freight_type="liquid"),
           M.line("UP", 10, 10, 10, 1, allowed_up=["length", "depth"]), M.line("STACK", 10, 10, 10, 1, max_stack=0),
           M.line("PACKED", 10, 10, 10, 4, qty_packed=9), M.line("STOP", 10, 10, 10, 1, delivery_stop=-1)]
    s.call("check_lines", lines=bad)
    dup = [M.line("D1", 10, 10, 10, 1, order_number="SO-1", destination="X"),
           {**M.line("D1", 10, 10, 10, 2, order_number="so-1", destination="x"), "id": "f-D1b"},
           {**M.line("D1", 10, 10, 10, 2, order_number="SO-2", destination="X"), "id": "f-D1c"},
           {**M.line("", 10, 10, 10, 2), "id": "f-E1"}, {**M.line("", 10, 10, 10, 2), "id": "f-E2"},
           {**M.line("D1", 10, 10, 10, 1, order_number="SO-1", destination="X", delivery_stop=1.0), "id": "f-D1d"},
           {**M.line("D1", 10, 10, 10, 1, order_number="SO-1", destination="X", delivery_stop=1), "id": "f-D1e"}]
    s.call("check_lines", lines=dup)
    s.call("check_lines", lines=[{"sku": "NOID", "length_cm": 10, "width_cm": 10, "height_cm": 10, "quantity": 1}])
    s.call("check_lines", lines=[{}])
    s.call("check_lines", lines=[None])
    s.call("check_lines", lines=[{"id": 5, "sku": 7, "name": None, "quantity": "3", "length_cm": "10", "width_cm": 10.5,
                                  "height_cm": True, "weight_kg": 0}])
    for wrong in ("abc", 5, True, {"a": 1}, [5], ["x"], [[1]], [{"id": "a"}, 7]):
        s.call("check_lines", lines=wrong)
    s.call("check_lines", lines=[M.line("NANQ", 10, 10, 10, NAN)])
    s.call("check_lines", lines=[M.line("INFQ", 10, 10, 10, INF)])
    s.call("check_lines", lines=[M.line("INFW", 10, 10, 10, 1, INF)])

    # ---- fingerprints
    t = M.truck()
    s.call("input_hash", trucks=[t], lines=lines, settings={"mode": "quick"})
    s.call("input_hash", truck=t, lines=lines, settings={"mode": "quick"})
    s.call("input_hash", trucks=[t], lines=lines[:-1], settings={"mode": "quick"})
    s.call("input_hash", trucks=[t, M.truck("pup_28")], lines=lines, settings={"mode": "quick"})
    s.call("input_hash", trucks=[t, M.truck("pup_28")], lines=lines, settings={"mode": "quick", "planning": "multi"})
    s.call("input_hash", trucks=[], lines=lines, settings={})
    s.call("input_hash", trucks=[], lines=lines, settings={"planning": "multi"})
    s.call("input_hash")
    s.call("input_hash", truck=None, lines=None, settings=None)
    s.call("input_hash", trucks=None, truck=t)
    s.call("input_hash", trucks=[None], lines=[])
    s.call("input_hash", trucks=[t], lines=lines, settings={"mode": "warp"})
    s.call("input_hash", trucks=[t], lines=lines, settings={"objective": "prettiest"})
    s.call("input_hash", trucks=[t], lines=lines, settings={"planning": "fleet"})
    s.call("input_hash", trucks=[t], lines=lines, settings={"time_limit_s": "soon"})
    s.call("input_hash", trucks=[t], lines=lines, settings={"time_limit_s": 30, "max_trucks": 3, "reach_limit_cm": None,
                                                           "stack_rules": [{"lower": "A", "upper": "B", "allowed": False}]})
    s.call("input_hash", trucks=[t], lines=bad, settings={})
    for wrong in (5, 0, "ab", True, {"a": 1}, [5], ["x"]):
        s.call("input_hash", trucks=wrong, lines=lines)
    for wrong in (5, "ab", [1], True):
        s.call("input_hash", truck=wrong, lines=lines)
        s.call("input_hash", trucks=[t], lines=wrong)
        s.call("input_hash", trucks=[t], lines=lines, settings=wrong)
    s.call("input_hash", trucks=[{**t, "length_cm": NAN}], lines=lines)
    s.close()


def edited(plan: dict, index: int, **changes) -> dict:
    p = copy.deepcopy(plan)
    for k, v in changes.items():
        p["placements"][index][k] = v
    return p


def s_optimize() -> None:
    s = Session("optimize")
    t = M.truck("box_26")
    lines = small() + [M.line("BAD", None, 10, 10, 3)]
    plans = {}
    for mode in ("quick", "balanced"):
        result = s.optimize(trucks=[t], lines=lines, settings={"mode": mode, **LONG})
        plans[mode] = result["plans"][0]
        assert result["plans"][0]["valid"]
    plan = plans["quick"]
    s.call("input_hash", trucks=[t], lines=lines, settings={"mode": "quick", **LONG})
    result = s.optimize(trucks=[t], lines=small(), settings={"mode": "max_cube", "time_limit_s": 1500})
    cube = result["plans"][0]
    for objective in ("min_length", "max_items", "balanced", "weight_balance"):
        s.optimize(trucks=[t], lines=small(), settings={"mode": "quick", "objective": objective, **LONG})
    s.optimize(trucks=[M.truck("pup_28", structures=[{"name": "Well", "kind": "wheel_well", "x_cm": 300, "y_cm": 0, "z_cm": 0,
                                                      "length_cm": 120, "width_cm": 30, "height_cm": 25}])],
               lines=small(), settings={"mode": "quick", "enforce_access": False, "min_support": 0.9, **LONG,
                                        "keep_orders_together": True, "enforce_stop_order": True,
                                        "stack_rules": [{"lower": "CTN", "upper": "TALL", "allowed": False}]})
    # freight that does not all fit, and freight without weights
    s.optimize(trucks=[t], lines=M.no_weights() + [M.line("WIDE", 900.0, 100.0, 100.0, 2, 5.0)], settings={"mode": "quick", **LONG})
    s.optimize(trucks=[M.truck("box_26", max_payload_kg=600.0)], lines=small(), settings={"mode": "quick", **LONG})
    # two trucks given, planning for one: the second is not used
    s.optimize(trucks=[t, M.truck("pup_28")], lines=small(), settings={"mode": "quick", **LONG, "auto_allocate": True})

    # ---- a plan changed by hand
    s.call("plan_check", plan=plan)
    s.call("plan_check", plan=edited(plan, 0, y=plan["placements"][0]["y"] + 5))
    s.call("plan_check", plan=edited(plan, 3, x=plan["placements"][3]["x"] + 20))
    s.call("plan_check", plan={**plan, "placements": plan["placements"][:-2]})
    s.call("plan_check", plan={**plan, "placements": []})
    s.call("plan_check", plan=edited(plan, 2, line=99))
    s.call("plan_check", plan=edited(plan, 2, l=0))
    s.call("plan_check", plan=edited(plan, 2, w="wide"))
    s.call("plan_check", plan=edited(plan, 2, x=NAN))
    s.call("plan_check", plan=edited(plan, 2, l=NAN))
    s.call("plan_check", plan=edited(plan, 2, w=NAN))
    s.call("plan_check", plan=edited(plan, 2, z=INF))
    s.call("plan_check", plan=edited(plan, 2, line=INF))
    s.call("plan_check", plan={**plan, "truck": {**plan["truck"], "length_cm": 0}})
    s.call("plan_check", plan={**plan, "truck": None})
    s.call("plan_check", plan={**plan, "lines": plan["lines"] + [M.line("NOPE", None, 1, 1, 1)]})
    s.call("plan_check", plan={**plan, "settings": {"mode": "warp"}})
    s.call("plan_check", plan={**plan, "settings": [1]})
    s.call("plan_check", plan={**plan, "lines": "abc"})
    s.call("plan_check", plan={**plan, "placements": "abc"})
    s.call("plan_check", plan={**plan, "placements": 5})
    s.call("plan_check", plan={**plan, "summary": [1]})
    s.call("plan_check", plan={**plan, "load_number": "two"})
    s.call("plan_check", plan={})
    s.call("plan_check")
    for wrong in ([1], "plan", 5, True):
        s.call("plan_check", plan=wrong)
    s.call("plan_check", plan=cube)

    # ---- the ways a unit may be turned
    for i in range(len(plan["lines"])):
        s.call("plan_orientations", plan=plan, line=i)
    for wrong in (-1, 99, None, "1", "x", 1.9, True, [0], {"a": 1}, INF, NAN, 10 ** 30, -(10 ** 30)):
        s.call("plan_orientations", plan=plan, line=wrong)
    s.call("plan_orientations", plan=plan)
    s.call("plan_orientations", line=0)
    s.call("plan_orientations", plan=[1], line=0)
    s.call("plan_orientations", plan={**plan, "settings": {"objective": "x"}}, line=0)

    # ---- re-optimizing around locked units
    steps = [p["step"] for p in plan["placements"][:8]]
    by_step = {p["step"]: p for p in plan["placements"]}
    todo, closed = list(steps), set()
    while todo:
        n = todo.pop()
        if n not in closed:
            closed.add(n)
            todo += by_step[n]["on"]
    s.optimize(trucks=[t], lines=lines, settings={"mode": "quick", **LONG}, keep={"plan": plan, "steps": sorted(closed)})
    s.optimize(trucks=[t], lines=lines, settings={"mode": "balanced", **LONG},
               keep={"plan": plan, "steps": [float(n) for n in sorted(closed)]})
    s.optimize(trucks=[t], lines=lines, settings={"mode": "quick", **LONG}, keep={"plan": plan, "steps": []})
    stacked = next((p for p in plan["placements"] if p["on"]), None)
    if stacked:
        s.call("optimize_start", trucks=[t], lines=lines, settings={"mode": "quick"}, keep={"plan": plan, "steps": [stacked["step"]]})
    s.call("optimize_start", trucks=[t], lines=lines, settings={"mode": "quick"}, keep={"plan": {}, "steps": [1]})
    s.call("optimize_start", trucks=[t], lines=lines, settings={"mode": "quick"}, keep={"steps": [1]})
    s.call("optimize_start", trucks=[t], lines=lines, settings={"mode": "quick"},
           keep={"plan": {**plan, "truck": {**plan["truck"], "width_cm": 0}}, "steps": [1]})
    s.call("optimize_start", trucks=[t], lines=lines, settings={"mode": "quick"},
           keep={"plan": {**plan, "lines": plan["lines"] + [M.line("NOPE", None, 1, 1, 1)]}, "steps": [1]})
    s.call("optimize_start", trucks=[t], lines=lines, settings={"mode": "quick"}, keep={"plan": plan, "steps": ["x"]})
    s.call("optimize_start", trucks=[t], lines=lines, settings={"mode": "quick"}, keep={"plan": plan, "steps": [None]})
    s.call("optimize_start", trucks=[t], lines=lines, settings={"mode": "quick"}, keep={"plan": plan, "steps": 5})
    s.call("optimize_start", trucks=[t], lines=lines, settings={"mode": "quick"}, keep=[1])
    s.call("optimize_start", trucks=[t], lines=lines, settings={"mode": "quick"}, keep="plan")
    s.call("optimize_start", trucks=[t], lines=lines, settings={"mode": "quick"}, keep={"plan": [1], "steps": [1]})
    s.call("optimize_start", trucks=[t], lines=lines, settings={"mode": "quick"},
           keep={"plan": {**plan, "placements": [{"step": 1}]}, "steps": [1]})
    s.call("optimize_start", trucks=[t], lines=lines, settings={"mode": "quick"},
           keep={"plan": {**plan, "placements": [{**plan["placements"][0], "x": "left"}]}, "steps": [plan["placements"][0]["step"]]})
    s.call("optimize_start", trucks=[t], lines=lines, settings={"mode": "quick"},
           keep={"plan": {**plan, "placements": [5]}, "steps": [1]})
    s.call("optimize_start", trucks=[t], lines=lines, settings={"mode": "quick"},
           keep={"plan": {**plan, "placements": [{"step": "a"}, {"step": 2}]}, "steps": [1]})
    s.call("optimize_start", trucks=[t], lines=lines, settings={"mode": "quick"},
           keep={"plan": {**plan, "settings": "fast"}, "steps": [1]})

    # ---- requests that are refused
    s.call("optimize_start")
    s.call("optimize_start", trucks=[], lines=[], settings={})
    s.call("optimize_start", trucks=[t], lines=[], settings={})
    s.call("optimize_start", trucks=[t])
    s.call("optimize_start", trucks=[M.truck(length_cm=-5)], lines=lines, settings={})
    s.call("optimize_start", trucks=[M.truck(name="")], lines=lines, settings={})
    s.call("optimize_start", trucks=[{**M.truck(), "name": "", "length_cm": None}], lines=lines, settings={})
    s.call("optimize_start", trucks=[t, {**M.truck("pup_28"), "height_cm": 0}], lines=lines, settings={})
    s.call("optimize_start", trucks=[t], lines=[M.line("A", 10, 10, 10, 1), M.line("A", 20, 10, 10, 1)], settings={})
    s.call("optimize_start", trucks=[t], lines=[M.line("BAD", None, 10, 10, 3), M.line("ZERO", 10, 10, 10, 0)], settings={})
    s.call("optimize_start", trucks=[t], lines=[M.line("A", 10, 10, 10, 30000), M.line("B", 10, 10, 10, 30000)], settings={})
    s.call("optimize_start", trucks=[t], lines=lines, settings={"mode": "warp"})
    s.call("optimize_start", trucks=[t], lines=lines, settings={"objective": "x"})
    s.call("optimize_start", trucks=[t], lines=lines, settings={"time_limit_s": -3})
    s.call("optimize_start", trucks=[t], lines=lines, settings={"time_limit_s": 99999})
    s.call("optimize_start", trucks=[t], lines=lines, settings={"max_trucks": 0})
    s.call("optimize_start", trucks=[t], lines=lines, settings={"min_support": 7})
    s.call("optimize_start", trucks=[t], lines=lines, settings=[1])
    s.call("optimize_start", trucks=[t], lines=lines, settings="quick")
    for wrong in (5, "ab", True, {"a": 1}, [5], ["x"], [None]):
        s.call("optimize_start", trucks=wrong, lines=lines, settings={})
        s.call("optimize_start", trucks=[t], lines=wrong, settings={})
    s.call("optimize_start", trucks=[t], lines=lines, settings={}, kind="consolidate")
    s.call("optimize_start", trucks=[t], lines=lines, settings={}, kind="load_plan")
    s.call("optimize_start", trucks=[], lines=[], settings={}, kind="other")

    # ---- jobs that are asked about
    for wrong in ("job-0000000000", None, 5, ["a"], ""):
        s.call("job_status", job_id=wrong)
        s.call("job_cancel", job_id=wrong)
    s.call("job_status")
    s.call("job_cancel")
    done = []
    for _ in range(5):
        started = s.call("optimize_start", trucks=[t], lines=small()[:1], settings={"mode": "quick", **LONG})
        s.wait(started["job_id"])
        done.append(started["job_id"])
    s.call("job_cancel", job_id=done[-1])            # a finished job stays finished
    s.call("job_status", job_id=done[-1])
    s.call("job_status", job_id=done[1])             # the four latest jobs are kept
    s.call("job_status", job_id=done[0])
    s.call("job_cancel", job_id=done[0])
    s.close()


def s_multi() -> None:
    s = Session("multi")
    long_multi = {"mode": "quick", "planning": "multi", **LONG}
    trucks = [M.truck("box_26", id="a", name="A"), M.truck("pup_28", id="b", name="B")]
    freight = [M.line("PAL-A", 121.92, 101.6, 150.0, 20, 300.0, freight_type="pallet", rotation="upright", stackable=False),
               M.line("PAL-B", 121.92, 101.6, 110.0, 12, 250.0, freight_type="pallet", rotation="upright", max_stack=2),
               M.line("BOX", 60.0, 40.0, 40.0, 120, 11.0), M.line("BAD", None, 10, 10, 3)]
    result = s.optimize(trucks=trucks, lines=freight, settings=long_multi)
    assert [p["truck_id"] for p in result["plans"]] == ["a", "b"], [p["truck_id"] for p in result["plans"]]
    s.call("input_hash", trucks=trucks, lines=freight, settings=long_multi)
    # the same freight, the trucks the other way round
    s.optimize(trucks=trucks[::-1], lines=freight, settings=long_multi)
    # trucks are added until everything is loaded
    auto = s.optimize(trucks=[M.truck("box_26", id="p", name="Box")], lines=freight,
                      settings={**long_multi, "auto_allocate": True, "auto_truck_id": "p"})
    assert len(auto["plans"]) >= 3 and auto["plans"][1]["truck_id"] == "p-auto1"
    # the truck to add is named; without a name the last one is taken
    s.optimize(trucks=trucks, lines=freight, settings={**long_multi, "auto_allocate": True, "auto_truck_id": "a"})
    s.optimize(trucks=[M.truck("box_26", id="x", name="")], lines=freight, settings={**long_multi, "auto_allocate": True})
    s.optimize(trucks=trucks, lines=freight, settings={**long_multi, "auto_allocate": True, "auto_truck_id": "nobody"})
    # freight that fits no truck ends the adding
    s.optimize(trucks=[M.truck("box_26", id="x", name="X")],
               lines=[M.line("OK", 60, 40, 40, 20, 5.0), M.line("HUGE", 2500, 100, 100, 2, 5.0)],
               settings={**long_multi, "auto_allocate": True, "max_trucks": 6})
    # the limit on the number of trucks
    limited = s.optimize(trucks=[M.truck("box_26", id="x", name="X")], lines=freight,
                         settings={**long_multi, "auto_allocate": True, "max_trucks": 2})
    assert len(limited["plans"]) == 2
    s.optimize(trucks=[M.truck("box_26", id="x", name="X")], lines=freight,
               settings={**long_multi, "auto_allocate": True, "max_trucks": 1})
    # a truck that takes nothing is left out; in single planning the one truck is always reported
    s.optimize(trucks=[M.truck("box_26", id="tiny", name="Tiny", length_cm=50.0, door_width_cm=40.0, width_cm=45.0), trucks[0]],
               lines=freight[:2], settings=long_multi)
    s.optimize(trucks=[M.truck("box_26", id="tiny", name="Tiny", length_cm=50.0, door_width_cm=40.0, width_cm=45.0)],
               lines=freight[:2], settings={"mode": "quick", **LONG})
    # everything fits on the first truck: the second is not loaded
    s.optimize(trucks=[M.truck(id="big", name="Big"), trucks[1]], lines=small(), settings=long_multi)
    s.optimize(trucks=trucks, lines=small(), settings={"mode": "balanced", "planning": "multi", **LONG})
    s.close()


def s_project() -> None:
    s = Session("project")
    exports.datetime = _Clock
    t = {**M.truck("box_26"), "id": "t1", "name": "Trailer 1"}
    lines = small() + [M.line("BAD", None, 10, 10, 3)]
    result = s.optimize(trucks=[t], lines=lines, settings={"mode": "quick", **LONG})
    plan = result["plans"][0]
    project = {"name": "API load", "units": {"length": "in", "weight": "lb"}, "trucks": [t], "active_truck_id": "t1",
               "lines": lines, "settings": plan["settings"], "plans": [plan], "remaining": result["remaining"],
               "import_info": None}
    path = "<WORK>\\load.warehousecube"
    saved = s.call("project_save", project=project, path=path)
    assert saved["ok"], saved
    opened = s.call("project_open", path=path)
    assert opened["ok"] and opened["notices"] == [] and opened["project"]["plans"][0]["valid"]
    s.call("project_open_bytes", filename="load.warehousecube", data_b64={"$file_b64": path})
    s.call("project_open_bytes", data_b64={"$file_b64": path})
    s.call("project_save", project=project)                                   # no path: the output folder
    s.call("project_save", project={**project, "name": 'A/B: "odd" <name>? .'})
    s.call("project_save", project={**project, "name": ""})
    s.call("project_save", project={**project, "name": "  ...  "})
    s.call("project_save", project={**project, "name": 7})
    s.call("project_save", project={**project, "name": "n" * 200})
    s.call("project_save", project={**project, "name": "S\u00e4ge \u2013 \u00e9t\u00e9"}, path="<WORK>\\s\u00e4ge.warehousecube")
    s.call("project_open", path="<WORK>\\s\u00e4ge.warehousecube")
    s.call("project_save", project={**project, "name": "No ending"}, path="<WORK>\\no-ending")
    s.call("project_open", path="<WORK>\\no-ending")
    s.call("project_save", project={**project, "name": "Other ending"}, path="<WORK>\\other.txt")
    s.call("project_save", project={**project, "name": "Deep"}, path="<WORK>\\new\\folders\\deep.warehousecube")
    s.call("project_save", project={**project, "name": "Relative dots"}, path="<WORK>\\new\\..\\dots.warehousecube")
    s.call("project_open", path="<WORK>\\new\\..\\dots.warehousecube")
    s.call("project_open", path="<WORK>/load.warehousecube")
    s.call("project_save", project={})
    s.call("project_save")
    s.call("project_save", project=None, path="<WORK>\\empty.warehousecube")
    s.call("project_open", path="<WORK>\\empty.warehousecube")
    for wrong in ([1], "project", 5, True):
        s.call("project_save", project=wrong, path="<WORK>\\wrong.warehousecube")
    for wrong in (5, [1], {"a": 1}, True):
        s.call("project_save", project=project, path=wrong)
        s.call("project_open", path=wrong)
    s.call("project_save", project={**project, "plans": [edited(plan, 0, x=NAN)]}, path="<WORK>\\nan.warehousecube")
    s.call("project_save", project={**project, "plans": 5}, path="<WORK>\\plans5.warehousecube")
    s.call("project_save", project={**project, "lines": "abc"}, path="<WORK>\\lines.warehousecube")
    blocker = s.write("blocker", b"a file where a folder is wanted")
    s.call("project_save", project=project, path=blocker + "\\inside.warehousecube")
    s.call("project_save", project=project, path="<WORK>")
    s.call("project_save", project=project, path="<WORK>\\bad|name?.warehousecube")

    # ---- opening
    s.call("project_open")
    s.call("project_open", path="")
    s.call("project_open", path=None)
    s.call("project_open", path="<WORK>\\missing.warehousecube")
    s.call("project_open", path="<WORK>")
    s.call("project_open", path="<WORK>\\bad|name?.warehousecube")
    junk = s.write("junk.warehousecube", b"hello")
    s.call("project_open", path=junk)
    s.call("project_open", path=s.write("empty-file.warehousecube", b""))
    s.call("project_open", path=s.write("list.warehousecube", b"[1, 2]"))
    s.call("project_open", path=s.write("other.warehousecube", b'{"format": "something-else", "version": 1}'))
    s.call("project_open", path=s.write("newer.warehousecube", b'{"format": "warehousecube-project", "version": 99}'))
    s.call("project_open", path=s.write("bom.warehousecube", b'\xef\xbb\xbf{"format": "warehousecube-project", "version": 2}'))
    s.call("project_open", path=s.write("minimal.warehousecube", b'{"format": "warehousecube-project", "version": 1}'))
    s.call("project_open", path=s.write("latin.warehousecube", b'{"format": "warehousecube-project", "version": 2, "name": "\xe9"}'))
    s.call("project_open_bytes")
    s.call("project_open_bytes", data_b64="")
    s.call("project_open_bytes", data_b64="!!!")
    s.call("project_open_bytes", data_b64="Q")
    s.call("project_open_bytes", data_b64=5)
    s.call("project_open_bytes", data_b64=b64(b"hello"))
    s.call("project_open_bytes", data_b64=b64(b'{"format": "warehousecube-project", "version": 2, "name": "Dropped"}'))
    s.call("project_open_bytes", data_b64="data:application/json;base64," + b64(b'{"format": "warehousecube-project", "version": 2}'))
    # a stored plan that no longer passes, and one that cannot be read
    moved = edited(plan, 0, y=plan["placements"][0]["y"] + 5)
    s.call("project_save", project={**project, "name": "Moved", "plans": [moved]}, path="<WORK>\\moved.warehousecube")
    s.call("project_open", path="<WORK>\\moved.warehousecube")
    broken = json.dumps({"format": "warehousecube-project", "version": 2, "name": "Broken", "trucks": [t], "lines": lines,
                         "plans": [{**plan, "placements": [{"line": 0}]}, plan]}).encode()
    s.call("project_open", path=s.write("broken.warehousecube", broken))
    s.call("bootstrap")
    s.call("recent_remove", path=junk)
    opened_path = opened["path"]
    s.call("recent_remove", path=opened_path)
    s.call("recent_remove", path=opened_path)

    # ---- reports
    units = {"length": "in", "weight": "lb"}
    for method in ("export_pdf", "export_xlsx", "export_csv"):
        out = s.call(method, project=project, plan_ids=None, units=units, images={})
        assert out["ok"], out
    s.call("export_pdf", project=project, plan_ids=[plan["id"]], units={"length": "cm", "weight": "kg"},
           images={plan["id"]: "data:image/png;base64," + b64(tiny_png())})
    s.call("export_xlsx", project=project, plan_ids=[plan["id"]], units={"length": "mm", "weight": "kg"})
    s.call("export_csv", project=project, plan_ids=[plan["id"], "p-unknown"], units={"length": "ft"})
    s.call("export_csv", project=project)
    s.call("export_csv", project=project, plan_ids=["p-unknown"])
    s.call("export_csv", project={**project, "plans": []})
    s.call("export_xlsx", project={**project, "plans": []})
    s.call("export_pdf", project={**project, "plans": []})
    s.call("print_html", project={**project, "plans": []})
    s.call("export_csv")
    s.call("export_xlsx")
    s.call("export_pdf")
    s.call("print_html")
    s.call("export_csv", project={**project, "name": ""})
    s.call("export_csv", project={**project, "name": "Odd: name/with*marks"})
    s.call("export_csv", project={**project, "plans": [moved]})
    s.call("export_csv", project=project, units="metric")
    s.call("export_csv", project=project, units=[1])
    s.call("export_csv", project=project, units={"length": "furlong", "weight": 5})
    s.call("export_csv", project=project, plan_ids="p-x")
    s.call("export_csv", project=project, plan_ids=5)
    s.call("export_csv", project=project, plan_ids={plan["id"]: 1})
    s.call("export_pdf", project=project, images=[1])
    s.call("export_pdf", project=project, images={plan["id"]: "not a picture"})
    s.call("export_pdf", project=project, images={plan["id"]: 5})
    for wrong in ([1], "project", 5):
        s.call("export_csv", project=wrong)
        s.call("print_html", project=wrong)
    page = s.call("print_html", project=project, plan_ids=None, units=None, images={})
    assert "<table" in page["html"]
    s.call("print_html", project=project, plan_ids=[plan["id"]], units={"length": "cm", "weight": "kg"},
           images={plan["id"]: "data:image/png;base64," + b64(tiny_png())})
    s.call("print_html", project=project, units=[1])

    # ---- the picture of the trailer
    s.call("export_png", image="data:image/png;base64," + b64(PNG), suggested_name="t")
    s.call("export_png", image=b64(PNG))
    s.call("export_png", image="data:image/png;base64," + b64(PNG), suggested_name="Trailer 1: load/2")
    s.call("export_png", image="data:image/png;base64," + b64(PNG), suggested_name=5)
    s.call("export_png", image="data:image/png;base64," + b64(PNG), suggested_name="")
    s.call("export_png", image="data:image/png;base64,aGVsbG8=")
    s.call("export_png", image="data:image/png;base64," + b64(PNG[:7]))
    s.call("export_png", image="data:image/png;base64")
    s.call("export_png")
    s.call("export_png", image=5)
    s.call("export_png", image="")
    s.close()


def tiny_png() -> bytes:
    """A real picture, 2 by 2."""
    import struct
    import zlib

    def chunk(kind: bytes, data: bytes) -> bytes:
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data) & 0xffffffff)

    rows = b"".join(b"\x00" + bytes([200, 60, 60, 60, 60, 200]) for _ in range(2))
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", 2, 2, 8, 2, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(rows)) + chunk(b"IEND", b""))


def s_desktop() -> None:
    s = Session("desktop", desktop=True)
    exports.datetime = _Clock
    s.call("bootstrap")
    t = {**M.truck("box_26"), "id": "t1", "name": "Trailer 1"}
    lines = small()
    result = s.optimize(trucks=[t], lines=lines, settings={"mode": "quick", **LONG})
    plan = result["plans"][0]
    project = {"name": "Desktop load", "units": {"length": "in", "weight": "lb"}, "trucks": [t], "active_truck_id": "t1",
               "lines": lines, "settings": plan["settings"], "plans": [plan], "remaining": [], "import_info": None}
    s.dialog("<WORK>\\chosen.warehousecube")
    s.call("project_save", project=project)
    s.dialog("<WORK>\\no-ending")
    s.call("project_save", project=project)
    s.dialog("<WORK>\\UPPER.WAREHOUSECUBE")
    s.call("project_save", project=project)
    s.dialog("<WORK>\\other.txt")
    s.call("project_save", project=project)
    s.dialog("<WORK>\\.warehousecube")
    s.call("project_save", project=project)
    s.dialog(None)
    s.call("project_save", project=project)
    s.dialog("")
    s.call("project_save", project={**project, "name": "A/B: odd?"})
    s.call("project_save", project=project, path="<WORK>\\given.warehousecube")      # a path: no dialog
    s.dialog("<WORK>\\chosen.warehousecube")
    s.call("project_open")
    s.dialog(None)
    s.call("project_open")
    s.dialog("<WORK>\\missing.warehousecube")
    s.call("project_open", path="")
    s.call("project_open", path="<WORK>\\given.warehousecube")
    units = {"length": "in", "weight": "lb"}
    for method, name in (("export_pdf", "report.pdf"), ("export_xlsx", "report"), ("export_csv", "units.CSV")):
        s.dialog("<WORK>\\" + name)
        s.call(method, project=project, plan_ids=None, units=units, images={})
        s.dialog(None)
        s.call(method, project=project, plan_ids=None, units=units, images={})
    s.dialog("<WORK>\\picture")
    s.call("export_png", image="data:image/png;base64," + b64(PNG), suggested_name="Trailer 1")
    s.dialog("<WORK>\\template.xlsx", "<WORK>\\template", None)
    s.call("template", units="metric", format="xlsx")
    s.call("template", units="imperial", format="csv")
    s.call("template")
    s.dialog("<WORK>\\blocker\\x.csv")
    s.write("blocker", b"a file")
    s.call("template", format="csv")
    s.call("bootstrap")
    s.close()


def wh_project() -> dict:
    """The self-test's pallets: six pallets of one carton each, three of them a third full."""
    box = {"length_cm": 60.0, "width_cm": 50.0, "height_cm": 30.0, "weight_kg": 12.0, "quantity": 12, "qty_packed": 12,
           "max_load_kg": 200.0}
    truck = {**M.truck("box_26"), "id": "t1", "name": "Trailer 1"}
    lines = [{**box, "id": f"w{i}", "sku": f"W-{i}", "order_number": "SO-1"} for i in range(6)]
    pallets = [{"label": f"PLT-{i + 1:03d}", "packing_status": "packed", "max_top_load_kg": 400.0,
                "contents": [{"line_id": f"w{i}", "count": 12 if i < 3 else 4}]} for i in range(6)]
    return {"name": "Pallets", "trucks": [truck], "active_truck_id": "t1", "lines": lines, "pallets": pallets,
            "settings": {"mode": "balanced", "time_limit_s": 600},
            "pallet_settings": {"tare_kg": 22.0, "stack_mode": "double"}, "load": {"mode": "by_packed"}}


class Wh:
    """A project that follows the answers, as the interface does."""

    def __init__(self, s: Session, project: dict):
        self.s = s
        self.project = copy.deepcopy(project)

    def merge(self, answer: dict) -> dict:
        if answer.get("ok"):
            self.project.update(answer.get("project") or {})
        return answer

    def state(self) -> dict:
        return self.merge(self.s.call("wh_state", project=self.project))

    def act(self, **action) -> dict:
        return self.merge(self.s.call("wh_apply", project=self.project, action=action))

    def job(self, kind: str, **request) -> dict:
        started = self.s.call("wh_job_start", kind=kind, project=self.project, request=request)
        if not started.get("ok"):
            return started
        st = self.s.wait(started["job_id"])
        if st.get("state") == "done":
            self.project.update(st["result"].get("project") or {})
        return st


def s_pallets() -> None:
    s = Session("pallets")
    exports.datetime = _Clock
    w = Wh(s, wh_project())
    state = w.state()
    assert state["ok"] and state["totals"]["on_pallets"] == 48 and len(state["views"]) == 6, state.get("error")
    units = {"length": "in", "weight": "lb"}

    # ---- packing status and pallets by hand
    w.act(type="set_packed", line_ids=["w0"], qty=10)
    w.act(type="set_packed", line_ids=["w0"], status="packed")
    w.act(type="set_packed", line_ids=["w5"], status="in_packing")
    w.act(type="set_packed", line_ids=["w5"], qty=12)
    w.act(type="set_packed", line_ids=["w5"], qty=99)
    w.act(type="set_packed", line_ids=["nothing"], qty=1)
    w.act(type="set_packed", line_ids=["w5"], qty="many")
    w.act(type="order_status", orders=["SO-1"], status="packed")
    w.act(type="order_status", orders=["SO-9"], status="packed")
    w.act(type="order_status", orders=["SO-1"], status="sideways")
    w.act(type="pallet_create")
    w.act(type="pallet_create", label="HAND-1", barcode="0001", destination="Columbus, OH")
    w.act(type="pallet_create", label="HAND-1")
    w.act(type="pallet_create", label="plt-001")
    w.act(type="pallet_assign", label="HAND-1", line_id="w3", count=4)
    w.act(type="pallet_assign", label="HAND-1", line_id="w3", count=99)
    w.act(type="pallet_assign", label="HAND-1", line_id="w3", count=0)
    w.act(type="pallet_assign", label="HAND-1", line_id="nothing", count=1)
    w.act(type="pallet_assign", label="NOWHERE", line_id="w3", count=1)
    w.act(type="pallet_unassign", label="HAND-1", line_id="w3", count=1)
    w.act(type="pallet_unassign", label="HAND-1", line_id="w3", count=50)
    w.act(type="pallet_transfer", **{"from": "HAND-1", "to": "PLT-004", "line_id": "w3", "count": 2})
    w.act(type="pallet_transfer", **{"from": "HAND-1", "to": "HAND-1", "line_id": "w3", "count": 1})
    w.act(type="pallet_transfer", **{"from": "HAND-1", "to": "NOWHERE", "line_id": "w3", "count": 1})
    w.act(type="pallet_update", label="HAND-1", patch={"measured": {"length_cm": 120.0, "width_cm": 100.0, "height_cm": 60.0,
                                                                     "gross_kg": 40.0}, "note": "by hand"})
    w.act(type="pallet_update", label="HAND-1", patch={"label": "HAND-2", "stackable": False, "may_top": False,
                                                        "max_top_load_kg": 150})
    w.act(type="pallet_update", label="HAND-2", patch={"label": "PLT-001"})
    w.act(type="pallet_update", label="HAND-2", patch={"measured": {"height_cm": -3}})
    w.act(type="pallet_update", label="HAND-2", patch={"measured": {"height_cm": "tall"}})
    w.act(type="pallet_update", label="HAND-2", patch="note")
    w.act(type="pallet_update", label="NOWHERE", patch={})
    w.act(type="pallet_status", labels=["HAND-2"], status="in_packing")
    w.act(type="pallet_status", labels=["HAND-2", "PLT-001"], status="packed")
    w.act(type="pallet_status", labels=["HAND-2"], status="shipped")
    w.act(type="pallet_status", labels="HAND-2", status="packed")
    w.act(type="pallet_status", labels=5, status="packed")
    w.act(type="pallet_exception", label="HAND-2", reason="damaged", note="corner crushed")
    w.act(type="pallet_exception", label="HAND-2", reason="haunted")
    w.act(type="pallet_exception", label="HAND-2", clear=True)
    w.act(type="pallet_unload", label="HAND-2")
    w.act(type="pallet_unstack", label="HAND-2")
    w.act(type="optimize_pallet", label="PLT-004")
    w.act(type="arrangement", label="PLT-004", decision="confirm")
    w.act(type="optimize_pallet", label="PLT-005")
    w.act(type="arrangement", label="PLT-005", decision="reject")
    w.act(type="arrangement", label="PLT-005", decision="confirm")
    w.act(type="arrangement", label="PLT-006", decision="maybe")
    w.act(type="optimize_pallet", label="NOWHERE")
    w.act(type="optimize_pallet")
    w.act(type="settings", patch={"tare_kg": 25.0, "max_height_cm": 180.0})
    w.act(type="settings", patch={"stack_mode": "sideways", "strategy": "x", "length_cm": -1})
    w.act(type="settings", patch=[1])
    w.act(type="settings")
    w.act(type="load_mode", mode="by_truck", reserve=True)
    w.act(type="load_mode", mode="by_packed")
    w.act(type="load_mode", mode="by_magic")
    w.act(type="pallet_delete", label="HAND-2")
    w.act(type="pallet_delete", label="HAND-2")
    w.act(type="pallet_delete", label=w.project["pallets"][-1]["label"])
    w.act(type="simulate", seed=3)
    w.act(type="simulate_clear")
    w.act(type="simulate_clear")
    w.act(type="unknown_action")
    w.act()
    s.call("wh_apply", project=w.project)
    s.call("wh_apply", project=w.project, action=None)
    for wrong in ([1], "act", 5, True):
        s.call("wh_apply", project=w.project, action=wrong)
        s.call("wh_apply", project=wrong, action={"type": "pallet_create"})
        s.call("wh_state", project=wrong)
    s.call("wh_state")
    s.call("wh_state", project={})
    s.call("wh_state", project={"lines": "abc", "pallets": 5, "trucks": "x", "settings": [1]})
    s.call("wh_state", project={"pallets": [{"label": "A"}, {"label": "a"}, {"label": ""}, 5, {"contents": [{"line_id": "x", "count": 3}]}]})
    s.call("wh_apply", project={}, action={"type": "pallet_create"})

    # ---- back to the six pallets: consolidation, every strategy
    w = Wh(s, wh_project())
    w.state()
    plans = {}
    for strategy in ("stack_pallets", "balanced", "min_pallets", "max_utilization", "min_handling", "best_trailer_fit"):
        st = w.job("consolidate", labels=["PLT-004", "PLT-005", "PLT-006"], strategy=strategy)
        assert st.get("state") == "done", st
        plans[strategy] = w.project["consolidations"][-1]["id"]
    w.job("consolidate", all=True, strategy="min_pallets")
    w.job("consolidate", destination="", strategy="min_pallets", target=2)
    w.job("consolidate", all=True, strategy="min_pallets", target="few")
    w.job("consolidate", labels=["PLT-004"], strategy="min_pallets")
    w.job("consolidate", labels=["NOWHERE", "PLT-004"], strategy="min_pallets")
    w.job("consolidate", labels=[], strategy="min_pallets")
    w.job("consolidate", all=True, strategy="alchemy")
    w.job("consolidate")
    st = w.job("consolidate", labels=["PLT-004", "PLT-005", "PLT-006"], strategy="min_pallets")
    cons = w.project["consolidations"][-1]
    assert st["state"] == "done" and cons["metrics"]["eliminated"] >= 1, cons.get("statement")
    s.call("print_pallets", project=w.project, what="transfers", id=cons["id"], units=units)
    s.call("print_pallets", project=w.project, what="transfers", id="con-unknown")
    s.call("print_pallets", project=w.project, what="transfers")
    w.act(type="transfer_done", id=cons["id"], index=0)                         # not approved yet
    w.act(type="consolidation_confirm", id=cons["id"])
    w.act(type="consolidation_decide", id=cons["id"], decision="perhaps")
    w.act(type="consolidation_decide", id="con-unknown", decision="approve")
    w.act(type="consolidation_decide", id=cons["id"], decision="reject")
    w.act(type="consolidation_delete", id=cons["id"])
    w.act(type="consolidation_delete", id=cons["id"])
    st = w.job("consolidate", labels=["PLT-004", "PLT-005", "PLT-006"], strategy="min_pallets")
    cons = w.project["consolidations"][-1]
    w.act(type="consolidation_decide", id=cons["id"], decision="approve")
    w.act(type="consolidation_delete", id=cons["id"])                           # approved: stays
    w.act(type="transfer_done", id=cons["id"], index=0)
    w.act(type="transfer_done", id=cons["id"], index=0, done=False)
    w.act(type="transfer_done", id=cons["id"], index=99)
    w.act(type="transfer_done", id=cons["id"], index="x")
    w.act(type="consolidation_confirm", id=cons["id"])                          # not every transfer is done
    w.act(type="transfer_done", id=cons["id"], all=True)
    done = w.act(type="consolidation_confirm", id=cons["id"])
    assert done["ok"] and done["totals"]["on_pallets"] == 48 and not done["results"]["accounting"], done.get("error")
    w.act(type="consolidation_confirm", id=cons["id"])

    # ---- the pallet loading plan
    s.call("print_pallets", project=w.project, what="loading", units=units)     # no plan yet
    st = w.job("load_plan")
    pending = (w.project.get("load") or {}).get("pending") or {}
    assert st["state"] == "done" and pending.get("plan", {}).get("valid"), st.get("error") or pending.get("statement")
    w.act(type="load_decide", decision="perhaps")
    w.act(type="load_decide", decision="reject", reason="not today")
    w.act(type="load_decide", decision="approve")                               # nothing pending any more
    w.job("load_plan")
    done = w.act(type="load_decide", decision="approve")
    assert done["ok"], done
    plan_units = (w.project["load"].get("plan") or {}).get("units", [])
    first = next(u["label"] for u in plan_units if u.get("step") == 1)
    second = next((u["label"] for u in plan_units if u.get("step") == 2), None)
    w.act(type="confirm_load", label="NOWHERE")
    w.act(type="confirm_load")
    if second:
        w.act(type="confirm_load", label=second)                                # out of turn
    done = w.act(type="confirm_load", label=first)
    assert done["ok"] and done["totals"]["pallets_loaded"] == 1, done.get("error")
    w.act(type="confirm_load", label=first)
    if second:
        w.act(type="confirm_load", label=second, actual={"x_cm": 10.0, "y_cm": 5.0, "rotated": True, "on": None})
    w.act(type="pallet_unload", label=first)
    w.act(type="pallet_exception", label=first, reason="damaged")
    w.act(type="pallet_delete", label=first)
    w.job("load_plan")                                                          # a new plan around what is loaded
    w.act(type="load_decide", decision="approve", reason="reloaded")
    s.call("print_pallets", project=w.project, what="loading", units=units)
    s.call("print_pallets", project=w.project, what="labels", units=units)
    s.call("print_pallets", project=w.project, what="labels", labels=[first, "NOWHERE"], units={"length": "cm", "weight": "kg"})
    s.call("print_pallets", project=w.project)
    s.call("print_pallets", project=w.project, what="other")
    s.call("print_pallets", project=w.project, what=5)
    s.call("print_pallets", project=w.project, units=[1])
    s.call("print_pallets", project=w.project, labels="PLT-001")
    s.call("print_pallets", project=w.project, labels=5)
    s.call("print_pallets")
    s.call("print_pallets", project=[1])
    out = s.call("export_pallets_xlsx", project=w.project, units=units)
    assert out["ok"], out
    s.call("export_pallets_xlsx", project=w.project, units={"length": "cm", "weight": "kg"})
    s.call("export_pallets_xlsx", project={**w.project, "name": ""})
    s.call("export_pallets_xlsx", project=w.project, units="metric")
    s.call("export_pallets_xlsx")
    s.call("export_pallets_xlsx", project=[1])
    path = "<WORK>\\pallets.warehousecube"
    saved = s.call("project_save", project={**w.project, "units": units, "plans": [], "remaining": []}, path=path)
    opened = s.call("project_open", path=path)
    assert saved["ok"] and opened["ok"] and opened["project"]["load"]["plan"]["plan"]["valid"], opened.get("error")
    w.act(type="load_clear")
    w.act(type="load_clear")

    # ---- jobs that are refused
    s.call("wh_job_start")
    s.call("wh_job_start", kind="optimize", project=w.project)
    s.call("wh_job_start", kind=5, project=w.project)
    s.call("wh_job_start", kind="load_plan")
    s.call("wh_job_start", kind="load_plan", project={**w.project, "trucks": []})
    s.call("wh_job_start", kind="load_plan", project={**w.project, "active_truck_id": "other"})
    s.call("wh_job_start", kind="load_plan", project=[1])
    s.call("wh_job_start", kind="consolidate", project="p")
    w.job("consolidate", **{"labels": 5})
    started = s.call("wh_job_start", kind="consolidate", project=w.project, request=[1])
    if started.get("ok"):
        s.wait(started["job_id"])
    started = s.call("wh_job_start", kind="consolidate", project={**w.project, "trucks": []},
                     request={"all": True, "strategy": "min_pallets"})
    if started.get("ok"):
        s.wait(started["job_id"])
    s.close()


def s_manifest() -> None:
    """A packing manifest from a file into the pallet workflow, then loading it."""
    s = Session("manifest", random_ids=True)
    exports.datetime = _Clock
    fixtures = ORIGINAL / "frontend" / "e2e" / "fixtures"
    prev = s.call("import_open", filename="pallet-manifest.csv", data_b64=b64((fixtures / "pallet-manifest.csv").read_bytes()))
    done = s.call("import_commit", token=prev["token"], skip_invalid=True)
    assert done["ok"] and done["pallets"], done
    truck = {**M.truck("box_26"), "id": "t1", "name": "Trailer 1"}
    w = Wh(s, {"name": "Manifest", "trucks": [truck], "active_truck_id": "t1", "lines": [], "pallets": [],
               "settings": {"mode": "balanced", "time_limit_s": 600}})
    w.merge(s.call("wh_import", project=w.project, lines=done["lines"], pallets=done["pallets"], mode="replace"))
    assert w.project["pallets"], "the manifest brought no pallets"
    w.state()
    w.merge(s.call("wh_import", project=w.project, lines=done["lines"], pallets=done["pallets"], mode="update"))
    w.merge(s.call("wh_import", project=w.project, lines=done["lines"], pallets=done["pallets"]))
    s.call("wh_import", project=w.project, lines=done["lines"], pallets=done["pallets"], mode="merge")
    s.call("wh_import", project=w.project, lines=done["lines"], pallets=done["pallets"], mode=5)
    s.call("wh_import", project=w.project)
    s.call("wh_import")
    s.call("wh_import", project=w.project, lines=[], pallets=[], mode="update")
    for wrong in ([1], "abc", 5, True):
        s.call("wh_import", project=w.project, lines=wrong, pallets=done["pallets"], mode="update")
        s.call("wh_import", project=w.project, lines=done["lines"], pallets=wrong, mode="update")
        s.call("wh_import", project=wrong, lines=done["lines"], pallets=done["pallets"])
    w.act(type="order_status", orders=["SO-1", "SO-2"], status="packed")
    w.act(type="pallet_status", labels=[p["label"] for p in w.project["pallets"]], status="packed")
    w.act(type="simulate", seed=5)
    st = w.job("consolidate", all=True, strategy="balanced")
    st = w.job("load_plan")
    assert st["state"] == "done", st
    w.act(type="load_decide", decision="approve")
    for u in sorted((w.project["load"].get("plan") or {}).get("units", []), key=lambda u: u.get("step") or 0)[:3]:
        if u.get("step"):
            w.act(type="confirm_load", label=u["label"])
    # the same manifest again while pallets are loaded
    s.call("wh_import", project=w.project, lines=done["lines"], pallets=done["pallets"], mode="replace")
    w.merge(s.call("wh_import", project=w.project, lines=done["lines"], pallets=done["pallets"], mode="update"))
    s.call("export_pallets_xlsx", project=w.project, units={"length": "in", "weight": "lb"})
    s.call("print_pallets", project=w.project, what="loading")
    path = "<WORK>\\manifest.warehousecube"
    s.call("project_save", project={**w.project, "units": {"length": "in", "weight": "lb"}, "plans": [], "remaining": []}, path=path)
    s.call("project_open", path=path)
    s.close()


def s_cancel() -> None:
    """Jobs that are stopped at once: before the search has a plan, by the next job, and a pallet job."""
    s = Session("cancel")
    big = {"trucks": [M.truck()], "lines": M.realistic(3000), "settings": {"mode": "max_cube", "time_limit_s": 1500}}
    a = s.call("optimize_start", **big)
    s.call("job_cancel", job_id=a["job_id"])
    s.call("job_status", job_id=a["job_id"])
    s.call("job_cancel", job_id=a["job_id"])
    b = s.call("optimize_start", **big)
    c = s.call("optimize_start", **big)              # a new optimization replaces the one that runs
    s.call("job_status", job_id=b["job_id"])
    s.call("job_cancel", job_id=c["job_id"])
    for kind in ("load_plan", "consolidate"):
        d = s.call("wh_job_start", kind=kind, project=wh_project(), request={"all": True, "strategy": "min_pallets"})
        s.call("job_cancel", job_id=d["job_id"])
        s.call("job_status", job_id=d["job_id"])
    s.close()


# ------------------------------------------------------------------- the job runner by itself
def jobs_outcome(fn):
    try:
        return {"result": fn()}
    except P.PlanError as e:
        return {"refused": str(e)}
    except (KeyError, TypeError, ValueError) as e:
        return {"fault": "request", "type": type(e).__name__, "message": str(e)}
    except Exception as e:  # noqa: BLE001
        return {"fault": "internal", "type": type(e).__name__, "message": str(e)}


def brief_event(kind: str, payload: dict) -> dict:
    """An event of a running job. The fraction of the stage that tries other loading orders is read off the clock."""
    out = {"kind": kind, **copy.deepcopy(payload)}
    if kind == "progress" and "other loading orders" in out.get("stage", ""):
        out["fraction"] = None
    return out


def s_jobs() -> None:
    print("jobs", flush=True)
    t = M.truck("box_26")
    multi = {"mode": "quick", "planning": "multi", **LONG}
    freight = [M.line("PAL-A", 121.92, 101.6, 150.0, 20, 300.0, freight_type="pallet", rotation="upright", stackable=False),
               M.line("BOX", 60.0, 40.0, 40.0, 120, 11.0), M.line("BAD", None, 10, 10, 3)]
    first = jobs.run(jobs.prepare({"trucks": [t], "lines": small(), "settings": {"mode": "quick", **LONG}}), lambda k, p: None)
    plan = first["plans"][0]
    locked = [p["step"] for p in plan["placements"] if not p["on"]][:6]
    requests = [
        ("single quick", {"trucks": [t], "lines": small() + [M.line("BAD", None, 10, 10, 3)], "settings": {"mode": "quick", **LONG}}, True),
        ("single balanced", {"trucks": [t, M.truck("pup_28")], "lines": small(), "settings": {"mode": "balanced", **LONG}}, True),
        ("single maximum cube", {"trucks": [t], "lines": small(), "settings": {"mode": "max_cube", "time_limit_s": 1500}}, True),
        ("multi in order", {"trucks": [M.truck("box_26", id="a", name="A"), M.truck("pup_28", id="b", name="B")],
                            "lines": freight, "settings": multi}, True),
        ("multi automatic", {"trucks": [M.truck("box_26", id="p", name="Box")], "lines": freight,
                             "settings": {**multi, "auto_allocate": True, "auto_truck_id": "p"}}, True),
        ("multi automatic limited", {"trucks": [M.truck("box_26", id="p", name="")], "lines": freight,
                                     "settings": {**multi, "auto_allocate": True, "max_trucks": 2}}, True),
        ("multi nothing fits", {"trucks": [M.truck("box_26", id="x", name="X")],
                                "lines": [M.line("HUGE", 2500, 100, 100, 2, 5.0)],
                                "settings": {**multi, "auto_allocate": True}}, True),
        ("keep", {"trucks": [t], "lines": small(), "settings": {"mode": "quick", **LONG}, "keep": {"plan": plan, "steps": locked}}, True),
        ("keep whole numbers as text", {"trucks": [t], "lines": small(), "settings": {"mode": "quick", **LONG},
                                        "keep": {"plan": plan, "steps": [str(n) for n in locked]}}, False),
        ("no trucks", {"trucks": [], "lines": small()}, False),
        ("no request", {}, False),
        ("trucks a number", {"trucks": 5, "lines": small()}, False),
        ("trucks text", {"trucks": "ab", "lines": small()}, False),
        ("trucks a record", {"trucks": {"a": 1}, "lines": small()}, False),
        ("lines of numbers", {"trucks": [t], "lines": [5]}, False),
        ("settings a list", {"trucks": [t], "lines": small(), "settings": [1]}, False),
        ("keep a list", {"trucks": [t], "lines": small(), "keep": [1]}, False),
        ("keep steps text", {"trucks": [t], "lines": small(), "keep": {"plan": plan, "steps": ["x"]}}, False),
        ("keep without placements", {"trucks": [t], "lines": small(), "keep": {"plan": {**plan, "placements": None}, "steps": [1]}}, False),
        ("too many units", {"trucks": [t], "lines": [M.line("A", 10, 10, 10, 60000)]}, False),
        ("consolidate", {"kind": "consolidate", "project": wh_project(),
                         "request": {"labels": ["PLT-004", "PLT-005", "PLT-006"], "strategy": "min_pallets"}}, True),
        ("consolidate without a truck", {"kind": "consolidate", "project": {**wh_project(), "trucks": []},
                                         "request": {"all": True, "strategy": "balanced"}}, True),
        ("load plan", {"kind": "load_plan", "project": wh_project(), "request": {}}, True),
        ("load plan without a truck", {"kind": "load_plan", "project": {**wh_project(), "trucks": []}}, False),
        ("load plan of nothing", {"kind": "load_plan"}, False),
        ("another kind", {"kind": "other", "trucks": [t], "lines": small()[:1], "settings": {"mode": "quick", **LONG}}, True),
    ]
    cases = []
    for name, request, run in requests:
        print("  " + name, flush=True)
        prepared = jobs_outcome(lambda: jobs.prepare(copy.deepcopy(request)))
        case = {"name": name, "request": request, "prepared": copy.deepcopy(prepared)}
        if run and "result" in prepared:
            events = []
            ran = jobs_outcome(lambda: jobs.run(prepared["result"], lambda k, p: events.append(brief_event(k, p))))
            for p in (ran.get("result") or {}).get("plans") or []:
                check_search(p)
            case["events"] = events
            case["ran"] = ran
            COUNTS["jobs"] += 1
        cases.append(case)
    lines = [P.normalize_line(x) for x in small() + [M.line("BAD", None, 10, 10, 3), M.line("ZERO", 10, 10, 10, 0)]]
    rest = {"remaining_rows": [jobs.remaining_rows(lines, []), jobs.remaining_rows(lines, [plan]),
                               jobs.remaining_rows(lines, [plan], {"f-CTN": "space", "f-TALL": "payload"}, True),
                               jobs.remaining_rows(lines, [], {"f-CTN": "space"}, True)],
            "finish_message": [jobs.finish_message(lines, [], False), jobs.finish_message(lines, [plan], False),
                               jobs.finish_message(lines, [plan], True), jobs.finish_message(lines, [plan, plan], True),
                               jobs.finish_message([P.normalize_line(M.line("M", 10, 10, 10, 12345))], [], True)],
            "lines": lines, "plan": plan}
    OUT.mkdir(parents=True, exist_ok=True)
    text = json.dumps({"cases": cases, "functions": rest}, separators=(",", ":"))
    with gzip.GzipFile(OUT / "jobs.json.gz", "wb", mtime=0) as f:
        f.write(text.encode("utf-8"))
    print(f"  {len(cases)} cases, {len(text) / 1e6:.2f} MB", flush=True)


SESSIONS = {"basics": s_basics, "import": s_import, "freight": s_freight, "optimize": s_optimize, "multi": s_multi,
            "project": s_project, "desktop": s_desktop, "pallets": s_pallets, "manifest": s_manifest, "cancel": s_cancel, "jobs": s_jobs}


def main() -> None:
    assert os.environ.get("WAREHOUSECUBE_DATA_DIR"), "set WAREHOUSECUBE_DATA_DIR to a fresh temporary folder"
    wanted = sys.argv[1:] or list(SESSIONS)
    t0 = time.time()
    for name in wanted:
        try:
            SESSIONS[name]()
        except Exception:
            traceback.print_exc()
            print(f"session {name} FAILED", flush=True)
            raise
    print(f"{COUNTS['sessions']} sessions, {COUNTS['calls']} calls, {COUNTS['jobs']} jobs, {time.time() - t0:.0f} s")


if __name__ == "__main__":
    import multiprocessing
    multiprocessing.freeze_support()
    main()
