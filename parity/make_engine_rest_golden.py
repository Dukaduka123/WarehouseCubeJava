"""Reference results for the rest of the packing engine: the optimizer, the analysis reports,
handling units (pallets, crates, cartons), the CSV helpers and the command line.

Run with the original application's interpreter and its ``src`` on the path:

    PYTHONPATH=../WarehouseCubeApp/src ../WarehouseCubeApp/.venv/Scripts/python.exe parity/make_engine_rest_golden.py [part ...]

Writes ``src/test/resources/golden/engine/*.json``. Parts: variants, optimize, more, analysis,
pallets, csv, cli (all when none is named).

Every search runs with a time limit of 600 seconds, far more than any case needs. The script
checks, for every single search, that all variants were run and that no freight was left behind
for lack of time, and stops if one was not: the results then do not depend on the speed of the
machine.
"""

from __future__ import annotations

import base64
import dataclasses
import json
import os
import random
import re
import subprocess
import sys
import tempfile
import time
from dataclasses import replace
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import make_engine_core_golden as C  # noqa: E402
from make_engine_core_golden import (  # noqa: E402
    clean, digest, item_doc, mk_item, mk_opts, mk_placements, mk_truck, mk_variant, obstacle_doc, prow, rows_of,
    truck_doc, variant_doc, variant_to_doc)

import csv  # noqa: E402

from packing import analysis as A  # noqa: E402
from packing import csvio as CSV  # noqa: E402
from packing import optimizer as O  # noqa: E402
from packing import pallets as PAL  # noqa: E402
from packing.models import MODES, PackOptions, PackResult, Unplaced  # noqa: E402
from packing.packer import STRATEGIES, run_variant  # noqa: E402

OUT = C.OUT
TIME_LIMIT = 600.0
ROWS_IN_FULL = 40
REPORTS_IN_FULL = 12
SEARCHES = {"count": 0, "slowest": 0.0}


# ----------------------------------------------------------------------------- every search must finish by itself
_optimize = O.optimize


def checked_optimize(truck, items, options=None):
    """``optimize`` that refuses a result the clock had a hand in."""
    limit = (options or PackOptions()).time_limit
    result = _optimize(truck, items, options)
    assert result.variants_run == result.variants_total, "a search was cut short"
    assert not any("time limit" in n for n in result.notes), result.notes
    for r in result.alternatives:
        assert not any(u.reason == "time" for u in r.unplaced_detail)
    # the search stops trying variants after 0.7 of the limit: it must have ended long before
    assert result.elapsed < 0.35 * max(0.2, limit), (result.elapsed, limit)
    SEARCHES["count"] += 1
    SEARCHES["slowest"] = max(SEARCHES["slowest"], result.elapsed)
    return result


O.optimize = checked_optimize
PAL.optimize = checked_optimize


def checked(result):
    """The same check for the searches that do not go through ``optimize`` (extend)."""
    assert result.variants_run == result.variants_total, "a search was cut short"
    assert not any("time limit" in n for n in result.notes), result.notes
    assert result.elapsed < 0.35 * TIME_LIMIT
    SEARCHES["count"] += 1
    SEARCHES["slowest"] = max(SEARCHES["slowest"], result.elapsed)
    return result


# ----------------------------------------------------------------------------- results as plain data
def result_doc(res: PackResult, rows_in_full: int = ROWS_IN_FULL) -> dict:
    rows = clean([prow(p) for p in res.placements])
    d = {
        "strategy": res.strategy, "mode": res.mode, "labels": list(res.labels), "total_units": res.total_units,
        "total_volume": float(res.total_volume), "used_volume": float(res.used_volume),
        "used_weight": float(res.used_weight), "volume_utilization": float(res.volume_utilization),
        "load_length": float(res.load_length), "units": len(res.placements), "placements_sha1": digest(rows),
        "unplaced": [[it.item_id, n] for it, n in res.unplaced],
        "unplaced_detail": [[u.line, u.item.item_id, u.count, u.reason] for u in res.unplaced_detail],
        "quantities": digest([p.item.quantity for p in res.placements]),
        "metrics": res.metrics, "analysis": res.analysis, "validation": res.validation,
        "signature_sha1": digest([[float(x) for x in row] for row in res.signature()]),
    }
    if len(rows) <= rows_in_full:
        d["placements"] = rows
    return clean(d)


def optimization_doc(o) -> dict:
    return {"mode": o.mode, "options_mode": o.options.mode, "variants_total": o.variants_total,
            "variants_run": o.variants_run, "elapsed": o.elapsed, "notes": list(o.notes),
            "best": next(i for i, r in enumerate(o.alternatives) if r is o.best),
            "alternatives": [result_doc(r) for r in o.alternatives]}


def error_doc(e: Exception) -> dict:
    return {"error": [type(e).__name__, str(e)]}


def item_to_doc(it) -> dict:
    d = dataclasses.asdict(it)
    for k in ("length", "width", "height", "weight"):
        d[k] = float(d[k])
    for k in ("max_load", "max_stack_height", "min_support"):
        if d[k] is not None:
            d[k] = float(d[k])
    if d["up_axes"] is not None:
        d["up_axes"] = list(d["up_axes"])
    return d


def truck_to_doc(t) -> dict:
    d = dataclasses.asdict(t)
    d["obstacles"] = [dataclasses.asdict(o) for o in t.obstacles]
    return clean(d)


def options_to_doc(o: PackOptions) -> dict:
    return clean({
        "mode": o.mode, "min_support": o.min_support, "require_centered_support": o.require_centered_support,
        "enforce_access": o.enforce_access, "reach_limit": o.reach_limit, "walk_width": o.walk_width,
        "weight_guard_ratio": o.weight_guard_ratio, "cog_target": o.cog_target,
        "enforce_stop_order": o.enforce_stop_order, "time_limit": o.time_limit,
        "max_alternatives": o.max_alternatives, "strategies": o.strategies, "tip_free_ratio": o.tip_free_ratio,
        "tip_lean_ratio": o.tip_lean_ratio, "stack_matrix": [[a, b, ok] for (a, b), ok in o.stack_matrix.items()],
        "segregation": [[s.a, s.b, s.kind, s.distance] for s in o.segregation],
        "zones": {k: list(v) for k, v in o.zones.items()}, "category_zones": dict(o.category_zones),
        "equipment_rules": {k: list(v) for k, v in o.equipment_rules.items()}, "keep_groups": o.keep_groups,
        "split_groups": sorted(o.split_groups), "sets": [[s.name, [list(p) for p in s.parts]] for s in o.sets],
        "handling": dataclasses.asdict(o.handling)})


def with_limit(options: dict, **more) -> dict:
    return {**options, "time_limit": TIME_LIMIT, **more}


# ----------------------------------------------------------------------------- scenarios
def base_scenarios() -> list[tuple[str, dict, list, dict]]:
    """(name, truck, items, options) of every rule scenario of the core reference, once."""
    seen, out = set(), []
    for c in C.rule_cases():
        name = c["name"].split(" / ")[0]
        if name in seen or name == "deadline already passed":
            continue
        seen.add(name)
        out.append((name, c["truck"], c["items"], dict(c["options"])))
    return out


def parity_scenarios() -> list[tuple[str, dict, list, dict]]:
    out = []
    for name, truck_key, manifest, options in C.PARITY_CASES:
        items = C.manifest_items(C.MANIFESTS[manifest]())
        if "delivery_stop" in name or "max_orders" in name:
            for n, it in enumerate(items):
                it["stop"] = [1, 2, 3, None][n % 4]
                it["group"] = ["ORD-1", "ORD-2", ""][n % 3]
        out.append((name, C.manifest_truck(truck_key), items, dict(options)))
    return out


def mixed_freight() -> list[dict]:
    return [
        item_doc("PAL", 120, 100, 110, 5, 320.0, freight_type="pallet", rotation="upright", max_stack=2, stop=2,
                 group="ORD-1", priority=1),
        item_doc("BOX", 60, 40, 40, 40, 12.0, stop=1, group="ORD-1"),
        item_doc("SMALL", 30, 30, 25, 50, 3.0, stop=3, group="ORD-2"),
        item_doc("DRUM", 60, 60, 90, 6, 150.0, placement="floor", rotation="fixed", group="ORD-3", priority=2),
        item_doc("PIPE", 280, 15, 15, 8, 18.0, freight_type="long"),
        item_doc("LIGHT", 80, 60, 50, 10, 0.0, fragile=True, category="Glass"),
    ]


def lopsided() -> list[dict]:
    """Freight that loads one side of the trailer heavier than the other."""
    return [item_doc("ANVIL", 100, 110, 60, 6, 400.0, rotation="fixed", stackable=False),
            item_doc("FOAM", 100, 110, 60, 6, 4.0, rotation="fixed", stackable=False),
            item_doc("MID", 50, 55, 40, 12, 30.0)]


# ----------------------------------------------------------------------------- build_variants
def variants_reference() -> list[dict]:
    shapes = {
        "nothing": [],
        "weightless": [item_doc("A", 60, 40, 40, 5), item_doc("B", 50, 40, 30, 5)],
        "weights": [item_doc("A", 60, 40, 40, 5, 10.0), item_doc("B", 50, 40, 30, 5)],
        "long": [item_doc("A", 60, 40, 40, 5), item_doc("TUBE", 300, 10, 10, 2, freight_type="long")],
        "long and weights": [item_doc("A", 60, 40, 40, 5, 4.0), item_doc("TUBE", 300, 10, 10, 2, 9.0, freight_type="long")],
        "stops": [item_doc("A", 60, 40, 40, 5, 4.0, stop=1), item_doc("B", 60, 40, 40, 5, stop=2)],
        "one stop and none": [item_doc("A", 60, 40, 40, 5, stop=1), item_doc("B", 60, 40, 40, 5)],
        "same stop": [item_doc("A", 60, 40, 40, 5, stop=1), item_doc("B", 60, 40, 40, 5, stop=1)],
        "everything": [item_doc("A", 60, 40, 40, 5, 4.0, stop=1, group="G"),
                       item_doc("TUBE", 300, 10, 10, 2, 9.0, freight_type="long", stop=3)],
    }
    option_sets = [{"mode": m} for m in MODES]
    option_sets += [{"mode": m, "enforce_access": False} for m in MODES]
    option_sets += [{"legacy": True}]
    option_sets += [{"mode": m, "strategies": s} for m in ("max_volume", "delivery_stop", "balanced")
                    for s in (["heaviest first"], ["tallest first", "largest volume first"], list(STRATEGIES), [],
                              ["tallest first", "tallest first"])]
    option_sets += [{"mode": "balanced", "strategies": s} for s in (["fastest first"], ["tallest first", "it's", "x"],
                                                                     ["say \"hi\""], ["it's \"both\""], ["tab\there"])]
    out = []
    for options in option_sets:
        for shape, items in shapes.items():
            if "strategies" in options and shape not in ("nothing", "everything"):
                continue
            case = {"name": f"{options} / {shape}", "options": options, "items": items}
            try:
                case["expected"] = [variant_to_doc(v) for v in O.build_variants(mk_opts(options), [mk_item(d) for d in items])]
            except ValueError as e:
                case["expected"] = error_doc(e)
            out.append(case)
    return out


