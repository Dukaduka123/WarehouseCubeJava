# Core notes: Planner, Checks, Presets, Values

What `com.warehousecube.core` offers so far and what to watch for when building on it (the
warehouse rules, pallet building, load planning, import, storage, exports, the API layer).
Everything works on documents (`Map<String, Object>` / `List<Object>` with `Long`, `Double`,
`String`, `Boolean`, `null`) as the porting guide describes.

## Presets (`website_presets.py`)

Constants, all **unmodifiable** (take `Py.deepCopy` / `new LinkedHashMap<>(...)` before editing):

| Constant | Type |
|---|---|
| `IN`, `LB` | `double` |
| `TRAILER_PRESETS`, `FREIGHT_TYPES`, `ROTATIONS`, `MODES` | `List<Map<String, Object>>` |
| `PRESET_KEYS` | `List<String>` |
| `PRESETS_BY_KEY` | `Map<String, Map<String, Object>>` (same row objects as `TRAILER_PRESETS`) |

Preset rows: `key, label, native_units, length_cm, width_cm, height_cm, door_width_cm,
door_height_cm, max_payload_kg, front_support_cm, rear_support_cm, axle_count, note`. All sizes
are `Double`, `axle_count` is `Long` or null, the supports are `Double` or null.

## Planner (`planner.py`)

### Exceptions and callbacks

