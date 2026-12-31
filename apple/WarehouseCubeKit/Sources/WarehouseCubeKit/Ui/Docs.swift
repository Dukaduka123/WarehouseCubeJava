import Foundation

/**
 * Reading and changing documents (projects, trucks, freight lines, plans, settings).
 *
 * A document is never changed in place. Every change makes a new map or list and leaves
 * the old one as it was; what did not change is shared. The state compares documents by
 * identity to tell whether something changed, so a document that was handed to the store
 * must not be written to afterwards.
 */
// PORT: a list of records in a document is a `PyList` when it was read from JSON and a
// `JList<PyDict>` when the interface made it. Read such a value with `list` or `maps`, which take
// both, never with `as? PyList`.
public enum Docs {

    // ------------------------------------------------------------------ reading

    public static func map(_ v: Any?) throws -> PyDict? {
        return try Py.mapN(v)
    }

    /** The map under a key, or null. */
    public static func map(_ doc: PyDict?, _ key: String) throws -> PyDict? {
        return try map(doc?.get(key))
    }

    /** The list; an empty list when there is none. */
    public static func list(_ v: Any?) throws -> PyList {
        return try Py.listN(v) ?? PyList()
    }

    /** The list under a key; an empty list when there is none. */
    public static func list(_ doc: PyDict?, _ key: String) throws -> PyList {
        return try list(doc?.get(key))
    }

    /** The list of records; an empty list when there is none. The same list gives the same object again. */
    public static func maps(_ v: Any?) throws -> JList<PyDict> {
        guard let x = jValue(v) else {
            return JList<PyDict>()
        }
        if let typed = x as? JList<PyDict> {
            return typed
        }
        if let l = x as? PyList {
            return try views.of(l)
        }
        return try Py.maps(x)
    }

    /** The list of records under a key; an empty list when there is none. */
    public static func maps(_ doc: PyDict?, _ key: String) throws -> JList<PyDict> {
        return try maps(doc?.get(key))
    }

    private static let views = Views()

    // PORT: not in the Java, where a list of records is the document's own list under another type.
    // The interface compares lists by identity to tell whether something changed, so a list asked
    // for as records twice must give one object, for as long as somebody holds the first.
    private final class Views {
        private struct Entry {
            weak var source: PyList?
            weak var view: JList<PyDict>?
        }

        private var entries: [ObjectIdentifier: Entry] = [:]
        private var sweepAt: Int = 256
        private let lock = NSLock()

        func of(_ source: PyList) throws -> JList<PyDict> {
            lock.lock()
            defer { lock.unlock() }
            let key = ObjectIdentifier(source)
            if let e = entries[key], e.source === source, let view = e.view, Views.same(source, view) {
                return view
            }
            let made: JList<PyDict> = try Py.maps(source)
            if entries.count >= sweepAt {
                entries = entries.filter { $0.value.source != nil && $0.value.view != nil }
                sweepAt = Swift.max(256, entries.count * 2)
            }
            entries[key] = Entry(source: source, view: made)
            return made
        }

        private static func same(_ source: PyList, _ view: JList<PyDict>) -> Bool {
            if source.count != view.count {
                return false
            }
            for i in 0..<view.count {
                guard let m = source.get(i) as? PyDict, m === view.get(i) else {
                    return false
                }
            }
            return true
        }
    }

    /** The text under a key, or null. */
    public static func str(_ doc: PyDict?, _ key: String) -> String? {
        guard let v = jValue(doc?.get(key)) else {
            return nil
        }
        return jStr(v as Any?)
    }

    /** The text under a key, or `otherwise` when it is missing. */
    public static func str(_ doc: PyDict?, _ key: String, _ otherwise: String) -> String {
        return str(doc, key) ?? otherwise
    }

    /** The number under a key, or null when it is missing or not a number. */
    public static func num(_ doc: PyDict?, _ key: String) -> Double? {
        return num(doc?.get(key))
    }

    public static func num(_ v: Any?) -> Double? {
        guard let x = jValue(v) else {
            return nil
        }
        return Py.isNumber(x) ? Py.number(x) : nil
    }

    /** The number under a key, or `otherwise` when it is missing. */
    public static func num(_ doc: PyDict?, _ key: String, _ otherwise: Double) -> Double {
        return num(doc, key) ?? otherwise
    }

    /** The whole number under a key, or `otherwise` when it is missing. */
    public static func integer(_ doc: PyDict?, _ key: String, _ otherwise: Int) -> Int {
        guard let d = num(doc, key) else {
            return otherwise
        }
        return jLong(d)
    }

    /** True only for a stored `true`. */
    public static func bool(_ doc: PyDict?, _ key: String) -> Bool {
        return Py.b(doc?.get(key))
    }

