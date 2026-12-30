import Foundation

/**
 * Number and text helpers with exactly the arithmetic and formatting the stored project files,
 * reports and plans were produced with. Every rounding in the application goes through here,
 * so that the same inputs give the same figures.
 *
 * Documents (projects, plans, freight lines) are kept as ordered maps and lists, the shape
 * they have in a project file: `PyDict` with values nil, `Bool`, `Int` (whole numbers),
 * `Double`, `String`, `PyList` or another such map. The typed accessors below read them.
 */
public enum Py {

    // ------------------------------------------------------------------ rounding and division

    /** Rounds to `digits` decimals, ties to even on the exact binary value. */
    public static func round(_ x: Double, _ digits: Int) -> Double {
        if x.isNaN || x.isInfinite {
            return x
        }
        let r = JDecimal(x).setScale(digits, .halfEven).doubleValue()
        if x.sign == .minus {
            return r == 0.0 ? -0.0 : -r
        }
        return r
    }

    /**
     * Rounds to a whole number, ties to even. A value that is not a number has no whole number
     * and is refused; an infinite one overflows.
     */
    public static func round(_ x: Double) throws -> Int {
        if x.isNaN {
            throw NumberFormatException("cannot convert float NaN to integer")
        }
        if x.isInfinite {
            throw ArithmeticException("cannot convert float infinity to integer")
        }
        return jLong(jRint(x))
    }

    /** Floor division for whole numbers (rounds toward minus infinity). */
    public static func floorDiv(_ a: Int, _ b: Int) -> Int {
        return jFloorDiv(a, b)
    }

    /**
     * Floor division for floats: the float result of `a // b`, computed from the exact
     * remainder so that it agrees with `mod` (`1.0 // 0.1` is 9.0).
     */
    public static func floorDiv(_ a: Double, _ b: Double) -> Double {
        let mod = a.truncatingRemainder(dividingBy: b)
        var div = (a - mod) / b
        if mod != 0 && (b < 0) != (mod < 0) {
            div -= 1.0
        }
        if div == 0 {
            return (a / b).sign == .minus ? -0.0 : 0.0
        }
        let whole = div.rounded(.down)
        return div - whole > 0.5 ? whole + 1.0 : whole
    }

    /** Modulo with the sign of the divisor. */
    public static func mod(_ a: Int, _ b: Int) -> Int {
        return jFloorMod(a, b)
    }

    public static func mod(_ a: Double, _ b: Double) -> Double {
        let r = a.truncatingRemainder(dividingBy: b)
        return r != 0 && (r < 0) != (b < 0) ? r + b : r
    }

    // ------------------------------------------------------------------ text of numbers

    /** The shortest text that reads back as the same float: `1.0`, `0.1`, `1e+16`, `1.5e-05`. */
    public static func repr(_ x: Double) -> String {
        if x.isNaN {
            return "nan"
        }
        if x.isInfinite {
            return x > 0 ? "inf" : "-inf"
        }
        if x == 0 {
            return x.sign == .minus ? "-0.0" : "0.0"
        }
        let parsed = jDigits(abs(x))
        var digits = ""
        for d in parsed.digits {
            digits += String(d)
        }
        let count = parsed.digits.count
        let exp10 = parsed.exp10                            // decimal exponent of the first digit
        let sign = x < 0 ? "-" : ""
        if exp10 < -4 || exp10 >= 16 {
            let mant = count == 1 ? digits : digits.jSubstring(0, 1) + "." + digits.jSubstring(1)
            let e = String(abs(exp10))
            return sign + mant + "e" + (exp10 < 0 ? "-" : "+") + (e.count < 2 ? "0" + e : e)
        }
        if exp10 < 0 {
            return sign + "0." + "0".jRepeat(-exp10 - 1) + digits
        }
        if count <= exp10 + 1 {
            return sign + digits + "0".jRepeat(exp10 + 1 - count) + ".0"
        }
        return sign + digits.jSubstring(0, exp10 + 1) + "." + digits.jSubstring(exp10 + 1)
    }

    /** Fixed decimals, ties to even on the exact value: the `f"{x:.2f}"` form. */
    public static func fixed(_ x: Double, _ digits: Int) -> String {
        if x.isNaN {
            return "nan"
        }
        if x.isInfinite {
            return x > 0 ? "inf" : "-inf"
        }
        let s = JDecimal(x).setScale(digits, .halfEven).plain()
        if x.sign == .minus {
            return "-" + s                                   // "-0.00" keeps its sign
        }
        return s
    }

