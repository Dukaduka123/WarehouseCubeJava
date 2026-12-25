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
 * One constructive pass, the check of its plan, the loading order and the instruction texts,
 * against reference results (parity/make_engine_core_golden.py).
 *
 * <p>Every pass runs without a deadline, in the reference and here, so the search always finishes
 * on its own and the results do not depend on speed. Coordinates are compared exactly.
 */
class PackerReferenceTest {

    /** Runs every case of a reference file; reports the first cases that differ. */
    static int replay(String file) {
        List<Object> cases = Py.list(Golden.load("engine/" + file));
        List<String> failures = new ArrayList<>();
        int failed = 0;
        for (Object o : cases) {
            Map<String, Object> c = Py.map(o);
            try {
                Golden.assertSame(c.get("expected"), EngineCases.runPackCase(c), 0.0);
            } catch (AssertionError | RuntimeException e) {
                failed++;
                if (failures.size() < 4) {
                    failures.add(c.get("name") + ": " + e);
                }
            }
        }
        if (failed > 0) {
            fail(failed + " of " + cases.size() + " cases of " + file + " differ:\n" + String.join("\n", failures));
        }
        return cases.size();
    }

    @Test
    void scenariosOfTheParityTests() {
        assertTrue(replay("packer_named.json") > 200);
    }

    @Test
    void ruleScenarios() {
        assertTrue(replay("packer_rules.json") > 200);
    }

    @Test
    void generatedScenarios() {
        assertTrue(replay("packer_generated.json") >= 260);
    }

    @Test
    void largeLoads() {
        assertTrue(replay("packer_large.json") >= 10);
    }

    @Test
    void aDeadlineInThePastLeavesEverythingBehindAsTime() {
        Truck truck = new Truck(600, 240, 240);
        List<ItemType> items = List.of(new ItemType("A", "Box", 60, 40, 40, 5.0, 100),
                new ItemType("B", "Crate", 100, 80, 60, 40.0, 3));
        for (String fill : List.of("points", "items")) {
            PackResult res = Packer.runVariant(truck, items, new PackOptions(), new Variant().withFill(fill), null,
                    Py.perfCounter() - 1.0);
            assertEquals(0, res.placements.size());
            assertEquals(2, res.unplacedDetail.size());
            assertEquals("time", res.unplacedDetail.get(0).reason);
            assertEquals(100, res.unplacedDetail.get(0).count);
            assertEquals("time", res.unplacedDetail.get(1).reason);
            assertEquals(103, res.totalUnits);
        }
    }

    @Test
    void aDeadlineFarAheadChangesNothing() {
        Truck truck = new Truck(600, 240, 240);
        List<ItemType> items = List.of(new ItemType("A", "Box", 60, 40, 40, 5.0, 100),
                new ItemType("B", "Crate", 100, 80, 60, 40.0, 3));
        for (String fill : List.of("points", "items")) {
            Variant v = new Variant().withFill(fill);
            PackResult free = Packer.runVariant(truck, items, new PackOptions(), v);
            PackResult timed = Packer.runVariant(truck, items, new PackOptions(), v, null, Py.perfCounter() + 3600.0);
            assertEquals(free.signature(), timed.signature());
            assertEquals(103, free.placements.size());
        }
    }

    @Test
    void strategiesAreListedInOrder() {
        assertEquals(List.of("largest volume first", "largest base first", "tallest first", "longest side first",
                "heaviest first", "densest first", "smallest volume first"), new ArrayList<>(Packer.STRATEGIES.keySet()));
        assertEquals(List.of("largest volume first", "largest base first", "tallest first", "longest side first"),
                Packer.LEGACY_STRATEGIES);
        assertEquals(0.75, Packer.MIN_SUPPORT);
    }
}
