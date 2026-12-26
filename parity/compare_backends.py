"""Sends the same calls to two running development servers and reports where the answers differ.

One server is the reference application's (``wcapp.devserver``), the other this
program's (``com.warehousecube.app.DevServer``). Both must have a fresh data folder and an output
folder of their own. Run with the reference application's interpreter, its ``src`` and ``tests``
on the path (the synthetic fixtures are taken from there)::

    PYTHONPATH="../WarehouseCubeApp/src;../WarehouseCubeApp/tests" \
        ../WarehouseCubeApp/.venv/Scripts/python.exe parity/compare_backends.py \
        --a http://127.0.0.1:8801 --b http://127.0.0.1:8802 --data <folder with the test cases> \
        --results <folder> [dataset ...]

Datasets: ``tc1 tc2 tc3`` (manifests of the three test cases), ``ex-freight ex-freight-csv
ex-pallets ex-pallets-csv ex-template ex-template-metric`` (the example files),
``fx-no-units fx-pallet-csv`` (browser-test fixtures), ``fx-mixed fx-overflow fx-cartons
fx-no-weights fx-realistic fx-parcels`` (synthetic freight), ``sc-uniform sc-partial sc-mixed
sc-two-dest`` (synthetic pallet scenarios), ``projects`` (every ``.warehousecube`` file of the data
folder), ``edge`` (unusable input). Without names, all of them.

What is compared: every answer, completely. Numbers must be equal exactly, whole numbers and
decimal numbers are told apart. Faults that neither program words itself must be of the same kind;
the runtime's words behind them are listed under ``fault_wordings`` and not counted. Set aside, because they differ from run to run: random identifiers
(matched one to one in the order they first appear in an answer, fingerprints that cover them likewise), time
stamps, ``runtime_s`` / ``elapsed_s`` and the seconds named in a sentence about a search. Saved files
are compared too: projects as documents, CSV and printable pages as text, workbooks through
``xlsx_describe``, PDF through ``pdf_describe``.

Every optimization gets a time limit far above what it needs (600 s, 1500 s for Maximum Cube). A
plan whose search was cut short by the clock on either side is reported as ``cut short`` and its
differences are not counted: such a search depends on the speed of the computer. A pallet loading
plan has a short time box of its own (2.5 s as a rule); when the two plans differ and either search
used 40 % or more of it, the plan is made once more with the longest time the planner allows (20 s)
and that one is compared.

Writes ``<results>/<dataset>.json`` (per aspect: number of comparisons, the differences found) and
prints one line per aspect.
"""

from __future__ import annotations

import argparse
import base64
import copy
import json
import re
import sys
import threading
import time
import urllib.request
from pathlib import Path

HERE = Path(__file__).resolve().parent
REPO = HERE.parent
ORIGINAL = REPO.parent / "WarehouseCubeApp"
sys.path.insert(0, str(HERE))

import pdf_describe  # noqa: E402
import xlsx_describe  # noqa: E402

ID = re.compile(r"\b(f|p|job|imp|con|lp|c|t)-[0-9a-f]{8,12}\b")
STAMP = re.compile(r"\d{4}-\d\d-\d\d[T ]\d\d:\d\d(:\d\d)?(\.\d+)?(\+00:00|Z)?")
SECONDS = re.compile(r"\b\d+(\.\d+)? s\b")
HASH_KEYS = {"input_hash", "hash", "fingerprint", "key"}
HEX = re.compile(r"[0-9a-f]{16}|[0-9a-f]{40}")
SKIP_KEYS = {"runtime_s", "elapsed_s"}
SENTENCE_KEYS = {"result_statement", "statement", "message", "notes", "stage", "html"}
STRATEGIES = ("stack_pallets", "balanced", "min_pallets", "max_utilization", "min_handling", "best_trailer_fit")
MODES = (("quick", 600), ("balanced", 600), ("max_cube", 1500))
UNITS = {"length": "in", "weight": "lb"}


class Side:
    def __init__(self, name: str, url: str):
        self.name = name
        self.url = url.rstrip("/")
        self.ids: dict[str, str] = {}
        self.hashes: dict[str, str] = {}
        self.out = None
        self.outs: list[str] = []       # the output folders of both servers: each opens the other's files too

    def call(self, method: str, params: dict | None = None) -> dict:
        body = json.dumps(params or {}).encode("utf-8")
        req = urllib.request.Request(f"{self.url}/api/call/{method}", data=body, headers={"Content-Type": "application/json"})
        with urllib.request.urlopen(req, timeout=3600) as r:
            return json.loads(r.read().decode("utf-8"))

    # ---- what differs from run to run
    def _id(self, m) -> str:
        text = m.group(0)
        if text not in self.ids:
            self.ids[text] = f"<{m.group(1)}:{len(self.ids) + 1}>"
        return self.ids[text]

    def text(self, s: str, sentence: bool = False) -> str:
        s = ID.sub(self._id, s)
        s = STAMP.sub("<time>", s)
        for out in self.outs:
            for form in (out, out.replace("\\", "/"), out.replace("\\", "\\\\")):
                s = s.replace(form, "<OUT>")
        if sentence:
            s = SECONDS.sub("<n> s", s)
        return s

    def neutral(self, v, key: str | None = None, sentences: bool = False):
        """``sentences``: the value is a report, where a search's seconds may stand in any text."""
        if isinstance(v, dict):
            return {self.text(k): self.neutral(x, k, sentences) for k, x in v.items() if k not in SKIP_KEYS}
        if isinstance(v, list):
            return [self.neutral(x, key, sentences) for x in v]
        if isinstance(v, str):
            if sentences:
                return self.text(v, True)
            if key and (key in HASH_KEYS or key.endswith("_key")) and HEX.fullmatch(v):
                if v not in self.hashes:
                    self.hashes[v] = f"<hash:{len(self.hashes) + 1}>"
                return self.hashes[v]
            return self.text(v, key in SENTENCE_KEYS)
        return v


def diff(a, b, path: str = "", out: list | None = None, limit: int = 12) -> list:
    out = [] if out is None else out
    if len(out) >= limit:
        return out
    if type(a) is not type(b):
        out.append({"at": path, "a": brief(a), "b": brief(b)})
    elif isinstance(a, dict):
        if list(a) != list(b):
            only_a = [k for k in a if k not in b]
            only_b = [k for k in b if k not in a]
            if only_a or only_b:
                out.append({"at": path + " (keys)", "a": only_a, "b": only_b})
            else:
                out.append({"at": path + " (key order)", "a": list(a)[:30], "b": list(b)[:30]})
        for k in a:
            if k in b:
                diff(a[k], b[k], f"{path}.{k}", out, limit)
    elif isinstance(a, list):
        if len(a) != len(b):
            out.append({"at": path + " (length)", "a": len(a), "b": len(b)})
        for i, (x, y) in enumerate(zip(a, b)):
            diff(x, y, f"{path}[{i}]", out, limit)
    elif a != b:
        out.append({"at": path, "a": brief(a), "b": brief(b)})
    return out


FAULTS = ("Something went wrong inside the application: ", "The request could not be handled: ",
          "The optimization stopped because of an internal error: ")


