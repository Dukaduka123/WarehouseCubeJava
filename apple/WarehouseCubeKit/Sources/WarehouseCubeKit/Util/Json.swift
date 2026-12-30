import Foundation

/**
 * JSON as the original application read and wrote it: the same separators, the same text for
 * floats, the same escapes, and documents that keep the order of their keys.
 */
public enum Json {

    /** Thrown for text that is not JSON. */
    public final class JsonError: JException {
    }

    /** Thrown when a value has no JSON form (NaN or infinity with `allowNan` off). */
    public final class NotRepresentable: JException {
    }

    /** How to write: the options of the reference writer that the application uses. */
    public final class Style {
        var indentBy = -1
        var itemSep = ", "
        var keySep = ": "
        var sorted = false
        var allowNan = true
        var ensureAscii = true

        public init() {
        }

        @discardableResult
        public func indent(_ n: Int) -> Style {
            indentBy = n
            itemSep = ","
            return self
        }

        /** `separators=(",", ":")`. */
        @discardableResult
        public func compact() -> Style {
            itemSep = ","
            keySep = ":"
            return self
        }

        @discardableResult
        public func sortKeys() -> Style {
            sorted = true
            return self
        }

        @discardableResult
        public func noNan() -> Style {
            allowNan = false
            return self
        }
    }

    public static func style() -> Style {
        return Style()
    }

    // ------------------------------------------------------------------------- writing

    /** Default form: `", "` and `": "` separators, one line. */
    public static func dumps(_ value: Any?) throws -> String {
        return try dumps(value, Style())
    }

    public static func dumps(_ value: Any?, _ style: Style) throws -> String {
        let b = StringBuilder()
        try write(b, value, style, 0)
        return b.toString()
    }

    private static func write(_ b: StringBuilder, _ value: Any?, _ st: Style, _ depth: Int) throws {
        guard let v = jValue(value) else {
            b.append("null")
            return
        }
        if let x = v as? Bool {
            b.append(x ? "true" : "false")
        } else if let d = v as? Double {
            if d.isNaN || d.isInfinite {
                if !st.allowNan {
                    throw NotRepresentable("Out of range float values are not JSON compliant")
                }
                b.append(d.isNaN ? "NaN" : d > 0 ? "Infinity" : "-Infinity")
            } else {
                b.append(Py.repr(d))
            }
        } else if let n = v as? Int {
            b.append(String(n))
        } else if let n = v as? JBigInt {
            b.append(n.text)
        } else if let s = v as? String {
            quote(b, s, st.ensureAscii)
        } else if let m = v as? AnyJMap {
            try writeMap(b, m, st, depth)
        } else if let l = v as? AnyJList {
            try writeList(b, l.anyItems(), st, depth)
        } else if let l = v as? [Any?] {
            try writeList(b, l, st, depth)
        } else {
            quote(b, jStr(v), st.ensureAscii)                // default=str
        }
    }

    private static func newline(_ b: StringBuilder, _ st: Style, _ depth: Int) {
        if st.indentBy >= 0 {
            b.append("\n")
            b.append(" ".jRepeat(st.indentBy * depth))
        }
    }

    private static func writeMap(_ b: StringBuilder, _ m: AnyJMap, _ st: Style, _ depth: Int) throws {
        if m.anyCount == 0 {
            b.append("{}")
            return
        }
        var source: [(key: String, value: Any?)] = []
        for k in m.anyKeys() {
            source.append((key: keyText(k.base), value: m.anyGet(k)))
        }
        if st.sorted {
            // keys that have the same text are one key, with the value of the last
            var place: [String: Int] = [:]
            var single: [(key: String, value: Any?)] = []
            for e in source {
                if let at = place[e.key] {
                    single[at] = e
                } else {
                    place[e.key] = single.count
                    single.append(e)
                }
            }
            jSort(&single) { x, y in compareCodePoints(x.key, y.key) }
            source = single
        }
        b.append("{")
        var first = true
        for e in source {
            if !first {
                b.append(st.itemSep)
            }
            first = false
            newline(b, st, depth + 1)
            quote(b, e.key, st.ensureAscii)
            b.append(st.keySep)
            try write(b, e.value, st, depth + 1)
        }
        newline(b, st, depth)
        b.append("}")
    }

