# Porting guide

WarehouseCube (this repository) is the Java rewrite of the original WarehouseCubeApp
(Python backend, React interface). The original is the specification: the Java program must
do the same things, with the same results, read and write the same files, and look and
behave the same. This guide fixes the conventions every part of the port follows.

The original lives next to this repository, in `../WarehouseCubeApp`. It is **read-only**:
never edit, commit or build inside it. Its Python can be run (with its own virtual
environment, `../WarehouseCubeApp/.venv/Scripts/python.exe`, and `PYTHONPATH=../WarehouseCubeApp/src`)
to produce reference results.

## Rules

1. **Same behaviour.** Port every function, branch, message text, constant, tolerance and
   tie-break. Do not simplify, reorder, "improve" or drop anything, and add no behaviour.
   When the original iterates a dict or sorts a list, the Java code iterates and sorts in the
   same order (insertion-ordered maps; `List.sort` is stable like the original's sort).
2. **No placeholders.** No `TODO`, stub, mock or "not implemented" in delivered code.
3. **Same texts.** Every user-visible string (messages, errors, labels, report text) is
   copied character for character, including punctuation and plural logic.
4. **Same numbers.** Use `double` where the original uses float and `long`/`int` where it
   uses int, in the same order of operations. Round only where the original rounds, with
   `Py.round`. Never use `float`, `BigDecimal` arithmetic or `Math.round` for application
   figures.
5. **Tested against the original.** Each part comes with tests that replay inputs through
   the original Python and compare the Java result (see *Reference tests*). The original's
   own tests (`../WarehouseCubeApp/tests`, `frontend/src/lib/lib.test.ts`, `frontend/e2e`)
   are ported too.
6. **No attribution to tools or assistants** anywhere: not in code, comments,
   documentation, commit messages or file headers. Do not commit or push; the maintainer
   does that.
7. Comments explain *why* (the rule being implemented), as in the original's docstrings.
   Carry the original docstrings over as Javadoc. Do not mention "Python", "port", "the
   original" in code comments: describe the behaviour itself.

## Layout

```
pom.xml                              Maven build, Java 21, JavaFX 21, Apache POI, OpenPDF, JUnit 5
src/main/java/com/warehousecube/
  util/      Py, PyRandom, Json                    shared arithmetic, text and JSON (done)
  engine/    the packing engine                     <- src/packing/*.py
  core/      Planner, Checks, Presets, Warehouse,   <- src/wcapp/planner.py, checks.py,
             Palletize, LoadPlan                       website_presets.py, warehouse.py, palletize.py, loadplan.py
  io/        Importer, Exports, Storage             <- src/wcapp/importer.py, exports.py, storage.py
  app/       Api, Jobs, Launcher, SelfTest          <- src/wcapp/api.py, jobs.py, app.py
  ui/        the JavaFX interface                   <- frontend/src/**
src/main/resources/com/warehousecube/...            fonts, icons, style sheets, templates
src/test/java/...                                   JUnit 5 tests, same packages
src/test/resources/golden/<part>/*.json             reference results from the original
parity/                                             scripts that produce the reference results
```

Dependencies point one way: `util` <- `engine` <- `core` <- `io` <- `app` <- `ui`.
The interface never reaches around `app.Api`.

## Mapping the code

* One Python module -> one main Java class of the same name in CamelCase
  (`loadplan.py` -> `core.LoadPlan`, `palletize.py` -> `core.Palletize`). Large modules may
  add package-private helper classes next to it.
* A module-level function `some_name(a, b, *, flag=False)` -> `public static` method
  `someName(a, b, flag)` with the parameters in the same order (keyword-only ones last, in
  declaration order). Private helpers (`_name`) become package-private/private `name`.
  Provide overloads for the defaults that callers actually omit.
* Module constants keep their names (`FIT_TOL`, `PALLET_SETTINGS`).
* Exceptions keep their names and messages (`PlanError`, `WarehouseError`,
  `ProjectError`, ...), as unchecked exceptions, with the same inheritance.
* Callbacks (`progress`, `fits`, `trailer_fit`, `stack_pairs`) become functional interfaces.
* Functions that return tuples return a small `record`.

### Documents: maps and lists

Projects, trucks, freight lines, pallets, plans, settings and every API request and
response are JSON documents in the original (dicts and lists). They stay documents:

| Original | Java |
|---|---|
| `dict` | `Map<String, Object>` (always `LinkedHashMap`, insertion order) |
| `list`, `tuple` in a document | `List<Object>` (`ArrayList`) |
| `int` | `Long` |
| `float` | `Double` |
| `str`, `bool`, `None` | `String`, `Boolean`, `null` |

`Py` has the accessors (`Py.map`, `Py.list`, `Py.maps`, `Py.f`, `Py.i`, `Py.s`, `Py.b`,
`Py.truthy`, `Py.or`, `Py.dict(k, v, ...)`, `Py.listOf`, `Py.deepCopy`, `Py.eq`).
Keep the **int/float distinction** of every value exactly as the original produces it
(`len()` and counts are `Long`; `round(x, 2)` is `Double`; `max(0, 1.5)` picks the
original's operand). Project files and API answers must come out the same, `1` versus
`1.0` included.

The engine (`src/packing`) is written with typed dataclasses; `engine` uses typed classes
with the same class and field names (camelCase fields, immutable where the dataclass is
frozen). `dataclasses.replace` becomes a `with...`/copy method.

### Arithmetic and text

* `round(x, n)` -> `Py.round(x, n)`; `round(x)` -> `Py.round(x)`; `//` and `%` ->
  `Py.floorDiv`, `Py.mod` (they differ from Java's `/` and `%` for negatives).
* `f"{x:.2f}"` -> `Py.fixed(x, 2)`; `f"{x:,.1f}"` -> `Py.grouped(x, 1)`; `f"{n:,}"` ->
  `Py.grouped(n)`; `f"{x:g}"` -> `Py.general(x)`; `str(x)`/`f"{x}"` of a float ->
  `Py.repr(x)`, of any document value -> `Py.str(v)`.
* `json.dumps` -> `Json.dumps` with the matching `Json.style()` (`indent(1)`, `compact()`
  for `separators=(",", ":")`, `sortKeys()`, `noNan()`); `json.loads` -> `Json.loads`.
  Hashes (`hashlib.sha1(json.dumps(...))`) must give the same hex digest as the original for
  the same payload.
* `random.Random(seed)` -> `new PyRandom(seed)` (`shuffle`, `random`, `randInt`, `choice`
  give the original's sequences).
* `time.perf_counter()` -> `Py.perfCounter()`.
* `math.inf` -> `Double.POSITIVE_INFINITY`. Float comparisons, `min`/`max` over mixed
  ints and floats, and sort keys (tuples compare element by element) keep their semantics;
  when Python's `min`/`max`/`sorted` meets equal keys it keeps the first, so must the port.
* Text: `str.strip()` strips Unicode whitespace (not just ASCII <= 0x20); `lower()`,
  `casefold()`, `title()` and slicing work on code points. Use `Locale.ROOT` everywhere.
* uuid-based ids keep their shape (`"f-" + 10 hex`), timestamps keep theirs
  (`2026-01-31T12:00:00+00:00`, seconds, UTC).

## Reference tests

For each part, a script in `parity/` (run with the original's Python) drives the original
functions with fixed inputs and writes the inputs and the results to
`src/test/resources/golden/<part>/<name>.json`. A JUnit test feeds the same inputs to the
Java code and compares the whole result with `com.warehousecube.testing.Golden.assertSame`
(deep, order-sensitive for lists, int/float-sensitive, floats equal to 1e-9 relative unless
the test asks for exact equality). Only values that legitimately differ between runs may be
ignored, by key name: random ids, timestamps and run times.

Searches with a time limit are deterministic only when the limit does not cut them short.
Reference cases must therefore be chosen so that the search finishes on its own (small
inputs, generous limits, fixed seeds), in the original and in Java; say so in the test.

Cover: normal cases, every error message, edge cases (empty, zero, missing weights, huge
values), and the scenarios of the original's own tests. A part is finished when its
reference tests pass and `mvn -q -B -DbuildDirectory=target-<part> test` is green.

## Building while others work

Several people work in this tree at once. Always build into your own directory:

```
set JAVA_HOME=<path to JDK 21>
mvn -q -B -DbuildDirectory=target-<part> -Dtest=<YourTests*> -Dsurefire.failIfNoSpecifiedTests=false test
```

Touch only the files of your part. If you need something from another part that does not
exist yet or behaves differently from the original, do not write it yourself and do not
change it: report it. Files of another part that fail to compile can be kept out of your
build with `-Dmaven.main.skip` alternatives only as a last resort; prefer to report.
