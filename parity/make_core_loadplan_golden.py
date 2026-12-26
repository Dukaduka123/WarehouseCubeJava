"""Reference results for com.warehousecube.core.LoadPlan, from the original wcapp.loadplan.

Run with the original's interpreter and sources:

    PYTHONPATH=../WarehouseCubeApp/src ../WarehouseCubeApp/.venv/Scripts/python.exe parity/make_core_loadplan_golden.py

Writes src/test/resources/golden/core/loadplan_*.json.

Everything that differs from run to run is fixed, and the Java tests fix it the same way:

* the clock of the warehouse records is a counter that starts again for every case;
* the ids of new loading plans come from a counter (``lp-0000000001`` ...), those of consolidation
  plans from another one (``con-0000000001`` ...);
* the clock that loadplan reads for run times gives ``perf_step * k`` at its k-th reading in a case, and
  so does the one palletize reads;
* the forecasts loadplan remembers between calls are forgotten at the start of every case;
* the search for floor positions (``planner.plan_truck``) and the pallet builder are called with every
  time limit multiplied by 1000, so that no search is cut short by the clock. The script counts the
  searches that did not run all their strategies and refuses to write anything if there was one.

A case is a project and a list of steps; the result of every step is recorded. Large documents are
recorded with their bulky parts (box lists, placements, freight lines, snapshots) replaced by SHA-1
fingerprints, and always with the fingerprint of the whole document, so nothing is left uncompared.
"""

from __future__ import annotations

import copy
import json
import os
import random
import sys
import time
import types

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)

import make_core_palletize_golden as G     # noqa: E402  (fixes the clock, the plan ids and the pallet builder)

L, Z, P, W, M, S = G.L, G.Z, G.P, G.W, G.M, G.S
OUT = G.OUT
SCALE = 1000.0
digest, plain = G.digest, G.plain


# ------------------------------------------------------------------------- fixed sources
class Fix:
    ids = 0
    perf_calls = 0
    perf_step = 0.0
    searches = 0
    cut = 0
    triggered = set()


def next_id():
    Fix.ids += 1
    return types.SimpleNamespace(hex="%010x" % Fix.ids + "0" * 22)


def perf() -> float:
    k = Fix.perf_calls
    Fix.perf_calls += 1
    return Fix.perf_step * k


_real_plan_truck = P.plan_truck


def plan_truck(truck, lines, settings, **more):
    draft = _real_plan_truck(truck, lines, {**settings, "time_limit_s": settings["time_limit_s"] * SCALE}, **more)
    Fix.searches += 1
    if draft["summary"]["variants_run"] != draft["summary"]["variants_total"]:
        Fix.cut += 1
    return draft


L.uuid = types.SimpleNamespace(uuid4=next_id)
L.time = types.SimpleNamespace(perf_counter=perf)
P.plan_truck = plan_truck


def reset(perf_step=0.0):
    G.reset(perf_step)
    Fix.ids = 0
    Fix.perf_calls = 0
    Fix.perf_step = perf_step
    L._FORECASTS.clear()


# -------------------------------------------------------------------------------- views
BULK = ("boxes", "steps", "placements", "lines", "snapshot", "positions", "estimate", "proposal")


def shrink(doc):
    """The document with its bulky parts replaced by fingerprints."""
    if isinstance(doc, dict):
        out = {}
        for k, v in doc.items():
            if k in BULK and isinstance(v, (dict, list)) and v:
                out[k] = {"#": digest(v), "n": len(v)}
            else:
                out[k] = shrink(v)
        return out
    if isinstance(doc, list):
        return [shrink(v) for v in doc]
    return doc


TINY_UNIT = ("label", "kind", "group", "placed", "step", "tier", "on", "under", "stack", "built", "reason", "x", "y", "z",
             "l", "w", "h")


def tiny(record):
    """The figures of a plan record, and the fingerprint of all of it."""
    return {"digest": digest(record), "id": record["id"], "statement": record["statement"], "metrics": record["metrics"],
            "notes": record["notes"], "diff": record["diff"], "excluded": record["excluded"],
            "unverified": record["unverified"], "valid": record["plan"]["valid"], "version": record.get("version"),
            "warnings": record["plan"]["warnings"][:30],
            "units": [[u.get(k) for k in TINY_UNIT] for u in record["units"]]}


def view_of(doc, view):
    if doc is None:
        return None
    if view == "full":
        return doc
    if view == "slim":
        return {"digest": digest(doc), "doc": shrink(doc)}
    if view == "tiny":
        return tiny(doc)
    raise KeyError(view)


def state(project, view):
    load = project["load"]
    if view == "light":
        return {"digest": digest(project), "events": load["events"][-2:]}
    return {"digest": digest(project),
            "load": {"mode": load["mode"], "reserve": load["reserve"], "plan": view_of(load["plan"], "tiny"),
                     "pending": view_of(load["pending"], "tiny"), "versions": shrink(load["versions"]),
                     "events": load["events"][-12:]},
            "pallets": [[p["label"], p["packing_status"], p["loaded"], p["stacked_on"], p["exception"]]
                        for p in project["pallets"]],
            "consolidations": [[c.get("id"), c.get("status"), c.get("kind")] for c in project["consolidations"]]}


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
        elif kind == "copy":
            source = project
            for k in op[2]:
                source = source[k]
            target[last] = copy.deepcopy(source)
        elif kind == "add":
            target[last] = target[last] + op[2]
    return a.get("message") or "Edited."


EXTRA = {**Z.ACTIONS, **L.ACTIONS, "x_edit": x_edit}


def unit_of(project, spec):
    """A loading unit for the direct cases: a pallet of the project with changes, or a written-out one."""
    if "raw" in spec:
        return copy.deepcopy(spec["raw"])
    Z.refresh(project)
    pallet = W.find(project, spec["label"])
    return {**L._unit(project, pallet, W.view(project, pallet), spec.get("kind", "ready")), **copy.deepcopy(spec.get("ch") or {})}


def truck_of(project, spec):
    if spec == "active":
        return L.active_truck(project)
    return copy.deepcopy(spec)


def sets_view(sets):
    return shrink(sets)


def call(project, step):
    a = copy.deepcopy(step)
    fn = a["fn"]
    if fn == "usable_height":
        return L.usable_height(a["truck"])
    if fn == "plan_settings":
        return L.plan_settings(project, a.get("seconds"))
    if fn == "stands_on":
        return L.stands_on(project, W.find(project, a["label"]))
    if fn == "unit":
        Z.refresh(project)
        pallet = W.find(project, a["label"])
        return shrink(L._unit(project, pallet, W.view(project, pallet), a["kind"]))
    if fn == "pair_check":
        opts = P.pack_options(project["settings"])
        return L.pair_check(project, truck_of(project, a.get("truck")), unit_of(project, a["lower"]),
                            unit_of(project, a["upper"]), opts, forecast_all=bool(a.get("forecast_all")))
    if fn == "match":
        opts = P.pack_options(project["settings"])
        units = [unit_of(project, u) for u in a["units"]]
        pairs, unverified = L.match(project, truck_of(project, a.get("truck")), units, opts,
                                    forecast_all=bool(a.get("forecast_all")))
        return {"pairs": [{"lower": x["lower"]["label"], "upper": x["upper"]["label"], "status": x["status"],
                           "reasons": x["reasons"], "spin": x["spin"]} for x in pairs], "unverified": unverified}
    if fn in ("layout", "best_layout"):
        opts = P.pack_options(project["settings"])
        truck = L.active_truck(project)
        units = [unit_of(project, u) for u in a["units"]]
        if fn == "layout":
            pairs = L.match(project, truck, units, opts)[0][:a["pairs"]]
            r = L.layout(project, truck, [], units, pairs, a["seconds"], None, a["label"])
            return {"digest": digest(r["plan"]), "plan": shrink(r["plan"]), "info": r["info"],
                    "units": [u["label"] for u in r["units"]], "pairs": len(r["pairs"])}
        best, unverified, notes = L.best_layout(project, truck, [], units, a["seconds"], None, a["label"],
                                                forecast_all=a["forecast_all"])
        return {"digest": digest(best["plan"]), "valid": best["plan"]["valid"], "info": best["info"],
                "units": [u["label"] for u in best["units"]], "pairs": len(best["pairs"]), "unverified": unverified,
                "notes": notes}
    if fn == "loose_unit":
        return L._loose_unit(W.lines_by_id(project)[a["line_id"]], a["n"])
    if fn == "collect":
        return sets_view(L.collect(project, a["mode"], a["reserve"], a["truck_id"]))
    if fn == "fingerprint":
        truck = L.active_truck(project)
        sets = L.collect(project, a["mode"], a["reserve"], truck["id"])
        return list(L.fingerprint(project, truck, sets))
    if fn == "diff":
        return L.diff(a["old"], a["new"])
    if fn == "active_truck":
        return L.active_truck(project)["id"]
    if fn == "stack_pairs":
        Z.refresh(project)
        return list(L.stack_pairs(project, [W.find(project, x) for x in a["labels"]]))
    if fn == "trailer_fit":
        return L.trailer_fit(project, [W.find(project, x) for x in a["labels"]], a.get("results"))
    if fn == "recheck":
        record = a["record"]
        return {"passed": L.recheck(record), "record": shrink(record), "digest": digest(record)}
    if fn == "results":
        return shrink(L.results(project))
    if fn == "review":
        return L.review(project)
    raise KeyError(fn)