def fault_wording(d: dict) -> bool:
    a, b = d.get("a"), d.get("b")
    return isinstance(a, str) and isinstance(b, str) and any(a.startswith(f) and b.startswith(f) for f in FAULTS)


def brief(v):
    text = json.dumps(v)
    return v if len(text) <= 300 else text[:300] + "..."


class Pair:
    """Both servers, the differences found, and one project per server that follows the answers."""

    def __init__(self, a: Side, b: Side, dataset: str):
        self.a, self.b = a, b
        self.dataset = dataset
        self.aspects: dict[str, dict] = {}
        self.wordings: list = []
        self.project = {"a": None, "b": None}

    # ---- bookkeeping
    def note(self, aspect: str, diffs: list, what: str = "", cut: bool = False) -> None:
        row = self.aspects.setdefault(aspect, {"compared": 0, "different": 0, "cut_short": 0, "differences": []})
        row["compared"] += 1
        if cut:
            # the clock had a hand in it: what differs is kept for reading and not counted
            row["cut_short"] += 1
            row.setdefault("cut_short_identical", 0)
            row["cut_short_identical"] += not diffs
            if diffs:
                row.setdefault("cut_short_differences", []).append({"what": what, "diffs": diffs})
            return
        if diffs:
            row["different"] += 1
            if len(row["differences"]) < 8:
                row["differences"].append({"what": what, "diffs": diffs})

    def neutral_diff(self, ra, rb) -> list:
        """The differences of two answers. Ids and hashes are numbered in the order they appear in each answer, afresh
        for every comparison, so that one difference does not shift the numbers of everything compared after it."""
        for side in (self.a, self.b):
            side.ids, side.hashes = {}, {}
        return diff(self.a.neutral(ra), self.b.neutral(rb))

    def compare(self, aspect: str, ra, rb, what: str = "", cut: bool = False) -> bool:
        diffs = self.neutral_diff(ra, rb)
        if isinstance(ra, dict) and isinstance(rb, dict) and ("error" in ra) != ("error" in rb):
            # one side refused what the other answered: keep the words of the refusal
            diffs.insert(0, {"at": ".error", "a": ra.get("error"), "b": rb.get("error")})
        worded = [d for d in diffs if fault_wording(d)]
        if worded:
            # a fault neither program words itself: the same kind of answer, the runtime's own words behind it
            diffs = [d for d in diffs if not fault_wording(d)]
            self.wordings.extend({"aspect": aspect, "what": what, **d} for d in worded)
        self.note(aspect, diffs, what, cut)
        return not diffs

    # ---- calls
    def both(self, method: str, params):
        """``params``: one object for both, or a function of the side's key ('a' / 'b')."""
        res = {}

        def run(key, side):
            try:
                res[key] = side.call(method, params(key) if callable(params) else params)
            except Exception as e:  # the server went away or answered something that is not JSON
                res[key] = {"ok": False, "error": f"<no answer: {type(e).__name__}: {e}>"}

        threads = [threading.Thread(target=run, args=(k, s)) for k, s in (("a", self.a), ("b", self.b))]
        for t in threads:
            t.start()
        for t in threads:
            t.join()
        return res["a"], res["b"]

    def call(self, aspect: str, method: str, params, what: str = ""):
        ra, rb = self.both(method, params)
        self.compare(aspect, ra, rb, what or method)
        self.files(aspect, ra, rb, what or method)
        return ra, rb

    def files(self, aspect: str, ra: dict, rb: dict, what: str) -> None:
        if not (isinstance(ra, dict) and isinstance(rb, dict) and ra.get("saved") and rb.get("saved")):
            return
        da, db = describe_file(self.a, Path(ra["saved"])), describe_file(self.b, Path(rb["saved"]))
        self.note(aspect + " (file)", diff(da, db), what + " file")

    def wait(self, ja: dict, jb: dict, timeout: float = 4000):
        """Final statuses of the two jobs."""
        res = {}

        def run(key, side, started):
            if not started.get("ok"):
                res[key] = started
                return
            end = time.time() + timeout
            while True:
                st = side.call("job_status", {"job_id": started["job_id"]})
                if st.get("state") != "running" or time.time() > end:
                    res[key] = st
                    return
                time.sleep(0.1)

        threads = [threading.Thread(target=run, args=(k, s, j)) for k, s, j in (("a", self.a, ja), ("b", self.b, jb))]
        for t in threads:
            t.start()
        for t in threads:
            t.join()
        return res["a"], res["b"]

    # ---- the project of each side
    def adopt(self, ra: dict, rb: dict) -> None:
        for key, r in (("a", ra), ("b", rb)):
            if isinstance(r, dict) and r.get("ok") and isinstance(r.get("project"), dict):
                self.project[key] = {**self.project[key], **r["project"]}

    def wh(self, key: str) -> dict:
        return {k: v for k, v in self.project[key].items() if k not in ("plans", "remaining")}

    def act(self, aspect: str, what: str = "", **action):
        ra, rb = self.call(aspect, "wh_apply", lambda k: {"project": self.wh(k), "action": action}, what or action.get("type", ""))
        self.adopt(ra, rb)
        return ra, rb

    def job(self, aspect: str, kind: str, what: str = "", compare: bool = True, **request):
        ja, jb = self.both("wh_job_start", lambda k: {"kind": kind, "project": self.wh(k), "request": request})
        if not (ja.get("ok") and jb.get("ok")):
            self.compare(aspect, ja, jb, what or kind)
            return ja, jb
        sa, sb = self.wait(ja, jb)
        if compare:
            self.compare(aspect, sa, sb, what or kind)
        for key, st in (("a", sa), ("b", sb)):
            if st.get("state") == "done" and isinstance((st.get("result") or {}).get("project"), dict):
                self.project[key] = {**self.project[key], **st["result"]["project"]}
        return sa, sb

    def snapshot(self):
        return copy.deepcopy(self.project)

    def restore(self, saved) -> None:
        self.project = copy.deepcopy(saved)


def describe_file(side: Side, path: Path):
    try:
        data = path.read_bytes()
    except OSError as e:
        return {"kind": "missing", "error": type(e).__name__}
    ext = path.suffix.lower()
    side.ids, side.hashes = {}, {}      # numbered afresh for every file, as for every answer
    if ext == ".warehousecube":
        return {"kind": "project", "doc": side.neutral(json.loads(data.decode("utf-8"))), "ascii": all(c < 128 for c in data)}
    if ext in (".csv", ".html", ".htm", ".txt"):
        return {"kind": "text", "text": side.text(data.decode("utf-8", "replace"), True), "bom": data[:3] == b"\xef\xbb\xbf",
                "crlf": b"\r\n" in data}
    if ext == ".xlsx":
        return {"kind": "xlsx", "doc": side.neutral(json.loads(json.dumps(xlsx_describe.describe(data), default=str)), None, True)}
    if ext == ".pdf":
        d = json.loads(json.dumps(pdf_describe.describe(data), default=str))
        return {"kind": "pdf", "doc": side.neutral(d, None, True)}
    return {"kind": "bytes", "b64": base64.b64encode(data).decode()}


