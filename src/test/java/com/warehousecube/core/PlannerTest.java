package com.warehousecube.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.warehousecube.util.Py;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Plans respect the constraints, and the numbers reported for them are right. */
class PlannerTest {

    // ---- invented freight and trucks shared by the tests (sizes in centimetres, weights in kilograms)
    private static final Map<String, double[]> TRUCKS = Map.of(
            "dry_van_53", new double[] {1600.2, 251.46, 274.32, 20411.66, 248.92, 269.24},
            "pup_28", new double[] {833.12, 251.46, 269.24, 10205.83, 238.76, 264.16},
            "box_26", new double[] {792.48, 243.84, 243.84, 4535.92, 228.6, 223.52});

    static Map<String, Object> truck(String key, Object... changes) {
        double[] t = TRUCKS.get(key);
        Map<String, Object> out = Py.dict("id", "t-" + key, "name", key, "preset", null, "verified", true,
                "length_cm", t[0], "width_cm", t[1], "height_cm", t[2], "max_payload_kg", t[3], "door_width_cm", t[4],
                "door_height_cm", t[5]);
        out.putAll(Py.dict(changes));
        return out;
    }

    static Map<String, Object> line(String sku, double l, double w, double h, long qty, Double weight, Object... more) {
        Map<String, Object> out = Py.dict("id", "f-" + sku, "sku", sku, "name", sku, "length_cm", l, "width_cm", w,
                "height_cm", h, "quantity", qty, "weight_kg", weight);
        out.putAll(Py.dict(more));
        return out;
    }

    /** A small mixed load with every kind of restriction. */
    static List<Map<String, Object>> mixed() {
        return List.of(
                line("PAL", 121.92, 101.6, 127.0, 14, 430.0, "freight_type", "pallet", "rotation", "upright",
                        "max_stack", 2L, "max_load_kg", 450.0),
                line("BOX-M", 60.96, 40.64, 40.64, 120, 12.7),
                line("BOX-S", 40.0, 30.0, 30.0, 150, 6.0),
                line("TV", 139.7, 20.32, 86.36, 16, 21.8, "rotation", "upright", "stackable", false, "fragile", true),
                line("DRUM", 60.96, 60.96, 88.9, 12, 190.0, "rotation", "fixed", "stackable", false,
                        "floor_only", true, "freight_type", "irregular"),
                line("PIPE", 300.0, 15.0, 15.0, 20, 18.0, "freight_type", "long"),
                line("CRATE", 150.0, 110.0, 120.0, 4, 380.0, "freight_type", "crate", "rotation", "upright",
                        "priority", 2L));
    }

    /** More than one 53 ft trailer holds. */
    static List<Map<String, Object>> overflow() {
        return List.of(
                line("PAL-A", 121.92, 101.6, 150.0, 40, 500.0, "freight_type", "pallet", "rotation", "upright",
                        "stackable", false),
                line("PAL-B", 121.92, 101.6, 110.0, 30, 350.0, "freight_type", "pallet", "rotation", "upright",
                        "max_stack", 2L),
                line("BOX", 60.0, 40.0, 40.0, 400, 11.0));
    }

    static List<Map<String, Object>> cartonsOnly() {
        return List.of(line("C1", 60.0, 40.0, 40.0, 300, 10.0), line("C2", 80.0, 60.0, 50.0, 90, 22.0),
                line("C3", 30.0, 30.0, 30.0, 200, 4.0));
    }

    static List<Map<String, Object>> noWeights() {
        return List.of(line("N1", 100.0, 80.0, 60.0, 30, null), line("N2", 50.0, 40.0, 30.0, 100, null));
    }

    static Map<String, Object> planFor(List<Map<String, Object>> lines, Map<String, Object> truck, Object... settings) {
        Map<String, Object> raw = Py.dict("mode", "quick");
        raw.putAll(Py.dict(settings));
        List<Map<String, Object>> normal = new ArrayList<>();
        for (Map<String, Object> d : lines) {
            normal.add(Planner.normalizeLine(d));
        }
        return Planner.planTruck(Planner.normalizeTruck(truck == null ? truck("dry_van_53") : truck), normal,
                Planner.normalizeSettings(raw));
    }