class Session:
    """A case while it is being made: every step is carried out at once and recorded."""

    def __init__(self, name, raw, perf_step=0.0, source=None, prepare=True, patch=None):
        reset(perf_step)
        self.name, self.raw, self.perf_step, self.source, self.prepare = name, plain(raw), perf_step, source, prepare
        self.patch = plain(patch) if patch else None
        raw = patched(raw, self.patch)
        self.project = W.prepare(copy.deepcopy(raw)) if prepare else copy.deepcopy(raw)
        self.steps, self.results = [], []

    def _add(self, step, res):
        self.steps.append(plain(step))
        self.results.append(plain(res))
        return res

    def plan(self, store=True, progress=False, view=None):
        events = []
        cb = (lambda ev: events.append(dict(ev))) if progress else None
        res = outcome(lambda: L.make_plan(self.project, progress=cb))
        record = res.get("ok")
        if record is not None:
            if store:
                self.project["load"]["pending"] = record
            if view is None:
                size = len(json.dumps(record))
                view = "full" if size < 40000 else ("slim" if size < 120000 else "tiny")
            res = {"ok": view_of(record, view)}
        res["events"] = events
        res["project"] = digest(self.project)
        self._add({"op": "plan", "store": store, "progress": progress, "view": view or "full"}, res)
        return record

    def apply(self, view="light", **action):
        res = outcome(lambda: W.apply(self.project, copy.deepcopy(action), EXTRA))
        ok = "ok" in res
        if ok:
            self.project, message = res["ok"]
            res = {"ok": {"message": message, **state(self.project, view)}}
        self._add({"op": "apply", "action": action, "view": view}, res)
        return ok

    def approve(self, view="state", **more):
        return self.apply(view=view, type="load_decide", decision="approve", **more)

    def edit(self, *ops):
        self._add({"op": "edit", "ops": list(ops)}, outcome(lambda: x_edit(self.project, {"ops": list(ops)})))

    def call(self, fn, **args):
        step = {"op": "call", "fn": fn, **args}
        return self._add(step, outcome(lambda: call(self.project, step))).get("ok")

    def review(self):
        return self.call("review")

    def results_(self):
        return self.call("results")

    def recheck(self, which="plan", view="slim"):
        def run():
            record = self.project["load"][which]
            passed = L.recheck(record)
            return {"passed": passed, "record": view_of(record, view)}
        self._add({"op": "recheck", "which": which, "view": view}, outcome(run))

    def digest(self):
        """The fingerprint of the whole project: also what a step that broke down left behind."""
        self._add({"op": "digest"}, {"ok": digest(self.project)})

    def consolidate(self, request, store=True, fit=True, pairs=True):
        fits, pair_calls = [], []

        def trailer_fit(project, chosen, results):
            got = L.trailer_fit(project, chosen, results)
            fits.append({"chosen": [p["label"] for p in chosen], "results": None if results is None else digest(results),
                         "returns": plain(got)})
            return got

        def stack_pairs(project, pallets):
            got = L.stack_pairs(project, pallets)
            pair_calls.append({"labels": [p["label"] for p in pallets], "returns": plain(list(got))})
            return got
        res = outcome(lambda: Z.consolidate(self.project, copy.deepcopy(request), trailer_fit=trailer_fit if fit else None,
                                            stack_pairs=stack_pairs if pairs else None))
        plan = res.get("ok")
        if plan is not None:
            if store:
                self.project["consolidations"] = [c for c in self.project["consolidations"] if c["status"] != "proposed"] + [plan]
            res = {"ok": view_of(plan, "slim")}
        res.update({"fit_calls": fits, "pair_calls": pair_calls, "project": digest(self.project)})
        self._add({"op": "consolidate", "request": request, "store": store, "fit": fit, "pairs": pairs}, res)
        return plan

    def order(self, which="plan"):
        record = self.project["load"][which]
        return [u["label"] for u in sorted((u for u in record["units"] if u["placed"]), key=lambda u: u["step"])]

    def case(self):
        out = {"name": self.name, "prepare": self.prepare, "perf_step": self.perf_step, "steps": self.steps,
               "results": self.results}
        if self.patch:
            out["patch"] = self.patch
        if self.source:
            out["source"] = self.source
        else:
            out["project"] = self.raw
        return out


def patched(raw, patch):
    """The project with settings changed: each part of the patch is laid over that part of the project."""
    raw = copy.deepcopy(raw)
    for key, changes in (patch or {}).items():
        raw[key] = {**(raw.get(key) or {}), **changes}
    return raw


def write(name, doc):
    os.makedirs(OUT, exist_ok=True)
    path = os.path.join(OUT, f"loadplan_{name}.json")
    with open(path, "w", encoding="utf-8", newline="\n") as f:
        json.dump(plain(doc), f, separators=(",", ":"))
    print(f"{name:12s} {os.path.getsize(path) / 1024:9.1f} KB   {time.perf_counter() - T0:7.1f} s", flush=True)
    return os.path.getsize(path)


# ------------------------------------------------------------------------------ projects
def with_settings(raw, settings=None, planner=None, load=None, trucks=None, active=None):
    raw = copy.deepcopy(raw)
    if settings:
        raw["pallet_settings"] = {**(raw.get("pallet_settings") or {}), **settings}
    if planner:
        raw["settings"] = {**(raw.get("settings") or {}), **planner}
    if load:
        raw["load"] = {**(raw.get("load") or {}), **load}
    if trucks is not None:
        raw["trucks"] = trucks
        raw["active_truck_id"] = active if active is not None else (trucks[0]["id"] if trucks else None)
    return plain(raw)


def uniform(n, **kw):
    return G.raw_scenario(S.uniform_pallets, n, **kw)


WELL = {"name": "Wheel well left", "kind": "wheel_well", "x_cm": 300.0, "y_cm": 0.0, "z_cm": 0.0, "length_cm": 120.0,
        "width_cm": 30.0, "height_cm": 35.0}
WELL_R = {"name": "", "kind": "wheel_well", "x_cm": 300.0, "y_cm": 213.84, "z_cm": 0.0, "length_cm": 120.0,
          "width_cm": 30.0, "height_cm": 35.0}
REEFER = {"name": "Reefer unit", "kind": "refrigeration_unit", "x_cm": 0.0, "y_cm": 0.0, "z_cm": 0.0, "length_cm": 60.0,
          "width_cm": 243.84, "height_cm": 243.84}
BEAM = {"name": "Beam", "kind": "beam", "x_cm": 400.0, "y_cm": 0.0, "z_cm": 200.0, "length_cm": 10.0, "width_cm": 243.84,
        "height_cm": 43.84}
CLEAR = {"name": "Door zone", "kind": "keep_clear", "x_cm": 700.0, "y_cm": 0.0, "z_cm": 0.0, "length_cm": 92.48,
         "width_cm": 243.84, "height_cm": 243.84}


def custom_trucks():
    return {
        "pup": [M.truck("pup_28")],
        "box": [M.truck("box_26")],
        "box with wells": [M.truck("box_26", structures=[WELL, WELL_R])],
        "box with reefer, beam and door zone": [M.truck("box_26", structures=[REEFER, BEAM, CLEAR])],
        "van with roof clearance": [M.truck(clearance_top_cm=40.0, clearance_rear_cm=100.0)],
        "van with low door": [M.truck(door_height_cm=180.0)],
        "van with narrow door": [M.truck(door_width_cm=200.0)],
        "van with little payload": [M.truck(max_payload_kg=1500.0)],
        "van without payload or door": [M.truck(max_payload_kg=None, door_width_cm=None, door_height_cm=None)],
        "van with axles": [M.truck(front_support_cm=100.0, rear_support_cm=1200.0, max_front_kg=5000.0,
                                   max_rear_kg=7000.0, axle_count=2, floor_limit_kg_m2=1500.0)],
        "custom small": [{"id": "t-custom", "name": "Sprinter", "length_cm": 430.0, "width_cm": 178.0, "height_cm": 190.0,
                          "max_payload_kg": 1200.0, "structures": [dict(WELL, x_cm=250.0, length_cm=90.0, width_cm=20.0),
                                                                   dict(WELL, name="Wheel well right", x_cm=250.0,
                                                                        length_cm=90.0, width_cm=20.0, y_cm=158.0)]}],
    }


def sample(n):
    return G.sample(f"{n:02d}")


# ------------------------------------------------------------------------------ helpers
def synthetic_unit(label, l=121.92, w=101.6, h=100.0, kg=200.0, cap=400.0, status="verified", **more):
    capacity = {"kg": cap, "status": status, "reason": more.pop("reason", "Entered for this pallet.")}
    return {"raw": {"label": label, "kind": more.pop("kind", "ready"), "forecast": False, "l": l, "w": w, "h": h,
                    "dims_source": "estimate", "gross_kg": kg, "weight_status": "known" if kg is not None else "partial",
                    "destination": more.pop("destination", "Columbus, OH"), "stop": None,
                    "categories": more.pop("categories", []), "capacity": capacity, "may_top": more.pop("may_top", True),
                    "boxes": 12, "product_volume_m3": 1.08, "more_expected": 0, "fits": True, "loaded": None,
                    "stacked_on": None, **more}}


