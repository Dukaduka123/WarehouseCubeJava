import Foundation

/**
 * Reading document values that may be anything a project file or a request can hold: text
 * where a number is expected, a float where a whole number is expected, and so on. The rules
 * here decide what is accepted, and they are the same everywhere in the application.
 *
 * Whole numbers are `Int`, or `JBigInt` when they do not fit; floats are
 * `Double`. A truth value counts as the whole number 1 or 0 wherever a number is read.
 */
// PORT: a Java `Number` that is handed back (`toInt`, `add`, `sub`, `mul`, `sum`, `whole`) is an
// `Any` that holds an `Int`, a `JBigInt` or a `Double`; read it with `try Py.i(n)` (Java's
// `longValue()`) or `try Values.dbl(n)` / `try Py.f(n)` (`doubleValue()`), write it with `jStr(n)`.
public enum Values {

    /** The value cannot be read as what was asked for (wrong type, or text that is not a number). */
    public final class Refused: JException {
    }

    // ------------------------------------------------------------------ text
    /** White space as text is stripped of it: the Unicode spaces and the ASCII separators 0x1C to 0x1F. */
    public static func isSpace(_ c: Int) -> Bool {
        if (c >= 0x09 && c <= 0x0D) || (c >= 0x1C && c <= 0x20) || c == 0x85 || c == 0xA0 || c == 0x1680 {
            return true
        }
        if (c >= 0x2000 && c <= 0x200A) || c == 0x2028 || c == 0x2029 || c == 0x202F || c == 0x205F {
            return true
        }
        return c == 0x3000
    }

    // PORT: helper. Java's `Character.charCount`: the UTF-16 units of a code point.
    private static func charCount(_ c: Int) -> Int {
        return c >= 0x10000 ? 2 : 1
    }

    /** The text without the white space at its ends. */
    public static func strip(_ s: String) -> String {
        let points = jCodePoints(s)
        var first = 0
        var last = points.count
        var start = 0
        var end = s.jLength()
        while start < end {
            let c = points[first]
            if !isSpace(c) {
                break
            }
            start += charCount(c)
            first += 1
        }
        while end > start {
            let c = points[last - 1]
            if !isSpace(c) {
                break
            }
            end -= charCount(c)
            last -= 1
        }
        return s.jSubstring(start, end)
    }

    /** A value as it appears inside a message: text as it is, everything else as `repr`. */
    public static func str(_ v: Any?) -> String {
        if let s = jValue(v) as? String {
            return s
        }
        return repr(v)
    }

    /**
     * A value written out: `None`, `True`, numbers, text in quotes, lists in square
     * brackets and maps in braces.
     */
    public static func repr(_ v: Any?) -> String {
        let b = StringBuilder()
        repr(b, v)
        return b.toString()
    }

    private static func repr(_ b: StringBuilder, _ v: Any?) {
        let x = jValue(v)
        if let s = x as? String {
            quote(b, s)
        } else if let m = x as? AnyJMap {
            b.append(UInt16(123))                            // '{'
            var first = true
            for k in m.anyKeys() {
                if !first {
                    b.append(", ")
                }
                first = false
                repr(b, k.base)
                b.append(": ")
                repr(b, m.anyGet(k))
            }
            b.append(UInt16(125))                            // '}'
        } else if let l = x as? AnyJList {
            b.append(UInt16(91))                             // '['
            let items = l.anyItems()
            for i in 0..<items.count {
                if i > 0 {
                    b.append(", ")
                }
                repr(b, items[i])
            }
            b.append(UInt16(93))                             // ']'
        } else {
            let text: String = Py.str(x)
            b.append(text)
        }
    }

    private static func printable(_ c: Int) -> Bool {
        if c == 32 {                                         // ' '
            return true
        }
        switch jCharType(c) {
        case .control, .format, .surrogate, .privateUse, .unassigned,
             .lineSeparator, .paragraphSeparator, .spaceSeparator:
            return false
        default:
            return true
        }
    }

