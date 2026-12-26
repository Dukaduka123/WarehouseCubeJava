package com.warehousecube.app;

import com.warehousecube.util.Py;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reading the parts of a request. A request is whatever JSON the caller sent, so every part
 * can be of any kind; these helpers take a part the way the methods use it and fail, with
 * the kind of failure {@link Api#call} reports, when it is of a kind that cannot be used.
 */
final class Args {
    private Args() {
    }

    /**
     * A request that cannot be handled because of what it holds: a part that is missing, or a
     * value of a kind that cannot be read. Reported as "The request could not be handled: ...".
     */
    static final class BadRequest extends RuntimeException {
        private static final long serialVersionUID = 1L;

        BadRequest(String message) {
            super(message);
        }

        /** A part that had to be there is not. */
        static BadRequest missing(String key) {
            return new BadRequest("'" + key + "' is missing");
        }
    }

    /**
     * A value that is used as something it is not (a list where a record belongs, for one).
     * Reported as "Something went wrong inside the application: ...".
     */
    static final class WrongKind extends RuntimeException {
        private static final long serialVersionUID = 1L;

        WrongKind(Object value, String wanted) {
            super("'" + kind(value) + "' object has no attribute '" + wanted + "'");
        }
    }

    /** The name of a value's kind, as it appears in messages. */
    static String kind(Object v) {
        if (v == null) {
            return "NoneType";
        }
        if (v instanceof Boolean) {
            return "bool";
        }
        if (v instanceof Long || v instanceof Integer || v instanceof BigInteger) {
            return "int";
        }
        if (v instanceof Number) {
            return "float";
        }
        if (v instanceof CharSequence) {
            return "str";
        }
        if (v instanceof List<?>) {
            return "list";
        }
        if (v instanceof Map<?, ?>) {
            return "dict";
        }
        return v.getClass().getSimpleName();
    }

    /**
     * A record that is asked for its entries: nothing (null, false, 0, "", an empty list)
     * counts as no record and gives null; a record is itself; anything else cannot be used.
     *
     * @param wanted what the record is asked for ("get" or "items"), for the message
     */
    static Map<String, Object> record(Object v, String wanted) {
        if (!Py.truthy(v)) {
            return null;
        }
        if (v instanceof Map<?, ?>) {
            return Py.map(v);
        }
        throw new WrongKind(v, wanted);
    }

    /** Like {@link #record}, with an empty record for nothing. */
    static Map<String, Object> recordOrEmpty(Object v, String wanted) {
        Map<String, Object> m = record(v, wanted);
        return m == null ? new LinkedHashMap<>() : m;
    }

    /** A value that must be a record whatever it is (also when it is nothing). */
    static Map<String, Object> mustBeRecord(Object v, String wanted) {
        if (v instanceof Map<?, ?>) {
            return Py.map(v);
        }
        throw new WrongKind(v, wanted);
    }

    /**
     * The items of a value that is gone through one by one: nothing gives no items, a list its
     * items, a record its keys, text its characters. A number cannot be gone through.
     */
    static List<Object> each(Object v) {
        if (!Py.truthy(v)) {
            return List.of();
        }
        if (v instanceof List<?>) {
            return Py.list(v);
        }
        if (v instanceof Map<?, ?> m) {
            return new ArrayList<>(m.keySet());
        }
        if (v instanceof CharSequence s) {
            List<Object> out = new ArrayList<>();
            s.toString().codePoints().forEach(c -> out.add(new String(Character.toChars(c))));
            return out;
        }
        throw new BadRequest("'" + kind(v) + "' object is not iterable");
    }

    /** Like {@link #each}, for a value that is gone through whatever it is: nothing cannot be gone through either. */
    static List<Object> iterate(Object v) {
        if (v == null || v instanceof Boolean || v instanceof Number) {
            throw new BadRequest("'" + kind(v) + "' object is not iterable");
        }
        return each(v);
    }

    /**
     * The project of a request about pallets: nothing counts as an empty project, a record is
     * itself, and anything else is not one.
     */
    static Map<String, Object> project(Object v) {
        if (!Py.truthy(v)) {
            return new LinkedHashMap<>();
        }
        if (v instanceof Map<?, ?>) {
            return Py.map(v);
        }
        throw new WrongKind(v, "get");
    }

    /**
     * A record whose entries are taken over into a new one: nothing counts as an empty record,
     * and anything else that is not a record cannot be handled.
     */
    static Map<String, Object> spread(Object v) {
        if (!Py.truthy(v)) {
            return new LinkedHashMap<>();
        }
        if (v instanceof Map<?, ?>) {
            return Py.map(v);
        }
        throw new BadRequest("'" + kind(v) + "' object is not a mapping");
    }

    /** The entry of a record that must be there. */
    static Object required(Map<String, Object> record, String key) {
        if (!record.containsKey(key)) {
            throw BadRequest.missing(key);
        }
        return record.get(key);
    }
}
