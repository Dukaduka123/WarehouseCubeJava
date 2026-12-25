package com.warehousecube.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import com.warehousecube.testing.Golden;
import com.warehousecube.util.Py;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Whole searches against reference plans (parity/make_core_planner_golden.py, part "plans"): all
 * search modes and objectives, every setting, trucks with clearances, structures and axle limits,
 * unknown weights, orders, stops and priorities, freight that stays in place, and the stages of
 * Maximum Cube including the seeded stage that tries other loading orders.
 *
 * <p>A search has a time limit, so a result is a reference only when the clock had no hand in
 * it. Every case therefore sets a limit far above what it needs (600 s, or 1500 s for Maximum
 * Cube), and this test requires of every run what the reference script required of its own: all
 * strategies were run ({@code variants_run == variants_total}), nothing was left behind for lack
 * of time, the run took a small part of its shortest stage, and the stage that tries other orders
 * ended at its cap of 200 rounds or because everything was loaded, not at its time. What cannot be
 * compared, and is not: the run time itself (the figure and its mention in the result statement),
 * the made-up plan identifier, and the fraction reported while other orders are tried, which is
 * read off the clock.
 *
 * <p>Long placement lists are kept in the reference by their first and last rows and a digest of
 * all rows; the digest is compared for every plan, so every coordinate of every unit counts.
 */
class PlannerPlansReferenceTest {

    private static final Map<String, Object> DATA = Golden.loadMap("core/planner_plans.json");

    private static Map<String, Object> eventDoc(Map<String, Object> ev) {
        Map<String, Object> plan = Py.map(ev.get("plan"));
        String stage = (String) ev.get("stage");
        Map<String, Object> seen = null;
        if (plan != null) {
            Map<String, Object> summary = Py.map(plan.get("summary"));
            seen = Py.dict("valid", plan.get("valid"), "strategy", summary.get("strategy"),
                    "loaded_units", summary.get("loaded_units"),
                    "placements_digest", CoreCases.digest(plan.get("placements")),
                    "variants_run", summary.get("variants_run"), "notes", new ArrayList<>(Py.list(plan.get("notes"))));
        }
        return Py.dict("stage", stage, "fraction", stage.contains("other loading orders") ? null : ev.get("fraction"),
                "plan", seen);
    }

    /** The plan in the form of the reference: without clock and random id, long row lists cut. */
    private static void settle(Map<String, Object> plan, long rowsInFull) {
        assertTrue(String.valueOf(plan.get("id")).matches("p-[0-9a-f]{10}"), "made-up id " + plan.get("id"));
        plan.put("id", "p-");
        Map<String, Object> summary = Py.map(plan.get("summary"));
        summary.put("runtime_s", 0.0);
        summary.put("result_statement",
                ((String) summary.get("result_statement")).replaceAll("\\(\\d+\\.\\d s", "(T s"));
        List<Object> rows = Py.list(plan.get("placements"));
        plan.put("placements_digest", CoreCases.digest(rows));
        plan.put("placements_count", (long) rows.size());
        if (rows.size() > rowsInFull + 6) {
            List<Object> cut = new ArrayList<>(rows.subList(0, (int) rowsInFull));
            cut.addAll(rows.subList(rows.size() - 6, rows.size()));
            plan.put("placements", cut);
            plan.put("placements_cut", true);
        } else {
            plan.put("placements_cut", false);
        }
    }

    private static void run(Map<String, Object> c, long rowsInFull) {
        String name = (String) c.get("name");
        Map<String, Object> truck = Planner.normalizeTruck(Py.copyMap(c.get("truck")));
        List<Map<String, Object>> lines = new ArrayList<>();
        for (Map<String, Object> raw : Py.maps(c.get("lines"))) {
            lines.add(Planner.normalizeLine(Py.copyMap(raw)));
        }
        Map<String, Object> settings = Planner.normalizeSettings(Py.copyMap(c.get("settings")));
        Map<String, Object> kw = Py.map(c.get("kwargs"));
        List<Map<String, Object>> keep = CoreCases.maps(Py.deepCopy(c.get("keep")));
        List<Object> events = new ArrayList<>();
        double t0 = Py.perfCounter();
        Map<String, Object> out = CoreCases.outcome(() -> Planner.planTruck(truck, lines, settings,
                ev -> events.add(eventDoc(ev)),
                kw.containsKey("load_number") ? ((Number) kw.get("load_number")).longValue() : 1,
                Py.list(Py.deepCopy(kw.get("offsets"))),
                kw.containsKey("hash_value") ? (String) kw.get("hash_value") : "",
                kw.containsKey("truck_label") ? (String) kw.get("truck_label") : "", keep,
                kw.containsKey("seed") ? ((Number) kw.get("seed")).longValue() : 20240601));
        double took = Py.perfCounter() - t0;
        if (out.containsKey("result")) {
            Map<String, Object> plan = Py.map(out.get("result"));
            Map<String, Object> summary = Py.map(plan.get("summary"));
            // the clock had no hand in this run
            double shortest = Double.POSITIVE_INFINITY;
            List<Planner.Stage> stages = Planner.planStages(settings);
            for (Planner.Stage s : stages) {
                shortest = Math.min(shortest, s.seconds());
            }
            assertTrue(took < 0.4 * shortest, name + " took " + took + " s");
            assertEquals(summary.get("variants_total"), summary.get("variants_run"), name);
            for (Map<String, Object> u : Py.maps(plan.get("unplaced"))) {
                assertTrue(!"time".equals(u.get("reason")), name);
            }
            long rounds = events.stream().filter(e -> ((String) Py.map(e).get("stage")).contains("other loading orders"))
                    .count();
            boolean lastStage = events.stream()
                    .anyMatch(e -> ((String) Py.map(e).get("stage")).contains("(" + stages.size() + " of"));
            if ("max_cube".equals(settings.get("mode")) && lastStage) {
                boolean loadedAll = Py.list(plan.get("unplaced")).isEmpty()
                        && ("max_volume".equals(settings.get("objective")) || "max_items".equals(settings.get("objective")));
                assertTrue(rounds == 200 || loadedAll || lines.size() <= 1, name + ": " + rounds + " rounds");
            } else {
                assertEquals(0, rounds, name);
            }
            settle(plan, rowsInFull);
        }
        CoreCases.assertOutcome(name, c.get("out"), out);
        try {
            Golden.assertSame(c.get("events"), events, 0.0);
        } catch (AssertionError e) {
            throw new AssertionError(name + ", progress: " + e.getMessage(), e);
        }
    }

    @Test
    void searches() {
        long rowsInFull = ((Number) DATA.get("rows_in_full")).longValue();
        List<String> failures = new ArrayList<>();
        int n = 0;
        for (Map<String, Object> c : Py.maps(DATA.get("cases"))) {
            try {
                run(c, rowsInFull);
            } catch (AssertionError | RuntimeException e) {
                failures.add(c.get("name") + ": " + e);
            }
            n++;
        }
        if (!failures.isEmpty()) {
            fail(failures.size() + " of " + n + " plans differ:\n" + String.join("\n", failures));
        }
        assertTrue(n >= 80, "cases: " + n);
    }
}