def helper_cases():
    cases = []
    base = uniform(4, top_load=400.0)

    s = Session("usable height and plan settings", base)
    for t in (M.truck(), M.truck(door_height_cm=None), M.truck(door_height_cm=0), M.truck(door_height_cm=300.0),
              M.truck(clearance_top_cm=40.0), M.truck(clearance_top_cm=2.5, door_height_cm=271.82),
              M.truck("box_26", clearance_top_cm=30.0), M.truck(height_cm=270, clearance_top_cm=0, door_height_cm=270)):
        s.call("usable_height", truck=P.normalize_truck(t))
    for seconds in (None, 0.1, 0.3, 0.8, 1.5, 30.0, 2):
        s.call("plan_settings", seconds=seconds)
    s.call("active_truck")
    cases.append(s.case())
    for planner in ({"mode": "quick"}, {"mode": "max_cube"}, {"mode": "balanced", "time_limit_s": 0.2},
                    {"time_limit_s": 7.5}, {"time_limit_s": 50}, {"mode": "max_cube", "time_limit_s": 20},
                    {"objective": "min_length", "min_support": 0.9, "reach_limit_cm": 80, "keep_orders_together": True,
                     "enforce_stop_order": True, "stack_rules": [{"lower": "Food", "upper": "Chemicals", "allowed": False}],
                     "planning": "multi", "max_trucks": 3, "weight_guard_ratio": 2.0}):
        for ratio in (None, 0.5):
            s = Session(f"plan settings {planner} ratio {ratio}",
                        with_settings(base, planner=planner, settings={"stack_weight_ratio": ratio} if ratio else None))
            s.call("plan_settings", seconds=None)
            s.call("plan_settings", seconds=0.8)
            cases.append(s.case())

    # ---- the stacking checks, one at a time
    s = Session("pair check", base)
    a, b = {"label": "PLT-001"}, {"label": "PLT-002"}

    def ch(spec, **changes):
        return {**spec, "ch": changes}
    truck = "active"
    pairs = [
        (a, b), (b, a), (a, a),
        (a, ch(b, gross_kg=500.0)), (a, ch(b, gross_kg=400.0)), (a, ch(b, gross_kg=400.000001)), (a, ch(b, gross_kg=400.01)),
        (ch(a, h=150.0), ch(b, h=150.0)), (ch(a, h=132.12), ch(b, h=132.12)), (ch(a, h=132.13), ch(b, h=132.12)),
        (a, ch(b, l=140.0, w=110.0)), (a, ch(b, l=124.42, w=104.1)), (a, ch(b, l=124.43, w=104.1)),
        (a, ch(b, l=101.6, w=121.92)), (a, ch(b, l=104.1, w=124.42)), (a, ch(b, l=104.2, w=124.42)),
        (ch(a, l=100.0, w=100.0), ch(b, l=102.0, w=90.0)), (ch(a, l=120.0, w=80.0), ch(b, l=80.0, w=122.0)),
        (a, ch(b, destination="Dayton, OH")), (a, ch(b, destination="COLUMBUS, oh")), (a, ch(b, destination="")),
        (ch(a, destination=""), ch(b, destination="Dayton, OH")),
        (ch(a, destination="Straße 1"), ch(b, destination="STRASSE 1")),
        (a, ch(b, may_top=False)), (a, ch(b, may_top=None)),
        (ch(a, capacity={"kg": 0.0, "status": "no", "reason": "Fragile."}), b),
        (ch(a, capacity={"kg": 0.0, "status": "no", "reason": "Fragile."}), ch(b, gross_kg=None, may_top=False)),
        (ch(a, gross_kg=100.0), ch(b, gross_kg=190.0)), (ch(a, gross_kg=100.0), ch(b, gross_kg=100.0)),
        (a, ch(b, gross_kg=None)), (ch(a, gross_kg=None), b), (ch(a, gross_kg=None), ch(b, gross_kg=None)),
        (ch(a, capacity={"kg": None, "status": "unverified", "reason": "No load-bearing information."}), b),
        (ch(a, capacity={"kg": 250.0, "status": "unverified", "reason": "Worked out."}), b),
        (ch(a, capacity={"kg": 150.0, "status": "unverified", "reason": "Worked out."}), b),
        (ch(a, kind="loaded"), ch(b, kind="loaded")), (ch(a, kind="loaded"), b), (a, ch(b, kind="forecast")),
        (ch(a, kind="in_packing"), ch(b, kind="in_packing")),
        (ch(a, kind="in_packing", capacity={"kg": 250.0, "status": "unverified", "reason": "Worked out."}), ch(b, kind="forecast")),
        (ch(a, kind="forecast", capacity={"kg": None, "status": "unverified", "reason": "Unknown."}), ch(b, kind="forecast")),
        (ch(a, categories=["Food"]), ch(b, categories=["Chemicals"])), (ch(a, categories=["Chemicals"]), ch(b, categories=["Food"])),
        (ch(a, categories=["Food", "Glass"]), ch(b, categories=[])), (ch(a, categories=[]), ch(b, categories=["Glass", "Food"])),
        (ch(a, h=150.0, gross_kg=100.0, capacity={"kg": 0.0, "status": "no", "reason": "Marked."}),
         ch(b, h=150.0, l=200.0, gross_kg=300.0, may_top=False, destination="Dayton, OH")),
    ]
    for lower, upper in pairs:
        s.call("pair_check", lower=lower, upper=upper, truck=truck)
        s.call("pair_check", lower=lower, upper=upper, truck=truck, forecast_all=True)
    s.call("pair_check", lower=ch(a, h=500.0), upper=ch(b, h=500.0), truck=None)
    s.call("pair_check", lower=ch(a, h=500.0), upper=ch(b, h=500.0), truck={})
    s.call("pair_check", lower=a, upper=b, truck=P.normalize_truck(M.truck(clearance_top_cm=60.0)))
    s.call("pair_check", lower=a, upper=b, truck=P.normalize_truck(M.truck(door_height_cm=214.0)))
    for label in ("PLT-001", "PLT-003"):
        for kind in ("ready", "in_packing", "loaded", "forecast"):
            s.call("unit", label=label, kind=kind)
        s.call("stands_on", label=label)
    cases.append(s.case())
    rules = {"stack_rules": [{"lower": "Food", "upper": "Chemicals", "allowed": False},
                             {"lower": "Glass", "upper": "Food", "allowed": False},
                             {"lower": "", "upper": "Chemicals", "allowed": False}]}
    variants = {
        "allow unverified": dict(settings={"allow_unverified_stacks": True}),
        "lift height": dict(settings={"equipment_lift_height_cm": 80.0}),
        "lift height just enough": dict(settings={"equipment_lift_height_cm": 105.24}),
        "other clearance and ratio": dict(settings={"stack_clearance_cm": 70.0, "stack_weight_ratio": 0.5}),
        "destinations may differ": dict(settings={"stack_same_destination": False}),
        "stack rules": dict(planner=rules),
        "no truck": dict(trucks=[]),
    }
    for name, kw in variants.items():
        s = Session("pair check: " + name, with_settings(base, **kw))
        for lower, upper in pairs:
            s.call("pair_check", lower=lower, upper=upper, truck=None if name == "no truck" else "active",
                   forecast_all=name == "allow unverified")
        cases.append(s.case())

    # ---- matching
    s = Session("match", base)
    rng = random.Random(9)
    lists = {
        "none": [], "one": [synthetic_unit("A")],
        "two alike": [synthetic_unit("A"), synthetic_unit("B")],
        "three alike": [synthetic_unit(k) for k in "ABC"],
        "heavy and light": [synthetic_unit("A", kg=300.0), synthetic_unit("B", kg=100.0), synthetic_unit("C", kg=200.0),
                            synthetic_unit("D", kg=250.0, cap=150.0)],
        "no weights": [synthetic_unit("A", kg=None), synthetic_unit("B", kg=None), synthetic_unit("C")],
        "unverified": [synthetic_unit(k, status="unverified", reason="Worked out.") for k in "ABCD"],
        "unknown capacity": [synthetic_unit(k, cap=None, status="unverified", reason="No information.") for k in "ABC"],
        "carry nothing": [synthetic_unit(k, cap=0.0, status="no", reason="Fragile.") for k in "ABC"],
        "tall and short": [synthetic_unit("A", h=180.0), synthetic_unit("B", h=60.0), synthetic_unit("C", h=80.0),
                           synthetic_unit("D", h=150.0), synthetic_unit("E", h=110.0), synthetic_unit("F", h=40.0, kg=90.0)],
        "sizes": [synthetic_unit("A", l=120.0, w=80.0), synthetic_unit("B", l=80.0, w=120.0, kg=150.0),
                  synthetic_unit("C", l=60.0, w=40.0, kg=50.0), synthetic_unit("D", l=140.0, w=110.0, kg=260.0)],
        "kinds": [synthetic_unit("A", kind="loaded"), synthetic_unit("B", kind="loaded"), synthetic_unit("C", kind="forecast"),
                  synthetic_unit("D", kind="in_packing"), synthetic_unit("E")],
        "two destinations": [synthetic_unit("A"), synthetic_unit("B", destination="Dayton, OH"),
                             synthetic_unit("C", destination="Dayton, OH"), synthetic_unit("D", destination="")],
        "same label twice": [synthetic_unit("A"), synthetic_unit("A", kg=150.0), synthetic_unit("B", kg=120.0)],
    }
    for n in range(14):
        units = []
        for i in range(rng.randint(2, 9)):
            cap = rng.choice([None, 0.0, 150.0, 400.0, 400.0, 1000.0])
            status = "no" if cap == 0.0 else ("unverified" if cap is None else rng.choice(["verified", "verified", "unverified"]))
            units.append(synthetic_unit(f"R{i}", l=rng.choice([121.92, 120.0, 100.0]), w=rng.choice([101.6, 80.0, 100.0]),
                                        h=rng.choice([60.0, 95.0, 105.24, 130.0, 170.0]),
                                        kg=rng.choice([None, 80.0, 166.0, 166.0, 300.0, 520.0]), cap=cap, status=status,
                                        kind=rng.choice(["ready", "ready", "ready", "in_packing", "forecast"]),
                                        may_top=rng.random() > 0.15,
                                        destination=rng.choice(["Columbus, OH", "Columbus, OH", "Dayton, OH"])))
        lists[f"random {n:02d}"] = units
    for name, units in lists.items():
        s.call("match", units=units, truck="active")
        s.call("match", units=units, truck="active", forecast_all=True)
        s.call("match", units=units, truck=None)
    cases.append(s.case())
    s = Session("match with unverified stacks allowed", with_settings(base, settings={"allow_unverified_stacks": True,
                                                                                      "stack_same_destination": False}))
    for name, units in lists.items():
        s.call("match", units=units, truck="active")
    cases.append(s.case())

    # ---- one layout, and the best of the stack choices
    for n, mode in ((10, "auto"), (10, "double"), (10, "single"), (46, "auto"), (46, "double")):
        s = Session(f"layouts: {n} pallets, {mode}", with_settings(uniform(n, top_load=400.0), {"stack_mode": mode}))
        units = [{"label": f"PLT-{i + 1:03d}", "kind": "ready" if i % 5 else "in_packing"} for i in range(n)]
        if mode != "single":
            for k in (0, 1, n):
                s.call("layout", units=units, pairs=k, seconds=0.5, label="Try")
        s.call("best_layout", units=units, seconds=0.5, label="Best", forecast_all=False)
        s.call("best_layout", units=units, seconds=0.8, label="", forecast_all=True)
        s.call("best_layout", units=[], seconds=0.5, label="", forecast_all=False)
        cases.append(s.case())

    # ---- loose freight, as its manifest line gives it
    lines = [S.line("L0", 380.0, 30.0, 30.0, 45.0, 3, packed=0), S.line("L1", 380.0, 110.0, 100.0, 120.0, 2, stackable=False),
             S.line("L2", 300.0, 110.0, 100.0, None, 2, fragile=True), S.line("L3", 300.0, 110.0, 100.0, 80.0, 2, fragile=True,
                                                                              max_load_kg=50.0),
             S.line("L4", 300.0, 120.0, 100.0, 80.0, 2, max_load_kg=500.0, max_stack=2, category="Steel", sku="",
                    delivery_stop=2, rotation="fixed", floor_only=True, max_stack_height_cm=220.0, destination=""),
             S.line("L5", 250.0, 125.5, 99.9, 61.5, 1, allowed_up=["height", "width"], name="")]
    s = Session("loose units", G.built(lines))
    for i, x in enumerate(lines):
        s.call("loose_unit", line_id=x["id"], n=i + 1)
    s.call("loose_unit", line_id="f-L0", n=1234)
    s.call("loose_unit", line_id="f-nothing", n=1)
    cases.append(s.case())

    # ---- what a plan is made of, and its fingerprint
    mixed = G.raw_scenario(S.mixed_manifest)
    for name, raw in (("order book", mixed), ("uniform", base), ("loose", G.built(lines[:2] + [S.line("a", 60, 50, 30, 12, 16)],
                                                                                 [S.pallet("PLT-001", {"a": 16})]))):
        s = Session("collect: " + name, raw)
        for mode, reserve in (("by_truck", False), ("by_packed", False), ("by_packed", True), ("by_truck", True)):
            s.call("collect", mode=mode, reserve=reserve, truck_id="t-dry_van_53")
            s.call("fingerprint", mode=mode, reserve=reserve)
        s.call("collect", mode="by_truck", reserve=False, truck_id="another")
        cases.append(s.case())
    s = Session("no truck, and a truck with a problem", with_settings(base, trucks=[]))
    s.call("active_truck")
    s.plan()
    s.edit(["set", ["trucks"], [P.normalize_truck(M.truck(length_cm=None)), P.normalize_truck(M.truck("box_26", name=""))]],
           ["set", ["active_truck_id"], "t-dry_van_53"])
    s.call("active_truck")
    s.plan()
    s.edit(["set", ["trucks", 0, "name"], ""], ["set", ["active_truck_id"], "nowhere"])
    s.call("active_truck")
    s.edit(["set", ["active_truck_id"], "t-box_26"])
    s.call("active_truck")
    s.edit(["set", ["trucks", 1, "width_cm"], -5.0])
    s.call("active_truck")
    s.apply(type="confirm_load", label="PLT-001", actual={"x_cm": 0, "y_cm": 0})
    cases.append(s.case())

    # ---- differences between two plans
    def row(label, placed=True, **more):
        return {"label": label, "kind": "ready", "forecast": False, "placed": placed, "step": 1, "x": 0.0, "y": 0.0, "z": 0.0,
                "l": 121.92, "w": 101.6, "h": 100.0, "on": None, **more}
    old = {"units": [row("A"), row("B", step=2, x=121.92), row("C", step=3, x=243.84), row("D", placed=False, step=None),
                     row("E", step=4, x=365.76), row("F", step=5, x=487.68, on="A", z=100.0), row("G", step=6, x=600.0),
                     row("FUT-001", kind="forecast", forecast=True, step=7, x=800.0), row("H", kind="in_packing", forecast=True),
                     row("I", step=8), row("J", step=9, on="")]}
    new = {"units": [row("A"), row("B", step=2, x=122.3), row("C", step=3, x=250.0), row("D", step=4, x=900.0),
                     row("E", placed=False, step=None), row("F", step=5, x=487.68), row("G", step=7, x=600.0),
                     row("FUT-002", kind="forecast", forecast=True, step=8), row("K", step=9, x=1000.0),
                     row("L", placed=False, step=None), row("M", kind="in_packing", forecast=True, step=10),
                     row("I", step=8, l=101.6, w=121.92), row("J", step=9, on="A", z=100.0),
                     row("N", kind="forecast", forecast=True, placed=False)]}
    s = Session("differences", base)
    s.call("diff", old=None, new=new)
    s.call("diff", old={}, new=new)
    s.call("diff", old=old, new=new)
    s.call("diff", old=new, new=old)
    s.call("diff", old=old, new=old)
    s.call("diff", old=old, new={"units": []})
    s.call("diff", old={"units": []}, new=old)
    s.call("diff", old={"units": [row("A", x=1.0, l=120.0, step=2)]}, new={"units": [row("A", l=121.0, step=3)]})
    s.call("diff", old={"units": [{"label": "A"}]}, new=new)
    s.call("diff", old=old, new={})
    cases.append(s.case())
    return cases