    private static Map<String, Object> mixedPlan;

    @BeforeAll
    static void planTheMixedLoad() {
        mixedPlan = planFor(mixed(), null, "mode", "balanced");
    }

    private static double d(Map<String, Object> m, String key) {
        return ((Number) m.get(key)).doubleValue();
    }

    private static List<Map<String, Object>> placements(Map<String, Object> plan) {
        return Py.maps(plan.get("placements"));
    }

    private static Map<String, Object> summary(Map<String, Object> plan) {
        return Py.map(plan.get("summary"));
    }

    private static List<double[]> boxes(Map<String, Object> plan) {
        List<double[]> out = new ArrayList<>();
        for (Map<String, Object> p : placements(plan)) {
            out.add(new double[] {d(p, "x"), d(p, "y"), d(p, "z"), d(p, "x") + d(p, "l"), d(p, "y") + d(p, "w"),
                    d(p, "z") + d(p, "h")});
        }
        return out;
    }

    private static Set<Object> codes(Map<String, Object> plan) {
        Set<Object> out = new HashSet<>();
        for (Map<String, Object> v : Py.maps(Py.map(plan.get("validation")).get("violations"))) {
            out.add(v.get("code"));
        }
        return out;
    }

    private static Map<String, Object> check(Map<String, Object> plan, String key) {
        for (Map<String, Object> c : Py.maps(Py.map(plan.get("validation")).get("checks"))) {
            if (key.equals(c.get("key"))) {
                return c;
            }
        }
        throw new AssertionError("no check " + key);
    }

    @Test
    void planIsValidAndChecked() {
        assertTrue(Py.b(mixedPlan.get("valid")) && Py.b(Py.map(mixedPlan.get("validation")).get("ok")));
        for (Map<String, Object> c : Py.maps(Py.map(mixedPlan.get("validation")).get("checks"))) {
            assertTrue(Py.b(c.get("ok")), String.valueOf(c));
        }
        assertTrue(((String) summary(mixedPlan).get("result_statement")).contains("not a proven optimum"));
    }

    @Test
    void freightDoesNotOverlap() {
        List<double[]> bs = boxes(mixedPlan);
        for (int i = 0; i < bs.size(); i++) {       // plain pairwise check, independent of Checks.overlaps
            double[] a = bs.get(i);
            for (int j = i + 1; j < bs.size(); j++) {
                double[] b = bs.get(j);
                assertFalse(a[0] < b[3] - 1e-6 && a[3] > b[0] + 1e-6 && a[1] < b[4] - 1e-6 && a[4] > b[1] + 1e-6
                        && a[2] < b[5] - 1e-6 && a[5] > b[2] + 1e-6);
            }
        }
    }

    @Test
    void freightStaysInsideTheTrailer() {
        Map<String, Object> t = Py.map(mixedPlan.get("truck"));
        for (double[] b : boxes(mixedPlan)) {
            assertTrue(Math.min(b[0], Math.min(b[1], b[2])) >= -1e-6);
            assertTrue(b[3] <= d(t, "length_cm") + 1e-6 && b[4] <= d(t, "width_cm") + 1e-6
                    && b[5] <= d(t, "height_cm") + 1e-6);
        }
    }

    @Test
    void cubeUtilizationIsLoadedVolumeOverUsableVolume() {
        Map<String, Object> t = Py.map(mixedPlan.get("truck"));
        double usable = d(t, "length_cm") * d(t, "width_cm") * d(t, "height_cm") / 1e6;
        double loaded = 0;
        for (Map<String, Object> p : placements(mixedPlan)) {
            loaded += d(p, "l") * d(p, "w") * d(p, "h");
        }
        loaded /= 1e6;
        Map<String, Object> s = summary(mixedPlan);
        assertEquals(usable, d(s, "usable_volume_m3"), 1e-3);
        assertEquals(loaded, d(s, "loaded_volume_m3"), 1e-3);
        assertEquals(loaded / usable, d(s, "cube_utilization"), 1e-4);
        assertEquals(usable - loaded, d(s, "remaining_volume_m3"), 1e-3);
    }