    private static func quote(_ b: StringBuilder, _ s: String) {
        let hasSingle: Bool = s.jIndexOf(UInt16(39)) >= 0    // '\''
        let hasDouble: Bool = s.jIndexOf(UInt16(34)) >= 0    // '"'
        let q: UInt16 = hasSingle && !hasDouble ? UInt16(34) : UInt16(39)
        b.append(q)
        for c in jCodePoints(s) {
            if c == Int(q) || c == 92 {                      // '\\'
                b.append(UInt16(92)).appendCodePoint(c)
            } else if c == 10 {                              // '\n'
                b.append("\\n")
            } else if c == 13 {                              // '\r'
                b.append("\\r")
            } else if c == 9 {                               // '\t'
                b.append("\\t")
            } else if c < 0x20 || c == 0x7f {
                b.append("\\x" + jHex(c, 2))
            } else if c < 0x7f || printable(c) {
                b.appendCodePoint(c)
            } else if c <= 0xff {
                b.append("\\x" + jHex(c, 2))
            } else if c <= 0xffff {
                b.append("\\u" + jHex(c, 4))
            } else {
                b.append("\\U" + jHex(c, 8))
            }
        }
        b.append(q)
    }

    // ------------------------------------------------------------------ numbers
    /** A whole number: `Int`, `JBigInt`, or a truth value. */
    public static func isWholeType(_ v: Any?) -> Bool {
        let x = jValue(v)
        return x is Bool || Py.isInt(x)
    }

    /** A number of any kind, truth values included. */
    public static func isNumeric(_ v: Any?) -> Bool {
        let x = jValue(v)
        return x is Bool || Py.isNumber(x)
    }

    /** The float value of a number or truth value. */
    public static func dbl(_ v: Any?) throws -> Double {
        let x = jValue(v)
        if let b = x as? Bool {
            return b ? 1.0 : 0.0
        }
        if let big = x as? JBigInt {
            return try bigToDouble(ValuesBig(big.text))
        }
        if let d = x as? Double {
            return d
        }
        if let i = x as? Int {
            return Double(i)
        }
        throw Refused("a number was expected, not " + repr(x))
    }

    private static func bigToDouble(_ big: ValuesBig) throws -> Double {
        let d = big.doubleValue()
        if d.isInfinite {
            throw ArithmeticException("int too large to convert to float")
        }
        return d
    }

    /** The whole number a float stands for, its fraction dropped; refuses infinity and "not a number". */
    public static func whole(_ f: Double) throws -> Any {
        if f.isNaN {
            throw Refused("cannot convert float NaN to integer")
        }
        if f.isInfinite {
            throw ArithmeticException("cannot convert float infinity to integer")
        }
        if f > -9.2e18 && f < 9.2e18 {
            return jLong(f)
        }
        return narrow(ValuesBig.truncated(f).whole)
    }

    private static func narrow(_ big: ValuesBig) -> Any {
        if let n = big.longValue() {
            return n
        }
        return JBigInt(big.text())
    }

    private static func big(_ v: Any?) throws -> ValuesBig {
        let x = jValue(v)
        if let b = x as? Bool {
            return b ? ValuesBig(1) : ValuesBig(0)
        }
        if let n = x as? JBigInt {
            return ValuesBig(n.text)
        }
        return ValuesBig(try Py.i(x))
    }

    // PORT: Java's `exact(v)` makes a `BigDecimal` of either kind of number and `order` compares
    // two of them. Here the comparison is made directly, `exactCompare`: it is only reached with
    // a whole number on at least one side.
    private static func exactCompare(_ a: Any?, _ wa: Bool, _ b: Any?, _ wb: Bool) throws -> Int {
        if wa && wb {
            return try big(a).compare(try big(b))
        }
        if wa {
            return try big(a).compare(flt(b))
        }
        let c = try big(b).compare(flt(a))
        return -c
    }

