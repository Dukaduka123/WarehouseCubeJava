# Engine notes

How the packing engine (`com.warehousecube.engine`) is laid out, for whoever builds on it.

## Types

Constants are in `Models`: `EPS`, `INF`, `ROTATIONS`, `PLACEMENTS`, `AXES`, `ANY`,
`FREIGHT_TYPES`, `MODES`, `MODE_LABELS`, `OBSTACLE_KINDS`.

Immutable value types are records with one `withX(v)` per field: `Obstacle`, `Segregation`,
`ProductSet` (with `Part`), `HandlingRates`, `Variant`.

Mutable types are final classes with public camelCase fields, no-argument methods for the
derived values, value `equals`, and `copy()` plus one `withX(v)` per field (shallow copies):
`Truck`, `ItemType`, `Placement`, `Unplaced`, `PackResult`, `Optimization`.

`PackOptions`: `new PackOptions()` for the defaults; `PackOptions.builder()...build()` and
`toBuilder()` validate all fields at once; each `withX` validates too. Invalid values raise
`IllegalArgumentException` with the message for the user.

| Meaning | Java |
|---|---|
| optional number / flag | `Double` / `Integer` / `Boolean`, `null` when absent |
| `Truck.obstacles` | unmodifiable `List<Obstacle>` |
| `ItemType.upAxes` | `List<String>` or `null` |
| `Placement.on` | `int[]` |
| `Placement.flags` | `List<String>` |
| stacking matrix | `Map<PackOptions.StackKey(lower, upper), Boolean>` |
| zones | `Map<String, PackOptions.Span(from, to)>` |
| equipment rules | `Map<String, List<String>>` |
| split groups | `Set<String>` |
| `PackResult.unplaced` | `List<PackResult.Left(item, count)>` |
| metrics, analysis, validation | documents (`Map<String, Object>`) |

The models hold `double` throughout. Where a document must show a whole number (`1`, not
`1.0`), the code that builds the document decides the type.

## Things that are easy to get wrong

* **Sums of floats are compensated.** Wherever a list of floats is totalled, use
  `Models.Sum` (Neumaier summation); a plain `+=` loop differs in the last digit and changes
  results downstream.
* **Tie-breaks among orientations** in the "as version 1" passes follow a hash-table order
  (`Packer.tableOrder`, `tripleHash`, `numberHash`). Do not replace it with a sort.
* **Deadlines** are on the `Py.perfCounter()` clock.

## Entry points

* `Packer.runVariant(truck, items, opts, variant[, slab, deadline[, standing]])`,
  `Packer.slabSize(items)`, `Packer.STRATEGIES`, `Packer.LEGACY_STRATEGIES`.
* `Verify.evaluate(truck, placements, opts[, items])` returns the validation document;
  `Verify.sequence`, `Verify.unloadBlocked`, `Verify.incompleteGroups`, `Verify.setCounts`,
  `Verify.incompleteSets`.
* `Instructions.describe(p, truck[, placements[, unit]])`, `Instructions.handlingNotes(p)`,
  `Instructions.fmtLength`, `Instructions.fmtSize`.

## The optimizer, the reports, handling units, CSV and the command line

Everything below is in `com.warehousecube.engine`. `Engine` is a facade with the same names
(`Engine.optimize`, `Engine.assess`, ... and the constants `ENGINE_VERSION`, `MODES`,
`MODE_LABELS`, `FREIGHT_TYPES`, `ROTATIONS`, `AXES`, `PLACEMENTS`, `OBSTACLE_KINDS`,
`STRATEGIES`, `LEGACY_STRATEGIES`, `MIN_SUPPORT`, `EPS`); it adds nothing of its own.

### Optimizer

