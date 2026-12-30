import Foundation

/**
 * CSV helpers of the engine: read an item list, write a loading plan.
 *
 * The item format of the first version (`id,name,length,width,height,quantity,rotatable`)
 * is read unchanged. Sizes are centimetres and weights kilograms here; the application has its
 * own importer with column mapping and unit conversion.
 */
public enum CsvIo {

    public static let TRUE_WORDS: JSet<String> = JSet<String>.of("1", "y", "yes", "true", "t", "x", "on")
    public static let FALSE_WORDS: JSet<String> = JSet<String>.of("0", "n", "no", "false", "f", "", "off")

    public static let ALIASES: JMap<String, JList<String>> = {
        let a = JMap<String, JList<String>>()
        a.put("item_id", JList<String>.of("id", "item_id", "sku", "code", "item id", "item no", "item number", "part",
                "part number"))
        a.put("name", JList<String>.of("name", "product", "product name", "item", "item name", "title"))
        a.put("length", JList<String>.of("length", "length_cm", "l", "len", "length (cm)", "length_in", "length (in)", "depth"))
        a.put("width", JList<String>.of("width", "width_cm", "w", "width (cm)", "width_in", "width (in)"))
        a.put("height", JList<String>.of("height", "height_cm", "h", "height (cm)", "height_in", "height (in)"))
        a.put("weight", JList<String>.of("weight", "weight_kg", "kg", "mass", "weight (kg)", "weight_lb", "weight (lb)", "lb",
                "lbs", "unit weight", "weight per unit"))
        a.put("quantity", JList<String>.of("quantity", "qty", "count", "available", "units", "pieces", "pcs"))
        a.put("rotatable", JList<String>.of("rotatable", "can_rotate", "rotate"))
        a.put("stackable", JList<String>.of("stackable", "can_stack", "stack"))
        a.put("priority", JList<String>.of("priority", "prio", "loading priority"))
        a.put("rotation", JList<String>.of("rotation", "orientation", "rotation rule"))
        a.put("freight_type", JList<String>.of("type", "freight_type", "freight type", "shape", "category"))
        a.put("fragile", JList<String>.of("fragile"))
        a.put("max_stack", JList<String>.of("max_stack", "max stack", "stack height", "max stacking height", "max tiers",
                "stack limit"))
        a.put("max_load", JList<String>.of("max_load", "max load", "max supported weight", "max_load_kg", "top load",
                "load bearing"))
        a.put("stop", JList<String>.of("stop", "delivery stop", "delivery_stop", "drop", "stop number"))
        a.put("destination", JList<String>.of("destination", "dest", "consignee", "ship to"))
        return a
    }()

    /** The file could not be used. `errors` lists every problem as {row, field, message}. */
    public final class CsvError: IllegalArgumentException {
        public let errors: PyList

        public init(_ errors: PyList) {
            self.errors = errors
            super.init(CsvError.summary(errors), nil)
        }

        private static func summary(_ errors: PyList) -> String {
            // PORT: `try!` because a constructor that throws would have to be called with `try` at
            // every `throw`; the list holds documents only, so reading the first one cannot fail.
            let first = try! Py.map(errors.get(0))
            var `where` = ""
            if Py.truthy(first.get("row")) {
                `where` = "row " + Py.str(first.get("row")) + ", "
            }
            var more = ""
            if errors.size() > 1 {
                more = " (and " + String(errors.size() - 1) + " more)"
            }
            return `where` + jStr(first.get("field")) + ": " + jStr(first.get("message")) + more
        }
    }

    /** The text is not a table that can be read: a line break inside a field that is not quoted, or a field too long. */
    public final class FormatError: JException {
    }

    /** Long freight: the longest side is at least 150 cm and three times the next. */
    public static func guessLong(_ length: Double, _ width: Double, _ height: Double) -> Bool {
        let d = JList<Double>.of(length, width, height)
        d.sort()
        return d[2] >= 150.0 && d[2] >= 3.0 * d[1]
    }

    // ------------------------------------------------------------------ text
    static func isSpace(_ c: Int) -> Bool {
        if (c >= 0x09 && c <= 0x0D) || (c >= 0x1C && c <= 0x20) || c == 0x85 || c == 0xA0 || c == 0x1680 {
            return true
        }
        if (c >= 0x2000 && c <= 0x200A) || c == 0x2028 || c == 0x2029 || c == 0x202F || c == 0x205F {
            return true
        }
        return c == 0x3000
    }

    /** The text without the white space at its ends. */
    static func strip(_ s: String) -> String {
        // PORT: the Java walks the text in UTF-16 units, a code point at a time; here it is walked
        // as a list of code points (a Swift text has no half of a surrogate pair on its own).
        let cps = Array(s.unicodeScalars)
        var start = 0
        var end = cps.count
        while start < end {
            let c = Int(cps[start].value)
            if !isSpace(c) {
                break
            }
            start += 1
        }
        while end > start {
            let c = Int(cps[end - 1].value)
            if !isSpace(c) {
                break
            }
            end -= 1
        }
        return textOfScalars(cps[start..<end])
    }