    @Test
    void stackingRestrictionsAreRespected() {
        List<Map<String, Object>> lines = Py.maps(mixedPlan.get("lines"));
        Map<Object, Map<String, Object>> byStep = new HashMap<>();
        for (Map<String, Object> p : placements(mixedPlan)) {
            byStep.put(p.get("step"), p);
        }
        for (Map<String, Object> p : placements(mixedPlan)) {
            Map<String, Object> line = lines.get(((Number) p.get("line")).intValue());
            if (Py.b(line.get("floor_only"))) {
                assertEquals(0, d(p, "z"), 1e-6);
            }
            for (Object below : Py.list(p.get("on"))) {
                Map<String, Object> under = lines.get(((Number) byStep.get(below).get("line")).intValue());
                assertTrue(Py.b(under.get("stackable")) && !Py.b(under.get("fragile")),
                        line.get("sku") + " stands on " + under.get("sku"));
            }
        }
        for (Map<String, Object> p : placements(mixedPlan)) {
            // a pallet with max_stack 2 never carries a third layer
            Map<String, Object> chain = p;
            long level = 1;
            while (!Py.list(chain.get("on")).isEmpty()) {
                chain = byStep.get(Py.list(chain.get("on")).get(0));
                level += 1;
                Object limit = lines.get(((Number) chain.get("line")).intValue()).get("max_stack");
                if (Py.truthy(limit)) {
                    assertTrue(level <= ((Number) limit).longValue());
                }
            }
        }
    }

    @Test
    void orientationRestrictionsAreRespected() {
        for (Map<String, Object> p : placements(mixedPlan)) {
            Map<String, Object> line = Py.maps(mixedPlan.get("lines")).get(((Number) p.get("line")).intValue());
            double[] dims = {d(line, "length_cm"), d(line, "width_cm"), d(line, "height_cm")};
            if ("fixed".equals(line.get("rotation"))) {
                assertEquals(dims[0], d(p, "l"), 1e-6);
                assertEquals(dims[1], d(p, "w"), 1e-6);
                assertEquals(dims[2], d(p, "h"), 1e-6);
            } else if ("upright".equals(line.get("rotation"))) {
                assertEquals(dims[2], d(p, "h"), 1e-6);
            }
            if ("long".equals(line.get("freight_type"))) {
                assertTrue(d(p, "h") < Math.max(dims[0], Math.max(dims[1], dims[2])) - 1e-6);    // never stood on end
            }
        }
    }

    @Test
    void everyUnitIsAccountedFor() {
        Map<String, Object> plan = planFor(overflow(), null);
        long offered = 0;
        for (Map<String, Object> line : Py.maps(plan.get("lines"))) {
            offered += (Long) line.get("quantity");
        }
        Map<String, Object> s = summary(plan);
        assertTrue((Long) s.get("unplaced_units") > 0);
        assertEquals(offered, (Long) s.get("loaded_units") + (Long) s.get("unplaced_units"));
        assertEquals(offered, s.get("total_units"));
        Set<Object> ids = new HashSet<>();
        for (Map<String, Object> p : placements(plan)) {
            ids.add(p.get("unit_id"));
        }
        assertEquals(placements(plan).size(), ids.size());
        for (Map<String, Object> u : Py.maps(plan.get("unplaced"))) {
            assertTrue(Py.truthy(u.get("reason_text")));
        }
    }