| Method | Returns | Notes |
|---|---|---|
| `optimize(truck, items[, options])` | `Optimization` | `options == null` means `new PackOptions()` |
| `compare(truck, items, options, modes)` | `Optimization` | one run, the leaders for each named objective; unknown and repeated names are skipped |
| `extend(truck, standing, items[, options])` | `Optimization` | `standing` stays where it is; a line's `quantity` is how many *more* may be loaded |
| `assess(truck, placements[, options[, unplaced, strategy]])` | `PackResult` | checks and measures an arrangement as given; nothing is moved |
| `freeSpace(truck, placements)` | document | keys `clear_length`, `clear_width`, `clear_height`, `clear_volume`, `free_volume`, `free_floor`, `payload_left` (null without a payload limit) |
| `planPass(truck, items, opts, variant[, slab, deadline, standing])` | `PackResult` | one pass that keeps orders and product sets whole |
| `buildVariants(opts, items)` | `List<Variant>` | throws for an unknown name in `opts.strategies` |
| `rank(mode, results)` | `List<PackResult>` | a new list, best first; equal plans keep their order |
| `pack(truck, items[, strategies[, options]])` | `PackResult` | also as `Packer.pack(...)` |
| `checkInputs(truck, items)`, `checkObstacles(truck)` | | throw `IllegalArgumentException` with the message for the user |

`Optimization` has public fields `best`, `alternatives` (best first; `best` is
one of them, the same object), `mode`, `options`, `variantsTotal`, `variantsRun`,
`elapsed` (seconds, rounded to 3 places) and `notes`. `PackResult` has no `equals`: results
are compared by identity, as the ranking does.

A refusal (`ValueError` in the original) is an `IllegalArgumentException` with the same text.

### Analysis

`weightReport(truck, placements, opts)`, `stabilityReport(truck, placements, opts)`,
`unloadingReport(placements, opts)`, `measure(res, opts)`, `loadingTime(res, opts)` and
`score(res)` return documents; `weightClass(total, limit)` (`limit` may be null) returns
`"light"`, `"medium"` or `"heavy"`; `balanceScore(weightDocument)` returns a `double` (the
document may be null or empty). Constants: `LATERAL_WARN`, `LATERAL_DANGER`,
`LONGITUDINAL_WARN`, `LONGITUDINAL_DANGER`, `HIGH_COG_SHARE`, `LIGHT_SHARE`, `MEDIUM_SHARE`,
`LIGHT_KG`, `MEDIUM_KG`, `SCORE_WEIGHTS` (`Map<String, Double>`, in order).

### Pallets

| Original | Here |
|---|---|
| `Packaging(...)` | record `Pallets.Packaging(name, kind, length, width, height, inner, tare, maxHeight, maxGross, overhang, pattern)`; a five-argument constructor gives the defaults; `withX` copies |
| `inner` as a tuple of three | record `Pallets.Inner(length, width, height)`, or null |
| `Unit` | class `Pallets.Unit`, public fields `placements`, `counts` (`Map<Integer, Integer>`, line to units in one copy, in order of first use), `length`, `width`, `height`, `weight`, `pattern`, `layers` (`Integer`, null for mixed units), `result`, `metrics`, `notes`, `copies` |
| `Build` | class `Pallets.Build`, fields `truck`, `units`, `left` |
| `left` as tuples `(line, count, reason)` | `List<Pallets.Left(line, count, reason)>` |
| `space(p)` returning `(truck, (x from, x to, y from, y to, floor))` | `Pallets.Space(truck, Pallets.Region(xFrom, xTo, yFrom, yTo, floor))` |
| `build(p, items, mixed=..., options=None, time_limit=2.0)` | `build(p, items, mixed[, options[, timeLimit]])` |
| `unit_options(options, time_limit=2.0)` | `unitOptions(options[, timeLimit])` |
| `check_packaging(p)` | `checkPackaging(p)` |