# ---------------------------------------------------------------------------------- plans
def one_plan(name, raw, perf_step=0.0, progress=False, view=None, review=False, source=None, results=False, patch=None):
    s = Session(name, raw, perf_step=perf_step, source=source, patch=patch)
    s.plan(progress=progress, view=view)
    if review:
        s.approve(view="state")
        s.review()
    if results:
        s.results_()
    return s.case()


def plan_cases():
    cases = []
    modes = ("single", "double", "auto")
    # the stacking scenarios of the original's tests and of its scenario script
    for name, raw in (("20 pallets", uniform(20)), ("20 pallets, top load", uniform(20, top_load=400.0)),
                      ("34 pallets, top load", uniform(34, top_load=400.0)), ("34 pallets, no information", uniform(34)),
                      ("12 heavy pallets, box truck", uniform(12, box_kg=40.0, truck="box_26"))):
        for mode in modes:
            cases.append(one_plan(f"{name}: {mode}", with_settings(raw, {"stack_mode": mode}), progress=mode == "auto",
                                  perf_step=1.25 if mode == "double" else 0.0, results=mode == "single"))
    cases.append(one_plan("34 pallets, unverified stacks allowed: double",
                          with_settings(uniform(34), {"stack_mode": "double", "allow_unverified_stacks": True})))
    cases.append(one_plan("34 pallets, unverified stacks allowed: auto",
                          with_settings(uniform(34), {"stack_mode": "auto", "allow_unverified_stacks": True})))
    cases.append(one_plan("10 pallets: metrics", with_settings(uniform(10, top_load=400.0), {"stack_mode": "single"}),
                          review=True, results=True))
    cases.append(one_plan("one pallet", uniform(1), perf_step=0.05))
    cases.append(one_plan("46 pallets: more than fit on the floor, auto", uniform(46, top_load=400.0)))
    cases.append(one_plan("60 pallets, double: more than fit", with_settings(uniform(60, top_load=400.0), {"stack_mode": "double"})))
    cases.append(one_plan("tall pallets cannot be stacked", with_settings(uniform(30, height_boxes=5, top_load=400.0),
                                                                          {"stack_mode": "double"})))
    cases.append(one_plan("low pallets", with_settings(uniform(40, height_boxes=1, top_load=400.0), {"stack_mode": "auto"})))
    lines = [S.line("F", 60, 40, 30, 10, 15, fragile=True), S.line("N", 60, 40, 30, 10, 15, stackable=False),
             S.line("G", 60, 40, 30, 10, 15, max_load_kg=200)]
    cases.append(one_plan("fragile and not stackable pallets carry nothing",
                          G.built(lines, [S.pallet("PF", {"F": 15}), S.pallet("PN", {"N": 15}),
                                          S.pallet("PG", {"G": 15}, max_top_load_kg=300)], settings={"stack_mode": "double"})))
    # the planning modes
    mixed = G.raw_scenario(S.mixed_manifest)
    for mode, reserve in (("by_truck", False), ("by_packed", False), ("by_packed", True), ("by_truck", True)):
        for stack in ("auto", "double"):
            cases.append(one_plan(f"order book: {mode}, reserve {reserve}, {stack}",
                                  with_settings(mixed, {"stack_mode": stack}, load={"mode": mode, "reserve": reserve}),
                                  progress=stack == "auto", review=stack == "auto", results=True, perf_step=0.31))
    cases.append(one_plan("nothing packed: by packed status", with_settings(uniform(3, status="in_packing"),
                                                                            load={"mode": "by_packed"})))
    cases.append(one_plan("nothing packed: by packed status with reserve",
                          with_settings(uniform(3, status="in_packing"), load={"mode": "by_packed", "reserve": True})))
    cases.append(one_plan("nothing packed: by truck", uniform(3, status="in_packing")))
    cases.append(one_plan("nothing at all", G.built([S.line("A", 60, 40, 30, 10, 0)], [S.pallet("P1", {})])))
    cases.append(one_plan("nothing at all: by packed", with_settings(G.built([S.line("A", 60, 40, 30, 10, 0)], [S.pallet("P1", {})]),
                                                                     load={"mode": "by_packed"})))
    odd_lines = [S.line("A", 60, 40, 30, 10, 45), S.line("X", None, 40, 30, 10, 9, packed=5), S.line("H", 100, 100, 100, 900, 2),
                 S.line("W", 60, 40, 30, None, 12)]
    odd = G.built(odd_lines, [S.pallet("P1", {"A": 15}), S.pallet("P2", {"X": 5}), S.pallet("P3", {}),
                              S.pallet("P4", {"A": 15}, exception={"reason": "hold", "note": "customs"}),
                              S.pallet("P5", {"A": 15}, exception={"reason": "damaged", "note": ""}),
                              S.pallet("P6", {"H": 2}), S.pallet("P7", {"W": 12}),
                              S.pallet("P8", {}, state="empty")], settings={"equipment_max_kg": 1500.0})
    for mode, reserve in (("by_truck", False), ("by_packed", False), ("by_packed", True)):
        cases.append(one_plan(f"exceptions, unknown sizes, too heavy for the equipment: {mode} {reserve}",
                              with_settings(odd, load={"mode": mode, "reserve": reserve}), results=True))
    # loose freight
    loose = G.built([S.line("a", 60, 50, 30, 12, 16), S.line("long", 380, 30, 30, 45, 3, packed=0)], [S.pallet("PLT-001", {"a": 16})])
    cases.append(one_plan("loose freight next to a pallet", loose, results=True))

    def crates(**more):
        beam = S.line("crate", 380.0, 110.0, 100.0, 120.0, 12, **more)
        return G.built([beam], [])
    cases.append(one_plan("loose crates, not stackable", crates(stackable=False)))
    cases.append(one_plan("loose crates, stackable without a rating", crates(stackable=True, max_load_kg=None), perf_step=2.0))
    cases.append(one_plan("loose crates, stackable with a rating", crates(max_load_kg=300.0)))
    cases.append(one_plan("loose crates, rating too low", crates(max_load_kg=50.0)))
    cases.append(one_plan("loose crates, fragile with a rating", crates(fragile=True, max_load_kg=200.0, sku="")))
    cases.append(one_plan("loose crates, two high at most", crates(max_load_kg=1000.0, max_stack=2)))
    cases.append(one_plan("loose crates and a volume goal", with_settings(crates(max_load_kg=300.0), {"volume_goal_m3": 30.0})))
    small = custom_trucks()["custom small"]
    cases.append(one_plan("two loose crates in a small truck: one stands on the other",
                          with_settings(G.built([S.line("crate", 380.0, 110.0, 80.0, 120.0, 2, max_load_kg=300.0)], []),
                                        trucks=small)))
    cases.append(one_plan("two loose crates in a small truck, no rating",
                          with_settings(G.built([S.line("crate", 380.0, 110.0, 80.0, 120.0, 2)], []), trucks=small)))
    cases.append(one_plan("one box without dimensions",
                          G.built([S.line("a", 60, 50, 30, 12, 16), S.line("nodim", None, 30, 30, 5, 1, packed=0)],
                                  [S.pallet("PLT-001", {"a": 16})])))
    mixed_loose = G.built([S.line("a", 60, 50, 30, 12, 40, packed=16), S.line("long", 380, 30, 30, 45, 6, packed=0, max_load_kg=200.0),
                           S.line("wide", 200, 150, 80, 150, 4, packed=0), S.line("nodim", None, 30, 30, 5, 7, packed=0),
                           S.line("one", 300, 130, 50, None, 1, packed=0, stackable=False, destination="Dayton, OH")],
                          [S.pallet("PLT-001", {"a": 16})])
    for mode, reserve in (("by_truck", False), ("by_packed", True)):
        cases.append(one_plan(f"pallets, future pallets and loose freight: {mode}",
                              with_settings(mixed_loose, load={"mode": mode, "reserve": reserve}), review=True, results=True))
    # settings of the stacking checks and of the pallets
    u24 = uniform(24, top_load=400.0)
    for name, settings in (
            ("clearance too large to stack", {"stack_mode": "double", "stack_clearance_cm": 70.0}),
            ("lift height", {"stack_mode": "double", "equipment_lift_height_cm": 80.0}),
            ("equipment limit", {"stack_mode": "double", "equipment_max_kg": 100.0}),
            ("volume goal met", {"volume_goal_m3": 20.0}), ("volume goal not met", {"volume_goal_m3": 45.3069545472}),
            ("volume goal as a whole number", {"volume_goal_m3": 30}),
            ("euro pallets", {"length_cm": 120.0, "width_cm": 80.0, "stack_mode": "double"}),
            ("overhang and deck", {"overhang_cm": 2.5, "deck_height_cm": 12.0, "tare_kg": 30.0}),
            ("height limit", {"max_height_cm": 80.0}), ("no tare", {"tare_kg": None, "stack_mode": "double"})):
        cases.append(one_plan("24 pallets: " + name, with_settings(u24, settings), perf_step=0.5))
    two = G.raw_scenario(S.partial_pallets, seed=8, n=9, destinations=("Columbus, OH", "Dayton, OH"))
    for name, settings in (("same destination only", {"stack_mode": "double", "allow_unverified_stacks": True}),
                           ("destinations may share a stack", {"stack_mode": "double", "allow_unverified_stacks": True,
                                                               "stack_same_destination": False}),
                           ("weight ratio", {"stack_mode": "double", "allow_unverified_stacks": True, "stack_weight_ratio": 0.6})):
        cases.append(one_plan("two destinations: " + name, with_settings(two, settings)))
    for name, planner in (("quick", {"mode": "quick"}), ("maximum cube", {"mode": "max_cube"}),
                          ("shortest load", {"objective": "min_length"}), ("weight balance", {"objective": "weight_balance"}),
                          ("most items", {"objective": "max_items", "time_limit_s": 4.0}),
                          ("no access rule, loose support", {"enforce_access": False, "min_support": 0.5,
                                                             "require_centered_support": False}),
                          ("stop order", {"enforce_stop_order": True})):
        cases.append(one_plan("planner settings: " + name, with_settings(uniform(30, top_load=400.0), {"stack_mode": "auto"},
                                                                         planner=planner)))
    cats = G.built([S.line("FOOD", 60, 40, 30, 10, 60, category="Food", max_load_kg=200.0),
                    S.line("CHEM", 60, 40, 30, 10, 60, category="Chemicals", max_load_kg=200.0)],
                   [S.pallet(f"P{i}", {"FOOD" if i % 2 else "CHEM": 10}, max_top_load_kg=300.0) for i in range(1, 13)],
                   settings={"stack_mode": "double"})
    cases.append(one_plan("categories: no rule", cats))
    cases.append(one_plan("categories: a stacking rule", with_settings(cats, planner={
        "stack_rules": [{"lower": "Food", "upper": "Chemicals", "allowed": False},
                        {"lower": "Chemicals", "upper": "Food", "allowed": False}]})))
    stops = [S.line(f"S{i}", 60.0, 50.0, 30.0, 12.0, 12, max_load_kg=200.0, delivery_stop=1 + i % 3,
                    destination=["Columbus, OH", "Dayton, OH", "Akron, OH"][i % 3]) for i in range(12)]
    stop_raw = G.built(stops, [S.pallet(f"PLT-{i + 1:03d}", {f"S{i:d}": 12}, max_top_load_kg=400.0) for i in range(12)])
    cases.append(one_plan("delivery stops", with_settings(stop_raw, {"stack_mode": "double", "stack_same_destination": False},
                                                          planner={"enforce_stop_order": True})))
    # trucks
    for name, trucks in custom_trucks().items():
        for stack in ("auto", "double"):
            cases.append(one_plan(f"truck: {name}, {stack}", with_settings(uniform(22, top_load=400.0), {"stack_mode": stack},
                                                                           trucks=trucks)))
    cases.append(one_plan("truck: second truck selected", with_settings(uniform(10), trucks=[M.truck(), M.truck("pup_28")],
                                                                        active="t-pup_28")))
    # generated warehouses
    for seed in range(1, 15):
        settings = [None, {"stack_mode": "double"}, {"stack_mode": "single"}, {"allow_unverified_stacks": True, "stack_mode": "double"},
                    {"volume_goal_m3": 12.0}, {"overhang_cm": 2.5}, {"tare_kg": None}][seed % 7]
        truck = ["dry_van_53", "box_26", "pup_28"][seed % 3]
        dests = ("Columbus, OH", "Dayton, OH") if seed % 4 == 0 else ("Columbus, OH",)
        load = [{"mode": "by_truck"}, {"mode": "by_packed"}, {"mode": "by_packed", "reserve": True}][seed % 3]
        raw = G.world(100 + seed, 5 + seed % 4, truck=truck, settings=settings, destinations=dests)
        cases.append(one_plan(f"world {100 + seed}", with_settings(raw, load=load), review=seed % 2 == 0, results=seed % 5 == 0,
                              perf_step=0.01 * seed))
    # the sample projects
    for n, variants in ((26, [None, {"stack_mode": "double"}, {"stack_mode": "single", "volume_goal_m3": 40.0}]),
                        (24, [None, {"stack_mode": "double", "allow_unverified_stacks": True}]),
                        (25, [None, {"stack_mode": "single"}, {"stack_mode": "auto", "volume_goal_m3": 60.0}])):
        for i, settings in enumerate(variants):
            for load in ({}, {"mode": "by_packed", "reserve": False}, {"mode": "by_packed", "reserve": True}):
                if i and load.get("reserve") is False:
                    continue
                patch = {k: v for k, v in (("pallet_settings", settings), ("load", load)) if v}
                cases.append(one_plan(f"sample p{n}: {settings} {load}", sample(n), source=f"p{n}.plain.json", patch=patch,
                                      results=not load, perf_step=0.7))
    for n in (6, 7, 9, 21):
        s = Session(f"sample p{n:02d}", sample(n), source=f"p{n:02d}.plain.json")
        s.review()
        s.results_()
        s.plan()
        s.review()
        cases.append(s.case())
    return cases


