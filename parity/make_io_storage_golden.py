"""Reference results for the project file format, the preferences, the recent-projects list and
the saved trucks (``wcapp/storage.py``).

Run with the original application's interpreter, its ``src`` on the path and the data folder
pointed at a fresh temporary folder, so that nobody's real preferences are touched:

    WAREHOUSECUBE_DATA_DIR=$(mktemp -d) PYTHONPATH=../WarehouseCubeApp/src \
        ../WarehouseCubeApp/.venv/Scripts/python.exe parity/make_io_storage_golden.py [part ...]

Writes ``src/test/resources/golden/io/storage/``. Parts (all when none is named):

* ``presets``   the truck presets the application offers
* ``projects``  real project files with what opening them gives and what saving that gives
* ``cases``     small damaged, foreign and hostile files: every refusal and every notice
* ``folder``    sequences of preference, recent-list and saved-truck operations with the exact
                contents of the files in the data folder after each step

The clock and the random identifiers of ``storage`` are replaced by fixed sequences (the clock
starts at 2026-01-31T12:00:00+00:00 and advances one second per reading; the n-th identifier
is n as eight hexadecimal digits followed by zeros). Both restart before every recorded call.

Every opening is recorded twice. ``full`` is the unchanged original. ``plain`` replaces the two
steps of opening that belong to the pallet arranging and pallet loading modules by fixed
stand-ins (estimating pallet sizes does nothing; a stored pallet loading plan passes unless its
record says ``"test_recheck": "fail"``), so that the result depends on ``storage`` alone.
"""

from __future__ import annotations

import base64
import copy
import json
import os
import shutil
import sys
import tempfile
import time
from datetime import datetime, timedelta, timezone
from pathlib import Path

sys.dont_write_bytecode = True
os.environ["PYTHONDONTWRITEBYTECODE"] = "1"

HERE = Path(__file__).resolve().parent
ORIGINAL = HERE.parent.parent / "WarehouseCubeApp"
OUT = HERE.parent / "src" / "test" / "resources" / "golden" / "io" / "storage"
SAMPLES = Path.home() / "Documents" / "WarehouseCube"
SAMPLE_FILES = [
    "Test case 1 - Home renovation, goal 1600 (stacking as in the file).warehousecube",
    "Test case 2 - Flooring, 80 pallets, stacked.warehousecube",
    "Test case 3 - Mixed bathroom load, 1.3 trucks.warehousecube",
]

if not os.environ.get("WAREHOUSECUBE_DATA_DIR"):
    sys.exit("Set WAREHOUSECUBE_DATA_DIR to a fresh temporary folder first.")

sys.path.insert(0, str(ORIGINAL / "tests"))

from wcapp import loadplan, palletize, storage  # noqa: E402
from wcapp import planner as P  # noqa: E402

FORMAT = storage.PROJECT_FORMAT


# ------------------------------------------------------------------- fixed clock and identifiers
class _Clock:
    start = datetime(2026, 1, 31, 12, 0, 0, tzinfo=timezone.utc)
    n = 0

    @classmethod
    def now(cls, tz=None):
        cls.n += 1
        return cls.start + timedelta(seconds=cls.n - 1)


class _Id:
    def __init__(self, n):
        self.hex = f"{n:08x}" + "0" * 24


class _Uuid:
    n = 0

    @classmethod
    def uuid4(cls):
        cls.n += 1
        return _Id(cls.n)


storage.datetime = _Clock
storage.uuid = _Uuid


def restart():
    _Clock.n = 0
    _Uuid.n = 0


_REAL = {"refresh": palletize.refresh, "recheck": loadplan.recheck}


def hooks(mode: str):
    if mode == "plain":
        palletize.refresh = lambda project, labels=None: 0
        loadplan.recheck = lambda record: record.get("test_recheck") != "fail"
    else:
        palletize.refresh = _REAL["refresh"]
        loadplan.recheck = _REAL["recheck"]


# ----------------------------------------------------------------------------- recording
def outcome(fn):
    restart()
    try:
        return fn()
    except storage.ProjectError as e:
        return {"error": str(e)}
    except P.PlanError as e:
        return {"plan_error": str(e)}
    except Exception as e:  # noqa: BLE001 - what the caller of storage would see
        return {"crash": type(e).__name__, "message": str(e)}


def b64(data: bytes) -> str:
    return base64.b64encode(data).decode("ascii")


def opened(data: bytes) -> dict:
    """Open, then save what was opened."""
    def run():
        project, notes = storage.load_project_bytes(data)
        return {"project": project, "notes": notes}
    out = outcome(run)
    if "project" in out:
        saved = outcome(lambda: {"b64": b64(storage.project_bytes(copy.deepcopy(out["project"])))})
        out["saved"] = saved
    return out


def both(data: bytes) -> dict:
    hooks("plain")
    plain = opened(data)
    hooks("full")
    full = opened(data)
    hooks("plain")
    same = json.dumps(plain) == json.dumps(full)
    return {"plain": plain, "full": None if same else full, "full_same": same}


def write_json(path: Path, value) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(value, indent=1), encoding="utf-8")


# ------------------------------------------------------------------------------- presets
def part_presets():
    write_json(OUT / "presets.json", {
        "presets": storage.presets(),
        "constants": {
            "PROJECT_FORMAT": storage.PROJECT_FORMAT, "PROJECT_VERSION": storage.PROJECT_VERSION,
            "PROJECT_EXTENSION": storage.PROJECT_EXTENSION, "MAX_PROJECT_BYTES": storage.MAX_PROJECT_BYTES,
            "MAX_RECENT": storage.MAX_RECENT, "DEFAULT_PREFS": storage.DEFAULT_PREFS,
            "LENGTH_UNITS": storage.LENGTH_UNITS, "WEIGHT_UNITS": storage.WEIGHT_UNITS,
            "PRESET_ORDER": [list(x) for x in storage.PRESET_ORDER],
            "app_version": storage.__version__, "engine_version": storage.ENGINE_VERSION,
        }})
    print("presets:", len(storage.presets()))


# ------------------------------------------------------------------------------ projects
def api_call(api, method, **params):
    return json.loads(api.call(method, json.dumps(params)))


def api_wait(api, job_id, timeout=600):
    end = time.time() + timeout
    while time.time() < end:
        st = api_call(api, "job_status", job_id=job_id)
        if st["state"] != "running":
            return st
        time.sleep(0.1)
    raise AssertionError("the job did not finish")


