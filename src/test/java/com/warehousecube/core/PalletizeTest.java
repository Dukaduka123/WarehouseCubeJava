package com.warehousecube.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.warehousecube.testing.Golden;
import com.warehousecube.util.Py;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Single-pallet optimization and consolidation on synthetic scenarios. The recurring assertion
 * is the bookkeeping: every box is accounted for, on at most one pallet, before and after every
 * change. The scenarios are the projects of the reference cases (invented freight, fixed seeds).
 */
class PalletizeTest {
    @BeforeEach
    void fixedSources() {
        PalletizeCases.fix(0.0, null);      // no arrangement search is cut short by the clock
    }

    @AfterEach
    void realSources() {
        PalletizeCases.unfix();
    }

    /** The project of a reference case, prepared. */
    private static Map<String, Object> scenario(String file, String name) {
        for (Map<String, Object> c : Py.maps(Golden.load("core/palletize_" + file + ".json"))) {
            if (name.equals(c.get("name"))) {
                return Warehouse.prepare(Py.copyMap(c.get("project")));
            }
        }
        throw new IllegalStateException("no case " + name);
    }

    private static Map<String, Object> mixedManifest() {
        return scenario("refresh", "scenario: mixed");
    }

    private static Map<String, Object> act(Map<String, Object> project, Object... action) {
        return Warehouse.apply(project, Py.dict(action), PalletizeCases.extra()).project();
    }

    private static String refusal(Map<String, Object> project, Object... action) {
        return assertThrows(Warehouse.WarehouseError.class, () -> act(project, action)).getMessage();
    }

    private static Map<String, Long> boxesOn(Map<String, Object> project) {
        return Warehouse.onPallets(project);
    }

    private static List<Object> labels(Map<String, Object> project) {
        List<Object> out = new ArrayList<>();
        for (Map<String, Object> p : Py.maps(project.get("pallets"))) {
            out.add(p.get("label"));
        }
        return out;
    }

    private static Map<String, Long> contents(Object rows) {
        Map<String, Long> out = new LinkedHashMap<>();
        for (Map<String, Object> c : Py.maps(rows)) {
            out.merge((String) c.get("line_id"), Py.i(c.get("count")), Long::sum);
        }
        return out;
    }

    private static void accounted(Map<String, Object> project) {
        assertEquals(List.of(), Warehouse.account(project));
        long quantity = 0;
        for (Map<String, Object> x : Py.maps(project.get("lines"))) {
            quantity += Py.i(x.get("quantity"));
        }
        List<Map<String, Object>> rows = Warehouse.unitAssignments(project);
        assertEquals(quantity, rows.size());
        Set<Object> ids = new HashSet<>();
        rows.forEach(r -> ids.add(r.get("unit_id")));
        assertEquals(rows.size(), ids.size());                     // no box listed twice
        Map<String, Object> t = Warehouse.totals(project);
        assertEquals(Py.i(t.get("boxes")), Py.i(t.get("packed")) + Py.i(t.get("in_packing")));
        assertEquals(Py.i(t.get("packed")), Py.i(t.get("on_pallets")) + Py.i(t.get("packed_not_on_pallet")));
    }

    private static Map<String, Object> metrics(Map<String, Object> plan) {
        return Py.map(plan.get("metrics"));
    }

    @Test
    void palletDetailsSeparateMeasuredEstimatedAndUnknown() {
        Map<String, Object> p = mixedManifest();
        Palletize.refresh(p);
        Map<String, Object> v = Warehouse.view(p, Warehouse.find(p, "PLT-001"));
        assertEquals("estimate", v.get("dims_source"));
        assertTrue(Py.f(v.get("height_cm")) > 15.24);
        assertEquals(20 * 12.0 + 22.0, Py.f(v.get("gross_kg")), 1e-9);
        assertEquals("known", v.get("weight_status"));
        p = act(p, "type", "pallet_update", "label", "PLT-001", "patch", Py.dict("measured",
                Py.dict("length_cm", 122.0, "width_cm", 102.0, "height_cm", 140.0, "gross_kg", 270.0)));
        v = Warehouse.view(p, Warehouse.find(p, "PLT-001"));
        assertEquals(List.of("measured", 140.0, 270.0), List.of(v.get("dims_source"), v.get("height_cm"), v.get("gross_kg")));
    }