    // PORT: helper. The text made of some code points (Java's `substring` between two places that
    // were found by walking code points).
    private static func textOfScalars<S: Sequence>(_ scalars: S) -> String where S.Element == Unicode.Scalar {
        var view = String.UnicodeScalarView()
        view.append(contentsOf: scalars)
        return String(view)
    }

    static func lower(_ s: String) -> String {
        // PORT: Java's `toLowerCase(Locale.ROOT)` writes a capital sigma at the end of a word as the
        // final sigma; Swift's `lowercased()` may not. Column names and the words read here are not
        // touched by that.
        return s.lowercased()
    }

    private static func printable(_ c: Int) -> Bool {
        switch jCharType(c) {
        case .control, .format, .surrogate, .privateUse, .unassigned, .lineSeparator, .paragraphSeparator:
            return false
        case .spaceSeparator:
            return c == 32                                   // ' '
        default:
            return true
        }
    }

    /** A text in quotes, the way messages show it: characters that cannot be seen are written as escapes. */
    static func quoted(_ s: String) -> String {
        // 39 is ', 34 is "
        var q: UInt16 = 39
        if s.jIndexOf("'") >= 0 && s.jIndexOf("\"") < 0 {
            q = 34
        }
        let b = StringBuilder().append(q)
        for c in jCodePoints(s) {
            if c == Int(q) || c == 92 {                      // '\\'
                b.append(UInt16(92)).appendCodePoint(c)
            } else if c == 9 {                               // '\t'
                b.append("\\t")
            } else if c == 10 {                              // '\n'
                b.append("\\n")
            } else if c == 13 {                              // '\r'
                b.append("\\r")
            } else if c < 32 || c == 0x7F {
                b.append("\\x" + jHex(c, 2))
            } else if c < 0x7F || printable(c) {
                b.appendCodePoint(c)
            } else if c <= 0xFF {
                b.append("\\x" + jHex(c, 2))
            } else if c <= 0xFFFF {
                b.append("\\u" + jHex(c, 4))
            } else {
                b.append("\\U" + jHex(c, 8))
            }
        }
        return b.append(q).toString()
    }

    private static func quotedList(_ values: JList<String>) -> String {
        let parts = JList<String>()
        for v in values {
            parts.add(quoted(v))
        }
        return "[" + jJoin(", ", parts) + "]"
    }

    // ------------------------------------------------------------------ numbers and flags
    private static func notAFloat(_ s: String) -> NumberFormatException {
        return NumberFormatException("could not convert string to float: " + quoted(s))
    }

    /** The number a text spells in plain decimal notation (`12`, `-1.5`, `2e3`, `1_000`). */
    static func toFloat(_ s: String) throws -> Double {
        let ascii = StringBuilder()
        for c in jCodePoints(s) {
            if c < 0x80 {
                ascii.append(UInt16(c))
            } else if jCharType(c) == .decimalNumber {
                ascii.append(UInt16(48 + jDigit(c, 10)))     // '0'
            } else {
                throw notAFloat(s)
            }
        }
        // a single underscore may stand between two digits
        let plain = StringBuilder()
        var prev: UInt16 = 0                                 // '\0'
        for i in 0..<ascii.length() {
            let c: UInt16 = ascii.charAt(i)
            if c == 95 {                                     // '_'
                if !(prev >= 48 && prev <= 57) {             // '0' ... '9'
                    throw notAFloat(s)
                }
            } else {
                plain.append(c)
                if prev == 95 && !(c >= 48 && c <= 57) {
                    throw notAFloat(s)
                }
            }
            prev = c
        }
        if prev == 95 {
            throw notAFloat(s)
        }
        let t = plain.toString()
        let u = Array(t.utf16)
        var i = 0
        let n = u.count
        var negative = false
        if i < n && (u[i] == 43 || u[i] == 45) {             // '+', '-'
            negative = u[i] == 45
            i += 1
        }
        let word = t.jSubstring(i).lowercased()
        if word == "inf" || word == "infinity" {
            return negative ? -Double.infinity : Double.infinity
        }
        if word == "nan" {
            return Double.nan
        }
        var digits = 0
        while i < n && jIsDigit(u[i]) {
            i += 1
            digits += 1
        }
        if i < n && u[i] == 46 {                             // '.'
            i += 1
            while i < n && jIsDigit(u[i]) {
                i += 1
                digits += 1
            }
        }
        if digits == 0 {
            throw notAFloat(s)
        }
        if i < n && (u[i] == 101 || u[i] == 69) {            // 'e', 'E'
            i += 1
            if i < n && (u[i] == 43 || u[i] == 45) {
                i += 1
            }
            var exp = 0
            while i < n && jIsDigit(u[i]) {
                i += 1
                exp += 1
            }
            if exp == 0 {
                throw notAFloat(s)
            }
        }
        if i != n {
            throw notAFloat(s)
        }
        return try jParseDouble(t)
    }

