"""Reference results for the planner, the second checker and the preset tables.

Run with the original application's interpreter and its ``src`` on the path:

    PYTHONPATH=../WarehouseCubeApp/src ../WarehouseCubeApp/.venv/Scripts/python.exe parity/make_core_planner_golden.py [part ...]

Writes ``src/test/resources/golden/core/planner_*.json``. Parts: constants, num, settings, trucks,
lines, summary, hash, options, checks, build, plans, check, orientations (all when none is named).

Outcomes are recorded as ``{"result": ...}``, ``{"plan_error": message}`` (a refusal with a message
for the user), ``{"value_error": message}`` (a refusal by the engine) or ``{"crash": type}`` (the
function fails in a way it does not handle, including a value the interpreter itself cannot convert;
the other implementation must fail too, the kind of failure is not compared).

**Searches and the clock.** ``plan_truck`` runs searches with a time limit. A result is only a
reference when the clock had no hand in it. That is guaranteed, and checked for every single plan
case by ``checked_plan`` below, as follows:

* Every case sets ``time_limit_s`` far above what the search needs (600 s for the one-stage modes,
  1500 s for Maximum Cube). The engine stops trying loading strategies after 70 % of a stage's
  limit; the script requires ``variants_run == variants_total`` (nothing was skipped), no freight
  left behind for the reason ``time``, and a total run time below 40 % of the smallest stage limit.
* The stage that tries other loading orders (Maximum Cube only) loops until its time is up, until
  200 rounds are done, or until everything is loaded (objectives ``max_volume``/``max_items``).
  The cases are small, so 200 rounds take a few seconds of a 450 s stage: the script requires that
  the stage ended by the round cap or by the "everything is loaded" exit, never by the clock, by
  counting the rounds reported through ``progress``.
* Every plan case is run twice and both runs must give the same document (run times and the random
  plan id aside).

What this cannot cover: a search that is cut short by the clock (strategies "not reached in time",
the reason ``time`` produced by a real time-out, the order loop ending because its stage time is
over) and the ``fraction`` of the progress events of the order loop, which is computed from the
clock. The ``time`` reason and its warning are covered through ``build_plan``/``check_plan`` with
given rows instead.
"""

from __future__ import annotations

import copy
import dataclasses
import hashlib
import json
import random
import re
import sys
import time
import traceback
from pathlib import Path

ORIGINAL = Path(__file__).resolve().parents[2] / "WarehouseCubeApp"
sys.path.insert(0, str(ORIGINAL / "tests"))

import manifests as M  # noqa: E402

from wcapp import checks as C  # noqa: E402
from wcapp import planner as P  # noqa: E402
from wcapp import website_presets as W  # noqa: E402

OUT = Path(__file__).resolve().parents[1] / "src" / "test" / "resources" / "golden" / "core"
ROWS_IN_FULL = 24


def write(name: str, doc) -> None:
    OUT.mkdir(parents=True, exist_ok=True)
    text = json.dumps(doc, separators=(",", ":"))
    (OUT / f"planner_{name}.json").write_text(text, encoding="utf-8")
    print(f"planner_{name}.json  {len(text) / 1e6:.2f} MB")


def outcome(fn, *args, **kw) -> dict:
    try:
        return {"result": fn(*args, **kw)}
    except P.PlanError as e:
        return {"plan_error": str(e)}
    except ValueError as e:
        # a refusal that the code raises itself carries a message for the user; a number that the
        # interpreter could not convert is a failure like any other
        raised = (traceback.extract_tb(e.__traceback__)[-1].line or "").lstrip().startswith("raise ")
        return {"value_error": str(e)} if raised else {"crash": type(e).__name__}
    except Exception as e:  # noqa: BLE001
        return {"crash": type(e).__name__}


def digest(value) -> str:
    return hashlib.sha1(json.dumps(value).encode()).hexdigest()


def truck_doc(t) -> dict:
    d = dataclasses.asdict(t)
    d["equipment"] = str(t.equipment)      # the kind of equipment is text; a preset that is a number is its text
    d["obstacles"] = [dataclasses.asdict(o) for o in t.obstacles]
    return d


def item_doc(it) -> dict:
    d = dataclasses.asdict(it)
    d["up_axes"] = None if it.up_axes is None else list(it.up_axes)
    return d


def options_doc(o) -> dict:
    return {"mode": o.mode, "min_support": o.min_support, "require_centered_support": o.require_centered_support,
            "enforce_access": o.enforce_access, "reach_limit": o.reach_limit, "walk_width": o.walk_width,
            "weight_guard_ratio": o.weight_guard_ratio, "cog_target": o.cog_target,
            "enforce_stop_order": o.enforce_stop_order, "time_limit": o.time_limit,
            "max_alternatives": o.max_alternatives, "strategies": o.strategies,
            "stack_matrix": [[a, b, ok] for (a, b), ok in o.stack_matrix.items()], "keep_groups": o.keep_groups}


NAN, INF = float("nan"), float("inf")
ODD = [None, "", 0, 1, -1, 2, 2.5, -0.0, 0.0, True, False, "12", " 12.5 ", "1e3", "1_000", "1__0", "_1", "1_", "abc",
       "12abc", "inf", "-Infinity", "nan", "NaN", NAN, INF, -INF, [], [1], ["a", "b"], {}, {"a": 1}, "\u0663\u0664",
       "1,5", "0x10", ".5", "5.", "+.5e-3", "1e", "e5", "-", "+", " ", "\t7\n", "\uff17", 10 ** 30, -10 ** 25,
       10 ** 400, "1 000", "1\u00a0", "\u00a05", "1d", "1f", "0b1", "Inf", "INFINITY", "infinit", "nan(1)", "--1",
       "1.2.3", "1e5_0", "1e_5", "it's", 'say "hi"', "a\nb", "\u00e9", "5e-324", "1e309", "-1e309", 1e300, 1e-7,
       123456789012345678, 3.0, -7.0, 1e22, "007", "-0", "+3", " -3 ", "3.0", "1_0.5_0e1_0", "\x1f8\x1c", "0.1",
       100000, 100001, 3000, 3000.01, 0.2, 0.19999, 1800, 1800.5, 200, 201, 0.5, 0.49, 1.0, 1.01,
       "both 'single' and \"double\"", "tab\there", "\u200b", "\U0001f600", "\x7f", "back\\slash"]


# --------------------------------------------------------------------------------------------- constants
def part_constants() -> None:
    write("constants", {
        "presets": {"IN": W.IN, "LB": W.LB, "TRAILER_PRESETS": W.TRAILER_PRESETS, "PRESET_KEYS": W.PRESET_KEYS,
                    "PRESETS_BY_KEY": W.PRESETS_BY_KEY, "FREIGHT_TYPES": W.FREIGHT_TYPES, "ROTATIONS": W.ROTATIONS,
                    "MODES": W.MODES},
        "planner": {"FREIGHT_TYPE_KEYS": P.FREIGHT_TYPE_KEYS, "ROTATION_KEYS": list(P.ROTATION_KEYS),
                    "AXES": list(P.AXES), "STRUCTURE_KINDS": P.STRUCTURE_KINDS, "SEARCH_MODES": P.SEARCH_MODES,
                    "SEARCH_MODE_KEYS": P.SEARCH_MODE_KEYS, "OBJECTIVES": P.OBJECTIVES,
                    "DEFAULT_SETTINGS": P.DEFAULT_SETTINGS, "MAX_TIME_LIMIT_S": P.MAX_TIME_LIMIT_S,
                    "UNPLACED_REASONS": P.UNPLACED_REASONS, "TRUCK_DEFAULTS": P.TRUCK_DEFAULTS,
                    "TRUCK_NUMBERS": list(P._TRUCK_NUMBERS), "STRUCTURE_NUMBERS": list(P._STRUCTURE_NUMBERS),
                    "TRUCK_LABELS": P._TRUCK_LABELS, "LINE_DEFAULTS": P.LINE_DEFAULTS,
                    "MAX_DIMENSION_CM": P.MAX_DIMENSION_CM, "MAX_WEIGHT_KG": P.MAX_WEIGHT_KG,
                    "MAX_UNITS_PER_LINE": P.MAX_UNITS_PER_LINE, "MAX_UNITS": P.MAX_UNITS,
                    "HASH_LINE_FIELDS": P._HASH_LINE_FIELDS, "HASH_TRUCK_FIELDS": P._HASH_TRUCK_FIELDS,
                    "CHECKS": [[k, label, list(codes)] for k, label, codes in P._CHECKS],
                    "TOL": C.TOL},
    })


# --------------------------------------------------------------------------------------------- _num
def part_num() -> None:
    cases = []
    for v in ODD:
        cases.append({"value": v, "one": outcome(P._num, copy.deepcopy(v))})
        for d in (0, 0.75, "x"):
            cases.append({"value": v, "default": d, "two": outcome(P._num, copy.deepcopy(v), d)})
    write("num", {"cases": cases})


# --------------------------------------------------------------------------------------------- settings
def settings_cases() -> list[dict]:
    hand = [None, {}, {"mode": "quick"}, {"mode": "max_cube", "time_limit_s": 300}, {"mode": "fast"}, {"mode": None},
            {"mode": 5}, {"mode": ["quick"]}, {"objective": "nonsense"}, {"objective": None}, {"objective": 1.5},
            {"time_limit_s": 0.1}, {"time_limit_s": 0.2}, {"time_limit_s": 1800}, {"time_limit_s": 1801},
            {"time_limit_s": "30"}, {"time_limit_s": "abc"}, {"time_limit_s": True}, {"time_limit_s": ""},
            {"time_limit_s": [1]}, {"time_limit_s": {"a": "b"}}, {"time_limit_s": NAN}, {"time_limit_s": "it's"},
            {"min_support": 0.4}, {"min_support": 0.5}, {"min_support": 1}, {"min_support": 1.01}, {"min_support": ""},
            {"min_support": None}, {"min_support": "0.8"}, {"min_support": "x"}, {"min_support": False},
            {"reach_limit_cm": -1}, {"reach_limit_cm": None}, {"reach_limit_cm": ""}, {"reach_limit_cm": 0},
            {"reach_limit_cm": "75"}, {"reach_limit_cm": INF},
            {"weight_guard_ratio": 0}, {"weight_guard_ratio": -2}, {"weight_guard_ratio": None},
            {"weight_guard_ratio": "2"}, {"weight_guard_ratio": []},
            {"require_centered_support": 0, "enforce_access": "", "keep_orders_together": "yes",
             "enforce_stop_order": 1, "auto_allocate": [0]},
            {"planning": "multi"}, {"planning": "both"}, {"planning": None}, {"planning": 1},
            {"max_trucks": 0}, {"max_trucks": -5}, {"max_trucks": 1.9}, {"max_trucks": 199.99}, {"max_trucks": 5000},
            {"max_trucks": "7"}, {"max_trucks": None}, {"max_trucks": ""}, {"max_trucks": "many"},
            {"max_trucks": True}, {"max_trucks": 1e300}, {"max_trucks": 10 ** 30},
            {"stack_rules": None}, {"stack_rules": []}, {"stack_rules": ""}, {"stack_rules": {}},
            {"stack_rules": [{"lower": "Glass", "upper": "Steel"}]},
            {"stack_rules": [{"lower": " Glass ", "upper": "Steel\t", "allowed": 1},
                             {"lower": "", "upper": "x"}, {"lower": None, "upper": None}, {"lower": 5, "upper": 2.5},
                             {"lower": True, "upper": ["a"]}, {"lower": "a", "upper": "b", "allowed": "",
                                                               "extra": 1}, {}]},
            {"stack_rules": [{"lower": "A", "upper": "B", "allowed": True}, {"lower": "A", "upper": "B"}]},
            {"stack_rules": ["Glass"]}, {"stack_rules": [None]}, {"stack_rules": "abc"}, {"stack_rules": 5},
            {"stack_rules": {"lower": "a"}}, {"stack_rules": [[1, 2]]},
            {"auto_truck_id": "t-1"}, {"auto_truck_id": 5}, {"auto_truck_id": {"x": [1, 2.0]}},
            {"unknown": 1, "mode": "quick", "another": None},
            {"mode": "quick", "objective": "min_length", "time_limit_s": 12.5, "min_support": 0.9,
             "require_centered_support": False, "enforce_access": False, "reach_limit_cm": 80,
             "weight_guard_ratio": 2, "keep_orders_together": True, "enforce_stop_order": True,
             "stack_rules": [{"lower": "General", "upper": "Grocery", "allowed": False}], "planning": "multi",
             "auto_allocate": True, "auto_truck_id": "t-9", "max_trucks": 3}]
    hand += [{"objective": m} for m in P.MODES] + [{"mode": m} for m in P.SEARCH_MODE_KEYS]
    rng = random.Random(1)
    pools = {
        "mode": ["quick", "balanced", "max_cube", "quick", "balanced", "QUICK", None, 1],
        "time_limit_s": [None, None, "", 0.2, 5, 60, 600, 1800, "45", "x", 0, 2000, True, 3.5],
        "objective": list(P.MODES) + ["volume", None],
        "min_support": [0.75, 0.5, 1, 1.0, "0.6", None, "", 0.3, 2, "a", 0.999],
        "require_centered_support": [True, False, 0, 1, "", "no", None],
        "enforce_access": [True, False, None, "x"],
        "reach_limit_cm": [60.0, None, "", 0, 100, "80", -1, "far"],
        "weight_guard_ratio": [1.5, None, "", 1, "3", 0, -1, {}],
        "keep_orders_together": [False, True, 1, None],
        "enforce_stop_order": [False, True, "1", 0.0],
        "stack_rules": [[], None, [{"lower": "A", "upper": "B", "allowed": True}],
                        [{"lower": "A", "upper": "B"}, {"lower": "B", "upper": "A", "allowed": 1}],
                        [{"lower": " x", "upper": ""}], "bad", [3]],
        "planning": ["single", "multi", "single", "x", None],
        "auto_allocate": [False, True, None, 2],
        "auto_truck_id": [None, "t-1", 7],
        "max_trucks": [20, 1, 0, 200, 201, "5", None, 2.7, "x", -3],
    }
    generated = []
    for _ in range(320):
        keys = [k for k in pools if rng.random() < 0.3]
        generated.append({k: rng.choice(pools[k]) for k in keys})
    return hand + generated