# ----------------------------------------------------------------------------- optimize
def optimize_cases() -> list[dict]:
    cases = []

    def add(name, truck, items, options):
        cases.append({"name": name, "truck": truck, "items": items, "options": options})

    for name, truck, items, options in parity_scenarios():
        add("parity: " + name, truck, items, with_limit(options))
    for n, (name, truck, items, options) in enumerate(base_scenarios()):
        o = dict(options)
        if "mode" not in o and "legacy" not in o:
            o["mode"] = MODES[n % len(MODES)]
        if n % 4 == 0:
            o["max_alternatives"] = 9
        elif n % 7 == 0:
            o["max_alternatives"] = 1
        add("rules: " + name, truck, items, with_limit(o))
    van = truck_doc(600, 240, 240, 9000)
    small = truck_doc(300, 200, 200, 2500)
    tight = truck_doc(420, 230, 220, 1800, floor_load_limit=1800.0, front_support_x=40.0, rear_support_x=330.0,
                      max_front_load=700.0, max_rear_load=900.0)
    for mode in MODES:
        add(f"every mode: van {mode}", van, mixed_freight(), with_limit({"mode": mode}))
        add(f"every mode: small {mode}", small, mixed_freight(), with_limit({"mode": mode, "max_alternatives": 9}))
        add(f"every mode: supports {mode}", tight, mixed_freight()[:4] + lopsided()[2:],
            with_limit({"mode": mode, "keep_groups": mode in ("max_orders", "delivery_stop")}))
        add(f"every mode: no access {mode}", small, mixed_freight(),
            with_limit({"mode": mode, "enforce_access": False, "reach_limit": None}))
        add(f"every mode: lopsided {mode}", truck_doc(700, 230, 200, 6000), lopsided(), with_limit({"mode": mode}))
    side = truck_doc(700, 230, 200, 6000)
    add("mirrored walls: weight_balance", side, lopsided(), with_limit({"mode": "weight_balance", "max_alternatives": 9}))
    add("mirrored walls: balanced, off-centre target", side, lopsided(),
        with_limit({"mode": "balanced", "cog_target": 0.35, "max_alternatives": 9}))
    add("mirrored walls: not with a separation distance", side,
        [dict(d, category=c) for d, c in zip(lopsided(), ("Iron", "Foam", "Iron"))],
        with_limit({"mode": "weight_balance", "segregation": [["Iron", "Foam", "distance", 10.0]]}))
    add("mirrored walls: with a never-together rule", side,
        [dict(d, category=c) for d, c in zip(lopsided(), ("Iron", "Iron", "Wood"))],
        with_limit({"mode": "weight_balance", "segregation": [["Iron", "Foam", "trailer", 0.0]]}))
    add("mirrored walls: not around structures",
        truck_doc(700, 230, 200, 6000, obstacles=[obstacle_doc("Box", 650, 0, 0, 50, 40, 40)]), lopsided(),
        with_limit({"mode": "weight_balance"}))
    add("mirrored walls: legacy rules", side, lopsided(), with_limit({"legacy": True, "mode": "weight_balance"}))
    add("mirrored walls: no weights", side, [dict(d, weight=0.0) for d in lopsided()], with_limit({"mode": "weight_balance"}))
    add("mirrored walls: one unit", side, [item_doc("ONE", 100, 100, 50, 1, 500.0)], with_limit({"mode": "weight_balance"}))
    for strategies in (["heaviest first"], ["tallest first", "smallest volume first"], list(STRATEGIES)):
        for mode in ("max_volume", "delivery_stop"):
            add(f"strategies {strategies} {mode}", small, mixed_freight(), with_limit({"mode": mode, "strategies": strategies}))
    add("handling rates", van, mixed_freight(),
        with_limit({"mode": "fast_loading", "handling": {"base_s": 20.0, "pallet_s": 90.0, "walk_m_s": 1.4,
                                                         "staging_m": 15.0, "lift_s": 8.0, "lift_above_cm": 120.0,
                                                         "heavy_kg": 12.0, "heavy_factor": 2.5, "loaders": 3}}))
    add("handling rates: nobody walks", van, mixed_freight(),
        with_limit({"mode": "fast_loading", "handling": {"base_s": 35.0, "pallet_s": 75.0, "walk_m_s": 0.0,
                                                         "staging_m": 8.0, "lift_s": 12.0, "lift_above_cm": 0.0,
                                                         "heavy_kg": 0.0, "heavy_factor": 1.6, "loaders": 0}}))
    add("tip ratios", small, mixed_freight(), with_limit({"mode": "balanced", "tip_free_ratio": 0.8, "tip_lean_ratio": 1.2}))
    add("nothing to load", van, [], with_limit({"mode": "balanced"}))
    add("zero of everything", van, [item_doc("NONE", 60, 40, 40, 0, 5.0)], with_limit({"mode": "max_items"}))
    add("nothing fits", small, [item_doc("HUGE", 500, 300, 300, 2, 10.0), item_doc("HEAVY", 50, 50, 50, 3, 9000.0)],
        with_limit({"mode": "max_volume"}))
    add("one unit", small, [item_doc("ONE", 100, 80, 60, 1, 30.0)], with_limit({"mode": "min_length"}))
    add("no payload limit", truck_doc(500, 240, 240), mixed_freight(), with_limit({"mode": "weight_balance"}))
    groups = [item_doc("G1-A", 80, 60, 50, 6, 20.0, group="ORD-1"), item_doc("G1-B", 40, 40, 40, 10, 6.0, group="ORD-1"),
              item_doc("G2-A", 100, 80, 60, 8, 35.0, group="ORD-2", priority=1),
              item_doc("G3-A", 60, 40, 30, 30, 5.0, group="ORD-3"), item_doc("G4-A", 90, 70, 60, 9, 15.0, group="ORD-4"),
              item_doc("LOOSE", 50, 50, 50, 10, 9.0), item_doc("TABLE", 120, 80, 75, 3, 30.0),
              item_doc("CHAIR", 45, 45, 90, 14, 6.0), item_doc("LAMP", 30, 30, 60, 5, 2.0),
              item_doc("SHADE", 40, 40, 30, 5, 1.0)]
    sets = [{"name": "Dining", "parts": [["TABLE", 1], ["CHAIR", 4]]}, {"name": "Light", "parts": [["LAMP", 1], ["SHADE", 1]]}]
    snug = truck_doc(260, 200, 200)
    for mode in ("max_orders", "balanced", "max_volume", "max_items"):
        add(f"whole orders {mode}", snug, groups, with_limit({"mode": mode, "keep_groups": True}))
        add(f"whole orders and sets {mode}", snug, groups, with_limit({"mode": mode, "keep_groups": True, "sets": sets}))
        add(f"sets only {mode}", truck_doc(200, 180, 180), groups, with_limit({"mode": mode, "sets": sets}))
        add(f"orders that may be split {mode}", snug, groups,
            with_limit({"mode": mode, "keep_groups": True, "split_groups": ["ORD-3", "ORD-4"], "sets": sets[:1]}))
    add("sets: one part missing", snug, [d for d in groups if d["item_id"] != "TABLE"],
        with_limit({"mode": "balanced", "sets": sets}))
    add("sets: a part on two lines", snug, groups + [item_doc("CHAIR", 45, 45, 90, 3, 6.0)],
        with_limit({"mode": "balanced", "sets": sets}))
    add("whole orders: nothing complete fits", truck_doc(150, 120, 120),
        [item_doc("G1", 100, 100, 100, 3, 5.0, group="A"), item_doc("G2", 100, 100, 100, 2, 5.0, group="B", priority=2)],
        with_limit({"mode": "max_orders", "keep_groups": True}))
    for c in C.fuzz_cases(70, 2):
        add("generated: " + c["name"], c["truck"], c["items"], with_limit(c["options"]))
    return cases


def run_optimize_case(c: dict) -> dict:
    truck = mk_truck(c["truck"])
    items = [mk_item(d) for d in c["items"]]
    try:
        return optimization_doc(O.optimize(truck, items, mk_opts(c["options"])))
    except ValueError as e:
        return error_doc(e)


# ----------------------------------------------------------------------------- errors of the input check
def special(v):
    return {"inf": float("inf"), "-inf": float("-inf"), "nan": float("nan")}.get(v, v) if isinstance(v, str) else v


def revive(d):
    """Numbers that JSON cannot carry come back from their names."""
    if isinstance(d, dict):
        return {k: (special(v) if k in NUMERIC else revive(v)) for k, v in d.items()}
    if isinstance(d, list):
        return [revive(x) for x in d]
    return d


NUMERIC = {"length", "width", "height", "max_weight", "weight", "x", "y", "z", "max_load"}


def input_error_cases() -> list[dict]:
    out = []
    box = item_doc("BOX", 60, 40, 40, 4, 5.0)

    def add(name, truck, items, options=None):
        case = {"name": name, "truck": truck, "items": items, "options": options or {}}
        try:
            O.optimize(mk_truck(revive(truck)), [mk_item(revive(d)) for d in items], mk_opts(case["options"]))
            raise AssertionError(name)
        except ValueError as e:
            case["expected"] = error_doc(e)
        out.append(case)

    for field in ("length", "width", "height"):
        for bad in (0.0, -5.0, "nan", "inf", "-inf"):
            add(f"trailer {field} {bad}", dict(truck_doc(600, 240, 240), **{field: bad}), [box])
            add(f"item {field} {bad}", truck_doc(600, 240, 240), [box, dict(box, item_id="BAD", **{field: bad})])
    for bad in (0.0, -1.0, "nan", "-inf"):
        add(f"payload {bad}", dict(truck_doc(600, 240, 240), max_weight=bad), [box])
    for bad in (-0.5, "nan", "-inf"):
        add(f"weight {bad}", truck_doc(600, 240, 240), [dict(box, weight=bad)])
    add("quantity -1", truck_doc(600, 240, 240), [box, box, dict(box, item_id="NEG", quantity=-1)])

    def structure(**more):
        return dict(obstacle_doc("Well", 100, 0, 0, 50, 30, 20, "wheel_well"), **more)

    for label, obstacles in (
        ("a measurement that is no number", [structure(x="nan")]),
        ("an infinite measurement", [structure(name="", height="inf")]),
        ("minus infinity", [structure(z="-inf")]),
        ("unknown kind", [structure(kind="ramp")]),
        ("unknown kind without a name", [structure(name="", kind="it's")]),
        ("no length", [structure(length=0.0)]),
        ("negative width", [structure(width=-3.0)]),
        ("no height", [structure(height=0.0)]),
        ("before the front wall", [structure(x=-1.0)]),
        ("left of the wall", [structure(y=-0.5)]),
        ("under the floor", [structure(z=-2.0)]),
        ("past the doors", [structure(x=580.0)]),
        ("through the right wall", [structure(y=220.0)]),
        ("through the roof", [structure(z=230.0)]),
        ("negative load", [structure(bears=True, max_load=-1.0)]),
        ("into each other", [structure(), structure(name="Second", x=120.0)]),
        ("into each other, no names", [structure(name=""), structure(name="", x=120.0, kind="beam")]),
        ("third into first", [structure(), structure(name="Far", x=400.0), structure(name="Third", y=20.0)]),
    ):
        add("structure: " + label, truck_doc(600, 240, 240, obstacles=obstacles), [box])
    add("unknown strategy", truck_doc(600, 240, 240), [box], {"strategies": ["quickest first"]})
    # structures that touch or stand apart are fine
    fine = truck_doc(600, 240, 240, obstacles=[structure(), structure(name="Next", x=150.0), structure(name="Up", z=20.0)])
    O.check_obstacles(mk_truck(fine))
    return out