def build_api_projects(work: Path) -> dict[str, bytes]:
    """Projects made the way the interface makes them, saved by the original."""
    import manifests as M
    import pallet_scenarios as S
    from wcapp.api import Api

    api = Api(desktop=False, output_dir=str(work / "out"))
    files: dict[str, bytes] = {}
    try:
        def save(name, project):
            path = str(work / (name + ".warehousecube"))
            r = api_call(api, "project_save", project=project, path=path)
            assert r.get("saved") == path, r
            files[name] = Path(path).read_bytes()

        # ---- a truck plan with freight that could not be planned (as the storage tests build it)
        settings = P.normalize_settings({"mode": "quick"})
        truck = P.normalize_truck(M.truck())
        lines = [P.normalize_line(d) for d in M.overflow()] + [P.normalize_line(M.line("BAD", None, 10, 10, 2))]
        good = [line for line in lines if P.plannable(line)]
        plan = P.plan_truck(truck, good, settings, hash_value=P.input_hash([truck], lines, settings))
        v1 = {"format": FORMAT, "version": 1, "name": "Test load", "units": {"length": "in", "weight": "lb"},
              "trucks": [truck], "active_truck_id": truck["id"], "lines": lines, "settings": settings, "plans": [plan],
              "remaining": [{"line_id": lines[-1]["id"], "count": 2, "reason": "missing_info", "reason_text": "x"}],
              "import_info": {"filename": "m.xlsx"}}
        save("api-truck-plan", {k: v for k, v in v1.items() if k not in ("format", "version")})

        # ---- small loads, which the edited files below are made from
        small_lines = [P.normalize_line(d) for d in (
            M.line("PAL", 121.92, 101.6, 127.0, 6, 430.0, freight_type="pallet", rotation="upright", max_stack=2,
                   max_load_kg=450.0),
            M.line("BOX", 60.0, 40.0, 40.0, 24, 11.0), M.line("TV", 139.7, 20.32, 86.36, 4, 21.8, rotation="upright",
                                                              stackable=False, fragile=True),
            M.line("BAD", None, 10, 10, 2))]
        good = [line for line in small_lines if P.plannable(line)]
        plan = P.plan_truck(truck, good, settings, hash_value=P.input_hash([truck], small_lines, settings))
        assert plan["valid"] and len(plan["placements"]) == 34
        small = {"format": FORMAT, "version": 1, "name": "Small load", "units": {"length": "in", "weight": "lb"},
                 "trucks": [truck], "active_truck_id": truck["id"], "lines": small_lines, "settings": settings,
                 "plans": [plan],
                 "remaining": [{"line_id": small_lines[-1]["id"], "count": 2, "reason": "missing_info", "reason_text": "x"}],
                 "import_info": {"filename": "m.xlsx"}}
        # files of the first format version: no packing status, no pallets
        files["v1-small"] = json.dumps(small, separators=(",", ":")).encode("utf-8")
        files["v1-small-indented-bom"] = b"\xef\xbb\xbf" + json.dumps(small, indent=2, ensure_ascii=False).encode("utf-8")
        save("small-truck-plan", {k: v for k, v in small.items() if k not in ("format", "version")})
        box = M.truck("box_26", id="x", name="X")
        tight = [M.line("C1", 120.0, 100.0, 110.0, 30, 300.0, stackable=False), M.line("C2", 80.0, 60.0, 50.0, 40, 22.0)]
        job = api_call(api, "optimize_start", trucks=[box, M.truck("pup_28", id="y", name="Y")], lines=tight,
                       settings={"mode": "quick", "planning": "multi"})
        result = api_wait(api, job["job_id"])["result"]
        assert len(result["plans"]) == 2 and all(p["valid"] for p in result["plans"]), result.get("message")
        save("small-two-trucks", {"name": "Small, two trucks", "units": {"length": "cm", "weight": "kg"},
                                  "trucks": [box, M.truck("pup_28", id="y", name="Y")], "active_truck_id": "y",
                                  "lines": tight, "settings": result["plans"][0]["settings"], "plans": result["plans"],
                                  "remaining": result["remaining"], "import_info": None})

        # ---- two trucks loaded one after the other, through the job interface
        trucks = [M.truck(id="a", name="A"), M.truck("pup_28", id="b", name="B")]
        job = api_call(api, "optimize_start", trucks=trucks, lines=M.overflow(),
                       settings={"mode": "quick", "planning": "multi"})
        result = api_wait(api, job["job_id"])["result"]
        assert len(result["plans"]) == 2 and all(p["valid"] for p in result["plans"])
        multi = {"name": "Two trucks \u2013 Ünïcode \U0001F69A", "units": {"length": "cm", "weight": "kg"}, "trucks": trucks,
                 "active_truck_id": "b", "lines": M.overflow(), "settings": result["plans"][0]["settings"],
                 "plans": result["plans"], "remaining": result["remaining"], "import_info": None}
        del multi                                   # the small two-truck load below is the one that is kept

        # ---- pallets in every state, a pallet loading plan that was approved
        p = S.mixed_manifest()
        state = api_call(api, "wh_state", project=p)
        assert state["ok"], state
        done = api_call(api, "wh_apply", project=p, action={"type": "set_packed", "line_ids": ["f-D"], "qty": 9})
        p = {**p, **done["project"]}
        job = api_call(api, "wh_job_start", kind="load_plan", project=p)
        st = api_wait(api, job["job_id"])
        assert st["state"] == "done", st
        p = {**p, **st["result"]["project"]}
        assert p["load"]["pending"]["plan"]["valid"]
        save("api-pallets-pending", {**p, "name": "Pallets, plan waiting for approval"})
        ok = api_call(api, "wh_apply", project=p, action={"type": "load_decide", "decision": "approve"})
        assert ok["ok"], ok
        p = {**p, **ok["project"]}
        assert p["load"]["plan"]["plan"]["valid"]
        save("api-pallets-approved", {**p, "name": "Pallets, approved loading plan"})

        # ---- partly filled pallets with a consolidation plan, proposed and then approved
        partial = S.partial_pallets(seed=3, n=6)
        job = api_call(api, "wh_job_start", kind="consolidate", project=partial,
                       request={"all": True, "strategy": "min_pallets"})
        st = api_wait(api, job["job_id"])
        assert st["state"] == "done" and st["result"]["kind"] == "consolidate", st
        partial = {**partial, **st["result"]["project"]}
        cid = partial["consolidations"][-1]["id"]
        save("api-consolidation-proposed", {**partial, "name": "Consolidation proposed"})
        ok = api_call(api, "wh_apply", project=partial,
                      action={"type": "consolidation_decide", "id": cid, "decision": "approve"})
        assert ok["ok"], ok
        partial = {**partial, **ok["project"]}
        # the same project also carries a truck plan and a pallet loading plan
        job = api_call(api, "wh_job_start", kind="load_plan", project=partial)
        st = api_wait(api, job["job_id"])
        assert st["state"] == "done", st
        partial = {**partial, **st["result"]["project"]}
        save("api-consolidation-approved-with-load", {**partial, "name": "Consolidation approved, load pending"})
    finally:
        api.shutdown()
    return files


def tampered(files: dict[str, bytes]) -> dict[str, bytes]:
    """Files that were edited outside the application."""
    out: dict[str, bytes] = {}

    def doc(name):
        return json.loads(files[name])

    def put(name, d):
        out[name] = json.dumps(d).encode("utf-8")

    d = doc("small-truck-plan")
    d["plans"][0]["placements"][2]["x"] += 30
    d["plans"][0]["valid"] = True
    put("edited-one-plan-moved", d)

    d = doc("small-two-trucks")
    for plan in d["plans"]:
        plan["placements"][1]["z"] += 55.5
        plan["valid"] = True
    put("edited-two-plans-moved", d)

    d = doc("small-truck-plan")
    d["plans"][0]["placements"][0]["line"] = 999
    put("edited-one-plan-unreadable", d)

    d = doc("small-two-trucks")
    d["plans"][0]["placements"][0]["line"] = 999
    del d["plans"][1]["summary"]
    d["plans"] += [None, "text", {"placements": []}]
    put("edited-five-plans-unreadable", d)

    d = doc("small-two-trucks")
    d["plans"][0]["truck"]["length_cm"] = -5          # readable, but the truck cannot be planned
    d["plans"][1]["placements"][3]["h"] = 0           # a placement without a size
    put("edited-plans-refused-by-the-check", d)

    d = doc("small-truck-plan")                          # one moved, one unreadable, one good
    good = copy.deepcopy(d["plans"][0])
    moved = copy.deepcopy(d["plans"][0])
    moved["placements"][4]["y"] += 11
    broken = copy.deepcopy(d["plans"][0])
    broken["placements"] = "none"
    d["plans"] = [moved, broken, good]
    put("edited-mixed-plans", d)

    d = doc("small-truck-plan")                          # what survives a re-check and what is worked out again
    plan = d["plans"][0]
    plan["edited"] = True
    plan["notes"] = ["Adjusted by hand.", "A second note"]
    plan["summary"]["result_statement"] = "A statement somebody typed"
    plan["summary"]["runtime_s"] = 12.5
    plan["summary"]["strategy"] = "typed strategy"
    plan["summary"]["variants_run"] = 7
    plan["summary"]["variants_total"] = 9
    put("edited-flag-and-summary", d)

    d = doc("small-truck-plan")
    plan = d["plans"][0]
    plan["notes"] = "not a list"
    plan["summary"]["result_statement"] = "Kept: the plan is valid and was not edited"
    for key in ("runtime_s", "strategy", "variants_run", "variants_total"):
        plan["summary"].pop(key, None)
    del plan["placements"][5:9]                        # units taken off: counted as unplaced by hand
    put("edited-units-removed", d)

    d = doc("small-truck-plan")
    d["plans"][0]["summary"]["result_statement"] = 5   # not text: the fresh statement stays
    d["plans"][0]["unit_offsets"] = [0]
    d["plans"][0]["load_number"] = "3"
    put("edited-odd-summary", d)

    d = doc("api-pallets-approved")                    # a pallet loading plan that no longer passes
    rows = d["load"]["plan"]["plan"]["placements"]
    rows[1]["x"] = rows[0]["x"]
    rows[1]["y"] = rows[0]["y"]
    rows[1]["z"] = rows[0]["z"]
    d["load"]["plan"]["plan"]["valid"] = True
    put("edited-pallet-plan-moved", d)

    d = doc("api-pallets-pending")
    d["load"]["pending"]["plan"]["placements"][0]["line"] = 999
    put("edited-pending-pallet-plan-unreadable", d)

    d = doc("api-pallets-approved")                    # both records marked for the stand-in
    d["load"]["pending"] = copy.deepcopy(d["load"]["plan"])
    d["load"]["plan"]["test_recheck"] = "fail"
    d["load"]["pending"]["test_recheck"] = "fail"
    put("marked-both-pallet-plans-fail", d)

    d = doc("api-pallets-approved")                    # pallet records that contradict the freight list
    d["pallets"][0]["contents"][0]["count"] = 500
    d["pallets"][1]["label"] = d["pallets"][2]["label"].lower() + "  "
    d["pallets"].append({"label": "", "contents": []})
    d["pallets"].append("not a pallet")
    d["lines"][0]["qty_packed"] = 1
    put("edited-pallets-contradict", d)

    d = doc("api-consolidation-proposed")
    d["consolidations"] += [{"id": "", "status": "proposed"}, {"id": "x", "status": "unknown"}, 5,
                            {"id": "kept", "status": "rejected", "anything": [1, 2.0, None]}]
    d["pallets"][0]["stacked_on"] = d["pallets"][1]["label"]
    d["pallets"][1]["stacked_on"] = d["pallets"][2]["label"]
    d["pallets"][3]["stacked_on"] = d["pallets"][3]["label"]
    d["pallets"][4]["stacked_on"] = "no such pallet"
    put("edited-consolidations-and-stacks", d)
    return out


