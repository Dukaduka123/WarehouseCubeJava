package com.warehousecube.testing;

import com.warehousecube.util.Json;
import com.warehousecube.util.Py;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Reference results and the comparison used by the reference tests: deep, order-sensitive for
 * lists, sensitive to whole number versus float, with floats equal to a relative 1e-9.
 */
public final class Golden {
    private Golden() {
    }

    /** Reads {@code src/test/resources/golden/<path>} as a document. */
    public static Object load(String path) {
        try (InputStream in = Golden.class.getResourceAsStream("/golden/" + path)) {
            if (in == null) {
                throw new IllegalStateException("No reference file golden/" + path);
            }
            return Json.loads(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    public static Map<String, Object> loadMap(String path) {
        return Py.map(load(path));
    }

    /** Fails with every difference found (up to 40), each with its path in the document. */
    public static void assertSame(Object expected, Object actual, String... ignoredKeys) {
        assertSame(expected, actual, 1e-9, ignoredKeys);
    }

    public static void assertSame(Object expected, Object actual, double relTol, String... ignoredKeys) {
        List<String> diffs = new ArrayList<>();
        compare("$", expected, actual, relTol, Set.of(ignoredKeys), diffs);
        if (!diffs.isEmpty()) {
            throw new AssertionError(diffs.size() + (diffs.size() >= 40 ? "+" : "") + " difference(s) from the reference:\n  "
                    + String.join("\n  ", diffs));
        }
    }

    private static String show(Object v) {
        String s = v == null ? "null" : (v instanceof String ? "\"" + v + "\"" : Py.str(v))
                + (v instanceof Long || v instanceof Integer ? " (int)" : v instanceof Double ? " (float)" : "");
        return s.length() > 160 ? s.substring(0, 160) + "..." : s;
    }

    private static void compare(String path, Object e, Object a, double tol, Set<String> ignore, List<String> out) {
        if (out.size() >= 40) {
            return;
        }
        if (e == null || a == null) {
            if (e != a) {
                out.add(path + ": expected " + show(e) + " but was " + show(a));
            }
            return;
        }
        if (e instanceof Map<?, ?> em) {
            if (!(a instanceof Map<?, ?> am)) {
                out.add(path + ": expected an object but was " + show(a));
                return;
            }
            for (Map.Entry<?, ?> x : em.entrySet()) {
                String k = String.valueOf(x.getKey());
                if (ignore.contains(k)) {
                    continue;
                }
                if (!am.containsKey(k)) {
                    out.add(path + "." + k + ": missing (expected " + show(x.getValue()) + ")");
                } else {
                    compare(path + "." + k, x.getValue(), am.get(k), tol, ignore, out);
                }
            }
            for (Object k : am.keySet()) {
                if (!em.containsKey(k) && !ignore.contains(String.valueOf(k))) {
                    out.add(path + "." + k + ": not in the reference (was " + show(am.get(k)) + ")");
                }
            }
            List<String> ek = new ArrayList<>();
            List<String> ak = new ArrayList<>();
            em.keySet().forEach(k -> { if (am.containsKey(k)) ek.add(String.valueOf(k)); });
            am.keySet().forEach(k -> { if (em.containsKey(k)) ak.add(String.valueOf(k)); });
            if (!ek.equals(ak)) {
                out.add(path + ": keys in another order: expected " + ek + " but was " + ak);
            }
            return;
        }
        if (e instanceof List<?> el) {
            if (!(a instanceof List<?> al)) {
                out.add(path + ": expected a list but was " + show(a));
                return;
            }
            if (el.size() != al.size()) {
                out.add(path + ": expected " + el.size() + " items but was " + al.size());
            }
            for (int i = 0; i < Math.min(el.size(), al.size()); i++) {
                compare(path + "[" + i + "]", el.get(i), al.get(i), tol, ignore, out);
            }
            return;
        }
        if (e instanceof Number en && !(e instanceof Boolean)) {
            if (!(a instanceof Number an) || a instanceof Boolean) {
                out.add(path + ": expected " + show(e) + " but was " + show(a));
                return;
            }
            if (Py.isInt(en) != Py.isInt(an)) {
                out.add(path + ": expected " + show(e) + " but was " + show(a));
                return;
            }
            double x = en.doubleValue();
            double y = an.doubleValue();
            boolean same = Py.isInt(en) ? en.longValue() == an.longValue()
                    : x == y || (Double.isNaN(x) && Double.isNaN(y)) || Math.abs(x - y) <= tol * Math.max(1.0, Math.max(Math.abs(x), Math.abs(y)));
            if (!same) {
                out.add(path + ": expected " + show(e) + " but was " + show(a));
            }
            return;
        }
        if (!e.equals(a)) {
            out.add(path + ": expected " + show(e) + " but was " + show(a));
        }
    }
}
