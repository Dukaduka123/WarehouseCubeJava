import Foundation

/**
 * As much JSON as the talk with the desktop needs: objects become maps (`Json.Map`), arrays
 * lists (`[Any?]`), numbers doubles. Written by hand, so that it behaves as on the other phone.
 */
public final class Json {
    private init() {
    }

    public struct Malformed: Error, CustomStringConvertible {
        public let message: String

        public init(_ what: String) {
            self.message = what
        }

        public var description: String {
            return message
        }
    }

    /**
     * An object: names with their values, in the order in which the names were first put in
     * (Java's LinkedHashMap). A value is nil (null), a String, a Bool, a number, a `Json.Map`
     * or a list `[Any?]`.
     */
    public struct Map {
        private var names: [String] = []
        private var values: [Any?] = []
        private var index: [String: Int] = [:]

        public init() {
        }

        /** The value of a name; nil when there is none, or when it is null. */
        public func get(_ key: String) -> Any? {
            guard let at = index[key] else {
                return nil
            }
            return values[at]
        }

        public mutating func put(_ key: String, _ value: Any?) {
            if let at = index[key] {
                values[at] = value
                return
            }
            index[key] = names.count
            names.append(key)
            values.append(value)
        }

        public func containsKey(_ key: String) -> Bool {
            return index[key] != nil
        }

        public func size() -> Int {
            return names.count
        }

        public func isEmpty() -> Bool {
            return names.isEmpty
        }

        /** The names in their order. */
        public func keys() -> [String] {
            return names
        }

        /** The same names with the same values, in any order: Java's `Map.equals`. */
        public func equals(_ other: Map) -> Bool {
            if names.count != other.names.count {
                return false
            }
            for name in names {
                if !other.containsKey(name) {
                    return false
                }
                if !Json.equals(get(name), other.get(name)) {
                    return false
                }
            }
            return true
        }
    }

    /** Whether two values of a document are the same: numbers by their value, maps and lists member by member. */
    public static func equals(_ a: Any?, _ b: Any?) -> Bool {
        let x: Any? = unwrap(a)
        let y: Any? = unwrap(b)
        guard let p = x else {
            return y == nil
        }
        guard let q = y else {
            return false
        }
        if let s = p as? String {
            if let t = q as? String {
                return s == t
            }
            return false
        }
        if isBool(p) || isBool(q) {
            if let s = p as? Bool, let t = q as? Bool, isBool(p), isBool(q) {
                return s == t
            }
            return false
        }
        if let s = number(p) {
            if let t = number(q) {
                return s == t
            }
            return false
        }
        if let s = p as? Map {
            if let t = q as? Map {
                return s.equals(t)
            }
            return false
        }
        if let s = p as? [Any?] {
            guard let t = q as? [Any?] else {
                return false
            }
            if s.count != t.count {
                return false
            }
            for i in 0..<s.count {
                if !equals(s[i], t[i]) {
                    return false
                }
            }
            return true
        }
        return String(describing: p) == String(describing: q)
    }

    // ------------------------------------------------------------------ writing

    /** Text for a map of texts, numbers, truth values, nulls, maps and lists. */
    public static func write(_ value: Any?) -> String {
        var out: String = ""
        write(value, &out)
        return out
    }

    /** A value that is an Optional put into an `Any` is taken out of it; nil for an empty one. */
    private static func unwrap(_ value: Any?) -> Any? {
        guard let v = value else {
            return nil
        }
        let mirror = Mirror(reflecting: v)
        if let style = mirror.displayStyle {
            if style == Mirror.DisplayStyle.optional {
                if let child = mirror.children.first {
                    return unwrap(child.value)
                }
                return nil
            }
        }
        return v
    }

    private static func isBool(_ v: Any) -> Bool {
        return type(of: v) == Bool.self
    }

    /** A number as a double, as Java's `Number.doubleValue()`; nil for what is no number. */
    private static func number(_ v: Any) -> Double? {
        if isBool(v) {
            return nil
        }
        if let d = v as? Double {
            return d
        }
        if let f = v as? Float {
            return Double(f)
        }
        if let i = v as? Int {
            return Double(i)
        }
        if let i = v as? Int64 {
            return Double(i)
        }
        if let i = v as? Int32 {
            return Double(i)
        }
        if let i = v as? Int16 {
            return Double(i)
        }
        if let i = v as? Int8 {
            return Double(i)
        }
        if let i = v as? UInt {
            return Double(i)
        }
        if let i = v as? UInt64 {
            return Double(i)
        }
        if let i = v as? UInt32 {
            return Double(i)
        }
        if let i = v as? UInt16 {
            return Double(i)
        }
        if let i = v as? UInt8 {
            return Double(i)
        }
        return nil
    }

