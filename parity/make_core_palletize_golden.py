"""Reference results for com.warehousecube.core.Palletize, from the original wcapp.palletize.

Run with the original's interpreter and sources:

    PYTHONPATH=../WarehouseCubeApp/src ../WarehouseCubeApp/.venv/Scripts/python.exe parity/make_core_palletize_golden.py

Writes src/test/resources/golden/core/palletize_*.json.

Everything that differs from run to run is fixed, and the Java tests fix it the same way:

* the clock of the warehouse records (``warehouse.now``) is a counter that starts again for every case;
* the ids of new consolidation plans come from a counter (``con-0000000001`` ...);
* the clock that palletize reads for run times and for the deadline of the "whole pallets" search gives
  ``perf_step * k`` at its k-th reading in a case (0.0 throughout unless the case says otherwise);
* the pallet builder is called with every time limit multiplied by 1000, so that no arrangement search is
  cut short by the clock. The script counts the searches that did not run all their variants and refuses
  to write anything if there was one.

A case is a project and a list of steps; the result of every step is recorded. ``fit`` and ``pairs`` of
a consolidation name the callbacks: the recorded answers of the original load planner (replayed in Java,
with fingerprints of what the callback was given), or synthetic rules implemented on both sides.
"""

from __future__ import annotations

import copy
import hashlib
import json
import os
import random
import sys
import time
import types
from dataclasses import replace

HERE = os.path.dirname(os.path.abspath(__file__))
ORIGINAL = os.path.normpath(os.path.join(HERE, "..", "..", "WarehouseCubeApp"))
sys.path.insert(0, os.path.join(ORIGINAL, "tests"))

from wcapp import loadplan as L         # noqa: E402
from wcapp import palletize as Z        # noqa: E402
from wcapp import planner as P          # noqa: E402
from wcapp import warehouse as W        # noqa: E402
import packing.pallets as PP            # noqa: E402
import manifests as M                   # noqa: E402
import pallet_scenarios as S            # noqa: E402

OUT = os.path.join(HERE, "..", "src", "test", "resources", "golden", "core")
PROJECTS = os.path.join(HERE, "..", "src", "test", "resources", "golden", "io", "storage", "projects")
SCALE = 1000.0


# ------------------------------------------------------------------------- fixed sources
class Fix:
    now = 0
    ids = 0
    perf_calls = 0
    perf_step = 0.0
    sabotage = None
    cut = 0
    searches = 0
    spread = 0
    triggered = set()