    /** '1.5', '1,5' and '1 234,5' all work. Throws `NumberFormatException` otherwise. */
    public static func parseNumber(_ text: String) throws -> Double {
        var s = strip(text).jReplace(" ", "").jReplace("\u{00a0}", "")
        if s.jContains(",") && s.jContains(".") {
            // the last separator is the decimal mark
            if s.jLastIndexOf(",") > s.jLastIndexOf(".") {
                s = s.jReplace(".", "").jReplace(",", ".")
            } else {
                s = s.jReplace(",", "")
            }
        } else if s.jContains(",") {
            s = s.jReplace(",", ".")
        }
        let v = try toFloat(s)
        if v.isNaN || v == Double.infinity || v == -Double.infinity {
            throw NumberFormatException("not a finite number")
        }
        return v
    }

    public static func parseBool(_ text: String, _ otherwise: Bool) throws -> Bool {
        let s = lower(strip(text))
        if s.isEmpty {
            return otherwise
        }
        if TRUE_WORDS.contains(s) {
            return true
        }
        if FALSE_WORDS.contains(s) {
            return false
        }
        throw IllegalArgumentException("expected yes or no")
    }

    // ------------------------------------------------------------------ the format of a table
    /** How a table is written: what separates fields and what encloses them. */
    private final class Dialect {
        let delimiter: Int
        let quotechar: Int
        let doublequote: Bool
        let skipinitialspace: Bool

        init(_ delimiter: Int, _ quotechar: Int, _ doublequote: Bool, _ skipinitialspace: Bool) {
            self.delimiter = delimiter
            self.quotechar = quotechar
            self.doublequote = doublequote
            self.skipinitialspace = skipinitialspace
        }

        static let EXCEL = Dialect(44, 34, true, false)      // ',', '"'
    }

    // PORT: the patterns are compiled with Foundation's own class and not with `JPattern`, which
    // has no way to ask for Java's UNIX_LINES (only "\n" ends a line). The names of the groups stay
    // in the patterns (the back references use them); the texts of the groups are taken by their
    // numbers, which `QUOTED_GROUPS` holds, because not every Foundation can ask a match for a
    // group by its name.
    private static let WORD = "\\p{L}\\p{N}_"
    private static let SCAN: NSRegularExpression.Options =
            [.dotMatchesLineSeparators, .anchorsMatchLines, .useUnixLineSeparators]
    private static let DELIM = "(?<delim>[^" + WORD + "\\n\"'])"
    private static let SPACE = "(?<space> ?)"
    private static let QUOTE = "(?<quote>[\"'])"
    /** Text between two identical quotes, with the same character before and after: ,"...", then at an end of a line. */
    private static let QUOTED: JList<NSRegularExpression> = JList<NSRegularExpression>.of(
        compilePattern(DELIM + SPACE + QUOTE + ".*?\\k<quote>\\k<delim>", SCAN),
        compilePattern("(?:^|\\n)" + QUOTE + ".*?\\k<quote>" + DELIM + SPACE, SCAN),
        compilePattern(DELIM + SPACE + QUOTE + ".*?\\k<quote>(?:$|\\n)", SCAN),
        compilePattern("(?:^|\\n)" + QUOTE + ".*?\\k<quote>(?:$|\\n)", SCAN))
    // PORT: for each pattern of `QUOTED`, the numbers of its groups "quote", "delim" and "space"
    // (0: the pattern has no such group).
    private static let QUOTED_GROUPS: JList<JList<Int>> = JList<JList<Int>>.of(
        JList<Int>.of(3, 1, 2),
        JList<Int>.of(1, 2, 3),
        JList<Int>.of(3, 1, 2),
        JList<Int>.of(1, 0, 0))
    private static let ALLOWED = ",;\t"
    private static let PREFERRED: JList<Int> = JList<Int>.of(44, 9, 59, 32, 58)      // ',', '\t', ';', ' ', ':'

    // PORT: helper. Java's `Pattern.compile(pattern, flags)` for flags that `JPattern` does not know.
    private static func compilePattern(_ pattern: String, _ options: NSRegularExpression.Options) -> NSRegularExpression {
        // a pattern of the program itself: one that Foundation cannot read is a mistake in the port
        return try! NSRegularExpression(pattern: pattern, options: options)
    }

    // PORT: helper. Java's `Matcher.group(n)`: the text of a group of a match, nil when the group took no part.
    private static func groupText(_ text: NSString, _ m: NSTextCheckingResult, _ i: Int) -> String? {
        if i >= m.numberOfRanges {
            return nil
        }
        let r = m.range(at: i)
        return r.location == NSNotFound ? nil : text.substring(with: r)
    }

    private static func mostFrequent<K: Hashable>(_ counts: JMap<K, Int>) -> K? {
        var best: K? = nil
        var most = 0
        for e in counts.entrySet() {
            if best == nil || e.value > most {
                best = e.key
                most = e.value
            }
        }
        return best
    }