def part_settings() -> None:
    cases = []
    for raw in settings_cases():
        cases.append({"raw": raw, "out": outcome(P.normalize_settings, copy.deepcopy(raw))})
    write("settings", {"cases": cases})


# --------------------------------------------------------------------------------------------- trucks
WELL = {"name": "Wheel well", "kind": "wheel_well", "x_cm": 300, "y_cm": 0, "z_cm": 0, "length_cm": 150,
        "width_cm": 40, "height_cm": 35}
DECK = {"name": "Deck", "kind": "raised_floor", "x_cm": 0, "y_cm": 0, "z_cm": 0, "length_cm": 200, "width_cm": 243.84,
        "height_cm": 30, "bears_load": True, "is_floor": True, "max_load_kg": 2000}
SHELF = {"name": "", "kind": "shelf", "x_cm": 0, "y_cm": 0, "z_cm": 120, "length_cm": 100, "width_cm": 60,
         "height_cm": 5, "bears_load": 1, "max_load_kg": "150"}
CLEAR = {"name": "Walkway", "kind": "keep_clear", "x_cm": 600, "y_cm": 100, "z_cm": 0, "length_cm": 100,
         "width_cm": 40, "height_cm": 200}


def truck_cases() -> list[dict]:
    hand = [None, {}, M.truck(), M.truck("pup_28"), M.truck("box_26"),
            {"length_cm": 0, "width_cm": 200, "height_cm": 200}, {"length_cm": -5, "width_cm": "", "height_cm": None},
            {"length_cm": "abc", "width_cm": "200", "height_cm": " 2.5e2 "},
            M.truck(door_width_cm=999), M.truck(door_height_cm=999), M.truck(door_width_cm=0, door_height_cm=-1),
            M.truck(max_payload_kg=0), M.truck(max_payload_kg=-1), M.truck(max_payload_kg=None),
            M.truck(max_front_kg=0, max_rear_kg=-3, floor_limit_kg_m2=0),
            M.truck(clearance_top_cm=-1), M.truck(clearance_top_cm=274.32), M.truck(clearance_top_cm=300),
            M.truck(clearance_rear_cm=-0.5), M.truck(clearance_rear_cm=1600.2), M.truck(clearance_rear_cm="x"),
            M.truck(clearance_top_cm=None, clearance_rear_cm=""), M.truck(clearance_top_cm=40, clearance_rear_cm=100),
            M.truck(front_support_cm=100), M.truck(rear_support_cm=1200),
            M.truck(front_support_cm=100, rear_support_cm=1200, max_front_kg=8000, max_rear_kg=15000),
            M.truck(front_support_cm=1200, rear_support_cm=100), M.truck(front_support_cm=-1, rear_support_cm=100),
            M.truck(front_support_cm=0, rear_support_cm=0), M.truck(front_support_cm=0, rear_support_cm=1),
            M.truck(axle_count=2), M.truck(axle_count="3"), M.truck(axle_count=2.9), M.truck(axle_count="2.0"),
            M.truck(axle_count=""), M.truck(axle_count=True), M.truck(axle_count=[2]), M.truck(axle_count="x"),
            M.truck(axle_count=NAN), M.truck(axle_count=INF), M.truck(axle_count=10 ** 20), M.truck(axle_count=1e30),
            M.truck(axle_count=" 4 "), M.truck(axle_count="1_0"), M.truck(axle_count=-0.5),
            M.truck(id=5, name=None, note=2.5), M.truck(id=None, name=["a"], note={"k": "v"}),
            M.truck(id=True, name=0, note=""), M.truck(verified=0), M.truck(verified="yes", preset="dry_van_53"),
            M.truck(preset=7), M.truck(preset=""), M.truck(unknown="x"),
            M.truck(structures=None), M.truck(structures=""), M.truck(structures=[]), M.truck(structures={}),
            M.truck("box_26", structures=[WELL]), M.truck("box_26", structures=[WELL, DECK, SHELF, CLEAR]),
            M.truck("box_26", structures=[DECK, SHELF]),
            M.truck(structures=[{"name": "X", "kind": "obstruction", "x_cm": 5000, "y_cm": 0, "z_cm": 0,
                                 "length_cm": 10, "width_cm": 10, "height_cm": 10}]),
            M.truck(structures=[{}]), M.truck(structures=[{"kind": "beam"}]),
            M.truck(structures=[{"name": "N", "length_cm": 10, "width_cm": 10, "height_cm": "x"}]),
            M.truck(structures=[{"name": "N", "kind": "gate", "length_cm": 10, "width_cm": 10, "height_cm": 10}]),
            M.truck(structures=[{"name": "N", "kind": 5, "length_cm": 10, "width_cm": 10, "height_cm": 10}]),
            M.truck(structures=[{"name": "", "kind": 5, "length_cm": 10, "width_cm": 10, "height_cm": 10}]),
            M.truck(structures=[{"name": 7, "kind": None, "x_cm": "", "y_cm": None, "z_cm": "1e1", "length_cm": 10,
                                 "width_cm": 10, "height_cm": 10, "max_load_kg": -1, "bears_load": "y"}]),
            M.truck(structures=[{"name": "A", "length_cm": 0, "width_cm": 10, "height_cm": 10}]),
            M.truck(structures=[{"name": "A", "x_cm": -1, "length_cm": 10, "width_cm": 10, "height_cm": 10}]),
            M.truck(structures=[{"name": "A", "length_cm": 100, "width_cm": 100, "height_cm": 100},
                                {"name": "B", "x_cm": 50, "length_cm": 100, "width_cm": 100, "height_cm": 100}]),
            M.truck(structures=[{"name": "A", "length_cm": 100, "width_cm": 100, "height_cm": 100},
                                {"name": "B", "x_cm": 100, "length_cm": 100, "width_cm": 100, "height_cm": 100}]),
            M.truck(clearance_rear_cm=1000, structures=[{"name": "Far", "x_cm": 700, "length_cm": 10, "width_cm": 10,
                                                         "height_cm": 10}]),
            M.truck(structures=[{"name": "A", "length_cm": INF, "width_cm": 10, "height_cm": 10}]),
            M.truck(structures=[{"name": "A", "length_cm": 10, "width_cm": 10, "height_cm": 10, "max_load_kg": "x",
                                 "is_floor": 1, "extra": True}]),
            M.truck(structures=["wheel well"]), M.truck(structures=[None]), M.truck(structures="abc"),
            M.truck(structures=7), M.truck(structures={"name": "A"}), M.truck(structures=[[1]]),
            M.truck(length_cm=1e9, width_cm=1e-9, height_cm=5e-324), M.truck(length_cm=True),
            M.truck(length_cm=[1600]), M.truck(length_cm="1,600"), M.truck(length_cm=INF, width_cm=NAN)]
    for p in W.TRAILER_PRESETS:
        hand.append({"id": "t-" + p["key"], "name": p["label"], "preset": p["key"],
                     **{k: p[k] for k in ("length_cm", "width_cm", "height_cm", "door_width_cm", "door_height_cm",
                                          "max_payload_kg", "front_support_cm", "rear_support_cm", "axle_count",
                                          "note")}})
    rng = random.Random(2)
    num = [None, "", 0, -1, 100, 250.5, "300", "x", 1600.2, 5, 1e-3, True, 40, 99999]
    pools = {
        "id": ["t-1", "", None, 3], "name": ["Van", "", None, 1.5], "preset": [None, "dry_van_53", "", 0],
        "verified": [True, False, None, "y"],
        "length_cm": [1600.2, 800, "1200", 0, None, -3, "x", 600.5], "width_cm": [251.46, 240, "250", 0, None, 200],
        "height_cm": [274.32, 260, "270", None, -1, 250],
        "max_payload_kg": num, "door_width_cm": [None, 248.92, 230, 0, 999, "240", -1],
        "door_height_cm": [None, 269.24, 250, 0, 999, "x"],
        "clearance_top_cm": [0, None, "", 20, 40.5, -1, 300, "10"], "clearance_rear_cm": [0, None, 50, 100, -2, 5000],
        "front_support_cm": [None, None, 100, 0, -1, 2000, "90"], "rear_support_cm": [None, None, 1200, 100, 0, "x"],
        "max_front_kg": [None, 8000, 0, -1], "max_rear_kg": [None, 15000, 0],
        "axle_count": [None, 2, "3", 2.5, "", "x", False], "floor_limit_kg_m2": [None, 2000, 0, "1500"],
        "structures": [[], None, [WELL], [DECK, SHELF], [CLEAR], [{"name": "Odd", "kind": "beam", "x_cm": 100,
                                                                     "y_cm": 0, "z_cm": 200, "length_cm": 10,
                                                                     "width_cm": 240, "height_cm": 10}],
                       [{"kind": "obstruction"}], [{"name": "Big", "length_cm": 9000, "width_cm": 10,
                                                    "height_cm": 10}]],
        "note": ["", "A note", None, 0],
    }
    generated = []
    for _ in range(320):
        base = {"length_cm": 1600.2, "width_cm": 251.46, "height_cm": 274.32} if rng.random() < 0.7 else {}
        keys = [k for k in pools if rng.random() < 0.3]
        generated.append({**base, **{k: rng.choice(pools[k]) for k in keys}})
    return hand + generated


def truck_record(raw) -> dict:
    rec = {"raw": raw, "out": outcome(P.normalize_truck, copy.deepcopy(raw))}
    if "result" in rec["out"]:
        t = rec["out"]["result"]
        rec["problems"] = outcome(P.truck_problems, copy.deepcopy(t))
        if all(isinstance(t[k], float) for k in ("length_cm", "width_cm", "height_cm")):
            # (a truck without its three sizes is refused by truck_problems before its space is asked for)
            rec["effective"] = outcome(lambda: truck_doc(P.effective_truck(copy.deepcopy(t))))
    return rec


def part_trucks() -> None:
    write("trucks", {"cases": [truck_record(raw) for raw in truck_cases()]})


