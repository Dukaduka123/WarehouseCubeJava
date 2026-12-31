import Foundation

/** Reading values of documents the way the pallet screens need them: what counts as "there", what a number reads as. */
public enum Vals {

    /** Is a value there: not null, not false, not zero, not an empty text. */
    public static func truthy(_ v: Any?) -> Bool {
        guard let x = jValue(v) else {
            return false
        }
        if let b = x as? Bool {
            return b
        }
        if Py.isNumber(x) {
            let n: Double = Py.number(x)
            return n != 0 && !n.isNaN
        }
        if let s = x as? String {
            return !s.isEmpty
        }
        return true
    }

    public static func truthy(_ doc: PyDict?, _ key: String) -> Bool {
        guard let d = doc else {
            return false
        }
        return truthy(d.get(key))
    }

    /** A text of a document; empty when it is not there. */
    public static func str(_ doc: PyDict?, _ key: String) throws -> String {
        guard let d = doc, let v = d.get(key) else {
            return ""
        }
        return try text(v)
    }

    /** A value as it reads inside a sentence: whole numbers without a decimal point. */
    public static func text(_ v: Any?) throws -> String {
        guard let x = jValue(v) else {
            return "null"
        }
        if Py.isNumber(x) {
            return try Js.str(Py.number(x))
        }
        return jStr(x as Any?)
    }

    /** A number of a document, 0 when it is not there. */
    public static func num(_ doc: PyDict?, _ key: String) throws -> Double {
        guard let d = doc else {
            return 0.0
        }
        return try Docs.num(d, key, 0.0)
    }

    /** A whole number of a document, 0 when it is not there. */
    public static func whole(_ doc: PyDict?, _ key: String) throws -> Int {
        return jLong(try num(doc, key))
    }

    /** A text in small letters, for comparing without regard to case. */
    public static func lower(_ s: String?) -> String {
        guard let t = s else {
            return ""
        }
        return t.jToLowerCase()
    }

    /** The key a pallet is found by when its label is typed or scanned. */
    public static func key(_ label: String?) throws -> String {
        return lower(try Js.trim(label ?? ""))
    }

    /** The texts of a list of a document, each as it reads. */
    public static func texts(_ doc: PyDict?, _ key: String) throws -> JList<String> {
        let out = JList<String>()
        for v in try Docs.list(doc, key) {
            out.add(try text(v))
        }
        return out
    }

    // PORT: helper. The documents of a list of a document, to read: `for (Map<String, Object> m : Docs.maps(doc, key))`.
    static func rows(_ doc: PyDict?, _ key: String) throws -> JList<PyDict> {
        return try Docs.maps(doc, key)
    }

    // PORT: helper. Java's `"text".equals(doc.get(key))`.
    static func has(_ doc: PyDict?, _ key: String, _ text: String) -> Bool {
        guard let s = doc?.get(key) as? String else {
            return false
        }
        return s == text
    }

    // PORT: helper. Java's `Boolean.FALSE.equals(doc.get(key))`.
    static func isFalse(_ doc: PyDict?, _ key: String) -> Bool {
        guard let b = doc?.get(key) as? Bool else {
            return false
        }
        return !b
    }

    /**
     * A typed number of boxes: a whole number of at least one, or null. Empty text is no
     * number; text with anything but a number in it is none either.
     */
    public static func boxCount(_ typed: String?) throws -> Int? {
        let k: Double = try toNumber(typed)
        if k.isNaN {
            return nil
        }
        let isWhole: Bool = try Js.isInteger(k)
        if !isWhole || k < 1 {
            return nil
        }
        return jLong(k)
    }

    // the digits are written out: `\d` of Foundation's patterns takes the digits of every script, Java's only 0 to 9
    private static let DECIMAL: JPattern = JPattern.compile(
            "[+-]?(?:(?:[0-9]+\\.?[0-9]*|\\.[0-9]+)(?:[eE][+-]?[0-9]+)?|Infinity)")

    /**
     * A typed text as a number: empty text is 0, a decimal number (with an exponent or not) or a
     * whole number written as 0x…, 0o… or 0b… is that number, anything else is no number (NaN).
     */
    public static func toNumber(_ typed: String?) throws -> Double {
        let t: String = try Js.trim(typed ?? "")
        if t.isEmpty {
            return 0.0
        }
        if DECIMAL.matcher(t).matches() {
            if t.hasSuffix("Infinity") {
                return t.hasPrefix("-") ? -Double.infinity : Double.infinity
            }
            return try jParseDouble(t)
        }
        let u: [UInt16] = Array(t.utf16)
        if u.count > 2 && u[0] == 48 {
            var bits = 0
            switch u[1] {
            case 120, 88:                                    // x, X
                bits = 4
            case 111, 79:                                    // o, O
                bits = 3
            case 98, 66:                                     // b, B
                bits = 1
            default:
                bits = 0
            }
            if bits > 0 {
                return wholeNumber(Array(u[2...]), bits)
            }
        }
        return Double.nan
    }

    // PORT: helper. Java's `new BigInteger(digits, radix).doubleValue()` for the radix 2^bits, NaN
    // for anything that is not such a digit (a sign included): the first 64 bits are kept, and
    // whether anything but zeros came after them, so that the number is rounded once.
    private static func wholeNumber(_ digits: [UInt16], _ bits: Int) -> Double {
        var kept: UInt64 = 0
        var dropped = 0
        var rest = false
        for c in digits {
            let d: Int = jDigit(Int(c), 1 << bits)
            if d < 0 {
                return Double.nan
            }
            var k = bits - 1
            while k >= 0 {
                let bit: UInt64 = UInt64((d >> k) & 1)
                if kept.leadingZeroBitCount > 0 {
                    kept = (kept << 1) | bit
                } else {
                    dropped += 1
                    if bit == 1 {
                        rest = true
                    }
                }
                k -= 1
            }
        }
        if rest {
            kept |= 1
        }
        return Double(sign: .plus, exponent: dropped, significand: Double(kept))
    }

    /** A number as a document holds it: whole numbers as `Int`, others as `Double`. */
    public static func number(_ v: Double) throws -> Any {
        let isWhole: Bool = try Js.isInteger(v)
        if isWhole && abs(v) < 9.0e15 {
            return jLong(v)
        }
        return v
    }
}