    @Test
    void missingWeightsAreUnknownNotZero() {
        Map<String, Object> p = scenario("refresh", "scenario: no weights");
        Palletize.refresh(p);
        Map<String, Object> a = Warehouse.view(p, Warehouse.find(p, "P1"));
        Map<String, Object> b = Warehouse.view(p, Warehouse.find(p, "P2"));
        assertNull(a.get("gross_kg"));
        assertEquals("unknown", a.get("weight_status"));
        assertEquals(20L, a.get("unknown_weight_boxes"));
        assertNull(b.get("gross_kg"));                              // tare unknown
        assertEquals(200.0, b.get("known_weight_kg"));
        assertEquals("partial", b.get("weight_status"));
        Map<String, Object> plan = Palletize.consolidate(p, Py.dict("labels", Py.listOf("P1", "P2"), "strategy", "min_pallets"));
        assertEquals(false, Py.map(plan.get("validation")).get("weight_validated"));
        assertTrue(((String) plan.get("statement")).contains("NOT validated"));
    }

    @Test
    void optimizePalletProposesAndChangesNothingUntilConfirmed() {
        Map<String, Object> p = scenario("refresh", "scenario: partial 5");
        String label = null;
        long most = -1;
        for (Map<String, Object> v : Warehouse.views(p)) {
            if (Py.i(v.get("boxes")) > most) {
                most = Py.i(v.get("boxes"));
                label = (String) v.get("label");
            }
        }
        Map<String, Object> q = act(p, "type", "optimize_pallet", "label", label);
        Map<String, Object> pallet = Warehouse.find(q, label);
        Map<String, Object> pr = Py.map(pallet.get("proposal"));
        assertNull(pallet.get("arrangement"));
        assertTrue(Py.b(Py.map(pr.get("validation")).get("ok")));
        List<Map<String, Object>> boxes = Py.maps(pr.get("boxes"));
        assertEquals(most, boxes.size());                           // every box of the pallet, once
        List<Map<String, Object>> steps = Py.maps(pr.get("steps"));
        for (int i = 0; i < steps.size(); i++) {
            assertEquals((long) i + 1, steps.get(i).get("n"));
        }
        assertEquals(boxes.size(), steps.size());
        assertEquals(1L, steps.get(0).get("layer"));
        assertEquals(true, steps.get(0).get("on_deck"));
        assertEquals(List.of(), Palletize.recheck(q, Warehouse.baseOf(q, pallet), pr, contents(pallet.get("contents"))));
        Palletize.refresh(q);
        assertEquals("estimate", Warehouse.view(q, pallet).get("dims_source"));     // a proposal is not a fact
        Map<String, Object> done = act(q, "type", "arrangement", "label", label, "decision", "confirm");
        Palletize.refresh(done);
        Map<String, Object> v = Warehouse.view(done, Warehouse.find(done, label));
        assertEquals("arrangement", v.get("dims_source"));
        assertEquals(Py.f(pr.get("height_cm")), Py.f(v.get("height_cm")), 1e-9);
        Map<String, Object> rejected = act(q, "type", "arrangement", "label", label, "decision", "reject");
        assertNull(Warehouse.find(rejected, label).get("proposal"));
        assertNull(Warehouse.find(rejected, label).get("arrangement"));
    }

    @Test
    void aProposalGoesStaleWhenThePalletChanges() {
        Map<String, Object> p = act(mixedManifest(), "type", "optimize_pallet", "label", "PLT-004");
        Map<String, Object> q = act(p, "type", "pallet_unassign", "label", "PLT-004", "line_id", "f-B", "count", 3L);
        assertTrue(refusal(q, "type", "arrangement", "label", "PLT-004", "decision", "confirm").contains("changed after"));
    }