# ----------------------------------------------------------------------------- compare, extend, assess, pack, rank
def more_reference() -> dict:
    data: dict = {}
    van = truck_doc(600, 240, 240, 9000)
    small = truck_doc(300, 200, 200, 2500)

    compare = []
    for name, truck, items, options, modes in (
        ("three objectives", small, mixed_freight(), {"mode": "balanced"}, ["max_volume", "min_length", "weight_balance"]),
        ("all objectives", small, mixed_freight(), {"mode": "max_volume"}, list(MODES)),
        ("repeated and unknown names", small, mixed_freight(), {"mode": "max_items"},
         ["max_items", "nonsense", "max_items", "fast_loading", ""]),
        ("no usable name", small, mixed_freight(), {"mode": "min_length"}, ["nonsense"]),
        ("no names", small, mixed_freight(), {"mode": "balanced", "max_alternatives": 2}, []),
        ("same plan for every objective", van, [item_doc("ONE", 100, 80, 60, 1, 30.0)], {"mode": "balanced"},
         ["max_volume", "max_items", "delivery_stop"]),
        ("lopsided", truck_doc(700, 230, 200, 6000), lopsided(), {"mode": "weight_balance"},
         ["weight_balance", "balanced", "max_volume", "fast_loading"]),
        ("orders", truck_doc(260, 200, 200), mixed_freight(), {"mode": "max_orders", "keep_groups": True},
         ["max_orders", "max_priority", "delivery_stop"]),
        ("nothing to load", van, [], {"mode": "balanced"}, ["max_volume", "balanced"]),
    ):
        opts = with_limit(options)
        got = O.compare(mk_truck(truck), [mk_item(d) for d in items], mk_opts(opts), modes)
        compare.append({"name": name, "truck": truck, "items": items, "options": opts, "modes": modes,
                        "expected": optimization_doc(got)})
    data["compare"] = compare

    # ---- adding freight to a load
    extend = []

    def add_extend(name, truck, items, options, standing_rows):
        opts = with_limit(options)
        case = {"name": name, "truck": truck, "items": items, "options": opts, "standing": standing_rows}
        engine_items = [mk_item(d) for d in items]
        try:
            got = checked(O.extend(mk_truck(truck), mk_placements(standing_rows, engine_items) if all(
                0 <= r[0] < len(items) for r in standing_rows) else bad_placements(standing_rows, engine_items),
                engine_items, mk_opts(opts)))
            case["expected"] = optimization_doc(got)
        except ValueError as e:
            case["expected"] = error_doc(e)
        extend.append(case)

    def bad_placements(rows, engine_items):
        from packing.models import Placement
        return [Placement(i + 1, engine_items[0], unit, x, y, z, l, w, h, line=line)
                for i, (line, unit, x, y, z, l, w, h) in enumerate(rows)]

    setups = [
        ("plain", truck_doc(500, 240, 240, 5000),
         [item_doc("BOX", 60, 40, 40, 60, 12.0), item_doc("CRATE", 120, 80, 90, 6, 180.0, rotation="upright", max_load=200.0),
          item_doc("EXTRA", 50, 50, 50, 0, 8.0)], {"mode": "max_volume"}),
        ("stops and rules", truck_doc(600, 240, 240, floor_load_limit=1500.0),
         [item_doc("A", 80, 60, 50, 20, 30.0, category="Food", stop=2), item_doc("B", 60, 40, 40, 30, 10.0, category="Chem", stop=1),
          item_doc("C", 100, 100, 60, 6, 90.0, max_stack=2, same_sku_stack=True)],
         {"mode": "delivery_stop", "segregation": [["Food", "Chem", "distance", 50.0]]}),
        ("no access rule", truck_doc(400, 220, 220), [item_doc("A", 70, 50, 40, 40, 11.0), item_doc("B", 45, 45, 45, 30, 0.0)],
         {"legacy": True}),
        ("orders and sets", truck_doc(320, 200, 200),
         [item_doc("G1", 80, 60, 50, 8, 20.0, group="ORD-1"), item_doc("G2", 60, 40, 40, 14, 6.0, group="ORD-2"),
          item_doc("TABLE", 120, 80, 75, 2, 30.0), item_doc("CHAIR", 45, 45, 90, 8, 6.0)],
         {"mode": "max_items", "keep_groups": True, "sets": [{"name": "Dining", "parts": [["TABLE", 1], ["CHAIR", 4]]}]}),
    ]
    for name, truck, items, options in setups:
        engine_items = [mk_item(d) for d in items]
        first = run_variant(mk_truck(truck), engine_items, mk_opts(options), mk_variant(variant_doc()))
        for share in (0.0, 0.35, 0.8):
            keep = first.placements[: int(len(first.placements) * share)]
            kept: dict[int, int] = {}
            for p in keep:
                kept[p.line] = kept.get(p.line, 0) + 1
            rest = [dict(d, quantity=max(0, d["quantity"] - kept.get(i, 0))) for i, d in enumerate(items)]
            if name == "plain":
                rest[2]["quantity"] = 7
            add_extend(f"{name} / {share}", truck, rest, options, rows_of(keep))
            if share == 0.35:
                add_extend(f"{name} / {share} / most items", truck, rest, dict(options, mode="max_items", max_alternatives=2),
                           rows_of(keep))
    plain_truck, plain_items = setups[0][1], setups[0][2]
    standing = [[0, 1, 0.0, 0.0, 0.0, 60.0, 40.0, 40.0], [0, 2, 0.0, 40.0, 0.0, 60.0, 40.0, 40.0]]
    add_extend("nothing more to add", plain_truck, [dict(d, quantity=0) for d in plain_items], {"mode": "balanced"}, standing)
    add_extend("nothing fits beside it", truck_doc(70, 90, 50, 5000), [dict(plain_items[0], quantity=3)] + plain_items[1:],
               {"mode": "balanced"}, standing)
    add_extend("standing freight with faults of its own", plain_truck, plain_items, {"mode": "balanced"},
               [[0, 1, 0.0, 0.0, 0.0, 60.0, 40.0, 40.0], [0, 2, 30.0, 20.0, 0.0, 60.0, 40.0, 40.0],
                [1, 1, 0.0, 100.0, 30.0, 120.0, 80.0, 90.0]])
    add_extend("a line that is not in the list", plain_truck, plain_items, {}, [[7, 1, 0.0, 0.0, 0.0, 60.0, 40.0, 40.0]])
    add_extend("a negative line", plain_truck, plain_items, {}, [[-1, 1, 0.0, 0.0, 0.0, 60.0, 40.0, 40.0]])
    add_extend("freight the engine cannot plan with", plain_truck, [dict(plain_items[0], height=0.0)], {}, [])
    data["extend"] = extend

    # ---- one pass that keeps orders and sets whole
    passes = []
    groups = [item_doc("G1-A", 80, 60, 50, 6, 20.0, group="ORD-1"), item_doc("G1-B", 40, 40, 40, 10, 6.0, group="ORD-1"),
              item_doc("G2-A", 100, 80, 60, 8, 35.0, group="ORD-2", priority=1),
              item_doc("G3-A", 60, 40, 30, 30, 5.0, group="ORD-3"), item_doc("LOOSE", 50, 50, 50, 10, 9.0),
              item_doc("TABLE", 120, 80, 75, 3, 30.0), item_doc("CHAIR", 45, 45, 90, 14, 6.0)]
    sets = [{"name": "Dining", "parts": [["TABLE", 1], ["CHAIR", 4]]}]
    snug = truck_doc(260, 200, 200)
    standing_rows = [[0, 1, 0.0, 0.0, 0.0, 80.0, 60.0, 50.0], [5, 1, 0.0, 60.0, 0.0, 120.0, 80.0, 75.0],
                     [6, 1, 80.0, 0.0, 0.0, 45.0, 45.0, 90.0]]
    for name, options, variant, standing in (
        ("no rule for orders", {}, variant_doc(), None),
        ("whole orders", {"keep_groups": True}, variant_doc(), None),
        ("whole orders, item by item", {"keep_groups": True}, variant_doc(fill="items"), None),
        ("whole orders, order by order", {"keep_groups": True, "mode": "max_orders"}, variant_doc(by_group=True), None),
        ("sets", {"sets": sets}, variant_doc(), None),
        ("sets and orders", {"sets": sets, "keep_groups": True, "split_groups": ["ORD-3"]}, variant_doc("tallest first"), None),
        ("around standing freight", {"sets": sets, "keep_groups": True}, variant_doc(), standing_rows),
        ("around standing freight, sets only", {"sets": sets}, variant_doc(fill="items"), standing_rows),
        ("around standing freight, orders only", {"keep_groups": True}, variant_doc(), standing_rows),
    ):
        for truck in (snug, truck_doc(180, 160, 180), truck_doc(600, 240, 240)):
            engine_items = [mk_item(d) for d in groups]
            st = mk_placements(standing, engine_items) if standing else None
            res = O.plan_pass(mk_truck(truck), engine_items, mk_opts(options), mk_variant(variant), standing=st)
            passes.append({"name": f"{name} / {truck['length']}", "truck": truck, "items": groups, "options": options,
                           "variant": variant, "standing": standing, "expected": result_doc(res)})
    data["plan_pass"] = passes

    # ---- the entry point of the first version
    packs = []
    for name, truck, items, strategies, options in (
        ("defaults", small, mixed_freight(), None, None),
        ("two orderings", small, mixed_freight(), ["tallest first", "heaviest first"], None),
        ("no orderings named", small, mixed_freight(), [], None),
        ("with options", small, mixed_freight(), None, with_limit({"mode": "min_length"})),
        ("options and an ordering", van, mixed_freight(), ["densest first"], with_limit({"legacy": True})),
        ("unknown ordering", small, mixed_freight(), ["x"], None),
    ):
        case = {"name": name, "truck": truck, "items": items, "strategies": strategies, "options": options}
        try:
            res = O.pack(mk_truck(truck), [mk_item(d) for d in items], strategies,
                         None if options is None else mk_opts(options))
            case["expected"] = result_doc(res)
            from packing import packer as PK
            again = PK.pack(mk_truck(truck), [mk_item(d) for d in items], strategies,
                            None if options is None else mk_opts(options))
            assert result_doc(again) == case["expected"]
        except ValueError as e:
            case["expected"] = error_doc(e)
        packs.append(case)
    data["pack"] = packs

    # ---- ranking finished plans for every objective
    ranks = []
    for name, truck, items, options in (
        ("mixed", small, mixed_freight(), {"mode": "balanced", "max_alternatives": 9}),
        ("lopsided", truck_doc(700, 230, 200, 6000), lopsided(), {"mode": "max_volume", "max_alternatives": 9}),
        ("stops", small, mixed_freight(), {"mode": "delivery_stop", "max_alternatives": 9, "enforce_access": False}),
        ("orders", truck_doc(260, 200, 200), mixed_freight(), {"mode": "max_orders", "max_alternatives": 9}),
        ("overflow", C.manifest_truck("pup_28"), C.manifest_items(C.MANIFESTS["overflow"]()), {"mode": "fast_loading", "max_alternatives": 9}),
    ):
        opts = with_limit(options)
        got = O.optimize(mk_truck(truck), [mk_item(d) for d in items], mk_opts(opts))
        alts = got.alternatives
        orders = {}
        for mode in list(MODES) + ["something else"]:
            for label, pool in (("as ranked", alts), ("reversed", alts[::-1])):
                ranked = O.rank(mode, pool)
                orders[f"{mode} / {label}"] = [next(i for i, r in enumerate(alts) if r is x) for x in ranked]
        ranks.append({"name": name, "truck": truck, "items": items, "options": opts, "count": len(alts), "expected": orders})
    assert O.rank("balanced", []) == []
    data["rank"] = ranks
    data["errors"] = input_error_cases()
    return data