# --------------------------------------------------------------------------------------------- lines
def line_cases() -> list[dict]:
    L = M.line
    hand = [None, {}, {"id": "only-id"}, *M.mixed(), *M.overflow(), *M.cartons_only(), *M.no_weights(),
            L("Z", 10, 10, 10, 1, 0), L("Z", 10, 10, 10, 1, 0.0), L("Z", 10, 10, 10, 1, "0"), L("Z", 10, 10, 10, 1, -0.0),
            L("W", 10, 10, 10, 1, -5), L("W", 10, 10, 10, 1, 100000), L("W", 10, 10, 10, 1, 100000.5),
            L("W", 10, 10, 10, 1, "12.5"), L("W", 10, 10, 10, 1, "heavy"), L("W", 10, 10, 10, 1, True),
            L("D", 0, -1, None, 1, 1.0), L("D", 3000, 3000.01, 1e9, 1, 1.0), L("D", "60", " 40 ", "4e1", 1, 1.0),
            L("D", "x", [], {}, 1, 1.0), L("D", INF, NAN, -INF, 1, 1.0), L("D", True, False, 5, 1, 1.0),
            L("Q", 10, 10, 10, 0), L("Q", 10, 10, 10, -1), L("Q", 10, 10, 10, 2.5), L("Q", 10, 10, 10, 3.0),
            L("Q", 10, 10, 10, "7"), L("Q", 10, 10, 10, "7.5"), L("Q", 10, 10, 10, None), L("Q", 10, 10, 10, ""),
            L("Q", 10, 10, 10, "many"), L("Q", 10, 10, 10, 100000), L("Q", 10, 10, 10, 100001),
            L("Q", 10, 10, 10, True), L("Q", 10, 10, 10, 1e300), L("Q", 10, 10, 10, 10 ** 30),
            L("Q", 10, 10, 10, -0.0), L("Q", 10, 10, 10, 1e-9), L("Q", 10, 10, 10, 2 ** 53), L("Q", 10, 10, 10, 9.3e18),
            L("P", 10, 10, 10, 10, qty_packed=3), L("P", 10, 10, 10, 10, qty_packed=30),
            L("P", 10, 10, 10, 10, qty_packed=-3), L("P", 10, 10, 10, 10, qty_packed=2.9),
            L("P", 10, 10, 10, 10, qty_packed="4"), L("P", 10, 10, 10, 10, qty_packed="x"),
            L("P", 10, 10, 10, 10, qty_packed=None), L("P", 10, 10, 10, 10, qty_packed=True),
            L("P", 10, 10, 10, 2.5, qty_packed=1), L("P", 10, 10, 10, None, qty_packed=1),
            L("P", 10, 10, 10, 10, qty_packed=""), L("P", 10, 10, 10, 10, qty_packed=1e30),
            L("T", 10, 10, 10, 1, freight_type="barrel"), L("T", 10, 10, 10, 1, freight_type=None),
            L("T", 10, 10, 10, 1, freight_type=5), L("T", 10, 10, 10, 1, freight_type="it's"),
            L("R", 10, 10, 10, 1, rotation="flat"), L("R", 10, 10, 10, 1, rotation=None),
            L("R", 10, 10, 10, 1, rotation=["any"]),
            L("S", 10, 10, 10, 1, max_stack=0), L("S", 10, 10, 10, 1, max_stack=1), L("S", 10, 10, 10, 1, max_stack=2.5),
            L("S", 10, 10, 10, 1, max_stack="3"), L("S", 10, 10, 10, 1, max_stack=-1),
            L("S", 10, 10, 10, 1, max_stack=3, stackable=False), L("S", 10, 10, 10, 1, max_stack=1, stackable=False),
            L("S", 10, 10, 10, 1, max_load_kg=-1), L("S", 10, 10, 10, 1, max_load_kg=50, stackable=False),
            L("S", 10, 10, 10, 1, max_load_kg=0, stackable=0), L("S", 10, 10, 10, 1, max_load_kg="12"),
            L("H", 10, 10, 50, 1, max_stack_height_cm=40, rotation="upright"),
            L("H", 10, 10, 50, 1, max_stack_height_cm=40), L("H", 10, 10, 50, 1, max_stack_height_cm=50,
                                                              rotation="fixed"),
            L("H", 10, 10, 50, 1, max_stack_height_cm=49.9999995, rotation="fixed"),
            L("H", 10, 10, None, 1, max_stack_height_cm=40, rotation="fixed"),
            L("H", 10, 10, 50, 1, max_stack_height_cm="x", rotation="fixed"),
            L("O", 10, 10, 10, 1, delivery_stop=0), L("O", 10, 10, 10, 1, delivery_stop=1),
            L("O", 10, 10, 10, 1, delivery_stop=1.5), L("O", 10, 10, 10, 1, delivery_stop="2"),
            L("O", 10, 10, 10, 1, delivery_stop=-2), L("O", 10, 10, 10, 1, delivery_stop=""),
            L("O", 10, 10, 10, 1, priority=1.5), L("O", 10, 10, 10, 1, priority="3"), L("O", 10, 10, 10, 1, priority=None),
            L("O", 10, 10, 10, 1, priority=-2), L("O", 10, 10, 10, 1, priority="x"), L("O", 10, 10, 10, 1, priority=0.0),
            L("O", 10, 10, 10, 1, source_row=12), L("O", 10, 10, 10, 1, source_row="13"),
            L("O", 10, 10, 10, 1, source_row=1.5), L("O", 10, 10, 10, 1, source_row="r"),
            L("U", 10, 20, 30, 1, allowed_up=["height"]), L("U", 10, 20, 30, 1, allowed_up=["width", "length"]),
            L("U", 10, 20, 30, 1, allowed_up=["length", "width", "height"]), L("U", 10, 20, 30, 1, allowed_up=[]),
            L("U", 10, 20, 30, 1, allowed_up="height"), L("U", 10, 20, 30, 1, allowed_up="length,width"),
            L("U", 10, 20, 30, 1, allowed_up={"width": True}), L("U", 10, 20, 30, 1, allowed_up=["depth"]),
            L("U", 10, 20, 30, 1, allowed_up=["height", "height", 3]), L("U", 10, 20, 30, 1, allowed_up=5),
            L("U", 10, 20, 30, 1, allowed_up=True), L("U", 10, 20, 30, 1, allowed_up="x"),
            L("B", 10, 10, 10, 1, stackable=0, fragile="yes", floor_only=None),
            L("B", 10, 10, 10, 1, stackable="", fragile=[], floor_only=1),
            {"id": "  f-pad  ", "sku": " Sku-1 ", "name": "\tName\n", "description": 5, "destination": None,
             "order_number": 1234, "category": 2.5, "handling": True, "order_line": ["a", 1], "length_cm": 10,
             "width_cm": 10, "height_cm": 10},
            {"id": "", "sku": "NOID", "length_cm": 10, "width_cm": 10, "height_cm": 10},
            {"id": None, "sku": "NOID2"}, {"id": "   ", "sku": "NOID3"}, {"id": 0}, {"id": 17}, {"id": False},
            {"id": "u", "sku": "\u00c4RGER", "order_number": "\u0130stanbul", "destination": "STRASSE \u1e9e \u03a3\u039f\u03a3",
             "name": "\u00a0nbsp\u00a0", "handling": "\u2003wide\u3000", "length_cm": 1, "width_cm": 1, "height_cm": 1},
            {"id": "x", "unknown_key": 1, "length_cm": 5, "width_cm": 5, "height_cm": 5, "quantity": 2}]
    rng = random.Random(3)
    dims = [60, 40.5, "30", 0, None, -1, "x", 3000, 3001, 120.0, 1e-3, ""]
    pools = {
        "id": ["f-a", "f-b", "f-c", 9], "sku": ["A", "a", "B-1", "", None, 12], "name": ["Box", "", None],
        "description": ["", "d"], "length_cm": dims, "width_cm": dims, "height_cm": dims,
        "weight_kg": [None, 0, 1.5, "2", -1, 100001, "x", 12, ""],
        "quantity": [1, 0, 5, "3", 2.5, None, -1, 100001, 40, "", "q"],
        "freight_type": P.FREIGHT_TYPE_KEYS + ["bag", None],
        "rotation": ["any", "upright", "fixed", "any", "none", None],
        "allowed_up": [None, ["height"], ["length", "width"], [], "width", ["length", "width", "height"]],
        "stackable": [True, False, None, 1], "max_stack": [None, 1, 2, 3, 0, 2.5, "2", "x"],
        "max_load_kg": [None, 0, 50, -1, "20"], "max_stack_height_cm": [None, 10, 100, "50", 0],
        "fragile": [False, True, 0], "floor_only": [False, True, ""],
        "priority": [0, 1, 2, -1, 1.5, None, "2", "p"], "destination": ["", "A", "a", " B "],
        "delivery_stop": [None, 1, 2, 0, 1.5, "3", ""], "order_number": ["", "SO-1", "so-1", 77],
        "category": ["", "General", "Glass"], "handling": ["", "Keep dry"], "source_row": [None, 4, "5", 1.5],
        "order_line": ["", "10"], "qty_packed": [0, 1, 3, 99, -1, "2", None, 1.5],
    }
    generated = []
    for n in range(520):
        base = {"id": f"g-{n}", "length_cm": 60, "width_cm": 40, "height_cm": 40} if rng.random() < 0.75 else {}
        keys = [k for k in pools if rng.random() < 0.3]
        generated.append({**base, **{k: rng.choice(pools[k]) for k in keys}})
    return hand + generated


SETTINGS_KEEP = None


def line_record(raw) -> dict:
    global SETTINGS_KEEP
    if SETTINGS_KEEP is None:
        SETTINGS_KEEP = P.normalize_settings({"keep_orders_together": True})
    rec = {"raw": raw, "out": outcome(P.normalize_line, copy.deepcopy(raw))}
    if "result" in rec["out"]:
        line = rec["out"]["result"]
        given = raw.get("id") if isinstance(raw, dict) else None
        rec["random_id"] = not str(given or "").strip()
        rec["problems"] = outcome(P.line_problems, copy.deepcopy(line))
        rec["plannable"] = outcome(P.plannable, copy.deepcopy(line))
        rec["duplicate_key"] = outcome(lambda: list(P.duplicate_key(line)))
        if rec["plannable"].get("result"):
            rec["item"] = outcome(lambda: item_doc(P.line_to_item(line, P.DEFAULT_SETTINGS)))
            rec["item_grouped"] = outcome(lambda: item_doc(P.line_to_item(line, SETTINGS_KEEP)))
            rec["allowed_sizes"] = outcome(lambda: sorted(list(s) for s in C.allowed_sizes(line)))
    return rec


def part_lines() -> None:
    write("lines", {"cases": [line_record(raw) for raw in line_cases()]})


# --------------------------------------------------------------------------------------------- summaries
def normalized_lines(raws) -> list[dict]:
    return [P.normalize_line(copy.deepcopy(r)) for r in raws]


def part_summary() -> None:
    rng = random.Random(4)
    pool = [r for r in line_cases() if isinstance(r, dict) and str(r.get("id") or "").strip()]
    groups = [[], M.mixed(), M.overflow(), M.cartons_only(), M.no_weights(), M.realistic(300), M.parcels(400),
              M.mixed() + M.mixed(), M.cartons_only() * 3,
              [M.line("A", 10, 10, 10, 1, 1.0, order_number="SO-1", destination="X", delivery_stop=1),
               M.line("a", 10, 10, 10, 1, 1.0, order_number="so-1", destination="x", delivery_stop=1.0),
               M.line("A", 10, 10, 10, 1, 1.0, order_number="SO-1", destination="X", delivery_stop=2),
               M.line("A", 10, 10, 10, 1, 1.0, order_number="SO-1", destination="X", delivery_stop=1.5),
               M.line("A", 10, 10, 10, 1, 1.0, order_number="SO-1", destination="X", delivery_stop=1.5),
               M.line("\u00c4", 10, 10, 10, 1, 1.0), M.line("\u00e4", 10, 10, 10, 1, 1.0),
               M.line("\u0130", 10, 10, 10, 1, 1.0), M.line("i\u0307", 10, 10, 10, 1, 1.0),
               M.line("\u03a3\u039f\u03a3", 10, 10, 10, 1, 1.0), M.line("\u03c3\u03bf\u03c2", 10, 10, 10, 1, 1.0)],
              [M.line("F", 0.1, 0.1, 0.1, 3, 0.1), M.line("G", 0.7, 0.3, 0.9, 7, 0.3), M.line("H", 33.3, 44.4, 55.5, 11, 7.7)]]
    for _ in range(40):
        groups.append([rng.choice(pool) for _ in range(rng.randint(1, 25))])
    cases = []
    for g in groups:
        lines = normalized_lines(g)
        cases.append({"lines": lines, "summary": outcome(P.lines_summary, copy.deepcopy(lines))})
    write("summary", {"cases": cases})


