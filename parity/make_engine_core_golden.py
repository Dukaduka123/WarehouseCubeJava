"""Reference results for the core of the packing engine: the data model, the constructive
packer, the independent checker and the loading instructions.

Run with the original application's interpreter and its ``src`` on the path:

    PYTHONPATH=../WarehouseCubeApp/src ../WarehouseCubeApp/.venv/Scripts/python.exe parity/make_engine_core_golden.py

Writes ``src/test/resources/golden/engine/*.json``. Every pass runs without a deadline, so the
results do not depend on the speed of the machine.
"""

from __future__ import annotations

import dataclasses
import hashlib
import json
import math
import random
import sys
import time
from dataclasses import replace
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
ORIGINAL = ROOT.parent / "WarehouseCubeApp"
sys.path.insert(0, str(ORIGINAL / "tests"))

import manifests as M  # noqa: E402
from packing import instructions as I  # noqa: E402
from packing import packer as PK  # noqa: E402
from packing import verify as V  # noqa: E402
from packing.models import (  # noqa: E402
    MODES, HandlingRates, ItemType, Obstacle, PackOptions, PackResult, Placement, ProductSet, Segregation, Truck)
from packing.optimizer import build_variants  # noqa: E402
from packing.packer import STRATEGIES, Variant, run_variant, slab_size  # noqa: E402

OUT = ROOT / "src" / "test" / "resources" / "golden" / "engine"
INF = float("inf")
PASSED = -1e12          # a moment on the engine's clock that is always in the past
# Reference files stay small: every plan carries all its coordinates, but the other findings per
# placement and the instruction texts are written out only for plans up to these sizes. Larger
# plans carry a digest of them, which still compares every value.
ROWS_IN_FULL = 100
TEXTS_IN_FULL = 30

ITEM_DEFAULTS = {f.name: f.default for f in dataclasses.fields(ItemType) if f.default is not dataclasses.MISSING}
VARIANT_DEFAULTS = {f.name: f.default for f in dataclasses.fields(Variant)}


# ----------------------------------------------------------------------------- inputs as plain data
def truck_doc(length, width, height, max_weight=None, **more) -> dict:
    d = {"length": float(length), "width": float(width), "height": float(height),
         "max_weight": None if max_weight is None else float(max_weight), "equipment": "", "door_width": None,
         "door_height": None, "floor_load_limit": None, "front_support_x": None, "rear_support_x": None,
         "max_front_load": None, "max_rear_load": None, "obstacles": []}
    for k, v in more.items():
        assert k in d, k
        d[k] = v
    return d


def obstacle_doc(name, x, y, z, length, width, height, kind="obstruction", bears=False, max_load=None, deck=False,
                 solid=True) -> dict:
    return {"name": name, "x": float(x), "y": float(y), "z": float(z), "length": float(length),
            "width": float(width), "height": float(height), "kind": kind, "bears": bears,
            "max_load": None if max_load is None else float(max_load), "deck": deck, "solid": solid}


def item_doc(item_id, length, width, height, quantity=1, weight=0.0, name=None, **more) -> dict:
    d = {"item_id": item_id, "name": name or item_id, "length": float(length), "width": float(width),
         "height": float(height)}
    d.update(ITEM_DEFAULTS)
    d["weight"] = float(weight)
    d["quantity"] = int(quantity)
    for k, v in more.items():
        assert k in d, k
        d[k] = v
    for k in ("max_load", "max_stack_height", "min_support"):
        if d[k] is not None:
            d[k] = float(d[k])
    if d["up_axes"] is not None:
        d["up_axes"] = list(d["up_axes"])
    return d


def variant_doc(ordering="largest volume first", **more) -> dict:
    d = dict(VARIANT_DEFAULTS)
    d["ordering"] = ordering
    for k, v in more.items():
        assert k in d, k
        d[k] = v
    d["height_cap"] = float(d["height_cap"])
    return d


def variant_to_doc(v: Variant) -> dict:
    return variant_doc(**dataclasses.asdict(v))


def mk_truck(d: dict) -> Truck:
    kw = dict(d)
    kw["max_weight"] = INF if d["max_weight"] is None else d["max_weight"]
    kw["obstacles"] = tuple(Obstacle(**o) for o in d["obstacles"])
    return Truck(**kw)


def mk_item(d: dict) -> ItemType:
    kw = dict(d)
    if kw["up_axes"] is not None:
        kw["up_axes"] = tuple(kw["up_axes"])
    return ItemType(**kw)


def mk_opts(d: dict) -> PackOptions:
    kw = dict(d)
    if kw.pop("legacy", False):
        base = PackOptions.legacy()
        kw = {**{"mode": base.mode, "require_centered_support": False, "enforce_access": False, "reach_limit": None,
                 "weight_guard_ratio": None}, **kw}
    if "stack_matrix" in kw:
        kw["stack_matrix"] = {(a, b): ok for a, b, ok in kw["stack_matrix"]}
    if "segregation" in kw:
        kw["segregation"] = tuple(Segregation(*r) for r in kw["segregation"])
    if "zones" in kw:
        kw["zones"] = {k: tuple(v) for k, v in kw["zones"].items()}
    if "equipment_rules" in kw:
        kw["equipment_rules"] = {k: tuple(v) for k, v in kw["equipment_rules"].items()}
    if "split_groups" in kw:
        kw["split_groups"] = frozenset(kw["split_groups"])
    if "sets" in kw:
        kw["sets"] = tuple(ProductSet(s["name"], tuple((a, n) for a, n in s["parts"])) for s in kw["sets"])
    if "handling" in kw:
        kw["handling"] = HandlingRates(**kw["handling"])
    return PackOptions(**kw)


def mk_variant(d: dict) -> Variant:
    return Variant(**d)


def mk_placements(rows, items) -> list[Placement]:
    return [Placement(i + 1, items[line], unit, x, y, z, l, w, h, line=line)
            for i, (line, unit, x, y, z, l, w, h) in enumerate(rows)]


# ----------------------------------------------------------------------------- outputs as plain data
def clean(v):
    """Numbers JSON cannot carry are written as text."""
    if isinstance(v, float):
        if v == INF:
            return "inf"
        if v == -INF:
            return "-inf"
        if math.isnan(v):
            return "nan"
        return v
    if isinstance(v, dict):
        return {k: clean(x) for k, x in v.items()}
    if isinstance(v, (list, tuple)):
        return [clean(x) for x in v]
    return v


def prow(p: Placement) -> list:
    return [p.step, p.line, p.unit, float(p.x), float(p.y), float(p.z), float(p.l), float(p.w), float(p.h),
            float(p.support), list(p.on), p.access, float(p.reach), float(p.load_above), list(p.flags), p.turn(),
            p.rotated()]


def findings(p: Placement) -> list:
    return [p.step, float(p.support), list(p.on), p.access, float(p.reach), float(p.load_above), list(p.flags)]


def texts_of(placements, truck) -> list:
    out = []
    for p in placements:
        out.append([I.describe(p, truck), I.describe(p, truck, placements), I.describe(p, truck, placements, "in"),
                    I.describe(p, truck, None, "in"), I.handling_notes(p)])
    return out


def digest(value) -> str:
    return hashlib.sha1(json.dumps(value).encode("utf-8")).hexdigest()


def check_outputs(truck, placements, opts, items, detail: bool, texts_in_full: bool = True) -> dict:
    """Everything the checker, the sequencer and the instruction writer make of a plan.
    ``placements`` is changed in place, as the checker does."""
    out = {}
    full = len(placements) <= ROWS_IN_FULL
    out["evaluate"] = V.evaluate(truck, placements, opts, items)
    found = clean([findings(p) for p in placements])
    if full:
        out["findings"] = found
    out["findings_sha1"] = digest(found)
    texts = texts_of(placements, truck)
    if detail and texts_in_full and len(placements) <= TEXTS_IN_FULL:
        out["texts"] = texts
    out["texts_sha1"] = digest(texts)
    out["unload_blocked"] = V.unload_blocked(placements)
    copies = [replace(p) for p in placements]
    where = {id(c): i for i, c in enumerate(copies)}
    seq = V.sequence(copies)
    out["sequence"] = [where[id(c)] for c in seq]
    if detail:
        again = clean([V.evaluate(truck, seq, opts), [findings(p) for p in seq]])
        if full and texts_in_full:
            out["sequenced"] = again
        out["sequenced_sha1"] = digest(again)
    return clean(out)


