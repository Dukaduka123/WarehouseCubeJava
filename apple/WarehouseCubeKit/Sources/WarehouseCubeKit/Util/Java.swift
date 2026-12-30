import Foundation

// What the Java program takes from its language and library, with the same behaviour: the
// exceptions it throws and catches, how numbers become text and text numbers, and the methods of
// `String` that count in UTF-16 units. The port calls these instead of Swift's own, which differ.

// ---------------------------------------------------------------------------------- exceptions

/** Java's `RuntimeException` (and `Exception`): thrown and caught by its class. */
open class JException: Error, CustomStringConvertible {
    public let message: String?
    public let cause: Error?

    public init(_ message: String? = nil, _ cause: Error? = nil) {
        self.message = message
        self.cause = cause
    }

    /** Java's `getMessage()`. */
    public func getMessage() -> String? {
        return message
    }

    /** Java's `toString()`: the name of the class and the message. */
    open var description: String {
        let name = String(describing: type(of: self))
        if let m = message {
            return name + ": " + m
        }
        return name
    }
}

open class IllegalArgumentException: JException {
}

open class IllegalStateException: JException {
}

open class NumberFormatException: IllegalArgumentException {
}

open class ArithmeticException: JException {
}

open class IndexOutOfBoundsException: JException {
}

open class NoSuchElementException: JException {
}

open class UnsupportedOperationException: JException {
}

open class NullPointerException: JException {
}

open class ClassCastException: JException {
}

open class IOException: JException {
}

open class UncheckedIOException: JException {
}

/** Java's `AssertionError`. */
open class AssertionError: JException {
}

/**
 * A value that must be there. Where Java uses a null it throws an exception that can be caught;
 * a forced `nil` in Swift would stop the whole app.
 */
public func jNeed<T>(_ v: T?) throws -> T {
    guard let x = v else {
        throw NullPointerException("a value that is needed is null")
    }
    return x
}

/** The message of anything thrown: Java's `e.getMessage()` for an error of any kind. */
public func jMessage(_ e: Error) -> String? {
    if let j = e as? JException {
        return j.message
    }
    return String(describing: e)
}

// ---------------------------------------------------------------------------------- numbers

public let jIntMin: Int = Int(Int32.min)
public let jIntMax: Int = Int(Int32.max)

/** Java's `(long)` of a double: toward zero, not-a-number is 0, beyond the range the nearest end. */
public func jLong(_ v: Double) -> Int {
    if v.isNaN {
        return 0
    }
    if v >= 9223372036854775807.0 {
        return Int.max
    }
    if v <= -9223372036854775808.0 {
        return Int.min
    }
    return Int(v.rounded(.towardZero))
}

/** Java's `(int)` of a double: toward zero, not-a-number is 0, beyond the range of 32 bits the nearest end. */
public func jInt(_ v: Double) -> Int {
    if v.isNaN {
        return 0
    }
    if v >= 2147483647.0 {
        return jIntMax
    }
    if v <= -2147483648.0 {
        return jIntMin
    }
    return Int(v.rounded(.towardZero))
}

/** Java's `Math.round(double)`: the whole number nearest to it, a tie upward. */
public func jRound(_ v: Double) -> Int {
    if v.isNaN {
        return 0
    }
    if v.isInfinite {
        return jLong(v)
    }
    // the difference to the whole number below is exact
    let below = v.rounded(.down)
    return jLong(v - below >= 0.5 ? below + 1.0 : below)
}

/** Java's `Math.rint`. */
public func jRint(_ v: Double) -> Double {
    return v.rounded(.toNearestOrEven)
}

/** Java's `Math.floorDiv`. */
public func jFloorDiv(_ a: Int, _ b: Int) -> Int {
    var q = a / b
    if (a % b != 0) && ((a < 0) != (b < 0)) {
        q -= 1
    }
    return q
}

/** Java's `Math.floorMod`. */
public func jFloorMod(_ a: Int, _ b: Int) -> Int {
    let r = a % b
    return (r != 0 && ((r < 0) != (b < 0))) ? r + b : r
}

/** Java's `Math.min` for doubles: not-a-number when either is, and -0.0 below 0.0. */
public func jMin(_ a: Double, _ b: Double) -> Double {
    if a.isNaN || b.isNaN {
        return Double.nan
    }
    if a == 0 && b == 0 {
        return (a.sign == .minus || b.sign == .minus) ? -0.0 : 0.0
    }
    return a < b ? a : b
}

/** Java's `Math.max` for doubles. */
public func jMax(_ a: Double, _ b: Double) -> Double {
    if a.isNaN || b.isNaN {
        return Double.nan
    }
    if a == 0 && b == 0 {
        return (a.sign == .minus && b.sign == .minus) ? -0.0 : 0.0
    }
    return a > b ? a : b
}

/** Java's `Math.signum`. */
public func jSignum(_ v: Double) -> Double {
    if v.isNaN || v == 0 {
        return v
    }
    return v > 0 ? 1.0 : -1.0
}

/** Java's `Double.compare`: -0.0 below 0.0, not-a-number above everything and equal to itself. */
public func jCompare(_ a: Double, _ b: Double) -> Int {
    if a < b {
        return -1
    }
    if a > b {
        return 1
    }
    if a == b {
        if a == 0 {
            let x = a.sign == .minus, y = b.sign == .minus
            return x == y ? 0 : (x ? -1 : 1)
        }
        return 0
    }
    return a.isNaN ? (b.isNaN ? 0 : 1) : -1
}