# --------------------------------------------------------------------------------------------- input hash
def hash_payload(trucks, lines, settings) -> str:
    payload = {"trucks": [{k: t[k] for k in P._HASH_TRUCK_FIELDS} for t in trucks],
               "lines": [[line[k] for k in P._HASH_LINE_FIELDS] for line in lines], "settings": settings}
    return json.dumps(payload, sort_keys=True, default=str)


def part_hash() -> None:
    s0 = P.normalize_settings({})
    t0 = P.normalize_truck(M.truck())
    cartons = normalized_lines(M.cartons_only())
    sets = [([t0], cartons, s0), ([{**t0, "name": "renamed", "note": "x"}], cartons, s0),
            ([{**t0, "height_cm": 250}], cartons, s0), ([{**t0, "height_cm": 250.0}], cartons, s0),
            ([t0], cartons, P.normalize_settings({"mode": "quick"})), ([], [], s0), ([t0, t0], [], s0),
            ([P.normalize_truck(M.truck("box_26", structures=[WELL, DECK, SHELF, CLEAR], preset="x", axle_count=2))],
             normalized_lines(M.mixed()), P.normalize_settings(
                {"stack_rules": [{"lower": "\u00c4", "upper": "\u6f22\u5b57 \U0001f600", "allowed": True}],
                 "time_limit_s": 12.5, "auto_truck_id": {"z": 1, "a": [1.0, 2, None, True]}})),
            ([t0], normalized_lines([M.line("\u00dcml\u00e4ut", 1e-7, 1e22, 0.1, 3, 5e-324, destination="\u2028 \x7f \"q\" \\",
                                            order_number="tab\t", category="\U0001f4e6", allowed_up=["width"]),
                                     M.line("Q", 123456789.125, 1 / 3, 2 / 3, 10 ** 30, 1e16, delivery_stop=1.5,
                                            priority=2.5, max_stack=2)]), s0),
            ([t0], normalized_lines(M.realistic(200)), s0), ([t0], normalized_lines(M.no_weights()), s0),
            ([t0], cartons, {"b": 1, "a": {"d": 1.5, "c": None}, "Z": [1, "x"], "\u00e9": True, "_": 1e100}),
            ([{**t0, "max_payload_kg": INF, "door_width_cm": NAN}], cartons, s0)]
    changed = copy.deepcopy(cartons)
    changed[0]["quantity"] += 1
    sets.append(([t0], changed, s0))
    for p in W.TRAILER_PRESETS:
        sets.append(([P.normalize_truck({**p, "preset": p["key"]})], cartons, s0))
    cases = []
    for trucks, lines, settings in sets:
        cases.append({"trucks": trucks, "lines": lines, "settings": settings,
                      "text": hash_payload(trucks, lines, settings),
                      "hash": outcome(P.input_hash, copy.deepcopy(trucks), copy.deepcopy(lines),
                                      copy.deepcopy(settings))})
    missing = {k: v for k, v in t0.items() if k != "preset"}
    cases.append({"trucks": [missing], "lines": cartons, "settings": s0, "text": None,
                  "hash": outcome(P.input_hash, [missing], cartons, s0)})
    write("hash", {"cases": cases})


# --------------------------------------------------------------------------------------------- engine options
def part_options() -> None:
    cases = []
    seen = set()
    for raw in settings_cases():
        out = outcome(P.normalize_settings, copy.deepcopy(raw))
        if "result" not in out:
            continue
        s = out["result"]
        key = json.dumps(s, sort_keys=True)
        if key in seen:
            continue
        seen.add(key)
        rec = {"settings": s, "time_budget": outcome(P.time_budget, s),
               "stages": outcome(lambda: [list(x) for x in P.plan_stages(s)]),
               "options": outcome(lambda: options_doc(P.pack_options(s))),
               "options_mode": outcome(lambda: options_doc(P.pack_options(s, mode="min_length", time_limit=3.25))),
               "options_empty_mode": outcome(lambda: options_doc(P.pack_options(s, mode="", time_limit=None)))}
        cases.append(rec)
    odd = [{**P.normalize_settings({}), "objective": "nonsense"}, {**P.normalize_settings({}), "min_support": 0.0},
           {**P.normalize_settings({}), "reach_limit_cm": -1.0}, {**P.normalize_settings({}), "weight_guard_ratio": 0.0},
           {**P.normalize_settings({}), "mode": "max_cube", "objective": "delivery_stop", "time_limit_s": 7.0},
           {**P.normalize_settings({}), "mode": "max_cube", "objective": "balanced", "time_limit_s": 0.3}]
    for s in odd:
        cases.append({"settings": s, "time_budget": outcome(P.time_budget, s),
                      "stages": outcome(lambda: [list(x) for x in P.plan_stages(s)]),
                      "options": outcome(lambda: options_doc(P.pack_options(s))),
                      "options_mode": outcome(lambda: options_doc(P.pack_options(s, mode="min_length", time_limit=3.25))),
                      "options_empty_mode": outcome(lambda: options_doc(P.pack_options(s, mode="", time_limit=None)))})
    write("options", {"cases": cases})


# --------------------------------------------------------------------------------------------- second checker
def row(line, unit, x, y, z, l, w, h, **more) -> dict:
    return {"line": line, "unit": unit, "x": x, "y": y, "z": z, "l": l, "w": w, "h": h, **more}


def inspect_cases() -> list[dict]:
    t = P.normalize_truck(M.truck())
    tc = P.normalize_truck(M.truck("box_26", clearance_top_cm=40, clearance_rear_cm=50, max_payload_kg=500,
                                   structures=[WELL, DECK, SHELF, CLEAR]))
    a = normalized_lines([M.line("A", 100, 100, 100, 3, 10.0)])
    mix = normalized_lines([
        M.line("A", 100, 80, 60, 4, 100.0), M.line("B", 50, 40, 30, 3, None, rotation="upright", name="Bee"),
        M.line("C", 60, 60, 90, 2, 200.0, rotation="fixed", floor_only=True),
        M.line("D", 30, 20, 10, 5, 1.5, allowed_up=["length", "width"]), {**M.line("", 10, 10, 10, 2, 1.0), "id": "f-noname",
                                                                         "name": ""},
        M.line("E", 10, 10, 10, 0, 1.0)])
    cases = [
        (t, a, [row(0, 1, 0, 0, 0, 100, 100, 100), row(0, 1, 50, 0, 0, 100, 100, 100),
                row(0, 2, 1550, 0, 0, 100, 100, 100)], []),
        (t, a, [row(0, 1, 0, 0, 0, 100, 100, 100), row(0, 2, 100, 0, 0, 100, 100, 100),
                row(0, 3, 200, 0, 0, 100, 100, 100)], []),
        (t, a, [row(0, 1, 0.0, 0.0, 0.0, 100.0, 100.0, 100.0)], [{"line": 0, "count": 2, "reason": "space"}]),
        (t, a, [row(0, 1, 0, 0, 0, 100, 100, 100)], [{"line": 0, "count": 1, "reason": "space"}]),
        (t, a, [row(0, n, 100 * n, 0, 0, 100, 100, 100) for n in range(1, 5)], []),
        (t, a, [], []), (t, a, [], [{"line": 0, "count": 3, "reason": "space"}]),
        (t, a, [], [{"line": 0, "count": 2, "reason": "x"}, {"line": 0, "count": 2.0, "reason": "y"}]),
        (t, a, [row(0, 1, -0.0009, -0.001, 0, 100, 100, 100.0009)], [{"line": 0, "count": 2, "reason": "space"}]),
        (t, a, [row(0, 1, -0.002, 0, 0, 100, 100, 100)], [{"line": 0, "count": 2, "reason": "space"}]),
        (t, a, [row(0, 1, 0, 200, 250, 100, 100, 100)], [{"line": 0, "count": 2, "reason": "space"}]),
        (t, a, [row(0, 1, 0, 0, 0, 100.0005, 99.9995, 100), row(0, 2, 100.0005, 0, 0, 100.002, 100, 100),
                row(0, 3, 300, 0, 0, 100, 100, 90)], []),
        (tc, mix, [row(0, 1, 200, 60, 0, 100, 80, 60), row(0, 2, 200, 60, 60, 80, 100, 60),
                   row(0, 3, 300, 60, 120, 60, 80, 100), row(0, 4, 650, 0, 0, 100, 80, 60),
                   row(1, 1, 0, 100, 30, 50, 40, 30), row(1, 2, 50, 100, 30, 40, 50, 30),
                   row(1, 3, 90, 100, 30, 30, 40, 50),
                   row(2, 1, 0, 0, 30, 60, 60, 90), row(2, 2, 400, 100, 60, 60, 60, 90),
                   row(3, 1, 500, 0, 0, 10, 20, 30), row(3, 2, 500, 20, 0, 20, 10, 30), row(3, 3, 500, 40, 0, 30, 20, 10),
                   row(3, 4, 500, 60, 0, 10, 30, 20), row(3, 5, 680, 100, 190, 30, 10, 20),
                   row(4, 1, 320, 10, 5, 10, 10, 10), row(4, 1, 610, 110, 10, 10, 10, 10),
                   row(5, 1, 0, 200, 30, 10, 10, 10)],
         [{"line": 1, "count": 1, "reason": "space"}]),
        (tc, mix, [row(0, n, 0, 150, 30, 100, 80, 60) for n in range(1, 5)]
         + [row(2, 1, 100, 100, 30, 60, 60, 90), row(2, 2, 160, 100, 30.0005, 60, 60, 90),
            row(2, 3, 220, 100, 31, 60, 60, 90)],
         [{"line": 1, "count": 3, "reason": "space"}, {"line": 3, "count": 5, "reason": "space"},
          {"line": 4, "count": 2, "reason": "space"}]),
        (tc, mix, [row(0, 1, 620, 0, 150, 100, 80, 60), row(0, 2, 620, 80, 195, 100, 80, 60),
                   row(0, 3, 700, 160, 0, 100, 80, 60)],
         [{"line": 0, "count": 1, "reason": "space"}, {"line": 1, "count": 3, "reason": "space"},
          {"line": 2, "count": 2, "reason": "space"}, {"line": 3, "count": 5, "reason": "space"},
          {"line": 4, "count": 2, "reason": "space"}]),
        (P.normalize_truck(M.truck(max_payload_kg=1234.5)),
         normalized_lines([M.line("HEAVY", 100, 100, 100, 3, 1000.0)]),
         [row(0, n, 100 * n, 0, 0, 100, 100, 100) for n in range(1, 4)], []),
        (P.normalize_truck(M.truck(max_payload_kg=3000)),
         normalized_lines([M.line("HEAVY", 100, 100, 100, 3, 1000.0)]),
         [row(0, n, 100 * n, 0, 0, 100, 100, 100) for n in range(1, 4)], []),
    ]
    rng = random.Random(6)
    lines = normalized_lines(M.cartons_only())
    for n in (40, 400):
        rows = []
        for u in range(n):
            i = rng.randrange(3)
            d = [lines[i]["length_cm"], lines[i]["width_cm"], lines[i]["height_cm"]]
            rng.shuffle(d)
            rows.append(row(i, u + 1, round(rng.uniform(-5, 1580), 1), round(rng.uniform(-5, 230), 1),
                            round(rng.uniform(0, 240), 1), *d))
        cases.append((t, lines, rows, [{"line": 0, "count": 10, "reason": "space"}]))
    return [{"truck": tr, "lines": ln, "rows": rows, "unplaced": un,
             "effective": truck_doc(P.effective_truck(tr)),
             "out": outcome(C.inspect, copy.deepcopy(tr), P.effective_truck(tr), copy.deepcopy(ln),
                            copy.deepcopy(rows), copy.deepcopy(un))}
            for tr, ln, rows, un in cases]


