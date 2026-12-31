# Porting the Java program to Swift

The Swift app (`apple/`) is the same program as the Java one (`src/main/java/com/warehousecube`),
for iPhone, iPad and Mac. Everything that is not a screen is ported file by file into the package
`WarehouseCubeKit`, and must give the same results: the reference tests compare against the same
files as the Java tests (`src/test/resources/golden`).

There is no Swift compiler on the Windows PC. The package is built and tested on GitHub
(`.github/workflows/apple.yml`, on every push that touches `apple/`).

## Layout

| Java package | Swift folder |
| --- | --- |
| `util` | `WarehouseCubeKit/Sources/WarehouseCubeKit/Util` |
| `engine` | `.../Engine` |
| `core` | `.../Core` |
| `io` | `.../Io` |
| `app` | `.../App` |
| `ui` (logic only) | `.../Ui` |
| tests | `WarehouseCubeKit/Tests/WarehouseCubeKitTests` |

One Swift file per Java file, with the same name (`Packer.java` becomes `Engine/Packer.swift`).
It is one module: no imports between the folders, only `import Foundation`.

## The rule above all

Port faithfully, line by line: the same types, the same method names, the same order of
statements, the same arithmetic in the same order (floating-point results depend on it), the same
texts of messages. Do not improve, simplify, reorder or leave anything out. Keep the comments
(as `/** ... */` and `//`, without the `{@code}` and `<p>` of Javadoc).

## The logic of the screens

Of the package `ui` only what does not draw is ported, all into the one folder `Ui` (Java's
`ui/lib`, `ui/state`, the `...Model` classes, the data of the 3D views). The screens themselves are
written anew in SwiftUI under `apple/App`; they hold no rules of their own.

- It is one module, so three classes have another name than in Java: `ui.state.Api` is `UiApi`,
  `ui.lib.Instructions` is `UiInstructions`, `ui.wh.Labels` is `WhLabels` (their test classes
  likewise: `UiApiTest`, `WhLabelsTest`).
- `Store.select` (a JavaFX observable) becomes `select(_ selector) -> Selected<T>` with
  `get()` and `listen(_ listener: (T, T) -> Void) -> () -> Void`, called under the same conditions.
- What belongs to the phone link and the measuring card is left out: the app has its own scanner.

## Names and shapes

- A Java class is a `final class` (or `class` when it is extended) with the same name. Fields are
  `var` (or `let` for `final` fields), with the same names. Everything is `public` or internal as
  it comes; do not spend effort on access levels (`private` stays `private`).
- A class with only static members (`final class Models { private Models() {} ... }`) is a
  caseless `enum Models { static ... }`.
- Methods keep their names, and **no parameter has a label**: `func place(_ item: ItemType, _ x: Double) -> Bool`.
  Constructors too: `init(_ step: Int, _ item: ItemType)`.
- A record `record Segregation(String a, String b, String kind, double distance)` is a
  `final class Segregation` with `let` fields and an `init` without labels; where the Java
  calls the accessor `s.a()`, Swift reads the field `s.a`. Give it `equals(_ other:) -> Bool` and
  `hashCode() -> Int` only where the Java relies on them (map keys, `equals`, `contains`,
  `indexOf`); if it is used as a key of a map or member of a set, make it `Hashable`
  (`==` by the fields, `hash(into:)` over the fields).
- A class with its own `equals`/`hashCode` keeps them as methods `equals(_ o: X?) -> Bool` and
  `hashCode() -> Int`, and is made `Hashable` through them when it is a key or a set member.
  `toString()` stays a method `toString() -> String`.
- An interface is a `protocol`; a functional interface or lambda is a closure type.
- An `enum` keeps its case names exactly as they are written in Java (`case MAX_VOLUME`).
- Nested and inner types stay nested, with the same names.
- Constants keep their names (`static let EPS = 1e-6`).
- Overloads that differ only in the number of parameters stay overloads. Do not use default
  parameter values in their place.

## Types