# ----------------------------------------------------------------------------- the reports on many plans
HANDLING = [None, {"base_s": 20.0, "pallet_s": 90.0, "walk_m_s": 1.4, "staging_m": 15.0, "lift_s": 8.0,
                   "lift_above_cm": 120.0, "heavy_kg": 12.0, "heavy_factor": 2.5, "loaders": 3},
            {"base_s": 35.0, "pallet_s": 75.0, "walk_m_s": 0.0, "staging_m": 8.0, "lift_s": 12.0,
             "lift_above_cm": 0.0, "heavy_kg": 0.0, "heavy_factor": 1.6, "loaders": 0},
            {"base_s": 12.5, "pallet_s": 0.5, "walk_m_s": 0.3, "staging_m": 0.0, "lift_s": 100000.0,
             "lift_above_cm": 60.0, "heavy_kg": 1e-3, "heavy_factor": 1234567.0, "loaders": 12}]


def reports_of(case: dict) -> dict:
    """The three reports, the loading time, the free space and the whole assessment of an arrangement."""
    truck = mk_truck(case["truck"])
    items = [mk_item(d) for d in case["items"]]
    opts = mk_opts(case["options"])
    out = {}
    try:
        fresh = mk_placements(case["placements"], items)
        out["weight_sha1"] = digest(clean(A.weight_report(truck, fresh, opts)))    # in full under assess
        out["unloading"] = A.unloading_report(fresh, opts)
        out["free_space"] = O.free_space(truck, fresh)
        res = PackResult(truck, fresh, mode=opts.mode)
        res.total_units = len(fresh) + 3
        res.total_volume = res.used_volume * 1.25
        timing, measured = A.loading_time(res, opts), A.measure(res, opts)
        if len(fresh) <= REPORTS_IN_FULL:
            out["loading_time"], out["measure"] = timing, measured
        out["loading_time_sha1"], out["measure_sha1"] = digest(clean(timing)), digest(clean(measured))
        out["stability"] = A.stability_report(truck, fresh, opts)
        out["flags"] = digest([list(p.flags) for p in fresh])
        unplaced = [Unplaced(line, items[line], count, reason) for line, count, reason in case["unplaced"]]
        res = O.assess(truck, mk_placements(case["placements"], items), opts, unplaced=unplaced, strategy=case["strategy"])
        out["assess"] = result_doc(res, 0)
    except IndexError as e:
        out = error_doc(e)
    return clean(out)


def analysis_cases() -> list[dict]:
    out = []
    rng = random.Random(4711)
    sources = [c for c in C.rule_cases() if " / largest volume first, gap by gap" in c["name"]]
    sources += C.fuzz_cases(60, 3)

    def add(name, truck, items, options, rows, unplaced=(), strategy=""):
        out.append({"name": name, "truck": truck, "items": items, "options": options, "placements": rows,
                    "unplaced": [list(u) for u in unplaced], "strategy": strategy})

    for n, c in enumerate(sources):
        truck = mk_truck(c["truck"])
        items = [mk_item(d) for d in c["items"]]
        res = run_variant(truck, items, mk_opts(c["options"]), mk_variant(c["variant"]), slab=c.get("slab"))
        rows = rows_of(res.placements)
        if not rows or len(rows) > 260:
            continue
        base = c["name"].split(" / ")[0]
        options = dict(c["options"])
        if n % 3 == 0:
            options.update({"tip_free_ratio": rng.choice([0.6, 1.0, 1.5]), "tip_lean_ratio": rng.choice([1.5, 2.5])})
        if n % 4 == 0:
            options["cog_target"] = rng.choice([0.3, 0.45, 0.65])
        if HANDLING[n % 4] is not None:
            options["handling"] = HANDLING[n % 4]
        t = dict(c["truck"])
        if n % 3 == 1:
            L = t["length"]
            t.update({"front_support_x": round(L * rng.choice([0.05, 0.3]), 1), "rear_support_x": round(L * rng.choice([0.6, 0.9]), 1),
                      "max_front_load": rng.choice([None, 150.0, 5000.0]), "max_rear_load": rng.choice([None, 200.0, 8000.0])})
        if n % 5 == 2:
            weight = sum(items[r[0]].weight for r in rows)
            t["max_weight"] = round(max(1.0, weight) * rng.choice([1.0, 1.04, 2.0, 5.0, 9.0]), 1)
        unplaced = [(u.line, u.count, u.reason) for u in res.unplaced_detail]
        add(f"{base}: as planned", t, c["items"], options, rows, unplaced, res.strategy)
        W = truck.width
        if n % 2 == 0:
            add(f"{base}: mirrored", t, c["items"], options,
                [[r[0], r[1], r[2], W - (r[3] + r[6]), r[4], r[5], r[6], r[7]] for r in rows])
        else:
            shuffled = list(rows)
            rng.shuffle(shuffled)
            add(f"{base}: shuffled", t, c["items"], options, shuffled, unplaced[:1])
        broken = [list(r) for r in rows]
        for r in broken:
            k = rng.random()
            if k < 0.08:
                r[2] += rng.choice([-25.0, 10.0, 40.0])
            elif k < 0.14:
                r[3] += rng.choice([-15.0, 12.5])
            elif k < 0.20:
                r[4] += rng.choice([5.0, 30.0, -4.0])
            elif k < 0.26:
                r[5], r[6], r[7] = r[7], r[5], r[6]
        add(f"{base}: disturbed", t, c["items"], options, [r for r in broken if rng.random() > 0.12])

    # ---- arrangements made to set off each warning
    heavy = [item_doc("IRON", 100, 100, 50, 30, 900.0, rotation="fixed"), item_doc("TIN", 100, 100, 50, 30, 20.0, rotation="fixed"),
             item_doc("TOWER", 40, 40, 200, 8, 60.0, rotation="fixed", stop=1), item_doc("AIR", 50, 50, 50, 10, 0.0, stop=2),
             item_doc("PALLET", 120, 100, 100, 4, 300.0, freight_type="pallet", stop=3),
             item_doc("CRATE", 100, 80, 80, 4, 26.0, freight_type="crate")]

    def at(line, unit, x, y, z, l, w, h):
        return [line, unit, float(x), float(y), float(z), float(l), float(w), float(h)]

    left_side = [at(0, k + 1, 100 * k, 0, 0, 100, 100, 50) for k in range(5)]
    both = left_side + [at(1, k + 1, 100 * k, 140, 0, 100, 100, 50) for k in range(5)]
    nose = [at(0, 1, 0, 0, 0, 100, 100, 50), at(0, 2, 0, 100, 0, 100, 100, 50)]
    tail = [at(0, 1, 500, 0, 0, 100, 100, 50), at(0, 2, 500, 100, 0, 100, 100, 50)]
    stacked = [at(1, 1, 250, 70, 0, 100, 100, 50), at(0, 1, 250, 70, 50, 100, 100, 50), at(0, 2, 250, 70, 100, 100, 100, 50),
               at(0, 3, 250, 70, 150, 100, 100, 50)]
    towers = [at(2, 1, 0, 0, 0, 40, 40, 200), at(2, 2, 100, 100, 0, 40, 40, 200), at(2, 3, 40, 0, 0, 40, 40, 200),
              at(2, 4, 560, 200, 0, 40, 40, 200), at(2, 5, 300, 0, 0, 40, 40, 200), at(3, 1, 300, 40, 0, 50, 50, 50),
              at(3, 2, 300, 40, 50, 50, 50, 50), at(3, 3, 300, 40, 100, 50, 50, 50), at(3, 4, 300, 40, 150, 50, 50, 50),
              at(2, 6, 310, 45, 200, 40, 40, 20)]
    handled = [at(4, 1, 0, 0, 0, 120, 100, 100), at(5, 1, 120, 0, 0, 100, 80, 80), at(0, 1, 220, 0, 0, 100, 100, 50),
               at(1, 1, 220, 0, 50, 100, 100, 50), at(1, 2, 220, 0, 100, 100, 100, 50), at(1, 3, 220, 0, 150, 100, 100, 50),
               at(3, 1, 320, 0, 0, 50, 50, 50), at(5, 2, 120, 0, 80, 100, 80, 80), at(5, 3, 700, 0, 0, 100, 80, 80)]
    for name, rows in (("left side only", left_side), ("both sides", both), ("at the nose", nose), ("at the doors", tail),
                       ("stacked high", stacked), ("towers", towers), ("handling", handled), ("nothing", []),
                       ("weightless only", [at(3, 1, 0, 0, 0, 50, 50, 50), at(3, 2, 50, 0, 0, 50, 50, 50)])):
        for label, truck in (
            ("no limit", truck_doc(600, 240, 240)),
            ("light share", truck_doc(600, 240, 240, 40000)),
            ("medium share", truck_doc(600, 240, 240, 12000)),
            ("heavy share", truck_doc(600, 240, 240, 4600)),
            ("supports", truck_doc(600, 240, 240, 4600, front_support_x=50.0, rear_support_x=450.0, max_front_load=1500.0,
                                   max_rear_load=2500.0, floor_load_limit=800.0)),
            ("supports behind the load", truck_doc(600, 240, 240, 9000, front_support_x=560.0, rear_support_x=590.0)),
            ("supports before the load", truck_doc(600, 240, 240, 9000, front_support_x=0.0, rear_support_x=20.0,
                                                   max_front_load=0.0, max_rear_load=0.0)),
            ("supports the wrong way round", truck_doc(600, 240, 240, 9000, front_support_x=400.0, rear_support_x=400.0)),
            ("one support", truck_doc(600, 240, 240, 9000, front_support_x=100.0)),
        ):
            for options in ({}, {"cog_target": 0.2, "tip_free_ratio": 1.0, "tip_lean_ratio": 6.0, "handling": HANDLING[1]},
                            {"mode": "delivery_stop", "cog_target": 0.9, "handling": HANDLING[3]},
                            {"mode": "delivery_stop", "enforce_access": False, "enforce_stop_order": True}):
                add(f"made up: {name} / {label} / {options and sorted(options)}", truck, heavy, options, rows,
                    [(3, 2, "space"), (0, 1, "payload")] if name == "towers" else ())
    # a unit beyond the trailer's length (further than the report's index reaches) and one before the front wall
    add("far beyond the doors", truck_doc(600, 240, 240), heavy, {}, [at(0, 1, 0, 0, 0, 100, 100, 50), at(0, 2, 1400, 0, 0, 100, 100, 50)])
    add("just beyond the doors", truck_doc(600, 240, 240), heavy, {}, [at(0, 1, 0, 0, 0, 100, 100, 50), at(0, 2, 650, 0, 0, 100, 100, 50)])
    add("before the front wall", truck_doc(600, 240, 240), heavy, {}, [at(0, 1, -150, 0, 0, 100, 100, 50), at(0, 2, 0, 0, 0, 100, 100, 50),
                                                                         at(1, 1, -40, 100, 0, 100, 100, 50)])
    add("far before the front wall", truck_doc(600, 240, 240), heavy, {}, [at(0, 1, -5000, 0, 0, 100, 100, 50)])
    return out