    @Test
    void unitsOfLinesSharingASkuStayDistinct() {
        Map<String, Object> second = line("SAME", 60, 40, 40, 5, 10.0);
        second.put("id", "f-second");
        Map<String, Object> plan = planFor(List.of(line("SAME", 60, 40, 40, 5, 10.0), second), null);
        Set<String> ids = new HashSet<>();
        Set<String> owners = new HashSet<>();
        for (Map<String, Object> p : placements(plan)) {
            ids.add((String) p.get("unit_id"));
            owners.add(((String) p.get("unit_id")).split("#")[0]);
        }
        assertEquals(10, placements(plan).size());
        assertEquals(10, ids.size());
        assertEquals(Set.of("f-SAME", "f-second"), owners);
    }

    @Test
    void payloadLimitIsRespected() {
        Map<String, Object> plan = planFor(List.of(line("HEAVY", 100, 100, 100, 30, 1000.0)),
                truck("dry_van_53", "max_payload_kg", 10000L));
        assertTrue(Py.b(plan.get("valid")));
        assertTrue(d(summary(plan), "loaded_weight_kg") <= 10000);
        assertEquals(10L, summary(plan).get("loaded_units"));
        assertEquals("payload", Py.maps(plan.get("unplaced")).get(0).get("reason"));
        assertEquals(1.0, d(summary(plan), "payload_utilization"), 1e-6);
    }

    @Test
    void unknownWeightsMakeAGeometryOnlyPlan() {
        Map<String, Object> plan = planFor(noWeights(), null);
        Map<String, Object> s = summary(plan);
        assertTrue(Py.b(plan.get("valid")));
        assertTrue("unknown".equals(s.get("weight_status")) && Py.b(s.get("geometry_only")));
        assertNull(s.get("loaded_weight_kg"));
        assertNull(s.get("payload_utilization"));
        assertNull(s.get("front_rear"));
        assertNull(s.get("left_right"));
        assertTrue(Py.maps(plan.get("warnings")).stream().anyMatch(w -> "unknown_weight".equals(w.get("code"))));
        Map<String, Object> weight = check(plan, "weight");
        assertTrue(Boolean.FALSE.equals(weight.get("applies")) && ((String) weight.get("note")).contains("Not verified"));
    }

    @Test
    void partlyKnownWeightsDoNotClaimPayloadCompliance() {
        Map<String, Object> plan = planFor(List.of(line("K", 60, 40, 40, 10, 10.0), line("U", 60, 40, 40, 10, null)),
                null);
        Map<String, Object> s = summary(plan);
        assertEquals("partial", s.get("weight_status"));
        assertEquals(10L, s.get("unknown_weight_units"));
        assertEquals(100.0, d(s, "loaded_weight_kg"), 1e-6);        // the known part only, labelled as such
        assertNull(s.get("payload_utilization"));
        assertNull(s.get("remaining_payload_kg"));
    }

    @Test
    void zeroWeightIsUnknownNotZero() {
        assertNull(Planner.normalizeLine(line("Z", 10, 10, 10, 1, 0.0)).get("weight_kg"));
        Map<String, Object> whole = line("Z", 10, 10, 10, 1, null);
        whole.put("weight_kg", 0L);
        assertNull(Planner.normalizeLine(whole).get("weight_kg"));
    }

    @Test
    void weightDistributionWhenWeightsAreKnown() {
        Map<String, Object> s = summary(mixedPlan);
        assertEquals("known", s.get("weight_status"));
        Map<String, Object> fr = Py.map(s.get("front_rear"));
        Map<String, Object> lr = Py.map(s.get("left_right"));
        assertEquals(100, d(fr, "front_pct") + d(fr, "rear_pct"), 0.11);
        assertEquals(100, d(lr, "left_pct") + d(lr, "right_pct"), 0.11);
        double total = 0;
        for (Map<String, Object> p : placements(mixedPlan)) {
            total += d(Py.maps(mixedPlan.get("lines")).get(((Number) p.get("line")).intValue()), "weight_kg");
        }
        assertEquals(total, d(s, "loaded_weight_kg"), 0.01);
    }

