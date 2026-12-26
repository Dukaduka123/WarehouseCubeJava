# Loading plans (`core.LoadPlan`)

`com.warehousecube.core.LoadPlan` is `src/wcapp/loadplan.py` of the original, whole: what a loading
plan is made of in each planning mode, the stacking checks and the pairing of pallets, the search
for the best layout, the plan record with its metrics and statement, the differences between two
plans, the review of an approved plan, the trailer fit and stacking information that consolidation
asks for, the actions on a stored plan (approve, reject, clear, confirm a pallet as loaded), the
recheck of a stored plan, and the figures of the Results section.

Files:

* `src/main/java/com/warehousecube/core/LoadPlan.java`
* `parity/make_core_loadplan_golden.py` -> `src/test/resources/golden/core/loadplan_*.json`
* `src/test/java/com/warehousecube/core/LoadPlanReferenceTest.java`, `LoadPlanCases.java`

It uses `Planner` (`planTruck`, `buildPlan`, `checkPlan`, `packOptions`, `normalizeSettings`,
`effectiveTruck`, `truckProblems`, `plannable`, `UNPLACED_REASONS`, `PlanError`, `Progress`),
`Warehouse` (lookups, `view`, `baseOf`, `totals`, `account`, `now`, `event`, `MAX_VERSIONS`,
`WarehouseError`, `Action`), `Palletize` (`refresh`, `arrange`, `measure`, `derivedCapacity`,
`stackCapacity`, `groupOf`, `Stacking`) and `Values`.

## Public API