def cut_short(plan: dict) -> bool:
    """Whether the clock had a hand in the plan (see the header)."""
    s = plan.get("summary") or {}
    limit = (plan.get("settings") or {}).get("time_limit_s") or 0
    if s.get("variants_run") != s.get("variants_total"):
        return True
    if any(u.get("reason") == "time" for u in plan.get("unplaced") or []):
        return True
    if "not reached in time" in (s.get("result_statement") or ""):
        return True
    return (s.get("runtime_s") or 0) >= 0.4 * limit * (0.06 if (plan.get("settings") or {}).get("mode") == "max_cube" else 1.0)


# ------------------------------------------------------------------------------ the parts of a run
def new_project(boot: dict, name: str, truck_key: str = "dry_van_53") -> dict:
    preset = next(p for p in boot["presets"] if p["key"] == truck_key)
    truck = {"id": "t1", "name": preset["label"], "preset": truck_key, **copy.deepcopy(preset["truck"])}
    return {"format": "warehousecube-project", "version": 2, "name": name, "units": dict(UNITS), "trucks": [truck],
            "active_truck_id": "t1", "lines": [], "settings": copy.deepcopy(boot["default_settings"]), "plans": [], "remaining": [],
            "import_info": None, "pallets": [], "pallet_settings": copy.deepcopy(boot["pallet_settings"]), "consolidations": [],
            "load": {"mode": "by_truck", "reserve": False, "plan": None, "pending": None, "versions": [], "events": []}}


def start(pair: Pair, name: str):
    ba, bb = pair.call("start-up answer", "bootstrap", {})
    pair.project = {"a": new_project(ba, name), "b": new_project(bb, name)}
    return ba, bb


def import_file(pair: Pair, path: Path, units: dict | None = None) -> bool:
    """Open, preview and commit a manifest; bring it into the project. False when it cannot be committed."""
    data = base64.b64encode(path.read_bytes()).decode()
    oa, ob = pair.call("import: open", "import_open", {"filename": path.name, "data_b64": data}, path.name)
    if not (oa.get("ok") and ob.get("ok")):
        return False
    more = {}
    if units or oa.get("needs"):
        more = {"length_unit": (units or UNITS)["length"], "weight_unit": (units or UNITS)["weight"]}
        pair.call("import: preview", "import_preview", lambda k: {"token": (oa if k == "a" else ob)["token"], **more}, path.name)
    ca, cb = pair.call("import: commit", "import_commit",
                       lambda k: {"token": (oa if k == "a" else ob)["token"], **more, "skip_invalid": True}, path.name)
    if not (ca.get("ok") and cb.get("ok")):
        return False
    for key, c in (("a", ca), ("b", cb)):
        pair.project[key]["import_info"] = c.get("import_info")
    wa, wb = pair.call("import: into the project", "wh_import",
                       lambda k: {"project": pair.wh(k), "lines": (ca if k == "a" else cb)["lines"],
                                  "pallets": (ca if k == "a" else cb).get("pallets") or [], "mode": "replace"}, path.name)
    pair.adopt(wa, wb)
    if not (wa.get("ok") and wb.get("ok")):
        for key, c in (("a", ca), ("b", cb)):
            pair.project[key]["lines"] = c["lines"]
    return True


def checks(pair: Pair) -> None:
    pair.call("checks of freight and truck", "check_lines", lambda k: {"lines": pair.project[k]["lines"]})
    pair.call("checks of freight and truck", "check_truck", lambda k: {"truck": pair.project[k]["trucks"][0]})
    pair.call("checks of freight and truck", "input_hash",
              lambda k: {"trucks": pair.project[k]["trucks"], "lines": pair.project[k]["lines"], "settings": pair.project[k]["settings"]})


def optimize(pair: Pair, mode: str, limit: int, settings: dict | None = None, label: str = "", trucks=None):
    """One optimization on both sides; the results, or None when either refused."""
    label = label or mode
    aspect = f"optimize: {label}"

    def params(k):
        p = pair.project[k]
        return {"trucks": trucks(k) if trucks else p["trucks"][:1], "lines": p["lines"],
                "settings": {**p["settings"], "mode": mode, "time_limit_s": limit, **(settings or {})}, "keep": None}

    ja, jb = pair.both("optimize_start", params)
    if not (ja.get("ok") and jb.get("ok")):
        pair.compare(aspect, ja, jb, "refused")
        return None
    t0 = time.time()
    sa, sb = pair.wait(ja, jb)
    plans_a = (sa.get("result") or {}).get("plans") or []
    plans_b = (sb.get("result") or {}).get("plans") or []
    cut = any(cut_short(p) for p in plans_a + plans_b)
    same = pair.compare(aspect, sa, sb, "job result", cut)
    figures = [(p["summary"]["cube_utilization"], p["summary"]["loaded_units"], p["summary"]["total_units"],
                p["summary"].get("loaded_weight_kg")) for p in plans_a]
    figures_b = [(p["summary"]["cube_utilization"], p["summary"]["loaded_units"], p["summary"]["total_units"],
                  p["summary"].get("loaded_weight_kg")) for p in plans_b]
    run_a = [p["summary"]["runtime_s"] for p in plans_a]
    run_b = [p["summary"]["runtime_s"] for p in plans_b]
    print(f"    {aspect}: {'CUT SHORT ' if cut else ''}{'same' if same else 'DIFFERENT'}  a={figures} {run_a}s  b={figures_b} {run_b}s"
          f"  ({time.time() - t0:.0f} s)", flush=True)
    pair.aspects[aspect].setdefault("figures", []).append({"a": figures, "b": figures_b, "runtime_a": run_a, "runtime_b": run_b,
                                                           "cut_short": cut})
    if sa.get("state") != "done" or sb.get("state") != "done":
        return None
    return sa["result"], sb["result"]


def with_plans(pair: Pair, results) -> None:
    for key, r in zip(("a", "b"), results):
        pair.project[key] = {**pair.project[key], "plans": r["plans"], "remaining": r["remaining"]}


def reports(pair: Pair, tag: str) -> None:
    """Every report of the box plans, the saved project and each program opening the other's file."""
    aspect = f"exports: {tag}"
    common = lambda k: {"project": pair.project[k], "plan_ids": None, "units": UNITS}  # noqa: E731
    pair.call(aspect, "export_csv", common, "CSV")
    pair.call(aspect, "export_xlsx", common, "workbook")
    pair.call(aspect, "export_pdf", lambda k: {**common(k), "images": {}}, "PDF")
    pair.call(aspect, "print_html", lambda k: {**common(k), "images": {}}, "printable instructions")
    metric = lambda k: {"project": pair.project[k], "plan_ids": None, "units": {"length": "cm", "weight": "kg"}}  # noqa: E731
    pair.call(aspect, "export_csv", metric, "CSV, metric")
    pair.call(aspect, "export_xlsx", metric, "workbook, metric")
    pair.call(aspect, "export_pdf", lambda k: {**metric(k), "images": {}}, "PDF, metric")
    saved_project(pair, tag)