/** Java's `Integer.compare`, `Long.compare`. */
public func jCompare(_ a: Int, _ b: Int) -> Int {
    return a < b ? -1 : (a > b ? 1 : 0)
}

/** Java's `Boolean.compare`: false before true. */
public func jCompare(_ a: Bool, _ b: Bool) -> Int {
    return a == b ? 0 : (a ? 1 : -1)
}

/** Java's `String.compareTo`: by UTF-16 units. */
public func jCompare(_ a: String, _ b: String) -> Int {
    var i = a.utf16.makeIterator()
    var j = b.utf16.makeIterator()
    while true {
        let x = i.next()
        let y = j.next()
        if x == nil || y == nil {
            return x == nil ? (y == nil ? 0 : -1) : 1
        }
        if x! != y! {
            return x! < y! ? -1 : 1
        }
    }
}

/** The digits of a positive, finite double in the shortest form that reads back as the same number, and the place of the point. */
public struct JDigits {
    /** The digits, the first not zero (one zero for 0). */
    public let digits: [UInt8]
    /** The decimal exponent of the first digit: 123.4 has 2, 0.05 has -2. */
    public let exp10: Int
}

public func jDigits(_ magnitude: Double) -> JDigits {
    if magnitude == 0 {
        return JDigits(digits: [0], exp10: 0)
    }
    // Swift writes the shortest digits too: "123.45", "1e-05", "1.5e+20", "5e-324"
    let text = Array(magnitude.description.utf8)
    var digits: [UInt8] = []
    var point = -1
    var exponent = 0
    var i = 0
    while i < text.count {
        let c = text[i]
        if c >= 48 && c <= 57 {
            digits.append(c - 48)
        } else if c == 46 {
            point = digits.count
        } else if c == 101 || c == 69 {
            var sign = 1
            var j = i + 1
            if j < text.count && (text[j] == 43 || text[j] == 45) {
                sign = text[j] == 45 ? -1 : 1
                j += 1
            }
            var e = 0
            while j < text.count {
                e = e * 10 + Int(text[j] - 48)
                j += 1
            }
            exponent = sign * e
            break
        }
        i += 1
    }
    if point < 0 {
        point = digits.count
    }
    var lead = 0
    while lead < digits.count - 1 && digits[lead] == 0 {
        lead += 1
    }
    var end = digits.count
    while end > lead + 1 && digits[end - 1] == 0 {
        end -= 1
    }
    return JDigits(digits: Array(digits[lead..<end]), exp10: point - lead - 1 + exponent)
}

/** Java's `Double.toString`: `1.0`, `0.001`, `1.0E-4`, `1.2345E10`, `NaN`, `Infinity`. */
public func jStr(_ d: Double) -> String {
    if d.isNaN {
        return "NaN"
    }
    if d.isInfinite {
        return d > 0 ? "Infinity" : "-Infinity"
    }
    let negative = d.sign == .minus
    let a = abs(d)
    if a == 0 {
        return negative ? "-0.0" : "0.0"
    }
    let parsed = jDigits(a)
    let ds = parsed.digits
    let pointPos = parsed.exp10 + 1
    var s = negative ? "-" : ""
    if a >= 1e-3 && a < 1e7 {
        if pointPos <= 0 {
            s += "0."
            s += String(repeating: "0", count: -pointPos)
            for digit in ds {
                s += String(digit)
            }
        } else {
            for i in 0..<pointPos {
                s += i < ds.count ? String(ds[i]) : "0"
            }
            s += "."
            if ds.count > pointPos {
                for i in pointPos..<ds.count {
                    s += String(ds[i])
                }
            } else {
                s += "0"
            }
        }
    } else {
        s += String(ds[0])
        s += "."
        if ds.count > 1 {
            for i in 1..<ds.count {
                s += String(ds[i])
            }
        } else {
            s += "0"
        }
        s += "E"
        s += String(parsed.exp10)
    }
    return s
}

/** Java's `String.valueOf` and `"" + v` for a value of any kind. */
public func jStr(_ v: Any?) -> String {
    guard let x = jValue(v) else {
        return "null"
    }
    if let s = x as? String {
        return s
    }
    if let b = x as? Bool {
        return b ? "true" : "false"
    }
    if let i = x as? Int {
        return String(i)
    }
    if let d = x as? Double {
        return jStr(d)
    }
    if let l = x as? AnyJList {
        return "[" + l.anyItems().map { jStr($0) }.joined(separator: ", ") + "]"
    }
    if let m = x as? AnyJMap {
        return "{" + m.anyKeys().map { jStr($0.base) + "=" + jStr(m.anyGet($0)) }.joined(separator: ", ") + "}"
    }
    return String(describing: x)
}

public func jStr(_ v: Int) -> String {
    return String(v)
}

public func jStr(_ v: Bool) -> String {
    return v ? "true" : "false"
}

public func jStr(_ v: String) -> String {
    return v
}

/** Java's `String.format("%.nf", v)`: ties away from zero on the exact value. */
public func jFixed(_ value: Double, _ places: Int) -> String {
    if value.isNaN {
        return "NaN"
    }
    if value.isInfinite {
        return value > 0 ? "Infinity" : "-Infinity"
    }
    let negative = value.sign == .minus
    let text = JDecimal(jDigits(abs(value))).setScale(places, .halfUp).plain()
    return negative ? "-" + text : text
}

private func jIsJavaWhite(_ c: UInt16) -> Bool {
    return c <= 0x20
}