    /** Fixed decimals with thousands separators: the `f"{x:,.1f}"` form. */
    public static func grouped(_ x: Double, _ digits: Int) -> String {
        var s = fixed(x, digits)
        let neg = s.hasPrefix("-")
        if neg {
            s = s.jSubstring(1)
        }
        let dot = s.jIndexOf(".")
        let whole = Array((dot < 0 ? s : s.jSubstring(0, dot)).utf16)
        let frac = dot < 0 ? "" : s.jSubstring(dot)
        let b = StringBuilder()
        for i in 0..<whole.count {
            if i > 0 && (whole.count - i) % 3 == 0 {
                b.append(",")
            }
            b.append(whole[i])
        }
        return (neg ? "-" : "") + b.toString() + frac
    }

    /** A whole number with thousands separators: the `f"{n:,}"` form. */
    public static func grouped(_ n: Int) -> String {
        let whole = Array(String(n.magnitude).utf16)
        let b = StringBuilder()
        for i in 0..<whole.count {
            if i > 0 && (whole.count - i) % 3 == 0 {
                b.append(",")
            }
            b.append(whole[i])
        }
        return (n < 0 ? "-" : "") + b.toString()
    }

    /** The general format `f"{x:g}"` / `"%g"`: six significant digits, no trailing zeros. */
    public static func general(_ x: Double) -> String {
        if x.isNaN {
            return "nan"
        }
        if x.isInfinite {
            return x > 0 ? "inf" : "-inf"
        }
        if x == 0 {
            return x.sign == .minus ? "-0" : "0"
        }
        let sign = x < 0 ? "-" : ""
        let d = JDecimal(x).roundSignificant(6, .halfEven)
        let exp10 = d.precision() - d.scale - 1
        if exp10 < -4 || exp10 >= 6 {
            let m = d.movePointLeft(exp10).stripTrailingZeros()
            let e = String(abs(exp10))
            return sign + m.plain() + "e" + (exp10 < 0 ? "-" : "+") + (e.count < 2 ? "0" + e : e)
        }
        return sign + d.stripTrailingZeros().plain()
    }

    /** `str()` of a document value: whole numbers without a point, floats as `repr`. */
    public static func str(_ v: Any?) -> String {
        guard let x = jValue(v) else {
            return "None"
        }
        if let b = x as? Bool {
            return b ? "True" : "False"
        }
        if let d = x as? Double {
            return repr(d)
        }
        return jStr(x)
    }

    // ------------------------------------------------------------------ truth and typed access

    /** Truth of a document value: null, false, 0, 0.0, "" and empty collections are false. */
    public static func truthy(_ v: Any?) -> Bool {
        guard let x = jValue(v) else {
            return false
        }
        if let b = x as? Bool {
            return b
        }
        if let i = x as? Int {
            return i != 0
        }
        if let d = x as? Double {
            return d != 0
        }
        if let s = x as? String {
            return !s.isEmpty
        }
        if let l = x as? AnyJList {
            return l.anyCount > 0
        }
        if let m = x as? AnyJMap {
            return m.anyCount > 0
        }
        return true
    }

    /** `a or b`: the first if it is truthy, else the second. */
    public static func or(_ a: Any?, _ b: Any?) -> Any? {
        return truthy(a) ? jValue(a) : jValue(b)
    }

    public static func or(_ a: String?, _ b: String) -> String {
        if let s = a, !s.isEmpty {
            return s
        }
        return b
    }

    public static func or(_ a: Double?, _ b: Double) -> Double {
        if let d = a, d != 0 {
            return d
        }
        return b
    }

    public static func or(_ a: Int?, _ b: Int) -> Int {
        if let i = a, i != 0 {
            return i
        }
        return b
    }

    public static func isNumber(_ v: Any?) -> Bool {
        guard let x = jValue(v) else {
            return false
        }
        if x is Bool {
            return false
        }
        return x is Int || x is Double || x is JBigInt
    }

    public static func isInt(_ v: Any?) -> Bool {
        guard let x = jValue(v) else {
            return false
        }
        return (!(x is Bool) && x is Int) || x is JBigInt
    }

    public static func isFloat(_ v: Any?) -> Bool {
        guard let x = jValue(v) else {
            return false
        }
        return !(x is Bool) && x is Double
    }

    private static func wrongKind(_ x: Any, _ wanted: String) -> ClassCastException {
        return ClassCastException("a " + String(describing: type(of: x)) + " is not " + wanted)
    }

    private static func missing() -> NullPointerException {
        return NullPointerException("a value that is needed is null")
    }