def run_pack_case(case: dict, detail: bool = True) -> dict:
    truck = mk_truck(case["truck"])
    items = [mk_item(d) for d in case["items"]]
    opts = mk_opts(case["options"])
    variant = mk_variant(case["variant"])
    standing = mk_placements(case["standing"], items) if case.get("standing") is not None else None
    res = run_variant(truck, items, opts, variant, slab=case.get("slab"), deadline=case.get("deadline"),
                      standing=standing)
    out = {
        "strategy": res.strategy, "mode": res.mode, "total_units": res.total_units,
        "total_volume": float(res.total_volume), "used_volume": float(res.used_volume),
        "used_weight": float(res.used_weight), "volume_utilization": float(res.volume_utilization),
        "load_length": float(res.load_length),
        "placements": rows_of(res.placements),
        "details_sha1": digest(clean([prow(p) for p in res.placements])),
        "unplaced": [[it.item_id, n] for it, n in res.unplaced],
        "unplaced_detail": [[u.line, u.item.item_id, u.count, u.reason] for u in res.unplaced_detail],
    }
    if len(res.placements) <= ROWS_IN_FULL:
        out["details"] = [prow(p) for p in res.placements]
        out["signature"] = [[float(x) for x in row] for row in res.signature()]
    out["signature_sha1"] = digest([[float(x) for x in row] for row in res.signature()])
    out.update(check_outputs(truck, res.placements, opts, items, detail))
    return clean(out)


def pack_case(name, truck, items, options=None, variant=None, **more) -> dict:
    case = {"name": name, "truck": truck, "items": items, "options": options or {},
            "variant": variant or variant_doc()}
    case.update(more)
    return case


# ----------------------------------------------------------------------------- the original's scenarios
def manifest_items(lines: list[dict]) -> list[dict]:
    """Freight lines of the original's test manifests as engine items (as its parity tests build them)."""
    out = []
    for d in lines:
        out.append(item_doc(
            d["sku"], d["length_cm"], d["width_cm"], d["height_cm"], d["quantity"], d.get("weight_kg") or 0.0,
            name=d["name"], rotatable=d.get("rotation", "any") == "any", stackable=d.get("stackable", True),
            priority=d.get("priority", 0), rotation=d.get("rotation", "any"),
            freight_type=d.get("freight_type", "carton"), fragile=d.get("fragile", False),
            max_stack=d.get("max_stack"), max_load=d.get("max_load_kg"),
            placement="floor" if d.get("floor_only") else "any", destination=d.get("destination", ""),
            category=d.get("category", "")))
    return out


def manifest_truck(key: str) -> dict:
    l, w, h, payload, dw, dh = M.TRUCKS[key]
    return truck_doc(l, w, h, payload, door_width=dw, door_height=dh)


PARITY_CASES = [
    ("mixed-53-max_volume", "dry_van_53", "mixed", {"mode": "max_volume"}),
    ("mixed-53-balanced", "dry_van_53", "mixed", {"mode": "balanced"}),
    ("mixed-28-max_volume", "pup_28", "mixed", {"mode": "max_volume"}),
    ("mixed-26-max_items", "box_26", "mixed", {"mode": "max_items"}),
    ("overflow-53-max_volume", "dry_van_53", "overflow", {"mode": "max_volume"}),
    ("overflow-53-weight_balance", "dry_van_53", "overflow", {"mode": "weight_balance"}),
    ("cartons-28-max_volume", "pup_28", "cartons_only", {"mode": "max_volume"}),
    ("cartons-26-min_length", "box_26", "cartons_only", {"mode": "min_length"}),
    ("noweights-26-max_volume", "box_26", "no_weights", {"mode": "max_volume"}),
    ("mixed-53-no-access", "dry_van_53", "mixed", {"mode": "max_volume", "enforce_access": False, "reach_limit": None}),
    ("realistic200-53-max_volume", "dry_van_53", "realistic200", {"mode": "max_volume"}),
    ("mixed-53-delivery_stop", "dry_van_53", "mixed", {"mode": "delivery_stop"}),
    ("mixed-28-max_priority", "pup_28", "mixed", {"mode": "max_priority"}),
    ("mixed-26-max_orders", "box_26", "mixed", {"mode": "max_orders"}),
    ("mixed-26-fast_loading", "box_26", "mixed", {"mode": "fast_loading"}),
    ("mixed-26-legacy", "box_26", "mixed", {"legacy": True}),
]
MANIFESTS = {"mixed": M.mixed, "overflow": M.overflow, "cartons_only": M.cartons_only, "no_weights": M.no_weights,
             "realistic200": lambda: M.realistic(200)}


def named_cases() -> list[dict]:
    cases = []
    for name, truck_key, manifest, options in PARITY_CASES:
        items = manifest_items(MANIFESTS[manifest]())
        if "delivery_stop" in name or "max_orders" in name:
            for n, it in enumerate(items):
                it["stop"] = [1, 2, 3, None][n % 4]
                it["group"] = ["ORD-1", "ORD-2", ""][n % 3]
        variants = build_variants(mk_opts(options), [mk_item(d) for d in items])
        for n, v in enumerate(variants):
            cases.append(pack_case(f"{name} / {n:02d} {v.label}", manifest_truck(truck_key), items, options,
                                   variant_to_doc(v)))
    return cases