* `Planner.PlanError extends IllegalArgumentException` (the original's `PlanError(ValueError)`;
  the engine's refusals are plain `IllegalArgumentException`). **Catch `PlanError` before
  `IllegalArgumentException`** where the two are treated differently, and remember that
  `NumberFormatException` is an `IllegalArgumentException` too.
* `Planner.Progress` — `void accept(Map<String, Object> event)` with `stage` (text), `fraction`
  (`Double`, 0.0 to 1.0), `plan` (the best checked plan when it changed, else null).

### Constants

Public: `INF`, `FREIGHT_TYPE_KEYS`, `ROTATION_KEYS`, `AXES`, `STRUCTURE_KINDS`, `SEARCH_MODES`
(`time_limit_s` is a `Long`), `SEARCH_MODE_KEYS`, `OBJECTIVES`, `DEFAULT_SETTINGS`,
`MAX_TIME_LIMIT_S` (`long`), `UNPLACED_REASONS` (`Map<String, String>`), `TRUCK_DEFAULTS`,
`LINE_DEFAULTS`, `MAX_DIMENSION_CM`, `MAX_WEIGHT_KG` (`double`), `MAX_UNITS_PER_LINE`, `MAX_UNITS`
(`long`).

Package-private (the original's underscore names): `TRUCK_NUMBERS`, `STRUCTURE_NUMBERS`,
`TRUCK_LABELS`, `HASH_LINE_FIELDS`, `HASH_TRUCK_FIELDS`, `CHECKS` (a list of
`Planner.Check(key, label, codes)`).

All of them are unmodifiable. `DEFAULT_SETTINGS`, `TRUCK_DEFAULTS` and `LINE_DEFAULTS` hold
`null` values, so use `containsKey`, not `get(...) != null`, to ask whether a key belongs.

### Methods

```java
static Double num(Object value)                              // package-private: _num(value)
static Object num(Object value, Object otherwise)            // _num(value, default): the default comes back as it is
static Map<String, Object> rawMap(Object v)                  // package-private: "x or {}" for a document; null for nothing

public static Map<String, Object> normalizeSettings(Map<String, Object> raw)     // raw may be null
public static double timeBudget(Map<String, Object> settings)
public static PackOptions packOptions(Map<String, Object> settings)
public static PackOptions packOptions(Map<String, Object> settings, String mode, Double timeLimit)

public static Map<String, Object> normalizeTruck(Map<String, Object> raw)        // raw may be null
public static List<Map<String, Object>> truckProblems(Map<String, Object> t)     // [{field, message}]
public static Truck effectiveTruck(Map<String, Object> t)

public static String newLineId()                                                 // "f-" + 10 hex
public static Map<String, Object> normalizeLine(Map<String, Object> raw)         // raw may be null
public static List<Map<String, Object>> lineProblems(Map<String, Object> line)   // [{line_id, field, severity, message}]
public static boolean plannable(Map<String, Object> line)
public static Map<String, Object> linesSummary(List<Map<String, Object>> lines)
public static DuplicateKey duplicateKey(Map<String, Object> line)
public static ItemType lineToItem(Map<String, Object> line, Map<String, Object> settings)
public static String inputHash(List<Map<String, Object>> trucks, List<Map<String, Object>> lines,
                               Map<String, Object> settings)
static String sha1(String text)                                                  // package-private helper

static List<Placement> placementsFromRows(List<Map<String, Object>> rows, List<ItemType> items)
public static String refineReason(String reason, Map<String, Object> line, Truck truck)
public static Map<String, Object> buildPlan(truckDict, lines, settings, rows, unplaced)
public static Map<String, Object> buildPlan(truckDict, lines, settings, rows, unplaced,
        String strategy, double runtimeS, long variantsRun, long variantsTotal, List<String> notes,
        long loadNumber, boolean edited, List<Object> offsets, String hashValue, Object planId,
        String searchLabel)

static Rows rowsOf(PackResult res, List<Integer> lineMap)                        // record Rows(rows, left)
static void renumberUnits(List<Map<String, Object>> rows, int kept)
public static List<Stage> planStages(Map<String, Object> settings)               // record Stage(kind, mode, seconds)
public static Map<String, Object> planTruck(truckDict, lines, settings)
public static Map<String, Object> planTruck(truckDict, lines, settings, Progress progress,
        long loadNumber, List<Object> offsets, String hashValue, String truckLabel,
        List<Map<String, Object>> keepRows, long seed)
public static Map<String, Object> checkPlan(Map<String, Object> plan)
public static List<Map<String, Object>> orientations(Map<String, Object> plan, long lineIndex)
```

Defaults of the long forms, where a caller of the original leaves a keyword out: `strategy ""`,
`runtimeS 0.0`, `variantsRun 0`, `variantsTotal 0`, `notes null`, `loadNumber 1`, `edited false`,
`offsets null`, `hashValue ""`, `planId null` (a new `"p-" + 10 hex`), `searchLabel null`;
`progress null`, `truckLabel ""`, `keepRows null`, `seed 20240601`.

Records: `Planner.DuplicateKey(sku, orderNumber, destination, deliveryStop)` (equal by value: a
stop of 1 and of 1.0 are the same; `toList()` gives the four parts), `Planner.Check`,
`Planner.Stage`, `Planner.Rows`.

### What the documents look like

* **Settings** (after `normalizeSettings`): the keys of `DEFAULT_SETTINGS` in that order.
  `time_limit_s`, `reach_limit_cm`, `weight_guard_ratio` are `Double` or null, `min_support` a
  `Double`, `max_trucks` a `Long` (1 to 200), the five switches `Boolean`, `stack_rules` a new
  list of `{lower, upper, allowed}`. `mode`, `objective`, `planning` are checked;
  `auto_truck_id` is passed through untouched, whatever it is.
* **Truck** (after `normalizeTruck`): the keys of `TRUCK_DEFAULTS` in that order. Every number is
  a `Double` or null (text that is not a number becomes null), the two clearances are never null
  (0.0), `axle_count` is a `Long` or null, `id`/`name`/`note` are text, `preset` is passed through
  untouched. Structure rows: `name, kind, bears_load, is_floor, x_cm, y_cm, z_cm, length_cm,
  width_cm, height_cm, max_load_kg`.
* **Line** (after `normalizeLine`): the keys of `LINE_DEFAULTS` in that order. Sizes, weight and
  the two limits are `Double` or null; **a weight of 0 becomes null** (not known).
  `quantity`, `max_stack`, `delivery_stop`, `priority`, `source_row` are a `Long` when the value is
  whole, a **`Double` when it is not** (2.5 stays 2.5 and `lineProblems` reports it), null when
  unreadable; `priority` is never null. `qty_packed` is a `Long` between 0 and the quantity.
  Texts are stripped. An empty `id` gets a new random one, so **two normalizations of a line
  without id differ**. `allowed_up` is a list of one or two axis names, or null.
* **Plan** (`buildPlan`, `planTruck`, `checkPlan`): `id, truck_id, truck, load_number, lines,
  settings, input_hash, unit_offsets, engine_version, valid, edited, placements, unplaced, summary,
  warnings, validation, notes`. `truck`, `lines`, `settings` and `unit_offsets` are **the very
  objects that were passed in**, not copies.

## Checks (`checks.py`)

```java
public static final double TOL = 1e-3;
public static Set<Checks.Size> allowedSizes(Map<String, Object> line)      // record Size(l, w, h)
public static List<Checks.Pair> overlaps(List<double[]> boxes)             // boxes {x1, y1, z1, x2, y2, z2}; record Pair(first, second), at most 1000
public static List<Map<String, Object>> inspect(Map<String, Object> truckDict, Truck truck,
        List<Map<String, Object>> lines, List<Map<String, Object>> rows, List<Map<String, Object>> unplaced)
```

`inspect` returns `{step, code, message}`; `step` is a `Long`, or null for findings about the
whole plan (`app_count`, `app_payload`).

## Values

`com.warehousecube.core.Values` (public) holds the rules for reading values of any type, which the
other parts need as well:

* `Values.str(v)` — a value inside a message (`'{value}'` in the original): text as it is, `None`,
  `True`, `2.5`, `[1, 'a']`, `{'k': 1}`. `Values.repr(v)` quotes text as well.
* `Values.strip(s)` — strips what the original's `str.strip()` strips (Unicode spaces and the
  separators 0x1C to 0x1F). `String.strip()`/`trim()` differ.
* `Values.toFloat(v)` / `Values.toInt(v)` — the original's `float(v)` / `int(v)`: numbers, truth
  values, and text in the original's number syntax (`" 1_000 "`, `"1e3"`, `"inf"`, other scripts'
  digits; not `"1d"`, not hex). They throw `Values.Refused` (a `RuntimeException`, the original's
  `TypeError`/`ValueError`) and, for an infinite float asked as a whole number or a whole number
  too large for a float, `ArithmeticException` (`OverflowError`, which the original does not catch
  either). `Double.parseDouble` accepts different text; do not use it on input.