def part_projects():
    work = Path(tempfile.mkdtemp(prefix="wc-storage-golden-"))
    try:
        files = build_api_projects(work)
    finally:
        shutil.rmtree(work, ignore_errors=True)
    files.update(tampered(files))
    for name in SAMPLE_FILES:
        files["sample " + Path(name).stem] = (SAMPLES / name).read_bytes()
    folder = OUT / "projects"
    if folder.exists():
        shutil.rmtree(folder)
    folder.mkdir(parents=True)
    index = []
    for n, (name, data) in enumerate(files.items(), start=1):
        stem = f"p{n:02d}"
        (folder / f"{stem}.warehousecube").write_bytes(data)
        r = both(data)
        entry = {"name": name, "file": f"{stem}.warehousecube", "full_same": r["full_same"]}
        for mode in ("plain", "full"):
            res = r[mode]
            if res is None:
                continue
            saved = res.pop("saved", None)
            (folder / f"{stem}.{mode}.json").write_text(json.dumps(res, separators=(",", ":")), encoding="utf-8")
            entry[mode] = f"{stem}.{mode}.json"
            if saved is not None and "b64" in saved:
                (folder / f"{stem}.{mode}.saved").write_bytes(base64.b64decode(saved["b64"]))
                entry[mode + "_saved"] = f"{stem}.{mode}.saved"
            elif saved is not None:
                entry[mode + "_saved_outcome"] = saved
        notes = r["plain"].get("notes")
        full_notes = (r["full"] or r["plain"]).get("notes")
        print(f"  {stem} {name}: {len(data)} bytes, full_same={r['full_same']}, notes plain={notes} full={full_notes}"
              + (f" outcome={ {k: v for k, v in r['plain'].items() if k != 'project'} }" if "project" not in r["plain"] else ""))
        index.append(entry)
    write_json(folder / "index.json", index)
    print("projects:", len(index))


# --------------------------------------------------------------------------------- cases
TRUCK = {"id": "t-1", "name": "Van", "preset": None, "verified": True, "length_cm": 1600.2, "width_cm": 251.46,
         "height_cm": 274.32, "max_payload_kg": 20411.66, "door_width_cm": 248.92, "door_height_cm": 269.24}


def LINE(key, qty=4, **more):
    return {"id": "f-" + key, "sku": key, "name": "Carton " + key, "length_cm": 60.0, "width_cm": 40.0, "height_cm": 30.0,
            "weight_kg": 10.0, "quantity": qty, **more}


def BASE(**more):
    return {"format": FORMAT, "version": 2, "trucks": [dict(TRUCK)], "lines": [LINE("A"), LINE("B", 6)], **more}


def PLAN(**more):
    """The least that counts as a stored plan."""
    return {"id": "p-stored", "placements": [{"line": 0, "x": 0, "y": 0, "z": 0, "l": 60, "w": 40, "h": 30}], "lines": [LINE("A")],
            "unplaced": [], "summary": {}, "truck": dict(TRUCK), **more}


def PLACED(**more):
    row = {"line": 0, "x": 0, "y": 0, "z": 0, "l": 60, "w": 40, "h": 30}
    row.update(more)
    return row


