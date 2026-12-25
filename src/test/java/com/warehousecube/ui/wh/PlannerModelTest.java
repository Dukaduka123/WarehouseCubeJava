package com.warehousecube.ui.wh;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.warehousecube.ui.kit.Tone;
import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.lib.Units;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PlannerModelTest {
    @Test
    void theCountsUnderThePlanningMode() {
        Map<String, Object> totals = Docs.of("pallets_packed", 6L, "pallets_in_packing", 1L, "pallets_loaded", 2L, "boxes", 86L, "on_pallets", 66L);
        assertEquals("6 pallets packed · 1 in packing · 2 loaded · 20 boxes on no pallet yet", PlannerModel.counts(totals));
        assertEquals("1 pallet packed · 0 in packing · 0 loaded · 0 boxes on no pallet yet",
                PlannerModel.counts(Docs.of("pallets_packed", 1L, "pallets_in_packing", 0L, "pallets_loaded", 0L, "boxes", 5L, "on_pallets", 5L)));
    }

    @Test
    void theTruckInALine() {
        Map<String, Object> truck = Docs.of("length_cm", 1600.0, "width_cm", 250.0, "height_cm", 270.0, "max_payload_kg", 20000.0);
        assertEquals(Units.formatDims(1600.0, 250.0, 270.0, "cm") + " inside · carries " + Units.formatWeight(20000.0, "kg"),
                PlannerModel.truckLine(truck, "cm", "kg"));
        truck.put("max_payload_kg", null);
        assertEquals(Units.formatDims(1600.0, 250.0, 270.0, "cm") + " inside", PlannerModel.truckLine(truck, "cm", "kg"));
    }

    @Test
    void theModeAction() {
        assertEquals(Docs.of("type", "load_mode", "mode", "by_packed", "reserve", true), PlannerModel.modeAction("by_packed", true));
    }

    @Test
    void theVolumeGoalIsTypedInTheUnitOfTheProject() {
        assertNull(PlannerModel.goalValue("", "in"));
        assertNull(PlannerModel.goalValue("none", "in"));
        assertNull(PlannerModel.goalValue("0", "in"));
        assertNull(PlannerModel.goalValue("-5", "cm"));
        assertEquals(60.0, PlannerModel.goalValue("60", "cm"));
        assertEquals(2000 * PlannerModel.M3_PER_FT3, PlannerModel.goalValue("2000", "in"), 1e-9);
        assertEquals("", PlannerModel.goalText(null, "cm"));
        assertEquals("60", PlannerModel.goalText(60.0, "cm"));
        assertEquals("2000", PlannerModel.goalText(2000 * PlannerModel.M3_PER_FT3, "in").replace(",", ""));
        assertFalse(PlannerModel.goalChanged(null, null));
        assertTrue(PlannerModel.goalChanged(null, 60.0));
        assertTrue(PlannerModel.goalChanged(60.0, null));
        assertFalse(PlannerModel.goalChanged(60.0, 60.0));
        assertTrue(PlannerModel.goalChanged(61.0, 60.0));
    }

    @Test
    void whichPlanIsOnScreen() {
        Map<String, Object> approved = Docs.of("id", "a", "version", 3L);
        Map<String, Object> pending = Docs.of("id", "p");
        assertNull(PlannerModel.record(Docs.of("plan", null, "pending", null), "pending"));
        assertSame(approved, PlannerModel.record(Docs.of("plan", approved, "pending", null), "pending"));
        assertSame(pending, PlannerModel.record(Docs.of("plan", null, "pending", pending), "approved"));
        assertSame(pending, PlannerModel.record(Docs.of("plan", approved, "pending", pending), "pending"));
        assertSame(approved, PlannerModel.record(Docs.of("plan", approved, "pending", pending), "approved"));
        assertEquals("New plan (not approved)", PlannerModel.showLabel("pending", Docs.of("plan", approved)));
        assertEquals("Approved plan, version 3", PlannerModel.showLabel("approved", Docs.of("plan", approved)));
        assertEquals("Plan the load", PlannerModel.planButton(false));
        assertEquals("Replan the load", PlannerModel.planButton(true));
    }

    @Test
    void theReviewNotice() {
        Map<String, Object> wh = Docs.of("review", Docs.of("needs_review", true, "reasons", List.of("a", "b", "c")));
        assertTrue(PlannerModel.needsReview(wh, Docs.of("plan", Docs.of("id", "a"), "pending", null)));
        assertFalse(PlannerModel.needsReview(wh, Docs.of("plan", Docs.of("id", "a"), "pending", Docs.of("id", "p"))));
        assertFalse(PlannerModel.needsReview(wh, Docs.of("plan", null, "pending", null)));
        assertFalse(PlannerModel.needsReview(Docs.of("review", Docs.of("needs_review", false)), Docs.of("plan", Docs.of("id", "a"))));
        assertEquals(List.of("a", "b"), PlannerModel.reviewReasons(wh, 2));
        assertEquals(List.of("a", "b", "c"), PlannerModel.reviewReasons(wh, 6));
    }

    @Test
    void whatARecordIs() {
        assertEquals("New plan — not approved", PlannerModel.stateText(Docs.of("version", 2L), true));
        assertEquals("Approved plan, version 2", PlannerModel.stateText(Docs.of("version", 2L), false));
        assertTrue(PlannerModel.modeLine(Docs.of("mode", "by_truck", "created_at", "2026-01-02T03:04:05")).startsWith("Plan by Truck · "));
        assertTrue(PlannerModel.modeLine(Docs.of("mode", "by_packed", "reserve", true, "created_at", "2026-01-02T03:04:05"))
                .startsWith("Plan by Packed Status, space reserved for incoming freight · "));
        assertTrue(PlannerModel.modeLine(Docs.of("mode", "by_packed", "reserve", false, "created_at", "2026-01-02T03:04:05"))
                .startsWith("Plan by Packed Status · "));
        assertEquals("The 2 loaded pallets stay exactly where they are.", PlannerModel.loadedStay(Docs.of("loaded_pallets", 2L)));
        assertEquals("The 1 loaded pallet stay exactly where they are.", PlannerModel.loadedStay(Docs.of("loaded_pallets", 1L)));
    }

    private static Map<String, Object> record(boolean goal, boolean weightKnown) {
        Map<String, Object> metrics = Docs.of("placed_pallets", 5L, "planned_pallets", 6L, "unplaced_pallets", 1L, "stacks", 2L, "unverified_stacks", 0L,
                "floor_positions", 3L, "ready_pallets", 4L, "loaded_pallets", 1L, "reserved_positions", 0L, "floor_utilization", 0.25,
                "remaining_length_cm", 1000.0, "product_volume_m3", Docs.of("actual", 1.0, "loadable_now", 5.0, "forecast_final", 6.0),
                "product_cube", Docs.of("actual", 0.01, "loadable_now", 0.05, "forecast_final", 0.06),
                "envelope_cube", Docs.of("actual", 0.02, "loadable_now", 0.1, "forecast_final", 0.12), "remaining_volume_m3", 88.0,
                "weight_status", weightKnown ? "known" : "unknown", "loaded_weight_kg", 1500.0, "payload_utilization", 0.075,
                "front_rear", Docs.of("front_pct", 57.6, "rear_pct", 42.4));
        if (goal) {
            metrics.put("volume_goal", Docs.of("goal_m3", 10.0, "planned_m3", 6.0, "reached", 0.6, "met", false, "short_m3", 4.0, "all_freight_m3", 12.0,
                    "trucks_at_goal", 1.2));
        }
        return Docs.of("metrics", metrics, "plan", Docs.of("summary", Docs.of("usable_volume_m3", 100.0), "validation", Docs.of("checks", List.of(
                Docs.of("ok", true, "applies", true, "label", "Inside the truck", "note", ""),
                Docs.of("ok", true, "applies", false, "label", "Weight", "note", "not known"),
                Docs.of("ok", false, "applies", true, "label", "Support", "note", "PLT-001 hangs over")))));
    }

    @Test
    void figuresOfARecord() {
        List<PlannerModel.Figure> f = PlannerModel.figures(record(false, true), "cm", "kg");
        assertEquals(List.of("Pallets with a position", "Double stacks", "Ready to load now", "Floor used", "Volume used (boxes only)",
                "Volume used (pallet outlines)", "Volume free", "Trailer volume (usable)", "Weight", "Balance front / rear"),
                f.stream().map(PlannerModel.Figure::label).toList());
        assertEquals(new PlannerModel.Figure("Pallets with a position", "5 of 6", null, Tone.WARNING, "plan-placed"), f.get(0));
        assertEquals(new PlannerModel.Figure("Double stacks", "2", "3 floor positions", null, "plan-stacks"), f.get(1));
        assertEquals("1 loaded · 0 reserved", f.get(2).note());
        assertEquals(Units.formatLength(1000.0, "cm") + " of length left", f.get(3).note());
        assertEquals(Units.formatVolume(6.0, "cm"), f.get(4).value());
        assertEquals("plan-product-cube", f.get(4).tid());
        assertEquals(Units.formatVolume(12.0, "cm"), f.get(5).value());
        assertEquals(Units.formatVolume(88.0, "cm"), f.get(6).value());
        assertEquals(Units.formatVolume(100.0, "cm"), f.get(7).value());
        assertEquals(Units.formatWeight(1500.0, "kg"), f.get(8).value());
        assertNull(f.get(8).tone());
        assertEquals("58 / 42%", f.get(9).value());
    }

    @Test
    void theVolumeGoalAndUnknownWeights() {
        List<PlannerModel.Figure> f = PlannerModel.figures(record(true, false), "cm", "kg");
        assertEquals(11, f.size());
        PlannerModel.Figure goal = f.get(4);
        assertEquals("Volume goal " + Units.formatVolume(10.0, "cm"), goal.label());
        assertEquals("plan-volume-goal", goal.tid());
        assertEquals(Tone.WARNING, goal.tone());
        assertTrue(goal.note().startsWith(Units.formatVolume(4.0, "cm") + " short · all freight " + Units.formatVolume(12.0, "cm") + " = 1.20 trucks at the goal"));
        assertEquals("not verified", f.get(9).value());
        assertEquals("some gross weights are not known", f.get(9).note());
        assertEquals(Tone.WARNING, f.get(9).tone());
        assertEquals("–", PlannerModel.balance(null, "a", "b"));
    }

    @Test
    void theChecksOfAPlan() {
        List<PlannerModel.CheckLine> checks = PlannerModel.checks(record(false, true));
        assertEquals(new PlannerModel.CheckLine("✓ Inside the truck", "muted"), checks.get(0));
        assertEquals(new PlannerModel.CheckLine("– Weight (not verified): not known", "warning"), checks.get(1));
        assertEquals(new PlannerModel.CheckLine("✗ Support: PLT-001 hangs over", "danger"), checks.get(2));
    }

    @Test
    void warningsWithoutTheMerelyInformative() {
        List<Map<String, Object>> warnings = List.of(Docs.of("severity", "info", "message", "i"), Docs.of("severity", "danger", "message", "d"),
                Docs.of("severity", "warning", "message", "w"), Docs.of("severity", "warning", "message", "w2"));
        assertEquals(List.of("d", "w"), PlannerModel.warnings(warnings, 2).stream().map(w -> Docs.str(w, "message")).toList());
        assertEquals(Tone.DANGER, PlannerModel.warningTone(warnings.get(1)));
        assertEquals(Tone.WARNING, PlannerModel.warningTone(warnings.get(2)));
    }

    @Test
    void whatWasLeftOut() {
        assertFalse(PlannerModel.hasLeftOut(Docs.of("excluded", List.of(), "unverified", List.of(), "waiting_in_packing", 0L)));
        assertTrue(PlannerModel.hasLeftOut(Docs.of("excluded", List.of(), "unverified", List.of(), "waiting_in_packing", 2L)));
        assertTrue(PlannerModel.hasLeftOut(Docs.of("excluded", List.of(Docs.of("label", "X")), "unverified", List.of())));
        assertEquals("2 pallets still in packing: not planned in this mode.", PlannerModel.waitingText(Docs.of("waiting_in_packing", 2L)));
    }

    @Test
    void theUnitsInLoadingOrder() {
        Map<String, Object> a = Docs.of("label", "A", "step", 2L, "kind", "ready", "placed", true);
        Map<String, Object> b = Docs.of("label", "B", "step", null, "kind", "ready", "placed", false, "reason_text", null, "gross_kg", null);
        Map<String, Object> c = Docs.of("label", "C", "step", 1L, "kind", "loaded", "placed", true);
        assertEquals(List.of("C", "A", "B"), PlannerModel.ordered(Docs.of("units", List.of(a, b, c))).stream().map(u -> Docs.str(u, "label")).toList());
        assertEquals("–", PlannerModel.stepText(b));
        assertEquals("2", PlannerModel.stepText(a));
        assertEquals("Not placed: no room · " + Labels.grossText(null, "kg"), PlannerModel.unitLine(b, "cm", "kg"));
        b.put("reason_text", "too tall");
        assertEquals("Not placed: too tall · " + Labels.grossText(null, "kg"), PlannerModel.unitLine(b, "cm", "kg"));
        assertEquals(Labels.KIND_LABEL.get("loaded"), PlannerModel.unitKindText(c));
        Map<String, Object> loose = Docs.of("label", "L", "loose", true, "kind", "loose", "contents", List.of(Docs.of("sku", "", "name", "Drum")));
        assertEquals(Labels.KIND_LABEL.get("loose") + ": Drum", PlannerModel.unitKindText(loose));
        assertEquals(List.of("w1", "w2"), PlannerModel.unitWarnings(Docs.of("warnings", List.of("w1", "w2", "w3"))));
    }

    @Test
    void aVersionOfTheHistory() {
        Map<String, Object> v = Docs.of("n", 2L, "at", "2026-01-02T03:04:05", "reason", "Replanned", "placed_pallets", 5L, "planned_pallets", 6L,
                "stacks", 1L, "summary", "1 pallet moved");
        assertTrue(PlannerModel.versionTitle(v).startsWith("Version 2 · "));
        assertEquals("Replanned · 5 of 6 pallets, 1 stacks · 1 pallet moved", PlannerModel.versionLine(v));
    }
}