    private static func count(_ line: String, _ what: String) -> Int {
        var n = 0
        var at = line.jIndexOf(what)
        while at >= 0 {
            n += 1
            at = line.jIndexOf(what, at + what.jLength())
        }
        return n
    }

    private static func spaceAfterEvery(_ firstLine: String, _ delim: Int) -> Bool {
        let d = jFromCodePoint(delim)
        return count(firstLine, d) == count(firstLine, d + " ")
    }

    /**
     * Works out the format of a table from its first part. Looks for text enclosed between two
     * identical quotes which are preceded and followed by the same character (the probable
     * separator); the quote with the most wins, same with the separator. Without quoted text, the
     * separator is the character that occurs the same number of times on (nearly) every line.
     * Null when no separator can be determined.
     */
    private static func sniff(_ sample: String) throws -> Dialect? {
        var quotechar = ""
        var doublequote = false
        var delimiter: String? = nil
        var skipinitialspace = false

        let ns = NSString(string: sample)
        let whole = NSRange(location: 0, length: ns.length)
        var used: NSRegularExpression? = nil
        let matches = JList<JList<String?>>()
        for k in 0..<QUOTED.length {
            let groups = QUOTED_GROUPS[k]
            for m in QUOTED[k].matches(in: sample, options: [], range: whole) {
                let found = JList<String?>()
                found.add(groupText(ns, m, groups[0]))
                found.add(k < 3 ? groupText(ns, m, groups[1]) : nil)
                found.add(k < 3 ? groupText(ns, m, groups[2]) : nil)
                matches.add(found)
            }
            if !matches.isEmpty() {
                used = QUOTED[k]
                break
            }
        }
        if used != nil {
            let quotes = JMap<String, Int>()
            let delims = JMap<String, Int>()
            var spaces = 0
            for m in matches {
                var key: String = m[0]!
                if !key.isEmpty {
                    quotes.merge(key, 1) { a, b in a + b }
                }
                if m[1] == nil {
                    continue
                }
                key = m[1]!
                if !key.isEmpty && ALLOWED.jContains(key) {
                    delims.merge(key, 1) { a, b in a + b }
                }
                if !m[2]!.isEmpty {
                    spaces += 1
                }
            }
            quotechar = mostFrequent(quotes)!
            var delim: String
            if !delims.isEmpty() {
                delim = mostFrequent(delims)!
                skipinitialspace = delims.get(delim)! == spaces
                if delim == "\n" {       // most likely a file with a single column
                    delim = ""
                }
            } else {
                // there is no separator: it is a single column of quoted data
                delim = ""
                skipinitialspace = false
            }
            // an extra quote between separators means quotes are written twice inside quoted text
            let d: String = delim.isEmpty ? "" : "\\x{" + jHex(jCodePoints(delim)[0]) + "}"
            let q: String = "\\x{" + jHex(jCodePoints(quotechar)[0]) + "}"
            var pattern: String = "((" + d + ")|^)[^" + WORD + "]*" + q + "[^" + d + "\\n]*" + q + "[^" + d
            pattern += "\\n]*" + q + "[^" + WORD + "]*((" + d + ")|$)"
            let twice = compilePattern(pattern, [.anchorsMatchLines, .useUnixLineSeparators])
            doublequote = twice.firstMatch(in: sample, options: [], range: whole) != nil
            delimiter = delim
        }
        if delimiter == nil || delimiter!.isEmpty {
            let guess = guessDelimiter(sample)
            delimiter = try Py.s(guess.get(0))
            skipinitialspace = Py.b(guess.get(1))
        }
        if delimiter!.isEmpty {
            return nil
        }
        return Dialect(jCodePoints(delimiter!)[0], quotechar.isEmpty ? 34 : jCodePoints(quotechar)[0], doublequote,
                skipinitialspace)
    }