/** Java's `Double.parseDouble`. */
public func jParseDouble(_ text: String) throws -> Double {
    let units = Array(text.utf16)
    var from = 0
    var to = units.count
    while from < to && jIsJavaWhite(units[from]) {
        from += 1
    }
    while to > from && jIsJavaWhite(units[to - 1]) {
        to -= 1
    }
    var t = String(decoding: units[from..<to], as: UTF16.self)
    if t.isEmpty {
        throw NumberFormatException(text.isEmpty ? "empty String" : "For input string: \"" + text + "\"")
    }
    var sign = 1.0
    var body = t
    if body.hasPrefix("+") || body.hasPrefix("-") {
        sign = body.hasPrefix("-") ? -1.0 : 1.0
        body = String(body.dropFirst())
    }
    if body == "NaN" {
        return Double.nan
    }
    if body == "Infinity" {
        return sign * Double.infinity
    }
    if let last = t.unicodeScalars.last, last == "d" || last == "D" || last == "f" || last == "F" {
        if !t.lowercased().contains("0x") {
            t = String(t.dropLast())
            body = String(body.dropLast())
        }
    }
    // only what Java reads: digits, one point, an exponent; or a hexadecimal number with a binary exponent
    let b = Array(body.utf8)
    var ok = !b.isEmpty
    if b.count > 2 && b[0] == 48 && (b[1] == 120 || b[1] == 88) {
        ok = b.contains(112) || b.contains(80)
    } else {
        var digits = 0, points = 0, i = 0
        while i < b.count && ((b[i] >= 48 && b[i] <= 57) || b[i] == 46) {
            if b[i] == 46 {
                points += 1
            } else {
                digits += 1
            }
            i += 1
        }
        ok = digits > 0 && points <= 1
        if ok && i < b.count {
            if b[i] == 101 || b[i] == 69 {
                i += 1
                if i < b.count && (b[i] == 43 || b[i] == 45) {
                    i += 1
                }
                let start = i
                while i < b.count && b[i] >= 48 && b[i] <= 57 {
                    i += 1
                }
                ok = i > start && i == b.count
            } else {
                ok = false
            }
        }
    }
    guard ok, let v = Double(t) else {
        throw NumberFormatException("For input string: \"" + text + "\"")
    }
    return v
}

/** Java's `Long.parseLong` (and `Integer.parseInt` for a number within 32 bits: see `jParseInt`). */
public func jParseLong(_ text: String, _ radix: Int = 10) throws -> Int {
    let b = Array(text.utf8)
    var i = 0
    var negative = false
    if !b.isEmpty && (b[0] == 43 || b[0] == 45) {
        negative = b[0] == 45
        i = 1
    }
    if i >= b.count {
        throw NumberFormatException("For input string: \"" + text + "\"")
    }
    var v = 0
    while i < b.count {
        let c = b[i]
        var d = -1
        if c >= 48 && c <= 57 {
            d = Int(c) - 48
        } else if c >= 97 && c <= 122 {
            d = Int(c) - 97 + 10
        } else if c >= 65 && c <= 90 {
            d = Int(c) - 65 + 10
        }
        if d < 0 || d >= radix {
            throw NumberFormatException("For input string: \"" + text + "\"")
        }
        // gathered as a negative number, which reaches one further
        let (m, o1) = v.multipliedReportingOverflow(by: radix)
        let (s, o2) = m.subtractingReportingOverflow(d)
        if o1 || o2 {
            throw NumberFormatException("For input string: \"" + text + "\"")
        }
        v = s
        i += 1
    }
    if negative {
        return v
    }
    if v == Int.min {
        throw NumberFormatException("For input string: \"" + text + "\"")
    }
    return -v
}

/** Java's `Integer.parseInt`. */
public func jParseInt(_ text: String, _ radix: Int = 10) throws -> Int {
    let v = try jParseLong(text, radix)
    if v < jIntMin || v > jIntMax {
        throw NumberFormatException("For input string: \"" + text + "\"")
    }
    return v
}

/**
 * A whole number too large for 64 bits, as a project file may hold one: Java's `BigInteger`,
 * kept as its digits. It is read, compared and written back; nothing is computed with it.
 */
public struct JBigInt: Hashable, CustomStringConvertible {
    /** The digits, with a minus sign before them for a negative number. */
    public let text: String

    public init(_ text: String) {
        self.text = text
    }

    public var description: String {
        return text
    }

    /** Java's `doubleValue()`. */
    public func doubleValue() -> Double {
        return Double(text) ?? Double.nan
    }

    /** Java's `longValue()`: the lowest 64 bits. */
    public func longValue() -> Int {
        var v: UInt64 = 0
        var negative = false
        for c in text.utf8 {
            if c == 45 {
                negative = true
            } else if c >= 48 && c <= 57 {
                v = v &* 10 &+ UInt64(c - 48)
            }
        }
        return Int(bitPattern: UInt(negative ? (~v &+ 1) : v))
    }
}

// ---------------------------------------------------------------------------------- characters

/** Java's `Character.isDigit` for the digits the program meets. */
public func jIsDigit(_ c: UInt16) -> Bool {
    if c >= 48 && c <= 57 {
        return true
    }
    if c < 128 {
        return false
    }
    guard let s = Unicode.Scalar(UInt32(c)) else {
        return false
    }
    return s.properties.generalCategory == .decimalNumber
}

/** Java's `Character.isLetter`. */
public func jIsLetter(_ c: UInt16) -> Bool {
    guard let s = Unicode.Scalar(UInt32(c)) else {
        return false
    }
    switch s.properties.generalCategory {
    case .uppercaseLetter, .lowercaseLetter, .titlecaseLetter, .modifierLetter, .otherLetter:
        return true
    default:
        return false
    }
}

