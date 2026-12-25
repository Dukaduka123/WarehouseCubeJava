# Warehouse records (`core.Warehouse`)

`com.warehousecube.core.Warehouse` is `src/wcapp/warehouse.py` of the original, whole. It keeps
the packing status of freight lines, the pallet records and what stands on each pallet, and it
is the one door every change to a project goes through (`apply`).

Files:

* `src/main/java/com/warehousecube/core/Warehouse.java`
* `src/main/java/com/warehousecube/core/Labels.java` — package-private: case folding, white space
  runs, cutting text by characters
* `src/main/resources/com/warehousecube/core/casefold.txt` — the case folding table (written by
  the reference script, 1,530 rows: code point, tab, what it folds to)
* `parity/make_core_warehouse_golden.py` -> `src/test/resources/golden/core/warehouse_*.json`
* `src/test/java/com/warehousecube/core/WarehouseReferenceTest.java`, `WarehouseCases.java`

It uses `Planner.num`, `Planner.plannable`, `Planner.normalizeLine`, `Planner.normalizeTruck`,
`Planner.normalizeSettings`, `Planner.PlanError`, and the readers of `core.Values`
(`str`, `repr`, `strip`, `isSpace`, `toInt`, `toFloat`, `eq`, `gt`, `add`, `sub`, `round`).

## Public API

Documents are `Map<String, Object>` / `List<Object>` as everywhere (see the porting guide).

```java
// constants
List<String> PACKING, LOADING, SOURCES;
Map<String, String> PACKING_LABELS, LOADING_LABELS, EXCEPTIONS;       // ordered
List<Map<String, Object>> STACK_MODES, STRATEGIES;                    // {key, label, description}
Map<String, Object> PALLET_SETTINGS, PALLET_DEFAULTS, LOAD_DEFAULTS;  // ordered, unmodifiable
int MAX_PALLETS = 2000, MAX_VERSIONS = 30, MAX_EVENTS = 300;  double TOL = 1e-6;
Map<String, Action> ACTIONS;                                          // ordered, unmodifiable

class WarehouseError extends Planner.PlanError            // nested: Warehouse.WarehouseError
interface Action { String run(Map<String, Object> project, Map<String, Object> action); }
interface Fits   { boolean fits(Map<String, Long> contents); }       // line id -> boxes
record Result(Map<String, Object> project, String message)

String now()                                  // "2026-01-31T12:00:00+00:00"
String keyOf(Object label)                    // key_of
String cleanLabel(Object label)               // clean_label
Map normalizeSettings(Map raw)                // null allowed
Map normalizePallet(Map raw)                  // null allowed
List<String> normalize(Map project)           // in place; returns the notices
Map find(Map project, Object label)           // by label or barcode; WarehouseError when there is none
Map<String, Map<String, Object>> linesById(Map project)
Map<String, Long> onPallets(Map project)
Map baseOf(Map project, Map pallet)
String contentsKey(Map project, Map pallet)   // 16 hex digits
String loadingStatus(Map pallet, Set<String> assigned)
Set<String> assignedLabels(Map project)       // keys (keyOf) of the labels
Map view(Map project, Map pallet)             // and view(project, pallet, linesById, assigned), nulls allowed
List<Map> views(Map project)
List<Map> orderRows(Map project)
Map totals(Map project)
List<String> account(Map project)
List<Map> unitAssignments(Map project)
String nextLabel(Map project)                 // and nextLabel(project, prefix)
Map newPallet(Map project, Object label, Map fields)    // and (project), (project, label)
String aSetPacked / aOrderStatus / aPalletCreate / aPalletUpdate / aPalletStatus / aPalletAssign /
       aPalletUnassign / aPalletTransfer / aPalletDelete / aPalletException / aPalletUnload /
       aArrangement / aPalletUnstack / aSimulateClear / aSettings / aLoadMode (Map project, Map a)
String aSimulate(Map project, Map a)          // and aSimulate(project, a, Fits fits)
Map prepare(Map raw)
Result apply(Map raw, Map action)             // and apply(raw, action, Map<String, Action> extra)
Result mergeImport(Map raw, List<Map> lines, List<Map> pallets, String mode)
```