Documents are `Map<String, Object>` / `List<Object>` as everywhere (`Long` for whole numbers,
`Double` for floats, keys in the original's order).

```java
// constants
double FIT_TOL = 2.5;                       // cm an upper pallet may be larger than the one below
List<String> REAL = ["loaded", "ready"];    // the kinds of unit that exist as finished pallets
Map<String, String> KIND_LABELS;            // loaded, ready, in_packing, forecast -> text for the user
Map<String, Warehouse.Action> ACTIONS;      // load_decide, load_clear, confirm_load (in this order)

// small types (the original's tuples and dicts)
record Kept(Map unit, Map line, Map row)                 // a unit that keeps its place, its freight line and its row
record Matched(List<Map> pairs, List<Map> unverified)    // pairs {lower, upper, status, reasons, spin}; lower/upper are units
record Best(Layout best, List<Map> unverified, List<String> notes)
record Fingerprint(String digest, Map snapshot)
interface Then { long fit(Layout result); long total(); }  // second figure to maximise when layouts are compared
final class Layout { Map plan; List<Map> units; Map<String, Map> info; List<Map> pairs; }

// what a plan is made of
Object standsOn(Map project, Map pallet)                 // label of the pallet it is banded on, or null
Map collect(Map project, String mode, boolean reserve, Object truckId)
        // {fixed, now, later, excluded, notes} and "waiting" in mode by_packed without reserve
double usableHeight(Map truck)
Map planSettings(Map project)                            // also (project, Double seconds)
Map activeTruck(Map project)                             // refuses when there is none or it has a problem
Fingerprint fingerprint(Map project, Map truck, Map sets)

// stacking
Map pairCheck(Map project, Map truck, Map lower, Map upper, PackOptions opts)           // forecastAll false
Map pairCheck(Map project, Map truck, Map lower, Map upper, PackOptions opts, boolean forecastAll)
        // {ok, status, reasons, spin}
Matched match(Map project, Map truck, List<Map> units, PackOptions opts)                // also (..., boolean forecastAll)

// layouts
Layout layout(Map project, Map truck, List<Kept> kept, List<Map> units, List<Map> pairs,
              double seconds, Planner.Progress progress, String label)
Best bestLayout(Map project, Map truck, List<Kept> kept, List<Map> units, double seconds,
                Planner.Progress progress, String label, boolean forecastAll, Then then)

// the plan
Map makePlan(Map project)                                // also (project, Planner.Progress progress)
Map metrics(Map project, Map record)
Map diff(Map old, Map fresh)                             // old may be null: the first plan
Map review(Map project)                                  // {needs_review, reasons}
Map results(Map project)                                 // {totals, consolidation, plan, accounting}
boolean recheck(Map record)

// for consolidation (they fit Palletize.StackPairs and Palletize.TrailerFit)
Palletize.Stacking stackPairs(Map project, List<Map> pallets)
Map trailerFit(Map project, List<Map> chosen, List<Map> results)     // results null: the pallets as they are

// actions (also reachable through ACTIONS)
String aLoadDecide(Map project, Map a)
String aLoadClear(Map project, Map a)
String aConfirmLoad(Map project, Map a)
```

### Making a plan

`makePlan` does not store anything. It brings the estimates up to date (`Palletize.refresh`, which
writes into the project it is given), and returns the plan record. The caller stores it as the plan
that waits for a decision:

```java
Map<String, Object> record = LoadPlan.makePlan(project, progress);
Py.map(project.get("load")).put("pending", record);
```

The record: `id` (`lp-` and ten hex digits), `created_at`, `mode`, `reserve`, `stack_mode`,
`truck_id`, `fingerprint`, `snapshot`, `plan` (a checked truck plan, as `Planner.buildPlan` gives
it), `units` (one row per pallet or piece of loose freight: `label`, `kind`, `forecast`, `placed`,
`step`, `tier`, `on`, `under`, `stack`, position and size when placed, `warnings`, `built`, ...),
`excluded`, `unverified`, `notes`, `waiting_in_packing`, `metrics`, `diff`, `statement`; and
`version` once it is approved.

It refuses with a `Warehouse.WarehouseError` (a `Planner.PlanError`) when there is no usable truck
or nothing to plan; the message is for the user.

### Progress and cancelling

`Planner.Progress` receives the events of the search for floor positions, with the label of the
current attempt. There is no separate cancel hook: a run is cancelled by throwing from the progress
callback, and the exception passes through `makePlan` unchanged. Nothing has been stored then.

### Actions

`ACTIONS` is given to `Warehouse.apply` together with those of `Palletize`:

```java
Map<String, Warehouse.Action> extra = new LinkedHashMap<>(Palletize.ACTIONS);
extra.putAll(LoadPlan.ACTIONS);
Warehouse.Result r = Warehouse.apply(project, action, extra);
```

* `{"type": "load_decide", "decision": "approve" | "reject", "reason": text}`: approves the
  waiting plan (it becomes `load.plan`, gets the next version number, a line in `load.versions`
  and an event) or drops it.
* `{"type": "load_clear"}`: removes the approved and the waiting plan. Recorded loaded pallets stay.
* `{"type": "confirm_load", "label": ..., "actual": {"x_cm", "y_cm", "rotated", "on"}}`: records
  a pallet as loaded. Without `actual` it must be the next step of the approved plan. With
  `actual` it is recorded where it was really put (checked against the trailer, its structures and
  the pallets already recorded), and the plan needs a review. A stack that was built and banded
  before loading is one move: confirming either of its pallets records both, the lower one first.

Unloading is `pallet_unload` of `Warehouse`.

### Stored plans

`recheck(record)` checks a stored plan again from its coordinates. It returns `false`, and marks
the plan invalid (`plan.valid`, and with the checker's findings also `plan.validation`,
`plan.warnings`, the statement), when it no longer passes. Faults at pallets that are recorded as
loaded do not count: what stands on the trailer is a fact. A record whose plan the checker
refuses or cannot read is marked invalid as well: `Planner.PlanError`, `Values.Refused` (a value of
the wrong type or text that is no number) and `NoSuchElementException` (a missing key) are caught,
as the original catches `PlanError`, `TypeError`, `ValueError` and `KeyError`. Anything else
breaks down as it does in the original: a `truck` or `settings` that is not a map
(`ClassCastException`, there an `AttributeError`), a placement far outside the trailer
(`IndexOutOfBoundsException`, there an `IndexError`), and a record without `plan`, `units` or
`plan.summary` when it is needed. `Storage` calls `recheck` only on records that have passed its
own shape checks.

## Airbags (`core.Airbags`)

An addition of version 1.2.0 that the earlier application does not have; it reads a plan record
and changes nothing, so it has no reference data.

```java
Map options(Map given)                       // {min_gap_cm, max_gap_cm}; defaults 10.0 and 45.0
Map of(Map record, Map truck, Map options)   // truck null: record.plan.truck; options null: the defaults
```

`of` returns `bags` (each `id` A1…; `void`: the id of its void; `of`: how many bags stand side
by side in that void; `x`, `y`, `z`, `length`, `width`, `height` in cm: the box the inflated bag
occupies; `gap_cm`: the width of the whole void the bags press across; `across` "width" or
"length"; `between`: two labels, or a label and "left wall" / "right wall" / "front wall" /
"empty floor"; `volume_m3`), `count`, `volume_m3` (the sum of the boxes), `voids` (each `id`
V1…, `x`, `y`, `z`, `length`, `width`, `height`, `gap_cm`, `across`, `side_by_side`, `bags`,
`volume_m3`) and `options`. Lengths are rounded to 0.01 cm, volumes to 0.0001 m³. `options`
throws `IllegalArgumentException` with words for the user when a width is not a number greater
than 0 or the largest is below the smallest.

The rule, in the order the class applies it (its Javadoc has the detail):

1. The placed units of `record.units` (`x`, `y`, `z`, `l`, `w`, `h`, already turned) are grouped
   into columns: a unit above the floor whose middle lies over a column that begins lower joins
   it. A column has the footprint of its bottom unit and reaches to its highest top; it is named
   "A + B", or "A + N more" for more than two units.
2. The floor plan: from the front wall to the rear end of the rear-most column, between the side
   walls (`width_cm`), less the footprints of the columns and of the truck's structures and
   keep-clear areas that stand on the floor. Behind the rear-most column is free length, no gap.
3. Voids: on the grid of the lines where a footprint begins or ends, the largest empty rectangle
   whose smaller side is at least `min_gap_cm` and whose larger side is at least 30 cm
   (`MIN_FACE_CM`) is taken out, again and again, until none is left. Voids share no floor with
   each other or with freight; what stays uncovered is narrower than `min_gap_cm`.
4. The bags of a void press across its smaller side. A void that reaches the rear end of the
   load has nothing behind it, so its bags go across the width, and it must be at least 30 cm
   long.
5. `side_by_side = ceil(gap / max_gap_cm)` bags of equal thickness fill the gap. `max_gap_cm`
   is the thickness one bag fills, not a limit for a gap.
6. Along the void the bags are divided where the columns at the two pressing sides begin and
   end (pieces under 30 cm go with their neighbour; at the rear end of the load a short end
   without a column is left out).
7. Height: the lowest column directly at the two pressing sides of the piece (closer than
   `min_gap_cm`, at least 30 cm high); failing that the lowest at those sides of the whole void,
   then the lowest anywhere around it. A void with nothing around it gets no bag. A unit higher
   up in a stack that reaches over the void ends the bag below it; under 30 cm the bag is left
   out.
8. Order: voids by `x`, then `y`; bags numbered through the voids, along a void and then across.

`app.Api` method `wh_airbags`: `{project, which?: "pending" | "approved", min_gap_cm?,
max_gap_cm?}` → `{ok, plan_id, which, airbags}`. Only `project.load.pending` and
`project.load.plan` are read; without `which` the pending plan, else the approved one.
Refusals: `There is no pallet loading plan yet. Plan the load first.`, `There is no pending
pallet loading plan.` (or `approved`), `That plan is not known: ask for the pending or the
approved plan.`, and the words of `options`. The Load Planner keeps the two widths for the
session (the preferences keep only the keys they know and are shared with the earlier
application). Tests: `AirbagsTest`, `ApiAirbagsTest`, `PlannerAirbagsTest`; in the window
`com.warehousecube.app.AirbagCheck` (test sources).

## For the reference tests

Package-private hooks, set by `LoadPlanCases.fix` and reset by `unfix`:

* `LoadPlan.planner` (`TruckPlanner`): the search for floor positions as this class calls it
  (`Planner.planTruck` with seed 20240601 and the rows to keep);
* `LoadPlan.perf`: the clock for run times;
* `LoadPlan.ids`: ten hex digits for the id of a new plan;
* `LoadPlan.FORECASTS`: the forecasts of future pallets remembered between calls (at most 64).
  The key leaves out some settings on purpose, as in the original, so the tests forget them at
  the start of every case.

The reference script fixes the same things in the original, multiplies every time limit of the
searches by 1000 and refuses to write when a search did not run all its strategies; the tests
fail when one is cut short here. So every compared result is the result of a completed search.