* `Values.whole(double)` — `int(f)`: a `Long`, or a `BigInteger` beyond its range.
* `Values.lt/le/gt/ge/eq(a, b)` — comparisons of any two numbers (`Long`, `Double`,
  `BigInteger`, `Boolean`) by value; `Values.add/sub/mul` keep whole numbers whole.
* `Values.sum(Iterable)` — the original's `sum()`: whole numbers add up to a whole number, floats
  with the rounding errors carried along. `Values.round(v, digits)` — `round(v, n)` that leaves a
  whole number whole (`round(0, 3)` is `0`, not `0.0`).
* `Values.dbl(v)`, `Values.isWholeType(v)`, `Values.isWholeValue(v)`, `Values.clampInt(n)`.

`Models.Sum` in the engine is now public (the compensated total of floats).

## Traps

1. **Whole number or float.** `Golden.assertSame` tells them apart and so do project files. In
   particular: `summary.loaded_weight_kg` and `summary.load_length_cm` are the whole number `0` for
   an empty plan and floats otherwise (they are rounded from the engine's figures, which are whole
   for an empty plan); `total_units` and `unplaced_units` take the type of the `count` values in
   the unplaced rows (a count of `3.0` makes them floats); `placements[].unit`, `step`, `line`,
   `on[]` are `Long`; `max_payload_kg` in the summary is the truck's own value.
2. **A plan's `id`, a line's made-up `id`, `summary.runtime_s` and the seconds inside
   `summary.result_statement`** differ from run to run. Nothing else does, as long as the clock
   does not cut a search short.