    /**
     * The separator should occur the same number of times on each row. Because of malformed data
     * it may not, so small variations are allowed: for every character, how often it occurs on
     * each line is tabulated, the most common count is its expected count, and the character
     * that best meets its expectation is the separator. The data is looked at ten lines at a time.
     */
    private static func guessDelimiter(_ sample: String) -> PyList {
        let data = JList<String>()
        for line in sample.jSplit("\n", -1) {
            if !line.isEmpty {
                data.add(line)
            }
        }
        let chunkLength = Swift.min(10, data.size())
        var iteration = 0
        let charFrequency = JMap<Int, JMap<Int, Int>>()
        let modes = JMap<Int, JList<Int>>()
        let delims = JMap<Int, JList<Int>>()
        var start = 0
        var end = chunkLength
        while start < data.size() {
            iteration += 1
            for line in data.subList(start, Swift.min(end, data.size())) {
                let lu = Array(line.utf16)
                for c in 0..<127 {
                    let metaFrequency = charFrequency.computeIfAbsent(c) { _ in JMap<Int, Int>() }
                    // must count even if frequency is 0
                    var freq = 0
                    for i in 0..<lu.count {
                        if Int(lu[i]) == c {
                            freq += 1
                        }
                    }
                    metaFrequency.merge(freq, 1) { a, b in a + b }
                }
            }
            for e in charFrequency.entrySet() {
                let items = e.value
                if items.size() == 1 && items.containsKey(0) {
                    continue
                }
                // the most common count, less how often any other count was seen
                let mode: Int = mostFrequent(items)!
                var others = 0
                for item in items.entrySet() {
                    if item.key != mode {
                        others += item.value
                    }
                }
                modes.put(e.key, JList<Int>.of(mode, items.get(mode)! - others))
            }
            // the possible separators
            let total = Double(Swift.min(chunkLength * iteration, data.size()))
            // (rows of consistent data) / (number of rows) = 100%
            var consistency = 1.0
            // minimum consistency threshold
            let threshold = 0.9
            while delims.isEmpty() && consistency >= threshold {
                for e in modes.entrySet() {
                    let v = e.value
                    if v[0] > 0 && v[1] > 0 {
                        if Double(v[1]) / total >= consistency && ALLOWED.jIndexOf(UInt16(e.key)) >= 0 {
                            delims.put(e.key, v)
                        }
                    }
                }
                consistency -= 0.01
            }
            if delims.size() == 1 {
                let delim = delims.keySet()[0]
                return Py.listOf(jFromCodePoint(delim), spaceAfterEvery(data.get(0), delim))
            }
            // look at the next lines as well
            start = end
            end += chunkLength
        }
        if delims.isEmpty() {
            return Py.listOf("", false)
        }
        // if there is more than one, fall back to a list of preferred separators
        if delims.size() > 1 {
            for d in PREFERRED {
                if delims.containsKey(d) {
                    return Py.listOf(jFromCodePoint(d), spaceAfterEvery(data.get(0), d))
                }
            }
        }
        // nothing else indicates a preference: the character that dominates
        var delim = -1
        var top: JList<Int>? = nil
        for e in delims.entrySet() {
            let v = e.value
            var better = top == nil
            if !better {
                let t = top!
                if v[0] > t[0] {
                    better = true
                } else if v[0] == t[0] {
                    if v[1] > t[1] {
                        better = true
                    } else if v[1] == t[1] && e.key > delim {
                        better = true
                    }
                }
            }
            if better {
                top = v
                delim = e.key
            }
        }
        return Py.listOf(jFromCodePoint(delim), spaceAfterEvery(data.get(0), delim))
    }

    // ------------------------------------------------------------------ reading a table
    private static let FIELD_LIMIT = 131072
    private static let EOL = -2

    private enum State {
        case START_RECORD, START_FIELD, IN_FIELD, IN_QUOTED_FIELD, QUOTE_IN_QUOTED_FIELD, EAT_CRNL
    }

    /** Reads the rows of a table, one at a time. Quoted fields may run over several lines. */
    private final class Reader {
        private let lines = JList<String>()
        private let dialect: Dialect
        private var next = 0
        private var state = State.START_RECORD
        // PORT: null in Java until the first row is asked for; nothing reads it before that.
        private var fields = JList<String>()
        private let field = StringBuilder()
        private var fieldLen = 0

        init(_ text: String, _ dialect: Dialect) {
            self.dialect = dialect
            let u = Array(text.utf16)
            var from = 0
            while from < u.count {
                // text.indexOf('\n', from)
                var nl = -1
                var k = from
                while k < u.count {
                    if u[k] == 10 {
                        nl = k
                        break
                    }
                    k += 1
                }
                let to = nl < 0 ? u.count : nl + 1
                lines.add(String(decoding: u[from..<to], as: UTF16.self))
                from = to
            }
        }

        private func saveField() {
            fields.add(field.toString())
            field.setLength(0)
            fieldLen = 0
        }

        private func addChar(_ c: Int) throws {
            if fieldLen >= CsvIo.FIELD_LIMIT {
                throw FormatError("field larger than field limit (" + String(CsvIo.FIELD_LIMIT) + ")")
            }
            field.appendCodePoint(c)
            fieldLen += 1
        }

