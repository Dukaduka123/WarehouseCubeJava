import Foundation

/**
 * Reading the parts of a request. A request is whatever JSON the caller sent, so every part
 * can be of any kind; these helpers take a part the way the methods use it and fail, with
 * the kind of failure `Api.call` reports, when it is of a kind that cannot be used.
 */
enum Args {

    /**
     * A request that cannot be handled because of what it holds: a part that is missing, or a
     * value of a kind that cannot be read. Reported as "The request could not be handled: ...".
     */
    final class BadRequest: JException {
        /** A part that had to be there is not. */
        static func missing(_ key: String) -> BadRequest {
            return BadRequest("'" + key + "' is missing")
        }
    }

    /**
     * A value that is used as something it is not (a list where a record belongs, for one).
     * Reported as "Something went wrong inside the application: ...".
     */
    final class WrongKind: JException {
        init(_ value: Any?, _ wanted: String) {
            let text: String = "'" + Args.kind(value) + "' object has no attribute '" + wanted + "'"
            super.init(text, nil)
        }
    }

    /** The name of a value's kind, as it appears in messages. */
    static func kind(_ v: Any?) -> String {
        guard let x = jValue(v) else {
            return "NoneType"
        }
        if x is Bool {
            return "bool"
        }
        if Py.isInt(x) {
            return "int"
        }
        if Py.isNumber(x) {
            return "float"
        }
        if x is String {
            return "str"
        }
        if x is AnyJList {
            return "list"
        }
        if x is AnyJMap {
            return "dict"
        }
        return String(describing: type(of: x))
    }

    // PORT: helpers. Java's `v instanceof Map<?, ?>` and `v instanceof List<?>`.
    static func isMap(_ v: Any?) -> Bool {
        return jValue(v) is AnyJMap
    }

    static func isList(_ v: Any?) -> Bool {
        return jValue(v) is AnyJList
    }

    // PORT: helper. Java's `"text".equals(v)` for a document value.
    static func isText(_ v: Any?, _ text: String) -> Bool {
        guard let s = jValue(v) as? String else {
            return false
        }
        return s == text
    }

    /**
     * A record that is asked for its entries: nothing (nil, false, 0, "", an empty list)
     * counts as no record and gives nil; a record is itself; anything else cannot be used.
     *
     * wanted: what the record is asked for ("get" or "items"), for the message
     */
    static func record(_ v: Any?, _ wanted: String) throws -> PyDict? {
        if !Py.truthy(v) {
            return nil
        }
        if isMap(v) {
            return try Py.map(v)
        }
        throw WrongKind(v, wanted)
    }

    /** Like `record`, with an empty record for nothing. */
    static func recordOrEmpty(_ v: Any?, _ wanted: String) throws -> PyDict {
        let m: PyDict? = try record(v, wanted)
        return m ?? PyDict()
    }

    /** A value that must be a record whatever it is (also when it is nothing). */
    static func mustBeRecord(_ v: Any?, _ wanted: String) throws -> PyDict {
        if isMap(v) {
            return try Py.map(v)
        }
        throw WrongKind(v, wanted)
    }

    /**
     * The items of a value that is gone through one by one: nothing gives no items, a list its
     * items, a record its keys, text its characters. A number cannot be gone through.
     */
    static func each(_ v: Any?) throws -> PyList {
        if !Py.truthy(v) {
            return PyList()
        }
        let x: Any? = jValue(v)
        if x is AnyJList {
            return try Py.list(x)
        }
        if let m = x as? AnyJMap {
            let out = PyList()
            for k in m.anyKeys() {
                out.add(k.base)
            }
            return out
        }
        if let s = x as? String {
            let out = PyList()
            for c in jCodePoints(s) {
                out.add(jFromCodePoint(c))
            }
            return out
        }
        throw BadRequest("'" + kind(v) + "' object is not iterable")
    }

    /** Like `each`, for a value that is gone through whatever it is: nothing cannot be gone through either. */
    static func iterate(_ v: Any?) throws -> PyList {
        let x: Any? = jValue(v)
        if x == nil || x is Bool || Py.isNumber(x) {
            throw BadRequest("'" + kind(v) + "' object is not iterable")
        }
        return try each(v)
    }

    /**
     * The project of a request about pallets: nothing counts as an empty project, a record is
     * itself, and anything else is not one.
     */
    static func project(_ v: Any?) throws -> PyDict {
        if !Py.truthy(v) {
            return PyDict()
        }
        if isMap(v) {
            return try Py.map(v)
        }
        throw WrongKind(v, "get")
    }

    /**
     * A record whose entries are taken over into a new one: nothing counts as an empty record,
     * and anything else that is not a record cannot be handled.
     */
    static func spread(_ v: Any?) throws -> PyDict {
        if !Py.truthy(v) {
            return PyDict()
        }
        if isMap(v) {
            return try Py.map(v)
        }
        throw BadRequest("'" + kind(v) + "' object is not a mapping")
    }

    /** The entry of a record that must be there. */
    static func required(_ record: PyDict, _ key: String) throws -> Any? {
        if !record.containsKey(key) {
            throw BadRequest.missing(key)
        }
        return record.get(key)
    }
}
