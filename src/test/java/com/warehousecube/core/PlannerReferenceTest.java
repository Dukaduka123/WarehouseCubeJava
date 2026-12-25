package com.warehousecube.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import com.warehousecube.engine.Truck;
import com.warehousecube.testing.Golden;
import com.warehousecube.util.Py;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Everything in the planner that does not search, and the second checker, against reference
 * results (parity/make_core_planner_golden.py): reading numbers, settings, trucks and freight
 * lines from valid, partial, wrong-typed and nonsensical input; every problem message; duplicate
 * keys; totals; fingerprints; engine options; plans built from given rows; plans re-checked after
 * edits; orientations. Whole documents are compared, every number exactly. Only the random
 * identifiers that the code itself makes up are set aside, after their shape is checked.
 */
class PlannerReferenceTest {

    private static List<Map<String, Object>> cases(String file, String key) {
        return Py.maps(Golden.loadMap("core/planner_" + file + ".json").get(key));
    }

    private static void failures(List<String> failures, int total) {
        if (!failures.isEmpty()) {
            fail(failures.size() + " of " + total + " cases differ:\n" + String.join("\n", failures.subList(0,
                    Math.min(12, failures.size()))));
        }
    }

    private interface Body {
        void run(Map<String, Object> c);
    }

    private static int replay(List<Map<String, Object>> cases, Body body) {
        List<String> failures = new ArrayList<>();
        int n = 0;
        for (Map<String, Object> c : cases) {
            try {
                body.run(c);
            } catch (AssertionError | RuntimeException e) {
                failures.add("case " + n + ": " + e);
            }
            n++;
        }
        failures(failures, n);
        return n;
    }

    @Test
    void numbersFromAnything() {
        int n = replay(cases("num", "cases"), c -> {
            Object value = c.get("value");
            if (c.containsKey("one")) {
                CoreCases.assertOutcome("num(" + CoreCases.brief(value) + ")", c.get("one"),
                        CoreCases.outcome(() -> Planner.num(Py.deepCopy(value))));
            } else {
                CoreCases.assertOutcome("num(" + CoreCases.brief(value) + ", " + c.get("default") + ")",
                        c.get("two"), CoreCases.outcome(() -> Planner.num(Py.deepCopy(value), c.get("default"))));
            }
        });
        assertTrue(n >= 400, "cases: " + n);
    }

    @Test
    void settings() {
        int n = replay(cases("settings", "cases"), c -> CoreCases.assertOutcome(CoreCases.brief(c.get("raw")),
                c.get("out"), CoreCases.outcome(() -> Planner.normalizeSettings(Py.copyMap(c.get("raw"))))));
        assertTrue(n >= 400, "cases: " + n);
    }

    @Test
    void trucksAndTheirProblems() {
        int n = replay(cases("trucks", "cases"), c -> {
            String where = CoreCases.brief(c.get("raw"));
            Map<String, Object> out = CoreCases.outcome(() -> Planner.normalizeTruck(Py.copyMap(c.get("raw"))));
            CoreCases.assertOutcome(where, c.get("out"), out);
            if (out.containsKey("result")) {
                Map<String, Object> t = Py.map(out.get("result"));
                CoreCases.assertOutcome("problems of " + where, c.get("problems"),
                        CoreCases.outcome(() -> Planner.truckProblems(Py.copyMap(t))));
                if (c.containsKey("effective")) {
                    CoreCases.assertOutcome("space of " + where, c.get("effective"),
                            CoreCases.outcome(() -> CoreCases.truckDoc(Planner.effectiveTruck(Py.copyMap(t)))));
                }
            }
        });
        assertTrue(n >= 400, "cases: " + n);
    }