        private func process(_ c: Int) throws {
            // 10 is '\n', 13 is '\r', 32 is ' '
            switch state {
            case .START_RECORD:
                // start of record
                if c == CsvIo.EOL {
                    // empty line: an empty row
                    break
                } else if c == 10 || c == 13 {
                    state = State.EAT_CRNL
                    break
                }
                // normal character: handle as the start of a field
                state = State.START_FIELD
                fallthrough
            case .START_FIELD:
                // expecting field
                if c == 10 || c == 13 || c == CsvIo.EOL {
                    // save empty field
                    saveField()
                    state = c == CsvIo.EOL ? State.START_RECORD : State.EAT_CRNL
                } else if c == dialect.quotechar {
                    // start quoted field
                    state = State.IN_QUOTED_FIELD
                } else if c == 32 && dialect.skipinitialspace {
                    // ignore spaces at start of field
                    break
                } else if c == dialect.delimiter {
                    // save empty field
                    saveField()
                } else {
                    // begin new unquoted field
                    try addChar(c)
                    state = State.IN_FIELD
                }
            case .IN_FIELD:
                // in unquoted field
                if c == 10 || c == 13 || c == CsvIo.EOL {
                    // end of line
                    saveField()
                    state = c == CsvIo.EOL ? State.START_RECORD : State.EAT_CRNL
                } else if c == dialect.delimiter {
                    // save field, wait for new field
                    saveField()
                    state = State.START_FIELD
                } else {
                    // normal character: save in field
                    try addChar(c)
                }
            case .IN_QUOTED_FIELD:
                // in quoted field
                if c == CsvIo.EOL {
                    break
                } else if c == dialect.quotechar {
                    if dialect.doublequote {
                        // a quote is written as two quotes
                        state = State.QUOTE_IN_QUOTED_FIELD
                    } else {
                        // end of quote part of field
                        state = State.IN_FIELD
                    }
                } else {
                    // normal character: save in field
                    try addChar(c)
                }
            case .QUOTE_IN_QUOTED_FIELD:
                // seen a quote in a quoted field
                if c == dialect.quotechar {
                    // two quotes are one quote
                    try addChar(c)
                    state = State.IN_QUOTED_FIELD
                } else if c == dialect.delimiter {
                    // save field, wait for new field
                    saveField()
                    state = State.START_FIELD
                } else if c == 10 || c == 13 || c == CsvIo.EOL {
                    // end of line
                    saveField()
                    state = c == CsvIo.EOL ? State.START_RECORD : State.EAT_CRNL
                } else {
                    try addChar(c)
                    state = State.IN_FIELD
                }
            case .EAT_CRNL:
                if c == 10 || c == 13 {
                    break
                } else if c == CsvIo.EOL {
                    state = State.START_RECORD
                } else {
                    throw FormatError("new-line character seen in unquoted field - do you need to open the "
                            + "file in universal-newline mode?")
                }
            // PORT: the Java has a `default` that throws IllegalStateException; in Swift the cases
            // above are all there are.
            }
        }

        /** The next row; null when there are no more. */
        func nextRow() throws -> JList<String>? {
            fields = JList<String>()
            field.setLength(0)
            fieldLen = 0
            state = State.START_RECORD
            repeat {
                if next >= lines.size() {
                    // end of input
                    if fieldLen != 0 || state == State.IN_QUOTED_FIELD {
                        saveField()
                        break
                    }
                    return nil
                }
                let line = lines.get(next)
                next += 1
                for c in jCodePoints(line) {
                    try process(c)
                }
                try process(CsvIo.EOL)
            } while state != State.START_RECORD
            return fields
        }
    }

    /** One data row: its number as a spreadsheet shows it, and its cells by column name. */
    private final class Row {
        let rowNo: Int
        let cells: JMap<String, String?>
        let mapping: JMap<String, String?>
        let errors: PyList

        init(_ rowNo: Int, _ cells: JMap<String, String?>, _ mapping: JMap<String, String?>, _ errors: PyList) {
            self.rowNo = rowNo
            self.cells = cells
            self.mapping = mapping
            self.errors = errors
        }

        func error(_ field: String, _ message: String) {
            errors.add(Py.dict("row", rowNo, "field", field, "message", message))
        }

        func get(_ key: String) -> String {
            return get(key, "")
        }

        func get(_ key: String, _ otherwise: String) -> String {
            let c: String? = mapping.get(key) ?? nil
            var v: String? = nil
            if c != nil && !c!.isEmpty {
                v = cells.get(c!) ?? nil
            }
            if v != nil && !CsvIo.strip(v!).isEmpty {
                return CsvIo.strip(v!)
            }
            return otherwise
        }

        func number(_ key: String, _ otherwise: Double?, _ positive: Bool, _ minimum: Double?) throws -> Double {
            let raw = get(key)
            if raw.isEmpty {
                if otherwise == nil {
                    error(key, "is missing")
                    return 0.0
                }
                return otherwise!
            }
            let v: Double
            do {
                v = try CsvIo.parseNumber(raw)
            } catch is NumberFormatException {
                self.error(key, "'" + raw + "' is not a number")
                return 0.0
            }
            if positive && v <= 0.0 {
                error(key, "must be greater than 0")
            }
            if minimum != nil && v < minimum! {
                error(key, "cannot be less than " + Py.general(minimum!))
            }
            return v
        }

        func flag(_ key: String, _ otherwise: Bool) throws -> Bool {
            do {
                return try CsvIo.parseBool(get(key), otherwise)
            } catch is IllegalArgumentException {
                self.error(key, "'" + get(key) + "' is not yes or no")
                return otherwise
            }
        }