def saved_project(pair: Pair, tag: str) -> None:
    aspect = f"project file: {tag}"
    name = re.sub(r"[^a-z0-9]+", "-", f"{pair.dataset}-{tag}".lower()).strip("-")
    pa = str(Path(pair.a.out) / f"{name}.warehousecube")
    pb = str(Path(pair.b.out) / f"{name}.warehousecube")
    sa, sb = pair.both("project_save", lambda k: {"project": pair.project[k], "path": pa if k == "a" else pb})
    pair.compare(aspect, {**sa, "recent": None}, {**sb, "recent": None}, "save")
    if not (sa.get("ok") and sb.get("ok")):
        return
    pair.note(aspect, diff(describe_file(pair.a, Path(pa)), describe_file(pair.b, Path(pb))), "the two files")
    # each program opens its own file and the other's; all four must give the same project
    own_a, own_b = pair.both("project_open", lambda k: {"path": pa if k == "a" else pb})
    cross_a, cross_b = pair.both("project_open", lambda k: {"path": pb if k == "a" else pa})
    strip = lambda r: {k: v for k, v in r.items() if k not in ("recent", "path")}  # noqa: E731
    pair.compare(aspect, strip(own_a), strip(own_b), "each opens its own file")
    # the same file read by both programs: no identifiers to match, the answers must be equal as they are
    pair.note(aspect, diff(plain(strip(cross_a)), plain(strip(own_b))), "file of B opened by A and by B")
    pair.note(aspect, diff(plain(strip(own_a)), plain(strip(cross_b))), "file of A opened by A and by B")


def plain(v):
    """An answer without what the clock decides, identifiers left as they are."""
    if isinstance(v, dict):
        return {k: plain(x) for k, x in v.items() if k not in SKIP_KEYS}
    if isinstance(v, list):
        return [plain(x) for x in v]
    return v


def pallet_reports(pair: Pair, tag: str) -> None:
    aspect = f"pallet reports: {tag}"
    pair.call(aspect, "export_pallets_xlsx", lambda k: {"project": pair.project[k], "units": UNITS}, "pallet workbook")
    pair.call(aspect, "export_pallets_xlsx", lambda k: {"project": pair.project[k], "units": {"length": "cm", "weight": "kg"}},
              "pallet workbook, metric")
    for what in ("labels", "loading", "transfers"):
        pair.call(aspect, "print_pallets", lambda k: {"project": pair.project[k], "what": what, "units": UNITS}, f"print {what}")


def consolidation(pair: Pair, keep: str | None) -> None:
    """Every strategy from the same starting point; the one named ``keep`` is approved, carried out and confirmed."""
    if not pair.project["a"].get("pallets"):
        return
    base = pair.snapshot()
    kept = None
    for strategy in STRATEGIES:
        pair.restore(base)
        sa, sb = pair.job(f"consolidation: {strategy}", "consolidate", "proposal", all=True, strategy=strategy)
        done = sa.get("state") == "done" and sb.get("state") == "done"
        print(f"    consolidation {strategy}: {sa.get('state')}/{sb.get('state')} "
              f"{((sa.get('result') or {}).get('message') or sa.get('error') or '')[:110]}", flush=True)
        if done and strategy == keep:
            kept = pair.snapshot()
    pair.restore(kept or base)
    if not kept:
        return
    aspect = "consolidation: approve, tick, confirm"
    cons = {k: pair.project[k]["consolidations"][-1] for k in ("a", "b")}
    pair.call(aspect, "print_pallets", lambda k: {"project": pair.project[k], "what": "transfers", "id": cons[k]["id"], "units": UNITS},
              "print transfers")
    ids = lambda k: cons[k]["id"]  # noqa: E731
    ra, rb = pair.call(aspect, "wh_apply", lambda k: {"project": pair.wh(k), "action": {"type": "consolidation_decide", "id": ids(k),
                                                                                         "decision": "approve"}}, "approve")
    pair.adopt(ra, rb)
    steps = len(cons["a"].get("transfers") or cons["a"].get("steps") or [])
    if steps:
        ra, rb = pair.call(aspect, "wh_apply", lambda k: {"project": pair.wh(k), "action": {"type": "transfer_done", "id": ids(k),
                                                                                             "index": 0}}, "tick the first")
        pair.adopt(ra, rb)
    ra, rb = pair.call(aspect, "wh_apply", lambda k: {"project": pair.wh(k), "action": {"type": "transfer_done", "id": ids(k),
                                                                                         "all": True}}, "tick all")
    pair.adopt(ra, rb)
    ra, rb = pair.call(aspect, "wh_apply", lambda k: {"project": pair.wh(k), "action": {"type": "consolidation_confirm", "id": ids(k)}},
                       "confirm")
    pair.adopt(ra, rb)
    print(f"    consolidation confirmed: a={ra.get('ok')} {str(ra.get('message') or ra.get('error'))[:90]} / b={rb.get('ok')}", flush=True)
    pair.call(aspect, "wh_state", lambda k: {"project": pair.wh(k), "units": UNITS}, "state afterwards")


def load_plan(pair: Pair, tag: str, modes=("by_truck", "by_packed")) -> None:
    """The loading plan in each mode from the same starting point: plan, approve, confirm every move."""
    if not pair.project["a"].get("pallets") or not pair.project["a"].get("trucks"):
        return
    base = pair.snapshot()
    for mode in modes:
        pair.restore(base)
        name = f"load plan {tag}: {mode}"
        reserve = bool((pair.project["a"].get("load") or {}).get("reserve"))
        pair.act(name, "mode", type="load_mode", mode=mode, reserve=reserve)
        before = pair.snapshot()
        sa, sb, same, boxed = planned(pair, name)
        if not same and boxed:
            # the search ran into its time box, so how far it got depends on the computer: once more with the
            # longest time a pallet plan is given (20 s)
            pair.restore(before)
            for k in ("a", "b"):
                pair.project[k] = {**pair.project[k], "settings": {**pair.project[k]["settings"], "time_limit_s": 20}}
            name += " (search given 20 s)"
            sa, sb, same, boxed = planned(pair, name)
        if sa.get("state") != "done" or sb.get("state") != "done" or (not same and boxed):
            continue
        pair.call(name, "print_pallets", lambda k: {"project": pair.project[k], "what": "loading", "units": UNITS}, "print pending")
        ra, rb = pair.act(name, "approve", type="load_decide", decision="approve")
        if not (ra.get("ok") and rb.get("ok")):
            continue
        loading(pair, f"loading {tag}: {mode}")
        pallet_reports(pair, f"{tag}, {mode}, loaded")
        saved_project(pair, f"{tag} {mode} loaded")
    pair.restore(base)


def planned(pair: Pair, name: str):
    """One pallet plan on both sides: the two statuses, whether they are the same, and whether a search used so much
    of its time box (40 % and more of the time limit, in either program) that the clock may have decided the result."""
    sa, sb = pair.job(name, "load_plan", "plan", compare=False)
    pend = {k: (pair.project[k].get("load") or {}).get("pending") or {} for k in ("a", "b")}
    boxed = False
    for k in ("a", "b"):
        plan = pend[k].get("plan") or {}
        limit = (plan.get("settings") or {}).get("time_limit_s") or 0
        boxed = boxed or ((plan.get("summary") or {}).get("runtime_s") or 0) >= 0.4 * limit
    done = sa.get("state") == "done" and sb.get("state") == "done"
    same = not pair.neutral_diff(sa, sb)
    pair.compare(name, sa, sb, "plan", cut=done and boxed and not same)
    print(f"    {name}: {sa.get('state')}/{sb.get('state')} {'same' if same else 'TIME BOX' if boxed else 'DIFFERENT'} "
          f"a: {str(pend['a'].get('statement') or sa.get('error'))[:150]}", flush=True)
    if pend["a"].get("statement") != pend["b"].get("statement"):
        print(f"      b: {str(pend['b'].get('statement') or sb.get('error'))[:150]}", flush=True)
    return sa, sb, same, done and boxed