    @Test
    void oversizedFreightIsReportedWithItsReason() {
        Map<String, Object> plan = planFor(List.of(line("BIG", 2000, 100, 100, 1, 50.0), line("OK", 50, 50, 50, 2, 5.0)),
                null);
        Set<Object> reasons = new HashSet<>();
        for (Map<String, Object> u : Py.maps(plan.get("unplaced"))) {
            reasons.add(u.get("reason"));
        }
        assertEquals(Set.of("size"), reasons);
        assertEquals(2L, summary(plan).get("loaded_units"));
        Map<String, Object> tall = planFor(List.of(line("TALL", 100, 100, 300, 1, 50.0, "rotation", "upright")), null);
        // it would fit lying down, which is not allowed
        assertEquals("orientation", Py.maps(tall.get("unplaced")).get(0).get("reason"));
    }

    @Test
    void clearancesReduceTheLoadableSpace() {
        Map<String, Object> t = truck("box_26", "clearance_top_cm", 40L, "clearance_rear_cm", 100L);
        Map<String, Object> plan = planFor(cartonsOnly(), t);
        assertTrue(Py.b(plan.get("valid")));
        for (double[] b : boxes(plan)) {
            assertTrue(b[3] <= d(t, "length_cm") - 100 + 1e-6 && b[5] <= d(t, "height_cm") - 40 + 1e-6);
        }
        double usable = (d(t, "length_cm") - 100) * d(t, "width_cm") * (d(t, "height_cm") - 40) / 1e6;
        assertEquals(usable, d(summary(plan), "usable_volume_m3"), 1e-3);
    }

    @Test
    void freightKeepsClearOfBuiltInStructures() {
        Map<String, Object> s = Py.dict("name", "Wheel well", "kind", "wheel_well", "x_cm", 300L, "y_cm", 0L, "z_cm", 0L,
                "length_cm", 150L, "width_cm", 40L, "height_cm", 35L);
        Map<String, Object> plan = planFor(cartonsOnly(), truck("box_26", "structures", Py.listOf(s)));
        assertTrue(Py.b(plan.get("valid")));
        for (double[] b : boxes(plan)) {
            assertFalse(b[0] < 450 - 1e-6 && b[3] > 300 + 1e-6 && b[1] < 40 - 1e-6 && b[2] < 35 - 1e-6);
        }
        Map<String, Object> obstacles = check(plan, "obstacles");
        assertTrue(Py.b(obstacles.get("applies")) && Py.b(obstacles.get("ok")));
    }

    @Test
    void truckProblemsAreReported() {
        assertFalse(Planner.truckProblems(Planner.normalizeTruck(
                Py.dict("length_cm", 0L, "width_cm", 200L, "height_cm", 200L))).isEmpty());
        assertFalse(Planner.truckProblems(Planner.normalizeTruck(truck("dry_van_53", "door_width_cm", 999L))).isEmpty());
        Map<String, Object> outside = Py.dict("name", "X", "kind", "obstruction", "x_cm", 5000L, "y_cm", 0L, "z_cm", 0L,
                "length_cm", 10L, "width_cm", 10L, "height_cm", 10L);
        assertFalse(Planner.truckProblems(Planner.normalizeTruck(
                truck("dry_van_53", "structures", Py.listOf(outside)))).isEmpty());
        assertTrue(Planner.truckProblems(Planner.normalizeTruck(truck("dry_van_53"))).isEmpty());
    }

    @Test
    void loadingSequenceIsCompleteAndAccessible() {
        long n = 0;
        for (Map<String, Object> p : placements(mixedPlan)) {
            n++;
            assertEquals(n, p.get("step"));
            assertEquals("clear", p.get("access"));
            for (Object below : Py.list(p.get("on"))) {
                assertTrue((Long) below < (Long) p.get("step"));
            }
            assertTrue(((String) p.get("instruction")).startsWith("Load ") && Py.truthy(p.get("instruction_in")));
        }
    }