    // PORT: helper. Java's `big(v).longValue()` of a whole number that is no `JBigInt`.
    private static func wholeLong(_ v: Any?) throws -> Int {
        if let b = v as? Bool {
            return b ? 1 : 0
        }
        return try Py.i(v)
    }

    // PORT: helper. Java's `((Number) v).doubleValue()` of a number that is a float.
    private static func flt(_ v: Any?) -> Double {
        guard let x = jValue(v) else {
            return Double.nan
        }
        return Py.number(x)
    }

    /**
     * Order of two numbers of any kind by value. With "not a number" on either side nothing is
     * smaller, larger or equal: use `lt`, `gt`, `le`, `ge`, `eq`.
     */
    private static func order(_ a0: Any?, _ b0: Any?) throws -> Int? {
        let a = jValue(a0)
        let b = jValue(b0)
        if !isNumeric(a) || !isNumeric(b) {
            throw Refused("cannot compare " + repr(a) + " with " + repr(b))
        }
        let wa = isWholeType(a)
        let wb = isWholeType(b)
        if !wa {
            let x = flt(a)
            if x.isNaN {
                return nil
            }
            if x.isInfinite {
                if !wb && flt(b) == x {
                    return 0
                }
                if !wb && flt(b).isNaN {
                    return nil
                }
                return x > 0 ? 1 : -1
            }
        }
        if !wb {
            let y = flt(b)
            if y.isNaN {
                return nil
            }
            if y.isInfinite {
                return y > 0 ? -1 : 1
            }
        }
        if !wa && !wb {
            let x = flt(a)
            let y = flt(b)
            return x < y ? -1 : (x > y ? 1 : 0)
        }
        if wa && wb && !(a is JBigInt) && !(b is JBigInt) {
            let p: Int = try wholeLong(a)
            let q: Int = try wholeLong(b)
            return jCompare(p, q)
        }
        return try exactCompare(a, wa, b, wb)
    }

    public static func lt(_ a: Any?, _ b: Any?) throws -> Bool {
        let c = try order(a, b)
        return c != nil && c! < 0
    }

    public static func le(_ a: Any?, _ b: Any?) throws -> Bool {
        let c = try order(a, b)
        return c != nil && c! <= 0
    }

    public static func gt(_ a: Any?, _ b: Any?) throws -> Bool {
        let c = try order(a, b)
        return c != nil && c! > 0
    }

    public static func ge(_ a: Any?, _ b: Any?) throws -> Bool {
        let c = try order(a, b)
        return c != nil && c! >= 0
    }

    /** Equal by value: 2 and 2.0 are equal, a number and anything that is not a number are not. */
    public static func eq(_ a: Any?, _ b: Any?) throws -> Bool {
        if isNumeric(a) && isNumeric(b) {
            let c = try order(a, b)
            return c != nil && c! == 0
        }
        return Py.eq(a, b)
    }

    /** Is this number a whole value (3, 3.0, but not 3.5)? Refuses infinity as `whole` does. */
    public static func isWholeValue(_ v: Any?) throws -> Bool {
        if isWholeType(v) {
            return true
        }
        let d = try dbl(v)
        if d.isNaN {
            throw Refused("cannot convert float NaN to integer")
        }
        if d.isInfinite {
            throw ArithmeticException("cannot convert float infinity to integer")
        }
        return d == jRint(d) || abs(d) >= 4503599627370496.0
    }

    /** The sum of two numbers: whole when both are whole, a float otherwise. */
    public static func add(_ a: Any?, _ b: Any?) throws -> Any {
        if isWholeType(a) && isWholeType(b) {
            let x = try big(a)
            let y = try big(b)
            return narrow(x.adding(y))
        }
        let p = try dbl(a)
        let q = try dbl(b)
        return p + q
    }