def analysis_reference() -> dict:
    cases = analysis_cases()
    freight: list = []          # every freight list once; a case names its list by position
    for c in cases:
        c["expected"] = reports_of(c)
        if c["items"] not in freight:
            freight.append(c["items"])
        c["items"] = freight.index(c["items"])
    limits = [None, 0.0, 1000.0, 20000.0, 4000.0]
    totals = [0.0, 149.9, 150.0, 399.99, 400.0, 999.9, 1000.0, 2999.0, 3000.0, 3999.99, 4000.0, 7999.0, 8000.0, 1e6]
    weights = [None, {}, {"total_weight": 0.0, "cog_x_share": 0.5}, {"total_weight": 10.0, "cog_x_share": None}]
    rng = random.Random(8)
    for _ in range(60):
        weights.append({"total_weight": rng.choice([1.0, 500.0]), "cog_x_share": round(rng.random(), 4),
                        "cog_target_share": rng.choice([0.5, 0.4, 0.62]), "lateral_imbalance": round(rng.random() * 0.5, 4)})
    return {
        "freight": freight,
        "cases": cases,
        "weight_class": [[t, lim, A.weight_class(t, lim)] for t in totals for lim in limits],
        "balance_score": [[w, A.balance_score(w)] for w in weights],
        "score_weights": A.SCORE_WEIGHTS,
        "constants": [A.LATERAL_WARN, A.LATERAL_DANGER, A.LONGITUDINAL_WARN, A.LONGITUDINAL_DANGER, A.HIGH_COG_SHARE,
                      A.LIGHT_SHARE, A.MEDIUM_SHARE, A.LIGHT_KG, A.MEDIUM_KG],
    }


# ----------------------------------------------------------------------------- handling units
def packaging_doc(name, kind, length, width, height, inner=None, tare=0.0, max_height=None, max_gross=None, overhang=0.0,
                  pattern="auto") -> dict:
    return {"name": name, "kind": kind, "length": float(length), "width": float(width), "height": float(height),
            "inner": None if inner is None else [float(x) for x in inner], "tare": float(tare),
            "max_height": None if max_height is None else float(max_height),
            "max_gross": None if max_gross is None else float(max_gross), "overhang": float(overhang), "pattern": pattern}


def mk_packaging(d: dict) -> PAL.Packaging:
    kw = dict(d)
    if kw["inner"] is not None:
        kw["inner"] = tuple(kw["inner"])
    return PAL.Packaging(**kw)


def unit_doc(u) -> dict:
    rows = clean([prow(p) for p in u.placements])
    d = {"counts": [[k, v] for k, v in u.counts.items()], "length": float(u.length), "width": float(u.width),
         "height": float(u.height), "weight": float(u.weight), "pattern": u.pattern, "layers": u.layers,
         "copies": u.copies, "notes": list(u.notes), "metrics": u.metrics, "placements_sha1": digest(rows),
         "result": result_doc(u.result, 0)}
    if len(rows) <= ROWS_IN_FULL:
        d["placements"] = rows
    return clean(d)


def build_doc(b) -> dict:
    return {"truck": truck_to_doc(b.truck), "units": [unit_doc(u) for u in b.units], "left": [list(x) for x in b.left]}


def pallets_reference() -> dict:
    data: dict = {}
    eur = packaging_doc("EUR", "pallet", 120, 80, 14.4, tare=25.0, max_height=180.0, max_gross=1000.0)
    us = packaging_doc("GMA", "pallet", 121.92, 101.6, 15.0, tare=22.0, max_height=150.0)
    packagings = {
        "EUR": eur,
        "EUR column": dict(eur, pattern="column"),
        "EUR interlock": dict(eur, pattern="interlock"),
        "EUR overhang": dict(eur, overhang=2.5),
        "EUR big overhang, interlock": dict(eur, overhang=10.0, pattern="interlock", max_gross=None),
        "EUR underhang": dict(eur, overhang=-5.0),
        "EUR low": dict(eur, max_height=60.0, max_gross=300.0),
        "EUR light": dict(eur, max_gross=80.0),
        "GMA": us,
        "GMA overhang": dict(us, overhang=1.27, max_gross=900.0),
        "sheet": packaging_doc("Slip sheet", "pallet", 100, 100, 0.0, max_height=120.0),
        "sheet overhang": packaging_doc("Slip sheet", "pallet", 100, 100, 0.0, max_height=120.0, overhang=5.0),
        "sheet underhang": packaging_doc("Slip sheet", "pallet", 100, 100, 0.0, max_height=120.0, overhang=-10.0, tare=1.0,
                                         max_gross=500.0),
        "crate": packaging_doc("Crate", "crate", 124, 84, 100, inner=(120, 80, 85), tare=40.0, max_gross=600.0),
        "crate interlock": packaging_doc("Crate", "crate", 124, 84, 100, inner=(120, 80, 85), tare=40.0, pattern="interlock"),
        "carton": packaging_doc("Master carton", "carton", 61, 41, 41, inner=(60, 40, 40), tare=0.8, max_gross=25.0),
        "carton no limit": packaging_doc("Master carton", "carton", 60.5, 40.5, 30.5, inner=(60.0, 40.0, 30.0)),
    }
    mixes = {
        "interlocking cartons": [item_doc("C", 40, 30, 25, 96, 6.0)],
        "full layers": [item_doc("C", 60, 40, 30, 60, 11.0)],
        "many small": [item_doc("C", 30, 20, 15, 700, 1.2)],
        "cubes": [item_doc("C", 40, 40, 40, 30, 9.0)],
        "odd size": [item_doc("C", 33.3, 27.5, 19.05, 150, 2.75)],
        "heavy": [item_doc("C", 40, 30, 25, 60, 45.0)],
        "weights unknown": [item_doc("C", 40, 30, 25, 130)],
        "nothing on top": [item_doc("C", 40, 30, 25, 40, 6.0, stackable=False)],
        "fragile": [item_doc("C", 50, 40, 30, 30, 6.0, fragile=True)],
        "two high": [item_doc("C", 40, 30, 25, 50, 6.0, max_stack=2)],
        "stack count zero": [item_doc("C", 40, 30, 25, 20, 6.0, max_stack=0)],
        "upright": [item_doc("C", 50, 30, 45, 40, 7.0, rotation="upright")],
        "fixed": [item_doc("C", 50, 30, 45, 40, 7.0, rotation="fixed")],
        "limited load": [item_doc("C", 40, 30, 25, 96, 6.0, max_load=14.0)],
        "full support wanted": [item_doc("C", 45, 35, 20, 90, 4.0, min_support=1.0)],
        "tall and thin": [item_doc("C", 20, 20, 80, 40, 5.0, rotation="upright")],
        "long": [item_doc("C", 118, 12, 12, 60, 3.0, freight_type="long")],
        "too big": [item_doc("C", 200, 150, 90, 3, 6.0, rotation="fixed")],
        "too tall": [item_doc("C", 40, 30, 190, 3, 6.0, rotation="fixed")],
        "too heavy": [item_doc("C", 40, 30, 25, 5, 2000.0)],
        "none": [item_doc("C", 40, 30, 25, 0, 6.0)],
        "no lines": [],
        "several lines": [item_doc("A", 40, 30, 25, 70, 6.0), item_doc("B", 60, 40, 30, 20, 11.0),
                          item_doc("BIG", 200, 150, 90, 2, 6.0, rotation="fixed"), item_doc("D", 30, 20, 15, 45, 1.2),
                          item_doc("NONE", 30, 20, 15, 0, 1.2), item_doc("LEAD", 30, 30, 30, 4, 2000.0)],
        "kept apart": [item_doc("FOOD", 40, 30, 25, 30, 6.0, category="Food"), item_doc("CHEM", 40, 30, 25, 20, 7.0, category="Chem"),
                       item_doc("PLAIN", 30, 30, 20, 20, 3.0)],
        "mixed sizes": [item_doc("A", 40, 30, 25, 24, 6.0), item_doc("B", 60, 40, 30, 10, 11.0, max_stack=2),
                        item_doc("D", 30, 20, 15, 30, 1.2, fragile=True), item_doc("E", 80, 60, 20, 4, 15.0, stackable=False),
                        item_doc("F", 55.5, 35.5, 22.2, 9, 0.0)],
    }
    rules = {"segregation": [["Food", "Chem", "distance", 100.0]], "mode": "delivery_stop", "keep_groups": True,
             "zones": {"nose": [0.0, 10.0]}, "category_zones": {"Food": "nose"}, "equipment_rules": {"Food": ["reefer"]},
             "min_support": 0.9, "strategies": ["tallest first"], "max_alternatives": 4,
             "sets": [{"name": "Kit", "parts": [["FOOD", 1], ["CHEM", 1]]}], "split_groups": ["X"], "reach_limit": 10.0}
    builds = []

    def add(pname, mname, mixed, options=None):
        case = {"name": f"{pname} / {mname} / {'mixed' if mixed else 'one product'}{' / rules' if options else ''}",
                "packaging": packagings[pname], "items": mixes[mname], "mixed": mixed, "options": options}
        got = PAL.build(mk_packaging(case["packaging"]), [mk_item(d) for d in case["items"]], mixed=mixed,
                        options=None if options is None else mk_opts(options), time_limit=TIME_LIMIT)
        case["expected"] = build_doc(got)
        builds.append(case)

    for pname in packagings:
        for mname in mixes:
            single_only = mname in ("many small",)
            everywhere = pname in ("EUR", "GMA overhang", "crate", "carton", "sheet underhang")
            if everywhere or mname in ("interlocking cartons", "odd size", "several lines", "heavy", "weights unknown"):
                add(pname, mname, False)
            if not single_only and (pname in ("EUR", "crate", "sheet overhang", "EUR underhang") or mname in ("mixed sizes", "kept apart")):
                add(pname, mname, True)
    add("EUR", "kept apart", True, rules)
    add("EUR", "kept apart", False, rules)
    add("crate", "kept apart", True, {"segregation": [["Food", "Chem", "trailer", 0.0], ["Chem", "", "distance", 5.0]]})
    add("EUR", "mixed sizes", True, {"min_support": 1.0, "weight_guard_ratio": 1.0})
    add("EUR", "interlocking cartons", False, {"min_support": 1.0, "require_centered_support": False})
    add("EUR", "interlocking cartons", False, {"min_support": 0.5, "weight_guard_ratio": None})
    # more units than may be built in one go
    packagings["tray"] = packaging_doc("Tray", "carton", 21, 21, 11, inner=(20, 20, 10))
    mixes["thousands"] = [item_doc("C", 20, 10, 10, 4001, 0.5, rotation="fixed"), item_doc("NEXT", 20, 10, 10, 5, 0.5)]
    add("tray", "thousands", False)
    data["build"] = builds

    spaces = []
    for pname, p in packagings.items():
        truck, region = PAL.space(mk_packaging(p))
        spaces.append({"name": pname, "packaging": p, "expected": {"truck": truck_to_doc(truck), "region": list(map(float, region))}})
    data["space"] = spaces

    errors = []
    for label, p in (
        ("kind", dict(eur, kind="drum")), ("pattern", dict(eur, pattern="spiral")), ("no length", dict(eur, length=0.0)),
        ("negative width", dict(eur, width=-1.0)), ("negative height", dict(eur, height=-0.1)),
        ("negative tare", dict(eur, tare=-1.0)), ("gross is the tare", dict(eur, max_gross=25.0)),
        ("gross under the tare", dict(eur, max_gross=3.0)), ("no maximum height", dict(eur, max_height=None)),
        ("maximum height is the deck", dict(eur, max_height=14.4)), ("underhang too deep", dict(eur, overhang=-40.0)),
        ("underhang just fits", dict(eur, overhang=-39.9999999)), ("crate without an inside", packaging_doc("X", "crate", 100, 80, 60)),
        ("inside with a zero", packaging_doc("X", "crate", 100, 80, 60, inner=(90, 0, 50))),
        ("inside longer", packaging_doc("X", "carton", 100, 80, 60, inner=(100.1, 70, 50))),
        ("inside wider", packaging_doc("X", "carton", 100, 80, 60, inner=(90, 80.5, 50))),
        ("inside higher", packaging_doc("X", "carton", 100, 80, 60, inner=(90, 70, 61))),
        ("kind and pattern", dict(eur, kind="", pattern="")),
    ):
        try:
            PAL.check_packaging(mk_packaging(p))
            raise AssertionError(label)
        except ValueError as e:
            errors.append({"name": label, "packaging": p, "expected": error_doc(e)})
    data["errors"] = errors

    data["unit_options"] = []
    for options, limit in ((None, 2.0), ({}, 0.5), (rules, 7.0), ({"legacy": True}, 2.0),
                           ({"mode": "max_items", "handling": HANDLING[1], "stack_matrix": [["A", "B", False]],
                             "tip_free_ratio": 1.0, "cog_target": 0.3, "walk_width": 10.0}, 600.0)):
        got = PAL.unit_options(None if options is None else mk_opts(options), limit)
        data["unit_options"].append({"options": options, "time_limit": limit, "expected": options_to_doc(got)})
    data["constants"] = {"kinds": list(PAL.KINDS), "patterns": list(PAL.PATTERNS), "eps": PAL.EPS, "max_units": PAL.MAX_UNITS}
    return data