Package-private, for the other classes of `core` (the original's `_name` helpers):
`event(project, kind, text)` / `event(project, kind, text, more)`, `mustBeFree(pallet, what)`,
`put(project, pallet, lineId, count)`, `take(pallet, lineId, count, name)`,
`count(value)` / `count(value, what)`, `line(project, lineId)`.

### The action table, extra actions, callbacks

`ACTIONS` maps the request's `type` to a method reference, in the original's order:
`set_packed, order_status, pallet_create, pallet_update, pallet_status, pallet_assign,
pallet_unassign, pallet_transfer, pallet_unstack, pallet_delete, pallet_exception,
pallet_unload, arrangement, simulate, simulate_clear, settings, load_mode`.

`apply(raw, action, extra)`: `extra` is a `Map<String, Action>`; an entry with the same type as
one in `ACTIONS` replaces it (the original's `{**ACTIONS, **extra}`). `Palletize.ACTIONS` and
`LoadPlan.ACTIONS` are passed this way, merged into one map by the caller
(`EXTRA = {**Z.ACTIONS, **L.ACTIONS}`).

`aSimulate` in `ACTIONS` runs without a `fits` rule (pallets filled by volume alone). The
palletizer replaces it with its own action that calls `Warehouse.aSimulate(project, a, fits)`:

```java
extra.put("simulate", (project, a) -> Warehouse.aSimulate(project, a, contents -> canBeBuilt(project, contents)));
```

`fits` is asked with a fresh ordered map (line id -> number of boxes) and only when the volume
test has passed already, exactly as in the original (it is not called for the first box of a
pallet beyond the one "does a single box fit" question per line).

### The clock

`Warehouse.now()` reads `Warehouse.clock`, a package-private `static Supplier<String>`
(default: `Warehouse::systemNow`). Tests in `com.warehousecube.core` put a fixed clock there;
`WarehouseCases.resetClock()` installs the counter the reference files were made with (first
reading `2026-01-31T10:00:01+00:00`, one second more with every reading) and
`WarehouseCases.systemClock()` puts the real one back. Everything that stamps a time must go
through `Warehouse.now()` (the original's `W.now()`), or documents cannot be compared whole.
Tests outside the package (io, app) need their own way in; the hook is deliberately not public.

## Reference tests

`WarehouseReferenceTest` (12 tests) compares whole documents at tolerance 0.0:

| file | cases |
|---|---|
| `warehouse_constants` | every constant table and the order of `ACTIONS` |
| `warehouse_text` | 291 labels through `keyOf` / `cleanLabel` (every folded character, every white space character, non-text values) |
| `warehouse_settings` | 1,011 pallet settings |
| `warehouse_pallets` | 3,185 pallet records (every field and every nested field against ~45 kinds of junk, plus random mixes) |
| `warehouse_prepare` | 21 projects through `prepare` (stacks, caps, repairs) with views/totals/orders/units, 7 through `normalize` alone with the notices |
| `warehouse_actions` | 192 single actions: every action, every refusal, the bookkeeping check, extra and overriding actions |
| `warehouse_simulate` | 78 simulations: seeds, fills, `fits` rules, loose freight, the pallet limit |
| `warehouse_sequences` | 11 sequences, 1,116 steps: the original's test scenarios, a scripted day, four long random runs |
| `warehouse_import` | 48 imports: replace / update / anything else, every refusal |
| `warehouse_direct` | 176 direct calls (`find`, `baseOf`, `view`, `newPallet`, `count`, `event`, ...) |

A request that breaks down in the original (a `TypeError` and the like, not a message for the
user) is recorded as `{"crash": ...}`; the test then asks only that Java breaks down too (any
`RuntimeException` that is not a `PlanError`).

## Traps for the next parts

* **`WarehouseError` is nested** (`Warehouse.WarehouseError`) because `PlanError` is nested in
  `Planner`. Catch `Planner.PlanError` to catch both.
* **Pallets are found by identity.** `find`, `newPallet` and the views return the maps that are
  in `project["pallets"]`; the actions compare with `==`, never `equals` (two empty pallets
  are `equals`). Keep that when writing `Palletize` and `LoadPlan`.
* **Lists are replaced, not edited, where the original builds a new list**: `put`/`take`
  put a new `contents` list on the pallet, `aPalletDelete` and `aSimulateClear` a new
  `pallets` list on the project, `event` a new `events` list. Do not hold on to those lists
  across such a call. `aPalletTransfer` on the other hand appends to the `origin` list in place.
* **Counts are `Long`.** After `normalize` every `count`, `qty_packed`, `seq`,
  `pallets_needed` is a `Long`. `normalizePallet` alone keeps a count that does not fit 64 bits
  as a `BigInteger`, as the original keeps any size; everything that reads counts treats such
  a number as `Long.MAX_VALUE`. `count()` returns a `long` and does the same for text such as
  `"99999999999999999999"` (the refusal that follows is the same as the original's).
* **Sizes and weights are `Double`** after `normalizePallet` / `normalizeSettings` (the original's
  `float(...)`), except what is passed through untouched: `arrangement.space`, `metrics`,
  `steps`, `validation`, `before`, `notes`, `estimate.space`, `stacked_on` before `normalize`,
  and the entries of `consolidations`, `load.plan`, `load.pending`, `load.versions`,
  `load.events`. Those keep whatever types the other parts wrote: write them with the
  original's types.
* **`base: {}` and `measured: {}` stay `{}`** (not null) through `normalizePallet`; an empty
  `estimate`, `exception`, `loaded` or `sim_raised` becomes null. Same as the original.
* **`view`'s `fragile`** is the original's `a or (b and c)`: a truth value for normalized lines.
  `gross_kg`, `length_cm` ... are passed through or rounded with `Values.round`, so a whole
  number stays whole if another part ever puts one there.
* **`contentsKey`** is the SHA-1 of `Json.dumps([rows, base, separation_rules], sortKeys)`:
  it depends on `Long` versus `Double` of every line field. A line that went through
  `Planner.normalizeLine` is right; do not hand-build lines for it.
* **`unitAssignments` and `mergeImport` break down** (an `IllegalStateException`, not a
  message) when a pallet names a line that is not in the freight list, as the original does
  with a `KeyError`. `account` reports that state as a message; `apply` refuses it.
* **`each(...)` semantics.** Where the original iterates `x or []`, text counts as its
  characters and a map as its keys (so `"labels": "AB"` looks up pallets `A` and `B`), and a
  number or `true` breaks down. Kept as it is.
* **`newPallet(project, label, fields)`**: `fields` is the original's keyword arguments; the key
  `prefix` is taken out and used for the generated label (`PLT` when absent). The map is not
  changed. `mergeImport` passes the file's `contents` list as it is.
* **`mergeImport`** wants a `label` key on every pallet of the file and breaks down without one;
  the importer always supplies it. `mode` other than `"update"` (null included) replaces.
* **`prepare` is where `Planner.normalizeSettings` can refuse**: a project whose planner
  settings are wrong makes every `apply` throw `Planner.PlanError` (not `WarehouseError`), as in
  the original. The API layer must report both the same way.
* **`apply` needs a map or null as action**; null is "That action is not known."
* **Simulation seeds** are whole numbers of any sign (the sign is ignored by the generator, kept
  in the message and the note). A seed that does not fit 64 bits breaks down with an
  `ArithmeticException`; the original accepts any size. The interface sends small numbers.
* **`aPalletUpdate`'s `patch`** must be a map (or nothing). The original would also take a list of
  pairs; nothing sends one.
* **Text.** `keyOf` folds case with the table in `casefold.txt` (the full folding: `ß` = `ss`,
  `İ` = `i̇`), white space is the Unicode set of `Values.isSpace`, cuts (`64`, `120`, `500`,
  `2000`) count characters, not UTF-16 units. `nextLabel` reads digits of any script
  (`PLT-٣٤` counts as 34) and numbers of any length.
* **Exports** use `unitAssignments` (`<line id>#<n>`, numbered pallet by pallet in the order
  of the pallet list), `orderRows`, `views`; all return fresh lists, but the views share
  `exception`, `loaded`, `origin` and the base values with the project: copy before changing.
