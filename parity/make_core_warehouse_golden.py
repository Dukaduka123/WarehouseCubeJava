"""Reference results for com.warehousecube.core.Warehouse, from the original wcapp.warehouse.

Run with the original's interpreter and sources:

    PYTHONPATH=../WarehouseCubeApp/src ../WarehouseCubeApp/.venv/Scripts/python.exe parity/make_core_warehouse_golden.py

Writes src/test/resources/golden/core/warehouse_*.json and the case folding table
src/main/resources/com/warehousecube/core/casefold.txt.

The clock (``warehouse.now``) is replaced by a counter that starts again for every case, so
whole documents can be compared; the Java tests install the same counter.
"""

from __future__ import annotations

import copy
import hashlib
import json
import os
import random
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
ORIGINAL = os.path.normpath(os.path.join(HERE, "..", "..", "WarehouseCubeApp"))
sys.path.insert(0, os.path.join(ORIGINAL, "tests"))

from wcapp import planner as P          # noqa: E402
from wcapp import warehouse as W        # noqa: E402
import manifests as M                   # noqa: E402
import pallet_scenarios as S            # noqa: E402

OUT = os.path.join(HERE, "..", "src", "test", "resources", "golden", "core")
RES = os.path.join(HERE, "..", "src", "main", "resources", "com", "warehousecube", "core")


# ---------------------------------------------------------------------------------- clock
class Clock:
    n = 0


