import Foundation

/**
 * Numbers as text and documents as JSON, in the exact forms the interface shows and sends.
 *
 * The interface treats every number as a double. A whole number is written without a
 * fraction (`60`, never `60.0`), whatever type carries it, so a document that went through the
 * interface reads the same to the backend as before.
 */
public enum Js {

    /** The shortest text that reads back as the same double: `48`, `47.5`, `1e+21`. */
    public static func str(_ x: Double) -> String {
        if x.isNaN {
            return "NaN"
        }
        if x == 0 {
            return "0"
        }
        if x.isInfinite {
            return x > 0 ? "Infinity" : "-Infinity"
        }
        if x < 0 {
            return "-" + str(-x)
        }
        // shortest digits and decimal exponent
        let parsed: JDigits = jDigits(x)
        var digits: String = ""
        for d in parsed.digits {
            digits += String(d)
        }
        let k: Int = parsed.digits.count
        let n: Int = parsed.exp10 + 1                 // value = 0.digits * 10^n
        let sb = StringBuilder()
        if k <= n && n <= 21 {
            sb.append(digits)
            sb.append("0".jRepeat(n - k))
        } else if 0 < n && n <= 21 {
            sb.append(digits.jSubstring(0, n)).append(".").append(digits.jSubstring(n, k))
        } else if -6 < n && n <= 0 {
            sb.append("0.").append("0".jRepeat(-n)).append(digits)
        } else {
            let e: Int = n - 1
            sb.append(digits.jSubstring(0, 1))
            if k > 1 {
                sb.append(".").append(digits.jSubstring(1, k))
            }
            sb.append("e").append(e < 0 ? "-" : "+").append(String(abs(e)))
        }
        return sb.toString()
    }

    /** A number with exactly `digits` decimals, the exact value rounded half up. */
    public static func toFixed(_ x: Double, _ digits: Int) -> String {
        if x.isNaN {
            return "NaN"
        }
        if x.isInfinite || abs(x) >= 1e21 {
            return str(x)
        }
        if x < 0 {
            return "-" + toFixed(-x, digits)
        }
        return JDecimal(x).setScale(digits, .halfUp).plain()
    }

    /** What `toFixed` wrote, read back as a number. */
    public static func number(_ text: String) throws -> Double {
        return try jParseDouble(text)
    }

    /**
     * A number for reading in the en-US manner: thousands separated by commas, at most
     * `maxDecimals` decimals, no trailing zeros.
     */
    public static func grouped(_ value: Double, _ maxDecimals: Int) -> String {
        if value.isNaN {
            return "NaN"
        }
        if value.isInfinite {
            return value > 0 ? "∞" : "-∞"
        }
        let negative: Bool = value.sign == .minus
        let plain: String = JDecimal(abs(value)).setScale(maxDecimals, .halfUp).plain()
        var whole: String = plain
        var fraction: String = ""
        let dot: Int = plain.jIndexOf(".")
        if dot >= 0 {
            whole = plain.jSubstring(0, dot)
            let u: [UInt16] = Array(plain.jSubstring(dot + 1).utf16)
            var end: Int = u.count
            while end > 0 && u[end - 1] == 48 {                          // '0'
                end -= 1
            }
            fraction = String(decoding: u[0..<end], as: UTF16.self)
        }
        let sb = StringBuilder()
        if negative {
            sb.append("-")
        }
        let length: Int = whole.jLength()
        let first: Int = length % 3
        if first > 0 {
            sb.append(whole.jSubstring(0, first))
        }
        var i: Int = first
        while i < length {
            if i > 0 {
                sb.append(",")
            }
            sb.append(whole.jSubstring(i, i + 3))
            i += 3
        }
        if !fraction.isEmpty {
            sb.append(".").append(fraction)
        }
        return sb.toString()
    }

    /** Is the number a whole one (and finite)? */
    public static func isInteger(_ x: Double) -> Bool {
        return !x.isNaN && !x.isInfinite && x.rounded(.down) == x
    }

    /** Rounding to the nearest whole number, halves toward positive infinity. */
    public static func round(_ x: Double) -> Double {
        if x.isNaN || x.isInfinite {
            return x
        }
        let r: Double = x.rounded(.down)
        return x - r >= 0.5 ? r + 1.0 : r
    }

    /** The characters that count as white space when text is trimmed or split. */
    // PORT: Java's `\s` knows the white space of ASCII only, Foundation's more: so it is spelled out.
    public static let WS: String =
        "[ \\t\\n\\u000b\\f\\r\\u00a0\\u1680\\u2000-\\u200a\\u2028\\u2029\\u202f\\u205f\\u3000\\ufeff]"