# ---------------------------------------------------------------------------------- flows
def flow_cases():
    cases = []

    # nothing is loaded until the loader confirms it, in order
    s = Session("confirmations in order", uniform(6))
    s.apply(type="load_decide", decision="approve")
    s.apply(type="confirm_load", label="PLT-001")
    s.plan()
    s.apply(type="confirm_load", label="PLT-001")
    s.apply(type="load_decide", decision="perhaps")
    s.apply(type="load_decide")
    s.approve()
    s.apply(type="load_decide", decision="reject")
    order = s.order()
    s.apply(type="confirm_load", label=order[2])
    s.apply(type="confirm_load", label=order[0].lower())
    s.apply(type="confirm_load", label=order[0])
    s.apply(type="confirm_load", label="NO-SUCH")
    s.apply(type="confirm_load")
    s.review()
    for label in order[1:]:
        s.apply(type="confirm_load", label=label)
    s.review()
    s.results_()
    s.apply(view="state", type="pallet_unload", label=order[-1])
    s.review()
    s.results_()
    s.apply(type="confirm_load", label=order[-1])
    s.apply(type="pallet_unload", label=order[2])
    s.apply(type="confirm_load", label=order[2])
    s.apply(view="state", type="load_clear")
    s.review()
    s.results_()
    s.apply(type="confirm_load", label="PLT-001")
    cases.append(s.case())

    s = Session("pallets that cannot be confirmed", G.raw_scenario(S.mixed_manifest), perf_step=0.4)
    s.plan()
    s.approve()
    s.apply(type="confirm_load", label="PLT-005")
    s.apply(type="confirm_load", label="FUT-001")
    order = s.order()
    s.apply(type="pallet_exception", label=order[0], reason="damaged")
    s.apply(type="confirm_load", label=order[0])
    s.review()
    s.apply(type="pallet_exception", label=order[0], reason="")
    s.apply(type="confirm_load", label=order[0])
    s.apply(type="pallet_update", label=order[1], patch={"measured": {"height_cm": 150.0}})
    s.apply(type="confirm_load", label=order[1])
    s.review()
    ready = [x for x in order if x.startswith("PLT") and x != "PLT-005"]
    s.apply(type="confirm_load", label=ready[-1])
    s.results_()
    cases.append(s.case())

    s = Session("double stacks are loaded lower pallet first", with_settings(uniform(34, top_load=400.0), {"stack_mode": "double"}))
    s.plan()
    s.approve()
    rows = [dict(u) for u in sorted(s.project["load"]["plan"]["units"], key=lambda u: u["step"])]
    upper = next(u for u in rows if u["on"])
    i_upper = next(i for i, u in enumerate(s.project["load"]["plan"]["units"]) if u["label"] == upper["label"])
    # the file was edited: the upper pallet comes before the one it stands on
    planned_step = upper["step"]
    s.edit(["set", ["load", "plan", "units", i_upper, "step"], 0])
    s.apply(type="confirm_load", label=upper["label"])
    s.apply(type="confirm_load", label=upper["on"])
    s.edit(["set", ["load", "plan", "units", i_upper, "step"], planned_step])
    for u in rows:
        s.apply(view="state" if u is rows[-1] else "light", type="confirm_load", label=u["label"])
    s.apply(type="pallet_unload", label=upper["on"])
    s.apply(type="pallet_unload", label=upper["label"])
    s.apply(type="pallet_unload", label=upper["on"])
    s.review()
    s.plan()
    s.approve(reason="Two taken off again")
    s.results_()
    cases.append(s.case())

    # replanning keeps loaded pallets where they are
    s = Session("replanning around loaded pallets", with_settings(uniform(8, top_load=400.0), load={"mode": "by_packed"}),
                perf_step=0.25)
    s.apply(type="pallet_status", labels=["PLT-006", "PLT-007", "PLT-008"], status="in_packing")
    s.plan()
    s.approve()
    order = s.order()
    for label in order[:3]:
        s.apply(type="confirm_load", label=label)
    s.review()
    s.apply(type="pallet_status", labels=["PLT-006", "PLT-007"], status="packed")
    s.review()
    s.plan(progress=True)
    s.apply(view="state", type="load_decide", decision="reject")
    s.plan()
    s.approve(reason="Two more pallets ready")
    s.review()
    s.results_()
    s.apply(type="load_mode", mode="by_packed", reserve=True)
    s.review()
    s.plan()
    s.approve(reason="x" * 400)
    s.apply(type="load_mode", mode="by_truck")
    s.plan()
    s.approve(reason=17)
    s.review()
    cases.append(s.case())

    # every reason for a review
    s = Session("reasons for a review", uniform(6, top_load=400.0))
    s.plan()
    s.approve()
    s.review()
    first = s.order()[0]
    s.apply(type="pallet_update", label="PLT-002", patch={"measured": {"height_cm": 150.0}})
    s.review()
    s.apply(type="pallet_update", label="PLT-002", patch={"measured": None})
    s.apply(type="pallet_update", label="PLT-002", patch={"measured": {"gross_kg": 300.0}})
    s.review()
    s.apply(type="pallet_update", label="PLT-002", patch={"measured": None})
    s.apply(type="pallet_exception", label="PLT-003", reason="damaged")
    s.review()
    s.apply(type="pallet_exception", label="PLT-003", reason="")
    s.apply(type="pallet_update", label="PLT-004", patch={"max_top_load_kg": 100.0})
    s.review()
    s.apply(type="pallet_update", label=first, patch={"measured": {"height_cm": 150.0}})
    s.apply(type="confirm_load", label=first)
    s.apply(type="pallet_update", label=first, patch={"measured": None})
    s.edit(["set", ["trucks", 0, "length_cm"], 1200.0])
    s.review()
    s.edit(["set", ["trucks", 0, "length_cm"], 1600.2], ["set", ["trucks", 0, "id"], "t-other"],
           ["set", ["active_truck_id"], "t-other"])
    s.review()
    s.apply(type="confirm_load", label=first)
    s.edit(["set", ["trucks", 0, "id"], "t-dry_van_53"], ["set", ["active_truck_id"], "t-dry_van_53"])
    s.apply(type="pallet_create", label="NEW-1")
    s.review()
    s.apply(type="pallet_delete", label="PLT-006")
    s.review()
    s.apply(type="pallet_status", labels=["PLT-005"], status="in_packing")
    s.review()
    cases.append(s.case())

    s = Session("reasons for a review: stacks and forecasts",
                with_settings(G.raw_scenario(S.mixed_manifest), {"stack_mode": "double"}))
    s.plan()
    s.approve()
    s.review()
    s.apply(type="pallet_update", label="PLT-001", patch={"max_top_load_kg": 380.0})
    s.apply(type="pallet_update", label="PLT-002", patch={"may_top": False})
    s.review()
    s.apply(type="set_packed", line_ids=["f-D"], qty=9)
    s.review()
    s.edit(["set", ["lines", 3, "quantity"], 60])
    s.review()
    s.edit(["set", ["lines", 3, "height_cm"], 35.0])
    s.review()
    s.apply(type="pallet_status", labels=["PLT-005"], status="packed")
    s.review()
    cases.append(s.case())

    s = Session("review by packed status: a pallet becomes ready, another is new",
                with_settings(uniform(6, top_load=400.0), load={"mode": "by_packed", "reserve": True}))
    s.apply(type="pallet_status", labels=["PLT-005", "PLT-006"], status="in_packing")
    s.plan()
    s.approve()
    s.apply(type="pallet_status", labels=["PLT-005"], status="packed")
    s.review()
    s.edit(["set", ["lines", 0, "quantity"], 24], ["set", ["lines", 0, "qty_packed"], 24])
    s.apply(type="pallet_create", label="NEW-2")
    s.apply(type="pallet_assign", label="NEW-2", line_id="f-U00", count=12)
    s.review()
    s.apply(type="pallet_status", labels=["NEW-2"], status="packed")
    s.review()
    cases.append(s.case())

    # where it was actually put
    s = Session("actual positions", uniform(6, top_load=400.0), perf_step=0.1)
    s.plan()
    s.approve()
    bad = [{"x_cm": 1550.0, "y_cm": 0.0}, {"x_cm": -1.0, "y_cm": 0.0}, {"x_cm": 0.0, "y_cm": 200.0}, {"x_cm": "far", "y_cm": 0.0},
           {"x_cm": 0.0}, {"y_cm": 0.0, "x_cm": None}, {"x_cm": [1], "y_cm": 2}, {"x_cm": 0.0, "y_cm": 0.0, "on": "PLT-005"},
           {"x_cm": 0.0, "y_cm": 0.0, "on": "PLT-004"}, {"x_cm": 0.0, "y_cm": 0.0, "on": "NO-SUCH"}]
    for actual in bad:
        s.apply(type="confirm_load", label="PLT-004", actual=actual)
    s.apply(view="state", type="confirm_load", label="PLT-004", actual={"x_cm": 0.0, "y_cm": 140.0, "rotated": False})
    s.apply(type="confirm_load", label="PLT-005", actual={"x_cm": 50.0, "y_cm": 100.0})
    s.review()
    s.apply(type="confirm_load", label="PLT-005", actual={"x_cm": "0", "y_cm": True, "on": ""})
    s.apply(type="confirm_load", label="PLT-006", actual={"x_cm": 0.0, "y_cm": 140.0, "on": "plt-004"})
    s.apply(type="confirm_load", label="PLT-001", actual={"x_cm": 0.0, "y_cm": 140.0, "on": "PLT-004"})
    s.apply(type="confirm_load", label="PLT-001", actual={"x_cm": 300, "y_cm": 10, "rotated": True})
    s.apply(type="confirm_load", label=s.order()[0])
    s.review()
    s.plan()
    s.approve(reason="Loaded differently")
    s.review()
    s.results_()
    left = [x for x in s.order() if not W.find(s.project, x)["loaded"]]
    for label in left:
        s.apply(type="confirm_load", label=label)
    s.apply(view="state", type="pallet_unload", label="PLT-004")
    s.apply(view="state", type="pallet_unload", label="PLT-006")
    cases.append(s.case())

    s = Session("the planned place is taken", uniform(6, top_load=400.0))
    s.plan()
    s.approve()
    order = s.order()
    s.apply(type="confirm_load", label=order[1], actual={"x_cm": 10.0, "y_cm": 5.0})
    s.apply(type="confirm_load", label=order[0])
    s.review()
    s.apply(type="confirm_load", label=order[0], actual={"x_cm": 10.0, "y_cm": 5.0, "on": order[1]})
    s.apply(view="state", type="confirm_load", label=order[2])
    cases.append(s.case())

    s = Session("a first plan is rejected; a pallet in packing comes first", uniform(6, top_load=400.0))
    s.plan()
    s.apply(view="state", type="load_decide", decision="reject")
    s.apply(type="pallet_status", labels=["PLT-001", "PLT-002"], status="in_packing")
    s.plan()
    s.approve()
    # the file says the first step is a pallet that is not finished
    s.edit(["set", ["load", "plan", "units", 0, "forecast"], True])
    s.apply(type="confirm_load", label=s.order()[1])
    s.edit(["set", ["load", "plan", "units", 0, "forecast"], False])
    for label in s.order():
        s.apply(type="confirm_load", label=label)
    s.review()
    cases.append(s.case())

    s = Session("stacking information and recorded positions change",
                with_settings(uniform(8, top_load=400.0), {"stack_mode": "double"}))
    s.plan()
    s.approve()
    rows = [dict(u) for u in sorted(s.project["load"]["plan"]["units"], key=lambda u: u["step"])]
    top = next(u for u in rows if u["on"])
    s.apply(type="pallet_update", label=top["on"], patch={"max_top_load_kg": 390.0})
    s.review()
    s.apply(type="pallet_update", label=top["label"], patch={"may_top": False})
    s.review()
    s.apply(type="pallet_update", label=top["on"], patch={"max_top_load_kg": 400.0})
    s.apply(type="pallet_update", label=top["label"], patch={"may_top": True})
    s.review()
    s.apply(type="confirm_load", label=rows[0]["label"])
    s.plan()
    s.approve()
    s.apply(type="pallet_unload", label=rows[0]["label"])
    s.review()
    s.apply(type="confirm_load", label=rows[0]["label"], actual={"x_cm": 900.0, "y_cm": 30.0})
    s.review()
    cases.append(s.case())

    s = Session("actual positions without a plan, in a truck with structures",
                with_settings(uniform(5, top_load=400.0), trucks=[M.truck("box_26", structures=[WELL, dict(WELL_R, name="")])]))
    s.apply(type="confirm_load", label="PLT-001", actual={"x_cm": 280.0, "y_cm": 0.0})
    s.apply(type="confirm_load", label="PLT-001", actual={"x_cm": 280.0, "y_cm": 142.0})
    s.apply(view="state", type="confirm_load", label="PLT-001", actual={"x_cm": 0.0, "y_cm": 0.0})
    s.apply(type="confirm_load", label="PLT-002", actual={"x_cm": 0.0, "y_cm": 0.0, "on": "PLT-001"})
    s.apply(type="confirm_load", label="PLT-003", actual={"x_cm": 0.0, "y_cm": 0.0, "on": "PLT-002"})
    s.apply(type="pallet_status", labels=["PLT-004"], status="in_packing")
    s.apply(type="confirm_load", label="PLT-004", actual={"x_cm": 200.0, "y_cm": 0.0})
    s.plan()
    s.approve()
    s.results_()
    cases.append(s.case())

    s = Session("a pallet of unknown size", G.built([S.line("X", None, 40, 30, 10, 5), S.line("A", 60, 40, 30, 10, 15)],
                                                    [S.pallet("P2", {"X": 5}), S.pallet("P1", {"A": 15})]))
    s.apply(type="confirm_load", label="P2", actual={"x_cm": 0.0, "y_cm": 0.0})
    s.plan()
    s.approve()
    s.apply(type="confirm_load", label="P2")
    s.apply(type="confirm_load", label="P1")
    cases.append(s.case())

    # what is recorded on the trailer is a fact, also when it breaks a rule
    s = Session("recorded faults do not void the plan", uniform(6), perf_step=0.2)
    s.apply(type="pallet_update", label="PLT-002", patch={"measured": {"gross_kg": 900.0}})
    s.apply(type="pallet_update", label="PLT-003", patch={"measured": {"length_cm": 150.0, "width_cm": 120.0, "height_cm": 90.0}})
    s.apply(type="confirm_load", label="PLT-001", actual={"x_cm": 0.0, "y_cm": 0.0})
    s.apply(type="confirm_load", label="PLT-002", actual={"x_cm": 0.0, "y_cm": 0.0, "on": "PLT-001"})
    s.apply(type="confirm_load", label="PLT-004", actual={"x_cm": 400.0, "y_cm": 20.0})
    s.apply(type="confirm_load", label="PLT-003", actual={"x_cm": 390.0, "y_cm": 10.0, "on": "PLT-004"})
    s.plan(view="slim")
    s.approve()
    s.review()
    s.results_()
    s.recheck()
    for label in s.order():
        if not W.find(s.project, label)["loaded"]:
            s.apply(type="confirm_load", label=label)
    cases.append(s.case())

    s = Session("an upper pallet keeps its place on a loaded lower pallet",
                with_settings(uniform(34, top_load=400.0), {"stack_mode": "double"}))
    s.plan()
    s.approve()
    rows = sorted(s.project["load"]["plan"]["units"], key=lambda u: u["step"])
    upper = next(u for u in rows if u["on"])
    for u in rows:
        if u["label"] == upper["label"]:
            break
        s.apply(type="confirm_load", label=u["label"])
    s.plan()
    s.approve()
    s.apply(type="confirm_load", label=upper["label"])
    s.review()
    # the pair no longer passes the checks: the upper pallet is planned afresh
    second = [u for u in rows if u["on"]][1]
    for u in rows:
        if u["label"] == second["label"]:
            break
        if not W.find(s.project, u["label"])["loaded"]:
            s.apply(type="confirm_load", label=u["label"])
    s.apply(type="pallet_update", label=second["label"], patch={"measured": {"gross_kg": 900.0}})
    s.plan()
    cases.append(s.case())

    s = Session("loaded on another truck, and a plan for another truck",
                with_settings(uniform(5, top_load=400.0), trucks=[M.truck(), M.truck("pup_28")]))
    s.plan()
    s.approve()
    order = s.order()
    s.apply(type="confirm_load", label=order[0])
    s.edit(["set", ["active_truck_id"], "t-pup_28"])
    s.apply(type="confirm_load", label=order[1])
    s.apply(type="confirm_load", label=order[1], actual={"x_cm": 0.0, "y_cm": 0.0})
    s.review()
    s.plan()
    s.approve()
    s.apply(type="confirm_load", label=order[2], actual={"x_cm": 0.0, "y_cm": 0.0, "on": order[0]})
    s.results_()
    cases.append(s.case())

    # versions: the list keeps its newest entries
    s = Session("many versions", uniform(3))
    s.plan()
    s.approve()
    for i in range(32):
        s.edit(["copy", ["load", "pending"], ["load", "plan"]])
        s.apply(view="state" if i in (0, 31) else "light", type="load_decide", decision="approve", reason=f"Again {i}")
    s.edit(["copy", ["load", "pending"], ["load", "plan"]], ["set", ["load", "pending", "plan", "valid"], False])
    s.apply(type="load_decide", decision="approve")
    s.apply(view="state", type="load_decide", decision="reject")
    s.edit(["set", ["load", "versions", -1, "n"], 7.5], ["copy", ["load", "pending"], ["load", "plan"]])
    s.approve()
    cases.append(s.case())

    # an approved consolidation is planned as it will be
    s = Session("an approved consolidation in the plan", G.raw_scenario(S.partial_pallets, seed=3, n=12), perf_step=0.15)
    s.plan(store=False)
    con = s.consolidate({"all": True, "strategy": "min_pallets"}, pairs=False)
    s.plan(store=False)
    s.call("results")
    s.apply(type="consolidation_decide", id=con["id"], decision="approve")
    record = s.plan(store=False)
    s.call("results")
    s.apply(type="load_mode", mode="by_packed", reserve=False)
    s.plan(store=False)
    s.apply(type="load_mode", mode="by_packed", reserve=True)
    s.plan(store=False)
    s.apply(type="load_mode", mode="by_truck")
    s.plan()
    s.approve()
    rebuilt = [u for u in record["units"] if u["consolidation"]]
    s.apply(type="confirm_load", label=rebuilt[0]["label"])
    s.review()
    s.apply(type="transfer_done", id=con["id"], all=True)
    s.apply(view="state", type="consolidation_confirm", id=con["id"])
    s.review()
    s.call("results")
    s.apply(type="load_mode", mode="by_packed", reserve=False)
    s.plan()
    s.approve()
    cases.append(s.case())

    s = Session("every packed pallet is part of an approved consolidation", G.raw_scenario(S.uniform_pallets, 4, height_boxes=1))
    con = s.consolidate({"all": True, "strategy": "min_pallets"}, pairs=False)
    s.apply(type="consolidation_decide", id=con["id"], decision="approve")
    s.apply(type="load_mode", mode="by_packed", reserve=False)
    s.plan()
    s.apply(type="load_mode", mode="by_packed", reserve=True)
    s.plan()
    s.apply(type="pallet_exception", label="PLT-001", reason="hold", note="customs")
    s.plan()
    s.apply(type="pallet_exception", label="PLT-001", reason="")
    s.edit(["set", ["pallets", 0, "loaded"], dict(G.LOADED, on=None, seq=1, at="2026-01-31T09:00:00+00:00", as_planned=False)])
    s.plan()
    cases.append(s.case())

    # stacking whole pallets: built and banded outside, loaded in one move
    s = Session("stacks of whole pallets, built before loading", uniform(8, top_load=400.0), perf_step=0.05)
    con = s.consolidate({"all": True, "strategy": "stack_pallets"})
    s.apply(type="consolidation_decide", id=con["id"], decision="approve")
    for label in ("PLT-001", "PLT-002"):
        s.call("stands_on", label=label)
    s.apply(type="settings", patch={"stack_mode": "single"})
    s.plan(store=False)
    s.apply(type="settings", patch={"stack_mode": "auto"})
    s.plan()
    s.approve()
    s.apply(type="confirm_load", label="PLT-001")
    s.apply(type="confirm_load", label=s.order()[0])
    s.apply(type="consolidation_confirm", id=con["id"])
    s.apply(type="transfer_done", id=con["id"], all=True)
    s.apply(view="state", type="consolidation_confirm", id=con["id"])
    s.review()
    s.apply(type="confirm_load", label=s.order()[0])
    s.apply(type="settings", patch={"stack_mode": "single"})
    s.plan()
    s.approve()
    rows = sorted((u for u in s.project["load"]["plan"]["units"] if u["placed"]), key=lambda u: u["step"])
    lowers = [u for u in rows if u["tier"] != "upper"]
    s.apply(type="confirm_load", label=lowers[1]["label"])
    s.apply(type="confirm_load", label=lowers[1]["under"])
    s.apply(view="state", type="confirm_load", label=lowers[0]["under"])
    s.apply(view="state", type="confirm_load", label=lowers[1]["label"])
    s.apply(view="state", type="confirm_load", label=lowers[2]["under"], actual={"x_cm": 700.0, "y_cm": 20.0, "rotated": True})
    s.apply(type="confirm_load", label=lowers[3]["label"], actual={"x_cm": 700.0, "y_cm": 20.0})
    s.review()
    s.results_()
    s.plan()
    s.approve()
    s.apply(type="pallet_unload", label=lowers[0]["label"])
    s.apply(type="pallet_unload", label=lowers[0]["under"])
    s.apply(type="pallet_unload", label=lowers[0]["label"])
    # the lower one goes in by itself, where it was actually put; then the upper one is the only one left of the stack
    s.apply(type="confirm_load", label=lowers[0]["label"], actual={"x_cm": 900.0, "y_cm": 0.0})
    s.edit(["set", ["pallets", [i for i, p in enumerate(s.project["pallets"]) if p["label"] == lowers[0]["under"]][0],
                    "loaded"], None])
    cases.append(s.case())

    s = Session("a banded stack and a plan that does not show it", uniform(4, top_load=400.0))
    s.plan()
    s.approve()
    con = s.consolidate({"all": True, "strategy": "stack_pallets"})
    s.apply(type="consolidation_decide", id=con["id"], decision="approve")
    s.apply(type="transfer_done", id=con["id"], all=True)
    s.apply(type="consolidation_confirm", id=con["id"])
    on = {p["label"]: p["stacked_on"] for p in s.project["pallets"] if p["stacked_on"]}
    upper = next(iter(on))
    s.apply(type="confirm_load", label=upper)
    s.apply(type="confirm_load", label=on[upper])
    s.review()
    s.apply(view="state", type="confirm_load", label=on[upper], actual={"x_cm": 0.0, "y_cm": 0.0})
    s.plan()
    s.approve()
    rest = [u for u in s.order() if not W.find(s.project, u)["loaded"]]
    s.apply(view="state", type="confirm_load", label=rest[-1])
    s.apply(type="pallet_unstack", label=upper)
    s.results_()
    cases.append(s.case())

    s = Session("a recorded stack that is larger above than below", uniform(4, top_load=400.0))
    s.edit(["set", ["pallets", 1, "stacked_on"], "PLT-001"], ["set", ["pallets", 3, "stacked_on"], "PLT-003"],
           ["set", ["pallets", 1, "measured"], {"length_cm": 150.0, "width_cm": 130.0, "height_cm": 80.0, "gross_kg": 100.0}],
           ["set", ["pallets", 3, "max_top_load_kg"], None], ["set", ["pallets", 2, "max_top_load_kg"], None])
    s.plan()
    s.approve()
    s.apply(type="confirm_load", label="PLT-004")
    cases.append(s.case())

    # the flooring sample: 40 stacks, banded
    s = Session("sample p25: banded stacks go in one move", sample(25), source="p25.plain.json", perf_step=0.3)
    s.review()
    s.results_()
    rows = sorted((u for u in s.project["load"]["plan"]["units"] if u["placed"]), key=lambda u: u["step"])
    lowers = [u for u in rows if u["tier"] != "upper"]
    s.apply(type="confirm_load", label=lowers[1]["label"])
    s.apply(view="state", type="confirm_load", label=lowers[0]["label"])
    s.apply(type="confirm_load", label=lowers[1]["under"])
    s.apply(type="confirm_load", label=lowers[2]["under"].lower())
    left_out = next((u for u in s.project["load"]["plan"]["units"] if not u["placed"]), None)
    if left_out:
        s.apply(type="confirm_load", label=left_out["label"])
    s.review()
    s.plan()
    s.approve(view="light", reason="Three stacks in")
    s.results_()
    cases.append(s.case())
    return cases