    /** The difference of two numbers: whole when both are whole, a float otherwise. */
    public static func sub(_ a: Any?, _ b: Any?) throws -> Any {
        if isWholeType(a) && isWholeType(b) {
            let x = try big(a)
            let y = try big(b)
            return narrow(x.subtracting(y))
        }
        let p = try dbl(a)
        let q = try dbl(b)
        return p - q
    }

    /** The product of two numbers: whole when both are whole, a float otherwise. */
    public static func mul(_ a: Any?, _ b: Any?) throws -> Any {
        if isWholeType(a) && isWholeType(b) {
            let x = try big(a)
            let y = try big(b)
            return narrow(x.multiplying(y))
        }
        let p = try dbl(a)
        let q = try dbl(b)
        return p * q
    }

    /**
     * The total of numbers. Whole numbers add up exactly to a whole number; from the first float
     * on the total is a float, and the rounding error of each addition of a float is carried
     * along and added back at the end.
     */
    // PORT: Java's `Iterable<?>` is any list of the port (`PyList`, `JList<Double>`, `JList<Int>`, ...);
    // for what a map or a set hands out for a loop (`values()`, `items()`) there is the second form.
    public static func sum(_ values: AnyJList) throws -> Any {
        return try sum(values.anyItems())
    }

    public static func sum(_ values: [Any?]) throws -> Any {
        var whole = ValuesBig(0)
        var floating = false
        var total: Double = 0.0
        var carry: Double = 0.0
        for v in values {
            if !floating {
                if isWholeType(v) {
                    whole = whole.adding(try big(v))
                    continue
                }
                floating = true
                total = try bigToDouble(whole)
            }
            if isWholeType(v) {
                total += try dbl(v)
                continue
            }
            let x = try dbl(v)
            let t = total + x
            if abs(total) >= abs(x) {
                carry += (total - t) + x
            } else {
                carry += (x - t) + total
            }
            total = t
        }
        if !floating {
            return narrow(whole)
        }
        if carry != 0.0 && !carry.isInfinite && !carry.isNaN {
            return total + carry
        }
        return total
    }

    /** Rounded to `digits` decimals; a whole number stays the whole number it is. */
    public static func round(_ v: Any?, _ digits: Int) throws -> Any {
        let x = jValue(v)
        if let b = x as? Bool {
            return b ? 1 : 0
        }
        if isWholeType(x) {
            return x!
        }
        let d = try dbl(x)
        let r: Double = Py.round(d, digits)
        return r
    }

    // ------------------------------------------------------------------ conversions
    private static func asciiDigits(_ s: String) -> String {
        var b: StringBuilder? = nil
        var i = 0
        for c in jCodePoints(s) {
            if c > 0x7f {
                if b == nil {
                    b = StringBuilder(s.jSubstring(0, i))
                }
                if jCharType(c) == .decimalNumber {
                    b!.append(UInt16(48 + jDigit(c, 10)))    // '0' + the digit
                } else if isSpace(c) {
                    b!.append(UInt16(32))                    // ' '
                } else {
                    b!.append(UInt16(63))                    // '?'
                }
            } else if b != nil {
                b!.append(UInt16(c))
            }
            i += charCount(c)
        }
        return b == nil ? s : b!.toString()
    }

    /** The text without the blanks, tabs and line ends around it: what may surround a number. */
    private static func trimmed(_ s: String) -> String {
        let u = Array(s.utf16)
        var start = 0
        var end = u.count
        while start < end && blank(u[start]) {
            start += 1
        }
        while end > start && blank(u[end - 1]) {
            end -= 1
        }
        return String(decoding: u[start..<end], as: UTF16.self)
    }

    private static func blank(_ c: UInt16) -> Bool {
        return c == 32 || (c >= 0x09 && c <= 0x0D)
    }

    private static func digit(_ c: UInt16) -> Bool {
        return c >= 48 && c <= 57                            // '0' to '9'
    }