public func jIsLetterOrDigit(_ c: UInt16) -> Bool {
    return jIsLetter(c) || jIsDigit(c)
}

/** Java's `Character.isWhitespace`. */
public func jIsWhitespace(_ c: UInt16) -> Bool {
    if c == 0x20 || (c >= 0x09 && c <= 0x0D) || (c >= 0x1C && c <= 0x1F) {
        return true
    }
    if c == 0xA0 || c == 0x2007 || c == 0x202F {
        return false
    }
    guard let s = Unicode.Scalar(UInt32(c)) else {
        return false
    }
    switch s.properties.generalCategory {
    case .spaceSeparator, .lineSeparator, .paragraphSeparator:
        return true
    default:
        return false
    }
}

/** A text of one UTF-16 unit: Java's `String.valueOf(char)`. */
public func jChar(_ c: UInt16) -> String {
    return String(decoding: [c], as: UTF16.self)
}

// ---------------------------------------------------------------------------------- text

extension String {
    /** The text of UTF-16 units. */
    public init(_ units: [UInt16]) {
        self = String(decoding: units, as: UTF16.self)
    }

    /** Java's `length()`: UTF-16 units. In a loop take `Array(s.utf16)` once instead. */
    public func jLength() -> Int {
        return utf16.count
    }

    /** Java's `charAt`. In a loop take `Array(s.utf16)` once instead. */
    public func jCharAt(_ i: Int) -> UInt16 {
        return utf16[utf16.index(utf16.startIndex, offsetBy: i)]
    }

    /** Java's `substring(from)`. */
    public func jSubstring(_ from: Int) -> String {
        let u = utf16
        return String(u[u.index(u.startIndex, offsetBy: from)...]) ?? String(decoding: Array(u)[from...], as: UTF16.self)
    }

    /** Java's `substring(from, to)`. */
    public func jSubstring(_ from: Int, _ to: Int) -> String {
        let u = utf16
        let a = u.index(u.startIndex, offsetBy: from)
        let b = u.index(u.startIndex, offsetBy: to)
        return String(u[a..<b]) ?? String(decoding: Array(u)[from..<to], as: UTF16.self)
    }

    /** Java's `indexOf(text, from)`: the place in UTF-16 units, -1 when it is not there. */
    public func jIndexOf(_ what: String, _ from: Int = 0) -> Int {
        let s = Array(utf16)
        let w = Array(what.utf16)
        let start = Swift.max(0, from)
        if w.isEmpty {
            return start <= s.count ? start : -1
        }
        if s.count < w.count {
            return -1
        }
        var i = start
        while i <= s.count - w.count {
            if s[i] == w[0] {
                var k = 1
                while k < w.count && s[i + k] == w[k] {
                    k += 1
                }
                if k == w.count {
                    return i
                }
            }
            i += 1
        }
        return -1
    }

    /** Java's `indexOf(char, from)`. */
    public func jIndexOf(_ c: UInt16, _ from: Int = 0) -> Int {
        var i = 0
        for u in utf16 {
            if i >= from && u == c {
                return i
            }
            i += 1
        }
        return -1
    }

    /** Java's `lastIndexOf(text)`. */
    public func jLastIndexOf(_ what: String) -> Int {
        let s = Array(utf16)
        let w = Array(what.utf16)
        if s.count < w.count {
            return -1
        }
        var i = s.count - w.count
        while i >= 0 {
            var k = 0
            while k < w.count && s[i + k] == w[k] {
                k += 1
            }
            if k == w.count {
                return i
            }
            i -= 1
        }
        return -1
    }

    public func jLastIndexOf(_ c: UInt16) -> Int {
        return jLastIndexOf(jChar(c))
    }

    public func jContains(_ what: String) -> Bool {
        return jIndexOf(what) >= 0
    }

    /** Java's `startsWith(prefix, offset)`. */
    public func jStartsWith(_ prefix: String, _ offset: Int = 0) -> Bool {
        let s = Array(utf16)
        let p = Array(prefix.utf16)
        if offset < 0 || offset + p.count > s.count {
            return false
        }
        for k in 0..<p.count where s[offset + k] != p[k] {
            return false
        }
        return true
    }

    public func jEndsWith(_ suffix: String) -> Bool {
        let s = Array(utf16)
        let p = Array(suffix.utf16)
        return p.count <= s.count && Array(s[(s.count - p.count)...]) == p
    }

    /** Java's `trim()`: everything up to the space character is taken off both ends. */
    public func jTrim() -> String {
        let s = Array(utf16)
        var from = 0
        var to = s.count
        while from < to && s[from] <= 0x20 {
            from += 1
        }
        while to > from && s[to - 1] <= 0x20 {
            to -= 1
        }
        return String(decoding: s[from..<to], as: UTF16.self)
    }

    /** Java's `strip()`: white space as `Character.isWhitespace` knows it. */
    public func jStrip() -> String {
        let s = Array(utf16)
        var from = 0
        var to = s.count
        while from < to && jIsWhitespace(s[from]) {
            from += 1
        }
        while to > from && jIsWhitespace(s[to - 1]) {
            to -= 1
        }
        return String(decoding: s[from..<to], as: UTF16.self)
    }

    /** Java's `isBlank()`. */
    public func jIsBlank() -> Bool {
        for u in utf16 where !jIsWhitespace(u) {
            return false
        }
        return true
    }

    public func jEqualsIgnoreCase(_ other: String?) -> Bool {
        guard let o = other else {
            return false
        }
        return self == o || (uppercased().lowercased() == o.uppercased().lowercased())
    }