# -------------------------------------------------------------------------------- recheck
def recheck_cases():
    cases = []
    s = Session("stored plans, edited", with_settings(uniform(8, top_load=400.0), {"stack_mode": "double"}))
    s.plan(view="slim")
    s.recheck("pending")
    s.approve()
    s.recheck("plan")

    def again(*ops, which="plan", view="tiny"):
        s.edit(["copy", ["load", "plan"], ["keep"]], *ops)
        s.recheck(which, view=view)
        s.digest()
    s.edit(["copy", ["keep"], ["load", "plan"]])
    again(["add", ["load", "plan", "plan", "placements", 0, "x"], 30.0], view="slim")
    s.recheck("plan")
    again(["add", ["load", "plan", "plan", "placements", 2, "z"], 12.0])
    again(["add", ["load", "plan", "plan", "placements", 1, "l"], 400.0])
    again(["set", ["load", "plan", "plan", "placements", 1, "x"], 5000.0])
    again(["set", ["load", "plan", "plan", "valid"], False], ["add", ["load", "plan", "plan", "placements", 0, "x"], 30.0])
    again(["set", ["load", "plan", "plan", "valid"], False])
    again(["set", ["load", "plan", "plan", "truck", "length_cm"], 300.0])
    again(["set", ["load", "plan", "plan", "truck", "length_cm"], None])
    again(["set", ["load", "plan", "plan", "truck"], None])
    again(["set", ["load", "plan", "plan", "truck"], [1, 2]])
    again(["set", ["load", "plan", "plan", "settings"], "fast"])
    again(["set", ["load", "plan", "plan", "settings", "mode"], "warp"])
    again(["set", ["load", "plan", "plan", "lines"], None])
    again(["set", ["load", "plan", "plan", "lines"], 5])
    again(["set", ["load", "plan", "plan", "lines", 0], None])
    again(["set", ["load", "plan", "plan", "lines", 0, "height_cm"], None])
    again(["set", ["load", "plan", "plan", "lines", 0, "height_cm"], 400.0])
    again(["set", ["load", "plan", "plan", "lines", 0, "weight_kg"], 90000.0])
    again(["del", ["load", "plan", "plan", "lines", 3]])
    again(["del", ["load", "plan", "plan", "placements", 0, "x"]])
    again(["set", ["load", "plan", "plan", "placements", 0, "x"], "left"])
    again(["set", ["load", "plan", "plan", "placements", 0, "line"], 99])
    again(["set", ["load", "plan", "plan", "placements", 0, "line"], None])
    again(["set", ["load", "plan", "plan", "placements"], None])
    again(["set", ["load", "plan", "plan", "placements"], "abc"])
    again(["set", ["load", "plan", "plan", "placements", 0], [1]])
    again(["del", ["load", "plan", "plan", "placements", 3]])
    again(["set", ["load", "plan", "plan", "unplaced"], [{"line": 0, "count": 1, "reason": "space"}]])
    again(["set", ["load", "plan", "plan", "unplaced"], [{"line": 77}]])
    again(["del", ["load", "plan", "plan", "summary"]], ["add", ["load", "plan", "plan", "placements", 0, "x"], 30.0])
    again(["del", ["load", "plan", "units", 0, "step"]])
    again(["del", ["load", "plan", "units"]])
    again(["del", ["load", "plan", "plan"]])
    again(["set", ["load", "plan", "units", 0, "kind"], "loaded"], ["add", ["load", "plan", "plan", "placements", 0, "x"], 30.0])
    again(["set", ["load", "plan", "units", 0, "kind"], "loaded"], ["set", ["load", "plan", "units", 0, "step"], 1.0],
          ["set", ["load", "plan", "units", 1, "kind"], "loaded"], ["set", ["load", "plan", "units", 1, "step"], None],
          ["add", ["load", "plan", "plan", "placements", 0, "z"], 30.0])
    again(["set", ["load", "plan", "plan", "truck", "structures"], [dict(WELL, x_cm=0.0)]])
    again(["set", ["load", "plan", "plan", "truck", "structures"], [{"kind": "tower"}]])
    cases.append(s.case())

    # a plan with recorded faults passes again as long as only those are found
    s = Session("recorded faults pass again", uniform(6))
    s.apply(type="pallet_update", label="PLT-002", patch={"measured": {"gross_kg": 900.0}})
    s.apply(type="confirm_load", label="PLT-001", actual={"x_cm": 0.0, "y_cm": 0.0})
    s.apply(type="confirm_load", label="PLT-002", actual={"x_cm": 0.0, "y_cm": 0.0, "on": "PLT-001"})
    s.plan()
    s.recheck("pending")
    s.approve()
    s.recheck("plan")
    last = len(s.project["load"]["plan"]["plan"]["placements"]) - 1
    s.edit(["add", ["load", "plan", "plan", "placements", last, "z"], 40.0])
    s.recheck("plan")
    cases.append(s.case())

    for name, raw in (("loose freight", G.built([S.line("crate", 380.0, 110.0, 100.0, 120.0, 12, max_load_kg=None)], [])),
                      ("order book with reserve", with_settings(G.raw_scenario(S.mixed_manifest),
                                                                load={"mode": "by_packed", "reserve": True})),
                      ("box truck with wells", with_settings(uniform(12, top_load=400.0), {"stack_mode": "double"},
                                                             trucks=[M.truck("box_26", structures=[WELL, WELL_R])]))):
        s = Session("stored plan: " + name, raw)
        s.plan()
        s.recheck("pending", view="tiny")
        s.edit(["add", ["load", "pending", "plan", "placements", 1, "y"], 55.0])
        s.recheck("pending", view="tiny")
        cases.append(s.case())
    for n in (6, 7, 9, 19, 20, 21, 22, 24, 25):
        s = Session(f"sample p{n:02d}", sample(n), source=f"p{n:02d}.plain.json")
        for which in ("plan", "pending"):
            if s.project["load"][which]:
                s.recheck(which, view="tiny")
                s.recheck(which, view="tiny")
        cases.append(s.case())
    return cases