# ----------------------------------------------------------------------------- rule scenarios
def rule_cases() -> list[dict]:
    C = []
    van = truck_doc(600, 240, 240, 9000)
    small = truck_doc(300, 200, 200)
    box = item_doc("BOX", 60, 40, 40, 40, 12.0)
    crate = item_doc("CRATE", 120, 80, 90, 6, 180.0, freight_type="crate", rotation="upright")

    def add(name, truck, items, options=None, variants=None, **more):
        for v in variants or [variant_doc(), variant_doc(fill="items")]:
            label = mk_variant(v).label
            C.append(pack_case(f"{name} / {label}", truck, items, options, v, **more))

    every_variant = [variant_doc(o, orient=orient, fill=fill)
                     for o in STRATEGIES for orient in ("flat", "wall", "tall") for fill in ("points", "items")]
    add("every ordering and orientation policy", van,
        [box, crate, item_doc("TUBE", 280, 12, 12, 10, 9.0, freight_type="long"),
         item_doc("FLAT", 100, 70, 8, 12, 14.5), item_doc("CUBE", 45, 45, 45, 20, 0.0)], {}, every_variant)
    add("first engine version passes", van, [box, crate, item_doc("ODD", 71.5, 33.2, 48.9, 18, 7.0),
                                             item_doc("SQ", 50, 50, 30, 10, 5.0, rotatable=False, rotation=None)],
        {"legacy": True},
        [variant_doc(o, orient="v1", fill="items", long_first=False) for o in PK.LEGACY_STRATEGIES]
        + [variant_doc(o, orient="v1") for o in PK.LEGACY_STRATEGIES[:2]])
    add("height caps", van, [box, crate], {},
        [variant_doc("heaviest first", height_cap=c, fill=f) for c in (0.75, 0.5, 0.2, 0.999) for f in ("points", "items")])
    add("empty list", van, [])
    add("zero quantities", van, [item_doc("NONE", 60, 40, 40, 0, 5.0), item_doc("NEG", 60, 40, 40, -3, 5.0), box])
    add("single unit", small, [item_doc("ONE", 100, 80, 60, 1, 30.0)])
    add("too large and through the door", truck_doc(400, 200, 200, door_width=150, door_height=150),
        [item_doc("HUGE", 500, 300, 300, 2, 10.0), item_doc("WIDE", 180, 180, 180, 2, 10.0, rotation="fixed"),
         item_doc("TALL", 100, 100, 190, 3, 10.0, rotation="upright"), item_doc("OK", 100, 100, 100, 5, 10.0),
         item_doc("TURN", 190, 120, 100, 2, 10.0)])
    add("payload", truck_doc(600, 240, 240, 1000),
        [item_doc("HEAVY", 80, 60, 50, 12, 150.0, priority=1), item_doc("LIGHT", 40, 40, 40, 60, 8.0),
         item_doc("FILL", 30, 30, 30, 50, 21.0, priority=2), item_doc("LEAD", 50, 50, 50, 2, 1500.0)])
    add("floor load limit", truck_doc(500, 240, 240, floor_load_limit=400.0),
        [item_doc("DENSE", 50, 50, 50, 10, 120.0), item_doc("PLATE", 120, 100, 20, 8, 300.0),
         item_doc("STONE", 40, 40, 40, 6, 90.0, rotation="fixed"), box])
    add("unknown weights", small, [item_doc("N1", 100, 80, 60, 10), item_doc("N2", 50, 40, 30, 40),
                                   item_doc("N3", 60, 40, 40, 10, 15.0)])
    add("stackable, fragile, load limits", van,
        [item_doc("BASE", 120, 100, 100, 8, 300.0, max_load=350.0, rotation="upright"),
         item_doc("GLASS", 100, 60, 80, 8, 40.0, fragile=True, rotation="upright"),
         item_doc("GLASS2", 100, 60, 40, 6, 20.0, fragile=True, max_load=25.0),
         item_doc("TOPLESS", 80, 60, 60, 8, 55.0, stackable=False),
         item_doc("ODDITY", 70, 70, 70, 4, 60.0, freight_type="irregular"),
         item_doc("MID", 60, 50, 40, 30, 35.0, max_load=80.0), box])
    add("stack counts and heights", van,
        [item_doc("P2", 120, 100, 60, 12, 200.0, max_stack=2, rotation="upright"),
         item_doc("P3", 100, 80, 50, 12, 90.0, max_stack=3, rotation="upright"),
         item_doc("P1", 100, 80, 50, 4, 90.0, max_stack=1), item_doc("P0", 80, 80, 50, 4, 90.0, max_stack=0),
         item_doc("LOW", 60, 60, 40, 30, 20.0, max_stack_height=130.0),
         item_doc("TOO", 100, 60, 200, 2, 20.0, max_stack_height=150.0, rotation="upright"), box])
    add("floor only and upper layer only", van,
        [item_doc("DRUM", 60, 60, 90, 10, 190.0, rotation="fixed", placement="floor"),
         item_doc("TOPPER", 60, 40, 30, 20, 4.0, placement="top"),
         item_doc("ONLYTOP", 50, 50, 50, 3, 4.0, placement="top", priority=3), box, crate])
    add("stacked with its own kind", van,
        [item_doc("SAME-A", 80, 60, 50, 14, 30.0, same_sku_stack=True), item_doc("SAME-B", 80, 60, 50, 14, 30.0),
         item_doc("OTHER", 80, 60, 40, 14, 25.0)])
    add("support share and centring", small,
        [item_doc("BIG", 100, 100, 50, 4, 60.0), item_doc("OVER", 120, 70, 30, 6, 20.0, min_support=0.5),
         item_doc("FULL", 90, 90, 30, 6, 20.0, min_support=1.0), item_doc("SM", 55, 45, 25, 12, 8.0)],
        {"min_support": 0.6})
    for label, options in (("full support", {"min_support": 1.0}), ("half support", {"min_support": 0.5}),
                           ("not centred", {"require_centered_support": False}),
                           ("no weight guard", {"weight_guard_ratio": None}),
                           ("strict weight guard", {"weight_guard_ratio": 1.0}),
                           ("loose weight guard", {"weight_guard_ratio": 4.0})):
        add(label, small, [item_doc("A", 100, 80, 50, 5, 40.0), item_doc("B", 70, 60, 40, 8, 70.0),
                           item_doc("C", 50, 30, 30, 20, 9.0), item_doc("D", 90, 45, 35, 6, 110.0)], options)
    add("carries only upright", small,
        [item_doc("FRIDGE", 70, 70, 170, 4, 80.0, bears_load="upright"),
         item_doc("FLATPACK", 160, 60, 20, 8, 25.0, bears_load="upright"), box])
    add("which side may be up", small,
        [item_doc("UPL", 120, 60, 40, 4, 20.0, up_axes=["length"]),
         item_doc("UPLW", 110, 70, 30, 4, 20.0, up_axes=["length", "width"]),
         item_doc("UPNONE", 90, 50, 30, 4, 20.0, up_axes=[]),
         item_doc("UPBAD", 90, 50, 35, 4, 20.0, up_axes=["depth"]),
         item_doc("UPLONG", 190, 30, 20, 4, 20.0, up_axes=["length", "height"], freight_type="long"),
         item_doc("SQUARE", 60, 60, 30, 6, 10.0), item_doc("CUBE", 40, 40, 40, 6, 10.0),
         item_doc("NOROT", 80, 50, 40, 4, 10.0, rotatable=False, rotation=None),
         item_doc("BADROT", 80, 50, 45, 4, 10.0, rotation="sideways")])
    add("long freight", van,
        [item_doc("PIPE", 300, 15, 15, 20, 18.0, freight_type="long"),
         item_doc("BEAM", 550, 20, 30, 6, 60.0, freight_type="long"),
         item_doc("POLE", 230, 10, 10, 12, 6.0, freight_type="long", rotation="upright"), box],
        {}, [variant_doc(), variant_doc(long_first=False), variant_doc(fill="items"),
             variant_doc(fill="items", long_first=False), variant_doc("tallest first", orient="tall")])
    # ---- loading accessibility
    reach_items = [item_doc("WALL", 100, 60, 180, 6, 50.0, rotation="upright"), item_doc("LOWBOX", 80, 60, 40, 20, 15.0),
                   item_doc("SMALL", 30, 30, 30, 60, 3.0)]
    for label, options in (("reach 60", {}), ("reach 0", {"reach_limit": 0.0}), ("reach 25", {"reach_limit": 25.0}),
                           ("reach unlimited", {"reach_limit": None}), ("wide walkway", {"walk_width": 150.0}),
                           ("no walkway", {"walk_width": 0.0}), ("walkway wider than the trailer", {"walk_width": 500.0}),
                           ("no access rule", {"enforce_access": False}),
                           ("no access rule, reach kept", {"enforce_access": False, "reach_limit": 10.0})):
        add("access: " + label, small, reach_items, options)
    # ---- delivery stops and priorities
    stops = [item_doc("S1", 80, 60, 50, 10, 20.0, stop=1, destination="First"),
             item_doc("S2", 80, 60, 50, 10, 20.0, stop=2), item_doc("S3", 60, 60, 60, 8, 30.0, stop=3),
             item_doc("LAST", 100, 80, 40, 6, 25.0), item_doc("S1B", 40, 40, 40, 16, 6.0, stop=1, priority=1)]
    stop_variants = [variant_doc(by_stop=True), variant_doc(by_stop=True, fill="items"), variant_doc(),
                     variant_doc("largest volume first", orient="tall", by_stop=True), variant_doc(fill="items")]
    add("stops: delivery_stop mode", small, stops, {"mode": "delivery_stop"}, stop_variants)
    add("stops: enforced in another mode", small, stops, {"mode": "max_volume", "enforce_stop_order": True}, stop_variants)
    add("stops: switched off", small, stops, {"mode": "delivery_stop", "enforce_stop_order": False}, stop_variants)
    add("stops: without the access rule", small, stops, {"mode": "delivery_stop", "enforce_access": False}, stop_variants)
    prio = [item_doc("P-HIGH", 100, 80, 80, 6, 60.0, priority=5), item_doc("P-MID", 80, 60, 60, 12, 30.0, priority=2),
            item_doc("P-LOW", 60, 40, 40, 60, 10.0), item_doc("P-NEG", 50, 50, 50, 20, 10.0, priority=-1)]
    add("priorities", truck_doc(300, 200, 200, 1200), prio, {"mode": "max_priority"},
        [variant_doc(strict_priority=True), variant_doc(), variant_doc(fill="items"),
         variant_doc("smallest volume first", strict_priority=True)])
    groups = [item_doc("G1-A", 80, 60, 50, 6, 20.0, group="ORD-1"), item_doc("G1-B", 40, 40, 40, 10, 6.0, group="ORD-1"),
              item_doc("G2-A", 100, 80, 60, 8, 35.0, group="ORD-2"), item_doc("G3-A", 60, 40, 30, 30, 5.0, group="ORD-3"),
              item_doc("LOOSE", 50, 50, 50, 10, 9.0)]
    add("orders", small, groups, {"mode": "max_orders", "keep_groups": True},
        [variant_doc(by_group=True), variant_doc(by_group=True, fill="items"), variant_doc(),
         variant_doc("tallest first", by_group=True, by_stop=True, strict_priority=True)])
    add("orders that may be split and sets", small, groups + [item_doc("TABLE", 120, 80, 75, 2, 30.0),
                                                              item_doc("CHAIR", 45, 45, 90, 9, 6.0)],
        {"keep_groups": True, "split_groups": ["ORD-3"],
         "sets": [{"name": "Dining", "parts": [["TABLE", 1], ["CHAIR", 4]]}]})
    # ---- plan-wide rules
    cats = [item_doc("FOOD", 60, 40, 40, 30, 12.0, category="Food"), item_doc("CHEM", 60, 40, 40, 20, 14.0, category="Chemicals"),
            item_doc("PAPER", 80, 60, 50, 12, 25.0, category="Paper"), item_doc("PLAIN", 50, 50, 50, 12, 10.0)]
    add("stacking matrix", small, cats,
        {"stack_matrix": [["Food", "Chemicals", False], ["*", "Paper", False], ["Paper", "*", True],
                          ["Chemicals", "Food", False]]})
    add("stacking matrix: nothing on anything", small, cats, {"stack_matrix": [["*", "*", False], ["Food", "Food", True]]})
    add("segregation: never together", small, cats, {"segregation": [["Food", "Chemicals", "trailer", 0.0]]})
    add("segregation: distance", truck_doc(700, 240, 240), cats,
        {"segregation": [["Food", "Chemicals", "distance", 120.0], ["Paper", "Chemicals", "distance", 60.0],
                         ["Chemicals", "Food", "distance", 90.0]]})
    add("segregation: both kinds", truck_doc(700, 240, 240), cats,
        {"segregation": [["Food", "Paper", "distance", 200.0], ["Paper", "Chemicals", "trailer", 0.0],
                         ["Food", "Food", "distance", 50.0]]})
    zoned = [item_doc("FRONT", 80, 60, 50, 10, 20.0, zone="nose"), item_doc("REAR", 80, 60, 50, 10, 20.0, zone="tail"),
             item_doc("COLD", 60, 40, 40, 20, 10.0, category="Chilled"),
             item_doc("LOST", 60, 40, 40, 4, 10.0, zone="nowhere"), item_doc("LONGZ", 250, 40, 40, 2, 30.0, zone="mid"),
             item_doc("ANY", 50, 50, 50, 20, 9.0)]
    add("loading zones", van, zoned,
        {"zones": {"nose": [0.0, 200.0], "tail": [400.0, 900.0], "mid": [250.0, 380.0], "cold": [100.0, 330.0],
                   "far": [700.0, 800.0]},
         "category_zones": {"Chilled": "cold", "Paper": "far"}},
        [variant_doc(), variant_doc(fill="items"), variant_doc("smallest volume first", orient="wall")])
    add("zone beyond the trailer", small, [item_doc("FARZ", 60, 40, 40, 4, 10.0, zone="far"), box],
        {"zones": {"far": [700.0, 800.0]}})
    add("equipment rules", truck_doc(400, 220, 220, equipment="dry_van"),
        [item_doc("ICE", 60, 40, 40, 10, 10.0, category="Frozen"), item_doc("DRY", 60, 40, 40, 10, 10.0, category="Dry"),
         item_doc("ANYCAT", 60, 40, 40, 10, 10.0, category="Other")],
        {"equipment_rules": {"Frozen": ["reefer"], "Dry": ["dry_van", "reefer"], "Other": []}})
    # ---- structures built into the trailer
    wells = [obstacle_doc("Left wheel well", 300, 0, 0, 150, 30, 25, "wheel_well"),
             obstacle_doc("Right wheel well", 300, 210, 0, 150, 30, 25, "wheel_well")]
    freight = [item_doc("PAL", 120, 100, 110, 8, 320.0, freight_type="pallet", rotation="upright", max_stack=2),
               box, item_doc("SMALL", 30, 30, 25, 60, 3.0), item_doc("DRUM", 60, 60, 90, 6, 150.0, placement="floor", rotation="fixed")]
    add("wheel wells that carry nothing", truck_doc(600, 240, 240, obstacles=wells), freight)
    add("wheel wells that carry freight", truck_doc(600, 240, 240, obstacles=[dict(o, bears=True) for o in wells]), freight)
    add("wheel wells with a load limit", truck_doc(600, 240, 240,
                                                   obstacles=[dict(o, bears=True, max_load=40.0) for o in wells]), freight)
    add("refrigeration unit and beam",
        truck_doc(600, 240, 240, obstacles=[obstacle_doc("Reefer", 0, 40, 120, 60, 160, 120, "refrigeration_unit"),
                                            obstacle_doc("", 350, 0, 200, 20, 240, 40, "beam")]), freight)
    add("raised floor", truck_doc(700, 240, 260, obstacles=[
        obstacle_doc("Upper deck", 0, 0, 0, 250, 240, 50, "raised_floor", bears=True, deck=True)]), freight,
        {}, [variant_doc(), variant_doc(fill="items"), variant_doc("tallest first", orient="tall")])
    add("raised floor with a load limit", truck_doc(700, 240, 260, floor_load_limit=900.0, obstacles=[
        obstacle_doc("Upper deck", 0, 0, 0, 250, 240, 50, "raised_floor", bears=True, deck=True, max_load=1200.0)]),
        freight + [item_doc("TOPPER", 50, 40, 30, 10, 4.0, placement="top")])
    add("shelf that is no floor", truck_doc(500, 240, 240, obstacles=[
        obstacle_doc("Shelf", 0, 0, 0, 120, 240, 60, "shelf", bears=True)]),
        freight + [item_doc("TOPPER", 50, 40, 30, 10, 4.0, placement="top")])
    add("areas to keep clear", truck_doc(600, 240, 240, obstacles=[
        obstacle_doc("Door swing", 540, 0, 0, 60, 240, 240, "keep_clear", solid=False),
        obstacle_doc("Vent", 0, 100, 180, 100, 40, 60, "keep_clear", solid=False)]), freight)
    add("everything at once", truck_doc(800, 244, 250, 6000, equipment="reefer", door_width=230, door_height=235,
                                        floor_load_limit=1500.0, front_support_x=90.0, rear_support_x=640.0,
                                        max_front_load=3000.0, max_rear_load=4000.0,
                                        obstacles=wells + [obstacle_doc("Reefer", 0, 42, 130, 50, 160, 120, "refrigeration_unit"),
                                                           obstacle_doc("Keep clear", 760, 0, 0, 40, 244, 250, "keep_clear", solid=False)]),
        freight + [item_doc("ICE", 60, 40, 40, 20, 10.0, category="Frozen", stop=1),
                   item_doc("MEAT", 80, 60, 30, 10, 22.0, category="Meat", stop=2, group="ORD-9")],
        {"mode": "delivery_stop", "equipment_rules": {"Frozen": ["reefer"]},
         "segregation": [["Frozen", "Meat", "distance", 80.0]], "stack_matrix": [["Meat", "*", False]],
         "zones": {"nose": [0.0, 300.0]}, "category_zones": {"Frozen": "nose"}, "keep_groups": True},
        [variant_doc(), variant_doc(by_stop=True), variant_doc(fill="items", by_stop=True),
         variant_doc("heaviest first", height_cap=0.75), variant_doc("densest first", orient="wall", by_group=True)])
    add("a given slab thickness", van, [box, crate], {}, [variant_doc(), variant_doc(fill="items")], slab=47.5)
    add("a very small slab", small, [box], {}, None, slab=5.0)
    # a deadline that has passed before the pass starts: the only one whose effect does not depend on speed
    add("deadline already passed", van, [box, crate, item_doc("HUGE", 900, 300, 300, 2, 10.0)], {},
        [variant_doc(), variant_doc(fill="items"), variant_doc(strict_priority=True, by_stop=True)], deadline=PASSED)
    add("door narrower than the trailer", truck_doc(500, 240, 240, door_width=200, door_height=190),
        [item_doc("WIDE", 220, 100, 100, 3, 50.0), item_doc("HIGH", 100, 100, 200, 3, 50.0), box])
    return C