    @Test
    void maximumCubeIsNeverWorseThanBalanced() {
        Map<String, Object> balanced = planFor(mixed(), truck("box_26"), "mode", "balanced");
        Map<String, Object> best = planFor(mixed(), truck("box_26"), "mode", "max_cube", "time_limit_s", 8L);
        assertTrue(Py.b(best.get("valid")));
        assertTrue(d(summary(best), "cube_utilization") >= d(summary(balanced), "cube_utilization") - 1e-9);
        assertTrue((Long) summary(best).get("variants_run") > (Long) summary(balanced).get("variants_run"));
    }

    private static List<Object> key(Map<String, Object> plan) {
        List<Object> out = new ArrayList<>();
        for (Map<String, Object> p : placements(plan)) {
            out.add(Py.listOf(p.get("unit_id"), p.get("x"), p.get("y"), p.get("z"), p.get("l"), p.get("w"), p.get("h")));
        }
        return out;
    }

    @Test
    void searchIsRepeatable() {
        Map<String, Object> a = planFor(cartonsOnly(), truck("pup_28"), "mode", "balanced", "time_limit_s", 600L);
        Map<String, Object> b = planFor(cartonsOnly(), truck("pup_28"), "mode", "balanced", "time_limit_s", 600L);
        assertEquals(key(a), key(b));
    }

    @Test
    void inputHashChangesWithWhatMatters() {
        Map<String, Object> s = Planner.normalizeSettings(Py.dict());
        Map<String, Object> t = Planner.normalizeTruck(truck("dry_van_53"));
        List<Map<String, Object>> lines = new ArrayList<>();
        for (Map<String, Object> d : cartonsOnly()) {
            lines.add(Planner.normalizeLine(d));
        }
        String h = Planner.inputHash(List.of(t), lines, s);
        Map<String, Object> renamed = Py.copyMap(t);
        renamed.put("name", "renamed");
        renamed.put("note", "x");
        assertEquals(h, Planner.inputHash(List.of(renamed), lines, s));
        Map<String, Object> lower = Py.copyMap(t);
        lower.put("height_cm", 250L);
        assertNotEquals(h, Planner.inputHash(List.of(lower), lines, s));
        List<Map<String, Object>> changed = Py.maps(Py.deepCopy(lines));
        changed.get(0).put("quantity", (Long) changed.get(0).get("quantity") + 1);
        assertNotEquals(h, Planner.inputHash(List.of(t), changed, s));
        assertNotEquals(h, Planner.inputHash(List.of(t), lines, Planner.normalizeSettings(Py.dict("mode", "quick"))));
    }

    // ---- manual adjustment: every change is re-checked from its coordinates
    @Test
    void movedUnitThatOverlapsIsRejected() {
        Map<String, Object> plan = Py.copyMap(mixedPlan);
        Map<String, Object> p = placements(plan).get(3);
        p.put("x", d(p, "x") + 20);
        Map<String, Object> checked = Planner.checkPlan(plan);
        assertFalse(Py.b(checked.get("valid")));
        Set<Object> codes = codes(checked);
        // the engine's checker and ours both see it
        assertTrue(codes.contains("overlap") && codes.contains("app_overlap"), codes.toString());
        assertTrue(((String) summary(checked).get("result_statement")).contains("NOT"));
    }

    @Test
    void unitMovedOutsideIsRejected() {
        Map<String, Object> plan = Py.copyMap(mixedPlan);
        List<Map<String, Object>> rows = placements(plan);
        rows.get(rows.size() - 1).put("x", d(Py.map(plan.get("truck")), "length_cm") - 1);
        Set<Object> codes = codes(Planner.checkPlan(plan));
        assertTrue(codes.contains("out_of_bounds") && codes.contains("app_bounds"), codes.toString());
    }

    @Test
    void floatingUnitIsRejected() {
        Map<String, Object> plan = Py.copyMap(mixedPlan);
        Map<String, Object> p = placements(plan).get(0);
        p.put("z", d(p, "z") + 15);
        assertTrue(codes(Planner.checkPlan(plan)).contains("floating"));
    }