    /** Java's `replace(target, replacement)`: every occurrence, read literally. */
    public func jReplace(_ target: String, _ replacement: String) -> String {
        if target.isEmpty {
            return self
        }
        let s = Array(utf16)
        let w = Array(target.utf16)
        let r = Array(replacement.utf16)
        var out: [UInt16] = []
        var i = 0
        while i < s.count {
            if i + w.count <= s.count && s[i] == w[0] && Array(s[i..<(i + w.count)]) == w {
                out.append(contentsOf: r)
                i += w.count
            } else {
                out.append(s[i])
                i += 1
            }
        }
        return String(decoding: out, as: UTF16.self)
    }

    /** Java's `hashCode()`. */
    public func jHashCode() -> Int {
        var h: Int32 = 0
        for u in utf16 {
            h = h &* 31 &+ Int32(u)
        }
        return Int(h)
    }

    /**
     * Java's `toLowerCase(Locale.ROOT)`. Swift's `lowercased()` on Linux has no rule for the Greek
     * sigma at the end of a word (ΣΟΣ is σος, not σοσ), so that rule is applied here.
     */
    public func jToLowerCase() -> String {
        let sigma: UInt32 = 0x3A3
        let source = Array(unicodeScalars)
        if !source.contains(where: { $0.value == sigma }) {
            return lowercased()
        }
        // is there a letter with case next to position i, looked for in steps of `step`?
        func casedBeside(_ i: Int, _ step: Int) -> Bool {
            var k = i + step
            while k >= 0 && k < source.count {
                let p = source[k].properties
                if !p.isCaseIgnorable {
                    return p.isCased
                }
                k += step
            }
            return false
        }
        var out = String.UnicodeScalarView()
        for i in 0..<source.count {
            if source[i].value == sigma {
                let last: Bool = casedBeside(i, -1) && !casedBeside(i, 1)
                out.append(last ? "\u{3C2}" : "\u{3C3}")
            } else {
                out.append(contentsOf: source[i].properties.lowercaseMapping.unicodeScalars)
            }
        }
        return String(out)
    }

    /** Java's `repeat(n)`. */
    public func jRepeat(_ n: Int) -> String {
        return String(repeating: self, count: Swift.max(0, n))
    }

    /** Java's `split(separator)` for a separator that is plain text, not a pattern: empty texts at the end are left out. */
    public func jSplit(_ separator: String, _ limit: Int = 0) -> JList<String> {
        var parts: [String] = []
        let s = Array(utf16)
        let w = Array(separator.utf16)
        var from = 0
        var i = 0
        if !w.isEmpty {
            while i + w.count <= s.count {
                if (limit <= 0 || parts.count < limit - 1) && s[i] == w[0] && Array(s[i..<(i + w.count)]) == w {
                    parts.append(String(decoding: s[from..<i], as: UTF16.self))
                    i += w.count
                    from = i
                } else {
                    i += 1
                }
            }
        }
        parts.append(String(decoding: s[from...], as: UTF16.self))
        if limit == 0 {
            while parts.count > 1 && parts[parts.count - 1].isEmpty {
                parts.removeLast()
            }
            if parts.count == 1 && parts[0].isEmpty && !s.isEmpty {
                parts.removeLast()
            }
        }
        return JList<String>(parts)
    }
}

/** Java's `String.join(separator, parts)`. */
public func jJoin(_ separator: String, _ parts: JList<String>) -> String {
    return parts.a.joined(separator: separator)
}

public func jJoin(_ separator: String, _ parts: [String]) -> String {
    return parts.joined(separator: separator)
}

/** Java's `StringBuilder`: an object, so that a method it is handed to writes into the same text. */
public final class StringBuilder: CustomStringConvertible {
    public var units: [UInt16] = []

    public init() {
    }

    public init(_ start: String) {
        units = Array(start.utf16)
    }

    @discardableResult
    public func append(_ s: String) -> StringBuilder {
        units.append(contentsOf: s.utf16)
        return self
    }

    @discardableResult
    public func append(_ s: String?) -> StringBuilder {
        units.append(contentsOf: (s ?? "null").utf16)
        return self
    }

    /** A character. */
    @discardableResult
    public func append(_ c: UInt16) -> StringBuilder {
        units.append(c)
        return self
    }

    @discardableResult
    public func append(_ v: Int) -> StringBuilder {
        units.append(contentsOf: String(v).utf16)
        return self
    }

    @discardableResult
    public func append(_ v: Double) -> StringBuilder {
        units.append(contentsOf: jStr(v).utf16)
        return self
    }

    @discardableResult
    public func append(_ v: Bool) -> StringBuilder {
        units.append(contentsOf: (v ? "true" : "false").utf16)
        return self
    }

    @discardableResult
    public func append(_ other: StringBuilder) -> StringBuilder {
        units.append(contentsOf: other.units)
        return self
    }

    /** A value of any kind, as `String.valueOf` writes it. */
    @discardableResult
    public func appendValue(_ v: Any?) -> StringBuilder {
        units.append(contentsOf: jStr(v).utf16)
        return self
    }

    /** Java's `appendCodePoint`. */
    @discardableResult
    public func appendCodePoint(_ c: Int) -> StringBuilder {
        if let s = Unicode.Scalar(UInt32(c)) {
            units.append(contentsOf: String(Character(s)).utf16)
        }
        return self
    }

    public func length() -> Int {
        return units.count
    }

    public func isEmpty() -> Bool {
        return units.isEmpty
    }

    public func charAt(_ i: Int) -> UInt16 {
        return units[i]
    }