def loading(pair: Pair, aspect: str) -> None:
    """Confirm every move of the approved plan in its order; statuses after each."""
    record = (pair.project["a"].get("load") or {}).get("plan") or {}
    units = sorted((u for u in record.get("units") or [] if u.get("placed") and u.get("step") is not None), key=lambda u: u["step"])
    pair.call(aspect, "print_pallets", lambda k: {"project": pair.project[k], "what": "loading", "units": UNITS}, "print sequence")
    pair.call(aspect, "print_pallets", lambda k: {"project": pair.project[k], "what": "labels", "units": UNITS}, "print labels")
    ok = refused = refused_pallets = 0
    for u in units:
        ra, rb = pair.act(aspect, f"confirm {u['label']} (step {u['step']})", type="confirm_load", label=u["label"])
        ok += bool(ra.get("ok"))
        if not ra.get("ok") and not (refused if u.get("loose") else refused_pallets):
            print(f"    first refusal ({u['label']}): {ra.get('error')}", flush=True)
        refused_pallets += not ra.get("ok") and not u.get("loose")
        refused += not ra.get("ok")
    sa, sb = pair.call(aspect, "wh_state", lambda k: {"project": pair.wh(k), "units": UNITS}, "state after loading")
    totals = (sa.get("totals") or {})
    print(f"    {aspect}: {len(units)} moves, {ok} confirmed, {refused} answered with a refusal; "
          f"pallets loaded {totals.get('pallets_loaded')} of {totals.get('pallets')}", flush=True)
    # one wrong scan and one pallet put elsewhere, on a fresh copy
    pair.act(aspect, "confirm an unknown label", type="confirm_load", label="NO-SUCH-PALLET")


BOXES_ONLY = False


def pallet_workflow(pair: Pair, tag: str = "", keep: str | None = None) -> None:
    if BOXES_ONLY or not pair.project["a"].get("pallets"):
        return
    pair.call("pallet state", "wh_state", lambda k: {"project": pair.wh(k), "units": UNITS})
    load_plan(pair, "as imported" if not tag else tag)
    keep = keep or (pair.project["a"].get("pallet_settings") or {}).get("strategy") or "balanced"
    before = len(pair.project["a"].get("consolidations") or [])
    consolidation(pair, keep)
    if len(pair.project["a"].get("consolidations") or []) > before:
        load_plan(pair, "after consolidation", modes=("by_truck",))


# ------------------------------------------------------------------------------ datasets
def manifest_dataset(pair: Pair, path: Path, units: dict | None = None, modes=None, multi: bool = False) -> None:
    start(pair, path.stem)
    if not import_file(pair, path, units):
        print("    the manifest could not be committed (compared as answered)", flush=True)
        return
    pa = pair.project["a"]
    print(f"    imported {len(pa['lines'])} lines, {sum(int(x.get('quantity') or 0) for x in pa['lines'])} units, "
          f"{len(pa.get('pallets') or [])} pallets", flush=True)
    checks(pair)
    box_plans(pair, modes, multi)
    pallet_workflow(pair)


def box_plans(pair: Pair, modes=None, multi: bool = False) -> None:
    kept = None
    for mode, limit in modes or MODES:
        res = optimize(pair, mode, limit)
        if res and mode == "balanced":
            kept = res
        if res and kept is None:
            kept = res
    if multi:
        res = optimize(pair, "balanced", 600, {"planning": "multi", "auto_allocate": True, "auto_truck_id": "t1", "max_trucks": 6},
                       label="balanced, trucks added as needed")
        if res:
            with_plans(pair, res)
            reports(pair, "several trucks")
    if kept:
        with_plans(pair, kept)
        reports(pair, "box plan")
        # a plan checked again after a unit was taken out, and the ways its first line may be turned
        def edited(k):
            plan = copy.deepcopy(pair.project[k]["plans"][0])
            plan["placements"] = plan["placements"][:-1]
            return {"plan": plan}
        if pair.project["a"]["plans"] and pair.project["a"]["plans"][0]["placements"]:
            pair.call("plan checked again", "plan_check", edited, "last unit removed")
            pair.call("plan checked again", "plan_orientations", lambda k: {"plan": pair.project[k]["plans"][0], "line": 0})


def lines_dataset(pair: Pair, name: str, lines: list, truck: dict, modes=None) -> None:
    start(pair, name)
    for k in ("a", "b"):
        pair.project[k] = {**pair.project[k], "trucks": [copy.deepcopy(truck)], "active_truck_id": truck["id"], "lines": copy.deepcopy(lines)}
    checks(pair)
    box_plans(pair, modes)


def scenario_dataset(pair: Pair, name: str, project: dict) -> None:
    start(pair, name)
    for k in ("a", "b"):
        pair.project[k] = {**pair.project[k], **copy.deepcopy(project), "name": name}
    ra, rb = pair.call("pallet state", "wh_state", lambda k: {"project": pair.wh(k), "units": UNITS})
    pair.adopt(ra, rb)
    pallet_workflow(pair)


def projects_dataset(pair: Pair, folder: Path) -> None:
    for path in sorted(folder.glob("*.warehousecube")):
        print(f"  project {path.name}", flush=True)
        start(pair, path.stem)
        tag = path.stem[:60]
        oa, ob = pair.both("project_open", {"path": str(path)})
        strip = lambda r: {k: v for k, v in r.items() if k != "recent"}  # noqa: E731
        pair.note(f"opened project: {tag}", diff(plain(strip(oa)), plain(strip(ob))), "project_open (state and notices)")
        print(f"    notices a: {oa.get('notices')}\n    notices b: {ob.get('notices')}", flush=True)
        if not (oa.get("ok") and ob.get("ok")):
            continue
        ba, bb = pair.both("project_open_bytes", {"filename": path.name, "data_b64": base64.b64encode(path.read_bytes()).decode()})
        pair.note(f"opened project: {tag}", diff(plain(strip(ba)), plain(strip(bb))), "project_open_bytes")
        pair.project = {"a": oa["project"], "b": ob["project"]}
        ra, rb = pair.call(f"opened project: {tag}", "wh_state", lambda k: {"project": pair.wh(k), "units": UNITS}, "pallet state")
        pair.adopt(ra, rb)
        saved_project(pair, f"{tag} reopened")
        load = pair.project["a"].get("load") or {}
        base = pair.snapshot()
        if load.get("pending"):
            ra, rb = pair.act(f"stored plan: {tag}", "approve the stored pending plan", type="load_decide", decision="approve")
            if ra.get("ok") and rb.get("ok"):
                loading(pair, f"stored plan: {tag}")
            pair.restore(base)
        elif load.get("plan"):
            loading(pair, f"stored plan: {tag}")
            pair.restore(base)
        pallet_reports(pair, tag)
        load_plan(pair, tag)
        keep = (pair.project["a"].get("pallet_settings") or {}).get("strategy") or "balanced"
        if not load.get("plan"):
            consolidation(pair, keep)
        res = optimize(pair, "quick", 600, label=f"quick, {tag}")
        if res:
            with_plans(pair, res)
            reports(pair, f"{tag} quick")