    private static func keyText(_ key: Any?) -> String {
        guard let k = jValue(key) else {
            return "null"
        }
        if let x = k as? Bool {
            return x ? "true" : "false"
        }
        if let d = k as? Double {
            return Py.repr(d)
        }
        return jStr(k)
    }

    /** Orders text by code point, as sorted keys are ordered. */
    public static func compareCodePoints(_ a: String, _ b: String) -> Int {
        var i = a.unicodeScalars.makeIterator()
        var j = b.unicodeScalars.makeIterator()
        while true {
            let x = i.next()
            let y = j.next()
            if x == nil || y == nil {
                return x == nil ? (y == nil ? 0 : -1) : 1
            }
            if x!.value != y!.value {
                return x!.value < y!.value ? -1 : 1
            }
        }
    }

    private static func writeList(_ b: StringBuilder, _ l: [Any?], _ st: Style, _ depth: Int) throws {
        b.append("[")
        var first = true
        for x in l {
            if !first {
                b.append(st.itemSep)
            }
            first = false
            newline(b, st, depth + 1)
            try write(b, x, st, depth + 1)
        }
        if first {
            b.append("]")
            return
        }
        newline(b, st, depth)
        b.append("]")
    }

    private static let hex: [UInt16] = Array("0123456789abcdef".utf16)

    private static func quote(_ b: StringBuilder, _ s: String, _ ascii: Bool) {
        b.append(UInt16(34))
        for c in s.utf16 {
            switch c {
            case 34:
                b.append("\\\"")
            case 92:
                b.append("\\\\")
            case 10:
                b.append("\\n")
            case 13:
                b.append("\\r")
            case 9:
                b.append("\\t")
            case 8:
                b.append("\\b")
            case 12:
                b.append("\\f")
            default:
                if c < 0x20 || (ascii && c > 0x7e) {
                    b.append("\\u")
                    b.append(hex[Int(c >> 12) & 15])
                    b.append(hex[Int(c >> 8) & 15])
                    b.append(hex[Int(c >> 4) & 15])
                    b.append(hex[Int(c) & 15])
                } else {
                    b.append(c)
                }
            }
        }
        b.append(UInt16(34))
    }

    // ------------------------------------------------------------------------- reading

    /**
     * Parses JSON text into documents (`PyDict`), lists (`PyList`), `Int`, `Double`, text,
     * booleans and nil. A whole number too large for 64 bits is read as a `JBigInt`.
     */
    public static func loads(_ text: String) throws -> Any? {
        let p = Parser(text)
        p.ws()
        let v = try p.value()
        p.ws()
        if p.pos < p.s.count {
            throw JsonError("Extra data at position " + String(p.pos))
        }
        return v
    }

    private final class Parser {
        let s: [UInt16]
        var pos = 0

        init(_ text: String) {
            s = Array(text.utf16)
        }

        func ws() {
            while pos < s.count {
                let c = s[pos]
                if c == 32 || c == 9 || c == 10 || c == 13 {
                    pos += 1
                } else {
                    break
                }
            }
        }

        func fail(_ what: String) -> JsonError {
            return JsonError(what + " at position " + String(pos))
        }

        func startsWith(_ w: String) -> Bool {
            let u = Array(w.utf16)
            if pos + u.count > s.count {
                return false
            }
            for k in 0..<u.count where s[pos + k] != u[k] {
                return false
            }
            return true
        }

        func isDigit(_ at: Int) -> Bool {
            return at < s.count && s[at] >= 48 && s[at] <= 57
        }

        func value() throws -> Any? {
            if pos >= s.count {
                throw fail("Expecting value")
            }
            let c = s[pos]
            switch c {
            case 123:
                return try object()
            case 91:
                return try array()
            case 34:
                return try string()
            case 116:
                return try word("true", true)
            case 102:
                return try word("false", false)
            case 110:
                return try word("null", nil)
            case 78:
                return try word("NaN", Double.nan)
            case 73:
                return try word("Infinity", Double.infinity)
            default:
                if c == 45 && startsWith("-Infinity") {
                    pos += 9
                    return -Double.infinity
                }
                return try number()
            }
        }

