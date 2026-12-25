# Pallets: arranging, estimating, consolidating (`core.Palletize`)

`com.warehousecube.core.Palletize` is `src/wcapp/palletize.py` of the original, whole: the box
model of a pallet, the estimates, the single-pallet proposal, what a pallet can carry, every
consolidation strategy, and the actions on a stored consolidation plan.

Files:

* `src/main/java/com/warehousecube/core/Palletize.java`
* `parity/make_core_palletize_golden.py` -> `src/test/resources/golden/core/palletize_*.json`
* `src/test/java/com/warehousecube/core/PalletizeReferenceTest.java`, `PalletizeCases.java`

It uses `engine.Pallets` (`build`, `Packaging`), `Planner` (`packOptions`, `lineToItem`,
`plannable`, `truckProblems`, `PlanError`, `Progress`), `Checks` (`allowedSizes`, `overlaps`),
`Warehouse` (lookups, `view`, `baseOf`, `contentsKey`, `newPallet`, `event`, `aSimulate`, `now`)
and `Values`.

## Public API

Documents are `Map<String, Object>` / `List<Object>` as everywhere. A *box* is
`{line_id, x, y, z, l, w, h}` (cm, `Double`, in the coordinates of the pallet's space: the deck
starts at `overhang` in x and y, `z` counts from the ground). A *base* is what
`Warehouse.baseOf` returns.

```java
// constants
double TOP_TOL = 2.5, SECONDS_PER_BOX = 35.0, MAX_BEARER_GAP_CM = 25.0, MIN_BEARER_COVERAGE = 0.45;
Map<String, Warehouse.Action> ACTIONS;     // simulate, optimize_pallet, consolidation_decide, transfer_done,
                                           // consolidation_confirm, consolidation_delete (in this order)

// callbacks and small types
interface TrailerFit { Map fit(Map project, List<Map> chosen, List<Map> results); }   // results null: as they are
interface StackPairs { Stacking pairs(Map project, List<Map> pallets); }
record Stacking(List<Map> pairs, List<Map> blocked)     // pairs {lower, upper, status, reasons}; blocked {label, reason}
record Arranged(List<Map> pallets, List<Map> left)      // the original's (pallets, left)
record Capacity(Double kg, String why)                  // the original's (kg, why)
record Group(String destination, String order)          // the original's _group_of tuple; Comparable

// to the engine and back
Pallets.Packaging packaging(Map base)                   // also (base, Double maxHeight), (base, maxHeight, String name)
PackOptions engineOptions(Map project)
boolean bearsEvenly(List<Map> boxes, Map base)
List<Map> spreadTop(List<Map> boxes, Map base, double coverageNeeded)     // the same list object when nothing moved
double topCoverage(List<Map> boxes, Map base)
Map measure(Map project, Map base, List<Map> boxes)
Arranged arrange(Map project, Map base, Map<String, ?> contents)          // maxHeight null, timeLimit 0.5
Arranged arrange(Map project, Map base, Map<String, ?> contents, Double maxHeight, double timeLimit)
List<String> recheck(Map project, Map base, Map arrangement, Map<String, ?> contents)
Map validation(Map project, Map base, Map arrangement, Map<String, ?> contents)
List<Map> buildSteps(Map project, Map base, List<Map> boxes)

// estimates and the single pallet
Map lowest(Map project, Map base, Map<String, ?> contents, Map start, int rounds, double timeLimit)
long refresh(Map project)                               // every pallet
long refresh(Map project, Set<String> labels)           // labels: Warehouse.keyOf(label) of the pallets to look at
String optimizePallet(Map project, Object label)
Capacity derivedCapacity(Map project, Map base, List<Map> boxes, double coverageNeeded)
Map stackCapacity(Map project, Map pallet)              // also (project, pallet, Map view): {kg, status, reason}

// consolidation
Group groupOf(Map project, Map line)
String eligible(Map project, Map pallet)                // null: it may take part
Map consolidate(Map project, Map request)               // no progress, no trailer fit, no stacking
Map consolidate(Map project, Map request, Planner.Progress progress, TrailerFit trailerFit, StackPairs stackPairs)

// actions (Warehouse.Action): String aXxx(Map project, Map a)
aSimulate, aOptimizePallet, aConsolidationDecide, aTransferDone, aConsolidationConfirm, aConsolidationDelete
```