| Java | Swift |
| --- | --- |
| `int`, `long`, `Integer`, `Long`, `short`, `byte` | `Int` (`Int?` when it can be null) |
| `double`, `Double`, `float` | `Double` (`Double?` when it can be null) |
| `boolean` | `Bool` |
| `char` | `UInt16` (a UTF-16 unit); a code point is an `Int` |
| `String` | `String`; `String?` only where the Java really uses null (assigns it, compares with it) |
| `Object` (a document value) | `Any?` |
| `Map<String, Object>` | `PyDict` |
| `List<Object>` | `PyList` (which is `JList<Any?>`) |
| `List<Map<String, Object>>` | `PyList` as well, always; read an element with `try Py.map(l.get(i))`, loop with `for row in try Py.maps(l)` |
| `List<T>`, `ArrayList<T>`, `T[]` (also `int[]`, `double[]`, `boolean[]`) | `JList<T>` |
| `Map<K, V>`, `HashMap`, `LinkedHashMap` | `JMap<K, V>` |
| `Set<T>`, `HashSet`, `LinkedHashSet` | `JSet<T>` |
| `TreeMap`, `TreeSet` | `JTreeMap`, `JTreeSet` |
| `BitSet`, `PriorityQueue`, `StringBuilder` | `JBitSet`, `JPriorityQueue`, `StringBuilder` |
| `Pattern`, `Matcher` | `JPattern`, `JMatcher` |

The collections are classes on purpose: in Java a list handed to a method is the same list, and
the port relies on that. **Never use Swift's `Array`, `Dictionary` or `Set` for a field, a
parameter or a return value**; only what the collection classes hand out for a loop
(`keySet()`, `values()`, `entrySet()`, `items()`, `.a`) is a Swift array, a snapshot.
All of them are in `Util/Collections.swift` and `Util/Java.swift`: **read both files before porting**,
and `Util/Py.swift`, `Util/Json.swift`.

- `new double[n]` is `JList<Double>(repeating: 0.0, count: n)`; `a.length` is `a.length`;
  `a[i]` is `a[i]`. `Arrays.copyOf(a, n)` is `a.copyOf(n, 0.0)`; `a.clone()` is `a.copy()`.
  A two-dimensional array is a `JList<JList<Double>>`.
- `List.of(a, b)`, `Arrays.asList(a, b)` are `JList<T>.of(a, b)`; `List.of()` is `JList<T>()`;
  `new ArrayList<>(other)`, `List.copyOf(other)` are `JList<T>(other)`.
  `Collections.unmodifiableList(x)` / `unmodifiableMap(x)` are just `x`.
- `list.remove(int index)` is `removeAt(i)`; `list.remove(Object)` is `removeValue(v)`;
  `list.add(index, v)` is `insert(index, v)`. `subList(a, b)` gives a new list (see its comment).
- `map.get(k)` gives an optional: `nil` for a missing key. `for (Map.Entry<K, V> e : m.entrySet())`
  is `for e in m.entrySet()` with `e.key`, `e.value`. `e.setValue(v)` is `m.put(e.key, v)`.
- A map or set in Java that is iterated has, in Swift, the order of first insertion. (`HashMap`
  order in Java is another one; where the Java iterates a `HashMap` or `HashSet` and the order
  matters for the result, say so in a `// PORT:` comment.)
- Sorting: `list.sort(cmp)`, `Collections.sort`, `Arrays.sort` are `list.sort { a, b in ... }` with
  a closure that answers an `Int` below zero, zero or above; all are stable, as in Java.
  `Comparator.comparingDouble(f)` is `{ a, b in jCompare(f(a), f(b)) }`. Never use Swift's
  `sort`/`sorted` (not stable in the same way, another comparator shape).
- `Objects.equals(a, b)`: `a == b` for texts and numbers, `jEquals(a, b)` for document values,
  the class's `equals` for objects.

## Numbers and text

Swift's own conversions differ from Java's. Use the helpers of `Util/Java.swift`:

- `(int) x`, `(long) x` of a double: `jInt(x)`, `jLong(x)`. An `int` in a `double` expression
  needs `Double(i)` in Swift; keep the order of the operations.