    /** Reads digits with single underscores between them from `pos`; returns the end, or -1 when malformed. */
    private static func digits(_ s: [UInt16], _ pos: Int, _ out: StringBuilder) -> Int {
        var i = pos
        var lastDigit = false
        while i < s.count {
            let c = s[i]
            if digit(c) {
                out.append(c)
                lastDigit = true
            } else if c == 95 && lastDigit && i + 1 < s.count && digit(s[i + 1]) {    // '_'
                lastDigit = false
            } else {
                break
            }
            i += 1
        }
        return i
    }

    /**
     * The float a value stands for: a number as it is, text as a decimal number ("12", " 1.5 ",
     * "1e3", "1_000", "inf", "nan"). Anything else is `Refused`.
     */
    public static func toFloat(_ v: Any?) throws -> Double {
        let x = jValue(v)
        if x is Bool || Py.isNumber(x) {
            return try dbl(x)
        }
        if let cs = x as? String {
            return try parseFloat(cs)
        }
        throw Refused("a number was expected, not " + repr(x))
    }

    private static func parseFloat(_ text: String) throws -> Double {
        let s = trimmed(asciiDigits(text))
        let bad = Refused("could not convert text to a number: " + repr(text))
        if s.isEmpty {
            throw bad
        }
        let u = Array(s.utf16)
        var i = 0
        var neg = false
        if u[0] == 43 || u[0] == 45 {                        // '+', '-'
            neg = u[0] == 45
            i = 1
        }
        let rest = s.jSubstring(i).jToLowerCase()
        if rest == "inf" || rest == "infinity" {
            return neg ? -Double.infinity : Double.infinity
        }
        if rest == "nan" {
            return Double.nan
        }
        let num = StringBuilder()
        let start = i
        let end = digits(u, i, num)
        var any = end > start
        if any && u[end - 1] == 95 {                         // '_'
            throw bad
        }
        i = end
        if i < u.count && u[i] == 46 {                       // '.'
            num.append(UInt16(46))
            i += 1
            let fracStart = i
            i = digits(u, i, num)
            any = any || i > fracStart
            if i == fracStart {
                // PORT: Java reads "1." and "1.e3" as they are. The same number with a zero after
                // the point is handed on here, which every reader of numbers takes.
                num.append(UInt16(48))
            }
        }
        if !any {
            throw bad
        }
        if i < u.count && (u[i] == 101 || u[i] == 69) {      // 'e', 'E'
            num.append(UInt16(101))
            i += 1
            if i < u.count && (u[i] == 43 || u[i] == 45) {
                num.append(u[i])
                i += 1
            }
            let expStart = i
            i = digits(u, i, num)
            if i == expStart {
                throw bad
            }
        }
        if i != u.count {
            throw bad
        }
        var t = num.toString()
        if t.hasPrefix(".") {
            t = "0" + t
        }
        let d = try jParseDouble(t)
        return neg ? -d : d
    }

    /**
     * The whole number a value stands for: a whole number as it is, a float without its
     * fraction, text of digits ("12", " -3 ", "1_000"). Anything else is `Refused`.
     */
    public static func toInt(_ v: Any?) throws -> Any {
        let x = jValue(v)
        if let b = x as? Bool {
            return b ? 1 : 0
        }
        if let big = x as? JBigInt {
            return narrow(ValuesBig(big.text))
        }
        if Py.isInt(x) {
            return try Py.i(x)
        }
        if Py.isNumber(x) {
            return try whole(try Py.f(x))
        }
        if let cs = x as? String {
            let s = trimmed(asciiDigits(cs))
            let bad = Refused("not a whole number: " + repr(cs))
            let u = Array(s.utf16)
            var i = 0
            if !u.isEmpty && (u[0] == 43 || u[0] == 45) {    // '+', '-'
                i = 1
            }
            let num = StringBuilder()
            let end = digits(u, i, num)
            if num.length() == 0 || end != u.count || num.length() > 4300 {
                throw bad
            }
            let big = ValuesBig(num.toString())
            return narrow(u[0] == 45 ? big.negated() : big)
        }
        throw Refused("a whole number was expected, not " + repr(x))
    }