# ----------------------------------------------------------------------------- CSV
V1_HEADER = "id,name,length,width,height,quantity,rotatable\n"


def read_outcome(text: str) -> dict:
    try:
        return {"items": [item_to_doc(it) for it in CSV.read_items_text(text)]}
    except CSV.CsvError as e:
        return {"csv_error": {"message": str(e), "errors": e.errors}}
    except csv.Error as e:
        return {"format_error": str(e)}


def csv_texts() -> list[tuple[str, str]]:
    T = []

    def add(name, text):
        T.append((name, text))

    add("first version format", V1_HEADER + "A,Box,60,40,40,10,1\nB,Crate,120,80,90,2,0\nC,Tube,300,12,12,4,yes\n")
    add("every column", "sku,product,len,w,h,kg,qty,rotate,stack,prio,orientation,type,fragile,max stack,max load,stop,dest\n"
        "A,Box,60,40,40,12.5,10,yes,no,2,upright,pallet,x,3,150,2,Columbus\n"
        "B,Roll,80,80,200,30,1,n,y,-1,FIXED,roll,,,,,\n"
        "C,Thing,10,10,10,,,,,,,BOX,,,,,\n")
    for key, aliases in CSV.ALIASES.items():
        for alias in aliases:
            cols = {"length": "length", "width": "width", "height": "height"}
            cols[key] = alias
            sample = {"item_id": "X-1", "name": "Named", "length": "61", "width": "42", "height": "23", "weight": "7.5",
                      "quantity": "3", "rotatable": "no", "stackable": "no", "priority": "4", "rotation": "fixed",
                      "freight_type": "crate", "fragile": "yes", "max_stack": "2", "max_load": "55.5", "stop": "3",
                      "destination": "Dock 4"}
            names = list(cols)
            add(f"alias {key} = {alias}", ",".join(cols[k] for k in names) + "\n" + ",".join(sample[k] for k in names) + "\n")
            add(f"alias {key} = {alias} in capitals with spaces",
                ",".join(f"  {cols[k].upper()} " for k in names) + "\n" + ",".join(sample[k] for k in names) + "\n")
    add("two aliases of one column", "sku,id,length,width,height\nS,I,1,2,3\n")
    add("the same column twice", "id,length,width,height,length\nA,1,2,3,9\nB,4,5,6\n")
    add("semicolons", "id;name;length;width;height;weight\nA;Box, large;60;40;40;12,5\nB;Other;1 234,5;40;40;1.234,5\n")
    add("tabs", "id\tname\tlength\twidth\theight\nA\tBox\t60\t40\t40\nB\tC D\t1\t2\t3\n")
    add("quoted fields", 'id,name,length,width,height\n"A","Box, large",60,40,40\n"B","Say ""hi""",1,2,3\n')
    add("quoted with a line break", 'id,name,length,width,height\n"A","two\nlines",60,40,40\n"B","x",1,2,3\n')
    add("single quotes", "id,name,length,width,height\n'A','Box, large',60,40,40\n'B','it''s',1,2,3\n")
    add("quotes and spaces after commas", 'id, name, length, width, height\n"A", "Box, large", 60, 40, 40\n"B", "x", 1, 2, 3\n')
    add("spaces after commas, no quotes", "id, name, length, width, height\nA, Box, 60, 40, 40\nB, x, 1, 2, 3\n")
    add("quoted semicolons", 'id;name;length;width;height\n"A";"Box; large";60;40;40\n"B";"x";1;2;3\n')
    add("a quote that never closes", 'id,name,length,width,height\nA,"open,60,40,40\nB,x,1,2,3\n')
    add("a quote in the middle", 'id,name,length,width,height\nA,12" pipe,60,40,40\nB,x"y"z,1,2,3\n')
    add("text after a closing quote", 'id,name,length,width,height\nA,"Box"x,60,40,40\n')
    add("windows line ends", V1_HEADER.replace("\n", "\r\n") + "A,Box,60,40,40,10,1\r\nB,Crate,120,80,90,2,0\r\n")
    add("old mac line ends", "id,length,width,height\rA,60,40,40\rB,1,2,3\r")
    add("a carriage return in a row", "id,length,width,height\nA,60\r,40,40\n")
    add("carriage return at the end only", "id,length,width,height\nA,60,40,40\r")
    add("byte order mark", "\ufeffid,name,length,width,height\nA,Box,60,40,40\n")
    add("byte order mark before a needed column", "\ufefflength,width,height\n60,40,40\n")
    add("no line end at the end", "id,length,width,height\nA,60,40,40")
    add("blank lines", "\nid,length,width,height\n\nA,60,40,40\n\n\nB,1,2,3\n\n")
    add("blank first line then header", "\n\nid,length,width,height\nA,60,40,40\n")
    add("rows of nothing", "id,length,width,height\n,,,\nA,60,40,40\n , ,  ,\nB,x,2,3\n")
    add("short rows", "id,name,length,width,height,quantity\nA,Box,60,40\nB\nC,Third,1,2,3\n")
    add("long rows", "id,length,width,height\nA,60,40,40,extra,more\nB,1,2,3,\n")
    add("only a header", "id,length,width,height\n")
    add("nothing", "")
    add("white space only", "  \n \n")
    add("one column", "length\n60\n40\n")
    add("one quoted column", '"length"\n"60"\n"40"\n')
    add("no length", "id,name,width,height\nA,Box,40,40\n")
    add("no sizes at all", "id,name,quantity\nA,Box,4\n")
    add("no width and no height", "length;other\n5;6\n")
    add("unnamed columns", "id,,length,width,height,\nA,x,60,40,40,y\n")
    add("header in another language", "código,länge,breite,höhe\nA,1,2,3\n")
    add("names that need escaping", "it's,say \"hi\",both ' and \",back\\slash,tab\there,\x1fctl,caf\u00e9,nb\u00a0sp,wide\u3000space,zero\u200bwidth,\U0001f600\nA,1,2,3,4,5,6,7,8,9,10\n")
    add("numbers", "id,length,width,height,weight\n"
        "A,\"1,5\",2.5,1e2,\"1 234,5\"\nB,\"1.234,5\",\"1,234.5\",+7,.5\nC,5.,1_000,0010,\"12\u00a0345,6\"\nD,\uff11\uff12,\u0663,4,1E1\n")
    add("bad numbers", "id,length,width,height,weight\nA,abc,,0,-1\nB,-5,nan,inf,1e999\nC,1__0,_1,1_,0x10\nD,1e,e5,--1,1.2.3\n"
        "E,1d,1f,Infinity,-0\nF,\"1,2,3\",1 e5,\"1.5.\",\" 7 \"\nG,1\u00b2,\u00bd,\u2167,1\t2\n")
    add("quantities", "id,length,width,height,quantity\nA,1,2,3,2.5\nB,1,2,3,-1\nC,1,2,3,x\nD,1,2,3,0\nE,1,2,3,4.0\nF,1,2,3,\"1,0\"\nG,1,2,3,1e3\nH,1,2,3,\n")
    words = sorted(CSV.TRUE_WORDS | CSV.FALSE_WORDS) + ["YES", " No ", "maybe", "2", "TRUE", "Off", "ja"]
    add("flags", "id,length,width,height,rotatable,stackable,fragile\n" + "".join(
        f"R{n},1,2,3,{w},{words[(n * 7 + 3) % len(words)]},{words[(n * 5 + 1) % len(words)]}\n" for n, w in enumerate(words)))
    add("priorities", "id,length,width,height,priority\nA,1,2,3,5\nB,1,2,3,-2\nC,1,2,3,1.5\nD,1,2,3,high\nE,1,2,3,\n")
    add("freight types", "id,length,width,height,type\nA,1,2,3,box\nB,160,50,50,BOX\nC,150,50,50,\nD,149.9,10,10,\nE,450,150,1,box\n"
        "F,1,2,3,roll\nG,1,2,3,Pallet\nH,1,2,3,barrel\nI,1,2,3,LONG\nJ,1,2,3,irregular\nK,200,10,10,carton\n")
    add("rotations", "id,length,width,height,rotation\nA,1,2,3,any\nB,1,2,3,Upright\nC,1,2,3,FIXED\nD,1,2,3,sideways\nE,1,2,3,\n")
    add("stack limits and stops", "id,length,width,height,max_stack,max_load,stop\nA,1,2,3,2,50,1\nB,1,2,3,0,-1,0\nC,1,2,3,2.5,x,1.5\n"
        "D,1,2,3,x,0,-3\nE,1,2,3,1,\"12,5\",7.0\nF,1,2,3,,,\n")
    add("defaults for missing ids and names", "name,length,width,height\n,1,2,3\nNamed,1,2,3\n\n,4,5,6\n")
    add("everything wrong in one row", "id,name,length,width,height,weight,quantity,rotatable,stackable,priority,rotation,type,fragile,max_stack,max_load,stop\n"
        "A,B,x,-1,,-2,1.5,q,w,z,r,t,e,0,-5,0\nB,C,1,2,3,4,5,1,1,1,any,crate,0,1,0,1\n,,a,b,c,,,,,,,,,,,\n")
    add("one problem", "id,length,width,height\nA,x,2,3\n")
    add("a field name of spaces", "id, ,length,width,height\nA,b,1,2,3\n")
    add("mixed separators", "id;name,length;width;height\nA;B,1;2;3\n")
    add("comma text with semicolon numbers", "id,name,length,width,height\nA,a;b;c;d,1,2,3\nB,e;f;g;h,4,5,6\n")
    add("pipe separated", "id|length|width|height\nA|1|2|3\n")
    add("colon separated", "id:length:width:height\nA:1:2:3\n")
    add("space separated", "id length width height\nA 1 2 3\n")
    add("uneven rows", "id,length,width,height\nA,1,2,3\nB,1,2\nC,1,2,3,4\nD,1,2,3\nE;1;2;3\n")
    add("many rows", "id,length,width,height,quantity\n" + "".join(f"R{n},{n % 90 + 1},{n % 40 + 1.5},{n % 7 + 1},{n % 5}\n" for n in range(400)))
    add("separator changes after the sample", "id,length,width,height\n" + "A,1,2,3\n" * 500 + "B;1;2;3\n")
    add("long first field", "id,length,width,height\n" + "x" * 5000 + ",1,2,3\n")
    add("unicode", "id,name,length,width,height,destination\n\u00c4-1,Gro\u00dfe Kiste \u2014 \u6728\u7bb1,60,40,40,K\u00f6ln\n\U0001f4e6,box \U0001f600,1,2,3,\u6771\u4eac\n")
    add("quoted numbers with spaces", 'id,length,width,height\n"A"," 60 ","40 "," 40"\n')
    add("tabs and quotes", 'id\tname\tlength\twidth\theight\n"A"\t"B\tC"\t1\t2\t3\n')
    add("header quoted only", '"id","length","width","height"\nA,1,2,3\n')
    add("empty quoted fields", 'id,name,length,width,height\n"","",1,2,3\n"A","",4,5,6\n')
    add("double quote inside single quoted format", "id,name,length,width,height\n'A','x''y',1,2,3\n'B','z',4,5,6\n")
    return T