Package-private (the original's `_name` helpers, for `LoadPlan` and the tests): `widestGap`,
`spaceInfo`, `carryingLines`, `result`, `pooled`, `mergeWhole`, `labelResults`, `transfers`,
`conserved`, `restrictions`, `plan`, `unchangedSince`.

### What `io.Storage` expects: `Palletize.refresh(project)`

`refresh(project)` works on a prepared project (`Warehouse.prepare` / `normalize`), in place. For
every pallet it drops an `arrangement` whose `key` is no longer the pallet's `contentsKey`, clears
the `estimate` of an empty pallet, keeps an estimate whose `key` still matches, and works out the
others. It returns how many were worked out (a `long`). An estimate is
`{key, length_cm, width_cm, height_cm, fits, pallets_needed, top_coverage, boxes, space}`;
`pallets_needed` is a `Long`; when the boxes need more than one pallet `fits` is false,
`top_coverage` null, `boxes` `[]` and `space` `{}`. A pallet with freight that has no usable
dimensions gets `estimate: null` and is not counted.

### The actions

`Palletize.ACTIONS` is given to `Warehouse.apply(raw, action, extra)` merged with the load
planner's (`{**Z.ACTIONS, **L.ACTIONS}`): `simulate` replaces the warehouse's own (pallets are
filled only as far as `arrange` can build them on one pallet), the others are new types.

| type | request | effect |
|---|---|---|
| `optimize_pallet` | `label` | stores `proposal` on the pallet; nothing else changes |
| `consolidation_decide` | `id`, `decision` (`approve` / `reject`) | `status` of the stored plan |
| `transfer_done` | `id`, `all` or `index`, `done` (default true) | ticks transfers of an approved plan |
| `consolidation_confirm` | `id` | applies the plan: contents, new pallets, emptied pallets, `stacked_on`, an event |
| `consolidation_delete` | `id` | removes a plan that is not approved |

`consolidate` stores nothing: the caller puts the plan into `project["consolidations"]` (the
job runner keeps the plans that are not `proposed` and appends the new one).

### Progress, trailer fit, stacking checks

* `progress` is a `Planner.Progress`; the events are `{stage, fraction}` (no `plan` key),
  `fraction` is `min(0.95, step / 8)`. There is no cancel hook in this part: the original has
  none; a caller that wants to stop does it from inside the callback, as the job runner does.
* `trailerFit` is the load planner's `trailer_fit`. It is asked once for the pallets as they are
  and once per candidate (all candidates only for Best Trailer Fit and Balanced). A
  `Planner.PlanError` from it becomes a note in the plan ("The trailer fit was not evaluated:
  ...") in the box-moving strategies; in the stacking strategy it is not caught. **The original's
  `trailer_fit` calls `refresh(project)` itself**, and the views in the plan (heights, "estimate"
  versus "unknown") are read after it: `LoadPlan.trailerFit` must do the same.
* `stackPairs` is the load planner's `stack_pairs`; without it the strategy `stack_pallets`
  (the default) refuses with "Stacking whole pallets is not available here."
* The figures read from a fit are `loaded_product_m3`, `loaded_boxes`, `load_length_cm`; the
  whole document is stored in the plan (`metrics.trailer_before`, `trailer_after`,
  `candidates[].fit`) as it is.

### Clock, ids, time limits (package-private hooks)

| hook | default | what it is for |
|---|---|---|
| `Warehouse.clock` | system time | `created_at`, `confirmed_at`, `proposal.at`, events |
| `Palletize.ids` (`Supplier<String>`) | ten hex digits of a random UUID | the id of a plan is `"con-" + ids.get()` |
| `Palletize.perf` (`DoubleSupplier`) | `Py.perfCounter()` | `metrics.runtime_s` and the 20 second deadline of the "whole pallets" search |
| `Palletize.builder` | `Pallets::build` | every pallet is built through it |

Tests in `com.warehousecube.core` set them with `PalletizeCases.fix(perfStep, sabotage)` and put
the real ones back with `PalletizeCases.unfix()`. Tests outside the package have no way in.

## Traps

* **The arrangement searches have short time limits** (0.3 to 1.0 seconds, written into the
  calls: 0.4 for an estimate, 0.3 while looking lower, 1.0 / 0.6 for a proposal, 1.0 / 0.8 / 0.5 /
  0.4 in a consolidation). `Pallets.build` stops trying variants after 70 % of the limit, so on a
  slow or busy machine a big mixed pallet can come out differently from run to run, in the
  original as here. Small pallets finish all variants well inside the limit. Reference tests
  replace `Palletize.builder` by one that multiplies the limit by 1000, on both sides.
* **`contents` are whole numbers by line id** (`Map<String, Long>` or a document map); entries
  with a count of 0 or less and unknown line ids are skipped by `arrange`, but `validation`
  looks every key up and breaks down on an unknown one, as the original does.
* **`arrange` refuses** (`WarehouseError`) freight without usable dimensions when at least one
  box of it is wanted. `refresh` and `aSimulate` catch that; `consolidate` and `optimizePallet`
  pass it on.
* **Counts in results are `Long`, sizes `Double`.** `measure(...)["known_weight_kg"]` is the whole
  number `0` for an empty list of boxes and a float otherwise (the original's `sum()` of
  nothing). `build_steps` passes `l`, `w`, `h` through as they are in the boxes.
* **Sums are compensated** (`Models.Sum`) wherever the original uses `sum()` on floats; the
  running `+=` of `derivedCapacity` is plain. Do not "simplify" either.
* **Division by zero is a fault** (`ArithmeticException`), not `NaN`: a stored arrangement whose
  highest boxes have no area, or a base without length, breaks down as in the original.
* **`spreadTop` returns the very list it was given** when it changes nothing; callers that test
  "did it move anything" compare with `==`.
* **Identity.** `consolidate`, `eligible`, `stackCapacity` and the actions work on the maps
  that are in `project["pallets"]` / `project["consolidations"]` and compare plans with `==`.
* **`consolidate` changes the project it is given in one way only**: the stacking strategy calls
  `refresh(project)` first (so do the callbacks of the load planner). Everything else is read.
  The plan shares lists with nothing in the project.
* **`target`** is read like the original's `int()`: `"3"`, `3.9` (3), `true` (1); `""` and null
  mean no target; anything else is "The target number of pallets must be a whole number."
  Infinity breaks down (`ArithmeticException`), as in the original.
* **`labels` of a request** may be a list, text (its characters) or a map (its keys), like
  everywhere in `Warehouse`; a number breaks down. `destination` must be text.
* **A plan from the stacking strategy has `kind: "stack"`** and transfers with `kind: "stack"`,
  `status`, `reasons`, `height_cm`, `gross_kg`; the other plans have no `kind` key at all.
  `LoadPlan.standsOn` reads approved plans of that kind.
* **`aTransferDone`** reads `index` like `int()` and breaks down (no message) on text that is
  no number, as the original does; `done` counts as true only when the key is absent or truthy.
* **`aConsolidationConfirm`** needs the plan's `result[].arrangement` for every pallet that is
  rebuilt and breaks down without it. New pallets get `source: "consolidated"` and the clock's
  `created_at`.
* **Failures that are no message for the user** (`NullPointerException`, `ClassCastException`,
  `IllegalStateException`, `ArithmeticException`, `Values.Refused`, ...) stand for the
  original's `KeyError` / `TypeError` / `ZeroDivisionError`. The API layer treats everything that
  is not a `Planner.PlanError` as an unexpected failure.
* **Exports and the pallet list** call `stackCapacity(project, pallet, view)` and
  `eligible(project, pallet)` after `refresh(project)` (see `api.py`); pass the view you already
  have, it is not copied or changed.

## Reference tests

`PalletizeReferenceTest` replays 326 cases (3,680 steps) at tolerance 0.0. A case is a project and
a list of steps (`refresh`, `inspect`, `apply`, `edit`, `call`, `consolidate`); the result of every
step is compared whole.

| file | cases |
|---|---|
| `palletize_constants` | the constants and the order of `ACTIONS` |
| `palletize_geometry` | 79: `widestGap`; 74 hand-made and generated layouts through `topCoverage`, `bearsEvenly`, `spreadTop`, `derivedCapacity`, `measure`, `buildSteps`, `carryingLines`, `recheck`, `validation`, `restrictions` on five bases; `packaging`, `engineOptions`, `groupOf` |
| `palletize_arrange` | 88: `arrange` and `lowest` for one product, mixes, oversize, overweight, unknown sizes and weights, height caps, five bases, overhang, separation rules, tampered builds |
| `palletize_refresh` | 21: the original's test scenarios, generated warehouses, stale and kept estimates and arrangements, labels, own bases, stacks, loaded and excepted pallets, the three sample projects; with the views, `stackCapacity` and `eligible` of every pallet |
| `palletize_optimize` | 16: proposals through `Warehouse.apply`, confirmation and rejection, measured pallets (lower / no lower / higher), every refusal, simulated picking |
| `palletize_consolidate` | 98 (205 consolidations): every strategy on the original's scenarios, generated warehouses with and without a truck and the sample projects; targets; destinations, orders and categories kept apart; recorded and made-up trailer fits and stacking checks; the deadline; every refusal |
| `palletize_flows` | 24 (28 more consolidations): approve, tick, confirm, reject, delete through `Warehouse.apply` with the whole project after every step; stale plans; stacks built and taken apart; new labels; `labelResults`, `transfers`, `conserved`, `mergeWhole`, `unchangedSince` directly |

The trailer fits and stacking checks marked `replay` are the answers of the original's load
planner, recorded with fingerprints of the project and of the results it was given; the Java
test checks the fingerprints and gives the recorded answer. When `LoadPlan` exists, the same
cases can be run with the real callbacks.

`PalletizeTest` holds the pallet and consolidation scenarios of the original's `tests/test_pallets.py`
that need no load plan (11 tests), on the projects of the reference cases.