    /** A whole number as an `int` for the packing engine; values beyond its range stop at the ends. */
    public static func clampInt(_ n: Any?) throws -> Int {
        let x = jValue(n)
        if let big = x as? JBigInt {
            return ValuesBig(big.text).signum() < 0 ? jIntMin : jIntMax
        }
        let v = try Py.i(x)
        return v > jIntMax ? jIntMax : (v < jIntMin ? jIntMin : v)
    }
}

// PORT: helper. Java's `BigInteger`, as far as `Values` computes with it: whole numbers of any
// size, added, subtracted, multiplied and compared (also with the exact value of a float, which
// is what Java's `BigDecimal.compareTo` gives). `JBigInt` of the helper library only keeps the
// digits; this one could move there.
private struct ValuesBig {
    let negative: Bool
    /** The decimal digits of the magnitude, the first not zero (one zero for 0). */
    let digits: [UInt8]

    init(_ negative: Bool, _ digits: [UInt8]) {
        var lead = 0
        while lead < digits.count - 1 && digits[lead] == 0 {
            lead += 1
        }
        var kept: [UInt8] = lead > 0 ? Array(digits[lead...]) : digits
        if kept.isEmpty {
            kept = [0]
        }
        let zero = kept.count == 1 && kept[0] == 0
        self.digits = kept
        self.negative = negative && !zero
    }

    /** Java's `BigInteger.valueOf`. */
    init(_ v: Int) {
        var out: [UInt8] = []
        var m: UInt = v.magnitude
        if m == 0 {
            out.append(0)
        }
        while m > 0 {
            out.append(UInt8(m % 10))
            m /= 10
        }
        out.reverse()
        self.init(v < 0, out)
    }

    /** Java's `new BigInteger(text)`: digits, with a minus sign before them for a negative number. */
    init(_ text: String) {
        var neg = false
        var out: [UInt8] = []
        for c in text.utf8 {
            if c == 45 {
                neg = true
            } else if c >= 48 && c <= 57 {
                out.append(c - 48)
            }
        }
        self.init(neg, out)
    }

    /** Java's `new BigDecimal(f).toBigInteger()` of a finite float, and whether a fraction was dropped. */
    static func truncated(_ f: Double) -> (whole: ValuesBig, fraction: Bool) {
        let d = JDecimal(f)
        var ds: [UInt8] = d.digits
        var fraction = false
        if d.scale > 0 {
            let keep = ds.count - d.scale
            if keep > 0 {
                for k in keep..<ds.count where ds[k] != 0 {
                    fraction = true
                }
                ds = Array(ds[0..<keep])
            } else {
                for x in ds where x != 0 {
                    fraction = true
                }
                ds = [0]
            }
        } else if d.scale < 0 {
            ds.append(contentsOf: [UInt8](repeating: 0, count: -d.scale))
        }
        return (whole: ValuesBig(f < 0, ds), fraction: fraction)
    }

    func text() -> String {
        var out: [UInt8] = []
        if negative {
            out.append(45)
        }
        for d in digits {
            out.append(48 + d)
        }
        return String(decoding: out, as: UTF8.self)
    }

    /** The number as an `Int`; nil when it does not fit in 64 bits (Java: `bitLength() >= 64`). */
    func longValue() -> Int? {
        if digits.count > 19 {
            return nil
        }
        return Int(text())
    }

    /** Java's `doubleValue()`: the float nearest to it, infinity when it is beyond all of them. */
    func doubleValue() -> Double {
        if let n = longValue() {
            return Double(n)
        }
        if let d = Double(text()) {
            return d
        }
        // PORT: a number that Swift does not read back is beyond the floats
        return negative ? -Double.infinity : Double.infinity
    }

    func signum() -> Int {
        if digits.count == 1 && digits[0] == 0 {
            return 0
        }
        return negative ? -1 : 1
    }