    @Test
    void consolidationConservesEveryBox() {
        Map<String, Object> p = scenario("consolidate", "12 partial pallets: min_pallets");
        Palletize.StackPairs none = (project, pallets) -> new Palletize.Stacking(new ArrayList<>(), new ArrayList<>());
        for (Map<String, Object> s : Warehouse.STRATEGIES) {
            String strategy = (String) s.get("key");
            Map<String, Object> plan = Palletize.consolidate(p, Py.dict("labels", labels(p), "strategy", strategy), null, null,
                    none);
            Map<String, Long> after = new LinkedHashMap<>();
            for (Map<String, Object> r : Py.maps(plan.get("result"))) {
                contents(r.get("contents")).forEach((k, n) -> after.merge(k, n, Long::sum));
            }
            assertEquals(boxesOn(p), after, strategy);
            Map<String, Object> m = metrics(plan);
            assertEquals(12L, m.get("original_pallets"));
            assertTrue(Py.i(m.get("proposed_pallets")) <= 12);
            long moved = 0;
            for (Map<String, Object> t : Py.maps(plan.get("transfers"))) {
                moved += "stack".equals(t.get("kind")) ? 0 : Py.i(t.get("count"));       // a stacked pallet moves no box
            }
            assertEquals(moved, m.get("boxes_to_transfer"));
            assertTrue(((String) plan.get("statement")).contains(
                    strategy.equals("stack_pallets") ? "not a proven maximum" : "not a proven minimum"), strategy);
            if (strategy.equals("min_pallets")) {
                assertTrue(Py.i(m.get("eliminated")) >= 3);
            }
            double limit = Py.f(Py.map(p.get("pallet_settings")).get("max_height_cm")) + 1e-6;
            for (Map<String, Object> r : Py.maps(plan.get("result"))) {
                if (!Py.b(r.get("unchanged"))) {
                    assertTrue(Py.b(Py.map(r.get("validation")).get("ok")));
                    assertTrue(Py.f(r.get("height_cm")) <= limit);
                }
            }
        }
    }

    @Test
    void consolidationIsAppliedOnlyAfterTheTransfersAreConfirmed() {
        Map<String, Object> p = scenario("flows", "approve, tick, confirm");
        Map<String, Object> plan = Palletize.consolidate(p, Py.dict("labels", labels(p), "strategy", "min_pallets"));
        Py.list(p.get("consolidations")).add(plan);
        Object id = plan.get("id");
        List<Object> untouched = new ArrayList<>();
        Py.maps(p.get("pallets")).forEach(x -> untouched.add(Py.deepCopy(x.get("contents"))));
        assertTrue(refusal(p, "type", "transfer_done", "id", id, "all", true).contains("Approve"));
        assertTrue(refusal(p, "type", "consolidation_confirm", "id", id).contains("approved"));
        Map<String, Object> q = act(p, "type", "consolidation_decide", "id", id, "decision", "approve");
        List<Object> now = new ArrayList<>();
        Py.maps(q.get("pallets")).forEach(x -> now.add(x.get("contents")));
        assertEquals(untouched, now);                               // approval moves nothing
        assertTrue(refusal(q, "type", "consolidation_confirm", "id", id).contains("not ticked off"));
        q = act(q, "type", "transfer_done", "id", id, "index", 0L);
        q = act(q, "type", "transfer_done", "id", id, "all", true);
        Map<String, Object> done = act(q, "type", "consolidation_confirm", "id", id);
        assertEquals(boxesOn(p), boxesOn(done));
        accounted(done);
        Set<Object> emptied = new HashSet<>();
        long active = 0;
        for (Map<String, Object> x : Py.maps(done.get("pallets"))) {
            if ("empty".equals(x.get("state"))) {
                emptied.add(x.get("label"));
                continue;
            }
            active += 1;
            Map<String, Long> want = null;
            for (Map<String, Object> r : Py.maps(plan.get("result"))) {
                if (r.get("label").equals(x.get("label"))) {
                    want = contents(r.get("contents"));
                }
            }
            assertEquals(want, contents(x.get("contents")));
        }
        assertEquals(metrics(plan).get("proposed_pallets"), active);
        assertEquals(new HashSet<>(Py.list(plan.get("eliminated"))), emptied);      // original labels are kept, as empty
        for (Map<String, Object> t : Py.maps(plan.get("transfers"))) {
            assertFalse(Py.list(Warehouse.find(done, t.get("to")).get("origin")).isEmpty());     // where the boxes came from
        }
        List<Map<String, Object>> stored = Py.maps(done.get("consolidations"));
        assertEquals("confirmed", stored.get(stored.size() - 1).get("status"));
        assertNotNull(refusal(done, "type", "consolidation_confirm", "id", id));    // never applied twice
    }

    @Test
    void aConsolidationPlanGoesStaleWhenAPalletChanges() {
        Map<String, Object> p = scenario("flows", "stale: contents changed");
        Map<String, Object> plan = Palletize.consolidate(p, Py.dict("all", true, "strategy", "min_pallets"));
        Py.list(p.get("consolidations")).add(plan);
        Object first = Py.list(plan.get("labels")).get(0);
        Object lineId = Py.maps(Warehouse.find(p, first).get("contents")).get(0).get("line_id");
        Map<String, Object> q = act(p, "type", "pallet_unassign", "label", first, "line_id", lineId, "count", 1L);
        assertTrue(refusal(q, "type", "consolidation_decide", "id", plan.get("id"), "decision", "approve")
                .contains("new consolidation plan"));
    }