def part_checks() -> None:
    overlap_cases = []
    for seed, n, span in ((3, 300, 900), (4, 60, 300), (5, 2, 10), (6, 0, 10), (7, 1, 10), (8, 700, 250), (9, 150, 80)):
        rng = random.Random(seed)
        bs = []
        for _ in range(n):
            x, y, z = rng.uniform(0, span), rng.uniform(0, 200), rng.uniform(0, 200)
            bs.append([x, y, z, x + rng.uniform(5, 80), y + rng.uniform(5, 80), z + rng.uniform(5, 80)])
        overlap_cases.append({"boxes": bs, "pairs": [list(p) for p in C.overlaps([tuple(b) for b in bs])]})
    touching = [[0, 0, 0, 10, 10, 10], [10, 0, 0, 20, 10, 10], [9.9995, 0, 0, 20, 10, 10], [9.998, 0, 0, 20, 10, 10],
                [0, 9.9985, 0, 10, 20, 10], [0, 0, 9.9989, 10, 10, 20], [0, 0, 0, 10, 10, 10], [5, 5, 5, 6, 6, 6]]
    overlap_cases.append({"boxes": touching, "pairs": [list(p) for p in C.overlaps([tuple(b) for b in touching])]})
    write("checks", {"overlaps": overlap_cases, "inspect": inspect_cases()})


# --------------------------------------------------------------------------------------------- plans
def strip_times(plan: dict) -> dict:
    """The plan without what the clock and the random id put into it."""
    p = copy.deepcopy(plan)
    p["id"] = "p-"
    p["summary"]["runtime_s"] = 0.0
    p["summary"]["result_statement"] = re.sub(r"\(\d+\.\d s", "(T s", p["summary"]["result_statement"])
    return p


def shorten(plan: dict) -> dict:
    """A plan for the reference file: long placement lists are cut to their first and last rows; the digest
    covers every row."""
    p = copy.deepcopy(plan)
    rows = p["placements"]
    p["placements_digest"] = digest(rows)
    p["placements_count"] = len(rows)
    if len(rows) > ROWS_IN_FULL + 6:
        p["placements"] = rows[:ROWS_IN_FULL] + rows[-6:]
        p["placements_cut"] = True
    else:
        p["placements_cut"] = False
    return p


def plan_event(ev: dict) -> dict:
    plan = ev["plan"]
    order_loop = "other loading orders" in ev["stage"]
    return {"stage": ev["stage"], "fraction": None if order_loop else ev["fraction"],
            "plan": None if plan is None else {
                "valid": plan["valid"], "strategy": plan["summary"]["strategy"],
                "loaded_units": plan["summary"]["loaded_units"], "placements_digest": digest(plan["placements"]),
                "variants_run": plan["summary"]["variants_run"], "notes": list(plan["notes"])}}


TIMINGS = []


def checked_plan(name: str, truck_raw, line_raws, settings_raw, *, keep=None, **kw) -> dict:
    """One ``plan_truck`` reference case, refused unless the clock had no hand in it (see the module text)."""
    settings = P.normalize_settings(copy.deepcopy(settings_raw))
    assert settings["time_limit_s"] is not None and settings["time_limit_s"] >= 600, name
    runs = []
    for _ in range(2):
        truck = P.normalize_truck(copy.deepcopy(truck_raw))
        lines = normalized_lines(line_raws)
        keep_rows = copy.deepcopy(keep)
        events = []
        t = time.perf_counter()
        out = outcome(P.plan_truck, truck, lines, copy.deepcopy(settings), keep_rows=keep_rows,
                      progress=lambda ev: events.append(plan_event(ev)), **kw)
        took = time.perf_counter() - t
        if "result" in out:
            plan = out["result"]
            stages = P.plan_stages(settings)
            assert took < 0.4 * min(s[2] for s in stages), (name, took)
            assert plan["summary"]["variants_run"] == plan["summary"]["variants_total"], (name, plan["summary"])
            assert not any(u["reason"] == "time" for u in plan["unplaced"]), name
            assert "not reached in time" not in plan["summary"]["result_statement"], name
            rounds = sum(1 for e in events if "other loading orders" in e["stage"])
            if settings["mode"] == "max_cube" and any("(%d of" % len(stages) in e["stage"] for e in events):
                loaded_all = not plan["unplaced"] and settings["objective"] in ("max_volume", "max_items")
                assert rounds == 200 or loaded_all or len(lines) <= 1, (name, rounds)
            else:
                assert rounds == 0, name
            out = {"result": strip_times(plan)}
        runs.append((out, events, took))
    assert json.dumps(runs[0][0]) == json.dumps(runs[1][0]), f"{name}: two runs differ"
    assert json.dumps(runs[0][1]) == json.dumps(runs[1][1]), f"{name}: the progress of two runs differs"
    out, events, took = runs[0]
    TIMINGS.append((name, round(took, 2)))
    print(f"  {name}: {took:.1f} s", flush=True)
    if "result" in out:
        out = {"result": shorten(out["result"])}
    return {"name": name, "truck": truck_raw, "lines": line_raws, "settings": settings_raw, "keep": keep, "kwargs": kw,
            "out": out, "events": events}


def keep_from(truck_raw, line_raws, settings_raw, count, *, locked=None, as_ints=False) -> list[dict]:
    """The first ``count`` placements of the plan of this case, as rows that stay in place."""
    plan = P.plan_truck(P.normalize_truck(copy.deepcopy(truck_raw)), normalized_lines(line_raws),
                        P.normalize_settings(copy.deepcopy(settings_raw)))
    assert plan["summary"]["variants_run"] == plan["summary"]["variants_total"]
    rows = []
    for n, p in enumerate(plan["placements"][:count]):
        r = {k: p[k] for k in ("line", "unit", "x", "y", "z", "l", "w", "h")}
        if as_ints:
            r = {k: (int(v) if isinstance(v, float) and v == int(v) else v) for k, v in r.items()}
        if locked is not None:
            r["locked"] = locked[n % len(locked)]
        rows.append(r)
    return rows


SMALL = [M.line("A", 60, 40, 40, 12, 10.0), M.line("B", 80, 60, 50, 6, 22.0), M.line("C", 30, 30, 30, 10, 4.0)]
TINY_TRUCK = M.truck("box_26", length_cm=150, width_cm=120, height_cm=120, door_width_cm=None, door_height_cm=None)
ORDERS = [M.line("O1-A", 60, 40, 40, 10, 10.0, order_number="SO-1", destination="North", delivery_stop=2,
                 category="General"),
          M.line("O1-B", 80, 60, 50, 4, 30.0, order_number="SO-1", destination="North", delivery_stop=2,
                 category="Glass", fragile=True),
          M.line("O2-A", 50, 50, 50, 8, 15.0, order_number="SO-2", destination="South", delivery_stop=1,
                 category="General", priority=3),
          M.line("O3-A", 100, 80, 70, 6, 60.0, order_number="SO-3", destination="East", delivery_stop=3,
                 category="Steel", priority=1, handling="Keep dry"),
          M.line("LOOSE", 40, 30, 20, 20, 3.0, category="Glass", handling="This way up")]
Q = {"mode": "quick", "time_limit_s": 600}
B = {"mode": "balanced", "time_limit_s": 600}
X = {"mode": "max_cube", "time_limit_s": 1500}


# Loads on which another loading order gives a better plan than the given order (found by trying generated
# loads): the order loop then replaces the best plan, with the line numbers mapped back. In the last one the
# other order loads everything, which ends the loop after its first round.
IMPROVING = [
    ({"id": "t-x", "name": "x", "verified": True, "length_cm": 240.0, "width_cm": 140.0, "height_cm": 120.0,
     "max_payload_kg": 400.0}, [{"id": "f-L0", "sku": "L0", "name": "L0", "length_cm": 80.0, "width_cm": 60.0,
     "height_cm": 50.0, "quantity": 5, "weight_kg": 38.0, "rotation": "upright"}, {"id": "f-L1", "sku": "L1",
     "name": "L1", "length_cm": 50.0, "width_cm": 50.0, "height_cm": 50.0, "quantity": 4, "weight_kg": 59.0}, {"id":
     "f-L2", "sku": "L2", "name": "L2", "length_cm": 50.0, "width_cm": 50.0, "height_cm": 50.0, "quantity": 6,
     "weight_kg": 13.0, "rotation": "upright", "priority": 2}, {"id": "f-L3", "sku": "L3", "name": "L3",
     "length_cm": 120.0, "width_cm": 80.0, "height_cm": 40.0, "quantity": 10, "weight_kg": 6.0, "stackable": False},
     {"id": "f-L4", "sku": "L4", "name": "L4", "length_cm": 80.0, "width_cm": 60.0, "height_cm": 50.0, "quantity":
     7, "weight_kg": 60.0}], "min_length"),
    ({"id": "t-x", "name": "x", "verified": True, "length_cm": 180.0, "width_cm": 120.0, "height_cm": 170.0,
     "max_payload_kg": 4000.0}, [{"id": "f-L0", "sku": "L0", "name": "L0", "length_cm": 80.0, "width_cm": 60.0,
     "height_cm": 50.0, "quantity": 10, "weight_kg": 32.0, "priority": 1}, {"id": "f-L1", "sku": "L1", "name": "L1",
     "length_cm": 60.0, "width_cm": 40.0, "height_cm": 40.0, "quantity": 9, "weight_kg": 63.0}, {"id": "f-L2",
     "sku": "L2", "name": "L2", "length_cm": 80.0, "width_cm": 60.0, "height_cm": 50.0, "quantity": 7, "weight_kg":
     64.0, "priority": 1}], "balanced"),
    ({"id": "t-x", "name": "x", "verified": True, "length_cm": 200.0, "width_cm": 150.0, "height_cm": 170.0,
     "max_payload_kg": 4000.0}, [{"id": "f-L0", "sku": "L0", "name": "L0", "length_cm": 80.0, "width_cm": 60.0,
     "height_cm": 50.0, "quantity": 7, "weight_kg": 17.0}, {"id": "f-L1", "sku": "L1", "name": "L1", "length_cm":
     80.0, "width_cm": 60.0, "height_cm": 50.0, "quantity": 10, "weight_kg": 38.0}, {"id": "f-L2", "sku": "L2",
     "name": "L2", "length_cm": 60.0, "width_cm": 40.0, "height_cm": 40.0, "quantity": 6, "weight_kg": 39.0}, {"id":
     "f-L3", "sku": "L3", "name": "L3", "length_cm": 60.0, "width_cm": 40.0, "height_cm": 40.0, "quantity": 6,
     "weight_kg": 56.0}], "max_volume"),
    ({"id": "t-x", "name": "x", "verified": True, "length_cm": 210.0, "width_cm": 140.0, "height_cm": 150.0,
     "max_payload_kg": 400.0}, [{"id": "f-L0", "sku": "L0", "name": "L0", "length_cm": 50.0, "width_cm": 50.0,
     "height_cm": 50.0, "quantity": 8, "weight_kg": 50.0}, {"id": "f-L1", "sku": "L1", "name": "L1", "length_cm":
     50.0, "width_cm": 50.0, "height_cm": 50.0, "quantity": 7, "weight_kg": 64.0}, {"id": "f-L2", "sku": "L2",
     "name": "L2", "length_cm": 50.0, "width_cm": 50.0, "height_cm": 50.0, "quantity": 2, "weight_kg": 57.0,
     "priority": 0}, {"id": "f-L3", "sku": "L3", "name": "L3", "length_cm": 80.0, "width_cm": 60.0, "height_cm":
     50.0, "quantity": 3, "weight_kg": 50.0, "stackable": False}, {"id": "f-L4", "sku": "L4", "name": "L4",
     "length_cm": 50.0, "width_cm": 50.0, "height_cm": 50.0, "quantity": 4, "weight_kg": 21.0, "priority": 0}],
     "weight_balance"),
    ({"id": "t-x", "name": "x", "verified": True, "length_cm": 260.0, "width_cm": 160.0, "height_cm": 130.0,
     "max_payload_kg": 4000.0}, [{"id": "f-L0", "sku": "L0", "name": "L0", "length_cm": 50.0, "width_cm": 50.0,
     "height_cm": 50.0, "quantity": 8, "weight_kg": 18.0, "priority": 0}, {"id": "f-L1", "sku": "L1", "name": "L1",
     "length_cm": 50.0, "width_cm": 50.0, "height_cm": 50.0, "quantity": 6, "weight_kg": 56.0, "rotation":
     "upright"}, {"id": "f-L2", "sku": "L2", "name": "L2", "length_cm": 70.0, "width_cm": 50.0, "height_cm": 30.0,
     "quantity": 6, "weight_kg": 58.0, "rotation": "upright"}, {"id": "f-L3", "sku": "L3", "name": "L3",
     "length_cm": 70.0, "width_cm": 50.0, "height_cm": 30.0, "quantity": 7, "weight_kg": 43.0}, {"id": "f-L4",
     "sku": "L4", "name": "L4", "length_cm": 60.0, "width_cm": 40.0, "height_cm": 40.0, "quantity": 2, "weight_kg":
     60.0, "stackable": False}, {"id": "f-L5", "sku": "L5", "name": "L5", "length_cm": 50.0, "width_cm": 50.0,
     "height_cm": 50.0, "quantity": 3, "weight_kg": 44.0, "stackable": False}], "max_items"),
]