- `Math.round` is `jRound`; `Math.rint` is `jRint`; `Math.floor`/`ceil` are `x.rounded(.down)`/`(.up)`;
  `Math.abs` is `abs`; `Math.min`/`max` of doubles are `jMin`/`jMax` (of ints `Swift.min`/`Swift.max`);
  `Math.floorDiv`/`floorMod` are `jFloorDiv`/`jFloorMod`; `Math.sqrt` is `x.squareRoot()`;
  `Math.pow` is `pow`; `Math.hypot`, `sin`, `cos`, `atan2` are Foundation's.
  `a % b` of doubles is `a.truncatingRemainder(dividingBy: b)`. `Math.copySign(a, b)` is
  `Double(sign: b.sign, exponent: a.exponent, significand: a.significand)` or simpler by hand.
- Integer arithmetic that overflows on purpose in Java (hashes): `&+`, `&*`, and `jInt32(v)` to
  come back to the 32 bits of an `int`. Everything else is plain `Int` arithmetic.
- `Double.compare`, `Integer.compare`, `Long.compare`, `Boolean.compare`, `String.compareTo` are
  all `jCompare(a, b)`.
- `Double.isNaN(x)` is `x.isNaN`; `Double.POSITIVE_INFINITY` is `Double.infinity`;
  `Double.MIN_VALUE` is `Double.leastNonzeroMagnitude`; `Double.MAX_VALUE` is
  `Double.greatestFiniteMagnitude`; `Integer.MAX_VALUE` is `jIntMax`; `Long.MAX_VALUE` is `Int.max`.
- A double into text (`"" + d`, `String.valueOf(d)`, `sb.append(d)`): `jStr(d)`. **Never** put a
  `Double` into a Swift string interpolation or `String(d)`/`"\(d)"`. Build texts with `+` as the
  Java does: `"a" + jStr(d) + "b"`; an `Int` is `String(n)`.
- `Double.parseDouble`, `Integer.parseInt`, `Long.parseLong` are `try jParseDouble`, `try jParseInt`,
  `try jParseLong` (they throw `NumberFormatException`).
- `String.format`: there is no general port. `%.2f` is `jFixed(x, 2)`; `%02x`/`%04x`/`%x` are
  `jHex(v, width)`; `%03d` is `jPad(v, 3)`; `%s` and `%d` are plain concatenation.
- Texts count in UTF-16 units, as in Java: `s.length()` is `s.jLength()`, `charAt` is `jCharAt`,
  `substring` is `jSubstring`, `indexOf` is `jIndexOf` (-1 when missing), `trim` is `jTrim`,
  `strip` is `jStrip`, `isBlank` is `jIsBlank`, `replace` is `jReplace`, `split` of a plain
  separator is `jSplit` (of a pattern `jSplitPattern`), `matches` is `jMatches`,
  `replaceAll` is `jReplaceAll`, `equalsIgnoreCase` is `jEqualsIgnoreCase`, `startsWith(p, at)` is
  `jStartsWith`, `hashCode` is `jHashCode`. `isEmpty`, `hasPrefix`, `hasSuffix`, `==`,
  `toLowerCase(Locale.ROOT)` is `jToLowerCase()` (never `lowercased()`, which misses the final sigma on
  Linux); `toUpperCase` is Swift's `uppercased()`.
  In a loop over characters take `let u = Array(s.utf16)` once and index that.
  A character literal `'x'` is its number as a `UInt16` (`120`), with the character in a comment,
  or `jChar`-built text when it is appended.
- A loop over code points (`codePointAt`, `Character.charCount`) loops over `jCodePoints(s)`;
  `appendCodePoint`/`Character.toChars` are `jFromCodePoint(c)`.

- `MessageDigest.getInstance("SHA-1")` is `jSha1(bytes)`, `text.getBytes(UTF_8)` is `jUtf8(text)`,
  bytes as hexadecimal are `jHexText(bytes)`; `UUID.randomUUID().toString().replace("-", "")` is
  `jRandomHex()` (`Util/Digest.swift`).

## Documents

`Py` and `Json` are ported (`Util/Py.swift`, `Util/Json.swift`) with one difference: the typed
readers say whether null is allowed.