    @Test
    void destinationsAreNotCombinedUnlessPermitted() {
        Map<String, Object> p = scenario("consolidate", "two destinations: min_pallets");
        Map<String, Object> plan = Palletize.consolidate(p, Py.dict("all", true, "strategy", "min_pallets"));
        Map<String, Map<String, Object>> byId = Warehouse.linesById(p);
        for (Map<String, Object> r : Py.maps(plan.get("result"))) {
            Set<Object> destinations = new HashSet<>();
            contents(r.get("contents")).keySet().forEach(k -> destinations.add(byId.get(k).get("destination")));
            assertEquals(1, destinations.size());
        }
        Map<String, Object> only = Palletize.consolidate(p,
                Py.dict("all", true, "destination", "dayton, oh", "strategy", "min_pallets"));
        for (Object label : Py.list(only.get("labels"))) {
            assertEquals("Dayton, OH", Warehouse.view(p, Warehouse.find(p, label)).get("destination"));
        }
        Map<String, Object> q = act(p, "type", "settings", "patch", Py.dict("allow_mixed_destinations", true));
        Map<String, Object> mixed = Palletize.consolidate(q, Py.dict("all", true, "strategy", "min_pallets"));
        assertTrue(Py.i(metrics(mixed).get("proposed_pallets")) <= Py.i(metrics(plan).get("proposed_pallets")));
    }

    @Test
    void targetPalletCount() {
        Map<String, Object> p = scenario("consolidate", "12 partial pallets: min_pallets");
        long least = Py.i(metrics(Palletize.consolidate(p, Py.dict("all", true, "strategy", "min_pallets")))
                .get("proposed_pallets"));
        Map<String, Object> plan = Palletize.consolidate(p, Py.dict("all", true, "strategy", "min_pallets", "target", least + 2));
        assertTrue(Py.i(metrics(plan).get("proposed_pallets")) <= least + 2);
        Map<String, Object> low = Palletize.consolidate(p, Py.dict("all", true, "strategy", "min_pallets", "target", 1L));
        assertEquals(false, low.get("target_met"));
        assertTrue(Py.list(low.get("notes")).stream().anyMatch(n -> ((String) n).contains("not reached")));
    }

    @Test
    void categorySeparationIsKeptOnConsolidatedPallets() {
        Map<String, Object> p = scenario("refresh", "scenario: categories");
        Map<String, Object> plan = Palletize.consolidate(p, Py.dict("all", true, "strategy", "min_pallets"));
        Map<String, Map<String, Object>> byId = Warehouse.linesById(p);
        for (Map<String, Object> r : Py.maps(plan.get("result"))) {
            Set<Object> categories = new HashSet<>();
            contents(r.get("contents")).keySet().forEach(k -> categories.add(byId.get(k).get("category")));
            assertEquals(1, categories.size());
        }
        assertEquals(2L, metrics(plan).get("proposed_pallets"));
    }

    @Test
    void simulatedPickingMakesOnlyPalletsThatCanBeBuiltAndLeavesOversizeFreightLoose() {
        Map<String, Object> raw = scenario("optimize", "simulated picking builds only what fits");
        Warehouse.Result result = Warehouse.apply(raw, Py.dict("type", "simulate", "seed", 4L), PalletizeCases.extra());
        Map<String, Object> p = result.project();
        Palletize.refresh(p);
        double limit = Py.f(Py.map(p.get("pallet_settings")).get("max_height_cm")) + 0.01;
        for (Map<String, Object> v : Warehouse.views(p)) {
            assertTrue(Py.b(v.get("fits")) && Py.f(v.get("height_cm")) <= limit);
        }
        Map<String, Long> on = Warehouse.onPallets(p);
        assertEquals(0L, on.getOrDefault("f-long", 0L));
        assertEquals(30L, on.get("f-a"));
        assertEquals(6L, on.get("f-b"));
        assertEquals(0L, Warehouse.linesById(p).get("f-long").get("qty_packed"));
        assertTrue(Warehouse.account(p).isEmpty());
        assertTrue(result.message().contains("left off pallets"));
    }
}