def random_csv_texts(count: int) -> list[tuple[str, str]]:
    out = []
    headers = [["id", "name", "length", "width", "height", "qty", "weight"], ["sku", "l", "w", "h"],
               ["length", "width", "height", "type", "stop", "fragile"], ["id", "name", "len", "width", "h", "rotation", "max stack"],
               ["ID", "Length (cm)", "Width (cm)", "Height (cm)", "KG"], ["x", "y", "z"]]
    words = ["Box", "A", "B-2", "big box", "60", "40", "12.5", "1,5", "x", "", " ", "yes", "no", "3", "0", "-1", "pallet",
             "upright", "it's", 'say "hi"', "a;b", "a,b", "a\tb", "two\nlines", "caf\u00e9", "1 000", "7", "2", "150", "450"]
    for n in range(count):
        rng = random.Random(9000 + n)
        delim = rng.choice([",", ",", ",", ";", ";", "\t", "|", ", ", "; "])
        quote = rng.choice(['"', '"', '"', "'", ""])
        eol = rng.choice(["\n", "\n", "\n", "\r\n", "\r\n", "\r"])
        style = rng.choice(["never", "needed", "always", "some"])
        header = list(rng.choice(headers))
        if rng.random() < 0.15:
            rng.shuffle(header)

        def cell(text: str) -> str:
            q = quote
            must = any(ch in text for ch in (delim.strip() or delim, "\n", "\r")) or (q and q in text)
            wrap = q and (style == "always" or (style == "needed" and must) or (style == "some" and (must or rng.random() < 0.4)))
            if not wrap:
                return text
            return q + (text.replace(q, q + q) if rng.random() < 0.9 else text) + q

        lines = [delim.join(cell(h) for h in header)]
        for _ in range(rng.randint(0, 14)):
            k = len(header) + rng.choice([0, 0, 0, 0, 0, -1, 1, -2])
            row = []
            for i in range(max(0, k)):
                name = header[i].lower() if i < len(header) else ""
                if name in ("id", "sku", "name") or rng.random() < 0.25:
                    row.append(rng.choice(words))
                else:
                    row.append(rng.choice(["60", "40", "40", "12.5", "1", "2", "3", "200", "7", rng.choice(words)]))
            lines.append(delim.join(cell(c) for c in row))
            if rng.random() < 0.05:
                lines.append("")
        text = eol.join(lines) + (eol if rng.random() < 0.8 else "")
        if rng.random() < 0.05:
            text = "\ufeff" + text
        out.append((f"random {n:03d}", text))
    return out


