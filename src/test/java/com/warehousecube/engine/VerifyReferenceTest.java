package com.warehousecube.engine;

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
 * The independent checker, the sequencer and the instruction texts on plans with faults: plans
 * loaded in another order, mirrored, with units moved, turned, lifted or missing, and boxes
 * dropped at random (parity/make_engine_core_golden.py).
 */
class VerifyReferenceTest {

    @Test
    void plansWithFaults() {
        List<Object> cases = Py.list(Golden.load("engine/verify_faults.json"));
        List<String> failures = new ArrayList<>();
        int failed = 0;
        for (Object o : cases) {
            Map<String, Object> c = Py.map(o);
            Map<String, Object> expected = Py.map(c.get("expected"));
            try {
                Truck truck = EngineCases.truck(Py.map(c.get("truck")));
                List<ItemType> items = EngineCases.items(c.get("items"));
                PackOptions opts = EngineCases.options(Py.map(c.get("options")));
                List<Placement> placements = EngineCases.placements(c.get("placements"), items);
                Object got = EngineCases.clean(EngineCases.checkOutputs(truck, placements, opts,
                        Py.b(c.get("with_items")) ? items : null, expected));
                Golden.assertSame(expected, got, 0.0);
            } catch (AssertionError | RuntimeException e) {
                failed++;
                if (failures.size() < 4) {
                    failures.add(c.get("name") + ": " + e);
                }
            }
        }
        if (failed > 0) {
            fail(failed + " of " + cases.size() + " cases differ:\n" + String.join("\n", failures));
        }
        assertTrue(cases.size() > 400);
    }

    @Test
    void anEmptyPlan() {
        Truck truck = new Truck(600, 240, 240);
        Map<String, Object> ev = Verify.evaluate(truck, new ArrayList<>(), new PackOptions());
        assertEquals(Py.dict("ok", true, "geometric_ok", true, "access_checked", true, "access_enforced", true,
                "access_ok", true, "blocked_steps", 0L, "reach_exceeded", 0L, "max_reach", 0.0,
                "violations", new ArrayList<>(), "counts", Py.dict()), ev);
        assertEquals(List.of(), Verify.sequence(new ArrayList<>()));
        assertEquals(List.of(), Verify.unloadBlocked(new ArrayList<>()));
        assertEquals(100.0, Verify.slabFor(new ArrayList<>()));
    }
}