def case_list() -> list[tuple[str, bytes]]:
    c: list[tuple[str, bytes]] = []

    def raw(name, data: bytes):
        c.append((name, data))

    def text(name, s: str):
        c.append((name, s.encode("utf-8")))

    def doc(name, d):
        c.append((name, json.dumps(d).encode("utf-8")))

    # ---- not a project at all
    raw("empty file", b"")
    raw("not json", b"not json")
    raw("blanks only", b"  \r\n\t ")
    text("a list", "[]")
    text("null", "null")
    text("a number", "5")
    text("a text", '"warehousecube-project"')
    text("true", "true")
    text("empty object", "{}")
    doc("another format", {"format": "something-else"})
    doc("format is a number", {"format": 5, "version": 2, "trucks": [], "lines": []})
    doc("format in another case", {"format": FORMAT.upper(), "version": 2, "trucks": [], "lines": []})
    raw("invalid utf-8", b'\xff\xfe{"format": "warehousecube-project"}')
    raw("utf-16", json.dumps(BASE()).encode("utf-16"))
    raw("latin-1 text inside", b'{"format": "warehousecube-project", "version": 2, "trucks": [], "lines": [], "name": "caf\xe9"}')
    raw("truncated utf-8 sequence", json.dumps(BASE(name="x")).encode("utf-8")[:-1] + b"\xc3")
    raw("encoded surrogate", b'{"format": "warehousecube-project", "version": 2, "trucks": [], "lines": [], "name": "\xed\xa0\x80"}')
    raw("overlong encoding", b'{"format": "warehousecube-project", "version": 2, "trucks": [], "lines": [], "name": "\xc0\xaf"}')
    text("truncated json", json.dumps(BASE())[:-7])
    text("trailing text", json.dumps(BASE()) + " x")
    text("two documents", json.dumps(BASE()) + json.dumps(BASE()))
    text("single quotes", "{'format': 'warehousecube-project'}")
    text("trailing comma", '{"format": "warehousecube-project", "version": 2, "trucks": [], "lines": [],}')
    text("a comment", '{"format": "warehousecube-project", /* x */ "version": 2, "trucks": [], "lines": []}')
    text("leading zero number", '{"format": "warehousecube-project", "version": 02, "trucks": [], "lines": []}')
    text("a tab inside a text", '{"format": "warehousecube-project", "version": 2, "trucks": [], "lines": [], "name": "a\tb"}')
    text("a line break inside a text", '{"format": "warehousecube-project", "version": 2, "trucks": [], "lines": [], "name": "a\nb"}')
    text("bad escape", '{"format": "warehousecube-project", "version": 2, "trucks": [], "lines": [], "name": "a\\qb"}')
    text("bad unicode escape", '{"format": "warehousecube-project", "version": 2, "trucks": [], "lines": [], "name": "a\\u12G4"}')
    text("number with a plus", '{"format": "warehousecube-project", "version": +2, "trucks": [], "lines": []}')
    text("number ending in a point", '{"format": "warehousecube-project", "version": 2., "trucks": [], "lines": []}')
    text("hexadecimal number", '{"format": "warehousecube-project", "version": 0x2, "trucks": [], "lines": []}')
    raw("byte order mark", b"\xef\xbb\xbf" + json.dumps(BASE(name="With a mark")).encode("utf-8"))
    raw("two byte order marks", b"\xef\xbb\xbf\xef\xbb\xbf" + json.dumps(BASE()).encode("utf-8"))
    text("surrounding blanks", "\r\n  " + json.dumps(BASE(name="Blanks around"), indent=4) + "\n\n")
    text("repeated keys", '{"format": "x", "version": 2, "name": "first", "trucks": [], "lines": [], '
                          '"format": "warehousecube-project", "name": "second"}')
    text("escapes and unicode",
         '{"format": "warehousecube-project", "version": 2, "trucks": [], "lines": [], '
         '"name": "Qu\\u00e9bec \\ud83d\\ude9a \\" \\\\ \\/ \\b\\f\\n\\r\\t \u00fc \U0001F4E6 \\ud800 end"}')

    # ---- the version number
    for name, value in (("missing", None), ("null", "null"), ("zero", "0"), ("negative", "-1"), ("text", '"2"'),
                        ("float one", "1.0"), ("float two and a half", "2.5"), ("false", "false"), ("true", "true"),
                        ("one", "1"), ("two", "2"), ("three", "3"), ("ninety-nine", "99"),
                        ("huge", "123456789012345678901234567890"), ("huge negative", "-123456789012345678901234567890"),
                        ("a list", "[2]"), ("exponent", "2e0"), ("not a number", "NaN"), ("infinite", "Infinity")):
        v = "" if value is None else f'"version": {value}, '
        text("version " + name, '{"format": "warehousecube-project", ' + v + '"trucks": [], "lines": []}')

    # ---- trucks and lines must be lists of records
    for key in ("trucks", "lines"):
        for name, value in (("missing", None), ("null", None), ("text", "x"), ("object", {}), ("number", 0)):
            d = BASE()
            if name == "missing":
                del d[key]
            else:
                d[key] = value
            doc(f"{key} {name}", d)
    doc("both missing", {"format": FORMAT, "version": 1})
    doc("a truck that is a number", BASE(trucks=[1]))
    doc("a line that is a text", BASE(lines=["x"]))
    doc("a truck that is null among trucks", BASE(trucks=[dict(TRUCK), None]))
    doc("a line that is a list", BASE(lines=[LINE("A"), []]))
    doc("empty truck and line records", BASE(trucks=[{}], lines=[{"id": "only"}]))
    doc("two lines with one identifier", BASE(lines=[LINE("A"), LINE("A", 2)]))
    doc("identifiers equal after trimming", BASE(lines=[LINE("A"), {**LINE("B"), "id": "  f-A "}]))
    doc("identifier numbers", BASE(lines=[{**LINE("A"), "id": 7}, {**LINE("B"), "id": "7"}]))

    # ---- settings that cannot be read
    for name, s in (("unknown mode", {"mode": "warp"}), ("unknown objective", {"objective": "nothing"}),
                    ("time limit too short", {"time_limit_s": 0.1}), ("time limit too long", {"time_limit_s": 5000}),
                    ("time limit text", {"time_limit_s": "soon"}), ("time limit true", {"time_limit_s": True}),
                    ("support too low", {"min_support": 0.2}), ("reach negative", {"reach_limit_cm": -1}),
                    ("ratio zero", {"weight_guard_ratio": 0}), ("planning unknown", {"planning": "many"}),
                    ("max trucks text", {"max_trucks": "lots"})):
        doc("settings " + name, BASE(settings=s))
    doc("settings a list", BASE(settings=[1, 2]))
    doc("settings a text", BASE(settings="quick"))
    doc("settings null", BASE(settings=None))
    doc("settings good", BASE(settings={"mode": "quick", "time_limit_s": "30", "min_support": "0.8", "max_trucks": 500,
                                        "stack_rules": [{"lower": " a ", "upper": "b", "allowed": 1}, {"lower": "", "upper": "x"}],
                                        "unknown": 1, "enforce_access": 0}))

    # ---- trucks: identifiers and names
    doc("trucks without identifiers", BASE(trucks=[{**TRUCK, "id": ""}, {**TRUCK, "id": None, "name": ""}, {**TRUCK, "name": None}]))
    doc("trucks sharing an identifier", BASE(trucks=[dict(TRUCK), dict(TRUCK), {**TRUCK, "id": "t-2", "name": ""}, dict(TRUCK)],
                                             active_truck_id="t-2"))
    doc("truck identifier numbers", BASE(trucks=[{**TRUCK, "id": 5, "name": 7}], active_truck_id="5"))
    doc("truck with odd values", BASE(trucks=[{"id": "odd", "length_cm": "abc", "width_cm": "250", "height_cm": True,
                                               "axle_count": "3", "verified": "yes", "note": 12, "unknown": 1,
                                               "structures": [{"name": "Wheel box", "kind": "", "x_cm": "10", "length_cm": 50,
                                                               "width_cm": "x", "height_cm": 30, "bears_load": 1}]}]))
    doc("truck structures that are not records", BASE(trucks=[{**TRUCK, "structures": [5]}]))
    doc("no trucks no lines", {"format": FORMAT, "version": 2, "trucks": [], "lines": []})
    doc("no trucks with an active truck", {"format": FORMAT, "version": 2, "trucks": [], "lines": [], "active_truck_id": "t-1"})

    # ---- name, units, active truck, import information
    for name, value in (("missing", "<missing>"), ("empty", ""), ("null", None), ("zero", 0), ("number", 5), ("float", 1.5),
                        ("whole float", 2.0), ("large float", 1e22), ("small float", 1.5e-7), ("true", True),
                        ("false", False), ("list", ["a", 1, 2.5, None, True, {"k": "it's"}]), ("empty list", []),
                        ("object", {"a": 1, "b": 'say "hi"', "c": "both ' and \"", "d": "line\nbreak\t\\ \x7f \u00e9 \U0001F600"}),
                        ("blanks", "  padded  "), ("long", "N" * 250),
                        ("long with wide characters", ("\U0001F69A" * 150) + ("z" * 100)),
                        ("exactly 200", "x" * 200), ("201", "y" * 201)):
        d = BASE()
        if value != "<missing>":
            d["name"] = value
        doc("name " + name, d)
    text("name not a number", json.dumps(BASE())[:-1] + ', "name": NaN}')
    text("name infinite", json.dumps(BASE())[:-1] + ', "name": -Infinity}')
    text("name huge whole number", json.dumps(BASE())[:-1] + ', "name": 123456789012345678901234567890}')
    for name, value in (("missing", "<missing>"), ("metric", {"length": "cm", "weight": "kg"}), ("feet", {"length": "ft"}),
                        ("only weight", {"weight": "kg"}), ("unknown", {"length": "yd", "weight": "st"}),
                        ("upper case", {"length": "CM", "weight": "KG"}), ("numbers", {"length": 1, "weight": 2}),
                        ("lists", {"length": ["cm"], "weight": {"a": 1}}), ("a list", ["cm", "kg"]), ("a text", "cm"),
                        ("null", None), ("millimetres", {"length": "mm", "weight": "lb", "extra": 1}),
                        ("metres", {"length": "m"})):
        d = BASE()
        if value != "<missing>":
            d["units"] = value
        doc("units " + name, d)
    for name, value in (("known", "t-2"), ("unknown", "nobody"), ("null", None), ("number", 5), ("true", True),
                        ("empty", "")):
        doc("active truck " + name, BASE(trucks=[dict(TRUCK), {**TRUCK, "id": "t-2"}], active_truck_id=value))
    doc("active truck a list", BASE(active_truck_id=["t-1"]))
    doc("active truck an object", BASE(active_truck_id={"id": "t-1"}))
    for name, value in (("object", {"filename": "m.xlsx", "rows": 3, "nested": {"a": [1, 2.0]}}), ("empty object", {}),
                        ("list", [1]), ("text", "m.xlsx"), ("number", 3)):
        doc("import information " + name, BASE(import_info=value))
    doc("unknown keys are left out", BASE(app_version="0.0.1", engine_version="1", saved_at="then", extra={"a": 1}))

    # ---- what could not be loaded
    doc("remaining", BASE(remaining=[
        {"line_id": "f-A", "count": 2, "reason": "missing_info", "reason_text": "replaced by the table"},
        {"line_id": "f-B", "count": "3", "reason": "space"},
        {"line_id": "f-A", "count": 2.7, "reason": "made up", "reason_text": "kept as written"},
        {"line_id": "f-A", "count": True, "reason": "made up"},
        {"line_id": "f-A", "count": " 12 ", "reason": None, "reason_text": 5},
        {"line_id": "f-A", "count": -4, "reason": 7, "reason_text": None},
        {"line_id": "f-A", "count": 0, "reason": 2.5, "reason_text": ["x"]},
        {"line_id": "f-A", "count": 1, "reason": True, "reason_text": {"a": 1}},
        {"line_id": "f-A", "count": 1, "reason": ["space"], "reason_text": "the reason cannot be looked up"},
        {"line_id": "f-A", "count": 1, "reason": {"a": 1}},
        {"line_id": "f-A", "count": None},
        {"line_id": "f-A"},
        {"line_id": "f-A", "count": "many"},
        {"line_id": "f-A", "count": "2.5"},
        {"line_id": "f-A", "count": [1]},
        {"line_id": "f-A", "count": {}},
        {"line_id": "f-A", "count": "1_000", "reason": "time"},
        {"line_id": "f-A", "count": "+7", "reason": "no_truck"},
        {"line_id": "f-A", "count": "-0", "reason": "door"},
        {"line_id": "f-A", "count": "", "reason": "door"},
        {"line_id": "f-A", "count": "\u0663", "reason": "payload"},
        {"line_id": "f-A", "count": 123456789012345678901234567890, "reason": "size"},
        {"line_id": "f-A", "count": 1e20, "reason": "size"},
        {"line_id": "f-A", "count": -2.9, "reason": "size"},
        {"line_id": "nobody", "count": 1, "reason": "space"},
        {"line_id": None, "count": 1}, {"line_id": 5, "count": 1}, {"count": 1},
        "text", 5, None, ["f-A"],
    ] + [{"line_id": "f-B", "count": n, "reason": r} for n, r in enumerate(P.UNPLACED_REASONS)]))
    text("remaining count not a number", json.dumps(BASE())[:-1] + ', "remaining": [{"line_id": "f-A", "count": NaN}, '
                                                                    '{"line_id": "f-B", "count": 1}]}')
    text("remaining count infinite", json.dumps(BASE())[:-1] + ', "remaining": [{"line_id": "f-A", "count": Infinity}]}')
    doc("remaining line identifier a list", BASE(remaining=[{"line_id": ["f-A"], "count": 1}]))
    doc("remaining line identifier an object", BASE(remaining=[{"line_id": {}, "count": 1}]))
    for name, value in (("null", None), ("empty object", {}), ("object", {"f-A": 1}), ("text", "f-A"), ("empty text", ""),
                        ("zero", 0), ("false", False), ("number", 5), ("true", True)):
        doc("remaining " + name, BASE(remaining=value))

    # ---- stored plans: what counts as readable
    for name, value in (("null", None), ("empty", []), ("empty object", {}), ("object", {"a": 1, "b": 2}), ("text", "ab"),
                        ("empty text", ""), ("zero", 0), ("number", 5), ("true", True), ("false", False),
                        ("odd entries", [None, 5, "x", [], {}, True, 1.5])):
        doc("plans " + name, BASE(plans=value))
    shapes = [
        ("least", PLAN()),
        ("placements missing", {k: v for k, v in PLAN().items() if k != "placements"}),
        ("placements an object", PLAN(placements={})), ("placements a text", PLAN(placements="")),
        ("placements null", PLAN(placements=None)), ("placements empty", PLAN(placements=[])),
        ("lines missing", {k: v for k, v in PLAN().items() if k != "lines"}),
        ("lines missing no placements", {k: v for k, v in PLAN(placements=[]).items() if k != "lines"}),
        ("lines null", PLAN(lines=None)), ("lines null no placements", PLAN(lines=None, placements=[])),
        ("lines number", PLAN(lines=5)), ("lines number no placements", PLAN(lines=5, placements=[])),
        ("lines empty", PLAN(lines=[])), ("lines a text", PLAN(lines="abc", placements=[PLACED(line=2)])),
        ("lines a text too short", PLAN(lines="abc", placements=[PLACED(line=3)])),
        ("lines an object", PLAN(lines={"a": 1, "b": 2}, placements=[PLACED(line=1)])),
        ("lines true", PLAN(lines=True)),
        ("summary missing", {k: v for k, v in PLAN().items() if k != "summary"}),
        ("summary a list", PLAN(summary=[])), ("summary null", PLAN(summary=None)),
        ("truck missing", {k: v for k, v in PLAN().items() if k != "truck"}),
        ("truck a text", PLAN(truck="t-1")), ("truck null", PLAN(truck=None)),
        ("unplaced missing", {k: v for k, v in PLAN().items() if k != "unplaced"}),
        ("unplaced null", PLAN(unplaced=None)), ("unplaced empty object", PLAN(unplaced={})),
        ("unplaced object", PLAN(unplaced={"a": 1})), ("unplaced empty text", PLAN(unplaced="")),
        ("unplaced text", PLAN(unplaced="x")), ("unplaced number", PLAN(unplaced=5)), ("unplaced zero", PLAN(unplaced=0)),
        ("unplaced false", PLAN(unplaced=False)),
        ("unplaced good", PLAN(unplaced=[{"line": 0, "count": 1}, {"line": "0"}, {"line": 0.9}, {"line": False}])),
        ("unplaced out of range", PLAN(unplaced=[{"line": 1}])), ("unplaced negative", PLAN(unplaced=[{"line": -1}])),
        ("unplaced without a line", PLAN(unplaced=[{"count": 1}])), ("unplaced a number inside", PLAN(unplaced=[5])),
        ("unplaced null inside", PLAN(unplaced=[None])), ("unplaced line null", PLAN(unplaced=[{"line": None}])),
        ("unplaced line text", PLAN(unplaced=[{"line": "x"}])),
        ("placement a number", PLAN(placements=[5])), ("placement null", PLAN(placements=[None])),
        ("placement a list", PLAN(placements=[[0, 0, 0]])), ("placement a text", PLAN(placements=["line"])),
        ("placement empty", PLAN(placements=[{}])),
    ]
    for name, value in (("text", "0"), ("padded text", " 0 "), ("signed text", "+0"), ("underscore text", "0_0"),
                        ("double underscore text", "0__0"), ("float text", "0.0"), ("exponent text", "0e0"),
                        ("empty text", ""), ("word", "zero"), ("float", 0.9), ("negative float", -0.9), ("whole float", 0.0),
                        ("minus one float", -1.0), ("large float", 1e30), ("true", True), ("false", False), ("null", None),
                        ("list", [0]), ("object", {}), ("negative", -1), ("too large", 1), ("huge", 10 ** 30),
                        ("arabic digit", "\u0660"), ("full width digit", "\uff10"), ("hexadecimal text", "0x0")):
        shapes.append(("line " + name, PLAN(placements=[PLACED(line=value)])))
    shapes.append(("line missing", PLAN(placements=[{k: v for k, v in PLACED().items() if k != "line"}])))
    for name, value in (("text", "1.5"), ("padded text", "  2  "), ("exponent text", "1e3"), ("nan text", "nan"),
                        ("infinite text", "-inf"), ("infinity text", "Infinity"), ("signed nan text", "+NaN"),
                        ("underscore text", "1_0.5_0"), ("point text", "."), ("leading point", ".5"), ("trailing point", "5."),
                        ("exponent only", "e5"), ("hexadecimal text", "0x10"), ("word", "wide"), ("empty text", ""),
                        ("comma text", "1,5"), ("null", None), ("true", True), ("false", False), ("list", [1]),
                        ("object", {}), ("whole", 7), ("negative", -3.5), ("large whole", 10 ** 30),
                        ("arabic digits", "\u0661\u0662"), ("inner blank", "1 5"), ("trailing letter", "1.5f"),
                        ("double sign", "--1")):
        shapes.append(("coordinate " + name, PLAN(placements=[PLACED(w=value)])))
    for k in ("x", "y", "z", "l", "w", "h"):
        shapes.append(("coordinate " + k + " missing", PLAN(placements=[{a: b for a, b in PLACED().items() if a != k}])))
    shapes.append(("second placement bad", PLAN(placements=[PLACED(), PLACED(h=None)])))
    shapes.append(("extra keys are kept", PLAN(anything={"a": [1, 2.0, None]}, edited=1, valid="yes", notes=5,
                                              placements=[PLACED(step=1, unit_id="u", more=[1])])))
    for name, plan in shapes:
        doc("plan " + name, BASE(plans=[plan]))
    doc("plans several readable and not", BASE(plans=[PLAN(), None, PLAN(lines=None), PLAN(placements=[]), "x"]))
    text("plan line infinite", json.dumps(BASE())[:-1] + ', "plans": [' + json.dumps(PLAN())
         .replace('"line": 0', '"line": Infinity') + "]}")
    text("plan line not a number", json.dumps(BASE())[:-1] + ', "plans": [' + json.dumps(PLAN())
         .replace('"line": 0', '"line": NaN') + "]}")
    text("plan coordinate not a number", json.dumps(BASE())[:-1] + ', "plans": [' + json.dumps(PLAN())
         .replace('"x": 0', '"x": NaN') + "]}")
    text("plan coordinate infinite", json.dumps(BASE())[:-1] + ', "plans": [' + json.dumps(PLAN())
         .replace('"x": 0', '"x": -Infinity') + "]}")
    text("plan coordinate huge whole number", json.dumps(BASE())[:-1] + ', "plans": [' + json.dumps(PLAN())
         .replace('"x": 0', '"x": 1' + "0" * 400) + "]}")

    # ---- packing status, pallets, consolidations and the pallet loading plan
    def pal(label, contents, **more):
        return {"label": label, "source": "imported", "packing_status": "packed",
                "contents": [{"line_id": k, "count": n} for k, n in contents.items()], **more}

    doc("version one has no pallets", {"format": FORMAT, "version": 1, "trucks": [dict(TRUCK)],
                                       "lines": [LINE("A", qty_packed=3), LINE("B", 6)]})
    doc("version one with later keys", {"format": FORMAT, "version": 1, "trucks": [dict(TRUCK)],
                                        "lines": [LINE("A", qty_packed=4)], "pallets": [pal("PLT-1", {"f-A": 4})],
                                        "pallet_settings": {"tare_kg": 30}, "load": {"mode": "by_packed", "reserve": 1}})
    doc("pallets good", BASE(lines=[LINE("A", qty_packed=4), LINE("B", 6, qty_packed=6)],
                             pallets=[pal("PLT-1", {"f-A": 4}), pal("PLT-2", {"f-B": 6}, stacked_on="plt-1")]))
    doc("pallets without usable labels", BASE(pallets=[pal("", {}), pal("  ", {"f-A": 1}), pal("Same", {"f-A": 1}),
                                                        pal(" same ", {"f-B": 1}), pal("SAME", {}), {"contents": []}, {}]))
    doc("pallets hold more than the freight list", BASE(pallets=[pal("P1", {"f-A": 3}), pal("P2", {"f-A": 3, "f-B": 60}),
                                                                 pal("P3", {"f-A": 1, "nobody": 2})]))
    doc("pallets not records", BASE(pallets=[5, None, "x", [], pal("Kept", {"f-A": 1})]))
    for name, value in (("null", None), ("object", {"label": "P"}), ("text", "abc"), ("empty", [])):
        doc("pallets " + name, BASE(pallets=value))
    doc("pallet marked empty with boxes", BASE(lines=[LINE("A", qty_packed=4)],
                                               pallets=[pal("E1", {"f-A": 2}, state="empty"), pal("E2", {}, state="empty")]))
    doc("pallet line without a stock number", BASE(lines=[{**LINE("A"), "sku": ""}], pallets=[pal("P1", {"f-A": 9})]))
    doc("packed counts", BASE(lines=[LINE("A", qty_packed=99), LINE("B", 6, qty_packed=-3), LINE("C", 5, qty_packed="2"),
                                     LINE("D", 0, qty_packed=1), LINE("E", None, qty_packed=1), LINE("F", 2.5, qty_packed=2)],
                              pallets=[pal("P1", {"f-B": 2})]))
    doc("consolidations", BASE(consolidations=[{"id": "c1", "status": "proposed"}, {"id": "c2", "status": "approved", "x": 1.5},
                                               {"id": "c3", "status": "confirmed"}, {"id": "c4", "status": "rejected"},
                                               {"id": "c5", "status": "other"}, {"id": "", "status": "proposed"},
                                               {"status": "proposed"}, 5, None, "x"]))
    doc("consolidations more than twenty", BASE(consolidations=[{"id": f"c{n}", "status": "rejected"} for n in range(27)]))
    doc("consolidations an object", BASE(consolidations={"id": "c1", "status": "proposed"}))
    record = {"plan": {}, "units": []}
    doc("load defaults", BASE(load={}))
    doc("load not a record", BASE(load=[1]))
    doc("load odd values", BASE(load={"mode": "sideways", "reserve": "yes", "plan": "x", "pending": {"plan": {}},
                                      "versions": [1, {"n": 1}, None], "events": "text", "unknown": 1}))
    doc("load by packed", BASE(load={"mode": "by_packed", "reserve": 0, "versions": None, "events": None}))
    doc("load many versions and events", BASE(load={"versions": [{"n": n} for n in range(40)],
                                                    "events": [{"n": n} for n in range(320)]}))
    doc("load records that pass", BASE(load={"plan": dict(record), "pending": {**record, "more": 1}}))
    doc("load plan marked to fail", BASE(load={"plan": {**record, "test_recheck": "fail"}}))
    doc("load pending marked to fail", BASE(load={"pending": {**record, "test_recheck": "fail"}}))
    doc("load both marked to fail", BASE(load={"plan": {**record, "test_recheck": "fail"},
                                               "pending": {**record, "test_recheck": "fail"}}))
    doc("pallet settings", BASE(pallet_settings={"tare_kg": 30, "length_cm": "120", "unknown": 1, "max_height_cm": -5}))
    doc("pallet settings a list", BASE(pallet_settings=[1]))
    doc("everything at once", BASE(
        name="Everything", units={"length": "m", "weight": "kg"}, active_truck_id="t-1", settings={"mode": "max_cube"},
        lines=[LINE("A", 10, qty_packed=10), LINE("B", 6, qty_packed=2)],
        plans=[None, PLAN(placements=[PLACED(line=4)])], remaining=[{"line_id": "f-B", "count": 4, "reason": "space"}],
        import_info={"filename": "all.csv"}, pallets=[pal("P1", {"f-A": 20}), pal("p1", {"f-B": 1}), pal("P2", {"f-B": 2})],
        consolidations=[{"id": "c", "status": "approved"}], load={"plan": {**record, "test_recheck": "fail"}}))
    return c