    public func setLength(_ n: Int) {
        if n < units.count {
            units.removeLast(units.count - n)
        } else {
            units.append(contentsOf: [UInt16](repeating: 0, count: n - units.count))
        }
    }

    public func setCharAt(_ i: Int, _ c: UInt16) {
        units[i] = c
    }

    @discardableResult
    public func deleteCharAt(_ i: Int) -> StringBuilder {
        units.remove(at: i)
        return self
    }

    @discardableResult
    public func insert(_ at: Int, _ s: String) -> StringBuilder {
        units.insert(contentsOf: s.utf16, at: at)
        return self
    }

    @discardableResult
    public func reverse() -> StringBuilder {
        units.reverse()
        return self
    }

    public func toString() -> String {
        return String(decoding: units, as: UTF16.self)
    }

    public var description: String {
        return toString()
    }
}

// ---------------------------------------------------------------------------------- equality of values

/** Whether a value is one of the whole-number kinds. */
func jIsWhole(_ v: Any) -> Bool {
    return v is Int || v is Int64 || v is Int32
}

/**
 * Java's `Objects.equals` for document values: the same kind and the same content (the whole
 * number 1 is not the float 1.0), lists element by element, maps by their keys whatever the order.
 */
public func jEquals(_ a: Any?, _ b: Any?) -> Bool {
    guard let x = jValue(a) else {
        return jValue(b) == nil
    }
    guard let y = jValue(b) else {
        return false
    }
    if let s = x as? String {
        if let t = y as? String {
            return s == t
        }
        return false
    }
    if let s = x as? Bool {
        if let t = y as? Bool {
            return s == t
        }
        return false
    }
    if y is Bool {
        return false
    }
    if let s = x as? Int {
        if let t = y as? Int {
            return s == t
        }
        return false
    }
    if let s = x as? Double {
        if let t = y as? Double {
            // Double.equals: by the bits, so that not-a-number equals itself and 0.0 is not -0.0
            return s.bitPattern == t.bitPattern || (s.isNaN && t.isNaN)
        }
        return false
    }
    if let s = x as? AnyJList {
        guard let t = y as? AnyJList, s.anyCount == t.anyCount else {
            return false
        }
        for i in 0..<s.anyCount where !jEquals(s.anyGet(i), t.anyGet(i)) {
            return false
        }
        return true
    }
    if let s = x as? AnyJMap {
        guard let t = y as? AnyJMap, s.anyCount == t.anyCount else {
            return false
        }
        for k in s.anyKeys() {
            if !t.anyHas(k) || !jEquals(s.anyGet(k), t.anyGet(k)) {
                return false
            }
        }
        return true
    }
    if let s = x as? AnyHashable, let t = y as? AnyHashable {
        return s == t
    }
    return (x as AnyObject) === (y as AnyObject)
}

// ---------------------------------------------------------------------------------- patterns

/** Java's `Pattern` and `Matcher`, as far as the program uses them, over Foundation's regular expressions. */
public final class JPattern {
    public static let CASE_INSENSITIVE = 2
    public static let MULTILINE = 8
    public static let DOTALL = 32

    let regex: NSRegularExpression

    private init(_ regex: NSRegularExpression) {
        self.regex = regex
    }

    public static func compile(_ pattern: String, _ flags: Int = 0) -> JPattern {
        var options: NSRegularExpression.Options = []
        if flags & CASE_INSENSITIVE != 0 {
            options.insert(.caseInsensitive)
        }
        if flags & MULTILINE != 0 {
            options.insert(.anchorsMatchLines)
        }
        if flags & DOTALL != 0 {
            options.insert(.dotMatchesLineSeparators)
        }
        // a pattern of the program itself: one that Foundation cannot read is a mistake in the port
        return JPattern(try! NSRegularExpression(pattern: pattern, options: options))
    }

    public func matcher(_ text: String) -> JMatcher {
        return JMatcher(self, text)
    }

    /** Java's `Pattern.matches(pattern, text)`. */
    public static func matches(_ pattern: String, _ text: String) -> Bool {
        return compile(pattern).matcher(text).matches()
    }

    /** Java's `split`: empty texts at the end are left out. */
    public func split(_ text: String) -> JList<String> {
        let ns = NSString(string: text)
        var parts: [String] = []
        var from = 0
        for m in regex.matches(in: text, options: [], range: NSRange(location: 0, length: ns.length)) {
            if m.range.length == 0 {
                continue
            }
            parts.append(ns.substring(with: NSRange(location: from, length: m.range.location - from)))
            from = m.range.location + m.range.length
        }
        parts.append(ns.substring(from: from))
        while parts.count > 1 && parts[parts.count - 1].isEmpty {
            parts.removeLast()
        }
        return JList<String>(parts)
    }
}

public final class JMatcher {
    private let pattern: JPattern
    private let string: String
    private let text: NSString
    private var result: NSTextCheckingResult?
    private var searchFrom = 0

    init(_ pattern: JPattern, _ text: String) {
        self.pattern = pattern
        self.string = text
        self.text = NSString(string: text)
    }

    /** The whole text is the pattern. */
    public func matches() -> Bool {
        let all = NSRange(location: 0, length: text.length)
        if let m = pattern.regex.firstMatch(in: string, options: [.anchored], range: all), m.range.length == text.length {
            result = m
            return true
        }
        // the first way through the pattern may stop short of the end: ask for the end as well
        let whole = try? NSRegularExpression(pattern: "(?:" + pattern.regex.pattern + ")\\z", options: pattern.regex.options)
        if let m = whole?.firstMatch(in: string, options: [.anchored], range: all) {
            result = m
            return true
        }
        result = nil
        return false
    }

