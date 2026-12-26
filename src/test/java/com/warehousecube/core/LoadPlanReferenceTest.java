package com.warehousecube.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.warehousecube.testing.Golden;
import com.warehousecube.util.Py;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Loading plans, stacking checks, loading confirmations and rechecks of stored plans against the
 * reference results in {@code golden/core/loadplan_*.json} (written by
 * {@code parity/make_core_loadplan_golden.py}). Documents are compared exactly: order of keys, whole
 * numbers versus floats, every text, every coordinate; the bulky parts of large documents by their
 * SHA-1 fingerprints. Clock, plan ids and run times are fixed on both sides.
 *
 * <p>The searches have time limits. Here, as in the reference script, the search for floor
 * positions and the pallet builder get a thousand times the limit, so every search ends by itself
 * and not by the clock; the script refuses to write reference results when a search of the
 * original was cut short, and these tests fail when one is cut short here.
 */
class LoadPlanReferenceTest {
    @AfterEach
    void realSources() {
        LoadPlanCases.unfix();
    }

    private static void replay(String file) {
        List<Map<String, Object>> cases = Py.maps(Golden.load("core/loadplan_" + file + ".json"));
        List<String> failures = new ArrayList<>();
        LoadPlanCases.cut = 0;
        for (Map<String, Object> c : cases) {
            String problem;
            try {
                problem = LoadPlanCases.run(c);
            } catch (RuntimeException e) {
                problem = c.get("name") + ": broke down outside a step: " + e;
            }
            if (problem != null) {
                failures.add(problem);
            }
        }
        if (!failures.isEmpty()) {
            StringBuilder b = new StringBuilder(failures.size() + " of " + cases.size() + " cases differ:");
            for (String f : failures.subList(0, Math.min(12, failures.size()))) {
                b.append("\n* ").append(f.length() > 3000 ? f.substring(0, 3000) + "..." : f);
            }
            throw new AssertionError(b.toString());
        }
        assertEquals(0, LoadPlanCases.cut, "searches for floor positions cut short by the clock");
    }

    @Test
    void constants() {
        Map<String, Object> actual = Py.dict("FIT_TOL", LoadPlan.FIT_TOL, "REAL", new ArrayList<>(LoadPlan.REAL),
                "KIND_LABELS", new java.util.LinkedHashMap<>(LoadPlan.KIND_LABELS),
                "ACTIONS", new ArrayList<>(LoadPlan.ACTIONS.keySet()));
        Golden.assertSame(Golden.load("core/loadplan_constants.json"), actual, 0.0);
    }

    @Test
    void newPlanIdsAreTenHexDigits() {
        String id = LoadPlan.randomHex();
        assertEquals(true, id.matches("[0-9a-f]{10}"), id);
    }

    @Test
    void helpers() {
        replay("helpers");
    }

    @Test
    void plans() {
        replay("plans");
    }

    @Test
    void approvalsConfirmationsAndReviews() {
        replay("flows");
    }

    @Test
    void storedPlansCheckedAgain() {
        replay("recheck");
    }

    @Test
    void trailerFitAndStackingForConsolidation() {
        replay("fit");
    }
}