    @Test
    void linesAndTheirProblems() {
        Map<String, Object> grouped = Planner.normalizeSettings(Py.dict("keep_orders_together", true));
        int n = replay(cases("lines", "cases"), c -> {
            String where = CoreCases.brief(c.get("raw"));
            Map<String, Object> out = CoreCases.outcome(() -> Planner.normalizeLine(Py.copyMap(c.get("raw"))));
            Map<String, Object> expected = Py.map(c.get("out"));
            if (out.containsKey("result") && Py.b(c.get("random_id"))) {
                // an identifier that was made up: its shape is checked, then it is given the reference's
                Map<String, Object> line = Py.map(out.get("result"));
                assertTrue(((String) line.get("id")).matches("f-[0-9a-f]{10}"), "made-up id " + line.get("id"));
                line.put("id", Py.map(expected.get("result")).get("id"));
            }
            CoreCases.assertOutcome(where, expected, out);
            if (!out.containsKey("result")) {
                return;
            }
            Map<String, Object> line = Py.map(out.get("result"));
            CoreCases.assertOutcome("problems of " + where, c.get("problems"),
                    CoreCases.outcome(() -> Planner.lineProblems(Py.copyMap(line))));
            CoreCases.assertOutcome("plannable " + where, c.get("plannable"),
                    CoreCases.outcome(() -> Planner.plannable(Py.copyMap(line))));
            CoreCases.assertOutcome("duplicate key of " + where, c.get("duplicate_key"),
                    CoreCases.outcome(() -> Planner.duplicateKey(line).toList()));
            if (c.containsKey("item")) {
                CoreCases.assertOutcome("item of " + where, c.get("item"),
                        CoreCases.outcome(() -> CoreCases.itemDoc(Planner.lineToItem(line, Planner.DEFAULT_SETTINGS))));
                CoreCases.assertOutcome("grouped item of " + where, c.get("item_grouped"),
                        CoreCases.outcome(() -> CoreCases.itemDoc(Planner.lineToItem(line, grouped))));
                CoreCases.assertOutcome("sizes of " + where, c.get("allowed_sizes"),
                        CoreCases.outcome(() -> sortedSizes(line)));
            }
        });
        assertTrue(n >= 600, "cases: " + n);
    }

    private static List<Object> sortedSizes(Map<String, Object> line) {
        List<Checks.Size> sizes = new ArrayList<>(Checks.allowedSizes(line));
        sizes.sort((a, b) -> a.l() != b.l() ? Double.compare(a.l(), b.l())
                : a.w() != b.w() ? Double.compare(a.w(), b.w()) : Double.compare(a.h(), b.h()));
        List<Object> out = new ArrayList<>();
        for (Checks.Size s : sizes) {
            out.add(Py.listOf(s.l(), s.w(), s.h()));
        }
        return out;
    }

    @Test
    void summaries() {
        int n = replay(cases("summary", "cases"), c -> CoreCases.assertOutcome("summary", c.get("summary"),
                CoreCases.outcome(() -> Planner.linesSummary(CoreCases.maps(Py.deepCopy(c.get("lines")))))));
        assertTrue(n >= 50, "cases: " + n);
    }

    @Test
    void fingerprints() {
        int n = replay(cases("hash", "cases"), c -> CoreCases.assertOutcome("fingerprint of " + c.get("text"),
                c.get("hash"), CoreCases.outcome(() -> Planner.inputHash(Py.maps(c.get("trucks")),
                        Py.maps(c.get("lines")), Py.map(c.get("settings"))))));
        assertTrue(n >= 25, "cases: " + n);
    }

    @Test
    void engineOptionsBudgetsAndStages() {
        int n = replay(cases("options", "cases"), c -> {
            Map<String, Object> s = Py.map(c.get("settings"));
            String where = CoreCases.brief(s);
            CoreCases.assertOutcome("budget " + where, c.get("time_budget"),
                    CoreCases.outcome(() -> Planner.timeBudget(s)));
            CoreCases.assertOutcome("stages " + where, c.get("stages"), CoreCases.outcome(() -> {
                List<Object> out = new ArrayList<>();
                for (Planner.Stage stage : Planner.planStages(s)) {
                    out.add(Py.listOf(stage.kind(), stage.mode(), stage.seconds()));
                }
                return out;
            }));
            CoreCases.assertOutcome("options " + where, c.get("options"),
                    CoreCases.outcome(() -> CoreCases.optionsDoc(Planner.packOptions(s))));
            CoreCases.assertOutcome("options with a mode " + where, c.get("options_mode"),
                    CoreCases.outcome(() -> CoreCases.optionsDoc(Planner.packOptions(s, "min_length", 3.25))));
            CoreCases.assertOutcome("options with an empty mode " + where, c.get("options_empty_mode"),
                    CoreCases.outcome(() -> CoreCases.optionsDoc(Planner.packOptions(s, "", null))));
        });
        assertTrue(n >= 100, "cases: " + n);
    }