def standing_cases() -> list[dict]:
    """Passes around freight that is already in place: a plan is made, its first part is kept
    as standing freight, and the rest is planned again around it."""
    out = []
    setups = [
        ("standing: plain", truck_doc(500, 240, 240, 5000),
         [item_doc("BOX", 60, 40, 40, 60, 12.0), item_doc("CRATE", 120, 80, 90, 6, 180.0, rotation="upright", max_load=200.0),
          item_doc("EXTRA", 50, 50, 50, 0, 8.0)], {}),
        ("standing: rules", truck_doc(600, 240, 240, floor_load_limit=1500.0,
                                      obstacles=[obstacle_doc("Deck", 0, 0, 0, 200, 240, 40, "raised_floor", bears=True, deck=True, max_load=2500.0)]),
         [item_doc("A", 80, 60, 50, 20, 30.0, category="Food", stop=2), item_doc("B", 60, 40, 40, 30, 10.0, category="Chem", stop=1),
          item_doc("C", 100, 100, 60, 6, 90.0, max_stack=2, same_sku_stack=True)],
         {"mode": "delivery_stop", "segregation": [["Food", "Chem", "distance", 50.0]]}),
        ("standing: no access", truck_doc(400, 220, 220),
         [item_doc("A", 70, 50, 40, 40, 11.0), item_doc("B", 45, 45, 45, 30, 0.0)], {"legacy": True}),
    ]
    for name, truck, items, options in setups:
        for v in (variant_doc(), variant_doc(fill="items"), variant_doc("tallest first", orient="tall")):
            first = run_variant(mk_truck(truck), [mk_item(d) for d in items], mk_opts(options), mk_variant(v))
            for share in (0.3, 0.7):
                keep = first.placements[: int(len(first.placements) * share)]
                kept: dict[int, int] = {}
                for p in keep:
                    kept[p.line] = kept.get(p.line, 0) + 1
                rest = [dict(d, quantity=max(0, d["quantity"] - kept.get(i, 0))) for i, d in enumerate(items)]
                if name.endswith("plain"):
                    rest[2]["quantity"] = 7
                    if share > 0.5:
                        rest[1]["quantity"] = 0     # a line that only stands: all of it is in place
                rows = [[p.line, p.unit, float(p.x), float(p.y), float(p.z), float(p.l), float(p.w), float(p.h)]
                        for p in keep]
                out.append(pack_case(f"{name} / {mk_variant(v).label} / {share}", truck, rest, options, v, standing=rows))
    # standing freight whose weight reaches the same unit below by two ways
    bridge_items = [item_doc("BASE", 100, 100, 50, 0, 80.0, max_load=400.0, rotation="fixed"),
                    item_doc("HALF", 50, 100, 50, 0, 30.0, rotation="fixed"),
                    item_doc("LID", 100, 100, 20, 2, 25.0, rotation="fixed"),
                    item_doc("BOX", 50, 50, 25, 30, 12.0)]
    bridge_rows = [[0, 1, 0.0, 0.0, 0.0, 100.0, 100.0, 50.0], [1, 1, 0.0, 0.0, 50.0, 50.0, 100.0, 50.0],
                   [1, 2, 50.0, 0.0, 50.0, 50.0, 100.0, 50.0], [2, 1, 0.0, 0.0, 100.0, 100.0, 100.0, 20.0],
                   [2, 2, 0.0, 0.0, 120.0, 100.0, 100.0, 20.0]]
    for v in (variant_doc(), variant_doc(fill="items")):
        for floor_limit in (None, 600.0):
            out.append(pack_case(f"standing: a bridge / {mk_variant(v).label} / {floor_limit}",
                                 truck_doc(300, 200, 220, floor_load_limit=floor_limit), bridge_items, {}, v,
                                 standing=bridge_rows))
    return out