def tick() -> str:
    Fix.now += 1
    n = Fix.now
    return "2026-01-31T%02d:%02d:%02d+00:00" % (10 + n // 3600, n // 60 % 60, n % 60)


def next_id():
    Fix.ids += 1
    return types.SimpleNamespace(hex="%010x" % Fix.ids + "0" * 22)


def perf() -> float:
    k = Fix.perf_calls
    Fix.perf_calls += 1
    return Fix.perf_step * k


def reset(perf_step=0.0, sabotage=None):
    Fix.now = 0
    Fix.ids = 0
    Fix.perf_calls = 0
    Fix.perf_step = perf_step
    Fix.sabotage = sabotage


W.now = tick
Z.uuid = types.SimpleNamespace(uuid4=next_id)
Z.time = types.SimpleNamespace(perf_counter=perf)

_real_build = Z.build
_real_optimize = PP.optimize
_real_spread = Z.spread_top


def build(p, items, *, mixed, options=None, time_limit=2.0):
    b = _real_build(p, items, mixed=mixed, options=options, time_limit=time_limit * SCALE)
    if Fix.sabotage == "lift":              # the last box of every pallet hangs in the air
        for u in b.units:
            ps = list(u.placements)
            ps[-1] = replace(ps[-1], z=ps[-1].z + 5.0)
            u.placements = ps
    elif Fix.sabotage == "notok":           # the engine's checker is said to have refused every pallet
        for u in b.units:
            u.result.validation["ok"] = False
    return b


def optimize(truck, items, opts):
    r = _real_optimize(truck, items, opts)
    Fix.searches += 1
    if r.variants_run != r.variants_total:
        Fix.cut += 1
    return r


def spread_top(boxes, base, coverage_needed):
    out = _real_spread(boxes, base, coverage_needed)
    if out is not boxes:
        Fix.spread += 1
    return out


Z.build = build
PP.optimize = optimize
Z.spread_top = spread_top


# -------------------------------------------------------------------------------- helpers
def digest(doc) -> str:
    return hashlib.sha1(json.dumps(doc, sort_keys=True).encode()).hexdigest()


def plain(doc):
    return json.loads(json.dumps(doc))


def outcome(fn):
    try:
        return {"ok": fn()}
    except P.PlanError as e:
        Fix.triggered.add(str(e))
        return {"error": str(e), "kind": type(e).__name__}
    except Exception as e:                                  # the request breaks down: not a message for the user
        return {"crash": type(e).__name__}


def x_edit(project, a):
    """A test action: writes straight into the project, to reach states the real actions refuse."""
    for op in a.get("ops") or []:
        kind, path = op[0], op[1]
        target = project
        for k in path[:-1]:
            target = target[k]
        last = path[-1]
        if kind == "set":
            target[last] = copy.deepcopy(op[2])
        elif kind == "del":
            del target[last]
        elif kind == "append":
            target[last].append(copy.deepcopy(op[2]))
    return a.get("message") or "Edited."


EXTRA = {**Z.ACTIONS, "x_edit": x_edit}


def synthetic_fit(spec, chosen, results):
    """A made-up trailer fit, from the number of pallets alone."""
    n = len(chosen) if results is None else len(results)
    sign = -1.0 if spec.get("prefer") == "more" else 1.0
    if spec.get("empty"):
        return {}
    if spec.get("nones"):
        return {"loaded_product_m3": None, "loaded_boxes": None, "load_length_cm": None}
    if spec.get("flat"):
        return {"loaded_product_m3": 5.0, "loaded_boxes": 50, "load_length_cm": 100.0 * n}
    return {"loaded_product_m3": round(10.0 - sign * 0.5 * n, 3), "loaded_boxes": 100 - n, "load_length_cm": 120.0 * n}


def make_fit(spec, record):
    if spec is None:
        return None
    calls = [0]

    def fit(project, chosen, results):
        calls[0] += 1
        entry = {"results": None if results is None else digest(results), "chosen": [p["label"] for p in chosen]}
        record.append(entry)
        try:
            if spec["kind"] == "error" and calls[0] >= spec.get("at", 1):
                raise P.PlanError(spec["message"])
            if spec["kind"] == "replay":
                entry["returns"] = plain(L.trailer_fit(project, chosen, results))
            else:
                Z.refresh(project)
                entry["returns"] = synthetic_fit(spec, chosen, results)
        except P.PlanError as e:
            entry["error"] = str(e)
            raise
        finally:
            entry["project"] = digest(project)
        return entry["returns"]
    return fit


def make_pairs(spec, record):
    if spec is None:
        return None

    def pairs(project, pallets):
        entry = {"labels": [p["label"] for p in pallets], "project": digest(project)}
        record.append(entry)
        if spec["kind"] == "replay":
            got = plain(L.stack_pairs(project, pallets))
        else:
            got = [copy.deepcopy(spec.get("pairs") or []), copy.deepcopy(spec.get("blocked") or [])]
        entry["returns"] = got
        return got[0], got[1]
    return pairs


def resolve(v, results):
    """``{"ref": [step, key, ...]}`` stands for a part of the result of an earlier step."""
    if isinstance(v, dict) and set(v) == {"ref"}:
        target = results[v["ref"][0]]
        for k in v["ref"][1:]:
            target = target[k]
        return copy.deepcopy(target)
    return v


def base_of(project, spec):
    if spec is None:
        return W.base_of(project, {})
    if "of" in spec:
        return W.base_of(project, W.find(project, spec["of"]))
    return spec


def chosen_of(project, labels):
    return [W.find(project, x) for x in labels]


def call(project, step, results):
    a = {k: copy.deepcopy(resolve(v, results)) for k, v in step.items()}
    fn = a["fn"]
    if fn == "widest_gap":
        return Z._widest_gap([tuple(s) for s in a["spans"]], a["lo"], a["hi"])
    if fn == "top_coverage":
        return Z.top_coverage(a["boxes"], base_of(project, a.get("base")))
    if fn == "bears_evenly":
        return Z.bears_evenly(a["boxes"], base_of(project, a.get("base")))
    if fn == "spread_top":
        out = _real_spread(a["boxes"], base_of(project, a.get("base")), a["need"])
        return {"same": out is a["boxes"], "boxes": out}
    if fn == "measure":
        return Z.measure(project, base_of(project, a.get("base")), a["boxes"])
    if fn == "build_steps":
        return Z.build_steps(project, base_of(project, a.get("base")), a["boxes"])
    if fn == "derived_capacity":
        return list(Z.derived_capacity(project, base_of(project, a.get("base")), a["boxes"], a["need"]))
    if fn == "recheck":
        return Z.recheck(project, base_of(project, a.get("base")), a["arrangement"], a["contents"])
    if fn == "validation":
        return Z.validation(project, base_of(project, a.get("base")), a["arrangement"], a["contents"])
    if fn == "carrying_lines":
        return sorted(Z._carrying_lines(a["boxes"]))
    if fn == "restrictions":
        return Z._restrictions(project, a["contents"])
    if fn == "arrange":
        units, left = Z.arrange(project, base_of(project, a.get("base")), a["contents"], max_height=a.get("max_height"),
                                time_limit=a.get("time_limit", 0.5))
        return {"pallets": units, "left": left}
    if fn == "lowest":
        return Z.lowest(project, base_of(project, a.get("base")), a["contents"], a["start"], rounds=a["rounds"],
                        time_limit=a["time_limit"])
    if fn == "packaging":
        p = Z.packaging(base_of(project, a.get("base")), a.get("max_height"), a.get("name", "Pallet"))
        return {"name": p.name, "kind": p.kind, "length": p.length, "width": p.width, "height": p.height, "tare": p.tare,
                "max_height": p.max_height, "max_gross": p.max_gross, "overhang": p.overhang, "pattern": p.pattern,
                "inner": p.inner}
    if fn == "engine_options":
        o = Z.engine_options(project)
        return {"segregation": [[s.a, s.b, s.kind, s.distance] for s in o.segregation], "keep_groups": o.keep_groups,
                "mode": o.mode, "min_support": o.min_support}
    if fn == "group_of":
        return list(Z._group_of(project, W.lines_by_id(project)[a["line_id"]]))
    if fn == "eligible":
        return Z.eligible(project, W.find(project, a["label"]))
    if fn == "stack_capacity":
        p = W.find(project, a["label"])
        return Z.stack_capacity(project, p, W.view(project, p) if a.get("with_view") else None)
    if fn == "optimize_pallet":
        return Z.optimize_pallet(project, a["label"])
    if fn == "label_results":
        Z._label_results(project, chosen_of(project, a["labels"]), a["results"])
        return a["results"]
    if fn == "transfers":
        return Z._transfers(project, chosen_of(project, a["labels"]), a["results"])
    if fn == "conserved":
        return Z._conserved(chosen_of(project, a["labels"]), a["results"])
    if fn == "merge_whole":
        return Z._merge_whole(project, base_of(project, a.get("base")), chosen_of(project, a["labels"]), a["deadline"])
    if fn == "unchanged_since":
        return Z._unchanged_since(project, project["consolidations"][a["plan"]])
    raise KeyError(fn)


def inspect(project):
    out = []
    for p in project["pallets"]:
        v = W.view(project, p)
        out.append({"label": p["label"], "view": v, "capacity": Z.stack_capacity(project, p, v),
                    "eligible": Z.eligible(project, p)})
    return out


def run_case(name, raw, steps, prepare=True, perf_step=0.0, sabotage=None, source=None):
    """Runs the steps on the project and records every result. ``source``: the project comes from a
    file of the storage reference instead of being written into the case."""
    reset(perf_step, sabotage)
    project = W.prepare(copy.deepcopy(raw)) if prepare else copy.deepcopy(raw)
    results = []
    for step in steps:
        op = step["op"]
        if op == "refresh":
            labels = None if step.get("labels") is None else set(step["labels"])
            res = outcome(lambda: {"done": Z.refresh(project, labels), "pallets": project["pallets"]})
        elif op == "inspect":
            res = outcome(lambda: inspect(project))
        elif op == "apply":
            res = outcome(lambda: W.apply(project, copy.deepcopy(step["action"]), EXTRA))
            if "ok" in res:
                project, message = res["ok"]
                res = {"ok": {"project": project, "message": message}}
                if step.get("brief"):
                    res = {"ok": {"digest": digest(project), "message": message}}
        elif op == "edit":
            res = outcome(lambda: x_edit(project, step))
        elif op == "call":
            res = outcome(lambda: call(project, step, results))
        elif op == "consolidate":
            events, fits, pairs = [], [], []
            progress = (lambda ev: events.append(dict(ev))) if step.get("progress") else None
            res = outcome(lambda: Z.consolidate(project, copy.deepcopy(step["request"]), progress=progress,
                                                trailer_fit=make_fit(step.get("fit"), fits),
                                                stack_pairs=make_pairs(step.get("pairs"), pairs)))
            if "ok" in res and step.get("store"):
                project["consolidations"] = [c for c in project["consolidations"] if c["status"] != "proposed"] + [res["ok"]]
            res.update({"events": events, "fit_calls": fits, "pair_calls": pairs, "project": digest(project)})
        else:
            raise KeyError(op)
        results.append(plain(res))
    case = {"name": name, "prepare": prepare, "perf_step": perf_step, "sabotage": sabotage, "steps": steps,
            "results": results}
    if source:
        case["source"] = source
    else:
        case["project"] = raw
    return plain(case)


def write(name, doc):
    os.makedirs(OUT, exist_ok=True)
    path = os.path.join(OUT, f"palletize_{name}.json")
    with open(path, "w", encoding="utf-8", newline="\n") as f:
        json.dump(doc, f, separators=(",", ":"))
    print(f"{name:12s} {os.path.getsize(path) / 1024:9.1f} KB   {time.perf_counter() - T0:7.1f} s")
    return os.path.getsize(path)


def raw_scenario(fn, *args, **kwargs):
    """A scenario of the original's tests as the raw project it is built from."""
    captured = {}

    def build(lines, pallets=(), truck="dry_van_53", settings=None, **more):
        trucks = [M.truck(truck)] if truck else []
        captured["raw"] = {"name": "Synthetic scenario", "trucks": trucks,
                           "active_truck_id": trucks[0]["id"] if trucks else None, "lines": list(lines),
                           "pallets": list(pallets), "pallet_settings": {"tare_kg": 22.0, **(settings or {})}, **more}
        return W.prepare(copy.deepcopy(captured["raw"]))
    real = S.build
    S.build = build
    try:
        fn(*args, **kwargs)
    finally:
        S.build = real
    return plain(captured["raw"])


def built(lines, pallets=(), truck="dry_van_53", settings=None):
    trucks = [M.truck(truck)] if truck else []
    return plain({"name": "Synthetic scenario", "trucks": trucks, "active_truck_id": trucks[0]["id"] if trucks else None,
                  "lines": list(lines), "pallets": list(pallets), "pallet_settings": {"tare_kg": 22.0, **(settings or {})}})


def call_step(fn, **args):
    return {"op": "call", "fn": fn, **args}


# -------------------------------------------------------------------------- the freight
def geo_raw(settings=None, pallets=()):
    """Freight with every handling rule, for the direct cases."""
    lines = [
        S.line("A", 60.0, 50.0, 30.0, 12.0, 400, max_load_kg=200.0),
        S.line("B", 40.0, 30.0, 25.0, 6.0, 400, max_load_kg=120.0),
        S.line("C", 50.0, 50.0, 40.0, 18.0, 400),
        S.line("D", 60.0, 40.0, 40.0, 15.0, 400, rotation="upright", max_load_kg=150.0),
        S.line("E", 30.0, 20.0, 15.0, 2.0, 400, fragile=True),
        S.line("F", 80.0, 60.0, 50.0, 25.0, 400, stackable=False, max_load_kg=10.0),
        S.line("G", 120.0, 100.0, 100.0, 300.0, 40, rotation="upright", max_load_kg=500.0),
        S.line("H", 380.0, 20.0, 20.0, 30.0, 40),
        S.line("I", 61.0, 41.0, 31.0, None, 400, max_load_kg=80.0),
        S.line("J", None, 40.0, 30.0, 5.0, 400),
        S.line("K", 100.0, 20.0, 20.0, 5.0, 400, max_load_kg=60.0),
        S.line("L", 45.5, 35.25, 22.75, 7.3, 400, max_stack=2, max_load_kg=40.0),
        S.line("M", 70.0, 50.0, 60.0, 21.0, 400, rotation="fixed", max_load_kg=90.0),
        S.line("N", 60.0, 50.0, 30.0, 12.0, 400, fragile=True, max_load_kg=30.0, sku=""),
        S.line("O", 60.0, 40.0, 30.0, 9.0, 400, category="Food", max_load_kg=100.0, destination="Dayton, OH",
               order_number="SO-2"),
        S.line("P", 60.0, 40.0, 30.0, 9.0, 400, category="Chemicals", max_load_kg=100.0, order_number="SO-3"),
        S.line("Q", 55.0, 45.0, 35.0, 11.0, 400, allowed_up=["height", "width"], max_load_kg=70.0),
    ]
    for x in lines:
        x["qty_packed"] = x["quantity"]
    return plain({"name": "Direct cases", "trucks": [M.truck("dry_van_53")], "active_truck_id": "t-dry_van_53",
                  "lines": lines, "pallets": list(pallets), "pallet_settings": {"tare_kg": 22.0, **(settings or {})}})


def box(line, x, y, z, l, w, h):
    return {"line_id": "f-" + line, "x": float(x), "y": float(y), "z": float(z), "l": float(l), "w": float(w), "h": float(h)}


DECK = 15.24
BASES = [None,
         {"length_cm": 121.92, "width_cm": 101.6, "deck_height_cm": 15.24, "tare_kg": None, "max_height_cm": 182.88,
          "max_gross_kg": None, "overhang_cm": 0.0},
         {"length_cm": 121.92, "width_cm": 101.6, "deck_height_cm": 15.24, "tare_kg": 22.0, "max_height_cm": 120.0,
          "max_gross_kg": 250.0, "overhang_cm": 2.5},
         {"length_cm": 120.0, "width_cm": 80.0, "deck_height_cm": 14.4, "tare_kg": 25.0, "max_height_cm": 160.0,
          "max_gross_kg": 0.0, "overhang_cm": -1.0},
         {"length_cm": 121.92, "width_cm": 101.6, "deck_height_cm": 15.24, "tare_kg": 0.0, "max_height_cm": 16.0,
          "max_gross_kg": 20.0, "overhang_cm": None}]


def layouts():
    """Hand-made and generated arrangements: lists of boxes on the default deck."""
    z1, z2, z3 = DECK, DECK + 30.0, DECK + 60.0
    full = [box("A", 0, 0, z1, 60, 50, 30), box("A", 60, 0, z1, 60, 50, 30), box("A", 0, 50, z1, 60, 50, 30),
            box("A", 60, 50, z1, 60, 50, 30)]
    out = {
        "empty": [],
        "one": [box("A", 0, 0, z1, 60, 50, 30)],
        "two": full[:2],
        "full layer": full,
        "two layers": full + [dict(b, z=z2) for b in full],
        "three on four": full + [dict(b, z=z2) for b in full[:3]],
        "bearers side by side": full + [box("K", 0, 0, z2, 100, 20, 20), box("K", 0, 20, z2, 100, 20, 20),
                                        box("K", 0, 40, z2, 100, 20, 20)],
        "bearers spread": full + [box("K", 10, 0, z2, 100, 20, 20), box("K", 10, 40, z2, 100, 20, 20),
                                  box("K", 10, 80, z2, 100, 20, 20)],
        "bearers turned": full + [box("K", 0, 0, z2, 20, 100, 20), box("K", 20, 0, z2, 20, 100, 20),
                                  box("K", 40, 0, z2, 20, 100, 20), box("K", 60, 0, z2, 20, 100, 20)],
        "bearers too many": full + [box("K", 0, 20.0 * i, z2, 100, 20, 20) for i in range(5)],
        "bearers two sizes": full + [box("K", 0, 0, z2, 100, 20, 20), box("K", 0, 20, z2, 100, 20, 20),
                                     box("B", 0, 40, z2, 40, 30, 25)],
        "bearers two heights": full + [box("K", 0, 0, z2, 100, 20, 20), box("K", 0, 20, z2, 100, 20, 20),
                                       box("K", 0, 40, z2 + 1.0, 100, 20, 20)],
        "bearers on a narrow layer": full[:1] + [box("K", 0, 0, z2, 20, 20, 20), box("K", 20, 0, z2, 20, 20, 20),
                                                box("K", 40, 0, z2, 20, 20, 20)],
        "top almost level": full + [dict(b, z=z2) for b in full[:2]] + [box("C", 0, 50, z2, 50, 50, 28.0),
                                                                         box("C", 50, 50, z2, 50, 50, 28.0)],
        "fragile on top": full + [box("E", 0, 0, z2, 30, 20, 15), box("N", 60, 50, z2, 60, 50, 30)],
        "fragile below": [box("E", 0, 0, z1, 30, 20, 15), box("B", 0, 0, z1 + 15, 30, 20, 25)],
        "not stackable on top": [box("F", 0, 0, z1, 80, 60, 50), box("F", 0, 60, z1, 60, 40, 50)],
        "not stackable carrying": [box("F", 0, 0, z1, 80, 60, 50), box("B", 0, 0, z1 + 50, 40, 30, 25)],
        "no rating": [box("C", 0, 0, z1, 50, 50, 40), box("C", 50, 0, z1, 50, 50, 40), box("C", 0, 50, z1, 50, 50, 40),
                      box("C", 50, 50, z1, 50, 50, 40)],
        "no weight": [box("I", 0, 0, z1, 61, 41, 31), box("I", 61, 0, z1, 61, 41, 31), box("I", 0, 41, z1, 61, 41, 31),
                      box("I", 61, 41, z1, 61, 41, 31), box("A", 0, 0, z1 + 31, 60, 50, 30)],
        "pyramid": full + [box("A", 30, 25, z2, 60, 50, 30), box("B", 40, 35, z3, 40, 30, 25)],
        "heavy on light": [box("L", 0, 0, z1, 45.5, 35.25, 22.75), box("G", 0, 0, z1 + 22.75, 120, 100, 100)],
        "overlap": [box("A", 0, 0, z1, 60, 50, 30), box("A", 30, 25, z1, 60, 50, 30)],
        "floating": [box("A", 0, 0, z1, 60, 50, 30), box("A", 60, 50, z2, 60, 50, 30)],
        "outside": [box("A", 70, 0, z1, 60, 50, 30), box("A", -5, 60, z1, 60, 50, 30), box("A", 0, 0, z1 - 3, 60, 50, 30)],
        "too high": [box("A", 0, 0, z1 + 30.0 * i, 60, 50, 30) for i in range(6)],
        "turned badly": [box("D", 0, 0, z1, 40, 40, 60), box("M", 60, 0, z1, 50, 70, 60), box("Q", 0, 50, z1, 35, 45, 55)],
        "turned well": [box("D", 0, 0, z1, 40, 60, 40), box("A", 60, 0, z1, 30, 50, 60), box("Q", 0, 50, z1, 55, 35, 45)],
        "no sku": [box("N", 0, 0, z1, 60, 50, 30), box("N", 0, 0, z2, 60, 50, 30)],
        "unknown line": [box("A", 0, 0, z1, 60, 50, 30), box("ZZ", 60, 0, z1, 60, 50, 30)],
        "whole numbers": [{"line_id": "f-A", "x": 0, "y": 0, "z": 15.24, "l": 60, "w": 50, "h": 30},
                          {"line_id": "f-A", "x": 60, "y": 0, "z": 15.24, "l": 60, "w": 50, "h": 30}],
        "nothing wide": [box("A", 0, 0, z1, 0, 50, 30)],
        "with overhang": [box("A", 2.5, 2.5, z1, 60, 50, 30), box("A", 62.5, 2.5, z1, 60, 50, 30),
                          box("A", 2.5, 52.5, z1, 60, 50, 30), box("A", 62.5, 52.5, z1, 60, 50, 30),
                          box("K", 2.5, 0, z2, 100, 20, 20), box("K", 2.5, 20, z2, 100, 20, 20),
                          box("K", 2.5, 40, z2, 100, 20, 20)],
    }
    rng = random.Random(77)
    sizes = {"A": (60.0, 50.0, 30.0), "B": (40.0, 30.0, 25.0), "C": (50.0, 50.0, 40.0), "K": (100.0, 20.0, 20.0),
             "L": (45.5, 35.25, 22.75), "E": (30.0, 20.0, 15.0), "I": (61.0, 41.0, 31.0)}
    for n in range(40):
        boxes, z = [], DECK
        for _layer in range(rng.randint(1, 3)):
            key = rng.choice(sorted(sizes))
            l, w, h = sizes[key]
            if rng.random() < 0.4:
                l, w = w, l
            nx, ny = int(121.92 // l), int(101.6 // w)
            cells = [(i, j) for i in range(nx) for j in range(ny)]
            keep = cells if rng.random() < 0.5 else rng.sample(cells, rng.randint(1, len(cells)))
            jitter = rng.choice([0.0, 0.0, 0.004, 0.3])
            for i, j in sorted(keep):
                boxes.append(box(key, round(i * l + jitter, 4), round(j * w, 4), round(z, 4), l, w, h))
            z += h
        out[f"random {n:02d}"] = boxes
    return out


def geometry_cases():
    cases = []
    rng = random.Random(5)
    steps = []
    for spans in ([], [[0, 10]], [[5, 10], [0, 3]], [[0, 50], [40, 121.92]], [[10, 20], [10, 30], [25, 26]],
                  [[-5, 3], [100, 140]], [[60, 70], [0, 60]], [[0, 0]], [[30, 20]]):
        steps.append(call_step("widest_gap", spans=[[float(a), float(b)] for a, b in spans], lo=0.0, hi=121.92))
        steps.append(call_step("widest_gap", spans=[[float(a), float(b)] for a, b in spans], lo=2.5, hi=104.1))
    for _ in range(60):
        spans = [[round(rng.uniform(-10, 120), rng.choice([0, 1, 4])), 0.0] for _ in range(rng.randint(0, 6))]
        for s in spans:
            s[1] = round(s[0] + rng.uniform(0, 50), 2)
        steps.append(call_step("widest_gap", spans=spans, lo=round(rng.uniform(0, 10), 2), hi=round(rng.uniform(90, 130), 2)))
    cases.append(run_case("widest gap", geo_raw(), steps))

    for name, boxes in layouts().items():
        steps = []
        counts = {}
        for b in boxes:
            counts[b["line_id"]] = counts.get(b["line_id"], 0) + 1
        made = not name.startswith("random")
        bases = BASES if made else [BASES[2] if name.endswith(("3", "7")) else None]
        for base in bases:
            steps.append(call_step("top_coverage", boxes=boxes, base=base))
            steps.append(call_step("bears_evenly", boxes=boxes, base=base))
            for need in ((0.8, 0.45, 0.0) if made else (0.8, 0.0)):
                steps.append(call_step("spread_top", boxes=boxes, base=base, need=need))
                steps.append(call_step("derived_capacity", boxes=boxes, base=base, need=need))
            steps.append(call_step("measure", boxes=boxes, base=base))
            steps.append(call_step("build_steps", boxes=boxes, base=base))
            steps.append(call_step("carrying_lines", boxes=boxes))
            steps.append(call_step("recheck", arrangement={"boxes": boxes}, contents=counts, base=base))
            steps.append(call_step("validation", arrangement={"boxes": boxes, "ok": True}, contents=counts, base=base))
        if not made:
            cases.append(run_case("layout: " + name, geo_raw(), steps))
            continue
        steps.append(call_step("validation", arrangement={"boxes": boxes, "ok": False}, contents=counts))
        steps.append(call_step("validation", arrangement={"boxes": boxes, "ok": None, "space": {}}, contents=counts))
        steps.append(call_step("validation", arrangement={"boxes": boxes,
                                                           "space": {"length": 100.0, "width": 90.0, "height": 100.0}},
                               contents={**counts, "f-B": 0}))
        steps.append(call_step("recheck", arrangement={"boxes": boxes}, contents={**counts, "f-B": 2}))
        steps.append(call_step("recheck", arrangement={"boxes": boxes}, contents={k: v + 1 for k, v in counts.items()}))
        steps.append(call_step("recheck", arrangement={"boxes": boxes}, contents={}))
        steps.append(call_step("restrictions", contents=counts))
        cases.append(run_case("layout: " + name, geo_raw(), steps))

    # more products without a weight or a rating than a note lists
    many = [S.line(f"R{i}", 30.0, 25.0, 20.0, None if i % 4 else 3.0, 40, sku="" if i == 5 else f"R{i}") for i in range(9)]
    for x in many:
        x["qty_packed"] = x["quantity"]
    boxes = [box(f"R{i}", 30.0 * (i % 4), 25.0 * (i // 4), DECK, 30, 25, 20) for i in range(9)]
    boxes += [box(f"R{(i + 1) % 9}", 30.0 * (i % 4), 25.0 * (i // 4), DECK + 20, 30, 25, 20) for i in range(8)]
    counts = {}
    for b in boxes:
        counts[b["line_id"]] = counts.get(b["line_id"], 0) + 1
    cases.append(run_case("more unknowns than a note lists", built(many), [
        call_step("validation", arrangement={"boxes": boxes}, contents=counts),
        call_step("validation", arrangement={"boxes": boxes[:6] + boxes[9:15]},
                  contents={b["line_id"]: 2 for b in boxes[:6]}),
        call_step("derived_capacity", boxes=boxes, need=0.0), call_step("measure", boxes=boxes),
        call_step("restrictions", contents=counts)]))

    steps = [call_step("restrictions", contents={"f-" + k: 1}) for k in "ABCDEFGHIJKLMNOPQ"]
    steps += [call_step("restrictions", contents={}), call_step("restrictions", contents={"f-A": 1, "f-ZZ": 1}),
              call_step("restrictions", contents={"f-E": 0, "f-F": 2, "f-D": 1, "f-I": 3})]
    for k in "ABOP":
        steps.append(call_step("group_of", line_id="f-" + k))
    steps.append(call_step("engine_options"))
    for base in BASES:
        for mh in (None, 0.0, 50.0, 100.0, 500.0, 10.0):
            steps.append(call_step("packaging", base=base, max_height=mh))
    steps.append(call_step("packaging", base=None, max_height=None, name="Half"))
    cases.append(run_case("small helpers", geo_raw(), steps))
    for settings in ({"allow_mixed_destinations": True}, {"keep_orders_separate": True},
                     {"allow_mixed_destinations": True, "keep_orders_separate": True,
                      "separation_rules": [{"a": "Food", "b": "Chemicals"}, {"a": "Glass", "b": "Steel"}],
                      "max_gross_kg": 900.0, "overhang_cm": 3.0, "max_height_cm": 150.0}):
        steps = [call_step("group_of", line_id="f-" + k) for k in "AOP"] + [call_step("engine_options")]
        steps += [call_step("packaging", base=None, max_height=mh) for mh in (None, 80.0)]
        cases.append(run_case("small helpers with settings", geo_raw(settings), steps))
    return cases


# -------------------------------------------------------------------------------- arrange
def arrange_cases():
    cases = []

    def one(name, contents, settings=None, lowest=None, sabotage=None, **args):
        steps = [call_step("arrange", contents={"f-" + k: n for k, n in contents.items()}, **args)]
        if lowest:
            for rounds, limit in lowest:
                steps.append(call_step("lowest", contents={"f-" + k: n for k, n in contents.items()}, base=args.get("base"),
                                       start={"ref": [0, "ok", "pallets", 0]}, rounds=rounds, time_limit=limit))
        cases.append(run_case(name, geo_raw(settings), steps, sabotage=sabotage))

    one("nothing", {})
    one("zero and unknown", {"A": 0, "ZZ": 5, "B": -2})
    one("one box", {"A": 1}, lowest=[(6, 0.3)])
    for n in (4, 8, 12, 17, 24):
        one(f"A x {n}", {"A": n}, lowest=[(6, 0.3), (10, 0.6)])
    one("A x 60: more than one pallet", {"A": 60})
    one("A x 130: full pallets alike", {"A": 130})
    one("B x 30", {"B": 30}, lowest=[(6, 0.3)])
    one("C x 9", {"C": 9}, lowest=[(6, 0.3)])
    one("D upright x 10", {"D": 10}, lowest=[(10, 0.6)])
    one("E fragile x 40", {"E": 40}, lowest=[(3, 0.3)])
    one("F not stackable x 3", {"F": 3})
    one("G heavy x 1", {"G": 1}, lowest=[(6, 0.3)])
    one("G heavy x 2", {"G": 2})
    one("H oversize", {"H": 2})
    one("H oversize with others", {"H": 1, "A": 4})
    one("I no weight x 10", {"I": 10})
    one("J no dimensions", {"J": 3})
    one("J no dimensions, none wanted", {"J": 0, "A": 2})
    one("K bearers x 9", {"K": 9})
    one("L max stack 2 x 14", {"L": 14})
    one("M fixed x 5", {"M": 5})
    one("N fragile rated x 9", {"N": 9})
    one("Q allowed up x 8", {"Q": 8}, lowest=[(6, 0.3)])
    one("A + bearers", {"A": 8, "K": 3}, lowest=[(6, 0.3)])
    one("A + bearers, low coverage needed", {"A": 8, "K": 3}, settings={"min_top_coverage": 0.3})
    one("A + B", {"A": 6, "B": 9}, lowest=[(6, 0.3), (10, 0.6)])
    one("A + B + C", {"A": 5, "B": 7, "C": 3}, lowest=[(6, 0.3)])
    one("B + C + D + E", {"B": 6, "C": 4, "D": 3, "E": 10}, lowest=[(6, 0.3)])
    one("L + Q + M", {"L": 5, "Q": 4, "M": 2}, lowest=[(10, 0.6)])
    one("A + F + N", {"A": 4, "F": 1, "N": 2})
    one("I + A", {"I": 4, "A": 4})
    one("mixed, two pallets", {"A": 20, "C": 14, "D": 9})
    one("food and chemicals apart", {"O": 6, "P": 6}, settings={"separation_rules": [{"a": "Food", "b": "Chemicals"}]})
    one("food and chemicals together", {"O": 6, "P": 6})
    for mh in (16.0, 40.0, 50.0, 76.0, 120.0):
        one(f"A x 8 under {mh:g}", {"A": 8}, max_height=mh)
        one(f"A + B under {mh:g}", {"A": 4, "B": 6}, max_height=mh)
    for i, base in enumerate(BASES[1:], start=1):
        one(f"A x 12 on base {i}", {"A": 12}, base=base, lowest=[(6, 0.3)])
        one(f"A + B + K on base {i}", {"A": 6, "B": 5, "K": 2}, base=base)
        one(f"G on base {i}", {"G": 1, "B": 2}, base=base)
    one("overweight in settings", {"G": 1, "A": 4}, settings={"max_gross_kg": 300.0})
    one("overhang in settings", {"A": 9, "C": 5}, settings={"overhang_cm": 5.0}, lowest=[(6, 0.3)])
    one("sabotage: lifted", {"A": 6}, sabotage="lift")
    one("sabotage: refused", {"A": 6, "B": 2}, sabotage="notok")
    rng = random.Random(11)
    keys = "ABCDEIKLMNQ"
    for n in range(24):
        contents = {k: rng.randint(1, 9) for k in rng.sample(keys, rng.randint(1, 4))}
        settings = rng.choice([None, None, {"overhang_cm": 2.0}, {"max_height_cm": 110.0}, {"max_gross_kg": 180.0},
                               {"min_top_coverage": 0.6, "tare_kg": None}])
        one(f"random {n:02d}", contents, settings=settings, lowest=[(6, 0.3)] if n % 3 == 0 else None,
            max_height=rng.choice([None, None, 90.0]))
    return cases


# ---------------------------------------------------------------------------- warehouses
CARTONS = [(40.0, 30.0, 25.0, 8.0), (60.0, 40.0, 30.0, 14.0), (50.0, 50.0, 40.0, 20.0), (60.0, 50.0, 30.0, 12.0),
           (45.5, 35.25, 22.75, 7.3), (30.0, 20.0, 15.0, 2.0), (80.0, 60.0, 40.0, 24.0), (100.0, 20.0, 20.0, 5.0),
           (61.0, 40.5, 33.0, 9.5)]


def world(seed, n_pallets=6, truck="dry_van_53", settings=None, destinations=("Columbus, OH",), plain_lines=False):
    """A generated warehouse: a few products with mixed handling rules on partly filled pallets."""
    rng = random.Random(seed)
    lines, pallets = [], []
    for d, dest in enumerate(destinations):
        keys = []
        for k in range(rng.randint(2, 4)):
            l, w, h, kg = rng.choice(CARTONS)
            more = {}
            if not plain_lines:
                roll = rng.random()
                if roll < 0.15:
                    kg = None
                elif roll < 0.3:
                    more["rotation"] = "upright"
                elif roll < 0.38:
                    more["fragile"] = True
                elif roll < 0.45:
                    more["stackable"] = False
                if rng.random() < 0.7:
                    more["max_load_kg"] = rng.choice([40.0, 90.0, 150.0, 300.0])
                if rng.random() < 0.2:
                    more["category"] = rng.choice(["Food", "Chemicals"])
            else:
                more["max_load_kg"] = 150.0
            key = f"W{d}{k}"
            keys.append(key)
            lines.append(S.line(key, l, w, h, kg, 0, destination=dest, order_number=f"SO-{d + 1}{k % 2}", **more))
        for i in range(n_pallets):
            contents = {key: rng.randint(1, 6) for key in rng.sample(keys, rng.randint(1, min(3, len(keys))))}
            more = {}
            roll = rng.random()
            if not plain_lines:
                if roll < 0.12:
                    more["measured"] = {"length_cm": 122.0, "width_cm": 102.0, "height_cm": rng.choice([60.0, 95.5, 140.0]),
                                        "gross_kg": rng.choice([None, 180.0])}
                elif roll < 0.24:
                    more["max_top_load_kg"] = rng.choice([0.0, 250.0, 400.0])
                elif roll < 0.3:
                    more["stackable"] = False
                elif roll < 0.36:
                    more["measured"] = {"height_cm": 88.0}
            pallets.append(S.pallet(f"PLT-{d + 1}{i + 1:02d}", contents,
                                    "packed" if plain_lines or rng.random() < 0.8 else "in_packing", **more))
            for key, c in contents.items():
                target = next(x for x in lines if x["id"] == "f-" + key)
                target["quantity"] += c
                target["qty_packed"] += c
    for x in lines:
        x["quantity"] += rng.choice([0, 0, 3])
    trucks = [M.truck(truck)] if truck else []
    return plain({"name": f"World {seed}", "trucks": trucks, "active_truck_id": trucks[0]["id"] if trucks else None,
                  "lines": lines, "pallets": pallets, "pallet_settings": {"tare_kg": 22.0, **(settings or {})}})


LOADED = {"truck_id": "t-dry_van_53", "x": 0.0, "y": 0.0, "z": 0.0, "l": 121.92, "w": 101.6, "h": 100.0}


def scenario_raws():
    return {
        "mixed": raw_scenario(S.mixed_manifest),
        "partial 5": raw_scenario(S.partial_pallets, seed=5, n=6),
        "partial 3": raw_scenario(S.partial_pallets, seed=3, n=12),
        "partial 3 x 10": raw_scenario(S.partial_pallets, seed=3, n=10),
        "partial 4": raw_scenario(S.partial_pallets, seed=4, n=6),
        "partial 8": raw_scenario(S.partial_pallets, seed=8, n=5, destinations=("Columbus, OH", "Dayton, OH")),
        "uniform 4": raw_scenario(S.uniform_pallets, 4, height_boxes=1),
        "uniform 6 rated": raw_scenario(S.uniform_pallets, 6, top_load=400.0),
        "uniform 5": raw_scenario(S.uniform_pallets, 5),
        "no weights": built([S.line("A", 60, 40, 30, None, 20), S.line("B", 60, 40, 30, 10.0, 20)],
                                   [S.pallet("P1", {"A": 20}), S.pallet("P2", {"B": 20})], settings={"tare_kg": None}),
        "categories": built([S.line("FOOD", 60, 40, 30, 10, 20, category="Food"),
                                             S.line("CHEM", 60, 40, 30, 10, 20, category="Chemicals")],
                                   [S.pallet("P1", {"FOOD": 10}), S.pallet("P2", {"FOOD": 10}), S.pallet("P3", {"CHEM": 10}),
                                    S.pallet("P4", {"CHEM": 10})],
                                   settings={"separation_rules": [{"a": "Food", "b": "Chemicals"}]}),
        "simulate": built([S.line("a", 60, 50, 30, 12, 30, packed=0), S.line("b", 100, 80, 90, 40, 6, packed=0),
                                           S.line("long", 380, 20, 20, 30, 3, packed=0)]),
    }


def sample(n):
    with open(os.path.join(PROJECTS, f"p{n}.plain.json"), encoding="utf-8") as f:
        return json.load(f)["project"]


def refresh_cases(raws):
    cases = []
    everything = [{"op": "refresh"}, {"op": "inspect"}, {"op": "refresh"}]
    for name in ("mixed", "partial 5", "uniform 4", "uniform 6 rated", "no weights", "categories", "partial 8"):
        cases.append(run_case("scenario: " + name, raws[name], everything))
    for seed in range(1, 9):
        settings = [None, {"overhang_cm": 2.5}, {"tare_kg": None}, {"max_gross_kg": 150.0}, {"max_height_cm": 90.0},
                    {"min_top_coverage": 0.5}, {"length_cm": 120.0, "width_cm": 80.0}, {"allow_mixed_destinations": True}][seed - 1]
        dests = ("Columbus, OH", "Dayton, OH") if seed % 3 == 0 else ("Columbus, OH",)
        cases.append(run_case(f"world {seed}", world(seed, 5, settings=settings, destinations=dests), everything))
    # what makes an estimate or an arrangement stale, and what leaves it alone
    raw = raws["mixed"]
    cases.append(run_case("only some labels", raw, [
        {"op": "refresh", "labels": ["plt-002", "plt-004", "nothing"]}, {"op": "refresh", "labels": []},
        {"op": "inspect"}, {"op": "refresh"}]))
    cases.append(run_case("stale and kept", raw, [
        {"op": "refresh"},
        {"op": "apply", "action": {"type": "optimize_pallet", "label": "PLT-004"}, "brief": True},
        {"op": "apply", "action": {"type": "arrangement", "label": "PLT-004", "decision": "confirm"}, "brief": True},
        {"op": "refresh"}, {"op": "inspect"},
        {"op": "edit", "ops": [["set", ["lines", 1, "weight_kg"], 7.5]]},
        {"op": "refresh"}, {"op": "inspect"},
        {"op": "apply", "action": {"type": "pallet_unassign", "label": "PLT-001", "line_id": "f-A", "count": 20}, "brief": True},
        {"op": "refresh"},
        {"op": "edit", "ops": [["set", ["lines", 0, "length_cm"], None]]},
        {"op": "refresh"}, {"op": "inspect"},
        {"op": "edit", "ops": [["set", ["pallet_settings", "max_height_cm"], 60.0]]},
        {"op": "refresh"}, {"op": "inspect"}]))
    odd = copy.deepcopy(raws["mixed"])
    odd["lines"].append(S.line("LONG", 380.0, 20.0, 20.0, 30.0, 4))
    odd["lines"].append(S.line("BIG", 80.0, 60.0, 50.0, 20.0, 60))
    odd["pallets"] += [S.pallet("PLT-010", {"LONG": 2}), S.pallet("PLT-011", {"BIG": 40}), S.pallet("PLT-012", {}),
                       S.pallet("PLT-013", {"BIG": 4}, base={"max_height_cm": 70.0, "length_cm": 100.0}),
                       S.pallet("PLT-014", {"BIG": 2, "LONG": 1}),
                       S.pallet("PLT-015", {"BIG": 3}, measured={"length_cm": 125.0, "width_cm": 104.0, "height_cm": 71.0,
                                                               "gross_kg": 90.0}, stacked_on="PLT-011"),
                       S.pallet("PLT-016", {"BIG": 2}, loaded=LOADED),
                       S.pallet("PLT-017", {"BIG": 2}, exception={"reason": "damaged", "note": ""}),
                       S.pallet("PLT-018", {"BIG": 2}, stackable=False),
                       S.pallet("PLT-019", {"BIG": 2}, max_top_load_kg=0.0),
                       S.pallet("PLT-020", {"BIG": 2}, max_top_load_kg=120.0),
                       S.pallet("PLT-021", {"FRAG": 6}), S.pallet("PLT-022", {"LOOSE": 3, "BIG": 1})]
    odd["lines"].append(S.line("FRAG", 40.0, 30.0, 20.0, 4.0, 6, fragile=True))
    odd["lines"].append(S.line("LOOSE", 50.0, 40.0, 30.0, 8.0, 3, stackable=False))
    cases.append(run_case("oversize, too many, empty, own base, stacked, loaded", plain(odd), everything))
    # the sample projects of the storage reference: their estimates are worked out again
    for n, labels in ((26, None), (24, 14), (25, 3)):
        project = W.prepare(sample(n))
        keys = [W.key_of(p["label"]) for p in project["pallets"]]
        keys = keys if labels is None else keys[:labels]
        ops = []
        for i, p in enumerate(project["pallets"]):
            if W.key_of(p["label"]) in keys:
                ops.append(["set", ["pallets", i, "estimate"], None])
        steps = [{"op": "edit", "ops": ops}, {"op": "refresh", "labels": keys}, {"op": "refresh"}]
        case = run_case(f"sample project p{n}", sample(n), steps, source=f"p{n}.plain.json")
        # the pallets of the big samples are compared by fingerprint, the estimates in full
        for r in case["results"][1:]:
            pallets = r["ok"]["pallets"]
            r["ok"] = {"done": r["ok"]["done"], "digest": digest(pallets),
                       "estimates": [p["estimate"] for p in pallets if W.key_of(p["label"]) in keys]}
        case["brief"] = True
        cases.append(case)
    return cases


def optimize_cases(raws):
    cases = []
    p5 = W.prepare(copy.deepcopy(raws["partial 5"]))
    steps = [{"op": "refresh"}]
    for p in p5["pallets"]:
        steps.append({"op": "apply", "action": {"type": "optimize_pallet", "label": p["label"]}})
    cases.append(run_case("every pallet of a scenario", raws["partial 5"], steps))
    label = max(W.views(p5), key=lambda v: v["boxes"])["label"]
    cases.append(run_case("proposal, confirmed", raws["partial 5"], [
        {"op": "apply", "action": {"type": "optimize_pallet", "label": label}},
        {"op": "refresh"}, {"op": "inspect"},
        {"op": "apply", "action": {"type": "arrangement", "label": label, "decision": "confirm"}},
        {"op": "refresh"}, {"op": "inspect"},
        {"op": "apply", "action": {"type": "optimize_pallet", "label": label.lower()}},
        {"op": "apply", "action": {"type": "arrangement", "label": label, "decision": "reject"}}]))
    cases.append(run_case("proposal goes stale", raws["mixed"], [
        {"op": "apply", "action": {"type": "optimize_pallet", "label": "PLT-004"}},
        {"op": "apply", "action": {"type": "pallet_unassign", "label": "PLT-004", "line_id": "f-B", "count": 3}},
        {"op": "apply", "action": {"type": "arrangement", "label": "PLT-004", "decision": "confirm"}},
        {"op": "inspect"}]))
    for name, height in (("lower", 175.0), ("no lower", None), ("higher", 40.0), ("height only", 150.0)):
        steps = [{"op": "refresh"}, {"op": "call", "fn": "optimize_pallet", "label": "PLT-005"}]
        raw = copy.deepcopy(raws["mixed"])
        if name == "height only":
            raw["pallets"][4]["measured"] = {"height_cm": height}
            cases.append(run_case("measured: " + name, raw, steps))
            continue
        if height is None:
            probe = W.prepare(copy.deepcopy(raw))
            Z.optimize_pallet(probe, "PLT-005")
            height = round(W.find(probe, "PLT-005")["proposal"]["height_cm"] + 0.2, 2)
        raw["pallets"][4]["measured"] = {"length_cm": 122.0, "width_cm": 102.0, "height_cm": height, "gross_kg": 260.0}
        cases.append(run_case("measured: " + name, raw, steps + [
            {"op": "apply", "action": {"type": "optimize_pallet", "label": "PLT-005"}}]))
    odd = copy.deepcopy(raws["mixed"])
    odd["lines"].append(S.line("LONG", 380.0, 20.0, 20.0, 30.0, 4))
    odd["lines"].append(S.line("BIG", 80.0, 60.0, 50.0, 20.0, 80))
    odd["lines"].append(S.line("NODIM", None, 60.0, 50.0, 20.0, 5))
    odd["pallets"] += [S.pallet("PLT-010", {"LONG": 2}), S.pallet("PLT-011", {"BIG": 40}), S.pallet("PLT-012", {}),
                       S.pallet("PLT-014", {"BIG": 2, "LONG": 1}), S.pallet("PLT-016", {"BIG": 2}, loaded=LOADED),
                       S.pallet("PLT-017", {"BIG": 30, "LONG": 1}), S.pallet("PLT-018", {"NODIM": 2}),
                       S.pallet("Palette été", {"BIG": 3}, barcode="BC-77")]
    steps = [{"op": "apply", "action": {"type": "optimize_pallet", "label": x}}
             for x in ("PLT-010", "PLT-011", "PLT-012", "PLT-014", "PLT-016", "PLT-017", "PLT-018", "nowhere", None, "bc-77")]
    steps.append({"op": "apply", "action": {"type": "optimize_pallet"}})
    cases.append(run_case("refusals", plain(odd), steps))
    for sabotage in ("lift", "notok"):
        cases.append(run_case("did not pass the checks: " + sabotage, raws["mixed"], [
            {"op": "apply", "action": {"type": "optimize_pallet", "label": "PLT-001"}}], sabotage=sabotage))
    for seed in (2, 4, 6):
        raw = world(seed, 4)
        steps = []
        for p in raw["pallets"]:
            steps.append({"op": "apply", "action": {"type": "optimize_pallet", "label": p["label"]}})
        steps.append({"op": "inspect"})
        cases.append(run_case(f"world {seed}", raw, steps))
    cases.append(run_case("simulated picking builds only what fits", raws["simulate"], [
        {"op": "apply", "action": {"type": "simulate", "seed": 4}}, {"op": "refresh"}, {"op": "inspect"}]))
    cases.append(run_case("simulated picking on the order book", raws["mixed"], [
        {"op": "apply", "action": {"type": "simulate", "seed": 11}},
        {"op": "apply", "action": {"type": "simulate", "seed": "x"}},
        {"op": "apply", "action": {"type": "simulate_clear"}}]))
    nodim = copy.deepcopy(raws["simulate"])
    nodim["lines"].append(S.line("nodim", None, 20, 20, 3, 4, packed=0))
    cases.append(run_case("simulated picking with freight that cannot be arranged", plain(nodim), [
        {"op": "apply", "action": {"type": "simulate", "seed": 2}}]))
    return cases


STRATEGIES = [s["key"] for s in W.STRATEGIES]
REPLAY = {"kind": "replay"}


def con(request, fit=None, pairs=None, progress=False, store=False):
    return {"op": "consolidate", "request": request, "fit": fit, "pairs": pairs, "progress": progress, "store": store}


def consolidate_cases(raws):
    cases = []

    def each_strategy(name, raw, request, fit=REPLAY, pairs=REPLAY, strategies=STRATEGIES, **more):
        for s in strategies:
            cases.append(run_case(f"{name}: {s}", raw, [con({**request, "strategy": s}, fit, pairs, progress=True)], **more))

    labels12 = [p["label"] for p in raws["partial 3"]["pallets"]]
    each_strategy("12 partial pallets", raws["partial 3"], {"labels": labels12})
    each_strategy("two destinations", raws["partial 8"], {"all": True}, strategies=["min_pallets", "balanced", "stack_pallets"])
    cases.append(run_case("one destination of two", raws["partial 8"], [
        con({"all": True, "destination": " dayton, oh ", "strategy": "min_pallets"}),
        con({"all": True, "destination": "Nowhere", "strategy": "min_pallets"}),
        con({"all": True, "destination": 5, "strategy": "min_pallets"})]))
    mixed_dest = copy.deepcopy(raws["partial 8"])
    mixed_dest["pallet_settings"]["allow_mixed_destinations"] = True
    cases.append(run_case("destinations may be mixed", mixed_dest, [con({"all": True, "strategy": "min_pallets"}, progress=True)]))
    orders = world(21, 6, plain_lines=True, settings={"keep_orders_separate": True})
    cases.append(run_case("orders kept apart", orders, [con({"all": True, "strategy": "min_pallets"}),
                                                        con({"all": True, "strategy": "min_handling"})]))
    # targets
    least = Z.consolidate(W.prepare(copy.deepcopy(raws["partial 3"])), {"all": True, "strategy": "min_pallets"})
    least = least["metrics"]["proposed_pallets"]
    steps = [con({"all": True, "strategy": "min_pallets", "target": t}, progress=True)
             for t in (least, least + 1, least + 2, 1, 12, 15, str(least + 1), float(least), True, "", None)]
    cases.append(run_case("targets", raws["partial 3"], steps))
    steps = [con({"all": True, "strategy": s, "target": least + 2}, fit={"kind": "synthetic"}) for s in
             ("balanced", "max_utilization", "min_handling", "best_trailer_fit")]
    steps += [con({"all": True, "strategy": "min_pallets", "target": t}) for t in ("abc", [], {}, 0, -3, "2.5", 2.9, "nan")]
    steps += [con({"all": True, "strategy": "min_pallets", "target": float("nan")}),
              con({"all": True, "strategy": "min_pallets", "target": float("inf")}),
              con({"all": True, "strategy": "stack_pallets", "target": "abc"}, pairs=REPLAY)]
    cases.append(run_case("targets with other strategies, and refused", raws["partial 3 x 10"], steps))
    # the original's other scenarios
    cases.append(run_case("missing weights", raws["no weights"], [
        con({"labels": ["P1", "P2"], "strategy": "min_pallets"}),
        con({"labels": ["P1", "P2"], "strategy": "stack_pallets"}, pairs=REPLAY),
        con({"labels": ["p2", "P1", "P2 "], "strategy": "balanced"}, fit=REPLAY)]))
    cases.append(run_case("categories kept apart", raws["categories"], [
        con({"all": True, "strategy": "min_pallets"}, progress=True), con({"all": True}, pairs=REPLAY),
        con({"all": True, "strategy": "max_utilization"})]))
    each_strategy("uniform pallets, rated", raws["uniform 6 rated"], {"all": True}, strategies=["stack_pallets", "balanced",
                                                                                              "best_trailer_fit"])
    each_strategy("uniform pallets, no rating", raws["uniform 5"], {"all": True}, strategies=["stack_pallets", "min_pallets"])
    each_strategy("order book", raws["mixed"], {"all": True})
    cases.append(run_case("order book: three labels", raws["mixed"], [
        con({"labels": ["PLT-001", "PLT-002", "PLT-003"], "strategy": "min_pallets"}),
        con({"labels": "PLT", "strategy": "min_pallets"}),
        con({"labels": ["PLT-001", "plt-001", "PLT-002"]}, pairs=REPLAY),
        con({"labels": {"PLT-001": 1, "PLT-003": 2}, "strategy": "min_handling"}),
        con({"labels": 7, "strategy": "min_handling"})]))
    # generated warehouses, every strategy, with and without a truck
    for seed in range(1, 7):
        settings = [None, {"overhang_cm": 2.5}, {"tare_kg": None}, {"stack_mode": "single"},
                    {"allow_mixed_destinations": True, "min_top_coverage": 0.5}, {"max_height_cm": 120.0}][seed - 1]
        dests = ("Columbus, OH", "Dayton, OH") if seed == 5 else ("Columbus, OH",)
        truck = [None, "dry_van_53", "box_26"][seed % 3]
        raw = world(40 + seed, 6 if seed != 5 else 4, truck=truck, settings=settings, destinations=dests)
        each_strategy(f"world {40 + seed}", raw, {"all": True}, fit=REPLAY if truck else None)
    for seed in (51, 52, 53):
        raw = world(seed, 7, plain_lines=True)
        each_strategy(f"plain world {seed}", raw, {"all": True})
        cases.append(run_case(f"plain world {seed}: synthetic fits", raw, [
            con({"all": True, "strategy": "best_trailer_fit"}, fit={"kind": "synthetic"}),
            con({"all": True, "strategy": "best_trailer_fit"}, fit={"kind": "synthetic", "prefer": "more"}),
            con({"all": True, "strategy": "balanced"}, fit={"kind": "synthetic", "prefer": "more"}),
            con({"all": True, "strategy": "balanced"}, fit={"kind": "synthetic", "flat": True}),
            con({"all": True, "strategy": "best_trailer_fit"}, fit={"kind": "synthetic", "flat": True}),
            con({"all": True, "strategy": "best_trailer_fit"}, fit={"kind": "synthetic", "empty": True}),
            con({"all": True, "strategy": "balanced"}, fit={"kind": "synthetic", "nones": True}),
            con({"all": True, "strategy": "best_trailer_fit"}, fit={"kind": "error", "message": "The truck has no floor."}),
            con({"all": True, "strategy": "balanced"}, fit={"kind": "error", "message": "Nothing fits.", "at": 2}),
            con({"all": True, "strategy": "min_pallets"}, fit={"kind": "error", "message": "Nothing fits.", "at": 3}),
            con({"all": True, "strategy": "best_trailer_fit"}),
            con({"all": True, "strategy": "stack_pallets"}, fit={"kind": "synthetic"}, pairs=REPLAY),
            con({"all": True, "strategy": "stack_pallets"}, fit={"kind": "error", "message": "The truck has no floor."},
                pairs=REPLAY)]))
    no_truck = world(52, 7, plain_lines=True, truck=None)
    cases.append(run_case("no truck", no_truck, [
        con({"all": True, "strategy": "best_trailer_fit"}, fit={"kind": "synthetic"}),
        con({"all": True, "strategy": "balanced"}, fit={"kind": "synthetic"}),
        con({"all": True, "strategy": "stack_pallets"}, pairs=REPLAY)]))
    bad_truck = world(52, 7, plain_lines=True)
    bad_truck["trucks"][0]["length_cm"] = None
    bad_truck["trucks"].append(M.truck("box_26"))
    cases.append(run_case("a truck that cannot be used, and another one", plain(bad_truck), [
        con({"all": True, "strategy": "min_pallets"}, fit={"kind": "synthetic"}, progress=True),
        {"op": "edit", "ops": [["set", ["active_truck_id"], "t-box_26"]]},
        con({"all": True, "strategy": "min_pallets"}, fit={"kind": "synthetic"}, progress=True),
        {"op": "edit", "ops": [["set", ["active_truck_id"], "gone"], ["set", ["trucks", 0, "length_cm"], 1600.2],
                               ["set", ["trucks", 0, "door_height_cm"], None], ["set", ["trucks", 0, "clearance_top_cm"], 20.0]]},
        con({"all": True, "strategy": "balanced"}, fit={"kind": "synthetic"}, progress=True)]))
    # the clock: the search for whole pallets to empty stops at its deadline
    cases.append(run_case("deadline of the whole-pallet search", world(52, 7, plain_lines=True), [
        con({"all": True, "strategy": "min_handling"}, progress=True)], perf_step=7.0))
    cases.append(run_case("run time on the clock", world(52, 7, plain_lines=True), [
        con({"all": True, "strategy": "min_handling"}), con({"all": True, "strategy": "stack_pallets"}, pairs=REPLAY)],
        perf_step=0.125))
    # stacking with made-up answers of the stacking checks
    u5 = raws["uniform 5"]

    def pair(lower, upper, status="verified", reasons=()):
        return {"lower": lower, "upper": upper, "status": status, "reasons": list(reasons)}
    stack_steps = [
        con({"all": True, "strategy": "stack_pallets"}),
        con({"all": True, "strategy": "stack_pallets"}, pairs={"kind": "fixed"}),
        con({"all": True, "strategy": "stack_pallets"}, pairs={"kind": "fixed", "blocked": [
            {"label": "PLT-009", "reason": "not here"}, {"label": "PLT-002", "reason": "too heavy for any partner"}]}),
        con({"all": True}, pairs={"kind": "fixed", "pairs": [pair("PLT-001", "PLT-002")]}),
        con({"all": True}, pairs={"kind": "fixed", "pairs": [pair("PLT-001", "PLT-002", "unverified", ["No rating."])],
                                  "blocked": [{"label": "PLT-003", "reason": ""}]}),
        con({"all": True}, pairs={"kind": "fixed", "pairs": [pair("PLT-001", "PLT-002", "unverified"),
                                                             pair("PLT-004", "PLT-003", "unverified")],
                                  "blocked": [{"label": "PLT-005", "reason": "no partner of its size"}]},
            fit={"kind": "synthetic"}),
        con({"labels": ["PLT-001", "PLT-002", "PLT-003", "PLT-004"]},
            pairs={"kind": "fixed", "pairs": [pair("PLT-001", "PLT-002"), pair("PLT-004", "PLT-003")]}, fit=REPLAY),
        con({"all": True}, pairs={"kind": "fixed", "pairs": [pair("PLT-001", "PLT-099")]}),
    ]
    cases.append(run_case("stacking with fixed answers", u5, stack_steps))
    unknown = copy.deepcopy(raws["no weights"])
    unknown["lines"].append(S.line("NODIM", None, 40, 30, 5.0, 4))
    unknown["pallets"].append(S.pallet("P3", {"NODIM": 4}))
    cases.append(run_case("stacking without heights and weights", plain(unknown), [
        con({"all": True}, pairs={"kind": "fixed", "pairs": [pair("P1", "P2", "unverified")]}),
        con({"all": True}, pairs={"kind": "fixed", "pairs": [pair("P1", "P3")]}),
        con({"all": True}, pairs=REPLAY),
        con({"all": True, "strategy": "min_pallets"})]))
    # refusals
    odd = copy.deepcopy(raws["mixed"])
    odd["lines"].append(S.line("LONG", 380.0, 20.0, 20.0, 30.0, 4))
    odd["lines"].append(S.line("BIG", 80.0, 60.0, 50.0, 20.0, 80))
    odd["pallets"] += [S.pallet("PLT-010", {"LONG": 2}), S.pallet("PLT-012", {}),
                       S.pallet("PLT-013", {"BIG": 4}, base={"max_height_cm": 70.0}),
                       S.pallet("PLT-015", {"BIG": 3}, stacked_on="PLT-003"),
                       S.pallet("PLT-016", {"BIG": 2}, loaded=LOADED),
                       S.pallet("PLT-017", {"BIG": 2}, exception={"reason": "damaged", "note": ""}),
                       S.pallet("PLT-018", {"BIG": 2}), S.pallet("PLT-019", {"BIG": 2}), S.pallet("PLT-020", {"BIG": 2})]
    odd["consolidations"] = [{"id": "con-old", "status": "approved", "labels": ["PLT-018", "plt-019"], "transfers": [],
                              "before": {}, "result": [], "eliminated": [], "validation": {"ok": True}},
                             {"id": "con-older", "status": "rejected", "labels": ["PLT-020"], "transfers": []}]
    cases.append(run_case("refusals", plain(odd), [
        con({"all": True, "strategy": "smallest"}), con({"all": True, "strategy": 5}),
        con({"labels": ["PLT-001", "PLT-012", "PLT-015", "PLT-003", "PLT-016", "PLT-017", "PLT-018", "PLT-019"],
             "strategy": "min_pallets"}),
        con({"labels": ["PLT-001", "PLT-077"], "strategy": "min_pallets"}),
        con({"labels": ["PLT-001"], "strategy": "min_pallets"}), con({"labels": [], "strategy": "min_pallets"}),
        con({"strategy": "min_pallets"}), con({"all": True, "destination": "Nowhere", "strategy": "balanced"}),
        con({"labels": ["PLT-001", "PLT-013"], "strategy": "min_pallets"}),
        con({"labels": ["PLT-001", "PLT-002"], "strategy": "stack_pallets"}),
        con({"labels": ["PLT-001", "PLT-010"], "strategy": "min_pallets"}),
        con({"labels": ["PLT-001", "PLT-020", "PLT-002"], "strategy": "min_pallets"}, progress=True),
        con({"all": True, "strategy": "min_handling"}),
        {"op": "inspect"}]))
    nodim = copy.deepcopy(raws["mixed"])
    nodim["lines"].append(S.line("NODIM", None, 60.0, 50.0, 20.0, 5))
    nodim["pallets"].append(S.pallet("PLT-030", {"NODIM": 2}))
    cases.append(run_case("freight that cannot be arranged", plain(nodim), [
        con({"labels": ["PLT-001", "PLT-030"], "strategy": "min_pallets"}),
        con({"labels": ["PLT-001", "PLT-030"], "strategy": "stack_pallets"}, pairs={"kind": "fixed"})]))
    for sabotage in ("lift", "notok"):
        cases.append(run_case("nothing passes the checks: " + sabotage, raws["partial 4"], [
            con({"all": True, "strategy": "min_pallets"}, progress=True)], sabotage=sabotage))
    # the sample projects
    p26 = W.prepare(sample(26))
    labels = [p["label"] for p in p26["pallets"]]
    cases.append(run_case("sample project p26", sample(26), [
        con({"all": True, "strategy": s}, fit=REPLAY, pairs=REPLAY, progress=True) for s in STRATEGIES] + [
        con({"labels": labels[:4], "strategy": "min_pallets", "target": 2})], source="p26.plain.json"))
    p24 = W.prepare(sample(24))
    labels = [p["label"] for p in p24["pallets"] if not Z.eligible(p24, p)]
    cases.append(run_case("sample project p24", sample(24), [
        con({"labels": labels[:6], "strategy": "min_pallets"}), con({"labels": labels[6:11], "strategy": "balanced"}),
        con({"labels": labels[:8], "strategy": "stack_pallets"}, pairs=REPLAY)], source="p24.plain.json"))
    p25 = W.prepare(sample(25))
    free = [p["label"] for p in p25["pallets"] if not Z.eligible(p25, p)]
    busy = [p["label"] for p in p25["pallets"] if Z.eligible(p25, p)]
    steps = [con({"labels": busy[:3] + free[:1], "strategy": "min_pallets"})]
    if len(free) >= 2:
        steps += [con({"labels": free[:4], "strategy": "stack_pallets"}, pairs=REPLAY),
                  con({"labels": free[:3], "strategy": "min_pallets"})]
    cases.append(run_case("sample project p25", sample(25), steps, source="p25.plain.json"))
    return cases


def flow_cases(raws):
    cases = []

    def approve(plan_id):
        return {"op": "apply", "action": {"type": "consolidation_decide", "id": plan_id, "decision": "approve"}}

    def act(**action):
        return {"op": "apply", "action": action}

    one = "con-0000000001"
    # the original's test: nothing changes until the transfers are confirmed
    cases.append(run_case("approve, tick, confirm", raws["partial 3 x 10"], [
        con({"all": True, "strategy": "min_pallets"}, store=True),
        act(type="transfer_done", id=one, all=True),
        act(type="consolidation_confirm", id=one),
        approve(one),
        approve(one),
        act(type="consolidation_confirm", id=one),
        act(type="transfer_done", id=one, index=0),
        act(type="transfer_done", id=one, index=1, done=False),
        act(type="transfer_done", id=one, index="2"),
        act(type="transfer_done", id=one, index=-1),
        act(type="transfer_done", id=one, index=999),
        act(type="transfer_done", id=one),
        act(type="transfer_done", id=one, index="x"),
        act(type="transfer_done", id=one, index=None),
        act(type="transfer_done", id=one, index=0, done=None),
        act(type="transfer_done", id=one, all=True, done=0),
        act(type="transfer_done", id=one, all=True),
        act(type="consolidation_delete", id=one),
        act(type="consolidation_confirm", id=one),
        {"op": "inspect"},
        act(type="consolidation_confirm", id=one),
        act(type="consolidation_decide", id=one, decision="reject"),
        act(type="consolidation_decide", id=one, decision="approve"),
        act(type="transfer_done", id=one, all=True),
        act(type="consolidation_delete", id=one),
        act(type="consolidation_delete", id=one),
        {"op": "refresh"}, {"op": "inspect"}]))
    cases.append(run_case("two pallets become one", raws["uniform 4"], [
        con({"labels": ["PLT-001", "PLT-002"], "strategy": "min_pallets"}, store=True),
        approve(one), act(type="transfer_done", id=one, all=True), act(type="consolidation_confirm", id=one),
        {"op": "refresh"}, {"op": "inspect"}]))
    cases.append(run_case("one transfer left", raws["partial 4"], [
        con({"all": True, "strategy": "min_pallets"}, store=True),
        approve(one),
        act(type="transfer_done", id=one, all=True),
        act(type="transfer_done", id=one, index=0, done=False),
        act(type="consolidation_confirm", id=one),
        act(type="transfer_done", id=one, index=0),
        act(type="consolidation_confirm", id=one),
        {"op": "refresh"}, {"op": "inspect"}]))
    cases.append(run_case("rejected and proposed again", raws["partial 4"], [
        con({"all": True, "strategy": "min_pallets"}, store=True),
        act(type="consolidation_decide", id=one, decision="reject"),
        act(type="consolidation_decide", id=one, decision="approve"),
        act(type="consolidation_decide", id=one, decision="reject"),
        con({"all": True, "strategy": "min_handling"}, store=True),
        con({"all": True, "strategy": "balanced"}, store=True),
        act(type="consolidation_decide", id="con-0000000002", decision="approve"),
        act(type="consolidation_decide", id="con-0000000003", decision="maybe"),
        act(type="consolidation_decide", id="con-0000000003"),
        approve("con-0000000003"),
        con({"all": True, "strategy": "min_pallets"}),
        act(type="consolidation_delete", id="con-0000000003"),
        act(type="consolidation_decide", id="con-0000000003", decision="reject"),
        act(type="consolidation_delete", id="con-0000000003"),
        act(type="consolidation_delete", id="con-0000000001"),
        act(type="consolidation_delete", id=None),
        act(type="transfer_done", id="nothing", all=True),
        act(type="consolidation_confirm")]))
    first = W.prepare(copy.deepcopy(raws["partial 4"]))["pallets"][0]
    line_id = first["contents"][0]["line_id"]
    cases.append(run_case("stale: contents changed", raws["partial 4"], [
        con({"all": True, "strategy": "min_pallets"}, store=True),
        {"op": "call", "fn": "unchanged_since", "plan": 0},
        act(type="pallet_unassign", label=first["label"], line_id=line_id, count=1),
        {"op": "call", "fn": "unchanged_since", "plan": 0},
        approve(one),
        act(type="pallet_assign", label=first["label"], line_id=line_id, count=1),
        approve(one),
        act(type="pallet_unassign", label=first["label"], line_id=line_id, count=1),
        act(type="transfer_done", id=one, all=True),
        act(type="consolidation_confirm", id=one),
        act(type="consolidation_decide", id=one, decision="reject")]))
    cases.append(run_case("stale: pallet gone, excepted, stacked, in another approved plan", raws["partial 4"], [
        con({"all": True, "strategy": "min_pallets"}, store=True),
        {"op": "edit", "ops": [["set", ["pallets", 1, "exception"], {"reason": "damaged", "note": ""}]]},
        approve(one),
        {"op": "call", "fn": "unchanged_since", "plan": 0},
        {"op": "edit", "ops": [["set", ["pallets", 1, "exception"], None], ["set", ["pallets", 2, "stacked_on"], "PLT-104"]]},
        approve(one),
        {"op": "edit", "ops": [["set", ["pallets", 2, "stacked_on"], None],
                               ["append", ["consolidations"], {"id": "con-other", "status": "approved", "labels": ["plt-106"],
                                                               "transfers": [], "before": {}, "result": [], "eliminated": [],
                                                               "validation": {"ok": True}}]]},
        approve(one),
        {"op": "edit", "ops": [["set", ["consolidations", 1, "status"], "confirmed"],
                               ["set", ["pallets", 0, "label"], "PLT-900"]]},
        approve(one),
        {"op": "call", "fn": "unchanged_since", "plan": 0},
        {"op": "edit", "ops": [["set", ["pallets", 0, "label"], "PLT-101"],
                               ["set", ["consolidations", 0, "validation", "ok"], False]]},
        approve(one),
        {"op": "edit", "ops": [["set", ["consolidations", 0, "validation", "ok"], True]]},
        approve(one),
        act(type="transfer_done", id=one, all=True),
        {"op": "edit", "ops": [["set", ["pallets", 1, "loaded"], LOADED]]},
        act(type="consolidation_confirm", id=one)]))
    cases.append(run_case("the count is checked once more", raws["partial 4"], [
        con({"all": True, "strategy": "min_pallets"}, store=True),
        approve(one),
        act(type="transfer_done", id=one, all=True),
        {"op": "edit", "ops": [["set", ["consolidations", 0, "result", 0, "contents", 0, "count"], 999]]},
        act(type="consolidation_confirm", id=one),
        {"op": "edit", "ops": [["set", ["consolidations", 0, "result", 0, "arrangement"], None],
                               ["set", ["consolidations", 0, "result", 0, "unchanged"], False]]},
        act(type="consolidation_confirm", id=one)]))
    # a plan that changes nothing: confirmed without a transfer
    cases.append(run_case("no change, confirmed", raws["uniform 4"], [
        con({"all": True, "strategy": "best_trailer_fit"}, fit={"kind": "synthetic", "prefer": "more"}, store=True),
        approve(one), act(type="consolidation_confirm", id=one), {"op": "inspect"}]))
    # new labels: more pallets than before
    taken_label = copy.deepcopy(raws["uniform 5"])
    taken_label["pallets"].append(S.pallet("con-001", {}))
    cases.append(run_case("new pallets from a target, a label taken", taken_label, [
        con({"labels": ["PLT-001", "PLT-002"], "strategy": "balanced", "target": "3"}, store=True),
        approve(one), act(type="transfer_done", id=one, all=True), act(type="consolidation_confirm", id=one),
        {"op": "inspect"}]))
    cases.append(run_case("new pallets from a target", raws["uniform 5"], [
        con({"labels": ["PLT-001", "PLT-002"], "strategy": "min_pallets", "target": 3}, store=True),
        approve(one), act(type="transfer_done", id=one, all=True), act(type="consolidation_confirm", id=one),
        {"op": "refresh"}, {"op": "inspect"}]))
    in_packing = copy.deepcopy(raws["partial 4"])
    in_packing["pallets"][1]["packing_status"] = "in_packing"
    in_packing["pallets"][0]["destination"] = "Dock 4"
    in_packing["pallets"].append(S.pallet("CON-001", {}))
    cases.append(run_case("a pallet still in packing, a destination, a taken label", plain(in_packing), [
        con({"all": True, "strategy": "min_pallets"}, store=True),
        approve(one), act(type="transfer_done", id=one, all=True), act(type="consolidation_confirm", id=one),
        {"op": "refresh"}, {"op": "inspect"}]))
    # stacks: whole pallets on each other
    cases.append(run_case("stacks confirmed and taken apart", raws["uniform 6 rated"], [
        con({"all": True}, fit=REPLAY, pairs=REPLAY, store=True),
        approve(one),
        {"op": "inspect"},
        con({"all": True, "strategy": "min_pallets"}),
        act(type="consolidation_confirm", id=one),
        act(type="transfer_done", id=one, index=0),
        act(type="transfer_done", id=one, all=True),
        act(type="consolidation_confirm", id=one),
        {"op": "inspect"},
        con({"all": True}, pairs=REPLAY),
        act(type="pallet_unstack", label="PLT-001"),
        act(type="pallet_unstack", label="PLT-002"),
        {"op": "inspect"}]))
    cases.append(run_case("one stack", raws["uniform 4"], [
        con({"labels": ["PLT-001", "PLT-002"]},
            pairs={"kind": "fixed", "pairs": [{"lower": "PLT-001", "upper": "PLT-002", "status": "unverified",
                                               "reasons": ["No load-bearing information."]}]}, store=True),
        approve(one), act(type="transfer_done", id=one, all=True), act(type="consolidation_confirm", id=one),
        con({"all": True}, pairs={"kind": "fixed"}, store=True),
        approve("con-0000000002"), act(type="consolidation_confirm", id="con-0000000002")]))
    for seed in (61, 62, 63):
        raw = world(seed, 5, plain_lines=seed != 62)
        for strategy in ("min_pallets", "balanced", "stack_pallets"):
            cases.append(run_case(f"world {seed}: {strategy}", raw, [
                con({"all": True, "strategy": strategy}, fit=REPLAY, pairs=REPLAY, store=True),
                approve(one), act(type="transfer_done", id=one, all=True), act(type="consolidation_confirm", id=one),
                {"op": "refresh"}, {"op": "inspect"}]))
    # the helpers of a plan, directly
    probe = W.prepare(copy.deepcopy(raws["partial 4"]))
    labels = [p["label"] for p in probe["pallets"]]
    contents = [{c["line_id"]: c["count"] for c in p["contents"]} for p in probe["pallets"]]
    merged = {}
    for c in contents:
        for k, n in c.items():
            merged[k] = merged.get(k, 0) + n
    half = {k: n // 2 for k, n in merged.items()}
    rest = {k: n - half[k] for k, n in merged.items()}

    def res(c, **more):
        return {"contents": c, "boxes": [], "ok": True, "unchanged": False, **more}
    sets = {
        "as they are": [res(c, label=labels[i], unchanged=True) for i, c in enumerate(contents)],
        "all on one": [res(merged)],
        "two halves": [res(half), res(rest)],
        "one kept, rest pooled": [res(contents[0], label=labels[0], unchanged=True),
                                  res({k: n - contents[0].get(k, 0) for k, n in merged.items()})],
        "a box lost": [res({**merged, next(iter(merged)): merged[next(iter(merged))] - 1})],
        "a box doubled": [res(merged), res({next(iter(merged)): 1})],
        "zero rows": [res({**merged, "f-none": 0})],
        "nothing": [],
        "many small": [res({k: 1}) for k in merged for _ in range(merged[k])][:12],
    }
    steps = []
    for name, results in sets.items():
        steps.append(call_step("conserved", labels=labels, results=results))
        steps.append(call_step("label_results", labels=labels, results=results))
        steps.append(call_step("transfers", labels=labels, results={"ref": [len(steps) - 1, "ok"]}))
        steps.append(call_step("label_results", labels=labels[:3], results=results))
    steps.append(call_step("merge_whole", labels=labels, deadline=1.0))
    steps.append(call_step("merge_whole", labels=labels[:2], deadline=1.0))
    steps.append(call_step("merge_whole", labels=labels, deadline=-1.0))
    steps.append(call_step("merge_whole", labels=[], deadline=1.0))
    taken = copy.deepcopy(raws["partial 4"])
    taken["pallets"] += [S.pallet("con-001", {}), S.pallet("CON-003", {})]
    cases.append(run_case("labels, transfers and whole pallets", plain(taken), steps))
    two = raws["partial 8"]
    probe = W.prepare(copy.deepcopy(two))
    cases.append(run_case("whole pallets of two destinations", two, [
        call_step("merge_whole", labels=[p["label"] for p in probe["pallets"]], deadline=1.0)]))
    return cases


def main():
    sizes = []
    sizes.append(write("constants", {
        "TOP_TOL": Z.TOP_TOL, "SECONDS_PER_BOX": Z.SECONDS_PER_BOX, "MAX_BEARER_GAP_CM": Z.MAX_BEARER_GAP_CM,
        "MIN_BEARER_COVERAGE": Z.MIN_BEARER_COVERAGE, "ACTIONS": list(Z.ACTIONS)}))
    raws = scenario_raws()
    docs = {}
    for name, fn in (("geometry", geometry_cases), ("arrange", arrange_cases)):
        docs[name] = fn()
        sizes.append(write(name, docs[name]))
    for name, fn in (("refresh", refresh_cases), ("optimize", optimize_cases), ("consolidate", consolidate_cases),
                     ("flows", flow_cases)):
        docs[name] = fn(raws)
        sizes.append(write(name, docs[name]))
    steps = sum(len(c["steps"]) for d in docs.values() for c in d)
    print(f"{sum(len(d) for d in docs.values())} cases, {steps} steps, {sum(sizes) / 1024 / 1024:.2f} MB")
    print(f"{Fix.searches} arrangement searches, {Fix.cut} cut short by the clock; {Fix.spread} top layers spread")
    if os.environ.get("PALLETIZE_MESSAGES"):         # the refusals that were met, for checking them off against the source
        with open(os.environ["PALLETIZE_MESSAGES"], "w", encoding="utf-8") as f:
            f.write("\n".join(sorted(Fix.triggered)))
    if Fix.cut:
        raise SystemExit("A search was cut short by the clock: the reference results are not reproducible.")


T0 = time.perf_counter()

if __name__ == "__main__":
    main()
