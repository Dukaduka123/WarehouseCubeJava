import Foundation

/**
 * Text tables (CSV and similar): finding the encoding, working out what separates the fields,
 * and reading the rows.
 */
enum ImporterCsv {

    // ------------------------------------------------------------------ bytes to text

    // PORT: Java's strict decoders (`CodingErrorAction.REPORT`) are written out here, one for UTF-8 and
    // one for UTF-16: nil for bytes that are not well-formed, whatever the platform. Bytes are a
    // Swift `[UInt8]`, as in the helpers (`jReadBytes`, `jUtf8`).

    /** The text of UTF-8 bytes; nil when they are malformed. */
    private static func strictUtf8(_ data: [UInt8], _ from: Int) -> String? {
        let n = data.count
        var i = from
        while i < n {
            let b: UInt8 = data[i]
            if b < 0x80 {
                i += 1
                continue
            }
            // how many bytes follow, and the range of the first of them: no form longer than
            // needed, no half of a surrogate pair, nothing above U+10FFFF
            var more = 0
            var low: UInt8 = 0x80
            var high: UInt8 = 0xBF
            if b >= 0xC2 && b <= 0xDF {
                more = 1
            } else if b >= 0xE0 && b <= 0xEF {
                more = 2
                if b == 0xE0 {
                    low = 0xA0
                } else if b == 0xED {
                    high = 0x9F
                }
            } else if b >= 0xF0 && b <= 0xF4 {
                more = 3
                if b == 0xF0 {
                    low = 0x90
                } else if b == 0xF4 {
                    high = 0x8F
                }
            } else {
                return nil
            }
            if i + more >= n {
                return nil
            }
            if data[i + 1] < low || data[i + 1] > high {
                return nil
            }
            var k = 2
            while k <= more {
                if data[i + k] < 0x80 || data[i + k] > 0xBF {
                    return nil
                }
                k += 1
            }
            i += more + 1
        }
        return String(decoding: data[from...], as: UTF8.self)
    }

    /** The text of UTF-16 bytes; nil for an odd number of bytes or half of a surrogate pair on its own. */
    private static func strictUtf16(_ data: [UInt8], _ from: Int, _ bigEndian: Bool) -> String? {
        let n = data.count
        if (n - from) % 2 != 0 {
            return nil
        }
        var units: [UInt16] = []
        units.reserveCapacity((n - from) / 2)
        var expectLow = false
        var i = from
        while i < n {
            let first = UInt16(data[i])
            let second = UInt16(data[i + 1])
            let c: UInt16 = bigEndian ? ((first << 8) | second) : ((second << 8) | first)
            let isHigh: Bool = c >= 0xD800 && c <= 0xDBFF
            let isLow: Bool = c >= 0xDC00 && c <= 0xDFFF
            if isLow != expectLow {
                return nil
            }
            expectLow = isHigh
            units.append(c)
            i += 2
        }
        if expectLow {
            return nil
        }
        return String(decoding: units, as: UTF16.self)
    }

    /** Windows-1252 for the bytes 0x80 to 0x9F; five of them stand for no character (0 here). */
    private static let CP1252_HIGH: JList<UInt16> = JList<UInt16>.of(
        0x20AC, 0, 0x201A, 0x0192, 0x201E, 0x2026, 0x2020, 0x2021, 0x02C6, 0x2030, 0x0160, 0x2039, 0x0152, 0, 0x017D, 0,
        0, 0x2018, 0x2019, 0x201C, 0x201D, 0x2022, 0x2013, 0x2014, 0x02DC, 0x2122, 0x0161, 0x203A, 0x0153, 0, 0x017E, 0x0178)