def edge_dataset(pair: Pair, data: Path) -> None:
    boot_a, _ = start(pair, "edge")
    xlsx = (REPO / "examples" / "example-freight.xlsx").read_bytes()
    manifest = (REPO / "examples" / "example-pallet-manifest.xlsx").read_bytes()
    project = next(iter(sorted(data.glob("Test case 3*.warehousecube")))).read_bytes()
    enc = lambda b: base64.b64encode(b).decode()  # noqa: E731
    png = b"\x89PNG\r\n\x1a\n" + b"\0" * 64

    aspect = "wrong file types"
    files = [("notes.txt", b"just some words\n"), ("picture.png", png), ("report.pdf", b"%PDF-1.4\n%%EOF\n"), ("freight.docx", xlsx),
             ("archive.zip", b"PK\x03\x04" + b"\0" * 40), ("freight.json", b'{"a": 1}'), ("noending", b"a,b\n1,2\n"),
             ("load.warehousecube", project), ("freight.xlsx", png), ("freight.xls", b"not a workbook"), ("freight.csv", png),
             ("freight.xlsm", xlsx), ("freight.XLSX", xlsx), ("freight.ods", xlsx), ("", xlsx)]
    for name, body in files:
        pair.call(aspect, "import_open", {"filename": name, "data_b64": enc(body)}, f"import {name!r}")
    for name, body in [("load.xlsx", xlsx), ("load.txt", b"hello"), ("picture.png", png), ("load.warehousecube", png), ("x.json", b"[]")]:
        pair.call(aspect, "project_open_bytes", {"filename": name, "data_b64": enc(body)}, f"open {name!r} as a project")

    aspect = "damaged workbooks"
    damaged = [("cut in half", xlsx[: len(xlsx) // 2]), ("first kilobyte only", xlsx[:1024]), ("zeros in the middle",
               xlsx[:2000] + b"\0" * 600 + xlsx[2600:]), ("last bytes missing", xlsx[:-200]), ("empty file", b""),
               ("one byte", b"P"), ("zip without sheets", b"PK\x05\x06" + b"\0" * 18), ("manifest cut", manifest[: len(manifest) * 2 // 3]),
               ("text named xlsx", b"sku,length\nA,10\n")]
    for what, body in damaged:
        pair.call(aspect, "import_open", {"filename": "damaged.xlsx", "data_b64": enc(body)}, what)
    for what, text in [("not base64", "%%%not base64%%%"), ("base64 cut", enc(xlsx)[:1001]), ("number", 5), ("null", None)]:
        pair.call(aspect, "import_open", {"filename": "freight.xlsx", "data_b64": text}, what)

    aspect = "damaged project files"
    doc = json.loads(project.decode("utf-8"))
    variants = [("cut in half", project[: len(project) // 2]), ("empty", b""), ("not JSON", b"this is not a project"),
                ("a list", b"[1, 2, 3]"), ("another format", json.dumps({**doc, "format": "something-else"}).encode()),
                ("no format", json.dumps({k: v for k, v in doc.items() if k != "format"}).encode()),
                ("newer version", json.dumps({**doc, "version": 99}).encode()), ("version as text", json.dumps({**doc, "version": "two"}).encode()),
                ("lines not a list", json.dumps({**doc, "lines": "none"}).encode()), ("trucks missing", json.dumps({k: v for k, v in doc.items() if k != "trucks"}).encode()),
                ("a truck without sizes", json.dumps({**doc, "trucks": [{"id": "t1", "name": "x"}]}).encode()),
                ("pallets damaged", json.dumps({**doc, "pallets": [{"label": "A"}, 5, {"label": "a", "contents": "x"}]}).encode()),
                ("load damaged", json.dumps({**doc, "load": {"plan": "yes", "pending": 3}}).encode()),
                ("wrong encoding", project.decode("utf-8").encode("utf-16")), ("with a byte order mark", b"\xef\xbb\xbf" + project),
                ("zero bytes", b"\0" * 200), ("version 1", json.dumps({**{k: v for k, v in doc.items() if k not in ("pallets", "pallet_settings", "consolidations", "load")}, "version": 1}).encode())]
    for what, body in variants:
        pair.call(aspect, "project_open_bytes", {"filename": "damaged.warehousecube", "data_b64": enc(body)}, what)
        path = Path(pair.a.out).parent / "edge-files" / (re.sub(r"[^a-z0-9]+", "-", what) + ".warehousecube")
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(body)
        ra, rb = pair.both("project_open", {"path": str(path)})
        strip = lambda r: {k: v for k, v in r.items() if k != "recent"}  # noqa: E731
        pair.note(aspect, diff(plain(strip(ra)), plain(strip(rb))), what + " (from a path)")
    for what, params in [("a file that is not there", {"path": str(Path(pair.a.out).parent / "edge-files" / "nothing.warehousecube")}),
                         ("a folder", {"path": str(Path(pair.a.out).parent / "edge-files")}), ("no path", {}), ("path as number", {"path": 5})]:
        ra, rb = pair.both("project_open", params)
        strip = lambda r: {k: v for k, v in r.items() if k != "recent"}  # noqa: E731
        pair.note(aspect, diff(plain(strip(ra)), plain(strip(rb))), what)

    aspect = "empty manifests"
    from openpyxl import Workbook
    import io

    def workbook(rows, title="Freight"):
        wb = Workbook()
        ws = wb.active
        ws.title = title
        for r in rows:
            ws.append(r)
        buf = io.BytesIO()
        wb.save(buf)
        return buf.getvalue()

    head = ["SKU", "Length (in)", "Width (in)", "Height (in)", "Weight (lb)", "Quantity"]
    empties = [("empty.csv", b""), ("blank-lines.csv", b"\n\n\n"), ("header-only.csv", (",".join(head) + "\n").encode()),
               ("header-and-blank-rows.csv", (",".join(head) + "\n,,,,,\n,,,,,\n").encode()), ("spaces.csv", b"   \n  \n"),
               ("empty.xlsx", workbook([])), ("header-only.xlsx", workbook([head])), ("blank-rows.xlsx", workbook([head, [None] * 6, [""] * 6])),
               ("zero-quantity.csv", (",".join(head) + "\nA,10,10,10,5,0\n").encode()),
               ("no-sizes.csv", b"SKU,Quantity\nA,3\nB,4\n"), ("only-bad-rows.csv", (",".join(head) + "\nA,x,y,z,w,q\nB,-1,0,5,5,2\n").encode())]
    for name, body in empties:
        oa, ob = pair.call(aspect, "import_open", {"filename": name, "data_b64": enc(body)}, name)
        if oa.get("ok") and ob.get("ok"):
            more = {"length_unit": "in", "weight_unit": "lb"}
            pair.call(aspect, "import_preview", lambda k: {"token": (oa if k == "a" else ob)["token"], **more}, name + " preview")
            pair.call(aspect, "import_commit", lambda k: {"token": (oa if k == "a" else ob)["token"], **more, "skip_invalid": True},
                      name + " commit, skipping")
            pair.call(aspect, "import_commit", lambda k: {"token": (oa if k == "a" else ob)["token"], **more, "skip_invalid": False},
                      name + " commit, strict")
    truck = pair.project["a"]["trucks"][0]
    pair.call(aspect, "check_lines", {"lines": []}, "no freight: checks")
    pair.call(aspect, "optimize_start", {"trucks": [truck], "lines": [], "settings": boot_a["default_settings"]}, "no freight: optimize")
    pair.call(aspect, "wh_import", {"project": pair.wh("a"), "lines": [], "pallets": [], "mode": "replace"}, "no freight: into the project")
    pair.call(aspect, "export_csv", {"project": pair.project["a"], "plan_ids": None, "units": UNITS}, "no plans: CSV")
    pair.call(aspect, "export_pdf", {"project": pair.project["a"], "plan_ids": None, "units": UNITS, "images": {}}, "no plans: PDF")
    pair.call(aspect, "export_xlsx", {"project": pair.project["a"], "plan_ids": None, "units": UNITS}, "no plans: workbook")
    pair.call(aspect, "print_html", {"project": pair.project["a"], "plan_ids": None, "units": UNITS, "images": {}}, "no plans: print")
    pair.call(aspect, "wh_job_start", {"kind": "load_plan", "project": pair.wh("a"), "request": {}}, "no pallets: load plan")
    pair.call(aspect, "wh_job_start", {"kind": "consolidate", "project": pair.wh("a"), "request": {"all": True, "strategy": "balanced"}},
              "no pallets: consolidation")

    aspect = "impossible trucks"
    line = {"id": "f-edge000001", "sku": "BOX", "name": "Box", "length_cm": 60.0, "width_cm": 40.0, "height_cm": 40.0, "weight_kg": 10.0,
            "quantity": 5}
    changes = [("zero length", {"length_cm": 0}), ("negative width", {"width_cm": -10}), ("zero height", {"height_cm": 0.0}),
               ("all zero", {"length_cm": 0, "width_cm": 0, "height_cm": 0}), ("sizes as text", {"length_cm": "long", "width_cm": "", "height_cm": None}),
               ("one millimetre", {"length_cm": 0.1, "width_cm": 0.1, "height_cm": 0.1}), ("a kilometre long", {"length_cm": 100000.0}),
               # not larger: at 1e12 cm the reference application's search asks for memory without end (stopped by hand at 21 GB)
               ("a hundred kilometres each way", {"length_cm": 1e7, "width_cm": 1e7, "height_cm": 1e7}),
               ("door wider than the body", {"door_width_cm": 900.0, "door_height_cm": 900.0}), ("door of zero", {"door_width_cm": 0, "door_height_cm": 0}),
               ("door negative", {"door_width_cm": -5}), ("clearance above the height", {"clearance_top_cm": 500.0}),
               ("clearance longer than the truck", {"clearance_rear_cm": 5000.0}), ("negative clearance", {"clearance_top_cm": -1, "clearance_rear_cm": -1}),
               ("payload zero", {"max_payload_kg": 0}), ("payload negative", {"max_payload_kg": -100.0}), ("payload as text", {"max_payload_kg": "heavy"}),
               ("supports swapped", {"front_support_cm": 1400.0, "rear_support_cm": 100.0}), ("supports outside", {"front_support_cm": -50.0, "rear_support_cm": 9999.0}),
               ("axle limits negative", {"max_front_kg": -1.0, "max_rear_kg": -1.0}), ("floor limit zero", {"floor_limit_kg_m2": 0}),
               ("axle count as text", {"axle_count": "many"}), ("axle count fraction", {"axle_count": 2.5}),
               ("structure outside", {"structures": [{"name": "Shelf", "kind": "shelf", "x_cm": 5000, "y_cm": 0, "z_cm": 0, "length_cm": 100,
                                                      "width_cm": 100, "height_cm": 10, "bears_load": True, "max_load_kg": None, "is_floor": False}]}),
               ("structure fills the truck", {"structures": [{"name": "Block", "kind": "obstruction", "x_cm": 0, "y_cm": 0, "z_cm": 0,
                                                              "length_cm": truck["length_cm"], "width_cm": truck["width_cm"],
                                                              "height_cm": truck["height_cm"], "bears_load": False, "max_load_kg": None,
                                                              "is_floor": False}]}),
               ("structure of unknown kind", {"structures": [{"name": "?", "kind": "trapdoor", "x_cm": 0, "y_cm": 0, "z_cm": 0, "length_cm": 10,
                                                              "width_cm": 10, "height_cm": 10}]}),
               ("structures not a list", {"structures": "none"}), ("structure with negative size", {"structures": [{"name": "N", "kind": "beam",
                                          "x_cm": 0, "y_cm": 0, "z_cm": 0, "length_cm": -10, "width_cm": 10, "height_cm": 10}]}),
               ("smaller than the freight", {"length_cm": 30.0, "width_cm": 30.0, "height_cm": 30.0}), ("no name", {"name": ""}),
               ("no id", {"id": None})]
    for what, change in changes:
        t = {**copy.deepcopy(truck), **change}
        pair.call(aspect, "check_truck", {"truck": t}, f"{what}: check")
        ja, jb = pair.both("optimize_start", {"trucks": [t], "lines": [line], "settings": {**boot_a["default_settings"], "mode": "quick",
                                                                                           "time_limit_s": 600}})
        if ja.get("ok") and jb.get("ok"):
            sa, sb = pair.wait(ja, jb)
            pair.compare(aspect, sa, sb, f"{what}: optimize, job result")
        else:
            pair.compare(aspect, ja, jb, f"{what}: optimize, refused")
        pair.call(aspect, "input_hash", {"trucks": [t], "lines": [line], "settings": boot_a["default_settings"]}, f"{what}: fingerprint")
        pair.call(aspect, "save_custom_truck", {"label": what, "truck": t}, f"{what}: save as own truck")
        pair.call(aspect, "wh_job_start", {"kind": "load_plan", "project": {**pair.wh("a"), "trucks": [t], "active_truck_id": t.get("id")},
                                           "request": {}}, f"{what}: load plan without pallets")
    pair.call(aspect, "check_truck", {}, "no truck")
    pair.call(aspect, "check_truck", {"truck": None}, "truck null")
    pair.call(aspect, "check_truck", {"truck": [1]}, "truck a list")
    pair.call(aspect, "optimize_start", {"trucks": [], "lines": [line], "settings": boot_a["default_settings"]}, "no trucks at all")

    aspect = "impossible freight"
    odd = [("zero size", {"length_cm": 0}), ("negative", {"height_cm": -5.0}), ("weight zero", {"weight_kg": 0}), ("weight negative", {"weight_kg": -3}),
           ("quantity zero", {"quantity": 0}), ("quantity negative", {"quantity": -2}), ("quantity fraction", {"quantity": 2.5}),
           ("quantity as text", {"quantity": "ten"}), ("larger than the truck", {"length_cm": 5000.0}), ("taller than the truck, upright", {"height_cm": 400.0, "rotation": "upright"}),
           ("heavier than the payload", {"weight_kg": 50000.0}), ("unknown type", {"freight_type": "liquid"}), ("unknown rotation", {"rotation": "sideways"}),
           ("too many units", {"quantity": 60000}), ("allowed up nothing", {"allowed_up": []}), ("max stack zero", {"max_stack": 0}),
           ("packed more than there is", {"qty_packed": 99}), ("no id", {"id": ""}), ("sizes as text", {"length_cm": "abc"})]
    for what, change in odd:
        ln = {**line, **change}
        pair.call(aspect, "check_lines", {"lines": [ln]}, f"{what}: check")
        ja, jb = pair.both("optimize_start", {"trucks": [truck], "lines": [ln], "settings": {**boot_a["default_settings"], "mode": "quick",
                                                                                            "time_limit_s": 600}})
        if ja.get("ok") and jb.get("ok"):
            sa, sb = pair.wait(ja, jb)
            pair.compare(aspect, sa, sb, f"{what}: optimize, job result")
        else:
            pair.compare(aspect, ja, jb, f"{what}: optimize, refused")
        pair.call(aspect, "wh_state", {"project": {**pair.wh("a"), "lines": [ln]}}, f"{what}: pallet state")


def run(pair: Pair, dataset: str, data: Path) -> None:
    ex = REPO / "examples"
    fixtures = ORIGINAL / "frontend" / "e2e" / "fixtures"
    one = lambda pattern: next(iter(sorted(data.glob(pattern))))  # noqa: E731
    if dataset == "tc1":
        manifest_dataset(pair, one("Test case 1*.xlsx"))
    elif dataset == "tc2":
        manifest_dataset(pair, one("Test case 2 - Flooring, 80 pallets.xlsx"))
    elif dataset == "tc2-stacked":
        manifest_dataset(pair, one("Test case 2*stacked*.xlsx"))
    elif dataset == "tc3":
        manifest_dataset(pair, one("Test case 3*.xlsx"), multi=True)
    elif dataset == "ex-freight":
        manifest_dataset(pair, ex / "example-freight.xlsx", multi=True)
    elif dataset == "ex-freight-csv":
        manifest_dataset(pair, ex / "example-freight.csv")
    elif dataset == "ex-pallets":
        manifest_dataset(pair, ex / "example-pallet-manifest.xlsx")
    elif dataset == "ex-pallets-csv":
        manifest_dataset(pair, ex / "example-pallet-manifest.csv")
    elif dataset == "ex-template":
        manifest_dataset(pair, ex / "WarehouseCube-Excel-Template.xlsx")
    elif dataset == "ex-template-metric":
        manifest_dataset(pair, ex / "WarehouseCube-Excel-Template-metric.xlsx", {"length": "cm", "weight": "kg"})
    elif dataset == "fx-no-units":
        manifest_dataset(pair, fixtures / "freight-no-units.csv")
    elif dataset == "fx-pallet-csv":
        manifest_dataset(pair, fixtures / "pallet-manifest.csv")
    elif dataset.startswith("fx-"):
        import manifests as M
        lines, truck = {"fx-mixed": (M.mixed(), M.truck()), "fx-overflow": (M.overflow(), M.truck("pup_28")),
                        "fx-cartons": (M.cartons_only(), M.truck("box_26")), "fx-no-weights": (M.no_weights(), M.truck()),
                        "fx-realistic": (M.realistic(400), M.truck()), "fx-parcels": (M.parcels(300), M.truck("box_26"))}[dataset]
        lines_dataset(pair, dataset, lines, truck)
    elif dataset.startswith("sc-"):
        import pallet_scenarios as S
        project = {"sc-uniform": lambda: S.uniform_pallets(30, top_load=400.0), "sc-partial": lambda: S.partial_pallets(),
                   "sc-mixed": lambda: S.mixed_manifest(),
                   "sc-two-dest": lambda: S.partial_pallets(seed=5, n=8, destinations=("Columbus, OH", "Dayton, OH"))}[dataset]()
        scenario_dataset(pair, dataset, project)
    elif dataset == "projects":
        projects_dataset(pair, data)
    elif dataset == "edge":
        edge_dataset(pair, data)
    else:
        raise SystemExit(f"unknown dataset {dataset}")


ALL = ["tc1", "tc2", "tc2-stacked", "tc3", "ex-freight", "ex-freight-csv", "ex-pallets", "ex-pallets-csv", "ex-template", "ex-template-metric",
       "fx-no-units", "fx-pallet-csv", "fx-mixed", "fx-overflow", "fx-cartons", "fx-no-weights", "fx-realistic", "fx-parcels",
       "sc-uniform", "sc-partial", "sc-mixed", "sc-two-dest", "projects", "edge"]


def main() -> None:
    ap = argparse.ArgumentParser(description="Compare two development servers call by call")
    ap.add_argument("--a", required=True, help="address of the reference application's server")
    ap.add_argument("--b", required=True, help="address of this program's server")
    ap.add_argument("--a-out", required=True, help="output folder of server A")
    ap.add_argument("--b-out", required=True, help="output folder of server B")
    ap.add_argument("--data", required=True, help="folder with the test cases")
    ap.add_argument("--results", required=True)
    ap.add_argument("--modes", default=None, help="only these optimization modes, e.g. max_cube")
    ap.add_argument("--boxes-only", action="store_true", help="leave the pallet workflow out")
    ap.add_argument("datasets", nargs="*")
    args = ap.parse_args()
    results = Path(args.results)
    results.mkdir(parents=True, exist_ok=True)
    failed = 0
    global MODES, BOXES_ONLY
    if args.modes:
        MODES = tuple(m for m in MODES if m[0] in args.modes.split(","))
    BOXES_ONLY = args.boxes_only
    for dataset in args.datasets or ALL:
        a, b = Side("a", args.a), Side("b", args.b)
        a.out, b.out = str(Path(args.a_out).resolve()), str(Path(args.b_out).resolve())
        a.outs = b.outs = [a.out, b.out]
        pair = Pair(a, b, dataset)
        print(f"dataset {dataset}", flush=True)
        t0 = time.time()
        try:
            run(pair, dataset, Path(args.data))
        except Exception as e:
            import traceback
            traceback.print_exc()
            pair.aspects["(the run itself)"] = {"compared": 1, "different": 1, "cut_short": 0,
                                                "differences": [{"what": "stopped", "diffs": [{"at": "", "a": repr(e), "b": ""}]}]}
        for aspect, row in pair.aspects.items():
            verdict = "identical" if not row["different"] else f"DIFFERENT in {row['different']}"
            cut = (f", {row['cut_short']} cut short by the clock ({row.get('cut_short_identical', 0)} of them identical all the same)"
                   if row["cut_short"] else "")
            print(f"  {aspect}: {verdict} ({row['compared']} compared{cut})", flush=True)
            failed += row["different"]
        (results / f"{dataset}.json").write_text(json.dumps({"dataset": dataset, "seconds": round(time.time() - t0, 1),
                                                             "aspects": pair.aspects, "fault_wordings": pair.wordings}, indent=1), encoding="utf-8")
    print(f"differences: {failed}", flush=True)


if __name__ == "__main__":
    main()