    static func isSpace(_ c: UInt16) -> Bool {
        if c == 0x20 || (c >= 0x09 && c <= 0x0d) || c == 0xa0 || c == 0x1680 {
            return true
        }
        if c >= 0x2000 && c <= 0x200a {
            return true
        }
        return c == 0x2028 || c == 0x2029 || c == 0x202f || c == 0x205f || c == 0x3000 || c == 0xfeff
    }

    /** Text without the white space at its ends (no-break spaces included). Null is the empty text. */
    public static func trim(_ s: String?) -> String {
        guard let text = s else {
            return ""
        }
        let u: [UInt16] = Array(text.utf16)
        var a: Int = 0
        var b: Int = u.count
        while a < b && isSpace(u[a]) {
            a += 1
        }
        while b > a && isSpace(u[b - 1]) {
            b -= 1
        }
        return String(decoding: u[a..<b], as: UTF16.self)
    }

    // ------------------------------------------------------------------ JSON

    /**
     * A document as compact JSON: keys in their order, whole numbers without a fraction, text
     * outside ASCII as it is. Two documents are the same record exactly when this text is equal.
     */
    public static func stringify(_ value: Any?) -> String {
        let sb = StringBuilder()
        write(sb, value)
        return sb.toString()
    }

    private static func write(_ sb: StringBuilder, _ value: Any?) {
        guard let v = jValue(value) else {
            sb.append("null")
            return
        }
        if let s = v as? String {
            quote(sb, s)
        } else if let b = v as? Bool {
            sb.append(b ? "true" : "false")
        } else if let n = v as? Int {
            sb.append(String(n))
        } else if let d = v as? Double {
            sb.append(d.isNaN || d.isInfinite ? "null" : str(d))
        } else if let n = v as? JBigInt {
            sb.append(n.text)
        } else if let m = v as? PyDict {
            sb.append("{")
            var first: Bool = true
            for e in m.entrySet() {
                if !first {
                    sb.append(",")
                }
                first = false
                quote(sb, e.key)
                sb.append(":")
                write(sb, e.value)
            }
            sb.append("}")
        } else if let m = v as? AnyJMap {
            sb.append("{")
            var first: Bool = true
            for k in m.anyKeys() {
                if !first {
                    sb.append(",")
                }
                first = false
                quote(sb, jStr(k.base as Any?))
                sb.append(":")
                write(sb, m.anyGet(k))
            }
            sb.append("}")
        } else if let l = v as? AnyJList {
            sb.append("[")
            var first: Bool = true
            for x in l.anyItems() {
                if !first {
                    sb.append(",")
                }
                first = false
                write(sb, x)
            }
            sb.append("]")
        } else {
            quote(sb, jStr(v as Any?))
        }
    }

    // PORT: half of a surrogate pair, which Java writes as an escape, cannot be in a Swift text.
    private static func quote(_ sb: StringBuilder, _ s: String) {
        sb.append("\"")
        for c in s.utf16 {
            switch c {
            case 34:                                                     // '"'
                sb.append("\\\"")
            case 92:                                                     // '\\'
                sb.append("\\\\")
            case 8:
                sb.append("\\b")
            case 12:
                sb.append("\\f")
            case 10:
                sb.append("\\n")
            case 13:
                sb.append("\\r")
            case 9:
                sb.append("\\t")
            default:
                if c < 0x20 {
                    sb.append("\\u" + jHex(Int(c), 4))
                } else {
                    sb.append(c)
                }
            }
        }
        sb.append("\"")
    }

    /**
     * JSON text as a document: objects are ordered maps, arrays are lists, whole numbers are
     * `Int` and the others `Double`. Keys that are whole numbers come first, in ascending
     * order, then the others as written.
     */
    public static func parse(_ text: String) throws -> Any? {
        return try order(Json.loads(text))
    }

    private static func order(_ v: Any?) throws -> Any? {
        if let m = v as? PyDict {
            let out = PyDict()
            let numeric = JList<String>()
            for k in m.keySet() {
                if isIndex(k) {
                    numeric.add(k)
                }
            }
            if !numeric.isEmpty() {
                try numeric.sort { a, b in try jCompare(jParseLong(a), jParseLong(b)) }
                for k in numeric {
                    out.put(k, try order(m.get(k)))
                }
            }
            for e in m.entrySet() {
                if !isIndex(e.key) {
                    out.put(e.key, try order(e.value))
                }
            }
            return out
        }
        if let l = v as? PyList {
            let out = PyList()
            for x in l {
                out.add(try order(x))
            }
            return out
        }
        return v
    }

    private static func isIndex(_ k: String) -> Bool {
        let u: [UInt8] = Array(k.utf8)
        let n: Int = u.count
        if n == 0 || n > 10 || (n > 1 && u[0] == 48) {                   // '0'
            return false
        }
        var v: Int = 0
        for c in u {
            if c < 48 || c > 57 {
                return false
            }
            v = v * 10 + Int(c) - 48
        }
        return v < 4294967295
    }
}