# ---------------------------------------------------------------------------- trailer fit
def fit_cases():
    cases = []
    raws = {
        "uniform 6 rated": uniform(6, top_load=400.0), "uniform 5": uniform(5),
        "uniform 30 rated": uniform(30, top_load=400.0),
        "partial 3": G.raw_scenario(S.partial_pallets, seed=3, n=12),
        "partial 8": G.raw_scenario(S.partial_pallets, seed=8, n=6, destinations=("Columbus, OH", "Dayton, OH")),
        "order book": G.raw_scenario(S.mixed_manifest),
        "no weights": G.built([S.line("A", 60, 40, 30, None, 20), S.line("B", 60, 40, 30, 10.0, 20)],
                              [S.pallet("P1", {"A": 20}), S.pallet("P2", {"B": 20})], settings={"tare_kg": None}),
    }
    for name, raw in raws.items():
        for truck in ("dry_van_53", "box_26", None):
            if truck != "dry_van_53" and name not in ("uniform 6 rated", "partial 3"):
                continue
            s = Session(f"{name}, truck {truck}", with_settings(raw, trucks=[M.truck(truck)] if truck else []))
            labels = [p["label"] for p in s.project["pallets"]]
            s.call("stack_pairs", labels=labels)
            s.call("stack_pairs", labels=labels[:3])
            s.call("stack_pairs", labels=[])
            s.call("trailer_fit", labels=labels, results=None)
            s.call("trailer_fit", labels=labels[:2], results=None)
            s.call("trailer_fit", labels=labels[:2], results=[])
            s.call("trailer_fit", labels=labels, results=[])
            s.call("trailer_fit", labels=[], results=None)
            s.call("trailer_fit", labels=labels[:2], results=[
                {"unchanged": True, "label": labels[0]}, {"unchanged": True, "label": "nowhere"}])
            # a rebuilt pallet, written out: the boxes of the first two on one
            pallets = s.project["pallets"]
            contents = {}
            for p in pallets[:2]:
                for c in p["contents"]:
                    contents[c["line_id"]] = contents.get(c["line_id"], 0) + c["count"]
            try:
                units, left = Z.arrange(s.project, W.base_of(s.project, pallets[0]), contents)
            except W.WarehouseError:
                units = []
            rebuilt = [{"unchanged": False, "label": f"CON-{i + 1:03d}", "contents": u["counts"], "boxes": u["boxes"],
                        "length_cm": u["length_cm"], "width_cm": u["width_cm"], "height_cm": u["height_cm"]}
                       for i, u in enumerate(units)]
            if rebuilt:
                s.call("trailer_fit", labels=labels[:2], results=rebuilt)
                s.call("trailer_fit", labels=labels[:3], results=rebuilt + [{"unchanged": True, "label": labels[-1]}])
                with_metrics = copy.deepcopy(rebuilt)
                with_metrics[0]["metrics"] = {"gross_kg": None, "boxes": 3, "product_volume_m3": 0.5}
                s.call("trailer_fit", labels=labels[:2], results=with_metrics)
            cases.append(s.case())
    for name in ("uniform 6 rated", "uniform 5", "partial 3", "partial 8", "order book", "no weights"):
        for strategy in ("stack_pallets", "min_pallets", "balanced", "best_trailer_fit"):
            s = Session(f"consolidation with the real trailer fit: {name}, {strategy}", raws[name])
            s.consolidate({"all": True, "strategy": strategy})
            cases.append(s.case())
    for settings in ({"stack_mode": "single"}, {"allow_unverified_stacks": True}, {"stack_same_destination": False},
                     {"equipment_lift_height_cm": 90.0}):
        s = Session(f"settings {settings}", with_settings(raws["partial 8"], settings))
        labels = [p["label"] for p in s.project["pallets"]]
        s.call("stack_pairs", labels=labels)
        s.call("trailer_fit", labels=labels, results=None)
        s.consolidate({"all": True, "strategy": "stack_pallets"})
        cases.append(s.case())
    odd = copy.deepcopy(raws["order book"])
    odd["lines"].append(S.line("X", None, 40, 30, 10, 5))
    odd["pallets"] += [S.pallet("P-X", {"X": 5}), S.pallet("P-E", {}), S.pallet("P-EX", {"A": 0}, exception={"reason": "hold", "note": ""}),
                       S.pallet("P-L", {}, loaded=dict(G.LOADED, on=None, seq=1, at="", as_planned=True))]
    s = Session("pallets that take no part", plain(odd))
    labels = [p["label"] for p in s.project["pallets"]]
    s.call("stack_pairs", labels=labels)
    s.call("trailer_fit", labels=labels, results=None)
    s.call("trailer_fit", labels=["P-X"], results=[{"unchanged": True, "label": "P-X"}])
    cases.append(s.case())
    for n in (26, 24):
        s = Session(f"sample p{n}", sample(n), source=f"p{n}.plain.json")
        labels = [p["label"] for p in s.project["pallets"] if not Z.eligible(s.project, p)]
        s.call("stack_pairs", labels=labels)
        s.call("trailer_fit", labels=labels[:1], results=None)
        s.consolidate({"labels": labels[:8], "strategy": "stack_pallets"}, store=False)
        cases.append(s.case())
    return cases