        func whole(_ key: String, _ otherwise: Int, _ minimum: Int?) throws -> Int {
            let v = try number(key, Double(otherwise), false, minimum == nil ? nil : Double(minimum!))
            if v != (v < 0.0 ? v.rounded(.up) : v.rounded(.down)) {
                error(key, "must be a whole number")
            }
            return jInt(v)
        }
    }

    /** The items of a table given as text: a header line, then one item per line. */
    public static func readItemsText(_ text: String) throws -> JList<ItemType> {
        // the first 4096 code points
        let sample = textOfScalars(text.unicodeScalars.prefix(4096))
        var dialect = try sniff(sample)
        if dialect == nil {
            dialect = Dialect.EXCEL
        }
        let reader = Reader(text, dialect!)
        let fieldnames = try reader.nextRow()
        let cols = JMap<String, String>()
        if fieldnames != nil {
            for c in fieldnames! {
                if !c.isEmpty {
                    cols.put(lower(strip(c)), c)
                }
            }
        }

        let mapping = JMap<String, String?>()
        for e in ALIASES.entrySet() {
            var found: String? = nil
            for alias in e.value {
                if cols.containsKey(alias) {
                    found = cols.get(alias)
                    break
                }
            }
            mapping.put(e.key, found)
        }
        let errors = PyList()
        for required in JList<String>.of("length", "width", "height") {
            let column: String? = mapping.get(required) ?? nil
            if column == nil {
                errors.add(Py.dict("row", nil, "field", required,
                        "message", "the file has no '" + required + "' column. Found: "
                                + quotedList(JList<String>(cols.keySet()))))
            }
        }
        if !errors.isEmpty() {
            throw CsvError(errors)
        }

        let items = JList<ItemType>()
        // row 1 is the header, so the first data row is row 2 (as a spreadsheet shows it)
        var rowNo = 1
        while true {
            var cells = try reader.nextRow()
            // lines with nothing on them are not rows
            while cells != nil && cells!.isEmpty() {
                cells = try reader.nextRow()
            }
            if cells == nil {
                break
            }
            rowNo += 1
            let byName = JMap<String, String?>()
            for k in 0..<fieldnames!.size() {
                let cell: String? = k < cells!.size() ? cells!.get(k) : nil
                byName.put(fieldnames!.get(k), cell)
            }
            var blank = true
            for v in byName.values() {
                if v != nil && !strip(v!).isEmpty {
                    blank = false
                    break
                }
            }
            if blank {
                continue
            }
            let row = Row(rowNo, byName, mapping, errors)

            let itemId = row.get("item_id", "ITEM" + String(rowNo - 1))
            let length = try row.number("length", nil, true, nil)
            let width = try row.number("width", nil, true, nil)
            let height = try row.number("height", nil, true, nil)
            var ftype = lower(row.get("freight_type"))
            if ftype == "box" || ftype.isEmpty {
                ftype = guessLong(length, width, height) ? "long" : "carton"
            } else if ftype == "roll" {
                ftype = "irregular"
            } else if !Models.FREIGHT_TYPES.contains(ftype) {
                row.error("freight_type", "'" + ftype + "' is not one of " + jJoin(", ", Models.FREIGHT_TYPES))
                ftype = "carton"
            }
            var rotation: String? = lower(row.get("rotation"))
            if rotation!.isEmpty {
                rotation = nil
            }
            if rotation != nil && !Models.ROTATIONS.contains(rotation!) {
                row.error("rotation", "'" + rotation! + "' is not one of " + jJoin(", ", Models.ROTATIONS))
                rotation = nil
            }
            let maxStack = row.get("max_stack")
            let maxLoad = row.get("max_load")
            let stop = row.get("stop")
            let it = ItemType(itemId, row.get("name", itemId), length, width, height)
            it.weight = try row.number("weight", 0.0, false, 0.0)
            it.quantity = try row.whole("quantity", 1, 0)
            it.rotatable = try row.flag("rotatable", true)
            it.stackable = try row.flag("stackable", true)
            it.priority = try row.whole("priority", 0, nil)
            it.rotation = rotation
            it.freightType = ftype
            it.fragile = try row.flag("fragile", false)
            if !maxStack.isEmpty {
                it.maxStack = try row.whole("max_stack", 0, 1)
            } else {
                it.maxStack = nil
            }
            if !maxLoad.isEmpty {
                it.maxLoad = try row.number("max_load", nil, false, 0.0)
            } else {
                it.maxLoad = nil
            }
            if !stop.isEmpty {
                it.stop = try row.whole("stop", 0, 1)
            } else {
                it.stop = nil
            }
            it.destination = row.get("destination")
            items.add(it)
        }
        if !errors.isEmpty() {
            throw CsvError(errors)
        }
        return items
    }