    /** Float value of a number; null stays nil. (Java: `Double x = Py.f(v)`.) */
    public static func fN(_ v: Any?) throws -> Double? {
        guard let x = jValue(v) else {
            return nil
        }
        if x is Bool {
            throw wrongKind(x, "a number")
        }
        if let d = x as? Double {
            return d
        }
        if let i = x as? Int {
            return Double(i)
        }
        if let n = x as? JBigInt {
            return n.doubleValue()
        }
        throw wrongKind(x, "a number")
    }

    /** Float value of a number that must be there. (Java: `double x = Py.f(v)`.) */
    public static func f(_ v: Any?) throws -> Double {
        guard let d = try fN(v) else {
            throw missing()
        }
        return d
    }

    public static func f(_ v: Any?, _ otherwise: Double) throws -> Double {
        return try fN(v) ?? otherwise
    }

    /** Whole value of a number (a float is cut toward zero); null stays nil. (Java: `Long n = Py.i(v)`.) */
    public static func iN(_ v: Any?) throws -> Int? {
        guard let x = jValue(v) else {
            return nil
        }
        if x is Bool {
            throw wrongKind(x, "a number")
        }
        if let i = x as? Int {
            return i
        }
        if let d = x as? Double {
            return jLong(d)
        }
        if let n = x as? JBigInt {
            return n.longValue()
        }
        throw wrongKind(x, "a number")
    }

    /** Whole value of a number that must be there. (Java: `long n = Py.i(v)`.) */
    public static func i(_ v: Any?) throws -> Int {
        guard let n = try iN(v) else {
            throw missing()
        }
        return n
    }

    public static func i(_ v: Any?, _ otherwise: Int) throws -> Int {
        return try iN(v) ?? otherwise
    }

    /** The text; null stays nil. */
    public static func sN(_ v: Any?) throws -> String? {
        guard let x = jValue(v) else {
            return nil
        }
        if let s = x as? String {
            return s
        }
        throw wrongKind(x, "text")
    }

    /** The text, which must be there. */
    public static func s(_ v: Any?) throws -> String {
        guard let t = try sN(v) else {
            throw missing()
        }
        return t
    }

    /** True for the value true and nothing else. */
    public static func b(_ v: Any?) -> Bool {
        if let x = jValue(v) as? Bool {
            return x
        }
        return false
    }

    /** The document; null stays nil. */
    public static func mapN(_ v: Any?) throws -> PyDict? {
        guard let x = jValue(v) else {
            return nil
        }
        if let m = x as? PyDict {
            return m
        }
        if let m = x as? AnyJMap {
            // a map of one kind of thing that was put into a document: its entries, in a new document
            let out = PyDict()
            for k in m.anyKeys() {
                out.put(jStr(k.base), m.anyGet(k))
            }
            return out
        }
        throw wrongKind(x, "a document")
    }

    /** The document, which must be there. */
    public static func map(_ v: Any?) throws -> PyDict {
        guard let m = try mapN(v) else {
            throw missing()
        }
        return m
    }

    /** The list; null stays nil. */
    public static func listN(_ v: Any?) throws -> PyList? {
        guard let x = jValue(v) else {
            return nil
        }
        if let l = x as? PyList {
            return l
        }
        if let l = x as? AnyJList {
            // a list of one kind of thing that was put into a document: its items, in a new list
            return PyList(l.anyItems())
        }
        throw wrongKind(x, "a list")
    }

    /** The list, which must be there. */
    public static func list(_ v: Any?) throws -> PyList {
        guard let l = try listN(v) else {
            throw missing()
        }
        return l
    }

    /**
     * The documents of a list, to read: the documents are the list's own, the list is a new one.
     * To add to the list or take from it, change `Py.list(v)`.
     */
    public static func maps(_ v: Any?) throws -> JList<PyDict> {
        if let typed = jValue(v) as? JList<PyDict> {
            return typed
        }
        let out = JList<PyDict>()
        for x in try list(v) {
            out.add(try map(x))
        }
        return out
    }

    public static func mapsN(_ v: Any?) throws -> JList<PyDict>? {
        if jValue(v) == nil {
            return nil
        }
        return try maps(v)
    }

    /** A new ordered map from alternating keys and values. */
    public static func dict(_ kv: Any?...) -> PyDict {
        let m = PyDict()
        var k = 0
        while k + 1 < kv.count {
            m.put(jValue(kv[k]) as! String, kv[k + 1])
            k += 2
        }
        return m
    }

    /** A new mutable list of the given values. */
    public static func listOf(_ values: Any?...) -> PyList {
        let out = PyList()
        for v in values {
            out.add(jValue(v))
        }
        return out
    }

