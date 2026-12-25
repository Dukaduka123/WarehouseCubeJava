package com.warehousecube.ui.lib;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Reading and changing documents (projects, trucks, freight lines, plans, settings).
 *
 * <p>A document is never changed in place. Every change makes a new map or list and leaves
 * the old one as it was; what did not change is shared. The state compares documents by
 * identity to tell whether something changed, so a document that was handed to the store
 * must not be written to afterwards.
 */
public final class Docs {
    private Docs() {
    }

    // ------------------------------------------------------------------ reading

    @SuppressWarnings("unchecked")
    public static Map<String, Object> map(Object v) {
        return (Map<String, Object>) v;
    }

    /** The map under a key, or null. */
    public static Map<String, Object> map(Map<String, Object> doc, String key) {
        return doc == null ? null : map(doc.get(key));
    }

    @SuppressWarnings("unchecked")
    public static List<Object> list(Object v) {
        return v == null ? List.of() : (List<Object>) v;
    }

    /** The list under a key; an empty list when there is none. */
    public static List<Object> list(Map<String, Object> doc, String key) {
        return doc == null ? List.of() : list(doc.get(key));
    }

    @SuppressWarnings("unchecked")
    public static List<Map<String, Object>> maps(Object v) {
        return v == null ? List.of() : (List<Map<String, Object>>) v;
    }

    /** The list of records under a key; an empty list when there is none. */
    public static List<Map<String, Object>> maps(Map<String, Object> doc, String key) {
        return doc == null ? List.of() : maps(doc.get(key));
    }

    /** The text under a key, or null. */
    public static String str(Map<String, Object> doc, String key) {
        Object v = doc == null ? null : doc.get(key);
        return v == null ? null : v.toString();
    }

    /** The text under a key, or {@code otherwise} when it is missing. */
    public static String str(Map<String, Object> doc, String key, String otherwise) {
        String s = str(doc, key);
        return s == null ? otherwise : s;
    }

    /** The number under a key, or null when it is missing or not a number. */
    public static Double num(Map<String, Object> doc, String key) {
        return num(doc == null ? null : doc.get(key));
    }

    public static Double num(Object v) {
        return v instanceof Number n ? Double.valueOf(n.doubleValue()) : null;
    }

    /** The number under a key, or {@code otherwise} when it is missing. */
    public static double num(Map<String, Object> doc, String key, double otherwise) {
        Double d = num(doc, key);
        return d == null ? otherwise : d;
    }

    /** The whole number under a key, or {@code otherwise} when it is missing. */
    public static long integer(Map<String, Object> doc, String key, long otherwise) {
        Double d = num(doc, key);
        return d == null ? otherwise : (long) d.doubleValue();
    }

    /** True only for a stored {@code true}. */
    public static boolean bool(Map<String, Object> doc, String key) {
        return doc != null && Boolean.TRUE.equals(doc.get(key));
    }

    /** The flag under a key, or {@code otherwise} when it is missing. */
    public static boolean bool(Map<String, Object> doc, String key, boolean otherwise) {
        Object v = doc == null ? null : doc.get(key);
        return v instanceof Boolean b ? b : otherwise;
    }

    /** The first record for which the test holds, or null. */
    public static Map<String, Object> find(List<Map<String, Object>> list, Predicate<Map<String, Object>> test) {
        for (Map<String, Object> m : list) {
            if (test.test(m)) {
                return m;
            }
        }
        return null;
    }

    /** The record whose {@code key} has this value, or null. */
    public static Map<String, Object> byKey(List<Map<String, Object>> list, String key, Object value) {
        for (Map<String, Object> m : list) {
            if (same(m.get(key), value)) {
                return m;
            }
        }
        return null;
    }

    /**
     * Are two values the same to the interface? Text, flags and numbers by value (1 and 1.0
     * are the same number), documents and every other object only when they are the very same object.
     */
    public static boolean same(Object a, Object b) {
        if (a == b) {
            return true;
        }
        if (a == null || b == null) {
            return false;
        }
        if (a instanceof Number x && b instanceof Number y) {
            return x.doubleValue() == y.doubleValue();
        }
        if (a instanceof CharSequence || a instanceof Boolean || a instanceof Character || a instanceof Enum) {
            return a.equals(b);
        }
        return false;
    }

    // ------------------------------------------------------------------ making and changing

    /** A new document from alternating keys and values. */
    public static Map<String, Object> of(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }

    /** A new list of the given values. */
    public static List<Object> listOf(Object... values) {
        List<Object> out = new ArrayList<>(values.length);
        Collections.addAll(out, values);
        return out;
    }

    /** A copy of the document with these keys set (alternating keys and values). The document given is untouched. */
    public static Map<String, Object> with(Map<String, Object> doc, Object... kv) {
        Map<String, Object> m = doc == null ? new LinkedHashMap<>() : new LinkedHashMap<>(doc);
        for (int i = 0; i < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }

    /** A copy of {@code base} with every key of each patch written over it, in turn. Null patches are skipped. */
    @SafeVarargs
    public static Map<String, Object> merge(Map<String, Object> base, Map<String, Object>... patches) {
        Map<String, Object> m = base == null ? new LinkedHashMap<>() : new LinkedHashMap<>(base);
        for (Map<String, Object> p : patches) {
            if (p != null) {
                m.putAll(p);
            }
        }
        return m;
    }

    /** A copy of the document without these keys. */
    public static Map<String, Object> without(Map<String, Object> doc, String... keys) {
        Map<String, Object> m = new LinkedHashMap<>(doc);
        for (String k : keys) {
            m.remove(k);
        }
        return m;
    }

    /** A copy of the list with one more element at the end. */
    public static <T> List<T> append(List<T> list, T value) {
        List<T> out = new ArrayList<>(list.size() + 1);
        out.addAll(list);
        out.add(value);
        return out;
    }

    /** A new list with every element passed through {@code change}. */
    public static <T> List<T> mapEach(List<T> list, Function<T, T> change) {
        List<T> out = new ArrayList<>(list.size());
        for (T v : list) {
            out.add(change.apply(v));
        }
        return out;
    }

    /** A new list of the elements for which the test holds. */
    public static <T> List<T> filter(List<T> list, Predicate<T> keep) {
        List<T> out = new ArrayList<>();
        for (T v : list) {
            if (keep.test(v)) {
                out.add(v);
            }
        }
        return out;
    }

    /** A new list in which the records whose {@code key} has this value are replaced. */
    public static List<Map<String, Object>> replaceByKey(List<Map<String, Object>> list, String key, Object value, Map<String, Object> with) {
        return mapEach(list, m -> same(m.get(key), value) ? with : m);
    }

    /** A list as documents carry it. */
    @SuppressWarnings("unchecked")
    public static List<Object> objects(List<?> list) {
        return (List<Object>) list;
    }
}