def csv_reference() -> dict:
    data: dict = {}
    reads = [{"name": name, "text": text, "expected": read_outcome(text)} for name, text in csv_texts() + random_csv_texts(400)]
    # texts too long to store: (name, pieces to repeat)
    for name, pieces in (
        ("a field at the size limit", [["id,length,width,height\nA,", 1], ["7", 131072], [",2,3\n", 1]]),
        ("a field past the size limit", [["id,length,width,height\nA,", 1], ["7", 131073], [",2,3\n", 1]]),
        ("a quoted field past the size limit", [['id,name,length,width,height\nA,"', 1], ["x,", 70000], ['",1,2,3\n', 1]]),
        ("a great many rows", [["id,length,width,height\n", 1], ["A,60,40,40\n", 3000]]),
    ):
        text = "".join(piece * times for piece, times in pieces)
        got = read_outcome(text)
        if "items" in got:
            got = {"items_sha1": digest(got["items"]), "count": len(got["items"])}
        reads.append({"name": name, "pieces": pieces, "expected": got})
    data["read"] = reads
    kinds = {"items": 0, "csv_error": 0, "format_error": 0, "items_sha1": 0}
    for r in reads:
        kinds[next(iter(r["expected"]))] += 1
    print("   csv outcomes:", kinds)

    files = []
    with tempfile.TemporaryDirectory() as tmp:
        for name, raw in (
            ("plain", (V1_HEADER + "A,Box,60,40,40,10,1\n").encode()),
            ("byte order mark", b"\xef\xbb\xbf" + (V1_HEADER + "A,Caf\u00e9,60,40,40,10,1\n").encode("utf-8")),
            ("byte order mark before a needed column", b"\xef\xbb\xbflength,width,height\r\n60,40,40\r\n"),
            ("two byte order marks", b"\xef\xbb\xbf\xef\xbb\xbflength,width,height\n60,40,40\n"),
            ("windows line ends", (V1_HEADER + "A,Box,60,40,40,10,1\nB,\"two\r\nlines\",1,2,3,1,1\n").replace("\n", "\r\n").replace("\r\r", "\r").encode()),
            ("old mac line ends", b"id,length,width,height\rA,60,40,40\r"),
            ("problems", b"id,length,width,height\nA,x,2,3\nB,1,2,\n"),
            ("empty", b""),
        ):
            path = os.path.join(tmp, "items.csv")
            Path(path).write_bytes(raw)
            try:
                got = {"items": [item_to_doc(it) for it in CSV.read_items_csv(path)]}
            except CSV.CsvError as e:
                got = {"csv_error": {"message": str(e), "errors": e.errors}}
            except csv.Error as e:
                got = {"format_error": str(e)}
            files.append({"name": name, "bytes": base64.b64encode(raw).decode(), "expected": got})
    data["files"] = files

    numbers = ["1.5", "1,5", "1 234,5", "1.234,5", "1,234.5", " 7 ", "+7", "-7", ".5", "5.", "1e3", "1E-2", "1_000", "1__0", "_1",
               "1_", "abc", "", " ", "nan", "NaN", "inf", "-inf", "Infinity", "1e999", "-1e999", "1e-999", "0x10", "1d", "1f", "1L",
               "1,2,3", "1.2.3", "1,2.3,4", "1.2,3.4", "12\u00a0345,6", "1\u202f234", "\uff11\uff12", "\u0663\u0664", "1 2 3", "1\t2",
               "--1", "+-1", "1e", "e1", "1e+", ".", ",", "-", "+", "1,", ",5", "1.", "00012", "-0", "-0,0", "1_0.5_0", "1_.5", "1._5",
               "1e1_0", "1_e5", "\u00bd", "1\u00b2", "\u2167", "1\n", "\n1", "12 345 678,901", "1,000,000", "1.000.000", "1.000.000,5",
               "3,14159265358979", "0.1", "1e308", "1.7976931348623159e308", "4.9e-324", "123456789012345678901234567890"]
    table = []
    for s in numbers:
        try:
            table.append([s, CSV.parse_number(s)])
        except ValueError:
            table.append([s, {"error": True}])
    data["parse_number"] = clean(table)
    flags = []
    for s in sorted(CSV.TRUE_WORDS | CSV.FALSE_WORDS) + ["YES", " No ", "maybe", "2", "TRUE", "Off", "\u00a0x\u3000", "\tT\n", "ja", "  "]:
        for default in (True, False):
            try:
                flags.append([s, default, CSV.parse_bool(s, default)])
            except ValueError as e:
                flags.append([s, default, {"error": str(e)}])
    data["parse_bool"] = flags
    sizes = [(150, 50, 50), (149.99, 10, 10), (450, 150, 1), (450, 150.01, 1), (10, 10, 150), (50, 150, 50.0), (300, 15, 15),
             (200, 100, 66.67), (200, 66.66, 100), (0, 0, 0), (150, 150, 150), (1, 600, 200), (1, 600, 200.1)]
    data["guess_long"] = [[float(a), float(b), float(c), CSV.guess_long(a, b, c)] for a, b, c in sizes]
    data["aliases"] = CSV.ALIASES
    data["true_words"] = sorted(CSV.TRUE_WORDS)
    data["false_words"] = sorted(CSV.FALSE_WORDS)
    data["plan_columns"] = CSV.PLAN_COLUMNS

    # ---- writing a plan
    writes = []
    freight = [item_doc("BOX", 60, 40, 40, 30, 12.0, name="Box, large", stop=2),
               item_doc("Q", 50, 50, 50, 6, 7.25, name='Say "hi"', fragile=True),
               item_doc("NL", 80, 60, 30, 4, 0.0, name="two\nlines", rotation="upright"),
               item_doc("\u00c4-1", 45, 35, 25, 12, 1e-05, name="Gro\u00dfe Kiste \u2014 \u6728\u7bb1", stop=1, stackable=False),
               item_doc("CR", 100, 80, 70, 3, 1234567.5, name="carriage\rreturn", freight_type="irregular"),
               item_doc("", 33.333, 22.225, 11.115, 9, 100.0, name="", rotation="fixed"),
               item_doc("BIG", 900, 300, 300, 2, 5.0, name=" spaces ")]
    small = truck_doc(300, 200, 200, 2500)
    for label, options, variant in (("default rules", {}, variant_doc()), ("item by item", {}, variant_doc(fill="items")),
                                    ("no access rule", {"legacy": True}, variant_doc("tallest first", orient="tall")),
                                    ("short reach", {"reach_limit": 0.0, "mode": "delivery_stop"}, variant_doc(by_stop=True))):
        truck = mk_truck(small)
        items = [mk_item(d) for d in freight]
        first = run_variant(truck, items, mk_opts(options), mk_variant(variant))
        rows = rows_of(first.placements)
        unplaced = [[u.line, u.count, u.reason] for u in first.unplaced_detail]
        for name, use_rows in ((label, rows), (label + ", back to front", rows[::-1]), (label + ", nothing loaded", [])):
            res = O.assess(truck, mk_placements(use_rows, items), mk_opts(options),
                           unplaced=[Unplaced(line, items[line], n, why) for line, n, why in unplaced])
            with tempfile.TemporaryDirectory() as tmp:
                path = os.path.join(tmp, "plan.csv")
                CSV.write_plan_csv(res, path)
                raw = Path(path).read_bytes()
            writes.append({"name": name, "truck": small, "items": freight, "options": options, "placements": use_rows,
                           "unplaced": unplaced, "rows": clean(CSV.plan_rows(res)),
                           "expected": raw.decode("utf-8"), "sha1_of_bytes": __import__("hashlib").sha1(raw).hexdigest()})
    data["write"] = writes
    return data


# ----------------------------------------------------------------------------- command line
CONSOLE = __import__("locale").getpreferredencoding(False)
ELAPSED = re.compile(r"variants in \d+\.\d\d s\)")


def cli_reference() -> list[dict]:
    files = {
        "ok.csv": "id,name,length,width,height,quantity\nA,Box,60,40,40,3\n",
        "mixed.csv": "id,name,length,width,height,weight,quantity,rotation,type,stop\n"
                     "PAL,Pallet,120,100,110,320,4,upright,pallet,2\nBOX,\"Box, large\",60,40,40,12,40,,,1\n"
                     "TUBE,Tube,280,15,15,18,6,,,\nHUGE,Too big,900,300,300,5,2,,,\nDRUM,Drum,60,60,90,150,5,fixed,irregular,\n",
        "bad.csv": "id,length,width,height,quantity\nA,x,2,3,1.5\nB,1,2,,\n",
        "nocols.csv": "id,name\nA,B\n",
        "semi.csv": "id;length;width;height;weight\nA;60,5;40;40;12,5\nB;30;30;30;3\n",
        "bom.csv": "\ufeffid,name,length,width,height,quantity\nA,Caf\u00e9,60,40,40,2\n",
        "zero.csv": "id,length,width,height\nA,0,2,3\n",
        "empty.csv": "",
    }
    runs = [
        ["ok.csv"], ["ok.csv", "--geometric"], ["ok.csv", "--truck", "300", "200", "200", "--time", "30"],
        ["mixed.csv"], ["mixed.csv", "--mode", "balanced", "--truck", "600", "240", "240", "--max-weight", "2000"],
        ["mixed.csv", "--mode=delivery_stop", "--geometric", "--truck", "500", "230", "220"],
        ["mixed.csv", "--mode", "max_items", "--truck", "300", "200", "200", "--out", "plan.csv"],
        ["mixed.csv", "--max-weight", "400", "--mode", "weight_balance", "--truck", "6e2", " 240 ", "2_40", "--out=out.csv"],
        ["--out", "geo.csv", "--geo", "--mo", "fast_loading", "mixed.csv", "--ti", "20", "--max-weight", "0"],
        ["semi.csv", "--mode", "min_length"], ["bom.csv"], ["--", "ok.csv"], ["ok.csv", "--"],
        ["bad.csv"], ["nocols.csv"], ["empty.csv", "--mode", "balanced"], ["zero.csv"], ["missing.csv"],
        ["ok.csv", "--max-weight=-5", "--truck", "-1", "2", "3"], ["ok.csv", "--truck", "1_0", "nan", "inf", "--time", "1"],
        ["ok.csv", "--max-weight", "-5"],
        ["-h"], ["--help", "--mode"], ["ok.csv", "--he"], ["--mode", "zz", "-h"], ["-hh"],
        [], ["--mode"], ["ok.csv", "--truck", "1", "2"], ["ok.csv", "--truck", "a", "2", "3"], ["ok.csv", "extra", "more"],
        ["ok.csv", "--m", "max_items"], ["ok.csv", "--t", "5"], ["ok.csv", "--time", "x"], ["--bogus", "ok.csv"],
        ["ok.csv", "--geometric=1"], ["-x", "ok.csv"], ["ok.csv", "--", "--mode"], ["--mo=max_items", "ok.csv", "--ou"],
        ["a.csv", "b.csv", "--mode", "zz"], ["ok.csv", "--max-weight"], ["--time=5", "--time", "ok.csv"],
        ["ok.csv", "--truck", "1e2", "0x10", "3"], ["ok.csv", "--truck=1", "2", "3"], ["ok.csv", "--mode", "Balanced"],
        ["ok.csv", "--mode="], ["ok.csv", "--truck", "1", "2", "--time", "3"], ["-h=1"], ["-hx"], ["--=x", "ok.csv"],
        ["ok.csv", "--mode", "--", "max_items"], ["ok.csv", "-1"], ["ok.csv", "-1.5", "-.5"], ["ok.csv", "-1e5"],
        ["ok.csv", "a b", "-c d"], ["--bogus"], ["ok.csv", "--time", ""], ["ok.csv", "--time", "it's"], ["", "--mode", "balanced"],
        ["ok.csv", "--out", "--mode"], ["ok.csv", "--max-weight", "-.5e1"], ["-", "ok.csv"], ["ok.csv", "--ti=4", "--g"],
    ]
    out = []
    for argv in runs:
        with tempfile.TemporaryDirectory() as tmp:
            for name, text in files.items():
                Path(tmp, name).write_bytes(text.encode("utf-8"))
            done = subprocess.run([sys.executable, "-m", "packing", *argv], cwd=tmp, capture_output=True)
            # a program whose output is not a console writes in the system's character set
            stdout = done.stdout.decode(CONSOLE).replace("\r\n", "\n")
            stderr = done.stderr.decode(CONSOLE).replace("\r\n", "\n")
            assert "Note: Tried" not in stdout and "time limit" not in stdout, stdout
            case = {"argv": argv, "exit": done.returncode, "stdout": ELAPSED.sub("variants in X s)", stdout)}
            if done.returncode == 1:
                # the run ended with an error that nothing caught: the last line names it
                case["raised"] = stderr.strip().splitlines()[-1]
            else:
                case["stderr"] = stderr
            written = {}
            for name in sorted(os.listdir(tmp)):
                if name not in files:
                    written[name] = Path(tmp, name).read_bytes().decode("utf-8")
            case["written"] = written
            out.append(case)
    return out


# ----------------------------------------------------------------------------- main
def main() -> int:
    only = set(sys.argv[1:])

    def wanted(name: str) -> bool:
        return not only or name in only

    t0 = time.perf_counter()
    if wanted("variants"):
        C.write("variants.json", variants_reference())
    if wanted("optimize"):
        cases = optimize_cases()
        for c in cases:
            t1 = time.perf_counter()
            c["expected"] = run_optimize_case(c)
            if time.perf_counter() - t1 > 30:
                print(f"   {c['name']}: {time.perf_counter() - t1:.0f} s")
        C.write("optimize.json", cases)
        print(f"optimize: {len(cases)} cases")
    if wanted("more"):
        C.write("optimizer_more.json", more_reference())
    if wanted("analysis"):
        C.write("analysis.json", analysis_reference())
    if wanted("pallets"):
        C.write("pallets.json", pallets_reference())
    if wanted("csv"):
        C.write("csvio.json", csv_reference())
    if wanted("cli"):
        C.write("cli.json", cli_reference())
    print(f"{SEARCHES['count']} searches, every one ran all its variants; the slowest took {SEARCHES['slowest']:.1f} s "
          f"of its {TIME_LIMIT:.0f} s limit. Total {time.perf_counter() - t0:.0f} s.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