3. **Time limits.** `planTruck` is deterministic only when every engine stage runs all its
   strategies (`summary.variants_run == summary.variants_total`) and, in Maximum Cube, when the
   stage that tries other loading orders ends at its cap of 200 rounds or by loading everything.
   Reference tests use `time_limit_s` 600 (one stage) or 1500 (Maximum Cube) and assert exactly
   that. The `fraction` of the progress events of that last stage is read off the clock.
4. **`buildPlan` does not validate.** It expects a truck without problems, plannable lines and
   normalized settings. A row whose `line` is outside the list throws
   `IndexOutOfBoundsException`; an unknown `mode` in the settings throws `NoSuchElementException`
   (unless `searchLabel` is given); a truck with a broken structure throws
   `IllegalArgumentException` with the message for the user. `checkPlan` validates first and throws
   `PlanError`.
5. **`lineToItem` and `effectiveTruck` need usable numbers** (a line that is `plannable`, a truck
   whose three sizes are there). The original builds engine objects holding `None` and fails
   later; here `Values.Refused` is thrown at once.
6. **The engine's types are narrower than the original's.** `ItemType.quantity`, `priority`,
   `maxStack`, `stop` and `Placement.unit` are `int`: values beyond the `int` range stop at its
   ends (the original has no bound; `lineProblems` refuses quantities over 100,000 long before),
   and a `max_stack`/`delivery_stop` that is not whole (an error in `lineProblems`) loses its
   fraction. `Truck.equipment` is text: a `preset` that is not text is passed as its text
   (`7` becomes `"7"`). A structure `kind` that is not text is passed as its text as well and is
   then refused by the engine with the same message as in the original.
7. **Not-a-number coordinates.** `checkPlan` lets a `NaN` size through its own tests (as the
   original does: `min(nan, ...) <= 0` is false). The original's engine then fails where it takes
   the whole number of a quotient; this engine takes 0 there and returns a plan full of `NaN`.
   With a `NaN` width both return the same plan. Callers that want a clean refusal must test for
   it themselves; the original does not.
8. **Failures that are not `PlanError`.** Where the original fails with an error it does not
   handle (`AttributeError` on a stack rule that is not a map, `TypeError` on `allowed_up: 5`,
   `KeyError` in `inputHash` on a truck without a key, ...), this code throws some other
   `RuntimeException` (`ClassCastException`, `Values.Refused`, `NoSuchElementException`,
   `ArithmeticException`, `IndexOutOfBoundsException`). The API layer must treat everything that
   is not one of its user errors as the original treats an unexpected exception.
9. **`normalizeX(null)`** gives the defaults, like `normalize_x(None)`. A request field that
   should be a map but is something else must go through the same "nothing counts as empty, a map
   is a map, anything else fails" rule: `Planner.rawMap(value)` (package-private; `checkPlan` and
   `orientations` use it for `truck`, `settings`, `summary` and every line).
10. **Text case.** `duplicateKey` lower-cases with `toLowerCase(Locale.ROOT)`, which agrees with the
    original for the cases tested (German, Turkish dotted I, Greek final sigma).
11. **`inputHash`** is the SHA-1 of `Json.dumps(payload, Json.style().sortKeys())`; it matches the
    original for whole numbers, floats (including exponents, `NaN`, `Infinity`), non-ASCII text
    and nested settings. It depends on `Long` versus `Double` (`250` and `250.0` hash differently),
    so never "tidy" the number types of normalized documents.
12. **`keepRows`** rows may carry whole numbers or floats; the first rows of the resulting plan are
    those rows in order, `locked` true unless the row says otherwise. A kept row whose line is not
    in the list throws `IndexOutOfBoundsException`.

## Reference tests

`parity/make_core_planner_golden.py` writes `src/test/resources/golden/core/planner_*.json`;
`PresetsReferenceTest`, `PlannerReferenceTest`, `ChecksReferenceTest`, `PlannerPlansReferenceTest`
replay them with `Golden.assertSame` at tolerance 0.0, and `PlannerTest` holds the original's
`tests/test_planner.py`. The script explains how it makes sure that no reference plan depends on
the clock.