# every text of the source that a user can meet: a telling part of each, looked for in the reference files
TEXTS = [
    "Add and select a truck first.", "Every packed pallet is part of an approved consolidation",
    "No pallet is packed and ready to load yet", "There is nothing to plan", "There is no new plan waiting for approval.",
    "Approve or reject the plan.", "did not pass the independent checks and cannot be approved",
    "banded in one stack with", "but the approved plan does not", "is already recorded as loaded.",
    "is marked as an exception. Clear the exception", "is still in packing. Only a completed pallet",
    "The approved plan is for another truck.", "as it will be after an approved consolidation, and the transfers",
    "There is no approved loading plan.", "has no position on the approved plan.", "changed after the plan was made",
    "of the plan, and the next step is", "is not ready yet", "comes first", " Replan before loading this pallet.",
    "goes on top of", "is not known. Measure it first.", "Give the distance from the front wall",
    "is not recorded as loaded, so nothing can be recorded on top of it.", "Another pallet is already recorded on top of",
    "Check the measurements: a pallet cannot be recorded there.", "That position reaches outside the trailer.",
    "That position overlaps", "That position reaches into",
    # notes, reasons, warnings, statements
    "no usable dimensions and no pallet", "es have no usable", " has no usable", "fit on no pallet of the project's pallet type: planned",
    "The manifest allows nothing on top of this piece.", "Supported weight entered on the manifest.",
    "Marked stackable, but how much it can carry is not entered", "An approved stacking of whole pallets is shown",
    "Approved consolidation of", "rebuilt pallets as forecasts", "consolidation proposal is not approved",
    "It is part of an approved consolidation that is not", "It is loaded on another truck.", "Exception: ",
    "Its size is not known: measure it", "It is heavier than the handling equipment's limit.", "Both are already loaded.",
    "is marked: never on top of another pallet.", "is larger than the top of", "Together they are",
    "The handling equipment cannot lift a pallet that high.", "carries nothing on top:", "The gross weight of",
    "can carry is not known:", " weighs ", "allows (the heavier pallet goes below).", "They go to different destinations.",
    "A stacking rule forbids", "this freight on", "on this freight.", "can carry rests on an arrangement nobody confirmed.",
    "is recorded on top of", "of two pallets already built and banded", "It did not pass the stacking checks.",
    "stack arrangements were tried", "Load-bearing capacity not known.", "keeps its place on top of",
    "As recorded on the trailer: ", "Gross weight not known: weight limits are not verified", "Loose freight, not on a pallet:",
    "After consolidation: this pallet does not exist yet.", "Its size is an estimate: measure the finished pallet.",
    "By estimate its boxes do not fit on one pallet", "UNVERIFIED stack: ", "Forecast stack: confirm the stacking checks",
    "Still in packing: ", "Banded to ", "banded to it before loading", "Best valid pallet layout found in",
    "pieces of loose freight that fit on no pallet", "Volume goal ", " short). All freight", "% of the goal). All freight",
    "of loose freight stands on other loose", "of loose freight stand on other loose", "is NOT known (unverified)",
    "This layout did NOT pass the independent checks and must not be used.", "UNVERIFIED stack(s)",
    "is built and banded before loading and goes in as one unit each", "are built and banded before loading and go in as one unit each",
    "Consolidated pallets are shown as they will be after the approved transfers",
    "Positions of pallets that are not finished are forecasts", "First plan for this load.", "New in the plan",
    "(no room for it)", "No longer has a place", "Has a place now", "Now on top of", "Now on the floor", "Different position",
    " and turned", "becomes step", "No longer in the plan", "No pallet changes position.", "pallet(s) change.",
    "The truck of this plan is no longer in the project.", "The truck was changed.", "is not in the plan yet (it is ready to load).",
    "is not in the plan yet.", "was loaded at a different position than planned.", "The size of", "The weight of",
    "The stacking information of", "became ready to load.", "The recorded position of",
    "is no longer available (removed, emptied, or marked as an exception).",
    "The freight that is not on pallets yet changed, so the forecast pallets changed.",
    "The new plan was rejected. The approved plan stays as it was.", "The plan was rejected.", "First plan", "Replanned",
    "is approved. Pallets on it are assigned", "The loading plan was removed. Recorded loaded pallets are kept.",
    "banded on top went in as one stack.", "banded on top is confirmed as loaded: one stack.",
    "one stack, recorded where it was actually put. Review the rest of the plan.", "confirmed loaded as planned (step",
    "is confirmed as loaded (step", "recorded as loaded at a position other than planned.",
    "is recorded where it was actually put. Review the rest of the plan.", "approved (",
]


def main():
    sizes = [write("constants", {"FIT_TOL": L.FIT_TOL, "REAL": list(L.REAL), "KIND_LABELS": L.KIND_LABELS,
                                 "ACTIONS": list(L.ACTIONS)})]
    docs = {}
    only = os.environ.get("LOADPLAN_ONLY")
    for name, fn in (("helpers", helper_cases), ("plans", plan_cases), ("flows", flow_cases), ("recheck", recheck_cases),
                     ("fit", fit_cases)):
        if only and name not in only.split(","):
            continue
        docs[name] = fn()
        sizes.append(write(name, docs[name]))
    steps = sum(len(c["steps"]) for d in docs.values() for c in d)
    print(f"{sum(len(d) for d in docs.values())} cases, {steps} steps, {sum(sizes) / 1024 / 1024:.2f} MB")
    print(f"{Fix.searches} searches for floor positions, {Fix.cut} cut short by the clock; "
          f"{G.Fix.searches} arrangement searches, {G.Fix.cut} cut short")
    text = json.dumps(plain(docs), ensure_ascii=False)
    missing = [t for t in TEXTS if t not in text]
    print(f"{len(TEXTS) - len(missing)} of {len(TEXTS)} texts of the source were met" + (": not met: " + repr(missing) if missing else ""))
    if os.environ.get("LOADPLAN_MESSAGES"):
        with open(os.environ["LOADPLAN_MESSAGES"], "w", encoding="utf-8") as f:
            f.write("\n".join(sorted(Fix.triggered | G.Fix.triggered)))
    if Fix.cut or G.Fix.cut:
        raise SystemExit("A search was cut short by the clock: the reference results are not reproducible.")


T0 = time.perf_counter()

if __name__ == "__main__":
    main()