    /** The next place the pattern is found. */
    public func find() -> Bool {
        if searchFrom > text.length {
            result = nil
            return false
        }
        let range = NSRange(location: searchFrom, length: text.length - searchFrom)
        guard let m = pattern.regex.firstMatch(in: string, options: [.withTransparentBounds, .withoutAnchoringBounds], range: range) else {
            result = nil
            return false
        }
        result = m
        searchFrom = m.range.length == 0 ? m.range.location + 1 : m.range.location + m.range.length
        return true
    }

    /** The pattern is found at the start of the text. */
    public func lookingAt() -> Bool {
        result = pattern.regex.firstMatch(in: string, options: [.anchored], range: NSRange(location: 0, length: text.length))
        return result != nil
    }

    /** The text of a group; nil when the group took no part. */
    public func group(_ i: Int = 0) -> String? {
        guard let m = result, i < m.numberOfRanges else {
            return nil
        }
        let r = m.range(at: i)
        return r.location == NSNotFound ? nil : text.substring(with: r)
    }

    public func start(_ i: Int = 0) -> Int {
        guard let m = result else {
            return -1
        }
        let r = m.range(at: i)
        return r.location == NSNotFound ? -1 : r.location
    }

    public func end(_ i: Int = 0) -> Int {
        guard let m = result else {
            return -1
        }
        let r = m.range(at: i)
        return r.location == NSNotFound ? -1 : r.location + r.length
    }

    public func groupCount() -> Int {
        return pattern.regex.numberOfCaptureGroups
    }

    /** Java's `replaceAll(replacement)`: `$1` in the replacement is a group. */
    public func replaceAll(_ replacement: String) -> String {
        return pattern.regex.stringByReplacingMatches(in: string, options: [], range: NSRange(location: 0, length: text.length), withTemplate: replacement)
    }
}

extension String {
    /** Java's `matches(pattern)`. */
    public func jMatches(_ pattern: String) -> Bool {
        return JPattern.compile(pattern).matcher(self).matches()
    }

    /** Java's `replaceAll(pattern, replacement)`. */
    public func jReplaceAll(_ pattern: String, _ replacement: String) -> String {
        return JPattern.compile(pattern).matcher(self).replaceAll(replacement)
    }

    /** Java's `split(pattern)` for a separator that is a pattern. */
    public func jSplitPattern(_ pattern: String) -> JList<String> {
        return JPattern.compile(pattern).split(self)
    }
}

// ---------------------------------------------------------------------------------- smaller things

/** Java's `String.format("%0<width>x", v)` (and `%x` with a width of 0): lower-case hexadecimal, a negative number as its 32 bits. */
public func jHex(_ v: Int, _ width: Int = 0) -> String {
    let s = v < 0 ? String(UInt32(truncatingIfNeeded: v), radix: 16) : String(v, radix: 16)
    return s.count >= width ? s : String(repeating: "0", count: width - s.count) + s
}

/** Java's `String.format("%0<width>d", v)`. */
public func jPad(_ v: Int, _ width: Int) -> String {
    let s = String(v.magnitude)
    let body = s.count >= width - (v < 0 ? 1 : 0) ? s : String(repeating: "0", count: width - (v < 0 ? 1 : 0) - s.count) + s
    return (v < 0 ? "-" : "") + body
}

/** The code points of a text: what a Java loop with `codePointAt` and `Character.charCount` walks over. */
public func jCodePoints(_ s: String) -> [Int] {
    return s.unicodeScalars.map { Int($0.value) }
}

/** The text of one code point: Java's `Character.toChars`, `appendCodePoint`. */
public func jFromCodePoint(_ c: Int) -> String {
    guard let s = Unicode.Scalar(UInt32(c)) else {
        return "\u{FFFD}"
    }
    return String(Character(s))
}

/** Java's `Character.getType` of a code point, as Swift's category. Compare with `.control`, `.format`, `.unassigned`, `.privateUse`, `.surrogate`, `.lineSeparator`, `.paragraphSeparator`, `.spaceSeparator`, `.decimalNumber`. */
public func jCharType(_ c: Int) -> Unicode.GeneralCategory {
    guard let s = Unicode.Scalar(UInt32(c)) else {
        return .surrogate
    }
    return s.properties.generalCategory
}

/** Java's `Character.digit(c, radix)`: -1 when it is no digit of that radix. */
public func jDigit(_ c: Int, _ radix: Int) -> Int {
    var d = -1
    if c >= 48 && c <= 57 {
        d = c - 48
    } else if c >= 97 && c <= 122 {
        d = c - 97 + 10
    } else if c >= 65 && c <= 90 {
        d = c - 65 + 10
    } else if let s = Unicode.Scalar(UInt32(c)), s.properties.generalCategory == .decimalNumber, let n = s.properties.numericType, n == .decimal, let v = s.properties.numericValue {
        d = Int(v)
    }
    return d >= 0 && d < radix ? d : -1
}

/** Java's `Objects.hash(...)` and `List.hashCode()`: 31 times the hash so far plus the next, in 32 bits. */
public func jHash(_ parts: Int...) -> Int {
    var h: Int32 = 1
    for p in parts {
        h = h &* 31 &+ Int32(truncatingIfNeeded: p)
    }
    return Int(h)
}

/** Java's `Double.hashCode`. */
public func jHashCode(_ d: Double) -> Int {
    let bits = d.isNaN ? UInt64(0x7ff8000000000000) : d.bitPattern
    return Int(Int32(truncatingIfNeeded: bits ^ (bits >> 32)))
}