def part_cases():
    cases = []
    seen = set()
    counts = {"error": 0, "crash": 0, "ok": 0, "full_differs": 0}
    messages: dict[str, int] = {}
    for name, data in case_list():
        assert name not in seen, name
        seen.add(name)
        entry = {"name": name, "input_b64": b64(data)}
        r = both(data)
        entry["load"] = r["plain"]
        entry["load_full"] = r["full"]
        entry["full_same"] = r["full_same"]
        counts["full_differs"] += 0 if r["full_same"] else 1
        kind = "error" if "error" in r["plain"] else "crash" if "crash" in r["plain"] else "ok"
        counts[kind] += 1
        for text in ([r["plain"]["error"]] if kind == "error" else r["plain"].get("notes", [])):
            messages[text] = messages.get(text, 0) + 1
        for text in (r["full"] or {}).get("notes", []):
            messages.setdefault(text, 0)
        # the same document through the two other entry points, where it is a JSON object
        try:
            parsed = json.loads(data.decode("utf-8-sig"))
        except ValueError:
            parsed = None
        if isinstance(parsed, dict):
            hooks("plain")

            def clean_only(parsed=parsed):
                project, notes = storage.clean_project(copy.deepcopy(parsed), recheck=False)
                return {"project": project, "notes": notes}

            entry["clean_without_recheck"] = outcome(clean_only)
            entry["bytes"] = outcome(lambda parsed=parsed: {"b64": b64(storage.project_bytes(copy.deepcopy(parsed)))})
        cases.append(entry)
    (OUT / "cases.json").write_text("[\n" + ",\n".join(json.dumps(e, separators=(",", ":")) for e in cases) + "\n]\n",
                                    encoding="utf-8")
    print("cases:", len(cases), counts)
    for text, n in sorted(messages.items()):
        print(f"  {n:4d}  {text}")
    crashes: dict[str, list[str]] = {}
    for e in cases:
        for key in ("load", "clean_without_recheck", "bytes"):
            if key in e and "crash" in e[key]:
                crashes.setdefault(f"{key}: {e[key]['crash']}: {e[key]['message']}", []).append(e["name"])
    for text, names in sorted(crashes.items()):
        print("  CRASH", text, "<-", names)