    private static Object kw(Map<String, Object> kw, String key, Object otherwise) {
        return kw.containsKey(key) ? kw.get(key) : otherwise;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> build(Map<String, Object> c) {
        Map<String, Object> kw = Py.map(c.get("kwargs"));
        return Planner.buildPlan(Py.copyMap(c.get("truck")), CoreCases.maps(Py.deepCopy(c.get("lines"))),
                Py.copyMap(c.get("settings")), CoreCases.maps(Py.deepCopy(c.get("rows"))),
                CoreCases.maps(Py.deepCopy(c.get("unplaced"))),
                (String) kw(kw, "strategy", ""), ((Number) kw(kw, "runtime_s", 0.0)).doubleValue(),
                ((Number) kw(kw, "variants_run", 0L)).longValue(), ((Number) kw(kw, "variants_total", 0L)).longValue(),
                (List<String>) (List<?>) kw.get("notes"), ((Number) kw(kw, "load_number", 1L)).longValue(),
                Py.b(kw.get("edited")), Py.list(Py.deepCopy(kw.get("offsets"))), (String) kw(kw, "hash_value", ""),
                kw.get("plan_id"), (String) kw.get("search_label"));
    }

    /** A plan identifier that was made up has its shape; it is then replaced by the reference's stand-in. */
    static void settleId(Map<String, Object> out, String standIn) {
        if (out.containsKey("result")) {
            Map<String, Object> plan = Py.map(out.get("result"));
            assertTrue(String.valueOf(plan.get("id")).matches("p-[0-9a-f]{10}"), "made-up id " + plan.get("id"));
            plan.put("id", standIn);
        }
    }

    @Test
    void plansBuiltFromRows() {
        Map<String, Object> data = Golden.loadMap("core/planner_build.json");
        int n = replay(Py.maps(data.get("cases")), c -> {
            Map<String, Object> out = CoreCases.outcome(() -> build(c));
            if (!Py.map(c.get("kwargs")).containsKey("plan_id")) {
                settleId(out, "p-");
            }
            CoreCases.assertOutcome((String) c.get("name"), c.get("out"), out);
        });
        assertTrue(n >= 20, "cases: " + n);
        Truck truck = Planner.effectiveTruck(Py.map(data.get("truck")));
        for (Map<String, Object> r : Py.maps(data.get("reasons"))) {
            assertEquals(r.get("out"), Planner.refineReason((String) r.get("reason"), Py.map(r.get("line")), truck),
                    CoreCases.brief(r));
        }
    }

    @SuppressWarnings("unchecked")
    private static Object applyOps(Object base, List<Object> ops) {
        Object plan = Py.deepCopy(base);
        for (Object each : ops) {
            List<Object> op = Py.list(each);
            String kind = (String) op.get(0);
            int tail = kind.equals("set") || kind.equals("add") || kind.equals("swap") ? 2 : 1;
            Object target = plan;
            for (Object k : op.subList(1, op.size() - tail)) {
                target = target instanceof List<?> l ? l.get(((Number) k).intValue()) : ((Map<String, Object>) target).get(k);
            }
            Object last = op.get(op.size() - 1);
            Object before = op.get(op.size() - 2);
            switch (kind) {
                case "set" -> put(target, before, Py.deepCopy(last));
                case "add" -> {
                    Object old = get(target, before);
                    put(target, before, Values.add(old, last));
                }
                case "del" -> {
                    if (target instanceof List<?> l) {
                        l.remove(((Number) last).intValue());
                    } else {
                        ((Map<String, Object>) target).remove(last);
                    }
                }
                case "append" -> ((List<Object>) target).add(Py.deepCopy(last));
                case "swap" -> {
                    Object a = get(target, before);
                    Object b = get(target, last);
                    put(target, before, b);
                    put(target, last, a);
                }
                default -> throw new IllegalStateException(kind);
            }
        }
        return plan;
    }

    @SuppressWarnings("unchecked")
    private static Object get(Object target, Object key) {
        return target instanceof List<?> l ? l.get(((Number) key).intValue()) : ((Map<String, Object>) target).get(key);
    }

    @SuppressWarnings("unchecked")
    private static void put(Object target, Object key, Object value) {
        if (target instanceof List<?>) {
            ((List<Object>) target).set(((Number) key).intValue(), value);
        } else {
            ((Map<String, Object>) target).put((String) key, value);
        }
    }

    @Test
    void plansCheckedAgainAfterEdits() {
        Map<String, Object> data = Golden.loadMap("core/planner_check.json");
        Map<String, Object> bases = Py.map(data.get("bases"));
        int n = replay(Py.maps(data.get("cases")), c -> {
            Map<String, Object> edited = Py.map(applyOps(bases.get((String) c.get("base")), Py.list(c.get("ops"))));
            Map<String, Object> out = CoreCases.outcome(() -> Planner.checkPlan(edited));
            if (Py.b(c.get("random_id"))) {
                settleId(out, "p-");
            }
            CoreCases.assertOutcome(c.get("base") + " " + CoreCases.brief(c.get("ops")), c.get("out"), out);
        });
        assertTrue(n >= 120, "cases: " + n);
    }

    @Test
    void orientations() {
        int n = replay(cases("orientations", "cases"), c -> CoreCases.assertOutcome("line " + c.get("index"),
                c.get("out"), CoreCases.outcome(() -> Planner.orientations(Py.copyMap(c.get("plan")),
                        ((Number) c.get("index")).longValue()))));
        assertTrue(n >= 20, "cases: " + n);
    }
}