    private static func write(_ value: Any?, _ out: inout String) {
        guard let v = unwrap(value) else {
            out += "null"
            return
        }
        if let s = v as? String {
            quote(s, &out)
            return
        }
        if isBool(v) {
            if let b = v as? Bool {
                out += b ? "true" : "false"
                return
            }
        }
        if let d = number(v) {
            if d.isNaN || d.isInfinite {
                out += "null"
            } else if d == d.rounded(.toNearestOrEven) && abs(d) < 1e15 {
                out += String(Int64(d))
            } else {
                out += javaDouble(d)
            }
            return
        }
        if let m = v as? Map {
            out += "{"
            var first = true
            for name in m.keys() {
                if !first {
                    out += ","
                }
                first = false
                quote(name, &out)
                out += ":"
                write(m.get(name), &out)
            }
            out += "}"
            return
        }
        if let l = v as? [Any?] {
            out += "["
            var first = true
            for o in l {
                if !first {
                    out += ","
                }
                first = false
                write(o, &out)
            }
            out += "]"
            return
        }
        quote(String(describing: v), &out)
    }

    /** A number that is not whole as Java's `Double.toString` writes it: `12.34`, `1.0E-5`, `1.2345E10`. */
    private static func javaDouble(_ d: Double) -> String {
        let negative: Bool = d.sign == .minus
        let a: Double = abs(d)
        let parsed = jDigits(a)
        let ds: [Int] = parsed.digits
        let pointPos: Int = parsed.pointPos
        if ds.isEmpty {
            return negative ? "-0.0" : "0.0"
        }
        var s: String = negative ? "-" : ""
        if a >= 1e-3 && a < 1e7 {
            if pointPos <= 0 {
                s += "0."
                var zeros = 0
                while zeros < -pointPos {
                    s += "0"
                    zeros += 1
                }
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
            s += String(pointPos - 1)
        }
        return s
    }

    private static func quote(_ s: String, _ out: inout String) {
        out += "\""
        for scalar in s.unicodeScalars {
            let c: UInt32 = scalar.value
            if c == 0x22 {
                out += "\\\""
            } else if c == 0x5C {
                out += "\\\\"
            } else if c == 0x0A {
                out += "\\n"
            } else if c == 0x0D {
                out += "\\r"
            } else if c == 0x09 {
                out += "\\t"
            } else if c < 0x20 {
                var hex: String = String(c, radix: 16)
                while hex.count < 4 {
                    hex = "0" + hex
                }
                out += "\\u" + hex
            } else {
                out.unicodeScalars.append(scalar)
            }
        }
        out += "\""
    }

    // ------------------------------------------------------------------ reading

    public static func read(_ text: String) throws -> Any? {
        let r = Reader(text)
        let v: Any? = try r.value(0)
        r.space()
        if r.at < r.s.count {
            throw Malformed("text after the value")
        }
        return v
    }

    /** The object a text holds; a `Malformed` when it holds something else. */
    public static func object(_ text: String) throws -> Map {
        let v: Any? = try read(text)
        guard let m = v as? Map else {
            throw Malformed("not an object")
        }
        return m
    }

    public static func map(_ v: Any?) -> Map? {
        guard let given = v else {
            return nil
        }
        return given as? Map
    }

    public static func str(_ m: Map?, _ key: String) -> String? {
        guard let doc = m else {
            return nil
        }
        guard let v = doc.get(key) else {
            return nil
        }
        return v as? String
    }

    /** Reads the text by its UTF-16 units, as Java does: the places named in a `Malformed` count them. */
    private final class Reader {
        let s: [UInt16]
        var at: Int = 0

        init(_ text: String) {
            self.s = Array(text.utf16)
        }

        func space() {
            while at < s.count && (s[at] == 0x20 || s[at] == 0x09 || s[at] == 0x0D || s[at] == 0x0A) {
                at += 1
            }
        }

        func starts(_ word: String) -> Bool {
            let w: [UInt16] = Array(word.utf16)
            if at + w.count > s.count {
                return false
            }
            for i in 0..<w.count {
                if s[at + i] != w[i] {
                    return false
                }
            }
            return true
        }

        static func isNumberChar(_ c: UInt16) -> Bool {
            if c >= 0x30 && c <= 0x39 {
                return true
            }
            // + - . e E
            return c == 0x2B || c == 0x2D || c == 0x2E || c == 0x65 || c == 0x45
        }

        func value(_ depth: Int) throws -> Any? {
            if depth > 64 {
                throw Malformed("nested too deeply")
            }
            space()
            if at >= s.count {
                throw Malformed("the text ends early")
            }
            let c: UInt16 = s[at]
            if c == 0x7B {                             // {
                at += 1
                var m = Map()
                space()
                if peek(0x7D) {
                    return m
                }
                while true {
                    space()
                    let key: String = try string()
                    space()
                    try expect(0x3A, ":")
                    let member: Any? = try value(depth + 1)
                    m.put(key, member)
                    space()
                    if peek(0x7D) {
                        return m
                    }
                    try expect(0x2C, ",")
                }
            }
            if c == 0x5B {                             // [
                at += 1
                var l: [Any?] = []
                space()
                if peek(0x5D) {
                    return l
                }
                while true {
                    let member: Any? = try value(depth + 1)
                    l.append(member)
                    space()
                    if peek(0x5D) {
                        return l
                    }
                    try expect(0x2C, ",")
                }
            }
            if c == 0x22 {
                let text: String = try string()
                return text
            }
            if starts("true") {
                at += 4
                return true
            }
            if starts("false") {
                at += 5
                return false
            }
            if starts("null") {
                at += 4
                return nil
            }
            let from: Int = at
            while at < s.count && Reader.isNumberChar(s[at]) {
                at += 1
            }
            let digits: String = String(decoding: s[from..<at], as: UTF16.self)
            guard let number = Double(digits) else {
                throw Malformed("no value at " + String(from))
            }
            return number
        }

        func peek(_ c: UInt16) -> Bool {
            if at < s.count && s[at] == c {
                at += 1
                return true
            }
            return false
        }

        func expect(_ c: UInt16, _ shown: String) throws {
            if !peek(c) {
                throw Malformed("'\(shown)' expected at \(at)")
            }
        }

        /** Java's `Integer.parseInt(four characters, 16)`: nil when they are no number. */
        func hex4(_ from: Int) -> Int? {
            var i: Int = from
            let end: Int = from + 4
            var negative = false
            if s[i] == 0x2B || s[i] == 0x2D {
                negative = s[i] == 0x2D
                i += 1
            }
            var v = 0
            while i < end {
                let c: UInt16 = s[i]
                var d = -1
                if c >= 0x30 && c <= 0x39 {
                    d = Int(c) - 0x30
                } else if c >= 0x61 && c <= 0x66 {
                    d = Int(c) - 0x61 + 10
                } else if c >= 0x41 && c <= 0x46 {
                    d = Int(c) - 0x41 + 10
                }
                if d < 0 {
                    return nil
                }
                v = v * 16 + d
                i += 1
            }
            return negative ? -v : v
        }

        func string() throws -> String {
            try expect(0x22, "\"")
            var out: [UInt16] = []
            while true {
                if at >= s.count {
                    throw Malformed("a text does not end")
                }
                let c: UInt16 = s[at]
                at += 1
                if c == 0x22 {
                    return String(decoding: out, as: UTF16.self)
                }
                if c != 0x5C {
                    out.append(c)
                    continue
                }
                if at >= s.count {
                    throw Malformed("a text does not end")
                }
                let e: UInt16 = s[at]
                at += 1
                if e == 0x6E {                         // n
                    out.append(0x0A)
                } else if e == 0x74 {                  // t
                    out.append(0x09)
                } else if e == 0x72 {                  // r
                    out.append(0x0D)
                } else if e == 0x62 {                  // b
                    out.append(0x08)
                } else if e == 0x66 {                  // f
                    out.append(0x0C)
                } else if e == 0x75 {                  // u
                    if at + 4 > s.count {
                        throw Malformed("a text does not end")
                    }
                    guard let code = hex4(at) else {
                        throw Malformed("no character at " + String(at))
                    }
                    out.append(UInt16(truncatingIfNeeded: code))
                    at += 4
                } else {
                    out.append(e)
                }
            }
        }
    }
}