    // PORT: helper. Java's strict decoder of UTF-8 (`CodingErrorAction.REPORT`): the text of the
    // bytes, nil when they are not well-formed UTF-8. Decoding puts a replacement character where
    // the bytes are malformed, so the text then no longer spells the same bytes.
    private static func decodeUtf8(_ bytes: [UInt8]) -> String? {
        let text = String(decoding: bytes, as: UTF8.self)
        if text.utf8.count != bytes.count {
            return nil
        }
        var i = 0
        for b in text.utf8 {
            if b != bytes[i] {
                return nil
            }
            i += 1
        }
        return text
    }

    /** The items of a CSV file (UTF-8, with or without a byte order mark). */
    public static func readItemsCsv(_ path: String) throws -> JList<ItemType> {
        var text: String
        do {
            let bytes = try jReadBytes(path)
            guard let decoded = decodeUtf8(bytes) else {
                // Java's MalformedInputException, an IOException
                throw IOException("Input length = 1")
            }
            text = decoded
        } catch let e as IOException {
            // PORT: Java's message is the text of the IOException (its class name and message)
            throw UncheckedIOException(e.description, e)
        }
        if text.jStartsWith("\u{feff}") {
            text = text.jSubstring(1)
        }
        return try readItemsText(text)
    }

    // ------------------------------------------------------------------ writing a plan
    public static let PLAN_COLUMNS: JList<String> = JList<String>.of("step", "item_id", "name", "unit", "from_front_cm",
            "from_left_cm", "height_above_floor_cm", "length_cm", "width_cm", "height_cm", "turned",
            // added in the second version
            "weight_kg", "stop", "rests_on_steps", "support_share", "path_from_doors", "instruction")

    /** The rows of a plan file: one per step, then one per freight line that was left behind. */
    public static func planRows(_ result: PackResult) throws -> JList<PyList> {
        let rows = JList<PyList>()
        for p in result.placements {
            let on = JList<String>()
            for s in p.on {
                on.add(String(s))
            }
            // PORT: the Java hands all seventeen values to `Py.listOf` at once; here they are added
            // one after the other, in the same order.
            let row = PyList()
            row.add(p.step)
            row.add(p.item.itemId)
            row.add(p.item.name)
            row.add(p.unit)
            row.add(Py.round(p.x, 1))
            row.add(Py.round(p.y, 1))
            row.add(Py.round(p.z, 1))
            row.add(Py.round(p.l, 2))
            row.add(Py.round(p.w, 2))
            row.add(Py.round(p.h, 2))
            row.add(p.rotated() ? "yes" : "no")
            row.add(p.item.weight)
            if p.item.stop == nil {
                row.add("")
            } else {
                row.add(p.item.stop!)
            }
            row.add(jJoin(" ", on))
            let share: String = try Analysis.percent(p.support)
            row.add(share)
            row.add(p.access)
            let instruction: String = try Instructions.describe(p, result.truck, result.placements)
            row.add(instruction.jReplace("\n", " "))
            rows.add(row)
        }
        for left in result.unplaced {
            let row = Py.listOf("NOT LOADED", left.item.itemId, left.item.name, left.count)
            for _ in 4..<PLAN_COLUMNS.size() {
                row.add("")
            }
            rows.add(row)
        }
        return rows
    }

    // PORT: the Java takes a list of anything (`List<?>`): the names of the columns, which are
    // texts, and the rows, which are document values.
    private static func writeRow(_ out: StringBuilder, _ row: AnyJList) {
        let start = out.length()
        var firstField = true
        for value in row.anyItems() {
            var text: String
            if value == nil {
                text = ""
            } else if let s = value as? String {
                text = s
            } else {
                text = Py.str(value)
            }
            var quote = false
            let cell = StringBuilder()
            for c in Array(text.utf16) {
                if c == 44 || c == 34 || c == 13 || c == 10 {        // ',', '"', '\r', '\n'
                    if c == 34 {
                        cell.append(UInt16(34))
                    }
                    quote = true
                }
                cell.append(c)
            }
            if !firstField {
                out.append(UInt16(44))
            }
            firstField = false
            if quote {
                out.append(UInt16(34)).append(cell).append(UInt16(34))
            } else {
                out.append(cell)
            }
        }
        if row.anyCount > 0 && out.length() == start {
            out.append("\"\"")         // a row of one empty field is written in quotes
        }
        out.append("\r\n")
    }

    /** The plan file as text: a header row, then `planRows`. */
    public static func planText(_ result: PackResult) throws -> String {
        let out = StringBuilder()
        writeRow(out, PLAN_COLUMNS)
        for row in try planRows(result) {
            writeRow(out, row)
        }
        return out.toString()
    }

    /** Writes the plan as a CSV file (UTF-8). */
    public static func writePlanCsv(_ result: PackResult, _ path: String) throws {
        do {
            let text = try planText(result)
            try jWriteBytes(path, jUtf8(text))
        } catch let e as IOException {
            // PORT: Java's message is the text of the IOException (its class name and message)
            throw UncheckedIOException(e.description, e)
        }
    }
}
