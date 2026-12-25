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
 * Pallet arrangements, estimates, proposals and consolidations against the reference results in
 * {@code golden/core/palletize_*.json} (written by {@code parity/make_core_palletize_golden.py}).
 * Whole documents are compared, exactly: order of keys, whole numbers versus floats, every text,
 * every coordinate. Clock, plan ids and run times are fixed on both sides.
 *
 * <p>The arrangement searches have time limits. Here, as in the reference script, the pallet
 * builder gets a thousand times the limit, so every search ends by itself and not by the clock;
 * the script refuses to write reference results when a search of the original was cut short.
 */
class PalletizeReferenceTest {
    @AfterEach
    void realSources() {
        PalletizeCases.unfix();
    }

    private static void replay(String file) {
        List<Map<String, Object>> cases = Py.maps(Golden.load("core/palletize_" + file + ".json"));
        List<String> failures = new ArrayList<>();
        for (Map<String, Object> c : cases) {
            String problem;
            try {
                problem = PalletizeCases.run(c);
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
    }

    @Test
    void constants() {
        Map<String, Object> actual = Py.dict("TOP_TOL", Palletize.TOP_TOL, "SECONDS_PER_BOX", Palletize.SECONDS_PER_BOX,
                "MAX_BEARER_GAP_CM", Palletize.MAX_BEARER_GAP_CM, "MIN_BEARER_COVERAGE", Palletize.MIN_BEARER_COVERAGE,
                "ACTIONS", new ArrayList<>(Palletize.ACTIONS.keySet()));
        Golden.assertSame(Golden.load("core/palletize_constants.json"), actual, 0.0);
    }

    @Test
    void newPlanIdsAreTenHexDigits() {
        String id = Palletize.randomHex();
        assertEquals(true, id.matches("[0-9a-f]{10}"), id);
    }

    @Test
    void geometry() {
        replay("geometry");
    }

    @Test
    void arrangements() {
        replay("arrange");
    }

    @Test
    void estimates() {
        replay("refresh");
    }

    @Test
    void singlePalletProposals() {
        replay("optimize");
    }

    @Test
    void consolidations() {
        replay("consolidate");
    }

    @Test
    void decisionsOnStoredPlans() {
        replay("flows");
    }
}