    @Test
    void forbiddenTurnIsRejected() {
        Map<String, Object> plan = Py.copyMap(mixedPlan);
        for (Map<String, Object> p : placements(plan)) {
            if ("DRUM".equals(Py.maps(plan.get("lines")).get(((Number) p.get("line")).intValue()).get("sku"))) {
                Object l = p.get("l");
                p.put("l", p.get("h"));
                p.put("h", l);
                break;
            }
        }
        assertTrue(codes(Planner.checkPlan(plan)).contains("app_orientation"));
    }

    @Test
    void removedUnitBecomesUnplacedAndPlanStaysValid() {
        Map<String, Object> plan = Py.copyMap(mixedPlan);
        List<Map<String, Object>> rows = placements(plan);
        Map<String, Object> top = rows.get(0);              // nothing rests on the highest unit
        for (Map<String, Object> p : rows) {
            if (d(p, "z") > d(top, "z") || (d(p, "z") == d(top, "z") && (Long) p.get("step") > (Long) top.get("step"))) {
                top = p;
            }
        }
        rows.remove(top);
        Map<String, Object> checked = Planner.checkPlan(plan);
        assertTrue(Py.b(checked.get("valid")) && Py.b(checked.get("edited")));
        assertEquals((Long) summary(mixedPlan).get("loaded_units") - 1, summary(checked).get("loaded_units"));
        assertTrue(Py.maps(checked.get("unplaced")).stream().anyMatch(u -> "manual".equals(u.get("reason"))));
        assertEquals(summary(mixedPlan).get("total_units"), summary(checked).get("total_units"));
    }

    @Test
    void unchangedPlanRechecksAsValid() {
        Map<String, Object> checked = Planner.checkPlan(Py.copyMap(mixedPlan));
        assertTrue(Py.b(checked.get("valid")));
        List<Object> before = new ArrayList<>();
        List<Object> after = new ArrayList<>();
        placements(mixedPlan).forEach(p -> before.add(p.get("unit_id")));
        placements(checked).forEach(p -> after.add(p.get("unit_id")));
        assertEquals(before, after);
    }

    @Test
    void reoptimizeKeepsLockedUnitsInPlace() {
        List<Map<String, Object>> lines = Py.maps(mixedPlan.get("lines"));
        List<Map<String, Object>> keep = new ArrayList<>();
        for (Map<String, Object> p : placements(mixedPlan).subList(0, 25)) {
            Map<String, Object> r = Py.dict();
            for (String k : new String[] {"line", "unit", "x", "y", "z", "l", "w", "h"}) {
                r.put(k, p.get(k));
            }
            keep.add(r);
        }
        Map<String, Object> plan = Planner.planTruck(Py.map(mixedPlan.get("truck")), lines,
                Planner.normalizeSettings(Py.dict("mode", "quick")), null, 1, null, "", "", keep, 20240601);
        assertTrue(Py.b(plan.get("valid")));
        for (int i = 0; i < keep.size(); i++) {
            Map<String, Object> a = keep.get(i);
            Map<String, Object> b = placements(plan).get(i);
            for (String k : a.keySet()) {
                assertEquals(a.get(k), b.get(k));
            }
            assertTrue(Py.b(b.get("locked")));
        }
        assertEquals(summary(mixedPlan).get("total_units"),
                (Long) summary(plan).get("loaded_units") + (Long) summary(plan).get("unplaced_units"));
        Set<Object> ids = new HashSet<>();
        placements(plan).forEach(p -> ids.add(p.get("unit_id")));
        assertEquals(placements(plan).size(), ids.size());
    }

    @Test
    void orientationsFollowTheLineRules() {
        List<Map<String, Object>> lines = Py.maps(mixedPlan.get("lines"));
        long drum = -1;
        long box = -1;
        for (int i = 0; i < lines.size(); i++) {
            if ("DRUM".equals(lines.get(i).get("sku"))) {
                drum = i;
            }
            if ("BOX-M".equals(lines.get(i).get("sku"))) {
                box = i;
            }
        }
        assertEquals(1, Planner.orientations(mixedPlan, drum).size());
        assertTrue(Planner.orientations(mixedPlan, box).size() > 2);
    }
}