def plan_cases() -> list[dict]:
    out = []

    def add(name, truck, lines, settings, **kw):
        out.append(checked_plan(name, truck, lines, settings, **kw))

    # ---- the scenarios of the application's own tests
    add("mixed balanced", M.truck(), M.mixed(), B)
    add("mixed quick", M.truck(), M.mixed(), Q)
    add("overflow", M.truck(), M.overflow(), Q)
    add("same sku twice", M.truck(), [M.line("SAME", 60, 40, 40, 5, 10.0),
                                      {**M.line("SAME", 60, 40, 40, 5, 10.0), "id": "f-second"}], Q)
    add("payload limit", M.truck(max_payload_kg=10000), [M.line("HEAVY", 100, 100, 100, 30, 1000.0)], Q)
    add("no weights", M.truck(), M.no_weights(), Q)
    add("partly known weights", M.truck(), [M.line("K", 60, 40, 40, 10, 10.0), M.line("U", 60, 40, 40, 10)], Q)
    add("oversized", M.truck(), [M.line("BIG", 2000, 100, 100, 1, 50.0), M.line("OK", 50, 50, 50, 2, 5.0)], Q)
    add("tall upright", M.truck(), [M.line("TALL", 100, 100, 300, 1, 50.0, rotation="upright")], Q)
    add("clearances", M.truck("box_26", clearance_top_cm=40, clearance_rear_cm=100), M.cartons_only(), Q)
    add("wheel well", M.truck("box_26", structures=[WELL]), M.cartons_only(), Q)
    add("cartons pup", M.truck("pup_28"), M.cartons_only(), B)
    add("mixed box truck", M.truck("box_26"), M.mixed(), B)
    add("cartons box truck", M.truck("box_26"), M.cartons_only(), Q)
    add("realistic 300", M.truck(), M.realistic(300), Q)
    # ---- every objective
    for objective in P.MODES:
        add(f"objective {objective}", M.truck("box_26"), ORDERS, {**Q, "objective": objective})
    add("objective min_length overflow", M.truck("box_26"), M.cartons_only(), {**Q, "objective": "min_length"})
    add("objective max_items overflow", TINY_TRUCK, SMALL, {**Q, "objective": "max_items"})
    add("objective weight_balance mixed", M.truck("pup_28"), M.mixed(), {**Q, "objective": "weight_balance"})
    # ---- every setting
    add("orders together", M.truck("box_26"), ORDERS, {**Q, "keep_orders_together": True})
    add("orders together overflow", TINY_TRUCK, ORDERS, {**Q, "keep_orders_together": True})
    add("stop order", M.truck("box_26"), ORDERS, {**Q, "enforce_stop_order": True})
    add("stop order objective", M.truck("box_26"), ORDERS, {**Q, "objective": "delivery_stop",
                                                           "enforce_stop_order": True, "keep_orders_together": True})
    add("stack rules", M.truck("box_26"), ORDERS,
        {**Q, "stack_rules": [{"lower": "Glass", "upper": "Steel", "allowed": False},
                              {"lower": "General", "upper": "Glass", "allowed": True},
                              {"lower": "Glass", "upper": "General", "allowed": False}]})
    add("access off", M.truck("box_26"), M.mixed(), {**Q, "enforce_access": False})
    add("no reach limit", M.truck("box_26"), M.cartons_only(), {**Q, "reach_limit_cm": None})
    add("short reach", M.truck("box_26"), M.cartons_only(), {**Q, "reach_limit_cm": 20})
    add("reach zero access off", M.truck("box_26"), SMALL, {**Q, "reach_limit_cm": 0, "enforce_access": False})
    add("full support", M.truck("box_26"), M.mixed(), {**Q, "min_support": 1.0, "require_centered_support": False})
    add("half support", M.truck("box_26"), M.mixed(), {**Q, "min_support": 0.5})
    add("no weight guard", M.truck("box_26"), M.mixed(), {**Q, "weight_guard_ratio": None})
    add("strict weight guard", M.truck("box_26"), M.mixed(), {**Q, "weight_guard_ratio": 1})
    add("multi planning flags", M.truck("box_26"), SMALL,
        {**Q, "planning": "multi", "auto_allocate": True, "auto_truck_id": "t-1", "max_trucks": 3})
    # ---- trucks
    add("structures", M.truck("box_26", structures=[WELL, DECK, SHELF, CLEAR]), M.mixed(), Q)
    add("deck floor only", M.truck("box_26", structures=[DECK]),
        [M.line("DRUM", 60, 60, 90, 14, 150.0, rotation="fixed", floor_only=True, stackable=False),
         M.line("BOX", 60, 40, 40, 30, 12.0)], Q)
    add("axles", M.truck(front_support_cm=100, rear_support_cm=1200, max_front_kg=8000, max_rear_kg=15000,
                         axle_count=3, floor_limit_kg_m2=1500), M.mixed(), Q)
    add("axle overload", M.truck(front_support_cm=100, rear_support_cm=1200, max_front_kg=900, max_rear_kg=1500),
        M.cartons_only(), Q)
    add("no payload no doors", M.truck(max_payload_kg=None, door_width_cm=None, door_height_cm=None),
        M.cartons_only(), Q)
    add("narrow door", M.truck("box_26", door_width_cm=100, door_height_cm=100),
        [M.line("WIDE", 150, 120, 110, 2, 80.0, rotation="fixed"), M.line("OK", 90, 90, 90, 4, 20.0)], Q)
    add("unverified preset", M.truck(verified=False, preset="dry_van_53"), SMALL, Q)
    add("unverified", M.truck(verified=False), SMALL, Q)
    for p in W.TRAILER_PRESETS:
        add(f"preset {p['key']}", {**p, "id": "t-" + p["key"], "name": p["label"], "preset": p["key"]},
            M.cartons_only(), Q)
    # ---- freight
    add("nothing", M.truck(), [], Q)
    add("zero quantity", M.truck(), [M.line("NONE", 50, 50, 50, 0, 5.0), M.line("ONE", 50, 50, 50, 1, 5.0)], Q)
    add("only zero quantity", M.truck(), [M.line("NONE", 50, 50, 50, 0, 5.0)], Q)
    add("one unit", M.truck(), [M.line("ONE", 50, 50, 50, 1, 5.0)], Q)
    add("nothing fits", TINY_TRUCK, [M.line("BIG", 500, 100, 100, 2, 50.0)], Q)
    add("floor only overflow", TINY_TRUCK, [M.line("FL", 80, 70, 40, 9, 20.0, floor_only=True),
                                            M.line("NS", 90, 60, 100, 4, 30.0, stackable=False)], Q)
    add("tall narrow", M.truck("box_26"), [M.line("POST", 30, 30, 200, 5, 40.0, rotation="upright"),
                                           M.line("SLAB", 200, 100, 20, 3, 90.0)], Q)
    add("allowed up", M.truck("box_26"), [M.line("UP", 90, 50, 30, 20, 9.0, allowed_up=["length", "width"]),
                                          M.line("LONG", 300, 15, 15, 12, 18.0, freight_type="long")], Q)
    add("max stack and load", M.truck("box_26"),
        [M.line("PAL", 120, 100, 80, 12, 300.0, freight_type="pallet", rotation="upright", max_stack=2,
                max_load_kg=320.0, max_stack_height_cm=170),
         M.line("LIGHT", 60, 50, 40, 40, 5.0, max_load_kg=20)], Q)
    add("handling and priority", M.truck("box_26"), ORDERS, {**Q, "objective": "max_priority"})
    add("parcels 400", M.truck("box_26"), M.parcels(400), Q)
    add("float sizes", M.truck("box_26"), [M.line("F1", 33.3, 44.4, 55.5, 37, 7.7), M.line("F2", 12.7, 25.4, 38.1, 90, 1.1),
                                           M.line("F3", 101.6, 121.92, 15.24, 11, 0.1)], B)
    # ---- keyword arguments
    add("load number and offsets", M.truck("box_26"), SMALL, Q, load_number=3, offsets=[10, 0, 5], hash_value="abc123",
        truck_label="Truck 2 of 3: ")
    add("empty offsets", M.truck("box_26"), SMALL, Q, offsets=[])
    # ---- freight that stays in place
    keep = keep_from(M.truck(), M.mixed(), Q, 25)
    add("keep 25 of mixed", M.truck(), M.mixed(), Q, keep=keep)
    keep = keep_from(M.truck("box_26"), M.cartons_only(), Q, 40, locked=[True, False, None, 0])
    add("keep 40 with lock flags", M.truck("box_26"), M.cartons_only(), Q, keep=keep)
    keep = keep_from(M.truck("box_26"), SMALL, Q, 10, as_ints=True)
    add("keep rows with whole numbers", M.truck("box_26"), SMALL, Q, keep=keep)
    keep = keep_from(M.truck("box_26"), SMALL, Q, 28)
    add("keep everything", M.truck("box_26"), SMALL, Q, keep=keep)
    keep = keep_from(M.truck("box_26"), SMALL, Q, 6)
    for n, r in enumerate(keep):
        r["unit"] = [7, 7, 3, 12, 1, 2][n]
    add("keep with other unit numbers", M.truck("box_26"), SMALL, Q, keep=keep)
    keep = keep_from(TINY_TRUCK, SMALL, Q, 5)
    add("keep on a full truck", TINY_TRUCK, SMALL, Q, keep=keep)
    add("keep an overlapping pair", M.truck("box_26"), SMALL, Q,
        keep=[row(0, 1, 0.0, 0.0, 0.0, 60.0, 40.0, 40.0), row(0, 2, 30.0, 0.0, 0.0, 60.0, 40.0, 40.0)])
    add("keep a line that is not there", M.truck("box_26"), SMALL, Q, keep=[row(5, 1, 0.0, 0.0, 0.0, 60.0, 40.0, 40.0)])
    # ---- Maximum Cube: every stage, the order loop ended by its round cap or because everything is loaded
    add("max cube small min_length", M.truck("box_26"), SMALL, {**X, "objective": "min_length"})
    add("max cube small max_volume fits", M.truck("box_26"), SMALL, X)
    add("max cube tiny truck max_volume", TINY_TRUCK, SMALL, X)
    add("max cube tiny truck max_items", TINY_TRUCK, SMALL, {**X, "objective": "max_items"})
    add("max cube tiny truck balanced", TINY_TRUCK, SMALL, {**X, "objective": "balanced"})
    add("max cube orders delivery_stop", TINY_TRUCK, ORDERS[:3], {**X, "objective": "delivery_stop",
                                                             "keep_orders_together": True})
    add("max cube one line", TINY_TRUCK, [M.line("A", 60, 40, 40, 40, 10.0)], X)
    add("max cube two lines weight_balance", TINY_TRUCK, SMALL[:2], {**X, "objective": "weight_balance"})
    keep = keep_from(TINY_TRUCK, SMALL, Q, 4)
    add("max cube keep", TINY_TRUCK, SMALL, {**X, "objective": "max_items"}, keep=keep)
    add("max cube seed", TINY_TRUCK, SMALL, {**X, "objective": "max_items"}, seed=7)
    before = len(out)
    for n, (truck, lines, objective) in enumerate(IMPROVING, start=1):
        add(f"max cube better order {n} {objective}", truck, lines, {**X, "objective": objective})
    add("max cube better order seed", IMPROVING[2][0], IMPROVING[2][1], {**X, "objective": IMPROVING[2][2]}, seed=99)
    for case in out[before:-1]:
        assert any("other loading orders" in e["stage"] and e["plan"] for e in case["events"]), case["name"]
    return out