    private static func windows1252(_ data: [UInt8]) -> String? {
        var b: [UInt16] = []
        b.reserveCapacity(data.count)
        for x in data {
            let c = Int(x)
            if c >= 0x80 && c <= 0x9F {
                let mapped: UInt16 = CP1252_HIGH[c - 0x80]
                if mapped == 0 {
                    return nil
                }
                b.append(mapped)
            } else {
                b.append(UInt16(c))
            }
        }
        return String(decoding: b, as: UTF16.self)
    }

    /**
     * The text of a file: UTF-8 (a byte order mark is dropped), else UTF-16 (by its byte order
     * mark, little-endian without one), else Windows-1252. Null when it is none of them.
     */
    static func decode(_ data: [UInt8]) -> String? {
        let bom: Bool = data.count >= 3 && data[0] == 0xEF && data[1] == 0xBB && data[2] == 0xBF
        var text: String? = strictUtf8(data, bom ? 3 : 0)
        if text != nil {
            return text
        }
        if data.count >= 2 && data[0] == 0xFF && data[1] == 0xFE {
            text = strictUtf16(data, 2, false)
        } else if data.count >= 2 && data[0] == 0xFE && data[1] == 0xFF {
            text = strictUtf16(data, 2, true)
        } else {
            text = strictUtf16(data, 0, false)
        }
        if text != nil {
            return text
        }
        return windows1252(data)
    }

    // ------------------------------------------------------------------ the format of a table
    /** How a table is written: what separates fields and what encloses them. */
    final class Dialect {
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
    // group by its name. The same is done in `CsvIo`.
    private static let WORD = ImporterText.WORD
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
    private static let PREFERRED: JList<Int> = JList<Int>.of(44, 9, 59, 32, 58)      // ',', '\t', ';', ' ', ':'

    // PORT: helper. Java's `Pattern.compile(pattern, flags)` for flags that `JPattern` does not know.
    private static func compilePattern(_ pattern: String, _ options: NSRegularExpression.Options) -> NSRegularExpression {
        // PORT: `try!`: a pattern of the program itself; one that Foundation cannot read is a mistake in the port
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

    // PORT: helper. Java's `codePointAt(0)`, which throws for an empty text.
    private static func firstPoint(_ s: String) throws -> Int {
        return try JList<Int>(jCodePoints(s)).getChecked(0)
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
     * Only the characters of `allowed` can be the separator. Null when none can be determined.
     */
    static func sniff(_ sample: String, _ allowed: String) throws -> Dialect? {
        var quotechar = ""
        var doublequote = false
        var delimiter = ""                                   // null and empty are treated the same in Java
        var skipinitialspace = false

        let ns = NSString(string: sample)
        let whole = NSRange(location: 0, length: ns.length)
        var used = false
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
                used = true
                break
            }
        }
        if used {
            // PORT: the keys are single characters of `allowed` and the two quotes, so Swift's way of
            // comparing texts (composed and decomposed letters alike) makes no difference here.
            let quotes = JMap<String, Int>()
            let delims = JMap<String, Int>()
            var spaces = 0
            for m in matches {
                let quote: String = try jNeed(m[0])
                if !quote.isEmpty {
                    quotes.merge(quote, 1) { a, b in a + b }
                }
                guard let key = m[1] else {
                    continue
                }
                if !key.isEmpty && allowed.jContains(key) {
                    delims.merge(key, 1) { a, b in a + b }
                }
                let space: String = try jNeed(m[2])
                if !space.isEmpty {
                    spaces += 1
                }
            }
            quotechar = try jNeed(mostFrequent(quotes))
            var delim: String
            if !delims.isEmpty() {
                delim = try jNeed(mostFrequent(delims))
                skipinitialspace = delims.getOrDefault(delim, 0) == spaces
                if delim == "\n" {       // most likely a file with a single column
                    delim = ""
                }
            } else {
                // there is no separator: it is a single column of quoted data
                delim = ""
                skipinitialspace = false
            }
            // an extra quote between separators means quotes are written twice inside quoted text
            var d = ""
            if !delim.isEmpty {
                d = "\\x{" + jHex(try firstPoint(delim)) + "}"
            }
            let q: String = "\\x{" + jHex(try firstPoint(quotechar)) + "}"
            var pattern: String = "((" + d + ")|^)[^" + WORD + "]*" + q
            pattern += "[^" + d + "\\n]*" + q + "[^" + d
            pattern += "\\n]*" + q + "[^" + WORD + "]*((" + d + ")|$)"
            let twice = compilePattern(pattern, [.anchorsMatchLines, .useUnixLineSeparators])
            doublequote = twice.firstMatch(in: sample, options: [], range: whole) != nil
            delimiter = delim
        }
        if delimiter.isEmpty {
            let guess = try guessDelimiter(sample, allowed)
            delimiter = try Py.s(guess.get(0))
            skipinitialspace = Py.b(guess.get(1))
        }
        if delimiter.isEmpty {
            return nil
        }
        var quotePoint = 34                                  // '"'
        if !quotechar.isEmpty {
            quotePoint = try firstPoint(quotechar)
        }
        return Dialect(try firstPoint(delimiter), quotePoint, doublequote, skipinitialspace)
    }