# ----------------------------------------------------------------------------- generated scenarios
SIZES = [(60, 40, 40), (40, 30, 30), (50, 40, 30), (80, 60, 40), (30, 20, 20), (45, 35, 25), (60, 40, 20), (70, 50, 50),
         (35, 25, 15), (100, 60, 40), (55, 35, 35), (40, 40, 40), (121.92, 101.6, 127.0), (60.96, 40.64, 40.64),
         (120, 80, 100), (120, 100, 15), (139.7, 20.32, 86.36), (300, 15, 15), (33.3, 33.3, 33.3), (80, 80, 80)]
CATS = ["", "", "Food", "Chem", "Paper"]


def random_truck(rng: random.Random, weight_hint: float) -> dict:
    L = round(rng.uniform(220, 900), rng.choice([0, 1, 2]))
    W = round(rng.uniform(190, 255), rng.choice([0, 2]))
    H = round(rng.uniform(190, 280), rng.choice([0, 2]))
    t = truck_doc(L, W, H)
    if rng.random() < 0.45:
        t["max_weight"] = round(weight_hint * rng.uniform(0.25, 1.3), 1)
    if rng.random() < 0.3:
        t["door_width"] = round(W - rng.uniform(0, 40), 1)
        t["door_height"] = round(H - rng.uniform(0, 40), 1)
    if rng.random() < 0.2:
        t["floor_load_limit"] = float(rng.choice([250, 500, 1000, 2500]))
    if rng.random() < 0.3:
        t["equipment"] = rng.choice(["dry_van", "reefer"])
    obstacles = []
    if rng.random() < 0.25:
        x = round(L * rng.uniform(0.4, 0.7))
        bears = rng.random() < 0.6
        load = float(rng.choice([30, 120])) if bears and rng.random() < 0.5 else None
        obstacles.append(obstacle_doc("Left wheel well", x, 0, 0, 120, 28, 24, "wheel_well", bears=bears, max_load=load))
        obstacles.append(obstacle_doc("Right wheel well", x, W - 28, 0, 120, 28, 24, "wheel_well", bears=bears, max_load=load))
    if rng.random() < 0.2:
        deck_l = round(L * rng.uniform(0.15, 0.35))
        obstacles.append(obstacle_doc("Raised floor", 0, 0, 0, deck_l, W, rng.choice([20, 35.5]), "raised_floor",
                                      bears=True, deck=True, max_load=rng.choice([None, 800.0])))
    elif rng.random() < 0.2:
        obstacles.append(obstacle_doc("Reefer", 0, 30, H - 90, 45, W - 60, 90, "refrigeration_unit"))
    if rng.random() < 0.15:
        obstacles.append(obstacle_doc("", L - 50, 0, 0, 50, W, H, "keep_clear", solid=False))
    if rng.random() < 0.1:
        obstacles.append(obstacle_doc("Beam", round(L * 0.75), 0, H - 30, 15, W, 30, "beam"))
    t["obstacles"] = obstacles
    return t


def random_items(rng: random.Random, lines: int, units: int) -> list[dict]:
    out = []
    for n in range(lines):
        l, w, h = rng.choice(SIZES)
        if rng.random() < 0.25:
            l, w, h = (round(rng.uniform(15, 140), 1), round(rng.uniform(15, 110), 1), round(rng.uniform(8, 130), 2))
        q = max(0, int(rng.gauss(units / lines, units / lines / 2)))
        weight = 0.0 if rng.random() < 0.12 else round(l * w * h / 1e6 * rng.uniform(60, 400), 1)
        d = item_doc(f"SKU-{n + 1:02d}", l, w, h, q, weight, name=f"Item {n + 1}")
        r = rng.random()
        d["rotation"] = "any" if r < 0.5 else "upright" if r < 0.75 else "fixed" if r < 0.85 else None
        d["rotatable"] = rng.random() < 0.7
        d["stackable"] = rng.random() > 0.1
        d["priority"] = rng.choice([0, 0, 0, 1, 2])
        d["freight_type"] = rng.choice(["carton"] * 5 + ["pallet", "crate", "long", "appliance", "furniture", "irregular"])
        d["fragile"] = rng.random() < 0.1
        d["max_stack"] = rng.choice([None] * 6 + [1, 2, 3])
        d["max_load"] = rng.choice([None] * 6 + [0.0, 25.0, 150.0, 600.0])
        d["stop"] = rng.choice([None, None, 1, 2, 3])
        d["category"] = rng.choice(CATS)
        d["placement"] = rng.choice(["any"] * 8 + ["floor", "top"])
        d["same_sku_stack"] = rng.random() < 0.06
        d["max_stack_height"] = rng.choice([None] * 8 + [100.0, 160.0])
        d["min_support"] = rng.choice([None] * 8 + [0.5, 0.9, 1.0])
        d["up_axes"] = rng.choice([None] * 8 + [["height"], ["length", "width"], ["width"]])
        d["bears_load"] = rng.choice(["any"] * 8 + ["upright"])
        d["group"] = rng.choice(["", "", "ORD-1", "ORD-2", "ORD-3"])
        d["zone"] = rng.choice([""] * 9 + ["nose", "tail", "gone"])
        d["destination"] = rng.choice(["", "A", "B"])
        out.append(d)
    return out


