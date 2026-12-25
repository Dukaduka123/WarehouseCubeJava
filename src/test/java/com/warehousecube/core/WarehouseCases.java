package com.warehousecube.core;

import com.warehousecube.testing.Golden;
import com.warehousecube.util.Json;
import com.warehousecube.util.Py;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * What the warehouse reference tests share: the fixed clock, the test action that writes
 * straight into a project, the "fits" rules, and the summary of a project that is compared
 * after every step. The reference files were produced with exactly the same helpers.
 */
final class WarehouseCases {
    private WarehouseCases() {
    }

    private static int ticks;

    /** A clock that starts again for every case and moves one second with every reading. */
    static void resetClock() {
        ticks = 0;
        Warehouse.clock = () -> {
            ticks += 1;
            int n = ticks;
            return String.format(java.util.Locale.ROOT, "2026-01-31T%02d:%02d:%02d+00:00", 10 + n / 3600, n / 60 % 60, n % 60);
        };
    }

    static void systemClock() {
        Warehouse.clock = Warehouse::systemNow;
    }

    static String digest(Object doc) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-1")
                    .digest(Json.dumps(doc, Json.style().sortKeys()).getBytes(StandardCharsets.UTF_8));
            StringBuilder b = new StringBuilder();
            for (byte x : hash) {
                b.append(String.format("%02x", x & 0xff));
            }
            return b.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The result, the message of a refusal, or the fact that the request broke down. */
    static Map<String, Object> outcome(Supplier<Object> fn) {
        try {
            return Py.dict("ok", fn.get());
        } catch (Planner.PlanError e) {
            return Py.dict("error", e.getMessage(), "kind", e instanceof Warehouse.WarehouseError ? "WarehouseError" : "PlanError");
        } catch (RuntimeException e) {
            return Py.dict("crash", e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    /** Compares an outcome with the reference; a breakdown only has to be one on both sides. */
    static void assertOutcome(String where, Object expected, Map<String, Object> actual) {
        Map<String, Object> exp = Py.map(expected);
        try {
            if (exp.containsKey("crash")) {
                if (!actual.containsKey("crash")) {
                    throw new AssertionError("expected the request to break down (" + exp.get("crash") + ") but got "
                            + Json.dumps(actual));
                }
                return;
            }
            if (actual.containsKey("crash")) {
                throw new AssertionError("broke down: " + actual.get("crash") + "; expected " + clip(Json.dumps(exp)));
            }
            Golden.assertSame(exp, actual, 0.0);
        } catch (AssertionError e) {
            throw new AssertionError(where + ": " + e.getMessage(), e);
        }
    }

    static String clip(String s) {
        return s.length() > 300 ? s.substring(0, 300) + "..." : s;
    }

    static void assertSame(String where, Object expected, Object actual) {
        try {
            Golden.assertSame(expected, actual, 0.0);
        } catch (AssertionError e) {
            throw new AssertionError(where + ": " + e.getMessage(), e);
        }
    }

    static Map<String, Object> copy(Object doc) {
        return Py.copyMap(doc);
    }

    static List<Object> sortedList(java.util.Set<String> values) {
        List<String> out = new ArrayList<>(values);
        out.sort(Json::compareCodePoints);
        return new ArrayList<>(out);
    }

    static Map<String, Object> units(Map<String, Object> project, boolean full) {
        Map<String, Object> res = outcome(() -> Warehouse.unitAssignments(project));
        if (res.containsKey("ok")) {
            List<Object> rows = Py.list(res.get("ok"));
            res = Py.dict("ok", Py.dict("n", (long) rows.size(), "sha1", digest(rows),
                    "rows", full || rows.size() <= 30 ? rows : null));
        }
        return res;
    }

    static Map<String, Object> inspect(Map<String, Object> project, boolean fullUnits) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("views", outcome(() -> Warehouse.views(project)));
        out.put("totals", outcome(() -> Warehouse.totals(project)));
        out.put("order_rows", outcome(() -> Warehouse.orderRows(project)));
        out.put("account", outcome(() -> Warehouse.account(project)));
        out.put("on", outcome(() -> Warehouse.onPallets(project)));
        out.put("assigned", outcome(() -> sortedList(Warehouse.assignedLabels(project))));
        out.put("next", outcome(() -> Warehouse.nextLabel(project)));
        out.put("next_sim", outcome(() -> Warehouse.nextLabel(project, "SIM")));
        out.put("units", units(project, fullUnits));
        return out;
    }

    /** A test action: writes straight into the project, to reach states the real actions refuse. */
    static String edit(Map<String, Object> project, Map<String, Object> a) {
        if (Py.truthy(a.get("ops"))) {
            for (Object o : Py.list(a.get("ops"))) {
                List<Object> op = Py.list(o);
                List<Object> path = Py.list(op.get(1));
                Object target = project;
                for (Object k : path.subList(0, path.size() - 1)) {
                    target = step(target, k);
                }
                Object lastKey = path.get(path.size() - 1);
                switch ((String) op.get(0)) {
                    case "set" -> {
                        if (target instanceof Map<?, ?>) {
                            Py.map(target).put((String) lastKey, Py.deepCopy(op.get(2)));
                        } else {
                            Py.list(target).set(((Number) lastKey).intValue(), Py.deepCopy(op.get(2)));
                        }
                    }
                    case "del" -> {
                        if (target instanceof Map<?, ?>) {
                            Py.map(target).remove((String) lastKey);
                        } else {
                            Py.list(target).remove(((Number) lastKey).intValue());
                        }
                    }
                    case "append" -> Py.list(step(target, lastKey)).add(Py.deepCopy(op.get(2)));
                    default -> throw new IllegalStateException("unknown edit " + op.get(0));
                }
            }
        }
        return Py.truthy(a.get("message")) ? (String) a.get("message") : "Edited.";
    }

    private static Object step(Object target, Object k) {
        return target instanceof Map<?, ?> ? Py.map(target).get(k) : Py.list(target).get(((Number) k).intValue());
    }

    static Warehouse.Fits fits(Object spec) {
        if (spec == null) {
            return null;
        }
        Map<String, Object> s = Py.map(spec);
        return contents -> {
            if (Py.truthy(s.get("never"))) {
                for (Object k : Py.list(s.get("never"))) {
                    if (contents.containsKey(k)) {
                        return false;
                    }
                }
            }
            long sum = 0;
            for (long n : contents.values()) {
                sum += n;
            }
            if (s.get("max_boxes") != null && sum > Py.i(s.get("max_boxes"))) {
                return false;
            }
            return s.get("max_kinds") == null || contents.size() <= Py.i(s.get("max_kinds"));
        };
    }

    static Map<String, Warehouse.Action> extras(Object fitsSpec, Object override) {
        Map<String, Warehouse.Action> extra = new LinkedHashMap<>();
        extra.put("x_edit", WarehouseCases::edit);
        Warehouse.Fits f = fits(fitsSpec);
        if (f != null) {
            extra.put("simulate", (project, a) -> Warehouse.aSimulate(project, a, f));
        }
        if (override != null) {
            extra.put((String) override, WarehouseCases::edit);
        }
        return extra;
    }

    static Map<String, Object> resultDoc(Warehouse.Result r) {
        return Py.dict("project", r.project(), "message", r.message());
    }

    /** One action on a raw project, as the reference recorded it: the result, and its summary when asked for. */
    static Map<String, Object> runApply(Map<String, Object> raw, Object action, Object fitsSpec, Object override,
            boolean withInspect) {
        resetClock();
        Map<String, Object> res = outcome(() -> resultDoc(
                Warehouse.apply(raw, Py.map(Py.deepCopy(action)), extras(fitsSpec, override))));
        if (res.containsKey("ok") && withInspect) {
            res.put("inspect", inspect(Py.map(Py.map(res.get("ok")).get("project")), false));
        }
        return res;
    }
}