    /**
     * The separator should occur the same number of times on each row. Because of malformed data
     * it may not, so small variations are allowed: for every character, how often it occurs on
     * each line is tabulated, the most common count is its expected count, and the character
     * that best meets its expectation is the separator. The data is looked at ten lines at a time.
     */
    private static func guessDelimiter(_ sample: String, _ allowed: String) throws -> PyList {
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
                let mode: Int = try jNeed(mostFrequent(items))
                var others = 0
                for item in items.entrySet() {
                    if item.key != mode {
                        others += item.value
                    }
                }
                modes.put(e.key, JList<Int>.of(mode, items.getOrDefault(mode, 0) - others))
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
                        if Double(v[1]) / total >= consistency && allowed.jIndexOf(UInt16(e.key)) >= 0 {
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
            var better = false
            if let t = top {
                if v[0] > t[0] {
                    better = true
                } else if v[0] == t[0] {
                    if v[1] > t[1] {
                        better = true
                    } else if v[1] == t[1] && e.key > delim {
                        better = true
                    }
                }
            } else {
                better = true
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
    final class Reader {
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
            if fieldLen >= ImporterCsv.FIELD_LIMIT {
                throw CsvIo.FormatError("field larger than field limit (" + String(ImporterCsv.FIELD_LIMIT) + ")")
            }
            field.appendCodePoint(c)
            fieldLen += 1
        }

        private func process(_ c: Int) throws {
            // 10 is '\n', 13 is '\r', 32 is ' '
            switch state {
            case .START_RECORD:
                // start of record
                if c == ImporterCsv.EOL {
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
                if c == 10 || c == 13 || c == ImporterCsv.EOL {
                    // save empty field
                    saveField()
                    state = c == ImporterCsv.EOL ? State.START_RECORD : State.EAT_CRNL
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
                if c == 10 || c == 13 || c == ImporterCsv.EOL {
                    // end of line
                    saveField()
                    state = c == ImporterCsv.EOL ? State.START_RECORD : State.EAT_CRNL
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
                if c == ImporterCsv.EOL {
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
                } else if c == 10 || c == 13 || c == ImporterCsv.EOL {
                    // end of line
                    saveField()
                    state = c == ImporterCsv.EOL ? State.START_RECORD : State.EAT_CRNL
                } else {
                    try addChar(c)
                    state = State.IN_FIELD
                }
            case .EAT_CRNL:
                if c == 10 || c == 13 {
                    break
                } else if c == ImporterCsv.EOL {
                    state = State.START_RECORD
                } else {
                    throw CsvIo.FormatError("new-line character seen in unquoted field - do you need to open the "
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
                try process(ImporterCsv.EOL)
            } while state != State.START_RECORD
            return fields
        }
    }
}