def random_options(rng: random.Random, truck: dict) -> dict:
    o: dict = {"mode": rng.choice(MODES)}
    if rng.random() < 0.15:
        return {"legacy": True}
    if rng.random() < 0.3:
        o["min_support"] = rng.choice([0.5, 0.6, 0.9, 1.0])
    if rng.random() < 0.25:
        o["require_centered_support"] = False
    if rng.random() < 0.25:
        o["enforce_access"] = False
    if rng.random() < 0.4:
        o["reach_limit"] = rng.choice([None, 0.0, 30.0, 100.0])
    if rng.random() < 0.2:
        o["walk_width"] = rng.choice([0.0, 40.0, 120.0])
    if rng.random() < 0.3:
        o["weight_guard_ratio"] = rng.choice([None, 1.0, 2.5])
    if rng.random() < 0.3:
        o["enforce_stop_order"] = rng.choice([True, False])
    if rng.random() < 0.2:
        pairs = [(a, b) for a in ("Food", "Chem", "Paper", "", "*") for b in ("Food", "Chem", "Paper", "", "*")]
        o["stack_matrix"] = [[a, b, rng.random() < 0.4] for a, b in rng.sample(pairs, rng.randint(1, 5))]
    if rng.random() < 0.2:
        rules = []
        for _ in range(rng.randint(1, 2)):
            a, b = rng.sample(["Food", "Chem", "Paper"], 2)
            kind = rng.choice(["trailer", "distance", "distance"])
            rules.append([a, b, kind, 0.0 if kind == "trailer" else float(rng.choice([30, 80, 150]))])
        o["segregation"] = rules
    if rng.random() < 0.2:
        L = truck["length"]
        o["zones"] = {"nose": [0.0, round(L * rng.uniform(0.3, 0.5))], "tail": [round(L * rng.uniform(0.5, 0.7)), L + 50.0]}
        if rng.random() < 0.5:
            o["category_zones"] = {rng.choice(["Food", "Chem"]): rng.choice(["nose", "tail", "none"])}
    if rng.random() < 0.12:
        o["equipment_rules"] = {rng.choice(["Food", "Chem", "Paper"]): rng.choice([["reefer"], ["dry_van", "reefer"], []])}
    if rng.random() < 0.2:
        o["keep_groups"] = True
        if rng.random() < 0.4:
            o["split_groups"] = [rng.choice(["ORD-1", "ORD-2"])]
    return o


def random_variant(rng: random.Random, options: dict) -> dict:
    orient = rng.choice(["flat", "flat", "wall", "tall", "v1"])
    return variant_doc(rng.choice(list(STRATEGIES)), orient=orient, long_first=rng.random() < 0.7,
                       height_cap=rng.choice([1.0, 1.0, 1.0, 0.75, 0.5]), by_stop=rng.random() < 0.3,
                       fill=rng.choice(["points", "items"]), strict_priority=rng.random() < 0.2,
                       by_group=rng.random() < 0.2)


def fuzz_cases(count: int, seed: int) -> list[dict]:
    out = []
    for n in range(count):
        rng = random.Random(seed * 100003 + n)
        lines = rng.randint(1, 9)
        units = rng.choice([8, 25, 60, 60, 120, 250])
        items = random_items(rng, lines, units)
        if rng.random() < 0.15:
            ids = [d["item_id"] for d in items]
            sets = None
            if len(ids) >= 2:
                a, b = rng.sample(ids, 2)
                sets = [{"name": "Kit", "parts": [[a, 1], [b, rng.randint(1, 3)]]}]
        else:
            sets = None
        weight = sum(d["weight"] * d["quantity"] for d in items)
        truck = random_truck(rng, weight or 500.0)
        options = random_options(rng, truck)
        if sets and "legacy" not in options:
            options["sets"] = sets
        variant = random_variant(rng, options)
        slab = rng.choice([None, None, None, 30.0, 75.0])
        case = pack_case(f"generated {seed}-{n:03d}", truck, items, options, variant)
        if slab is not None:
            case["slab"] = slab
        out.append(case)
    return out


def large_cases() -> list[dict]:
    out = []
    van = manifest_truck("dry_van_53")
    for name, lines, options, variants in (
        ("realistic 1000", M.realistic(1000), {"mode": "max_volume"},
         [variant_doc(), variant_doc(fill="items"), variant_doc("largest base first", orient="tall")]),
        ("realistic 3000", M.realistic(3000), {"mode": "balanced"}, [variant_doc(), variant_doc("heaviest first")]),
        ("realistic 1500 no access", M.realistic(1500, seed=3), {"legacy": True},
         [variant_doc(fill="items"), variant_doc("tallest first", orient="v1", fill="items", long_first=False)]),
        ("parcels 2500", M.parcels(2500), {"mode": "max_items"},
         [variant_doc("smallest volume first"), variant_doc(fill="items")]),
        ("parcels 6000", M.parcels(6000), {"mode": "max_volume"}, [variant_doc()]),
    ):
        items = manifest_items(lines)
        for v in variants:
            out.append(pack_case(f"{name} / {mk_variant(v).label}", van, items, options, v))
    return out


# ----------------------------------------------------------------------------- the checker on plans with faults
def verify_case(name, truck, items, options, rows, with_items=True) -> dict:
    return {"name": name, "truck": truck, "items": items, "options": options, "placements": rows,
            "with_items": with_items}


def run_verify_case(case: dict, in_full: bool) -> dict:
    truck = mk_truck(case["truck"])
    items = [mk_item(d) for d in case["items"]]
    opts = mk_opts(case["options"])
    placements = mk_placements(case["placements"], items)
    return check_outputs(truck, placements, opts, items if case["with_items"] else None, True, in_full)


def rows_of(placements) -> list:
    return [[p.line, p.unit, float(p.x), float(p.y), float(p.z), float(p.l), float(p.w), float(p.h)] for p in placements]