    /** The flag under a key, or `otherwise` when it is missing. */
    public static func bool(_ doc: PyDict?, _ key: String, _ otherwise: Bool) -> Bool {
        if let b = jValue(doc?.get(key)) as? Bool {
            return b
        }
        return otherwise
    }

    /** The first record for which the test holds, or null. */
    public static func find(_ list: JList<PyDict>, _ test: (PyDict) throws -> Bool) rethrows -> PyDict? {
        for m in list {
            if try test(m) {
                return m
            }
        }
        return nil
    }

    /** The record whose `key` has this value, or null. */
    public static func byKey(_ list: JList<PyDict>, _ key: String, _ value: Any?) -> PyDict? {
        for m in list {
            if same(m.get(key), value) {
                return m
            }
        }
        return nil
    }

    /**
     * Are two values the same to the interface? Text, flags and numbers by value (1 and 1.0
     * are the same number), documents and every other object only when they are the very same object.
     */
    public static func same(_ a: Any?, _ b: Any?) -> Bool {
        guard let x = jValue(a) else {
            return jValue(b) == nil
        }
        guard let y = jValue(b) else {
            return false
        }
        if type(of: x) is AnyClass || type(of: y) is AnyClass {
            if type(of: x) is AnyClass && type(of: y) is AnyClass {
                return (x as AnyObject) === (y as AnyObject)
            }
            return false
        }
        if Py.isNumber(x) && Py.isNumber(y) {
            return Py.number(x) == Py.number(y)
        }
        if let s = x as? String, let t = y as? String {
            return s == t
        }
        if let s = x as? Bool, let t = y as? Bool {
            return s == t
        }
        if x is Bool || y is Bool {
            return false
        }
        if let s = x as? AnyHashable, let t = y as? AnyHashable {        // the case of an enum
            return s == t
        }
        return false
    }

    // ------------------------------------------------------------------ making and changing

    /** A new document from alternating keys and values. */
    public static func of(_ kv: Any?...) -> PyDict {
        return dictOf(kv)
    }

    /** `of` for keys and values that are in an array already. */
    // PORT: Java hands an array on as the values themselves; Swift needs a method of another name.
    public static func dictOf(_ kv: [Any?]) -> PyDict {
        let m = PyDict()
        write(m, kv)
        return m
    }

    private static func write(_ m: PyDict, _ kv: [Any?]) {
        var i: Int = 0
        while i + 1 < kv.count {
            // the keys are written in the program itself: another kind of key is a mistake in it
            m.put(jValue(kv[i]) as! String, kv[i + 1])
            i += 2
        }
    }

    /** A new list of the given values. */
    public static func listOf(_ values: Any?...) -> PyList {
        let out = PyList()
        for v in values {
            out.add(jValue(v))
        }
        return out
    }

    /** A copy of the document with these keys set (alternating keys and values). The document given is untouched. */
    public static func with(_ doc: PyDict?, _ kv: Any?...) -> PyDict {
        let m: PyDict = doc?.copy() ?? PyDict()
        write(m, kv)
        return m
    }

    /** A copy of `base` with every key of each patch written over it, in turn. Null patches are skipped. */
    public static func merge(_ base: PyDict?, _ patches: PyDict?...) -> PyDict {
        let m: PyDict = base?.copy() ?? PyDict()
        for patch in patches {
            if let p = patch {
                m.putAll(p)
            }
        }
        return m
    }

    /** A copy of the document without these keys. */
    public static func without(_ doc: PyDict, _ keys: String...) -> PyDict {
        let m: PyDict = doc.copy()
        for k in keys {
            m.remove(k)
        }
        return m
    }

    /** A copy of the list with one more element at the end. */
    public static func append<T>(_ list: JList<T>, _ value: T) -> JList<T> {
        let out: JList<T> = list.copy()
        out.add(value)
        return out
    }

    /** A new list with every element passed through `change`. */
    public static func mapEach<T>(_ list: JList<T>, _ change: (T) throws -> T) rethrows -> JList<T> {
        let out = JList<T>()
        for v in list {
            out.add(try change(v))
        }
        return out
    }

    /** A new list of the elements for which the test holds. */
    public static func filter<T>(_ list: JList<T>, _ keep: (T) throws -> Bool) rethrows -> JList<T> {
        let out = JList<T>()
        for v in list {
            if try keep(v) {
                out.add(v)
            }
        }
        return out
    }

    /** A new list in which the records whose `key` has this value are replaced. */
    public static func replaceByKey(_ list: JList<PyDict>, _ key: String, _ value: Any?, _ with: PyDict) -> JList<PyDict> {
        return mapEach(list) { m in same(m.get(key), value) ? with : m }
    }

    /** A list as documents carry it. */
    public static func objects<T>(_ list: JList<T>) -> PyList {
        if let l = list as? PyList {
            return l
        }
        return PyList(list.anyItems())
    }
}
