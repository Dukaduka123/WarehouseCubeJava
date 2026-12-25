package com.warehousecube.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.warehousecube.core.Planner;
import com.warehousecube.util.Py;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

/**
 * The job runner without the API, against the reference: what a request is prepared into, every
 * event a running job reports (stage, fraction, plan, truck and number of trucks) and its
 * result, for one truck in every mode, several trucks, automatic allocation, re-optimizing
 * around locked units, consolidation and the pallet loading plan.
 *
 * <p>The searches have time limits far above what they need. Only the fraction of the stage
 * that tries other loading orders is read off the clock; it is left out on both sides.
 */
class JobsReferenceTest {
    private static final Map<String, Object> DATA = ApiReplay.load("jobs");

    private static Map<String, Object> outcome(Supplier<Object> call) {
        Map<String, Object> out = new LinkedHashMap<>();
        try {
            out.put("result", call.get());
        } catch (Planner.PlanError e) {
            out.put("refused", e.getMessage());
        } catch (RuntimeException e) {
            out.put("fault", Api.badRequest(e) ? "request" : "internal");
            out.put("message", String.valueOf(e.getMessage()));
        }
        return out;
    }

    /** Same result, same refusal, or a fault of the same kind (its words are the interpreter's own). */
    private static void sameOutcome(Matching match, Object expected, Map<String, Object> actual) {
        Map<String, Object> e = Py.map(expected);
        if (e.containsKey("fault")) {
            assertEquals(e.get("fault"), actual.get("fault"), "expected a fault (" + e.get("type") + ": " + e.get("message")
                    + ") but was " + brief(actual));
            return;
        }
        assertTrue(!actual.containsKey("fault"), "a fault where the reference has none: " + brief(actual));
        match.same(e, actual);
    }

    private static String brief(Object v) {
        String s = String.valueOf(v);
        return s.length() > 400 ? s.substring(0, 400) + "..." : s;
    }

    @SuppressWarnings("unchecked")
    @TestFactory
    List<DynamicTest> cases() {
        List<DynamicTest> tests = new ArrayList<>();
        for (Map<String, Object> c : Py.maps(DATA.get("cases"))) {
            tests.add(DynamicTest.dynamicTest((String) c.get("name"), () -> {
                Matching match = new Matching(false, null);
                Map<String, Object> prepared = outcome(() -> Jobs.prepare(Py.map(Py.deepCopy(c.get("request")))));
                sameOutcome(match, c.get("prepared"), prepared);
                if (!c.containsKey("ran")) {
                    return;
                }
                List<Object> events = new ArrayList<>();
                Map<String, Object> ran = outcome(() -> Jobs.run((Map<String, Object>) prepared.get("result"), (kind, payload) -> {
                    Map<String, Object> event = new LinkedHashMap<>();
                    event.put("kind", kind);
                    event.putAll((Map<String, Object>) Py.deepCopy(payload));
                    if ("progress".equals(kind) && String.valueOf(event.get("stage")).contains("other loading orders")) {
                        event.put("fraction", null);
                    }
                    events.add(event);
                }));
                sameOutcome(match, c.get("ran"), ran);
                List<Object> expected = Py.list(c.get("events"));
                assertEquals(expected.size(), events.size(), "number of events");
                for (int i = 0; i < expected.size(); i++) {
                    try {
                        match.same(expected.get(i), events.get(i));
                    } catch (AssertionError e) {
                        throw new AssertionError("event " + (i + 1) + ": " + e.getMessage(), e);
                    }
                }
            }));
        }
        return tests;
    }

    @Test
    void whatIsLeftAndTheClosingSentence() {
        Map<String, Object> f = Py.map(DATA.get("functions"));
        List<Map<String, Object>> lines = Py.maps(f.get("lines"));
        Map<String, Object> plan = Py.map(f.get("plan"));
        Map<String, String> reasons = new LinkedHashMap<>();
        reasons.put("f-CTN", "space");
        reasons.put("f-TALL", "payload");
        List<Object> rows = new ArrayList<>();
        rows.add(Jobs.remainingRows(lines, List.of(), null, false));
        rows.add(Jobs.remainingRows(lines, List.of(plan), null, false));
        rows.add(Jobs.remainingRows(lines, List.of(plan), reasons, true));
        rows.add(Jobs.remainingRows(lines, List.of(), Map.of("f-CTN", "space"), true));
        new Matching(false, null).same(f.get("remaining_rows"), rows);
        List<Object> texts = new ArrayList<>();
        texts.add(Jobs.finishMessage(lines, List.of(), false));
        texts.add(Jobs.finishMessage(lines, List.of(plan), false));
        texts.add(Jobs.finishMessage(lines, List.of(plan), true));
        texts.add(Jobs.finishMessage(lines, List.of(plan, plan), true));
        texts.add(Jobs.finishMessage(List.of(Planner.normalizeLine(Py.dict("id", "f-M", "sku", "M", "name", "M", "length_cm", 10L,
                "width_cm", 10L, "height_cm", 10L, "quantity", 12345L, "weight_kg", null))), List.of(), true));
        assertEquals(f.get("finish_message"), texts);
    }
}