def tick() -> str:
    Clock.n += 1
    n = Clock.n
    return "2026-01-31T%02d:%02d:%02d+00:00" % (10 + n // 3600, n // 60 % 60, n % 60)


W.now = tick


def reset():
    Clock.n = 0


# -------------------------------------------------------------------------------- helpers
def digest(doc) -> str:
    return hashlib.sha1(json.dumps(doc, sort_keys=True).encode()).hexdigest()


def outcome(fn):
    try:
        return {"ok": fn()}
    except P.PlanError as e:
        return {"error": str(e), "kind": type(e).__name__}
    except Exception as e:                                  # the request breaks down: not a message for the user
        return {"crash": type(e).__name__}


def inspect(project, full_units=False) -> dict:
    out = {
        "views": outcome(lambda: W.views(project)),
        "totals": outcome(lambda: W.totals(project)),
        "order_rows": outcome(lambda: W.order_rows(project)),
        "account": outcome(lambda: W.account(project)),
        "on": outcome(lambda: W.on_pallets(project)),
        "assigned": outcome(lambda: sorted(W.assigned_labels(project))),
        "next": outcome(lambda: W.next_label(project)),
        "next_sim": outcome(lambda: W.next_label(project, "SIM")),
    }
    units = outcome(lambda: W.unit_assignments(project))
    if "ok" in units:
        rows = units["ok"]
        units = {"ok": {"n": len(rows), "sha1": digest(rows), "rows": rows if (full_units or len(rows) <= 30) else None}}
    out["units"] = units
    return json.loads(json.dumps(out))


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


def make_fits(spec):
    if spec is None:
        return None

    def fits(contents):
        if any(k in contents for k in spec.get("never") or []):
            return False
        if spec.get("max_boxes") is not None and sum(contents.values()) > spec["max_boxes"]:
            return False
        if spec.get("max_kinds") is not None and len(contents) > spec["max_kinds"]:
            return False
        return True
    return fits


def extras(fits=None, override=None):
    extra = {"x_edit": x_edit}
    if fits is not None:
        f = make_fits(fits)
        extra["simulate"] = lambda project, a: W.a_simulate(project, a, f)
    if override:
        extra[override] = x_edit
    return extra


def run_apply(raw, action, fits=None, override=None, with_inspect=True, full_units=False):
    reset()
    res = outcome(lambda: W.apply(copy.deepcopy(raw), copy.deepcopy(action), extras(fits, override)))
    if "ok" in res:
        project, message = res["ok"]
        res = {"ok": {"project": project, "message": message}}
        if with_inspect:
            res["inspect"] = inspect(project, full_units)
    return json.loads(json.dumps(res))


def write(name, doc):
    os.makedirs(OUT, exist_ok=True)
    path = os.path.join(OUT, f"warehouse_{name}.json")
    with open(path, "w", encoding="utf-8", newline="\n") as f:
        json.dump(doc, f, separators=(",", ":"))
    print(f"{name:12s} {os.path.getsize(path) / 1024:9.1f} KB")
    return os.path.getsize(path)


# ----------------------------------------------------------------------- case fold table
def casefold_table():
    os.makedirs(RES, exist_ok=True)
    rows = []
    for cp in range(0x110000):
        if 0xD800 <= cp <= 0xDFFF:
            continue
        c = chr(cp)
        f = c.casefold()
        if f != c:
            rows.append("%X\t%s" % (cp, " ".join("%X" % ord(x) for x in f)))
    with open(os.path.join(RES, "casefold.txt"), "w", encoding="ascii", newline="\n") as f:
        f.write("\n".join(rows) + "\n")
    return rows


# ------------------------------------------------------------------------------ constants
def constants():
    return {
        "PACKING": list(W.PACKING), "LOADING": list(W.LOADING), "PACKING_LABELS": W.PACKING_LABELS,
        "LOADING_LABELS": W.LOADING_LABELS, "SOURCES": list(W.SOURCES), "EXCEPTIONS": W.EXCEPTIONS,
        "STACK_MODES": W.STACK_MODES, "STRATEGIES": W.STRATEGIES, "PALLET_SETTINGS": W.PALLET_SETTINGS,
        "PALLET_DEFAULTS": W.PALLET_DEFAULTS, "LOAD_DEFAULTS": W.LOAD_DEFAULTS, "MAX_PALLETS": W.MAX_PALLETS,
        "MAX_VERSIONS": W.MAX_VERSIONS, "MAX_EVENTS": W.MAX_EVENTS, "TOL": W.TOL, "ACTIONS": list(W.ACTIONS),
    }


# ----------------------------------------------------------------------------------- text
def text_cases(fold_rows):
    values = [None, "", " ", "PLT-001", "  plt-001 ", "Plt\t\n 001", "a\u00a0b", "a\u2003\u2003b", "\u3000x\u3000",
              "\x1c\x1d a \x1e\x1f", "\x85x\x85", "x\u200by", "STRASSE", "Stra\u00dfe", "\u0130stanbul", "I\u0307",
              "\u03a3\u0391\u03a3", "\u03c3\u03b1\u03c2", "\ufb01sh", "\u01c5", "\u212a", "\u017f", "\u1e9e", "\U00010400",
              "\U0001f600 box", "A" * 70, " " + "b" * 64 + "c", "\U00010400" * 70, 0, 1, -5, 2.5, 0.0, 1e20, 1e-7, True, False,
              [], [1, "a"], ["it's"], {}, {"a": 1, "b": [None, True, 1.5]}, "it's", 'say "x"', "tab\there", "a  b   c",
              "\u1680a\u1680", "\u2028\u2029", "\u202f\u205f", "\x0b\x0c", "a\x00b", "\ud7ff"]
    for chunk in range(0, len(fold_rows), 40):                          # every folded character, in groups
        values.append("-".join(chr(int(r.split("\t")[0], 16)) for r in fold_rows[chunk:chunk + 40]))
    rng = random.Random(5)
    alphabet = "aA zZ\t\u00df\u0130\u03a3-_0\u00e9\u00c9\u3000\u00a0\u0131\u01c4"
    for _ in range(200):
        values.append("".join(rng.choice(alphabet) for _ in range(rng.randint(0, 80))))
    return [{"in": v, "key": W.key_of(v), "label": W.clean_label(v)} for v in values]


# -------------------------------------------------------------------------------- junk
JUNK = [None, True, False, 0, 1, -1, 3, 2.5, -0.0, 0.4, 1e300, -7.9, 200, "", " ", "abc", "12", " 7 ", "-3", "1e2", "2.5",
        "nan", "inf", "1_000", "\u0663", "  Mixed\tCase  LABEL ", "\u01c5 \u00df \u0130", "x" * 140, [], [1], ["a", "b"],
        {}, {"a": 1}, {"line_id": "f-A", "count": 2}, [{"line_id": "f-A", "count": 2}], "empty", "packed", "simulated",
        "double", "min_pallets", "damaged", "by_packed", [{"a": "x", "b": "y"}, {"a": " ", "b": "z"}, 5, {"a": 1, "b": 2}]]


def settings_cases():
    cases = [None, {}, {"unknown": 1}, dict(W.PALLET_SETTINGS),
             {"length_cm": "120", "width_cm": 80, "deck_height_cm": 0, "max_height_cm": 1, "tare_kg": "25"},
             {"deck_height_cm": 14.4, "max_height_cm": 15.4}, {"deck_height_cm": 14.4, "max_height_cm": 15.5},
             {"overhang_cm": 15.0}, {"overhang_cm": 15.1}, {"overhang_cm": -2}, {"overhang_cm": "7.5"},
             {"min_top_coverage": 0.49}, {"min_top_coverage": 1.2}, {"min_top_coverage": 0.65},
             {"stack_clearance_cm": 0}, {"stack_clearance_cm": -1}, {"stack_weight_ratio": 0}, {"stack_weight_ratio": 2},
             {"volume_goal_m3": 60}, {"volume_goal_m3": 0}, {"volume_goal_m3": "abc"},
             {"separation_rules": [{"a": " Food ", "b": "Chemicals"}, {"a": "", "b": "x"}, {"a": 5, "b": 2.5},
                                   {"a": ["q"], "b": {"k": "it's"}}, "text", None, {"b": "only"}, {"a": True, "b": False}]},
             {"separation_rules": "ab"}, {"separation_rules": {"a": "x", "b": "y"}}, {"separation_rules": 7},
             {"strategy": "best_trailer_fit", "stack_mode": "single"}, {"strategy": "nope", "stack_mode": "triple"},
             {"strategy": ["balanced"], "stack_mode": {"k": 1}}, [], "", 0]
    for key in W.PALLET_SETTINGS:
        for v in JUNK:
            cases.append({key: v})
    rng = random.Random(11)
    keys = list(W.PALLET_SETTINGS) + ["extra"]
    for _ in range(120):
        cases.append({k: rng.choice(JUNK) for k in rng.sample(keys, rng.randint(1, 8))})
    return [{"raw": copy.deepcopy(c), "out": json.loads(json.dumps(outcome(lambda: W.normalize_settings(copy.deepcopy(c)))))}
            for c in cases]


def box(line_id="f-A", **more):
    return {"line_id": line_id, "x": 0, "y": 0.0, "z": 15.24, "l": 60, "w": 40.0, "h": 30, **more}


def arrangement_doc(**more):
    return {"boxes": [box(), box("f-A", x=60)], "key": "k1", "length_cm": 121.92, "width_cm": 101.6, "height_cm": 75,
            "space": {"used": 0.5}, "source": "optimize", "at": "2026-01-01T00:00:00+00:00", **more}


def pallet_cases():
    good = {"label": " plt-7 ", "barcode": " 0012345 ", "source": "imported", "packing_status": "packed",
            "contents": [{"line_id": "f-A", "count": 4}, {"line_id": "f-B", "count": "3"}, {"line_id": "f-A", "count": 2.9}],
            "base": {"length_cm": 120, "width_cm": "80", "deck_height_cm": 0, "tare_kg": 0, "max_height_cm": 200,
                     "max_gross_kg": None, "other": 1},
            "measured": {"length_cm": 121, "height_cm": "140.5", "gross_kg": 0},
            "arrangement": arrangement_doc(metrics={"m": 1}, steps=[1], validation=None, before={}, notes="n", other=1),
            "proposal": arrangement_doc(key=5),
            "estimate": {"key": "k2", "length_cm": 121.92, "width_cm": 101.6, "height_cm": 80, "fits": 1,
                         "pallets_needed": 2.0, "top_coverage": "0.9", "boxes": [box()], "space": {"a": 1}},
            "stackable": 1, "may_top": 0, "max_top_load_kg": "250", "destination": "  Columbus, OH ", "note": " kept as typed ",
            "exception": {"reason": "damaged", "note": "x" * 600, "at": 5},
            "loaded": {"truck_id": 7, "x": 0, "y": 1, "z": 2, "l": 3, "w": 4, "h": 5, "on": " plt-1 ", "seq": "3",
                       "at": None},
            "origin": [" a ", "", None, 5, "B  b"], "created_at": None, "sim_raised": {"f-A": 2}, "stacked_on": "PLT-1",
            "state": "empty", "simulated": 0, "unknown": True}
    cases = [None, {}, good, {**good, "source": "simulated", "sim_raised": {"f-A": "2", "f-B": 1.7}},
             {**good, "simulated": True, "sim_raised": {"f-A": "x"}}, {**good, "simulated": True, "sim_raised": {}},
             {**good, "simulated": True, "sim_raised": {"f-A": None}},
             {"label": "x", "base": {}}, {"label": "x", "measured": {}}, {"label": "x", "base": {"length_cm": -1}},
             {"label": "x", "base": {"deck_height_cm": -1, "tare_kg": "abc"}}, {"label": "x", "base": {"deck_height_cm": 0}},
             {"label": "x", "measured": {"length_cm": 0, "gross_kg": None}}, {"label": "x", "measured": {"gross_kg": 300}},
             {"label": "x", "estimate": {}}, {"label": "x", "exception": {}}, {"label": "x", "loaded": {}},
             {"label": "x", "exception": {"reason": "nope"}}, {"label": "x", "exception": {"note": 5, "at": "t"}},
             {"label": "x", "exception": {"reason": ["damaged"]}}, {"label": "x", "exception": {"reason": 5}},
             {"label": "x", "loaded": {"x": 0, "y": 0, "z": 0, "l": 1, "w": 1, "h": 1}},
             {"label": "x", "loaded": {"x": 0, "y": 0, "z": 0, "l": 1, "w": 1}},
             {"label": "x", "loaded": {"x": "1.5", "y": True, "z": 0, "l": 1, "w": 1, "h": 1, "as_planned": None, "on": 0,
                                       "seq": None}},
             {"label": "x", "loaded": {"x": 0, "y": 0, "z": 0, "l": 1, "w": 1, "h": 1, "as_planned": 0, "seq": "x"}},
             {"label": "x", "loaded": {"x": 0, "y": 0, "z": 0, "l": 1, "w": 1, "h": [], "seq": 2.9}},
             {"label": "x", "loaded": {"x": 0, "y": 0, "z": 0, "l": 1, "w": 1, "h": 1, "seq": 12345678901234567890}},
             {"label": "x", "contents": [{"line_id": "f-A", "count": 4611686018427387904}, {"line_id": 5, "count": True},
                                         {"line_id": 5.5, "count": "\u0663"}, {"line_id": None, "count": 1},
                                         {"line_id": "f-Z", "count": 0}, {"line_id": "f-Y", "count": -2}, {"count": 3},
                                         {"line_id": "f-X"}, {"line_id": "f-W", "count": None}, "text", 5, None,
                                         ["line_id", "count"], {"line_id": "f-V", "count": "1_0"},
                                         {"line_id": "f-U", "count": float("nan")}, {"line_id": ["l"], "count": 2}]},
             {"label": "x", "contents": "abc"}, {"label": "x", "contents": {"line_id": "f-A", "count": 1}},
             {"label": "x", "contents": 5}, {"label": "x", "contents": True},
             {"label": "x", "origin": "A b"}, {"label": "x", "origin": {"k1": 1, " k2 ": 2}}, {"label": "x", "origin": 5},
             {"label": "x", "arrangement": arrangement_doc(boxes=[])}, {"label": "x", "arrangement": arrangement_doc(boxes=5)},
             {"label": "x", "arrangement": arrangement_doc(boxes="ab")},
             {"label": "x", "arrangement": arrangement_doc(boxes={"a": 1})},
             {"label": "x", "arrangement": arrangement_doc(boxes=[box(), "x"])},
             {"label": "x", "arrangement": arrangement_doc(boxes=[box(x="1.5", y=True, z=" 2 ", l="1e1", w="nan")])},
             {"label": "x", "arrangement": arrangement_doc(boxes=[box(x=None)])},
             {"label": "x", "arrangement": arrangement_doc(boxes=[{k: v for k, v in box().items() if k != "h"}])},
             {"label": "x", "arrangement": arrangement_doc(boxes=[{k: v for k, v in box().items() if k != "line_id"}])},
             {"label": "x", "arrangement": arrangement_doc(boxes=[box(line_id=5)])},
             {"label": "x", "arrangement": {k: v for k, v in arrangement_doc().items() if k != "width_cm"}},
             {"label": "x", "arrangement": arrangement_doc(height_cm="tall")},
             {"label": "x", "arrangement": arrangement_doc(height_cm=None)},
             {"label": "x", "arrangement": arrangement_doc(space=[1], key=None, source=None, at=0)},
             {"label": "x", "estimate": {"key": "k", "length_cm": 1, "width_cm": 2, "height_cm": 3, "fits": []}},
             {"label": "x", "estimate": {"key": "k", "length_cm": 1, "width_cm": 2, "height_cm": 3}},
             {"label": "x", "estimate": {"length_cm": 1, "width_cm": 2, "height_cm": 3, "fits": True}},
             {"label": "x", "estimate": {"key": None, "length_cm": "1", "width_cm": 2, "height_cm": 3, "fits": "no",
                                         "pallets_needed": 0, "top_coverage": True, "boxes": "zz", "space": 4}},
             {"label": "x", "estimate": {"key": "k", "length_cm": 1, "width_cm": 2, "height_cm": 3, "fits": True,
                                         "pallets_needed": "three"}},
             {"label": "x", "estimate": {"key": "k", "length_cm": 1, "width_cm": 2, "height_cm": 3, "fits": True,
                                         "pallets_needed": "3", "boxes": 9}},
             {"label": "x", "estimate": {"key": "k", "length_cm": 1, "width_cm": 2, "height_cm": 3, "fits": True,
                                         "pallets_needed": [2]}},
             {"label": "x", "note": "n" * 2100, "destination": "d" * 130, "barcode": "b" * 70},
             {"label": 0}, {"label": 12}, {"label": 1.5}, {"label": ["a"]}, {"label": {"a": 1}}, {"label": True},
             {"label": "x", "stacked_on": 5}, {"label": "x", "stacked_on": ["a"]}, [], "", 0]
    for key in W.PALLET_DEFAULTS:
        for v in JUNK:
            cases.append({"label": "P-1", key: v})
    nested = {"base": ["length_cm", "width_cm", "deck_height_cm", "tare_kg", "max_height_cm", "max_gross_kg"],
              "measured": ["length_cm", "width_cm", "height_cm", "gross_kg"],
              "arrangement": ["boxes", "key", "length_cm", "width_cm", "height_cm", "space", "source", "at", "metrics"],
              "estimate": ["key", "length_cm", "width_cm", "height_cm", "fits", "pallets_needed", "top_coverage", "boxes",
                           "space"],
              "exception": ["reason", "note", "at"],
              "loaded": ["truck_id", "x", "y", "z", "l", "w", "h", "on", "seq", "at", "as_planned"]}
    for key, subs in nested.items():
        for sub in subs:
            for v in JUNK:
                doc = copy.deepcopy(good[key])
                doc[sub] = v
                cases.append({"label": "P-2", key: doc})
    for v in JUNK:
        cases.append({"label": "P-3", "contents": [{"line_id": "f-A", "count": v}, {"line_id": v, "count": 2}, v]})
        cases.append({"label": "P-4", "simulated": True, "sim_raised": {"f-A": v}})
        cases.append({"label": "P-5", "arrangement": arrangement_doc(boxes=[box(), box(x=v)])})
        cases.append({"label": "P-6", "origin": ["a", v]})
    rng = random.Random(21)
    keys = list(W.PALLET_DEFAULTS) + ["extra"]
    for _ in range(150):
        doc = copy.deepcopy(good)
        for k in rng.sample(keys, rng.randint(1, 6)):
            doc[k] = rng.choice(JUNK)
        cases.append(doc)
    return [{"raw": copy.deepcopy(c), "out": json.loads(json.dumps(outcome(lambda: W.normalize_pallet(copy.deepcopy(c)))))}
            for c in cases]


# ------------------------------------------------------------------------------- projects
def raw_scenario(fn, *args, **kwargs):
    """The project a scenario of the original's tests sends, before it is prepared."""
    keep = S.build

    def build(lines, pallets=(), truck="dry_van_53", settings=None, **more):
        trucks = [M.truck(truck)] if truck else []
        return {"name": "Synthetic scenario", "trucks": trucks, "active_truck_id": trucks[0]["id"] if trucks else None,
                "lines": list(lines), "pallets": list(pallets),
                "pallet_settings": {"tare_kg": 22.0, **(settings or {})}, **more}
    S.build = build
    try:
        return json.loads(json.dumps(fn(*args, **kwargs)))
    finally:
        S.build = keep


def rich_raw():
    """A project in every state the actions distinguish."""
    lines = [
        S.line("A", 60.0, 40.0, 30.0, 12.0, 60, 60, order_number="SO-10", max_load_kg=200.0),
        S.line("B", 40.0, 30.0, 25.0, 6.0, 120, 80, order_number="SO-10", max_load_kg=120.0, order_line="2"),
        S.line("C", 50.0, 50.0, 40.0, 18.0, 40, 10, order_number="SO-11", max_load_kg=150.0, destination="Dayton, OH",
               category="Food", fragile=True),
        S.line("D", 60.0, 40.0, 40.0, 15.0, 45, 12, order_number="SO-12", max_load_kg=150.0, stackable=False),
        S.line("E", 30.0, 30.0, 30.0, None, 9, 3, order_number="SO-12", sku="", name="No weight", destination="Dayton, OH",
               category="Chemicals", fragile=True, max_load_kg=None),
        S.line("F", None, 40.0, 40.0, 5.0, 7, 0, order_number="", sku="NO-SIZE", destination=""),
        S.line("G", 20.0, 20.0, 20.0, 1.5, 6, 0, order_number="SO-\u00dc", sku="Stra\u00dfe-1", destination="K\u00f6ln",
               rotation="upright", handling="Keep dry", allowed_up=["height"]),
        S.line("H", 25.0, 20.0, 10.0, 0.5, 0, 0, order_number="SO-12"),
    ]
    loaded = {"truck_id": "t-dry_van_53", "x": 0.0, "y": 0.0, "z": 0.0, "l": 121.92, "w": 101.6, "h": 105.24, "on": None,
              "seq": 1, "at": "2026-01-02T08:00:00+00:00"}
    pallets = [
        S.pallet("PLT-001", {"A": 20}, max_top_load_kg=400.0, barcode="BC-001"),
        S.pallet("PLT-002", {"A": 20}, stacked_on="plt-001", barcode="bc-002"),
        S.pallet("PLT-003", {"A": 20}, loaded=loaded),
        S.pallet("PLT-004", {"B": 60}, loaded={**loaded, "z": 105.24, "on": "plt-003", "seq": 2, "as_planned": False}),
        S.pallet("PLT-005", {"B": 20, "C": 10}, "in_packing", destination="Mixed dock"),
        S.pallet("PLT-006", {}, "in_packing", state="empty", note="spare"),
        S.pallet("PLT-007", {"D": 5}, measured={"height_cm": 61.0}, origin=["PLT-005"]),
        S.pallet("PLT-008", {"D": 5}, exception={"reason": "hold", "note": "customs", "at": "2026-01-02T09:00:00+00:00"},
                 measured={"length_cm": 122.0, "width_cm": 102.0, "height_cm": 70.0, "gross_kg": 99.5}),
        S.pallet("SIM-001", {"E": 3}, source="simulated", sim_raised={"f-E": 3}, base={"tare_kg": 30.0, "max_gross_kg": 40.0,
                                                                                         "max_height_cm": 100.0}),
        S.pallet("PLT-010", {"D": 2}, "packed", base={"length_cm": 100.0, "deck_height_cm": 12.0, "max_gross_kg": 50.0}),
    ]
    raw = {"name": "Rich", "trucks": [M.truck("dry_van_53")], "active_truck_id": "t-dry_van_53", "lines": lines,
           "pallets": pallets, "pallet_settings": {"tare_kg": 22.0, "separation_rules": [{"a": "Food", "b": "Chemicals"}]},
           "consolidations": [{"id": "con-1", "status": "proposed"}, {"id": "", "status": "proposed"},
                              {"id": "con-3", "status": "gone"}, "x"],
           "load": {"mode": "by_packed", "reserve": 1,
                    "plan": {"id": "lp-1", "plan": {"rows": []},
                             "units": [{"label": "plt-001", "step": 1}, {"label": "PLT-005", "step": 2, "forecast": True},
                                       {"label": "PLT-010", "step": None}, {"label": " PLT-007 ", "step": 3}]},
                    "pending": {"plan": {}, "units": "none"}, "versions": [{"n": 1}, "x"],
                    "events": [{"at": "2026-01-02T08:00:00+00:00", "kind": "loaded", "text": "PLT-003 loaded."}, 5],
                    "other": True},
           "extra_field": {"kept": True}}
    # arrangement documents need the fingerprint of the contents they were made for
    prepared = W.prepare(copy.deepcopy(raw))
    k7 = W.contents_key(prepared, W.find(prepared, "PLT-007"))
    k1 = W.contents_key(prepared, W.find(prepared, "PLT-001"))
    k10 = W.contents_key(prepared, W.find(prepared, "PLT-010"))
    raw["pallets"][6]["proposal"] = arrangement_doc(key=k7, boxes=[box("f-D"), box("f-D", x=60)], metrics={"moves": 3})
    raw["pallets"][7]["proposal"] = arrangement_doc(key="stale", boxes=[box("f-D")])
    raw["pallets"][0]["arrangement"] = arrangement_doc(key=k1, height_cm=90.0)
    raw["pallets"][0]["estimate"] = {"key": k1, "length_cm": 121.92, "width_cm": 101.6, "height_cm": 105.24, "fits": True,
                                     "pallets_needed": 1, "top_coverage": 1.0, "boxes": [box()], "space": {}}
    raw["pallets"][9]["estimate"] = {"key": k10, "length_cm": 100.0, "width_cm": 101.6, "height_cm": 52.0, "fits": False,
                                     "pallets_needed": 2, "top_coverage": 0.4, "boxes": [box("f-D")], "space": {}}
    raw["pallets"][9]["measured"] = {"height_cm": 55.0}
    raw["pallets"][2]["estimate"] = {"key": W.contents_key(prepared, W.find(prepared, "PLT-003")), "length_cm": 121.92,
                                     "width_cm": 101.6, "height_cm": 195.0, "fits": True, "pallets_needed": 1,
                                     "top_coverage": None, "boxes": [], "space": {}}
    return json.loads(json.dumps(raw))


def norm_line(key, qty, packed=0, **more):
    return P.normalize_line(S.line(key, 60.0, 40.0, 30.0, 10.0, qty, packed, **more))


def prepare_cases(bases):
    plain = lambda label, contents, **more: {"label": label, "contents": [{"line_id": k, "count": n} for k, n in contents.items()],
                                             **more}
    two = [S.line("A", 60.0, 40.0, 30.0, 10.0, 10, 0), S.line("B", 60.0, 40.0, 30.0, 10.0, 6, 6, sku="")]
    cases = [
        ("none", None), ("empty", {}), ("mixed", bases["mixed"]), ("rich", bases["rich"]), ("uniform", bases["uniform4"]),
        ("partial", bases["partial"]),
        ("no_warehouse_part", {"name": "old", "lines": [S.line("A", 60, 40, 30, 10, 5)], "trucks": [M.truck()]}),
        ("non_dict_members", {"lines": [S.line("A", 60, 40, 30, 10, 5), "x", 5, None], "trucks": ["t", M.truck()],
                              "settings": "fast", "pallets": [plain("P1", {"f-A": 2}), "x", None, 7, []],
                              "pallet_settings": None, "consolidations": "abc", "load": "by_truck"}),
        ("labels", {"lines": two, "pallets": [plain(" p1 ", {"f-A": 2}), plain("P1", {"f-A": 2}), plain("", {"f-A": 1}),
                                              plain("  ", {}), plain("p  2", {}), plain("P 2", {"f-B": 1}), {"barcode": "b"},
                                              plain("Stra\u00dfe", {}), plain("STRASSE", {"f-A": 1})]}),
        ("too_many_boxes", {"lines": two, "pallets": [plain("P1", {"f-A": 7, "f-B": 4}), plain("P2", {"f-A": 7, "f-B": 4}),
                                                      plain("P3", {"f-A": 1, "f-Z": 3}), plain("P4", {"f-B": 1})]}),
        ("packed_repair", {"lines": [S.line("A", 60, 40, 30, 10, 10, 99), S.line("B", 60, 40, 30, 10, 6, -4),
                                     S.line("C", 60, 40, 30, 10, 2.5, 1), S.line("D", 60, 40, 30, 10, -3, 2),
                                     S.line("E", 60, 40, 30, 10, None, 2), S.line("F", 60, 40, 30, 10, "8", "3"),
                                     S.line("G", 60, 40, 30, 10, 4, 1)],
                           "pallets": [plain("P1", {"f-A": 3, "f-C": 2, "f-D": 1, "f-E": 1, "f-F": 5, "f-G": 3})]}),
        ("stacks", {"lines": two, "pallets": [
            plain("L1", {"f-A": 1}), plain("U1", {"f-A": 1}, stacked_on=" l1 "),          # a stack
            plain("U2", {"f-A": 1}, stacked_on="L1"),                                      # L1 carries one already
            plain("S1", {"f-A": 1}, stacked_on="S1"),                                      # on itself
            plain("C1", {"f-A": 1}, stacked_on="C2"), plain("C2", {"f-A": 1}, stacked_on="C1"),      # on each other
            plain("E1", {}, stacked_on="L2"), plain("L2", {"f-A": 1}),                    # the upper one is empty
            plain("U3", {"f-A": 1}, stacked_on="E2"), plain("E2", {}),                     # the lower one is empty
            plain("U4", {"f-A": 1}, stacked_on="E3"), plain("E3", {"f-B": 1}, state="empty"),        # marked empty
            plain("U5", {"f-A": 1}, stacked_on="nowhere"), plain("U6", {"f-A": 1}, stacked_on=5),
            plain("U7", {"f-A": 1}, stacked_on=""), plain("U8", {"f-B": 1}, stacked_on=["L2"]),
            plain("T1", {"f-B": 1}, stacked_on="T2"), plain("T2", {"f-B": 1}, stacked_on="T3"), plain("T3", {"f-B": 1}),
        ]}),
        ("stack_lost_contents", {"lines": [S.line("A", 60, 40, 30, 10, 1, 0)], "pallets": [
            plain("L", {"f-A": 1}), plain("U", {"f-A": 1}, stacked_on="L")]}),
        ("load_shapes", {"lines": two, "load": {"mode": "x", "reserve": "", "plan": {"plan": {}, "units": []},
                                                "pending": {"plan": [], "units": []}, "versions": None, "events": "ab"}}),
        ("load_plan_units_not_list", {"lines": two, "load": {"plan": {"plan": {}, "units": {}}, "pending": 5,
                                                              "versions": {"a": 1}, "events": [{"k": 1}]}}),
        ("load_caps", {"lines": two, "load": {"versions": [{"n": i} for i in range(35)] + ["x"],
                                              "events": [{"n": i} for i in range(310)] + [None]},
                       "consolidations": [{"id": f"c{i}", "status": ["proposed", "approved", "confirmed", "rejected", "x"][i % 5]}
                                          for i in range(40)] + [{"id": 0, "status": "proposed"}, {"status": "approved"},
                                                                 {"id": "z", "status": ["approved"]}]}),
        ("bad_settings", {"lines": two, "settings": {"mode": "nope"}}),
        ("pallet_settings_list", {"lines": two, "pallet_settings": [1]}),
        ("pallets_number", {"lines": two, "pallets": 5}),
        ("duplicate_line_ids", {"lines": [S.line("A", 60, 40, 30, 10, 3, 0), S.line("A", 60, 40, 30, 10, 8, 0, sku="A2")],
                                "pallets": [plain("P1", {"f-A": 6})]}),
        ("simulated_and_loaded", {"lines": two, "pallets": [
            plain("SIM-1", {"f-A": 2}, source="simulated", sim_raised={"f-A": 2, "f-Q": "1"}),
            plain("P2", {"f-A": 2}, loaded={"x": 1, "y": 2, "z": 3, "l": 4, "w": 5, "h": 6, "truck_id": None}),
            plain("P3", {"f-A": 2}, sim_raised={"f-A": 2})]}),
    ]
    out = []
    for name, raw in cases:
        reset()
        res = outcome(lambda: W.prepare(copy.deepcopy(raw)))
        row = {"name": name, "raw": copy.deepcopy(raw), "out": res}
        if "ok" in res:
            row["inspect"] = inspect(res["ok"], full_units=True)
            row["again"] = W.prepare(copy.deepcopy(res["ok"]))             # preparing twice changes nothing more
        out.append(json.loads(json.dumps(row)))
    return out


def normalize_cases():
    """``normalize`` by itself, on freight lines that are in shape already: the notices."""
    lines = lambda: [norm_line("A", 10), norm_line("B", 6, 6, sku=""), norm_line("C", 0)]
    plain = lambda label, contents, **more: {"label": label, "contents": [{"line_id": k, "count": n} for k, n in contents.items()],
                                             **more}
    projects = [
        {"lines": lines()}, {"lines": []}, {}, {"lines": None, "pallets": [plain("P1", {"f-A": 1})]},
        {"lines": lines(), "pallets": [plain("P1", {"f-A": 4}), plain("p1", {"f-A": 1}), plain("", {}), {"label": None},
                                       plain("P2", {"f-A": 9, "f-B": 7, "f-C": 1}), plain("P3", {"f-A": 1, "f-B": 2}), 5]},
        {"lines": lines(), "pallets": [plain("P1", {"f-B": 4}), plain("P2", {"f-B": 4}), plain("P3", {"f-B": 4})],
         "pallet_settings": {"tare_kg": 20}, "load": {"mode": "by_packed"}, "consolidations": [{"id": "a", "status": "approved"}]},
        {"lines": [dict(norm_line("A", 10), qty_packed=v) for v in (None, True, 3.9, "4", float("nan"), -2, 50)][:1]
         + [dict(norm_line(f"Q{i}", 10), qty_packed=v) for i, v in enumerate((None, True, 3.9, "4", float("nan"), -2, 50))]
         + [dict(norm_line(f"R{i}", 10), quantity=v, qty_packed=2) for i, v in enumerate((None, True, 3.9, "4", float("nan"), -2, 0))],
         "pallets": [plain("P1", {"f-Q0": 1, "f-R1": 1, "f-R2": 5, "f-R3": 1})]},
    ]
    out = []
    for project in projects:
        before = json.loads(json.dumps(project))
        notices = outcome(lambda: W.normalize(project))
        out.append(json.loads(json.dumps({"project": before, "notices": notices, "after": project})))
    return out


# -------------------------------------------------------------------------------- actions
def action_cases(bases):
    A = []

    def case(name, action, base="rich", edits=None, fits=None, override=None):
        raw = copy.deepcopy(bases[base])
        if edits:
            x_edit(raw, {"ops": edits})
        A.append({"name": name, "base": base, "edits": edits or [], "action": action, "fits": fits, "override": override,
                  "out": run_apply(raw, action, fits, override)})

    loaded = {"truck_id": "t-dry_van_53", "x": 0.0, "y": 0.0, "z": 0.0, "l": 121.92, "w": 101.6, "h": 105.24, "on": None,
              "seq": 5, "at": "2026-01-03T08:00:00+00:00"}
    # ---- apply itself
    case("unknown action", {"type": "nope"})
    case("no type", {})
    case("no action", None)
    case("type None", {"type": None})
    case("type number", {"type": 5})
    case("action text", "simulate")
    case("extra action", {"type": "x_edit", "ops": [["set", ["name"], "Renamed"]], "message": "Done."})
    case("extra overrides", {"type": "pallet_create", "label": "NEW", "ops": [["set", ["name"], "Other"]]},
         override="pallet_create")
    case("bad planner settings", {"type": "load_mode", "mode": "by_truck"}, edits=[["set", ["settings"], {"mode": "nope"}]])
    # ---- the bookkeeping check after an action
    case("break: label twice", {"type": "x_edit", "ops": [["append", ["pallets"], {**W.PALLET_DEFAULTS, "label": "plt-001"}]]})
    case("break: unknown freight", {"type": "x_edit", "ops": [["append", ["pallets", 5, "contents"],
                                                                {"line_id": "f-ZZ", "count": 1}]]})
    case("break: empty holds boxes", {"type": "x_edit", "ops": [["set", ["pallets", 6, "state"], "empty"]]})
    case("break: more than exist", {"type": "x_edit", "ops": [["set", ["pallets", 0, "contents", 0, "count"], 25]]})
    case("break: more than packed", {"type": "x_edit", "ops": [["set", ["lines", 1, "qty_packed"], 79]]})
    case("break: packed more than ordered", {"type": "x_edit", "ops": [["set", ["lines", 6, "qty_packed"], 7]]})
    case("break: both on pallets and packed", {"type": "x_edit", "ops": [["set", ["lines", 0, "qty_packed"], 61],
                                                                          ["set", ["pallets", 0, "contents", 0, "count"], 21]]})
    case("break: number of boxes", {"type": "x_edit", "ops": [["set", ["lines", 6, "quantity"], 8]]})
    case("break: fewer boxes", {"type": "x_edit", "ops": [["set", ["lines", 7, "quantity"], 3.7]]})
    # ---- set_packed
    case("set_packed qty", {"type": "set_packed", "line_ids": ["f-D"], "qty": 17})
    case("set_packed qty text", {"type": "set_packed", "line_ids": ["f-D", "f-G"], "qty": " 6 "})
    case("set_packed qty float", {"type": "set_packed", "line_ids": ["f-C"], "qty": 12.9})
    case("set_packed qty true", {"type": "set_packed", "line_ids": ["f-G"], "qty": True})
    case("set_packed same", {"type": "set_packed", "line_ids": ["f-D"], "qty": 12})
    case("set_packed packed", {"type": "set_packed", "line_ids": ["f-B", "f-C", "f-G", "f-A"], "status": "packed"})
    case("set_packed in_packing", {"type": "set_packed", "line_ids": ["f-A", "f-B", "f-G", "f-D"], "status": "in_packing"})
    case("set_packed in_packing none held", {"type": "set_packed", "line_ids": ["f-G"], "status": "in_packing"})
    case("set_packed ids as numbers", {"type": "set_packed", "line_ids": [5, None], "status": "packed"})
    case("set_packed ids text", {"type": "set_packed", "line_ids": "f-D", "qty": 1})
    case("set_packed no ids", {"type": "set_packed", "qty": "junk"})
    case("set_packed ids number", {"type": "set_packed", "line_ids": 5, "qty": 1})
    case("set_packed not a number", {"type": "set_packed", "line_ids": ["f-D"], "qty": "many"})
    case("set_packed none", {"type": "set_packed", "line_ids": ["f-D"]})
    case("set_packed list", {"type": "set_packed", "line_ids": ["f-D"], "qty": [3]})
    case("set_packed nan", {"type": "set_packed", "line_ids": ["f-D"], "qty": float("nan")})
    case("set_packed negative", {"type": "set_packed", "line_ids": ["f-D"], "qty": -1})
    case("set_packed too many", {"type": "set_packed", "line_ids": ["f-D"], "qty": 46})
    case("set_packed huge", {"type": "set_packed", "line_ids": ["f-D"], "qty": 123456789012345678901234567890})
    case("set_packed too many no sku", {"type": "set_packed", "line_ids": ["f-E"], "qty": "10"})
    case("set_packed below pallets", {"type": "set_packed", "line_ids": ["f-A"], "qty": 10})
    case("set_packed below pallets no sku", {"type": "set_packed", "line_ids": ["f-E"], "qty": 2})
    case("set_packed unknown status", {"type": "set_packed", "line_ids": ["f-D"], "status": "done", "qty": 20})
    # ---- order_status
    case("order_status packed", {"type": "order_status", "orders": ["SO-12", "SO-11"], "status": "packed"})
    case("order_status in_packing", {"type": "order_status", "orders": ["SO-10", "SO-12", ""], "status": "in_packing"})
    case("order_status one record", {"type": "order_status", "orders": ["SO-\u00dc"], "status": "packed"})
    case("order_status none", {"type": "order_status", "orders": [], "status": "packed"})
    case("order_status unknown order", {"type": "order_status", "orders": ["SO-99"], "status": "packed"})
    case("order_status missing", {"type": "order_status", "status": "packed"})
    case("order_status bad status", {"type": "order_status", "orders": ["SO-10"], "status": "done"})
    case("order_status no status", {"type": "order_status", "orders": ["SO-10"]})
    case("order_status numbers", {"type": "order_status", "orders": [10], "status": "packed"})
    # ---- pallet_create
    case("create named", {"type": "pallet_create", "label": "  my   pallet ", "barcode": " 4001 ", "note": "by hand"})
    case("create generated", {"type": "pallet_create"})
    case("create generated note", {"type": "pallet_create", "label": "  ", "note": 5})
    case("create number label", {"type": "pallet_create", "label": 77})
    case("create long label", {"type": "pallet_create", "label": "L" * 80})
    case("create exists", {"type": "pallet_create", "label": "plt-001"})
    case("create exists blanks", {"type": "pallet_create", "label": " PLT-  001 ".replace("-  ", "-")})
    case("create barcode taken", {"type": "pallet_create", "label": "NEW", "barcode": "bc-001"})
    case("create barcode is a label", {"type": "pallet_create", "label": "NEW", "barcode": "plt-005"})
    case("create label is a barcode", {"type": "pallet_create", "label": "BC-002"})
    case("create after gap", {"type": "pallet_create"}, edits=[["set", ["pallets", 5, "label"], "plt-0041"]])
    case("create big number", {"type": "pallet_create"}, edits=[["set", ["pallets", 5, "label"], "PLT-99999999999999999999999"]])
    case("create other digits", {"type": "pallet_create"}, edits=[["set", ["pallets", 5, "label"], "PLT-\u0663\u0664"]])
    case("create not a number label", {"type": "pallet_create"}, edits=[["set", ["pallets", 5, "label"], "PLT-12a"]])
    # ---- pallet_update
    case("update rename", {"type": "pallet_update", "label": "plt-005", "patch": {"label": " Dock  5 "}})
    case("update rename same key", {"type": "pallet_update", "label": "PLT-005", "patch": {"label": "plt-005"}})
    case("update rename by barcode", {"type": "pallet_update", "label": "BC-001", "patch": {"label": "First"}})
    case("update rename carrier", {"type": "pallet_update", "label": "PLT-001", "patch": {"label": "Lower"}})
    case("update everything", {"type": "pallet_update", "label": "PLT-005", "patch": {
        "barcode": " 777 ", "packing_status": "packed", "base": {"tare_kg": "18", "max_gross_kg": 500, "length_cm": 0},
        "measured": {"length_cm": 120, "width_cm": 100, "height_cm": 150, "gross_kg": 410.5}, "stackable": 0, "may_top": "",
        "max_top_load_kg": "120.5", "destination": " Toledo ", "note": "checked", "source": "generated", "contents": [],
        "state": "empty", "loaded": loaded, "stacked_on": "PLT-001", "simulated": True}})
    case("update reopen", {"type": "pallet_update", "label": "PLT-001", "patch": {"packing_status": "in_packing"}})
    case("update no patch", {"type": "pallet_update", "label": "PLT-001"})
    case("update own barcode", {"type": "pallet_update", "label": "PLT-001", "patch": {"barcode": "bc-001"}})
    case("update clear barcode", {"type": "pallet_update", "label": "PLT-001", "patch": {"barcode": None}})
    case("update measured none", {"type": "pallet_update", "label": "PLT-008", "patch": {"measured": None, "base": {}}})
    case("update unknown pallet", {"type": "pallet_update", "label": "PLT-404", "patch": {}})
    case("update no label given", {"type": "pallet_update", "patch": {}})
    case("update empty label", {"type": "pallet_update", "label": "PLT-005", "patch": {"label": "   "}})
    case("update label none", {"type": "pallet_update", "label": "PLT-005", "patch": {"label": None}})
    case("update label exists", {"type": "pallet_update", "label": "PLT-005", "patch": {"label": "plt-001"}})
    case("update rename loaded", {"type": "pallet_update", "label": "PLT-004", "patch": {"label": "X"}})
    case("update rename loaded below", {"type": "pallet_update", "label": "PLT-003", "patch": {"label": "X"}})
    case("update rename under loaded", {"type": "pallet_update", "label": "PLT-005", "patch": {"label": "Y"}},
         edits=[["set", ["pallets", 3, "loaded", "on"], "PLT-005"]])
    case("update barcode taken", {"type": "pallet_update", "label": "PLT-005", "patch": {"barcode": "BC-001"}})
    case("update barcode is label", {"type": "pallet_update", "label": "PLT-005", "patch": {"barcode": "plt-006"}})
    case("update packed empty", {"type": "pallet_update", "label": "PLT-006", "patch": {"packing_status": "packed"}})
    case("update bad status", {"type": "pallet_update", "label": "PLT-005", "patch": {"packing_status": "done"}})
    case("update status none", {"type": "pallet_update", "label": "PLT-005", "patch": {"packing_status": None}})
    case("update reopen loaded", {"type": "pallet_update", "label": "PLT-003", "patch": {"packing_status": "in_packing"}})
    case("update patch text", {"type": "pallet_update", "label": "PLT-005", "patch": "abc"})
    # ---- pallet_status
    case("status packed", {"type": "pallet_status", "status": "packed", "labels": ["PLT-005", "plt-006", "PLT-001"]})
    case("status in_packing", {"type": "pallet_status", "status": "in_packing",
                               "labels": ["PLT-001", "PLT-003", "PLT-005", "bc-002", "PLT-004"]})
    case("status one", {"type": "pallet_status", "status": "packed", "labels": ["PLT-005"]})
    case("status none", {"type": "pallet_status", "status": "packed"})
    case("status bad", {"type": "pallet_status", "status": "x", "labels": ["PLT-005"]})
    case("status unknown pallet", {"type": "pallet_status", "status": "packed", "labels": ["PLT-005", "nope"]})
    # ---- pallet_assign
    case("assign", {"type": "pallet_assign", "label": "PLT-005", "line_id": "f-D", "count": 12})
    case("assign raises packed", {"type": "pallet_assign", "label": "plt-006", "line_id": "f-G", "count": "4"})
    case("assign no sku", {"type": "pallet_assign", "label": "PLT-005", "line_id": "f-E", "count": 2.0})
    case("assign true", {"type": "pallet_assign", "label": "PLT-005", "line_id": "f-C", "count": True})
    case("assign loaded", {"type": "pallet_assign", "label": "PLT-003", "line_id": "f-D", "count": 1})
    case("assign unknown pallet", {"type": "pallet_assign", "label": "nope", "line_id": "f-D", "count": 1})
    case("assign unknown line", {"type": "pallet_assign", "label": "PLT-005", "line_id": "f-ZZ", "count": 1})
    case("assign line none", {"type": "pallet_assign", "label": "PLT-005", "count": 1})
    case("assign none free", {"type": "pallet_assign", "label": "PLT-005", "line_id": "f-A", "count": 1})
    case("assign one free", {"type": "pallet_assign", "label": "PLT-005", "line_id": "f-A", "count": 2},
         edits=[["set", ["pallets", 0, "contents", 0, "count"], 19]])
    case("assign too many", {"type": "pallet_assign", "label": "PLT-005", "line_id": "f-D", "count": 34})
    case("assign too many no sku", {"type": "pallet_assign", "label": "PLT-005", "line_id": "f-E", "count": 7})
    case("assign huge", {"type": "pallet_assign", "label": "PLT-005", "line_id": "f-D", "count": "99999999999999999999999"})
    for name, value in [("none", None), ("text", "many"), ("list", [1]), ("zero", 0), ("negative", -2), ("fraction", 2.5),
                        ("text fraction", "2.0"), ("padded", "03"), ("underscore", "1_0"), ("false", False), ("nan", float("nan")),
                        ("empty", ""), ("plus", "+2")]:
        case("assign count " + name, {"type": "pallet_assign", "label": "PLT-005", "line_id": "f-D", "count": value})
    # ---- pallet_unassign
    case("unassign", {"type": "pallet_unassign", "label": "PLT-005", "line_id": "f-B", "count": 5})
    case("unassign all", {"type": "pallet_unassign", "label": "PLT-005", "line_id": "f-C", "count": 10})
    case("unassign no sku", {"type": "pallet_unassign", "label": "SIM-001", "line_id": "f-E", "count": 1})
    case("unassign too many", {"type": "pallet_unassign", "label": "PLT-005", "line_id": "f-B", "count": 21})
    case("unassign not there", {"type": "pallet_unassign", "label": "PLT-005", "line_id": "f-E", "count": 1})
    case("unassign loaded", {"type": "pallet_unassign", "label": "PLT-004", "line_id": "f-B", "count": 1})
    case("unassign bad count", {"type": "pallet_unassign", "label": "PLT-005", "line_id": "f-B", "count": "x"})
    case("unassign unknown line", {"type": "pallet_unassign", "label": "PLT-005", "line_id": 5, "count": 1})
    # ---- pallet_transfer
    case("transfer", {"type": "pallet_transfer", "from": "PLT-005", "to": "PLT-007", "line_id": "f-B", "count": 5})
    case("transfer to empty", {"type": "pallet_transfer", "from": "PLT-005", "to": "PLT-006", "line_id": "f-C", "count": 10})
    case("transfer origin known", {"type": "pallet_transfer", "from": "plt-005", "to": "plt-007", "line_id": "f-C", "count": 1})
    case("transfer no sku", {"type": "pallet_transfer", "from": "SIM-001", "to": "PLT-005", "line_id": "f-E", "count": 3})
    case("transfer same", {"type": "pallet_transfer", "from": "PLT-005", "to": "plt-005", "line_id": "f-B", "count": 1})
    case("transfer same by barcode", {"type": "pallet_transfer", "from": "PLT-001", "to": "bc-001", "line_id": "f-A", "count": 1})
    case("transfer from loaded", {"type": "pallet_transfer", "from": "PLT-003", "to": "PLT-005", "line_id": "f-A", "count": 1})
    case("transfer to loaded", {"type": "pallet_transfer", "from": "PLT-005", "to": "PLT-003", "line_id": "f-B", "count": 1})
    case("transfer unknown from", {"type": "pallet_transfer", "to": "PLT-003", "line_id": "f-B", "count": 1})
    case("transfer unknown to", {"type": "pallet_transfer", "from": "PLT-005", "to": "?", "line_id": "f-B", "count": 1})
    case("transfer unknown line", {"type": "pallet_transfer", "from": "PLT-005", "to": "PLT-007", "line_id": "x", "count": 1})
    case("transfer bad count", {"type": "pallet_transfer", "from": "PLT-005", "to": "PLT-007", "line_id": "f-B", "count": 0})
    case("transfer too many", {"type": "pallet_transfer", "from": "PLT-005", "to": "PLT-007", "line_id": "f-B", "count": 50})
    # ---- pallet_delete
    case("delete", {"type": "pallet_delete", "label": "PLT-005"})
    case("delete one box", {"type": "pallet_delete", "label": "PLT-010"},
         edits=[["set", ["pallets", 9, "contents", 0, "count"], 1]])
    case("delete empty", {"type": "pallet_delete", "label": "PLT-006"})
    case("delete lower of stack", {"type": "pallet_delete", "label": "PLT-001"})
    case("delete loaded", {"type": "pallet_delete", "label": "PLT-004"})
    case("delete under loaded", {"type": "pallet_delete", "label": "PLT-005"},
         edits=[["set", ["pallets", 3, "loaded", "on"], "plt-005"]])
    case("delete unknown", {"type": "pallet_delete", "label": ""})
    # ---- pallet_exception
    for reason in list(W.EXCEPTIONS) + ["nope", None, 5]:
        case(f"exception {reason}", {"type": "pallet_exception", "label": "PLT-005", "reason": reason, "note": "n" * 600})
    case("exception no note", {"type": "pallet_exception", "label": "PLT-005", "reason": "damaged"})
    case("exception clear", {"type": "pallet_exception", "label": "PLT-008", "clear": True})
    case("exception clear none", {"type": "pallet_exception", "label": "PLT-005", "clear": 1})
    case("exception unknown pallet", {"type": "pallet_exception", "label": "zz", "reason": "damaged"})
    case("exception reason list", {"type": "pallet_exception", "label": "PLT-005", "reason": ["damaged"]})
    # ---- pallet_unload
    case("unload", {"type": "pallet_unload", "label": "PLT-004"})
    case("unload not loaded", {"type": "pallet_unload", "label": "PLT-005"})
    case("unload below another", {"type": "pallet_unload", "label": "PLT-003"})
    case("unload unknown", {"type": "pallet_unload", "label": "zz"})
    case("unload caps events", {"type": "pallet_unload", "label": "PLT-004"},
         edits=[["set", ["load", "events"], [{"at": "t", "kind": "k", "text": f"event {i}"} for i in range(300)]]])
    # ---- arrangement
    case("arrangement approve", {"type": "arrangement", "label": "PLT-007", "decision": "approve"})
    case("arrangement no decision", {"type": "arrangement", "label": "PLT-007"})
    case("arrangement reject", {"type": "arrangement", "label": "PLT-007", "decision": "reject"})
    case("arrangement reject stale", {"type": "arrangement", "label": "PLT-008", "decision": "reject"})
    case("arrangement none", {"type": "arrangement", "label": "PLT-005"})
    case("arrangement stale", {"type": "arrangement", "label": "PLT-008"})
    case("arrangement loaded", {"type": "arrangement", "label": "PLT-007"}, edits=[["set", ["pallets", 6, "loaded"], loaded]])
    case("arrangement unknown", {"type": "arrangement", "label": "zz"})
    # ---- pallet_unstack
    case("unstack upper", {"type": "pallet_unstack", "label": "PLT-002"})
    case("unstack lower", {"type": "pallet_unstack", "label": "plt-001"})
    case("unstack by barcode", {"type": "pallet_unstack", "label": "BC-001"})
    case("unstack not stacked", {"type": "pallet_unstack", "label": "PLT-005"})
    case("unstack loaded", {"type": "pallet_unstack", "label": "PLT-001"}, edits=[["set", ["pallets", 1, "loaded"], loaded]])
    case("unstack unknown", {"type": "pallet_unstack", "label": "zz"})
    # ---- simulate_clear, settings, load_mode
    case("simulate_clear", {"type": "simulate_clear"})
    case("simulate_clear none", {"type": "simulate_clear"}, base="mixed")
    case("simulate_clear loaded", {"type": "simulate_clear"}, edits=[["set", ["pallets", 8, "loaded"], loaded]])
    case("simulate_clear unknown lines", {"type": "simulate_clear"},
         edits=[["set", ["pallets", 8, "sim_raised"], {"f-E": 1, "f-ZZ": 4, "f-D": 40}]])
    case("settings", {"type": "settings", "patch": {"tare_kg": "25", "strategy": "min_handling", "stack_mode": "double",
                                                     "overhang_cm": 20, "unknown": 1, "separation_rules": [{"a": "x", "b": "y"}],
                                                     "volume_goal_m3": 70, "max_gross_kg": 900}})
    case("settings none", {"type": "settings"})
    case("settings junk", {"type": "settings", "patch": {"length_cm": "wide", "strategy": 5, "allow_mixed_destinations": "yes"}})
    case("settings patch text", {"type": "settings", "patch": "abc"})
    case("load_mode", {"type": "load_mode", "mode": "by_truck", "reserve": 0})
    case("load_mode reserve only", {"type": "load_mode", "reserve": "yes"})
    case("load_mode bad", {"type": "load_mode", "mode": "x"})
    case("load_mode list", {"type": "load_mode", "mode": ["by_truck"], "reserve": None})
    return A


def simulate_cases(bases):
    A = []

    def case(name, action, base="mixed", edits=None, fits=None):
        raw = copy.deepcopy(bases[base])
        if edits:
            x_edit(raw, {"ops": edits})
        A.append({"name": name, "base": base, "edits": edits or [], "action": action, "fits": fits, "override": None,
                  "out": run_apply(raw, action, fits, None, with_inspect=len(A) % 9 == 0)})

    for seed in (1, 2, 11, 12, 99, 0, -3, 2 ** 40, "7", 3.9, True, None, ""):
        case(f"seed {seed!r}", {"type": "simulate", "seed": seed})
    case("no seed", {"type": "simulate"})
    for fill in (0.2, 0.35, 0.6, 0.9, 0.05, 5, "0.4", 0, None, True):
        case(f"fill {fill!r}", {"type": "simulate", "seed": 4, "fill": fill})
    for seed in (1, 5, 8):
        case(f"rich seed {seed}", {"type": "simulate", "seed": seed}, base="rich")
        case(f"rich mixed destinations seed {seed}", {"type": "simulate", "seed": seed, "fill": 0.3}, base="rich",
             edits=[["set", ["pallet_settings", "allow_mixed_destinations"], True]])
        case(f"sim base seed {seed}", {"type": "simulate", "seed": seed, "fill": 0.45}, base="sim")
    case("seed text", {"type": "simulate", "seed": "abc"})
    case("seed list", {"type": "simulate", "seed": [1]})
    case("seed nan", {"type": "simulate", "seed": float("nan")})
    case("seed dict", {"type": "simulate", "seed": {"a": 1}})
    case("fill text", {"type": "simulate", "fill": "full"})
    case("fill list", {"type": "simulate", "fill": [0.5]})
    case("nothing left", {"type": "simulate", "seed": 1}, base="uniform4")
    case("nothing plannable left", {"type": "simulate", "seed": 1}, base="rich",
         edits=[["set", ["lines"], [S.line("F", None, 40.0, 40.0, 5.0, 7, 0)]], ["set", ["pallets"], []]])
    case("existing sim labels", {"type": "simulate", "seed": 3}, base="sim",
         edits=[["append", ["pallets"], {"label": "sim-007", "contents": []}],
                ["append", ["pallets"], {"label": "SIM-009x", "contents": []}]])
    for seed in (1, 6):
        for fits in ({"max_boxes": 12}, {"max_boxes": 30, "max_kinds": 1}, {"never": ["f-C"]}, {"never": ["f-C", "f-D"]},
                     {"never": ["f-B"], "max_boxes": 1}, {"max_kinds": 2}, {"max_boxes": 0}, {}):
            case(f"fits {json.dumps(fits)} seed {seed}", {"type": "simulate", "seed": seed}, fits=fits)
            case(f"sim fits {json.dumps(fits)} seed {seed}", {"type": "simulate", "seed": seed, "fill": 0.8}, base="sim",
                 fits=fits)
    case("one loose box", {"type": "simulate", "seed": 2}, base="sim", fits={"never": ["f-S4"]},
         edits=[["set", ["lines", 4, "quantity"], 1]])
    # the limit on pallets: 1,999 recorded pallets and room for one more only
    reset()
    many = {"lines": [S.line("A", 60.0, 40.0, 30.0, 10.0, 50, 0)],
            "pallets": [{"label": f"P-{i:04d}"} for i in range(1999)]}
    res = outcome(lambda: W.apply(many, {"type": "simulate", "seed": 1, "fill": 0.2}))
    A.append({"name": "pallet limit", "gen": {"pallets": 1999}, "action": {"type": "simulate", "seed": 1, "fill": 0.2}, "out": res})
    reset()
    res = outcome(lambda: W.apply({"lines": many["lines"], "pallets": many["pallets"] + [{"label": "last"}]},
                                  {"type": "pallet_create"}))
    A.append({"name": "pallet limit create", "gen": {"pallets": 2000}, "action": {"type": "pallet_create"}, "out": res})
    reset()
    res = outcome(lambda: W.apply({"lines": many["lines"], "pallets": many["pallets"] + [{"label": f"Q-{i}"} for i in range(9)]},
                                  {"type": "load_mode", "mode": "by_packed"}))
    project, message = res["ok"]
    A.append({"name": "pallet list is cut", "gen": {"pallets": 2008}, "action": {"type": "load_mode", "mode": "by_packed"},
              "out": {"ok": {"message": message, "n": len(project["pallets"]), "sha1": digest(project),
                             "last": project["pallets"][-1]}}})
    return json.loads(json.dumps(A))


def sim_raw():
    """Freight on no pallet, to more than one destination, with a line that cannot be planned."""
    lines = [
        S.line("S0", 60.0, 40.0, 30.0, 12.0, 30, 10, destination="Columbus, OH"),
        S.line("S1", 40.0, 30.0, 25.0, 6.0, 55, 0, destination="Dayton, OH"),
        S.line("S2", 80.0, 60.0, 50.0, 18.0, 14, 14, destination="Columbus, OH"),
        S.line("S3", 100.0, 100.0, 90.0, None, 5, 0, destination=""),
        S.line("S4", 30.0, 20.0, 20.0, 2.0, 40, 5, destination="Dayton, OH"),
        S.line("S5", 0.0, 20.0, 20.0, 2.0, 12, 0, destination="Dayton, OH"),
        S.line("S6", 45.0, 35.0, 25.0, 4.0, 0, 0, destination="Akron, OH"),
        S.line("S7", 45.0, 35.0, 25.0, 4.0, 21, 21, destination="akron, OH"),
    ]
    pallets = [S.pallet("PLT-001", {"S0": 8}), S.pallet("PLT-002", {"S7": 21}), S.pallet("SIM-004", {"S2": 2}, source="simulated")]
    return json.loads(json.dumps({"name": "Sim", "trucks": [M.truck("pup_28")], "lines": lines, "pallets": pallets,
                                  "pallet_settings": {"tare_kg": 20.0}}))


# ------------------------------------------------------------------------------ sequences
def sequence(name, raw, steps, full_every=1):
    """Actions one after the other, each on the result of the one before."""
    reset()
    project = W.prepare(copy.deepcopy(raw))
    rows = []
    for i, step in enumerate(steps):
        action, fits = (step, None) if "action" not in step else (step["action"], step.get("fits"))
        res = outcome(lambda: W.apply(project, copy.deepcopy(action), extras(fits)))
        row = {"action": action, "fits": fits}
        if "ok" in res:
            project, message = res["ok"]
            row["message"] = message
            row["sha1"] = digest(project)
            if full_every and (i % full_every == 0 or i == len(steps) - 1):
                row["project"] = project
                ins = inspect(project)
                row["views"], row["totals"], row["account"] = ins["views"], ins["totals"], ins["account"]
                row["order_rows"], row["units"] = ins["order_rows"], ins["units"]
        else:
            row.update(res)
        rows.append(row)
    return json.loads(json.dumps({"name": name, "raw": raw, "steps": rows}))


def sequences(bases):
    out = []
    mixed = bases["mixed"]
    # the scenarios of the original's own tests, as far as they use this module's actions
    out.append(sequence("packing status is derived from quantities", mixed, [
        {"type": "set_packed", "line_ids": ["f-B"], "status": "packed"},
        {"type": "set_packed", "line_ids": ["f-D"], "qty": 17},
        {"type": "order_status", "orders": ["SO-12", "SO-11"], "status": "packed"}]))
    out.append(sequence("packed quantity cannot drop below what stands on pallets", mixed, [
        {"type": "set_packed", "line_ids": ["f-A"], "qty": 10},
        {"type": "set_packed", "line_ids": ["f-A"], "qty": 61},
        {"type": "set_packed", "line_ids": ["f-A", "f-B"], "status": "in_packing"}]))
    out.append(sequence("manual pallets and box moves keep the count", mixed, [
        {"type": "pallet_create", "label": "PLT-900"},
        {"type": "pallet_create"},
        {"type": "pallet_create", "label": "plt-900"},
        {"type": "pallet_assign", "label": "PLT-900", "line_id": "f-A", "count": 1},
        {"type": "pallet_assign", "label": "PLT-900", "line_id": "f-D", "count": 12},
        {"type": "pallet_assign", "label": "PLT-900", "line_id": "f-D", "count": 34},
        {"type": "pallet_transfer", "from": "PLT-900", "to": "PLT-003", "line_id": "f-D", "count": 5},
        {"type": "pallet_unassign", "label": "PLT-900", "line_id": "f-D", "count": 2}]))
    out.append(sequence("measured pallet", mixed, [
        {"type": "pallet_update", "label": "PLT-001",
         "patch": {"measured": {"length_cm": 122.0, "width_cm": 102.0, "height_cm": 140.0, "gross_kg": 270.0}}},
        {"type": "pallet_update", "label": "PLT-001", "patch": {"measured": {"height_cm": 141.0}}},
        {"type": "pallet_update", "label": "PLT-002", "patch": {"measured": {"gross_kg": 5000.0}, "base": {"max_gross_kg": 900}}}]))
    out.append(sequence("simulated picking leaves real pallets alone", mixed, [
        {"type": "simulate", "seed": 11}, {"type": "simulate_clear"}, {"type": "simulate", "seed": 12},
        {"type": "simulate", "seed": 12}, {"type": "pallet_status", "status": "in_packing", "labels": ["SIM-001"]},
        {"type": "pallet_transfer", "from": "SIM-001", "to": "PLT-005", "line_id": "f-D", "count": 1},
        {"type": "pallet_delete", "label": "SIM-002"}, {"type": "simulate_clear"},
        {"action": {"type": "simulate", "seed": 5, "fill": 0.5}, "fits": {"max_boxes": 16, "never": ["f-C"]}},
        {"type": "set_packed", "line_ids": ["f-C", "f-D"], "status": "in_packing"}, {"type": "simulate_clear"}]))
    out.append(sequence("missing weights", json.loads(json.dumps({
        "trucks": [M.truck()], "lines": [S.line("A", 60, 40, 30, None, 20), S.line("B", 60, 40, 30, 10.0, 20)],
        "pallets": [S.pallet("P1", {"A": 20}), S.pallet("P2", {"B": 20})], "pallet_settings": {"tare_kg": None}})), [
        {"type": "settings", "patch": {"tare_kg": 22}},
        {"type": "pallet_transfer", "from": "P1", "to": "P2", "line_id": "f-A", "count": 1},
        {"type": "pallet_transfer", "from": "P1", "to": "P2", "line_id": "f-A", "count": 19},
        {"type": "pallet_update", "label": "P2", "patch": {"measured": {"gross_kg": 512.25}}},
        {"type": "pallet_update", "label": "P1", "patch": {"packing_status": "packed"}},
        {"type": "pallet_update", "label": "P1", "patch": {"base": {"tare_kg": 31.5}}}]))
    # a working day on the rich project
    loaded = {"truck_id": "t-dry_van_53", "x": 0.0, "y": 0.0, "z": 0.0, "l": 121.92, "w": 101.6, "h": 105.24, "on": None,
              "seq": 9, "at": "2026-01-03T08:00:00+00:00"}
    out.append(sequence("a day in the warehouse", bases["rich"], [
        {"type": "pallet_unstack", "label": "PLT-001"},
        {"type": "pallet_unstack", "label": "PLT-001"},
        {"type": "pallet_unload", "label": "PLT-003"},
        {"type": "pallet_unload", "label": "PLT-004"},
        {"type": "pallet_unload", "label": "PLT-003"},
        {"type": "pallet_update", "label": "PLT-003", "patch": {"label": "Dock 3", "packing_status": "in_packing"}},
        {"type": "pallet_transfer", "from": "dock 3", "to": "PLT-005", "line_id": "f-A", "count": 20},
        {"type": "pallet_delete", "label": "Dock 3"},
        {"type": "arrangement", "label": "PLT-007"},
        {"type": "pallet_assign", "label": "PLT-007", "line_id": "f-D", "count": 3},
        {"type": "pallet_exception", "label": "PLT-007", "reason": "damaged", "note": "corner crushed"},
        {"type": "pallet_exception", "label": "PLT-008", "clear": True},
        {"type": "arrangement", "label": "PLT-008", "decision": "reject"},
        {"type": "pallet_create", "barcode": "0099"},
        {"type": "pallet_assign", "label": "0099", "line_id": "f-G", "count": 6},
        {"type": "pallet_status", "status": "packed", "labels": ["0099", "PLT-005", "PLT-006"]},
        {"type": "order_status", "orders": ["SO-10", "SO-11", "SO-12"], "status": "packed"},
        {"type": "simulate", "seed": 21, "fill": 0.4},
        {"type": "x_edit", "ops": [["set", ["pallets", 0, "stacked_on"], "PLT-002"]]},
        {"type": "x_edit", "ops": [["set", ["pallets", 1, "loaded"], loaded]]},
        {"type": "pallet_unstack", "label": "PLT-002"},
        {"type": "pallet_unstack", "label": "PLT-001"},
        {"type": "simulate_clear"},
        {"type": "pallet_unload", "label": "BC-001"},
        {"type": "pallet_unstack", "label": "bc-001"},
        {"type": "simulate_clear"},
        {"type": "set_packed", "line_ids": ["f-A", "f-B", "f-C", "f-D", "f-E", "f-G"], "status": "in_packing"},
        {"type": "settings", "patch": {"allow_mixed_destinations": True, "tare_kg": None}},
        {"action": {"type": "simulate", "seed": 2}, "fits": {"max_boxes": 9, "max_kinds": 2}},
        {"type": "load_mode", "mode": "by_truck", "reserve": False},
        {"type": "pallet_update", "label": "SIM-001", "patch": {"label": "Real 1", "note": "kept"}},
        {"type": "simulate_clear"},
    ]))
    # long random sequences: every step compared by its message and the fingerprint of the project,
    # the whole project every 120 steps
    for base, seed, n in (("rich", 1, 350), ("mixed", 2, 250), ("sim", 3, 250), ("partial", 4, 200)):
        rng = random.Random(seed)
        project = W.prepare(copy.deepcopy(bases[base]))
        steps = []
        reset()
        for _ in range(n):
            action = random_action(rng, project)
            steps.append(action)
            try:
                project = W.apply(project, copy.deepcopy(action), extras())[0]
            except P.PlanError:
                pass
        out.append(sequence(f"random {base} {seed}", bases[base], steps, full_every=120))
    return out


def random_action(rng, project):
    labels = [p["label"] for p in project["pallets"]] or ["PLT-001"]
    codes = [p["barcode"] for p in project["pallets"] if p["barcode"]]
    ids = [x["id"] for x in project["lines"]]
    orders = sorted({x["order_number"] for x in project["lines"]})
    label = lambda: rng.choice(labels + codes).lower() if rng.random() < 0.2 else rng.choice(labels + codes + ["nope"])
    held = [(p["label"], c["line_id"], c["count"]) for p in project["pallets"] for c in p["contents"]]
    kind = rng.choice(["set_qty", "set_status", "order", "create", "update", "status", "assign", "assign", "unassign",
                       "transfer", "transfer", "delete", "exception", "unload", "unstack", "simulate", "clear", "settings",
                       "mode", "rename", "stack", "load"])
    if kind == "set_qty":
        return {"type": "set_packed", "line_ids": rng.sample(ids, rng.randint(1, min(3, len(ids)))), "qty": rng.randint(-1, 70)}
    if kind == "set_status":
        return {"type": "set_packed", "line_ids": rng.sample(ids, rng.randint(1, len(ids))),
                "status": rng.choice(["packed", "in_packing"])}
    if kind == "order":
        return {"type": "order_status", "orders": rng.sample(orders, rng.randint(0, len(orders))),
                "status": rng.choice(["packed", "in_packing", "x"])}
    if kind == "create":
        return rng.choice([{"type": "pallet_create"}, {"type": "pallet_create", "label": f"M-{rng.randint(1, 12)}"},
                           {"type": "pallet_create", "barcode": f"C{rng.randint(1, 9)}"}])
    if kind == "update":
        return {"type": "pallet_update", "label": label(), "patch": rng.choice([
            {"packing_status": "packed"}, {"packing_status": "in_packing"}, {"note": "seen"},
            {"measured": {"height_cm": rng.randint(50, 200), "gross_kg": rng.choice([None, 300.5])}},
            {"base": {"tare_kg": rng.choice([None, 18, 25.5]), "max_height_cm": rng.choice([None, 120])}},
            {"stackable": rng.choice([None, True, False]), "may_top": rng.random() < 0.5, "max_top_load_kg": rng.choice([None, 0, 150])},
            {"barcode": f"C{rng.randint(1, 9)}"}, {"destination": rng.choice(["", "Toledo"])}])}
    if kind == "rename":
        return {"type": "pallet_update", "label": label(), "patch": {"label": rng.choice([f"R-{rng.randint(1, 9)}", rng.choice(labels)])}}
    if kind == "status":
        return {"type": "pallet_status", "status": rng.choice(["packed", "in_packing"]),
                "labels": rng.sample(labels, rng.randint(0, min(4, len(labels))))}
    if kind == "assign":
        return {"type": "pallet_assign", "label": label(), "line_id": rng.choice(ids), "count": rng.randint(0, 9)}
    if kind == "unassign":
        if held and rng.random() < 0.8:
            lab, line_id, count = rng.choice(held)
            return {"type": "pallet_unassign", "label": lab, "line_id": line_id, "count": rng.randint(1, count + 1)}
        return {"type": "pallet_unassign", "label": label(), "line_id": rng.choice(ids), "count": rng.randint(1, 4)}
    if kind == "transfer":
        if held and rng.random() < 0.8:
            lab, line_id, count = rng.choice(held)
            return {"type": "pallet_transfer", "from": lab, "to": label(), "line_id": line_id, "count": rng.randint(1, count + 1)}
        return {"type": "pallet_transfer", "from": label(), "to": label(), "line_id": rng.choice(ids), "count": rng.randint(1, 4)}
    if kind == "delete":
        return {"type": "pallet_delete", "label": label()}
    if kind == "exception":
        return {"type": "pallet_exception", "label": label(), "reason": rng.choice(list(W.EXCEPTIONS) + ["x"]),
                "clear": rng.random() < 0.3, "note": "random"}
    if kind == "unload":
        return {"type": "pallet_unload", "label": label()}
    if kind == "unstack":
        return {"type": "pallet_unstack", "label": label()}
    if kind == "simulate":
        return {"type": "simulate", "seed": rng.randint(1, 50), "fill": rng.choice([None, 0.3, 0.7])}
    if kind == "clear":
        return {"type": "simulate_clear"}
    if kind == "settings":
        return {"type": "settings", "patch": rng.choice([{"tare_kg": rng.choice([None, 20, 22.5])}, {"max_height_cm": rng.choice([120, 180, 10])},
                                                         {"allow_mixed_destinations": rng.random() < 0.5},
                                                         {"max_gross_kg": rng.choice([None, 300, 1000])}, {"length_cm": 120, "width_cm": 80}])}
    if kind == "mode":
        return {"type": "load_mode", "mode": rng.choice(["by_truck", "by_packed", "x"]), "reserve": rng.random() < 0.5}
    n = len(project["pallets"])
    i = rng.randrange(n) if n else 0
    if kind == "stack":                                     # stacks and loaded pallets come from other parts: written in
        return {"type": "x_edit", "ops": [["set", ["pallets", i, "stacked_on"], rng.choice(labels)]]} if n else {"type": "simulate_clear"}
    on = rng.choice([None, rng.choice(labels)])
    return {"type": "x_edit", "ops": [["set", ["pallets", i, "loaded"], {
        "truck_id": "t", "x": 0.0, "y": 0.0, "z": 0.0, "l": 120.0, "w": 100.0, "h": 90.0, "on": on, "seq": i,
        "at": "2026-01-04T00:00:00+00:00", "as_planned": True}]]} if n else {"type": "simulate_clear"}


# --------------------------------------------------------------------------------- import
def import_cases(bases):
    out = []

    def case(name, raw, lines, pallets, mode):
        reset()
        res = outcome(lambda: W.merge_import(copy.deepcopy(raw), copy.deepcopy(lines), copy.deepcopy(pallets), mode))
        row = {"name": name, "raw": raw, "lines": lines, "pallets": pallets, "mode": mode}
        if "ok" in res:
            project, message = res["ok"]
            row["out"] = {"ok": {"project": project, "message": message}}
            row["inspect"] = inspect(project)
        else:
            row["out"] = res
        out.append(json.loads(json.dumps(row)))

    def fl(key, qty, packed=0, **more):                    # a row of the file
        return S.line(key, 55.0, 45.0, 35.0, 9.0, qty, packed, **more)

    def fp(label, contents, **more):
        return {"label": label, "contents": [{"line_id": "f-" + k, "count": n} for k, n in contents.items()], **more}

    file_lines = [fl("N1", 10), fl("N2", 4, 4, sku="", order_number="SO-77"), fl("N3", 6, 1, destination="Dayton, OH")]
    file_pallets = [fp("IMP-1", {"N1": 6, "N2": 4}, packing_status="packed", barcode=" 555 "),
                    fp("IMP-2", {"N1": 4, "N3": 9, "ZZ": 2}), fp("IMP-3", {}, packing_status="packed"),
                    {"label": "IMP-4", "packing_status": None, "contents": None}]
    rich, mixed = bases["rich"], bases["mixed"]
    unloaded = copy.deepcopy(rich)
    for p in unloaded["pallets"]:
        p.pop("loaded", None)
    for mode in ("replace", "update", "anything", None):
        case(f"empty project {mode}", {}, file_lines, file_pallets, mode)
        case(f"none project {mode}", None, file_lines, file_pallets, mode)
        case(f"rich without loaded {mode}", unloaded, file_lines, file_pallets, mode)
        case(f"rich loaded {mode}", rich, file_lines, file_pallets, mode)
        case(f"mixed {mode}", mixed, file_lines, file_pallets, mode)
        case(f"nothing in the file {mode}", mixed, [], [], mode)
        case(f"one of each {mode}", mixed, file_lines[:1], file_pallets[2:3], mode)
    case("replace: duplicate labels", {}, file_lines, [fp("X", {"N1": 1}), fp("x", {"N1": 1})], "replace")
    case("replace: duplicate barcodes", {}, file_lines, [fp("X", {"N1": 1}, barcode="b"), fp("Y", {"N1": 1}, barcode="B")], "replace")
    case("replace: barcode is a label", {}, file_lines, [fp("X", {"N1": 1}), fp("Y", {"N1": 1}, barcode="x")], "replace")
    case("replace: generated labels", {}, file_lines, [fp("", {"N1": 1}), fp(None, {"N1": 1}), fp("PLT-007", {}), fp(" ", {})],
         "replace")
    case("replace: keeps mode and reserve", {"load": {"mode": "by_packed", "reserve": True, "events": [{"k": 1}]},
                                             "consolidations": [{"id": "c", "status": "approved"}], "lines": [fl("OLD", 2)],
                                             "pallets": [fp("OLD-1", {"OLD": 2})]}, file_lines, file_pallets, "replace")
    case("replace: too many boxes in the file", {}, file_lines, [fp("X", {"N1": 8}), fp("Y", {"N1": 8})], "replace")
    # ---- updates
    upd = [S.line("A", 61.0, 41.0, 31.0, 12.5, 70, 0, order_number="SO-10", max_load_kg=200.0, id="x1"),
           S.line("B", 40.0, 30.0, 25.0, 6.0, 120, 100, order_number="so-10", sku="b", id="x2"),
           S.line("B", 40.0, 30.0, 25.0, 6.0, 5, 0, order_number="SO-10", id="x3"),
           S.line("NEW", 30.0, 30.0, 30.0, 3.0, 12, 0, order_number="SO-20", id="x4"),
           S.line("C", 50.0, 50.0, 40.0, 18.0, 40, 10, order_number="SO-11", destination="Elsewhere", id="x5")]
    case("update: matches, additions and pallets", mixed, upd,
         [{"label": "plt-001", "packing_status": "packed", "contents": [{"line_id": "x1", "count": 25}]},
          {"label": "PLT-005", "contents": [{"line_id": "x2", "count": 10}, {"line_id": "x2", "count": 5},
                                             {"line_id": "x4", "count": "3"}, {"line_id": "x9", "count": 4}]},
          {"label": "NEW-1", "barcode": "n1", "packing_status": "packed", "contents": [{"line_id": "x4", "count": 9},
                                                                                       {"line_id": "x5", "count": 0}]},
          {"label": "NEW-2", "packing_status": "packed"}], "update")
    case("update: file ids equal project ids", mixed, [S.line("A", 60.0, 40.0, 30.0, 12.0, 60, 60, order_number="SO-10"),
                                                       S.line("D", 60.0, 40.0, 40.0, 15.0, 45, 0, order_number="SO-12")],
         [{"label": "PLT-900", "contents": [{"line_id": "f-D", "count": 45}], "packing_status": "packed"}], "update")
    case("update: duplicate assignment", mixed, [S.line("A", 60.0, 40.0, 30.0, 12.0, 60, 60, order_number="SO-10", id="x1")],
         [{"label": "PLT-001", "contents": [{"line_id": "x1", "count": 21}]},
          {"label": "PLT-002", "contents": [{"line_id": "x1", "count": 20}]},
          {"label": "PLT-003", "contents": [{"line_id": "x1", "count": 20}]}], "update")
    case("update: duplicate assignment without order", mixed,
         [S.line("LOOSE", 10.0, 10.0, 10.0, 1.0, 3, 0, order_number="", sku="", id="x1")],
         [{"label": "Q1", "contents": [{"line_id": "x1", "count": 2}]}, {"label": "Q2", "contents": [{"line_id": "x1", "count": 2}]}],
         "update")
    case("update: quantity below what other pallets hold", mixed,
         [S.line("A", 60.0, 40.0, 30.0, 12.0, 30, 0, order_number="SO-10", id="x1")],
         [{"label": "PLT-001", "contents": [{"line_id": "x1", "count": 20}]}], "update")
    case("update: loaded pallets are left", rich, [S.line("A", 60.0, 40.0, 30.0, 12.0, 60, 60, order_number="SO-10", id="x1"),
                                                  S.line("B", 40.0, 30.0, 25.0, 6.0, 120, 80, order_number="SO-10", order_line="2",
                                                         id="x2")],
         [{"label": "PLT-003", "contents": [{"line_id": "x1", "count": 1}]},
          {"label": "plt-004", "contents": [{"line_id": "x2", "count": 1}]},
          {"label": "PLT-001", "contents": [{"line_id": "x1", "count": 20}], "packing_status": "packed"},
          {"label": "PLT-002", "contents": [{"line_id": "x1", "count": 20}], "packing_status": "packed"},
          {"label": "PLT-005", "contents": [{"line_id": "x2", "count": 20}], "packing_status": "done"},
          {"label": "bc-001", "contents": []}], "update")
    case("update: a pallet marked empty still holds boxes", {
        "lines": [fl("K1", 5, 5), fl("K2", 5, 5)],
        "pallets": [fp("E1", {"K1": 2}, state="empty"), fp("E2", {"K2": 2})]},
        [fl("K2", 5, 5)], [], "update")
    case("update: empty pallet gets boxes", {"lines": [fl("K1", 5, 0)], "pallets": [fp("E1", {}, state="empty")]},
         [fl("K1", 5, 0, id="z")], [{"label": "e1", "contents": [{"line_id": "z", "count": 4}], "packing_status": "packed"}], "update")
    case("update: barcode clash on a new pallet", mixed, [fl("N1", 3)], [{"label": "N-1", "barcode": "plt-001"}], "update")
    case("update: nameless pallet", mixed, [fl("N1", 3, id="n")], [{"label": "", "contents": [{"line_id": "n", "count": 3}]}],
         "update")
    case("update: twins match in order", {"lines": [fl("T", 5, 1, id="t1"), fl("T", 7, 2, id="t2"), fl("T", 9, 3, id="t3")]},
         [fl("T", 50, 0, id="a"), fl("T", 70, 0, id="b"), fl("T", 90, 0, id="c"), fl("T", 110, 0, id="d")],
         [{"label": "TW", "contents": [{"line_id": "a", "count": 1}, {"line_id": "b", "count": 2}, {"line_id": "c", "count": 3},
                                       {"line_id": "d", "count": 4}]}], "update")
    case("update: case and order line", {"lines": [fl("Stra\u00dfe", 5, order_number="\u00dc-1", order_line="1", destination="K\u00d6LN"),
                                                   fl("x", 5, order_line="2")]},
         [fl("STRASSE", 8, order_number="\u00fc-1", order_line="1", destination="k\u00f6ln", id="s"),
          fl("X", 8, order_line=2, id="x2"), fl("x", 8, order_line="3", id="x3")], [], "update")
    case("update: file line without id pallet missing label", mixed, [fl("N1", 3)], [{"contents": []}], "update")
    case("update: pallet count text", mixed, [fl("N1", 3, id="n")], [{"label": "P", "contents": [{"line_id": "n", "count": "x"}]}],
         "update")
    return out


# --------------------------------------------------------------------------------- direct
def direct_cases(bases):
    """Functions called by other parts of the application directly."""
    out = []
    rich = W.prepare(copy.deepcopy(bases["rich"]))

    def call(name, fn, **args):
        reset()
        project = copy.deepcopy(rich)
        res = outcome(lambda: fn(project))
        row = {"name": name, "args": args, "out": res, "changed": project != rich}
        if row["changed"]:
            row["project"] = project
        out.append(json.loads(json.dumps(row)))

    for label in ("PLT-001", " plt-001 ", "bc-002", "BC-002", "nope", None, 5, "", "plt  001", ["PLT-001"], "x" * 80):
        call("find", lambda p, label=label: W.find(p, label)["label"], label=label)
    for i in range(len(rich["pallets"])):
        call("base_of", lambda p, i=i: W.base_of(p, p["pallets"][i]), index=i)
        call("contents_key", lambda p, i=i: W.contents_key(p, p["pallets"][i]), index=i)
        call("view", lambda p, i=i: W.view(p, p["pallets"][i]), index=i)
        call("view_assigned", lambda p, i=i: W.view(p, p["pallets"][i], None, {"plt-010", "plt-002"}), index=i,
             assigned=["plt-010", "plt-002"])
        call("loading_status", lambda p, i=i: W.loading_status(p["pallets"][i], {"plt-010", "plt-007"}), index=i,
             assigned=["plt-010", "plt-007"])
    call("base_of", lambda p: W.base_of(p, {"base": {"max_height_cm": 10.0, "deck_height_cm": 12.0}}), pallet={
        "base": {"max_height_cm": 10.0, "deck_height_cm": 12.0}})
    call("base_of", lambda p: W.base_of(p, {}), pallet={})
    for prefix in ("PLT", "SIM", "plt", "X.Y", "R"):
        call("next_label", lambda p, prefix=prefix: W.next_label(p, prefix), prefix=prefix)
    fields = [
        {}, {"prefix": "IMP"}, {"barcode": " 99 ", "source": "imported", "packing_status": "packed",
                               "contents": [{"line_id": "f-G", "count": 2}, {"line_id": "f-ZZ", "count": 1}]},
        {"barcode": "plt-003"}, {"barcode": "BC-001"}, {"simulated": True, "note": "n", "sim_raised": {"f-A": 1}},
        {"created_at": "then", "stacked_on": "PLT-001"}, {"barcode": None, "note": None},
    ]
    for label in (None, "", "New 1", "plt-002", "bc-001", 12):
        for f in fields:
            call("new_pallet", lambda p, label=label, f=f: W.new_pallet(p, label, **copy.deepcopy(f)), label=label, fields=f)
    for value in (1, 5, "5", " 5 ", 5.0, 5.5, "5.0", True, False, 0, -1, None, "x", [], "05", "1_0", "\u0663", 10 ** 15, "9" * 15,
                  float("nan"), "", "+4", "-4"):
        call("count", lambda p, value=value: W._count(value), value=value)
        call("count_what", lambda p, value=value: W._count(value, "The number of layers"), value=value, what="The number of layers")
    for line_id in ("f-A", "f-ZZ", None, 5, ["f-A"]):
        call("line", lambda p, line_id=line_id: W._line(p, line_id)["id"], line_id=line_id)
    call("event", lambda p: W._event(p, "noted", "Something happened.", label="PLT-001", labels=["a", "b"]),
         kind="noted", text="Something happened.", more={"label": "PLT-001", "labels": ["a", "b"]})
    call("event", lambda p: W._event(p, "plain", "No more."), kind="plain", text="No more.", more={})
    call("lines_by_id", lambda p: list(W.lines_by_id(p)))
    call("assigned_labels", lambda p: sorted(W.assigned_labels(p)))
    call("unit_assignments", lambda p: W.unit_assignments(p))
    call("order_rows", lambda p: W.order_rows(p))
    call("totals", lambda p: W.totals(p))
    call("account", lambda p: W.account(p))
    call("on_pallets", lambda p: W.on_pallets(p))
    return out


# ----------------------------------------------------------------------------------- main
def main():
    fold_rows = casefold_table()
    bases = {
        "mixed": raw_scenario(S.mixed_manifest),
        "uniform4": raw_scenario(S.uniform_pallets, 4),
        "uniform_top": raw_scenario(S.uniform_pallets, 6, height_boxes=2, top_load=300.0, status="in_packing", box_kg=None),
        "partial": raw_scenario(S.partial_pallets, 3, 6, ("Columbus, OH", "Dayton, OH")),
        "rich": rich_raw(),
        "sim": sim_raw(),
    }
    total = 0
    total += write("constants", constants())
    total += write("text", text_cases(fold_rows))
    total += write("settings", settings_cases())
    total += write("pallets", pallet_cases())
    total += write("prepare", {"cases": prepare_cases(bases), "normalize": normalize_cases()})
    total += write("actions", {"bases": bases, "cases": action_cases(bases)})
    total += write("simulate", {"cases": simulate_cases(bases)})
    total += write("sequences", sequences(bases))
    total += write("import", import_cases(bases))
    total += write("direct", {"base": bases["rich"], "cases": direct_cases(bases)})
    print(f"total        {total / 1024:9.1f} KB")


if __name__ == "__main__":
    main()