# -------------------------------------------------------------------------------- folder
def sequences() -> list[tuple[str, list[list]]]:
    van = {"id": "t-pup_28", "name": "x", "preset": None, "verified": True, "length_cm": 833.12, "width_cm": 251.46,
           "height_cm": 269.24, "max_payload_kg": 10205.83, "door_width_cm": 238.76, "door_height_cm": 264.16}
    box = {"length_cm": 792.48, "width_cm": 243.84, "height_cm": 243.84, "max_payload_kg": 4535.92,
           "door_width_cm": 228.6, "door_height_cm": 223.52, "note": "Liftgate", "axle_count": 2,
           "structures": [{"name": "Wheel box", "kind": "obstruction", "x_cm": 300, "y_cm": 0, "z_cm": 0,
                           "length_cm": 90, "width_cm": 30, "height_cm": 25}]}
    f = "<ROOT>\\files\\"
    seq: list[tuple[str, list[list]]] = []

    seq.append(("preferences", [
        ["get_prefs"], ["get_recent"], ["get_custom_trucks"],
        ["set_prefs", {"units": {"length": "cm"}, "theme": "dark", "bogus": 1}],
        ["set_prefs", {"viewer": {"labels": True, "opacity": 0.5}}],
        ["set_prefs", {"viewer": {"camera": [1, 2.5, None], "labels": False, "title": "Qu\u00e9bec \U0001F69A"}}],
        ["set_prefs", {"units": {"weight": "kg"}}],
        ["set_prefs", {"units": {"length": "furlong", "weight": "kg", "extra": 1}}],
        ["set_prefs", {"units": "metric"}],
        ["get_prefs"],
        ["set_prefs", {"units": {"length": "mm"}}],
        ["set_prefs", {"theme": "neon"}],
        ["set_prefs", {"theme": "system"}],
        ["set_prefs", {"theme": None, "viewer": 5}],
        ["set_prefs", {"viewer": {"a": {"deep": 1}}}],
        ["set_prefs", {"viewer": {"a": {"other": 2}}}],
        ["set_prefs", None], ["set_prefs", {}], ["set_prefs", {"recent": [{"path": "x"}], "unknown": {"a": 1}}],
        ["set_prefs", [1]], ["set_prefs", "theme"],
        ["get_prefs"],
    ]))

    seq.append(("preferences file damaged", [
        ["write", "prefs.json", b64(b"not json")], ["get_prefs"], ["get_recent"],
        ["set_prefs", {"theme": "dark"}],
        ["write", "prefs.json", b64(b"[]")], ["get_prefs"], ["get_recent"], ["remove_recent", "x"],
        ["add_recent", f + "a.warehousecube", "A"],
        ["write", "prefs.json", b64(b"[1, 2]")], ["set_prefs", {"theme": "system"}],
        ["write", "prefs.json", b64(b'"text"')], ["get_prefs"], ["get_recent"], ["remove_recent", "x"],
        ["write", "prefs.json", b64(b"5")], ["get_prefs"],
        ["write", "prefs.json", b64(b"null")], ["get_prefs"], ["get_recent"],
        ["write", "prefs.json", b64(b"\xef\xbb\xbf" + b'{"theme": "dark"}')], ["get_prefs"],
        ["write", "prefs.json", b64(b'{"theme": "dark", "name": "caf\xe9"}')], ["get_prefs"],
        ["write", "prefs.json", b64(b"")], ["get_prefs"],
        ["write", "prefs.json", b64(b'{"units": 5, "theme": 7, "viewer": [], "other": 1, "recent": []}')], ["get_prefs"],
        ["set_prefs", {"units": {"length": "ft"}}],
        ["write", "prefs.json", b64(b'{"viewer": {"a": 1}, "theme": "system", "units": {"length": "m", "weight": "kg"}}')],
        ["get_prefs"], ["set_prefs", {"viewer": {"b": 2}}],
        ["write", "prefs.json", b64(b'{"units": {"length": ["in"], "weight": null}, "theme": ["dark"], "viewer": "x"}')],
        ["get_prefs"],
        ["write", "prefs.json", b64(b'{"recent": 5}')], ["get_recent"], ["add_recent", f + "a.warehousecube", "A"],
        ["write", "prefs.json", b64(b'{"recent": null}')], ["get_recent"], ["remove_recent", "x"],
        ["write", "prefs.json", b64(b'{"recent": "abc"}')], ["get_recent"], ["remove_recent", "x"],
        ["write", "prefs.json", b64(b'{"recent": {"path": "x"}}')], ["get_recent"], ["add_recent", f + "a.warehousecube", "A"],
        ["write", "prefs.json", b64(b'{"recent": [{"path": 5}]}')], ["get_recent"],
        ["write", "prefs.json", b64(json.dumps({"recent": [
            {"path": "C:\\nowhere\\Load one.warehousecube"}, {"path": "C:/nowhere/dir.d/archive.tar.gz", "name": ""},
            {"path": "relative.warehousecube", "name": None, "saved_at": 5}, {"path": ".hidden", "saved_at": "then"},
            {"path": "C:\\nowhere\\trailing.", "name": 0}, {"path": "C:\\nowhere\\folder\\"}, {"path": "C:\\"},
            {"path": "C:name.txt"}, {"path": "\\\\server\\share\\deep\\file.name.ext"}, {"path": "..", "name": "Up"},
            {"path": "", "name": "no path"}, {"name": "no path either"}, "text", 5, None, ["x"],
            {"path": "<FILES>\\exists.warehousecube", "name": "Exists", "saved_at": "2026-01-01T00:00:00+00:00", "extra": 1},
            {"path": "eleven.x"}, {"path": "twelve.x"}, {"path": "thirteen.x"}]}).encode())],
        ["get_recent"],
        ["add_recent", f + "a.warehousecube", "A"], ["get_recent"],
    ]))

    seq.append(("recent projects", [
        ["touch", "a.warehousecube"], ["touch", "b.warehousecube"], ["touch", "Sub Folder\\c d.warehousecube"],
        ["add_recent", f + "a.warehousecube", "A"],
        ["add_recent", f + "b.warehousecube", "B"],
        ["add_recent", f + "a.warehousecube", "A again"],
        ["add_recent", "<ROOT>/files/b.warehousecube", "B with forward slashes"],
        ["add_recent", "<ROOT>\\FILES\\A.WAREHOUSECUBE", "A in capitals"],
        ["add_recent", f + "Sub Folder\\..\\Sub Folder\\.\\c d.warehousecube", "C through dots"],
        ["add_recent", f + "missing.warehousecube", "Missing"],
        ["add_recent", f + "No Such Folder\\deeper\\..\\x.warehousecube", "Missing folder"],
        ["add_recent", f + "SUB FOLDER\\New File.warehousecube", "Missing file in an existing folder"],
        ["add_recent", f + "a.warehousecube\\", "Trailing separator"],
        ["add_recent", f + "b.warehousecube", None],
        ["add_recent", f + "b.warehousecube", "Qu\u00e9bec \U0001F69A \"quoted\" \\ back"],
        ["add_recent", f + "b.warehousecube", 5],
        ["get_recent"],
        ["remove_recent", f + "a.warehousecube"],
        ["remove_recent", "<ROOT>/files/b.warehousecube"],
        ["remove_recent", f + "B.warehousecube"],
        ["remove_recent", f + "b.warehousecube"],
        ["remove_recent", "nothing"],
        ["delete", "Sub Folder\\c d.warehousecube"],
        ["get_recent"],
    ] + [["add_recent", f + f"many-{n:02d}.warehousecube", f"Load {n}"] for n in range(13)] + [
        ["get_recent"],
        ["add_recent", f + "many-05.warehousecube", "Load 5 again"],
        ["add_recent", f + "many-01.warehousecube", "Load 1 came back"],
        ["set_prefs", {"theme": "dark"}],
        ["remove_recent", f + "many-12.warehousecube"],
        ["get_recent"], ["get_prefs"],
    ]))

    seq.append(("saved trucks", [
        ["get_custom_trucks"],
        ["save_custom_truck", "Our reefer", van, None],
        ["save_custom_truck", "  City box  ", box, None],
        ["save_custom_truck", "Renamed", van, "c-00000001"],
        ["save_custom_truck", "Own key", {**van, "length_cm": "900", "verified": 0}, "my-key"],
        ["save_custom_truck", "Own key again", box, "my-key"],
        ["save_custom_truck", "L" * 100, van, ""],
        ["save_custom_truck", ("\U0001F69A" * 79) + "ab", van, None],
        ["save_custom_truck", "Qu\u00e9bec", van, None],
        ["save_custom_truck", "", van, None],
        ["save_custom_truck", "   ", van, None],
        ["save_custom_truck", None, van, None],
        ["save_custom_truck", 5, van, None],
        ["save_custom_truck", "Broken", {"length_cm": -1}, None],
        ["save_custom_truck", "Empty", {}, None],
        ["save_custom_truck", "No door", {**van, "door_width_cm": 0}, None],
        ["save_custom_truck", "None", None, None],
        ["save_custom_truck", "Number key", van, 5],
        ["save_custom_truck", "Number key again", van, 5],
        ["save_custom_truck", "Text five", van, "5"],
        ["get_custom_trucks"],
        ["delete_custom_truck", "my-key"],
        ["delete_custom_truck", "nobody"],
        ["delete_custom_truck", 5],
        ["delete_custom_truck", "5"],
        ["delete_custom_truck", None],
        ["get_custom_trucks"],
    ]))

    seq.append(("saved trucks file damaged", [
        ["write", "trucks.json", b64(b"not json")], ["get_custom_trucks"],
        ["save_custom_truck", "After garbage", van, None],
        ["write", "trucks.json", b64(b"{}")], ["get_custom_trucks"],
        ["write", "trucks.json", b64(b'{"key": "k", "truck": {}}')], ["get_custom_trucks"], ["delete_custom_truck", "k"],
        ["write", "trucks.json", b64(b"null")], ["get_custom_trucks"],
        ["write", "trucks.json", b64(b'"text"')], ["get_custom_trucks"],
        ["write", "trucks.json", b64(json.dumps([
            {"key": "a", "label": "Kept", "truck": van}, {"key": "", "label": "No key", "truck": van},
            {"label": "No key at all", "truck": van}, {"key": "b", "label": "Truck is a text", "truck": "van"},
            {"key": "c", "truck": box}, {"key": 5, "label": 7, "truck": {}}, {"key": "d", "label": "", "truck": {"length_cm": "x"}},
            {"key": 1.5, "label": None, "truck": {"unknown": 1}}, {"key": True, "label": ["a"], "truck": {"id": "kept?", "name": "n"}},
            "text", 5, None, [], {"key": "a", "label": "Same key again", "truck": van},
        ]).encode())],
        ["get_custom_trucks"],
        ["save_custom_truck", "Replaces both", box, "a"],
        ["delete_custom_truck", "c"],
        ["write", "trucks.json", b64(b'[{"key": "s", "truck": {"structures": [5]}}]')], ["get_custom_trucks"],
        ["write", "trucks.json", b64(b"\xef\xbb\xbf[]")], ["get_custom_trucks"], ["save_custom_truck", "After a mark", van, None],
    ]))
    return seq