Constants `KINDS`, `PATTERNS`, `EPS` (1e-6, not the engine's `Models.EPS`), `MAX_UNITS`.

### CsvIo

* `readItemsText(text)` and `readItemsCsv(path)` return `List<ItemType>`.
  `readItemsCsv` reads UTF-8 and drops one byte order mark.
* A list that cannot be used throws `CsvIo.CsvError` (an `IllegalArgumentException`). Its public
  field `errors` is a list of documents `{row, field, message}`; `row` is a `Long`, or null for
  a problem with the whole file. `getMessage()` is the summary of the first problem.
* Text that is no table at all (a bare carriage return inside an unquoted field, a field over
  131072 characters) throws `CsvIo.FormatError`, a `RuntimeException` that is *not* an
  `IllegalArgumentException`. The original lets the error of its CSV reader through here, which
  is not a `ValueError` either, so a caller that catches only the one will not see the other.
* A file that cannot be read, or is not UTF-8, throws `UncheckedIOException`.
* `parseNumber(text)` throws `NumberFormatException`; `parseBool(text, otherwise)` throws
  `IllegalArgumentException("expected yes or no")`; `guessLong(length, width, height)`.
* `planRows(result)` gives the rows of a plan file (`Long`, `Double` and `String` cells),
  `planText(result)` the whole file as text with `\r\n` line ends, `writePlanCsv(result, path)`
  writes it as UTF-8. `PLAN_COLUMNS`, `ALIASES`, `TRUE_WORDS`, `FALSE_WORDS`.

### Cli

`Cli.main(String[])` exits with the code of `Cli.run(argv, out, err)`: 0 for a plan, 2 for
arguments that are refused (usage and reason on `err`) or a freight list that cannot be used
(one line per problem on `out`). Anything else that goes wrong is thrown, which ends the
program with exit code 1. In usage and error messages the program calls itself `__main__.py`,
as the original does when started as a module.

### Traps for callers

* **Time limits.** `optimize`, `compare` and `extend` stop trying variants once
  `0.7 * max(0.2, timeLimit)` seconds have passed (the first variant always runs), and one pass
  is cut off at `3 * max(0.2, timeLimit) + 5` seconds. A run that was cut short says so in
  `notes` and has `variantsRun < variantsTotal`; its result depends on the speed of the machine.
  Tests that compare results need a generous limit and should check `variantsRun`.
  `Pallets.build` passes its `timeLimit` to every search for a mixed unit.
* **Options are validated when they are built** (`PackOptions.builder().build()`, `withX`),
  not when a public field is changed afterwards. `optimize` checks `mode` again; nothing else.
* **`assess` and the reports change the placements they are given**: the checker fills in
  `support`, `on`, `access`, `reach`, `loadAbove` and `flags`, and the stability report adds the
  flag `tip_risk`. Give copies (`Placement.copy()`) where the originals must stay as they are.
* **`optimize` re-orders plans** with `Verify.sequence` when `enforceAccess` is off; `assess`
  never does.
* **A plan from `optimize` can be empty although freight would fit**: when the checker rejects
  every candidate the result is an empty plan with the note "No candidate plan passed the plan
  checker." This happens with some combinations of zone and stacking rules, in the original as
  here.
* **Lines are indices.** `Placement.line`, `Unplaced.line`, `Pallets.Left.line` and the keys of
  `Pallets.Unit.counts` are positions in the `items` list of that call. `extend` refuses a
  standing placement whose line is outside the list.
* **`Pallets.Unit.placements` are in the coordinates of `Build.truck`**, which for a pallet with
  overhang is larger than the deck and starts `overhang` before it; the deck is an obstacle
  named "Deck" in that truck.
* **Whole numbers and floats in documents** follow the original: for example `weight` in the
  metrics of an empty plan is the whole number 0, with freight it is a float. Compare documents
  with `Golden.assertSame`, which tells the two apart.
* **Quantities read from CSV** are `int`; a whole number beyond that range becomes the largest `int`
  (the original has no such bound).
* **`Py.floorDiv(double, double)` is `Math.floor(a / b)`**, which is not always the original's
  float floor division (`1.0 // 0.1` is 9.0 there, `Math.floor(1.0 / 0.1)` is 10.0).
  `Pallets` has its own `wholeTimes` for that reason; use the same where a result is compared.

Reference results for all of this are written by `parity/make_engine_rest_golden.py`
(`variants.json`, `optimize.json`, `optimizer_more.json`, `analysis.json`, `pallets.json`,
`csvio.json`, `cli.json` under `src/test/resources/golden/engine`).
