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