    /** A deep copy of a document value: maps and lists are copied, everything else is shared (immutable). */
    public static func deepCopy(_ v: Any?) -> Any? {
        guard let x = jValue(v) else {
            return nil
        }
        if let m = x as? PyDict {
            let out = PyDict()
            for e in m.entrySet() {
                out.put(e.key, deepCopy(e.value))
            }
            return out
        }
        if let l = x as? PyList {
            let out = PyList()
            for item in l.a {
                out.add(deepCopy(item))
            }
            return out
        }
        return x
    }

    public static func copyMap(_ v: Any?) throws -> PyDict {
        return try map(deepCopy(v))
    }

    /**
     * Equality of document values: numbers compare by value whatever their type (1 == 1.0),
     * maps by content whatever their order, lists element by element.
     */
    public static func eq(_ a: Any?, _ b: Any?) -> Bool {
        guard let x = jValue(a) else {
            return jValue(b) == nil
        }
        guard let y = jValue(b) else {
            return false
        }
        if x is Bool || y is Bool {
            if let p = x as? Bool, let q = y as? Bool {
                return p == q
            }
            if let p = x as? Bool, isNumber(y) {
                return number(y) == (p ? 1 : 0)
            }
            if let q = y as? Bool, isNumber(x) {
                return number(x) == (q ? 1 : 0)
            }
            return false
        }
        if isNumber(x) && isNumber(y) {
            if let p = x as? Int, let q = y as? Int {
                return p == q
            }
            if let p = x as? JBigInt, let q = y as? JBigInt {
                return p == q
            }
            return number(x) == number(y)
        }
        if let p = x as? AnyJMap, let q = y as? AnyJMap {
            if p.anyCount != q.anyCount {
                return false
            }
            for k in p.anyKeys() {
                if !q.anyHas(k) || !eq(p.anyGet(k), q.anyGet(k)) {
                    return false
                }
            }
            return true
        }
        if let p = x as? AnyJList, let q = y as? AnyJList {
            if p.anyCount != q.anyCount {
                return false
            }
            for k in 0..<p.anyCount where !eq(p.anyGet(k), q.anyGet(k)) {
                return false
            }
            return true
        }
        return jEquals(x, y)
    }

    static func number(_ x: Any) -> Double {
        if let i = x as? Int {
            return Double(i)
        }
        if let n = x as? JBigInt {
            return n.doubleValue()
        }
        return (x as? Double) ?? Double.nan
    }

    // ------------------------------------------------------------------ the clock and stopping

    /**
     * Seconds on a clock that only moves forward, for time limits and run times.
     *
     * Every search looks at this clock while it works. A search running on a `Stoppable`
     * thread that has been told to stop ends here, with `Stopped`.
     */
    public static func perfCounter() throws -> Double {
        if let s = Thread.current.threadDictionary[Stoppable.key] as? Stoppable, s.stopRequested() {
            throw Stopped()
        }
        return Double(DispatchTime.now().uptimeNanoseconds) / 1e9
    }

    /** A thread whose work can be ended from outside: the work stops where it next looks at the clock. */
    public final class Stoppable {
        static let key = "WarehouseCube.Stoppable"
        private var thread: Thread? = nil
        private let flag = NSLock()
        private var stopped = false
        private let done = NSCondition()
        private var finished = false

        public init(_ work: @escaping () -> Void, _ name: String) {
            let t = Thread { [unowned self] in
                Thread.current.threadDictionary[Stoppable.key] = self
                work()
                Thread.current.threadDictionary.removeObject(forKey: Stoppable.key)
                self.done.lock()
                self.finished = true
                self.done.broadcast()
                self.done.unlock()
            }
            t.name = name
            t.stackSize = 64 << 20
            thread = t
        }

        /** Begins the work on its own thread. The one who starts it keeps this object until the work has ended. */
        public func start() {
            thread?.start()
        }

        /** Ask the work to end. It ends at its next look at `Py.perfCounter()`. */
        public func stopWork() {
            flag.lock()
            stopped = true
            flag.unlock()
        }

        public func stopRequested() -> Bool {
            flag.lock()
            defer { flag.unlock() }
            return stopped
        }

        /** Waits until the work has ended: Java's `join()`. */
        public func join() {
            done.lock()
            while !finished {
                done.wait()
            }
            done.unlock()
        }
    }

    /**
     * Thrown inside work that was told to stop. Not an exception that code in between should
     * handle: it is no `JException`, so `catch let e as JException` lets it pass.
     */
    public struct Stopped: Error {
        public init() {
        }
    }
}