def part_folder():
    recorded = []
    total = 0
    for name, ops in sequences():
        root = Path(tempfile.mkdtemp(prefix="wc-storage-seq-")).resolve()
        data, files = root / "data", root / "files"
        files.mkdir()
        (files / "exists.warehousecube").write_bytes(b"{}")
        os.environ["WAREHOUSECUBE_DATA_DIR"] = str(data)
        escaped = json.dumps(str(root))[1:-1]

        def real(v, root=root, files=files):
            if isinstance(v, str):
                return v.replace("<ROOT>", str(root)).replace("<FILES>", str(files))
            return v

        def shown(v, root=root):
            if isinstance(v, str):
                return v.replace(str(root), "<ROOT>")
            if isinstance(v, list):
                return [shown(x) for x in v]
            if isinstance(v, dict):
                return {k: shown(x) for k, x in v.items()}
            return v

        def file_text(path, escaped=escaped):
            if not path.exists():
                return None
            return b64(path.read_bytes().replace(escaped.encode("ascii"), b"<ROOT>"))

        steps = []
        try:
            for op in ops:
                kind, args = op[0], [real(a) for a in op[1:]]
                if kind == "write":
                    data.mkdir(parents=True, exist_ok=True)
                    content = base64.b64decode(args[1]).replace(b"<FILES>", json.dumps(str(files))[1:-1].encode("ascii"))
                    (data / args[0]).write_bytes(content)
                    result = None
                elif kind == "touch":
                    (files / args[0]).parent.mkdir(parents=True, exist_ok=True)
                    (files / args[0]).write_bytes(b"{}")
                    result = None
                elif kind == "delete":
                    (files / args[0]).unlink()
                    result = None
                else:
                    result = outcome(lambda kind=kind, args=args: getattr(storage, kind)(*args))
                    total += 1
                leftovers = sorted(p.name for p in data.iterdir() if p.name not in ("prefs.json", "trucks.json")) \
                    if data.exists() else []
                assert not leftovers, leftovers
                steps.append({"op": op, "result": shown(result), "prefs_b64": file_text(data / "prefs.json"),
                              "trucks_b64": file_text(data / "trucks.json")})
        finally:
            shutil.rmtree(root, ignore_errors=True)
        recorded.append({"name": name, "steps": steps})
        odd = [(s["op"][0], s["result"]) for s in steps if isinstance(s["result"], dict)
               and ("crash" in s["result"] or "plan_error" in s["result"])]
        print(f"  {name}: {len(steps)} steps")
        for kind, r in odd:
            print("     ", kind, r)
    write_json(OUT / "folder.json", recorded)
    print("folder:", len(recorded), "sequences,", total, "recorded calls")


PARTS = {"presets": part_presets, "projects": part_projects, "cases": part_cases, "folder": part_folder}

if __name__ == "__main__":
    hooks("plain")
    for part in (sys.argv[1:] or list(PARTS)):
        PARTS[part]()