        func word(_ w: String, _ v: Any?) throws -> Any? {
            if !startsWith(w) {
                throw fail("Expecting value")
            }
            pos += w.utf16.count
            return v
        }

        func number() throws -> Any? {
            let start = pos
            if pos < s.count && s[pos] == 45 {
                pos += 1
            }
            let digits = pos
            while isDigit(pos) {
                pos += 1
            }
            if pos == digits {
                pos = start
                throw fail("Expecting value")
            }
            var isFloat = false
            if pos + 1 < s.count && s[pos] == 46 && isDigit(pos + 1) {
                isFloat = true
                pos += 1
                while isDigit(pos) {
                    pos += 1
                }
            }
            if pos < s.count && (s[pos] == 101 || s[pos] == 69) {
                let save = pos
                pos += 1
                if pos < s.count && (s[pos] == 43 || s[pos] == 45) {
                    pos += 1
                }
                if isDigit(pos) {
                    isFloat = true
                    while isDigit(pos) {
                        pos += 1
                    }
                } else {
                    pos = save
                }
            }
            let t = String(decoding: s[start..<pos], as: UTF16.self)
            if isFloat {
                return Double(t) ?? Double.nan
            }
            if let n = Int(t) {
                return n
            }
            return JBigInt(t)
        }

        func hexValue(_ c: UInt16) -> Int {
            if c >= 48 && c <= 57 {
                return Int(c) - 48
            }
            if c >= 97 && c <= 102 {
                return Int(c) - 87
            }
            if c >= 65 && c <= 70 {
                return Int(c) - 55
            }
            return -1
        }

        func string() throws -> String {
            pos += 1
            var b: [UInt16] = []
            while true {
                if pos >= s.count {
                    throw fail("Unterminated string")
                }
                let c = s[pos]
                pos += 1
                if c == 34 {
                    return String(decoding: b, as: UTF16.self)
                }
                if c != 92 {
                    b.append(c)
                    continue
                }
                if pos >= s.count {
                    throw fail("Unterminated string")
                }
                let e = s[pos]
                pos += 1
                switch e {
                case 34:
                    b.append(34)
                case 92:
                    b.append(92)
                case 47:
                    b.append(47)
                case 98:
                    b.append(8)
                case 102:
                    b.append(12)
                case 110:
                    b.append(10)
                case 114:
                    b.append(13)
                case 116:
                    b.append(9)
                case 117:
                    if pos + 4 > s.count {
                        throw fail("Invalid \\u escape")
                    }
                    var v = 0
                    for k in 0..<4 {
                        let h = hexValue(s[pos + k])
                        if h < 0 {
                            throw fail("Invalid \\u escape")
                        }
                        v = v * 16 + h
                    }
                    b.append(UInt16(v))
                    pos += 4
                default:
                    throw fail("Invalid escape")
                }
            }
        }

        func object() throws -> PyDict {
            pos += 1
            let m = PyDict()
            ws()
            if pos < s.count && s[pos] == 125 {
                pos += 1
                return m
            }
            while true {
                ws()
                if pos >= s.count || s[pos] != 34 {
                    throw fail("Expecting property name enclosed in double quotes")
                }
                let k = try string()
                ws()
                if pos >= s.count || s[pos] != 58 {
                    throw fail("Expecting ':' delimiter")
                }
                pos += 1
                ws()
                m.put(k, try value())
                ws()
                if pos < s.count && s[pos] == 44 {
                    pos += 1
                    continue
                }
                if pos < s.count && s[pos] == 125 {
                    pos += 1
                    return m
                }
                throw fail("Expecting ',' delimiter")
            }
        }

        func array() throws -> PyList {
            pos += 1
            let l = PyList()
            ws()
            if pos < s.count && s[pos] == 93 {
                pos += 1
                return l
            }
            while true {
                ws()
                l.add(try value())
                ws()
                if pos < s.count && s[pos] == 44 {
                    pos += 1
                    continue
                }
                if pos < s.count && s[pos] == 93 {
                    pos += 1
                    return l
                }
                throw fail("Expecting ',' delimiter")
            }
        }
    }
}