def part_plans() -> None:
    cases = plan_cases()
    write("plans", {"cases": cases, "rows_in_full": ROWS_IN_FULL})
    print("slowest:", sorted(TIMINGS, key=lambda t: -t[1])[:8])


# --------------------------------------------------------------------------------------------- built from rows
def part_build() -> None:
    t = P.normalize_truck(M.truck("box_26"))
    tp = P.normalize_truck(M.truck("box_26", verified=False, preset="box", front_support_cm=50, rear_support_cm=600,
                                   max_front_kg=3000, max_rear_kg=3000, structures=[WELL]))
    tn = P.normalize_truck(M.truck("box_26", max_payload_kg=None, verified=False))
    s = P.normalize_settings({})
    lines = normalized_lines([M.line("A", 100, 80, 60, 6, 100.0, handling="Keep dry"),
                              M.line("B", 50, 40, 30, 4, None, name="Bee"),
                              M.line("C", 30, 30, 200, 2, 40.0, rotation="upright", order_number="SO-9")])
    known = normalized_lines([M.line("A", 100, 80, 60, 6, 100.0), M.line("C", 30, 30, 200, 2, 40.0, rotation="upright")])
    good = [row(0, 1, 0.0, 0.0, 0.0, 100.0, 80.0, 60.0), row(0, 2, 0.0, 80.0, 0.0, 100.0, 80.0, 60.0),
            row(0, 3, 0.0, 0.0, 60.0, 100.0, 80.0, 60.0, locked=True), row(1, 1, 100.0, 0.0, 0.0, 50.0, 40.0, 30.0)]
    whole = [row(0, 1, 0, 0, 0, 100, 80, 60), row(0, 2, 0, 80, 0, 100, 80, 60), row(1, 1, 100, 0, 0, 50, 40, 30)]
    pile = [row(0, n + 1, 0.0, 0.0, 0.0, 100.0, 80.0, 60.0) for n in range(6)]
    wall = [row(0, n + 1, 100.0 * (n % 7), 80.0 * (n // 7 % 3), 0.0, 100.0, 80.0, 60.0) for n in range(21)]
    many = normalized_lines([M.line("M", 100, 80, 60, 300, 1.0)])
    heap = [row(0, n + 1, 0.0, 0.0, 0.0, 100.0, 80.0, 60.0) for n in range(40)]
    cases = [
        ("good", dict(truck=t, lines=lines, settings=s, rows=good,
                      unplaced=[{"line": 0, "count": 3, "reason": "space"}, {"line": 1, "count": 3, "reason": "time"},
                                {"line": 2, "count": 2, "reason": "custom reason"}]), {}),
        ("every keyword", dict(truck=t, lines=lines, settings=s, rows=good,
                               unplaced=[{"line": 0, "count": 3, "reason": "space"},
                                         {"line": 1, "count": 3, "reason": "payload"},
                                         {"line": 2, "count": 2, "reason": "group"}]),
         dict(strategy="by hand", runtime_s=12.3456, variants_run=7, variants_total=9, notes=["one", "two"],
              load_number=4, edited=False, offsets=[100, 200, 300], hash_value="h", plan_id="lp-fixed",
              search_label="pallet")),
        ("edited valid", dict(truck=t, lines=lines, settings=s, rows=good,
                              unplaced=[{"line": 0, "count": 3, "reason": "manual"},
                                        {"line": 1, "count": 3, "reason": "manual"},
                                        {"line": 2, "count": 2, "reason": "manual"}]), dict(edited=True, plan_id="p-e")),
        ("edited invalid", dict(truck=t, lines=lines, settings=s, rows=pile, unplaced=[]),
         dict(edited=True, plan_id="p-e")),
        ("invalid", dict(truck=t, lines=lines, settings=s, rows=pile, unplaced=[]), dict(plan_id="p-i")),
        ("whole numbers in rows", dict(truck=t, lines=lines, settings=s, rows=whole,
                                       unplaced=[{"line": 0, "count": 4, "reason": "space"},
                                                 {"line": 1, "count": 3, "reason": "space"},
                                                 {"line": 2, "count": 2, "reason": "space"}]), dict(plan_id="p-w")),
        ("counts that are zero or less", dict(truck=t, lines=lines, settings=s, rows=good,
                                              unplaced=[{"line": 0, "count": 3, "reason": "space"},
                                                        {"line": 1, "count": 0, "reason": "space"},
                                                        {"line": 2, "count": -1, "reason": "space"},
                                                        {"line": 1, "count": 3.0, "reason": "door"}]),
         dict(plan_id="p-z")),
        ("empty", dict(truck=t, lines=lines, settings=s, rows=[], unplaced=[]), dict(plan_id="p-0")),
        ("empty no lines", dict(truck=tn, lines=[], settings=s, rows=[], unplaced=[]), dict(plan_id="p-0")),
        ("unknown weights only", dict(truck=t, lines=lines, settings=s, rows=[good[3]],
                                      unplaced=[{"line": 0, "count": 6, "reason": "space"},
                                                {"line": 1, "count": 3, "reason": "space"},
                                                {"line": 2, "count": 2, "reason": "space"}]), dict(plan_id="p-u")),
        ("one unknown unit of one", dict(truck=tp, lines=normalized_lines([M.line("B", 50, 40, 30, 1, None)]),
                                         settings=s, rows=[row(0, 1, 0.0, 0.0, 0.0, 50.0, 40.0, 30.0)], unplaced=[]),
         dict(plan_id="p-u1")),
        ("axles and preset", dict(truck=tp, lines=known, settings=s,
                                  rows=[row(0, n + 1, 100.0 * n, 100.0, 0.0, 100.0, 80.0, 60.0) for n in range(6)]
                                  + [row(1, 1, 0.0, 0.0, 0.0, 30.0, 30.0, 200.0),
                                     row(1, 2, 700.0, 200.0, 0.0, 30.0, 30.0, 200.0)], unplaced=[]),
         dict(plan_id="p-a", variants_total=0)),
        ("no payload limit", dict(truck=tn, lines=known, settings=s,
                                  rows=[row(0, 1, 0.0, 0.0, 0.0, 100.0, 80.0, 60.0)],
                                  unplaced=[{"line": 0, "count": 5, "reason": "space"},
                                            {"line": 1, "count": 2, "reason": "space"}]), dict(plan_id="p-n")),
        ("access off blocked", dict(truck=t, lines=many, settings=P.normalize_settings({"enforce_access": False}),
                                    rows=[wall[20], wall[13], wall[6]] + wall[:6],
                                    unplaced=[{"line": 0, "count": 291, "reason": "space"}]), dict(plan_id="p-b")),
        ("access on blocked", dict(truck=t, lines=many, settings=s, rows=[wall[20], wall[13], wall[6]] + wall[:6],
                                   unplaced=[{"line": 0, "count": 291, "reason": "space"}]), dict(plan_id="p-b")),
        ("reach without limit rule", dict(truck=t, lines=many, settings=P.normalize_settings({"reach_limit_cm": 10,
                                                                                            "enforce_access": False}),
                                          rows=wall, unplaced=[{"line": 0, "count": 279, "reason": "space"}]),
         dict(plan_id="p-r")),
        ("orders and rules", dict(truck=t, lines=lines,
                                  settings=P.normalize_settings({"keep_orders_together": True, "stack_rules": [
                                      {"lower": "x", "upper": "y", "allowed": False}]}),
                                  rows=good + [row(2, 1, 200.0, 0.0, 0.0, 30.0, 30.0, 200.0)],
                                  unplaced=[{"line": 0, "count": 3, "reason": "space"},
                                            {"line": 1, "count": 3, "reason": "space"},
                                            {"line": 2, "count": 1, "reason": "group"}]), dict(plan_id="p-o")),
        ("more than 200 findings", dict(truck=t, lines=many, settings=s, rows=heap,
                                        unplaced=[{"line": 0, "count": 260, "reason": "space"}]), dict(plan_id="p-m")),
        ("offsets that are floats", dict(truck=t, lines=lines, settings=s, rows=good,
                                         unplaced=[{"line": 0, "count": 3, "reason": "space"},
                                                   {"line": 1, "count": 3, "reason": "space"},
                                                   {"line": 2, "count": 2, "reason": "space"}]),
         dict(plan_id="p-f", offsets=[1.0, 2.5, 0])),
        ("unknown mode label", dict(truck=t, lines=lines, settings={**s, "mode": "nonsense"}, rows=good, unplaced=[]),
         dict(plan_id="p-x")),
        ("row for a line that is not there", dict(truck=t, lines=lines, settings=s,
                                                 rows=[row(7, 1, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0)], unplaced=[]), {}),
        ("truck with a broken structure", dict(truck=P.normalize_truck(M.truck(structures=[{"name": "N"}])),
                                               lines=lines, settings=s, rows=[], unplaced=[]), {}),
    ]
    out = []
    for name, a, kw in cases:
        res = outcome(P.build_plan, copy.deepcopy(a["truck"]), copy.deepcopy(a["lines"]), copy.deepcopy(a["settings"]),
                      copy.deepcopy(a["rows"]), copy.deepcopy(a["unplaced"]), **copy.deepcopy(kw))
        if "result" in res and "plan_id" not in kw:
            res["result"]["id"] = "p-"
        out.append({"name": name, **a, "kwargs": kw, "out": res})
    reasons = []
    truck = P.effective_truck(t)
    for reason in ("size", "space", "door", "payload"):
        for raw in (M.line("R", 100, 100, 300, 1, 1.0, rotation="upright"), M.line("R", 100, 100, 300, 1, 1.0),
                    M.line("R", 100, 100, 300, 1, 1.0, rotation="fixed", floor_only=True),
                    M.line("R", 900, 100, 100, 1, 1.0, rotation="fixed"), M.line("R", 50, 50, 50, 1, 1.0, stackable=False),
                    M.line("R", 243.840001, 243.8400005, 792.48, 1, 1.0, rotation="upright")):
            line = P.normalize_line(raw)
            reasons.append({"reason": reason, "line": line, "out": P.refine_reason(reason, line, truck)})
    write("build", {"cases": out, "reasons": reasons, "truck": t})


# --------------------------------------------------------------------------------------------- re-checking
def base_plans() -> dict:
    def plan(truck, lines, settings):
        p = P.plan_truck(P.normalize_truck(truck), normalized_lines(lines), P.normalize_settings(settings))
        assert p["summary"]["variants_run"] == p["summary"]["variants_total"] and p["valid"]
        return p
    return {
        "small": plan(M.truck("box_26"), SMALL, Q),
        "tiny": plan(TINY_TRUCK, SMALL, Q),
        "rules": plan(M.truck("box_26", structures=[WELL, DECK], clearance_top_cm=20, verified=False),
                      [M.line("DRUM", 60, 60, 90, 4, 150.0, rotation="fixed", floor_only=True, stackable=False),
                       M.line("BOX", 60, 40, 40, 12, 12.0, handling="Keep dry"),
                       M.line("TV", 140, 20, 85, 3, 20.0, rotation="upright", fragile=True),
                       M.line("NW", 50, 50, 50, 3)], {**Q, "keep_orders_together": True}),
    }


def apply_ops(plan: dict, ops: list) -> dict:
    p = copy.deepcopy(plan)
    for op in ops:
        kind = op[0]
        if kind == "set":            # ["set", path..., value]
            target = p
            for k in op[1:-2]:
                target = target[k]
            target[op[-2]] = op[-1]
        elif kind == "add":          # ["add", path..., delta]
            target = p
            for k in op[1:-2]:
                target = target[k]
            target[op[-2]] += op[-1]
        elif kind == "del":          # ["del", path...]
            target = p
            for k in op[1:-1]:
                target = target[k]
            del target[op[-1]]
        elif kind == "append":       # ["append", path..., value]
            target = p
            for k in op[1:-1]:
                target = target[k]
            target.append(op[-1])
        elif kind == "swap":         # ["swap", path..., key a, key b]
            target = p
            for k in op[1:-2]:
                target = target[k]
            target[op[-2]], target[op[-1]] = target[op[-1]], target[op[-2]]
        else:
            raise ValueError(kind)
    return p


def part_check() -> None:
    bases = base_plans()
    pl = "placements"
    edits = [
        ("small", []), ("tiny", []), ("rules", []),
        ("small", [["add", pl, 3, "x", 20]]), ("small", [["set", pl, 27, "x", 791.48]]),
        ("small", [["add", pl, 0, "z", 15]]), ("small", [["swap", pl, 5, "l", "h"]]),
        ("small", [["del", pl, 27]]), ("small", [["del", pl, 0]]), ("small", [["del", pl, 27], ["del", pl, 26]]),
        ("tiny", [["del", pl, 0]]), ("tiny", [["del", pl, 3], ["set", "unplaced", 0, "count", 99]]),
        ("tiny", [["set", "unplaced", 0, "reason", "nonsense"]]), ("tiny", [["set", "unplaced", 0, "reason", "time"]]),
        ("tiny", [["set", "unplaced", 0, "line", 0.0]]), ("tiny", [["set", "unplaced", []]]),
        ("tiny", [["set", "unplaced", None]]), ("tiny", [["set", "unplaced", ["x", 5, None]]]),
        ("tiny", [["append", "unplaced", {"line": 1, "count": 1, "reason": "payload"}]]),
        ("tiny", [["set", "unplaced", 0, "count", 1.5]]), ("tiny", [["del", "unplaced", 0, "reason"]]),
        ("small", [["set", pl, 0, "unit", 5], ["set", pl, 1, "unit", 5], ["set", pl, 2, "unit", 0],
                   ["set", pl, 3, "unit", -4], ["set", pl, 4, "unit", "9"], ["set", pl, 5, "unit", 2.9],
                   ["set", pl, 6, "unit", None], ["del", pl, 7, "unit"], ["set", pl, 8, "unit", 99],
                   ["set", pl, 9, "unit", True]]),
        ("small", [["set", pl, 0, "unit", "x"]]), ("small", [["set", pl, 0, "unit", [1]]]),
        # (not here: a unit number beyond the range of a 32-bit whole number, which the engine's placement
        #  cannot hold in the rewrite)
        ("small", [["set", pl, 0, "locked", 1], ["set", pl, 1, "locked", "yes"], ["set", pl, 2, "locked", 0],
                   ["del", pl, 3, "locked"]]),
        ("small", [["set", pl, 2, "line", "0"]]), ("small", [["set", pl, 2, "line", 0.9]]),
        ("small", [["set", pl, 2, "line", True]]), ("small", [["set", pl, 2, "line", 3]]),
        ("small", [["set", pl, 2, "line", -1]]), ("small", [["set", pl, 2, "line", None]]),
        ("small", [["set", pl, 2, "line", "x"]]), ("small", [["del", pl, 2, "line"]]),
        ("small", [["set", pl, 2, "line", NAN]]), ("small", [["set", pl, 2, "line", INF]]),
        ("small", [["set", pl, 2, "line", [0]]]), ("small", [["set", pl, 2, "line", 1.0]]),
        ("small", [["del", pl, 4, "w"]]), ("small", [["set", pl, 4, "w", None]]), ("small", [["set", pl, 4, "w", "wide"]]),
        ("small", [["set", pl, 4, "w", "40.0"]]), ("small", [["set", pl, 4, "w", True]]),
        ("small", [["set", pl, 4, "w", 0]]), ("small", [["set", pl, 4, "h", -5]]), ("small", [["set", pl, 4, "l", 0.0]]),
        ("small", [["set", pl, 4, "x", " 12.5 "]]), ("small", [["set", pl, 4, "x", [1]]]),
        ("small", [["set", pl, 4, "w", NAN]]),
        # a length, a height or a position that is "not a number": the engine fails on it where it takes the
        # whole number of a quotient (the slab of a unit along the length, the cell across the trailer)
        ("small", [["set", pl, 4, "l", NAN]]), ("small", [["set", pl, 4, "h", NAN]]),
        ("small", [["set", pl, 4, "x", NAN]]), ("small", [["set", pl, 4, "y", NAN]]),
        ("small", [["set", pl, 4, "z", NAN]]), ("small", [["set", pl, 0, "x", NAN], ["set", pl, 1, "l", NAN]]),
        ("small", [["set", pl, 4, "x", INF]]), ("small", [["set", pl, 4, "y", INF]]),
        ("small", [["set", pl, 4, "z", -INF]]), ("small", [["set", pl, 4, "l", INF]]),
        ("small", [["set", pl, 1, "junk"]]), ("small", [["set", pl, 1, None]]), ("small", [["set", pl, 1, [1, 2]]]),
        ("small", [["set", pl, 1, 5]]), ("small", [["set", pl, 1, {}]]),
        ("small", [["set", pl, None]]), ("small", [["set", pl, []]]), ("small", [["set", pl, "abc"]]),
        ("small", [["set", pl, {"a": 1}]]), ("small", [["del", pl]]),
        ("small", [["append", pl, {"line": 0, "x": 700, "y": 0, "z": 0, "l": 60, "w": 40, "h": 40}]]),
        ("small", [["append", pl, {"line": 2, "unit": 1, "x": 700.0, "y": 0.0, "z": 0.0, "l": 30.0, "w": 30.0, "h": 30.0,
                                   "extra": "ignored"}]]),
        ("small", [["set", "truck", None]]), ("small", [["set", "truck", {}]]), ("small", [["del", "truck"]]),
        ("small", [["set", "truck", "length_cm", 0]]), ("small", [["set", "truck", "length_cm", 300]]),
        ("small", [["set", "truck", "door_width_cm", 999]]), ("small", [["set", "truck", "max_payload_kg", 50]]),
        ("small", [["set", "truck", "structures", [WELL]]]), ("small", [["set", "truck", "structures", [{"name": "N"}]]]),
        ("small", [["set", "truck", "clearance_top_cm", 100]]), ("small", [["set", "truck", "verified", False],
                                                                          ["set", "truck", "preset", "box"]]),
        ("small", [["set", "truck", "front_support_cm", 50], ["set", "truck", "rear_support_cm", 600]]),
        ("small", [["set", "settings", None]]), ("small", [["set", "settings", {"mode": "nonsense"}]]),
        ("small", [["set", "settings", "enforce_access", False]]), ("small", [["set", "settings", "min_support", 2]]),
        ("small", [["set", "settings", "keep_orders_together", True]]),
        ("small", [["set", "settings", "stack_rules", [{"lower": "a", "upper": "b"}]]]),
        ("small", [["set", "settings", "mode", "max_cube"]]),
        ("small", [["set", "lines", None]]), ("small", [["set", "lines", []]]),
        ("small", [["set", "lines", 0, "length_cm", None]]), ("small", [["set", "lines", 0, "quantity", 2.5]]),
        ("small", [["set", "lines", 0, "quantity", 3]]), ("small", [["set", "lines", 0, "quantity", 40]]),
        ("small", [["set", "lines", 0, "quantity", "12"]]), ("small", [["set", "lines", 0, "weight_kg", None]]),
        ("small", [["set", "lines", 0, "weight_kg", None], ["set", "lines", 1, "weight_kg", 0],
                   ["set", "lines", 2, "weight_kg", ""]]),
        ("small", [["set", "lines", 0, "rotation", "fixed"]]), ("small", [["set", "lines", 2, "floor_only", True]]),
        ("small", [["set", "lines", 1, "stackable", False]]), ("small", [["set", "lines", 1, "handling", " Fragile "]]),
        ("small", [["set", "lines", 1, "freight_type", "barrel"]]), ("small", [["del", "lines", 2]]),
        ("small", [["set", "lines", 0, "id", "f-renamed"], ["set", "lines", 0, "sku", ""], ["set", "lines", 0, "name", ""]]),
        ("small", [["set", "unit_offsets", [5, 6, 7]]]), ("small", [["set", "unit_offsets", [5, 6]]]),
        ("small", [["set", "unit_offsets", "x"]]), ("small", [["set", "unit_offsets", None]]),
        ("small", [["set", "unit_offsets", [1.5, 0, 0]]]), ("small", [["del", "unit_offsets"]]),
        ("small", [["set", "summary", None]]), ("small", [["set", "summary", {}]]),
        ("small", [["set", "summary", {"runtime_s": "3.21"}]]), ("small", [["set", "summary", {"runtime_s": 7}]]),
        ("small", [["set", "summary", {"runtime_s": "soon"}]]), ("small", [["set", "summary", "text"]]),
        ("small", [["set", "load_number", 4]]), ("small", [["set", "load_number", "5"]]),
        ("small", [["set", "load_number", 2.9]]), ("small", [["set", "load_number", None]]),
        ("small", [["set", "load_number", "x"]]), ("small", [["set", "load_number", 0]]),
        ("small", [["set", "input_hash", None]]), ("small", [["set", "input_hash", 123]]),
        ("small", [["set", "id", None]]), ("small", [["set", "id", ""]]), ("small", [["set", "id", 77]]),
        ("small", [["del", "id"]]),
        ("rules", [["add", pl, 0, "x", 5]]), ("rules", [["add", pl, 0, "z", 30]]),
        ("rules", [["swap", pl, 0, "l", "h"]]), ("rules", [["del", pl, 0], ["del", pl, 0], ["del", pl, 0]]),
        ("rules", [["set", pl, 5, "x", 310.0], ["set", pl, 5, "y", 0.0], ["set", pl, 5, "z", 0.0]]),
        ("rules", [["set", pl, 6, "z", 200.0]]), ("rules", [["set", "settings", "keep_orders_together", False]]),
        ("rules", [["set", "lines", 1, "order_number", "SO-1"], ["set", "lines", 2, "order_number", "SO-1"],
                   ["del", pl, 21]]),
    ]
    cases = []
    for base, ops in edits:
        edited = apply_ops(bases[base], ops)
        res = outcome(P.check_plan, copy.deepcopy(edited))
        random_id = "result" in res and not edited.get("id")
        if random_id:
            res["result"]["id"] = "p-"
        lines_given = edited.get("lines") or []
        cases.append({"base": base, "ops": ops, "out": res, "random_id": random_id,
                      "random_line_ids": any(not (isinstance(d, dict) and str(d.get("id") or "").strip())
                                             for d in lines_given)})
    write("check", {"bases": bases, "cases": cases})


# --------------------------------------------------------------------------------------------- orientations
def part_orientations() -> None:
    lines = [M.line("ANY", 60, 40, 30, 1, 1.0), M.line("CUBE", 40, 40, 40, 1, 1.0), M.line("SQ", 60, 60, 30, 1, 1.0),
             M.line("UP", 60, 40, 30, 1, 1.0, rotation="upright"), M.line("UPSQ", 40, 40, 30, 1, 1.0, rotation="upright"),
             M.line("FIX", 60, 40, 30, 1, 1.0, rotation="fixed"), M.line("LONG", 300, 15, 15, 1, 1.0, freight_type="long"),
             M.line("LONG2", 300, 20, 15, 1, 1.0, freight_type="long"),
             M.line("AU", 60, 40, 30, 1, 1.0, allowed_up=["length"]),
             M.line("AU2", 60, 40, 30, 1, 1.0, allowed_up=["width", "height"]),
             M.line("AUUP", 60, 40, 30, 1, 1.0, allowed_up=["length"], rotation="upright"),
             M.line("BAD", 60, 40, None, 1, 1.0), M.line("F", 33.3, 44.4, 55.5, 1, 1.0),
             M.line("WARN", 60, 40, 30, 0)]
    plan = {"lines": lines, "settings": {"mode": "quick"}}
    cases = [{"plan": plan, "index": i, "out": outcome(P.orientations, copy.deepcopy(plan), i)}
             for i in range(-2, len(lines) + 2)]
    for other in ({}, {"lines": None}, {"lines": lines, "settings": {"mode": "x"}}, {"lines": [None, {}]},
                  {"lines": [lines[0]], "settings": None}):
        cases.append({"plan": other, "index": 0, "out": outcome(P.orientations, copy.deepcopy(other), 0)})
    write("orientations", {"cases": cases})


PARTS = {"constants": part_constants, "num": part_num, "settings": part_settings, "trucks": part_trucks,
         "lines": part_lines, "summary": part_summary, "hash": part_hash, "options": part_options,
         "checks": part_checks, "build": part_build, "plans": part_plans, "check": part_check,
         "orientations": part_orientations}

if __name__ == "__main__":
    for part in (sys.argv[1:] or list(PARTS)):
        t0 = time.perf_counter()
        PARTS[part]()
        print(f"{part}: {time.perf_counter() - t0:.1f} s", flush=True)