def verify_cases() -> list[dict]:
    out = []
    rng = random.Random(77)
    sources = [c for c in rule_cases() if " / largest volume first, gap by gap" in c["name"]]
    sources += fuzz_cases(40, 9)
    for c in sources:
        truck = mk_truck(c["truck"])
        items = [mk_item(d) for d in c["items"]]
        res = run_variant(truck, items, mk_opts(c["options"]), mk_variant(c["variant"]), slab=c.get("slab"))
        rows = rows_of(res.placements)
        if not rows:
            continue
        base = c["name"].split(" / ")[0]
        options = c["options"]
        # the plan loaded in another order
        shuffled = list(rows)
        rng.shuffle(shuffled)
        out.append(verify_case(f"{base}: shuffled", c["truck"], c["items"], options, shuffled))
        out.append(verify_case(f"{base}: back to front", c["truck"], c["items"], options, rows[::-1], False))
        # mirrored across the trailer
        W = truck.width
        out.append(verify_case(f"{base}: mirrored", c["truck"], c["items"], options,
                               [[r[0], r[1], r[2], W - (r[3] + r[6]), r[4], r[5], r[6], r[7]] for r in rows]))
        # units moved, turned, lifted and dropped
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
            elif k < 0.30:
                r[5], r[6] = r[6], r[5]
        keep = [r for r in broken if rng.random() > 0.12]
        out.append(verify_case(f"{base}: disturbed", c["truck"], c["items"], options, keep))
        # the same faults, judged by other rules
        other = dict(options)
        other.pop("legacy", None)
        other.update({"mode": "delivery_stop", "enforce_access": True, "reach_limit": 20.0, "keep_groups": True,
                      "weight_guard_ratio": 1.0, "min_support": 0.9})
        out.append(verify_case(f"{base}: disturbed, strict rules", c["truck"], c["items"], other, keep))

    # an arrangement with no workable loading order: each of the four must go in before another
    ring_items = [item_doc("POST", 50, 50, 300, 1, 40.0, rotation="fixed"), item_doc("STEP", 50, 100, 50, 1, 20.0, rotation="fixed", stop=1),
                  item_doc("PLANK", 200, 50, 50, 1, 30.0, rotation="fixed", stop=2), item_doc("CAP", 50, 100, 50, 1, 10.0, rotation="fixed"),
                  item_doc("SPARE", 40, 40, 40, 3, 5.0)]
    ring = [[0, 1, 100.0, 0.0, 0.0, 50.0, 50.0, 300.0], [1, 1, 150.0, 0.0, 0.0, 50.0, 100.0, 50.0],
            [2, 1, 0.0, 50.0, 50.0, 200.0, 50.0, 50.0], [3, 1, 0.0, 0.0, 100.0, 50.0, 100.0, 50.0]]
    spare = [[4, 1, 250.0, 0.0, 0.0, 40.0, 40.0, 40.0], [4, 2, 250.0, 100.0, 0.0, 40.0, 40.0, 40.0],
             [4, 3, 0.0, 150.0, 0.0, 40.0, 40.0, 40.0]]
    for label, rows in (("ring", ring), ("ring and more", spare[:2] + ring + spare[2:]), ("ring reversed", ring[::-1])):
        for options in ({}, {"mode": "delivery_stop"}, {"enforce_access": False}):
            out.append(verify_case(f"no workable order: {label} {options}", truck_doc(300, 200, 320), ring_items,
                                   options, rows))
    # freight on structures that carry nothing, or less than is put on them
    for bears, max_load in ((False, None), (True, 30.0), (True, 500.0), (True, None)):
        wells = [obstacle_doc("Left wheel well", 100, 0, 0, 150, 30, 25, "wheel_well", bears=bears, max_load=max_load),
                 obstacle_doc("", 100, 170, 0, 150, 30, 25, "wheel_well", bears=bears, max_load=max_load),
                 obstacle_doc("Deck", 300, 0, 0, 100, 200, 40, "raised_floor", bears=True, deck=True, max_load=max_load)]
        well_items = [item_doc("HEAVY", 60, 30, 30, 4, 45.0, rotation="fixed"), item_doc("LIGHT", 60, 30, 30, 4, 5.0, rotation="fixed"),
                      item_doc("FLOOR", 80, 80, 40, 2, 100.0, placement="floor"), item_doc("TOP", 40, 40, 20, 2, 3.0, placement="top")]
        rows = [[0, 1, 100.0, 0.0, 25.0, 60.0, 30.0, 30.0], [1, 1, 160.0, 0.0, 25.0, 60.0, 30.0, 30.0],
                [0, 2, 100.0, 0.0, 55.0, 60.0, 30.0, 30.0], [0, 3, 120.0, 170.0, 25.0, 60.0, 30.0, 30.0],
                [1, 2, 0.0, 60.0, 0.0, 60.0, 30.0, 30.0], [2, 1, 300.0, 0.0, 40.0, 80.0, 80.0, 40.0],
                [2, 2, 300.0, 100.0, 40.0, 80.0, 80.0, 40.0], [3, 1, 300.0, 0.0, 80.0, 40.0, 40.0, 20.0],
                [3, 2, 0.0, 100.0, 0.0, 40.0, 40.0, 20.0], [0, 4, 390.0, 0.0, 0.0, 60.0, 30.0, 30.0],
                [1, 3, 200.0, 10.0, 10.0, 60.0, 30.0, 30.0], [1, 4, 260.0, 60.0, 0.0, 60.0, 30.0, 30.0]]
        for options in ({}, {"reach_limit": 10.0, "walk_width": 100.0}):
            out.append(verify_case(f"on structures: bears={bears} max_load={max_load} {options}",
                                   truck_doc(450, 200, 200, floor_load_limit=800.0, obstacles=wells), well_items, options, rows))

    # arrangements that were never planned: boxes dropped at random
    for n in range(60):
        rng = random.Random(5000 + n)
        items = random_items(rng, rng.randint(2, 6), 40)
        for d in items:
            d["quantity"] = max(d["quantity"], 1)
        truck = random_truck(rng, 2000.0)
        options = random_options(rng, truck)
        options.pop("legacy", None)
        if rng.random() < 0.5:
            ids = [d["item_id"] for d in items]
            a, b = rng.sample(ids, 2)
            options["sets"] = [{"name": "Kit", "parts": [[a, 1], [b, 2]]}]
        engine_items = [mk_item(d) for d in items]
        rows, tops, units = [], [], {}
        for _ in range(rng.randint(1, 45)):
            line = rng.randrange(len(items))
            it = engine_items[line]
            dims = rng.choice(it.orientations())
            if rng.random() < 0.05:
                dims = (dims[2], dims[0], dims[1])
            units[line] = units.get(line, 0) + 1
            if tops and rng.random() < 0.55:
                bx, by, bz = rng.choice(tops)
                x, y, z = bx + rng.choice([0.0, 0.0, 5.0, -10.0]), by + rng.choice([0.0, 0.0, 7.5]), bz
            else:
                x = round(rng.uniform(0, max(1.0, truck["length"] - dims[0])), rng.choice([0, 1]))
                y = rng.choice([0.0, round(rng.uniform(0, max(1.0, truck["width"] - dims[1])), 1)])
                z = 0.0
            rows.append([line, units[line], float(x), float(y), float(z), float(dims[0]), float(dims[1]), float(dims[2])])
            tops.append((x, y, z + dims[2]))
        out.append(verify_case(f"dropped at random {n:02d}", truck, items, options, rows, rng.random() < 0.8))
    return out