    func negated() -> ValuesBig {
        return ValuesBig(!negative, digits)
    }

    private static func compareMagnitude(_ a: [UInt8], _ b: [UInt8]) -> Int {
        if a.count != b.count {
            return a.count < b.count ? -1 : 1
        }
        for i in 0..<a.count where a[i] != b[i] {
            return a[i] < b[i] ? -1 : 1
        }
        return 0
    }

    private static func addMagnitude(_ a: [UInt8], _ b: [UInt8]) -> [UInt8] {
        var out: [UInt8] = []
        out.reserveCapacity(Swift.max(a.count, b.count) + 1)
        var i = a.count - 1
        var j = b.count - 1
        var carry = 0
        while i >= 0 || j >= 0 || carry > 0 {
            var s = carry
            if i >= 0 {
                s += Int(a[i])
                i -= 1
            }
            if j >= 0 {
                s += Int(b[j])
                j -= 1
            }
            out.append(UInt8(s % 10))
            carry = s / 10
        }
        out.reverse()
        return out
    }

    /** `a - b` for magnitudes with `a` not below `b`. */
    private static func subMagnitude(_ a: [UInt8], _ b: [UInt8]) -> [UInt8] {
        var out: [UInt8] = []
        out.reserveCapacity(a.count)
        var i = a.count - 1
        var j = b.count - 1
        var borrow = 0
        while i >= 0 {
            var s = Int(a[i]) - borrow
            if j >= 0 {
                s -= Int(b[j])
                j -= 1
            }
            if s < 0 {
                s += 10
                borrow = 1
            } else {
                borrow = 0
            }
            out.append(UInt8(s))
            i -= 1
        }
        out.reverse()
        return out
    }

    private static func mulMagnitude(_ a: [UInt8], _ b: [UInt8]) -> [UInt8] {
        var acc = [Int](repeating: 0, count: a.count + b.count)
        var i = a.count - 1
        while i >= 0 {
            let x = Int(a[i])
            if x != 0 {
                var j = b.count - 1
                while j >= 0 {
                    acc[i + j + 1] += x * Int(b[j])
                    j -= 1
                }
            }
            i -= 1
        }
        var out = [UInt8](repeating: 0, count: acc.count)
        var carry = 0
        var k = acc.count - 1
        while k >= 0 {
            let s = acc[k] + carry
            out[k] = UInt8(s % 10)
            carry = s / 10
            k -= 1
        }
        return out
    }

    func adding(_ o: ValuesBig) -> ValuesBig {
        if negative == o.negative {
            return ValuesBig(negative, ValuesBig.addMagnitude(digits, o.digits))
        }
        let c = ValuesBig.compareMagnitude(digits, o.digits)
        if c == 0 {
            return ValuesBig(0)
        }
        if c > 0 {
            return ValuesBig(negative, ValuesBig.subMagnitude(digits, o.digits))
        }
        return ValuesBig(o.negative, ValuesBig.subMagnitude(o.digits, digits))
    }

    func subtracting(_ o: ValuesBig) -> ValuesBig {
        return adding(o.negated())
    }

    func multiplying(_ o: ValuesBig) -> ValuesBig {
        return ValuesBig(negative != o.negative, ValuesBig.mulMagnitude(digits, o.digits))
    }

    /** Java's `compareTo`. */
    func compare(_ o: ValuesBig) -> Int {
        if negative != o.negative {
            return negative ? -1 : 1
        }
        let c = ValuesBig.compareMagnitude(digits, o.digits)
        return negative ? -c : c
    }

    /** This whole number against the exact value of a finite float: below zero, zero or above. */
    func compare(_ d: Double) -> Int {
        let t = ValuesBig.truncated(d)
        let c = compare(t.whole)
        if c != 0 {
            return c
        }
        if !t.fraction {
            return 0
        }
        // the float lies beyond its whole part, away from zero
        return d > 0 ? -1 : 1
    }
}