/** Java's `Long.hashCode`. */
public func jHashCode(_ v: Int) -> Int {
    let bits = UInt64(bitPattern: Int64(v))
    return Int(Int32(truncatingIfNeeded: bits ^ (bits >> 32)))
}

public func jHashCode(_ v: Bool) -> Int {
    return v ? 1231 : 1237
}

/** Java's `int` arithmetic that wraps around in 32 bits: the value an `int` would hold. */
public func jInt32(_ v: Int) -> Int {
    return Int(Int32(truncatingIfNeeded: v))
}

/** Java's `BitSet`. */
public final class JBitSet {
    private var words: [UInt64] = []

    public init() {
    }

    public init(_ bits: Int) {
        words = [UInt64](repeating: 0, count: (Swift.max(bits, 0) + 63) / 64)
    }

    public func get(_ i: Int) -> Bool {
        let w = i >> 6
        return w < words.count && (words[w] >> UInt64(i & 63)) & 1 == 1
    }

    public func set(_ i: Int) {
        let w = i >> 6
        while words.count <= w {
            words.append(0)
        }
        words[w] |= UInt64(1) << UInt64(i & 63)
    }

    public func set(_ i: Int, _ on: Bool) {
        if on {
            set(i)
        } else {
            clear(i)
        }
    }

    public func clear(_ i: Int) {
        let w = i >> 6
        if w < words.count {
            words[w] &= ~(UInt64(1) << UInt64(i & 63))
        }
    }

    public func clear() {
        words.removeAll()
    }

    public func cardinality() -> Int {
        var n = 0
        for w in words {
            n += w.nonzeroBitCount
        }
        return n
    }

    public func isEmpty() -> Bool {
        for w in words where w != 0 {
            return false
        }
        return true
    }

    /** The first set bit at or after `from`; -1 when there is none. */
    public func nextSetBit(_ from: Int) -> Int {
        var i = Swift.max(from, 0)
        while i < words.count * 64 {
            let w = words[i >> 6] >> UInt64(i & 63)
            if w != 0 {
                return i + w.trailingZeroBitCount
            }
            i = ((i >> 6) + 1) << 6
        }
        return -1
    }

    /** The first clear bit at or after `from`. */
    public func nextClearBit(_ from: Int) -> Int {
        var i = Swift.max(from, 0)
        while get(i) {
            i += 1
        }
        return i
    }

    public func or(_ other: JBitSet) {
        while words.count < other.words.count {
            words.append(0)
        }
        for i in 0..<other.words.count {
            words[i] |= other.words[i]
        }
    }

    public func and(_ other: JBitSet) {
        for i in 0..<words.count {
            words[i] &= i < other.words.count ? other.words[i] : 0
        }
    }

    public func andNot(_ other: JBitSet) {
        for i in 0..<Swift.min(words.count, other.words.count) {
            words[i] &= ~other.words[i]
        }
    }

    public func intersects(_ other: JBitSet) -> Bool {
        for i in 0..<Swift.min(words.count, other.words.count) where words[i] & other.words[i] != 0 {
            return true
        }
        return false
    }

    public func copy() -> JBitSet {
        let out = JBitSet()
        out.words = words
        return out
    }

    public func equals(_ other: JBitSet) -> Bool {
        let n = Swift.max(words.count, other.words.count)
        for i in 0..<n {
            if (i < words.count ? words[i] : 0) != (i < other.words.count ? other.words[i] : 0) {
                return false
            }
        }
        return true
    }
}

/** Java's `PriorityQueue`: the least element first, by a comparator. Among equal ones Java's order is the order of its heap, which this heap repeats. */
public final class JPriorityQueue<T> {
    private var heap: [T] = []
    private let cmp: (T, T) -> Int

    public init(_ cmp: @escaping (T, T) -> Int) {
        self.cmp = cmp
    }

    public func size() -> Int {
        return heap.count
    }

    public func isEmpty() -> Bool {
        return heap.isEmpty
    }

    @discardableResult
    public func add(_ v: T) -> Bool {
        heap.append(v)
        var k = heap.count - 1
        while k > 0 {
            let parent = (k - 1) >> 1
            if cmp(v, heap[parent]) >= 0 {
                break
            }
            heap[k] = heap[parent]
            k = parent
        }
        heap[k] = v
        return true
    }

    public func peek() -> T? {
        return heap.first
    }

    /** Takes the least element; nil when the queue is empty. */
    public func poll() -> T? {
        if heap.isEmpty {
            return nil
        }
        let result = heap[0]
        let x = heap.removeLast()
        let n = heap.count
        if n > 0 {
            var k = 0
            let half = n >> 1
            while k < half {
                var child = 2 * k + 1
                let right = child + 1
                if right < n && cmp(heap[child], heap[right]) > 0 {
                    child = right
                }
                if cmp(x, heap[child]) <= 0 {
                    break
                }
                heap[k] = heap[child]
                k = child
            }
            heap[k] = x
        }
        return result
    }

    public func clear() {
        heap.removeAll()
    }
}

/** The bytes of a file: Java's `Files.readAllBytes`. */
public func jReadBytes(_ path: String) throws -> [UInt8] {
    do {
        return [UInt8](try Data(contentsOf: URL(fileURLWithPath: path)))
    } catch {
        throw IOException(path, error)
    }
}

/** Writes a file anew: Java's `Files.write`. */
public func jWriteBytes(_ path: String, _ bytes: [UInt8]) throws {
    do {
        try Data(bytes).write(to: URL(fileURLWithPath: path))
    } catch {
        throw IOException(path, error)
    }
}