# ----------------------------------------------------------------------------- the data model on its own
def model_reference() -> dict:
    rng = random.Random(4242)
    data: dict = {}
    items = random_items(rng, 120, 500)
    for n in range(80):
        l, w, h = (rng.choice([10.0, 12.5, 40.0, 40.64, 101.6, 33.3, 7.0, 250.0, 0.5, 1e-3, 1234.5678]) for _ in range(3))
        items.append(item_doc(f"D-{n}", l, w, h, 1, 1.0, rotation=rng.choice(["any", "any", "upright", "fixed"])))
    for n in range(120):
        items.append(item_doc(f"R-{n}", rng.uniform(1, 400), rng.uniform(1, 400), rng.uniform(1, 400), 1, 1.0,
                              rotation=rng.choice(["any", "any", "upright"])))
    rows = []
    for d in items:
        it = mk_item(d)
        rows.append({
            "item": d, "volume": it.volume, "rotation_mode": it.rotation_mode, "top_load_limit": it.top_load_limit,
            "orientations": [list(map(float, o)) for o in it.orientations()],
            "v1_orientations": [list(map(float, o)) for o in PK._v1_orientations(it)],
            "strategy_keys": {name: [float(x) for x in key(it)] for name, key in STRATEGIES.items()},
        })
    data["items"] = clean(rows)

    variants = []
    for n in range(150):
        v = random_variant(rng, {})
        v["height_cap"] = rng.choice([1.0, 0.75, 0.5, 0.125, 0.995, 0.005, 0.335])
        variants.append([v, mk_variant(v).label])
    variants.append([variant_doc(), Variant().label])
    data["variants"] = variants

    data["slab_size"] = []
    for n in range(40):
        its = random_items(rng, rng.randint(0, 7), rng.choice([0, 5, 50]))
        data["slab_size"].append([its, float(slab_size([mk_item(d) for d in its]))])

    trucks = []
    for n in range(40):
        t = random_truck(rng, 1000.0)
        if n % 4 == 0:
            t["door_width"] = t["width"] + 10.0
            t["door_height"] = t["height"] - 1.0
        tr = mk_truck(t)
        trucks.append([t, float(tr.volume), float(tr.usable_volume), float(tr.door_w), float(tr.door_h),
                       [[float(o.x2), float(o.y2), float(o.z2), float(o.volume)] for o in tr.obstacles]])
    tiny = truck_doc(100, 100, 100, obstacles=[obstacle_doc("Fill", 0, 0, 0, 200, 100, 100)])
    tr = mk_truck(tiny)
    trucks.append([tiny, float(tr.volume), float(tr.usable_volume), float(tr.door_w), float(tr.door_h),
                   [[float(o.x2), float(o.y2), float(o.z2), float(o.volume)] for o in tr.obstacles]])
    data["trucks"] = trucks

    option_rows = []
    probe = [mk_item(item_doc("Z1", 1, 1, 1, zone="own", category="Food")), mk_item(item_doc("Z2", 1, 1, 1, category="Food")),
             mk_item(item_doc("Z3", 1, 1, 1, category="Chem")), mk_item(item_doc("Z4", 1, 1, 1))]
    names = ["Food", "Chem", "Paper", "", "*", "Other"]
    for n in range(60):
        o = random_options(rng, truck_doc(600, 240, 240))
        opts = mk_opts(o)
        option_rows.append({
            "options": o, "has_rules": opts.has_rules, "stop_order": opts.stop_order, "mode": opts.mode,
            "min_support": opts.min_support, "require_centered_support": opts.require_centered_support,
            "enforce_access": opts.enforce_access, "reach_limit": opts.reach_limit,
            "weight_guard_ratio": opts.weight_guard_ratio,
            "may_stack": [[a, b, opts.may_stack(a, b)] for a in names for b in names],
            "zone_of": [opts.zone_of(it) for it in probe],
        })
    data["options"] = option_rows
    d = PackOptions()
    data["defaults"] = {"mode": d.mode, "min_support": d.min_support, "require_centered_support": d.require_centered_support,
                        "enforce_access": d.enforce_access, "reach_limit": d.reach_limit, "walk_width": d.walk_width,
                        "weight_guard_ratio": d.weight_guard_ratio, "cog_target": d.cog_target,
                        "enforce_stop_order": d.enforce_stop_order, "time_limit": d.time_limit,
                        "max_alternatives": d.max_alternatives, "strategies": d.strategies,
                        "tip_free_ratio": d.tip_free_ratio, "tip_lean_ratio": d.tip_lean_ratio,
                        "keep_groups": d.keep_groups, "handling": dataclasses.asdict(d.handling)}

    errors = []
    for o in ({"mode": "fastest"}, {"mode": ""}, {"min_support": 0.0}, {"min_support": 1.01}, {"min_support": -1.0},
              {"reach_limit": -1.0}, {"weight_guard_ratio": 0.0}, {"weight_guard_ratio": -2.0}, {"cog_target": 1.5},
              {"cog_target": -0.1}, {"segregation": [["A", "B", "nearby", 0.0]]},
              {"segregation": [["A", "B", "it's", 0.0]]}, {"segregation": [["A", "B", "distance", -5.0]]},
              {"zones": {"nose": [100.0, 100.0]}}, {"zones": {"it's": [-1.0, 10.0]}}, {"zones": {"back": [300.0, 200.0]}},
              {"sets": [{"name": "Empty", "parts": []}]}, {"sets": [{"name": "Zero", "parts": [["A", 0]]}]},
              {"sets": [{"name": "Twice", "parts": [["A", 1], ["A", 2]]}]},
              {"sets": [{"name": "One", "parts": [["A", 1]]}, {"name": "Two \"quoted\"", "parts": [["B", 1], ["A", 2]]}]},
              {"mode": "nope", "min_support": 5.0}, {"min_support": 5.0, "cog_target": 9.0},
              {"zones": {"ok": [0.0, 5.0], "bad": [9.0, 3.0]}, "segregation": [["A", "B", "distance", -1.0]]}):
        try:
            mk_opts(o)
            raise AssertionError(o)
        except ValueError as e:
            errors.append([o, str(e)])
    data["errors"] = errors

    lengths = [0.0, 0.04, 0.05, 0.5, 1.0, 2.54, 2.5, 3.5, 25.4, 30.48, 99.95, 100.0, 121.92, 127.0, 0.127, 1234.567,
               1e6, 1.5e7, 0.00001, 12.7, 101.6, 60.96, 40.64, 33.3, 250.0, 1e-5, 123456.7, 1234567.0, 0.0001234]
    lengths += [round(rng.uniform(0, 500), rng.choice([0, 1, 2, 3])) for _ in range(80)]
    data["formats"] = [[x, I.fmt_length(x), I.fmt_length(x, "in"), I.fmt_size(x), I.fmt_size(x, "in"), I._num(x)]
                       for x in lengths]

    together = []
    for n in range(80):
        its = random_items(rng, rng.randint(1, 8), 30)
        engine_items = [mk_item(d) for d in its]
        loaded = {i: rng.choice([0, 0, d["quantity"], max(0, d["quantity"] - 1), d["quantity"] + 2, 1, 3])
                  for i, d in enumerate(its) if rng.random() < 0.8}
        first_step = {i: rng.randint(1, 50) for i in loaded if rng.random() < 0.9} if rng.random() < 0.8 else None
        if rng.random() < 0.1:
            first_step = {}
        exempt = [g for g in ("ORD-1", "ORD-2") if rng.random() < 0.2]
        ids = [d["item_id"] for d in its]
        sets = []
        if len(ids) >= 2:
            pool = list(ids)
            rng.shuffle(pool)
            while len(pool) >= 2 and len(sets) < 2:
                a, b = pool.pop(), pool.pop()
                sets.append({"name": f"Set {len(sets) + 1}", "parts": [[a, rng.randint(1, 2)], [b, rng.randint(1, 4)]]})
        product_sets = tuple(ProductSet(s["name"], tuple((a, k) for a, k in s["parts"])) for s in sets)
        together.append({
            "items": its, "loaded": [[k, v] for k, v in loaded.items()],
            "first_step": None if first_step is None else [[k, v] for k, v in first_step.items()],
            "exempt": exempt, "sets": sets,
            "incomplete_groups": [list(g) for g in V.incomplete_groups(engine_items, loaded, first_step, frozenset(exempt))],
            "set_counts": [[s.name, [[k, v] for k, v in have.items()], complete]
                           for s, have, complete in V.set_counts(product_sets, engine_items, loaded)],
            "incomplete_sets": [[s.name, step, detail]
                                for s, step, detail in V.incomplete_sets(product_sets, engine_items, loaded, first_step)],
        })
    data["together"] = together

    expanded = []
    for n in range(12):
        its = random_items(rng, rng.randint(1, 7), 20)
        engine_items = [mk_item(d) for d in its]
        for name, key in STRATEGIES.items():
            expanded.append([its, name, [[it.item_id, unit] for it, unit in PK._expand(engine_items, key)]])
    data["expand"] = expanded
    return data


# ----------------------------------------------------------------------------- main
def write(name: str, value) -> None:
    OUT.mkdir(parents=True, exist_ok=True)
    path = OUT / name
    path.write_text(json.dumps(value, ensure_ascii=False, separators=(",", ":")) + "\n", encoding="utf-8", newline="\n")
    print(f"written {path.name}: {path.stat().st_size / 1e6:.2f} MB")


def run_all(title: str, cases: list[dict], detail: bool) -> list[dict]:
    t0 = time.perf_counter()
    out = []
    for c in cases:
        t1 = time.perf_counter()
        c["expected"] = run_pack_case(c, detail)
        if time.perf_counter() - t1 > 20:
            print(f"   {c['name']}: {time.perf_counter() - t1:.0f} s, {len(c['expected']['placements'])} placed")
        out.append(c)
    units = sum(len(c["expected"]["placements"]) for c in out)
    print(f"{title}: {len(out)} cases, {units} placements, {time.perf_counter() - t0:.0f} s")
    return out


def main() -> int:
    only = set(sys.argv[1:])

    def wanted(name: str) -> bool:
        return not only or name in only

    if wanted("models"):
        write("models.json", model_reference())
    if wanted("named"):
        write("packer_named.json", run_all("named", named_cases(), False))
    if wanted("rules"):
        write("packer_rules.json", run_all("rules", rule_cases() + standing_cases(), True))
    if wanted("fuzz"):
        write("packer_generated.json", run_all("generated", fuzz_cases(260, 1), False))
    if wanted("large"):
        write("packer_large.json", run_all("large", large_cases(), False))
    if wanted("verify"):
        cases = verify_cases()
        for n, c in enumerate(cases):
            # every fourth plan carries its texts and its re-sequenced check in full, the others a digest
            c["expected"] = run_verify_case(c, n % 4 == 0)
        write("verify_faults.json", cases)
        print(f"verify: {len(cases)} cases")
    return 0


if __name__ == "__main__":
    sys.exit(main())