| Java | Swift, the value must be there | Swift, null stays nil |
| --- | --- | --- |
| `Py.f(v)` | `try Py.f(v)` → `Double` | `try Py.fN(v)` → `Double?` |
| `Py.i(v)` | `try Py.i(v)` → `Int` | `try Py.iN(v)` → `Int?` |
| `Py.s(v)`, `(String) v` | `try Py.s(v)` → `String` | `try Py.sN(v)` → `String?` |
| `Py.map(v)` | `try Py.map(v)` → `PyDict` | `try Py.mapN(v)` |
| `Py.list(v)` | `try Py.list(v)` → `PyList` | `try Py.listN(v)` |
| `Py.maps(v)` | `try Py.maps(v)` → `JList<PyDict>`, to read | `try Py.mapsN(v)` |

Choose by what the Java does with the result: stored in a `Double`/`Long`/`String` that is
compared with null or may stay null → the `N` form; used as a number or handed on where null
would be an error → the plain form. `Py.f(v, 0.0)` and `Py.i(v, 0)` keep their default.
`v instanceof String s` is `if let s = v as? String`; `instanceof Number` is `Py.isNumber(v)`;
`instanceof Boolean` is `v is Bool` (ask for `Bool` before `Int`); `instanceof Map` is
`v is PyDict`; `instanceof List` is `v is PyList`. Whole numbers in documents are `Int`, floats
`Double`: `Long.valueOf(3)` and `3L` put into a document are `3`, a `double` is put as a `Double`.
A value read from a document for a test should go through `jValue(v)` when it may have come from
an optional.

## Exceptions

- Java exception classes exist with the same names (`IllegalArgumentException`,
  `IllegalStateException`, `ArithmeticException`, `NumberFormatException`, `IOException`,
  `UncheckedIOException`, ...), all below `JException` (Java's `RuntimeException`); the message is
  `e.message` or `jMessage(e)`. An own exception class of the program is a subclass of the same
  parent as in Java: `final class PlanError: IllegalArgumentException {}` (the `init(_ message:)`
  is inherited; write an `init` only when the Java one does more).
- `throw new X("...")` is `throw X("...")`.
- **Any function that contains a `try` is marked `throws`**, and so are closures' types where
  needed. **A call of a function of another file of the program is always written with `try`**
  (it may throw now or later; an unneeded `try` is only a warning). Calls of the collection
  classes and of the `j...` helpers need `try` only for those marked `throws` in the helper
  files. Within your own file follow what the function does.
- Where Swift does not allow throwing (a `Hashable`/`Comparable` conformance, a stored-property
  initialiser, a `static let`), and the Java cannot throw there in practice, use `try!` with a
  `// PORT:` comment that says why.
- `catch (RuntimeException e)`, `catch (Exception e)` are `catch let e as JException`.
  **Never write a bare `catch`** that swallows everything: `Py.Stopped` (a search that was told
  to stop) is not a `JException` and must pass through every handler, as Java's `Error` does.
  `catch (X e)` is `catch let e as X`; `catch (A | B e)` is two clauses or
  `catch let e as JException where e is A || e is B`. `finally` is `defer` at the top of the block.
- `Py.perfCounter()` is `try Py.perfCounter()`.
- An index out of range, an integer division by zero or a forced `nil` **stops the whole app** in
  Swift and cannot be caught, where Java throws an exception that the program turns into an error
  message. So wherever the position, divisor or value comes from a document, a file or the caller
  (and the Java does not check it first), read it so that it throws: `try list.getChecked(i)` for
  `list.get(i)`, `Py.map`/`Py.s`/... for a value that must be there,
  `try jNeed(byId.get(id))` for a lookup by an id out of a document (never `byId.get(id)!`), `throw ArithmeticException("/ by zero")`
  for a divisor. Where the index is the program's own (a loop over the list), plain `get`/`[i]` is right.

## What is not there yet

If you need something of the Java library that the helper files do not have, write it in your
own file as a `private` function with a `// PORT: helper` comment and name it in your report, so
that it can be moved to the helpers. Do not change the files under `Util/`.
Mark anything you were not sure of with a `// PORT:` comment at the place.
