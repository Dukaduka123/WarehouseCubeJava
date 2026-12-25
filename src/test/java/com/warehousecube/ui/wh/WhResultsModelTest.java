package com.warehousecube.ui.wh;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.warehousecube.ui.kit.Tone;
import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.lib.Format;
import com.warehousecube.ui.lib.Units;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class WhResultsModelTest {
    private static final Map<String, Object> TOTALS = Docs.of("boxes", 86L, "on_pallets", 66L, "packed_not_on_pallet", 20L, "in_packing", 0L, "packed", 86L,
            "pallets", 6L, "pallets_packed", 6L, "pallets_in_packing", 0L, "pallets_loaded", 2L, "pallets_exception", 0L, "simulated_pallets", 0L);

    @Test
    void everyBoxIsAccountedFor() {
        assertEquals("Every box is accounted for: 86 on the manifest = 66 on pallets + 20 packed on no pallet + 0 still in packing.",
                WhResultsModel.accounted(TOTALS));
    }

    @Test
    void packingAndPallets() {
        List<WhResultsModel.Figure> f = WhResultsModel.packing(TOTALS);
        assertEquals(List.of("Boxes", "Packed", "In Packing", "Pallets", "Pallets loaded", "Exceptions"), f.stream().map(WhResultsModel.Figure::label).toList());
        assertEquals(new WhResultsModel.Figure("Boxes", "86", null, null, "res-boxes"), f.get(0));
        assertEquals(new WhResultsModel.Figure("Packed", "86", Format.percent(1.0), Tone.SUCCESS, null), f.get(1));
        assertNull(f.get(2).tone());
        assertEquals("6 packed · 0 in packing", f.get(3).note());
        assertEquals(Tone.SUCCESS, f.get(4).tone());
        assertNull(f.get(5).tone());
        Map<String, Object> other = Docs.of("boxes", 0L, "packed", 0L, "in_packing", 3L, "pallets_exception", 1L, "pallets_loaded", 0L, "simulated_pallets", 2L);
        List<WhResultsModel.Figure> g = WhResultsModel.packing(other);
        assertNull(g.get(1).note(), "no share of nothing");
        assertEquals(Tone.WARNING, g.get(2).tone());
        assertNull(g.get(4).tone());
        assertEquals(Tone.DANGER, g.get(5).tone());
        assertNull(WhResultsModel.simulated(TOTALS));
        assertEquals("2 of the pallets are SIMULATED picking, not recorded pallets. Figures that include them describe a simulation.",
                WhResultsModel.simulated(other));
    }

    @Test
    void consolidation() {
        Map<String, Object> c = Docs.of("confirmed_eliminated", 2L, "confirmed_plans", 1L, "boxes_transferred", 28L, "proposed_eliminated", 0L,
                "proposed_plans", 0L, "boxes_to_transfer", 4L, "handling_minutes_estimate", 3L);
        List<WhResultsModel.Figure> f = WhResultsModel.consolidation(c);
        assertEquals(new WhResultsModel.Figure("Pallets eliminated (confirmed)", "2", "1 consolidation(s) carried out · 28 boxes moved", Tone.SUCCESS, null),
                f.get(0));
        assertEquals(new WhResultsModel.Figure("Pallets that would be eliminated (proposed)", "0", "0 open plan(s) · not carried out", null, null), f.get(1));
        assertEquals(new WhResultsModel.Figure("Boxes still to transfer", "4", "about 3 min by hand (assumption)", null, null), f.get(2));
        c.put("boxes_to_transfer", 0L);
        assertNull(WhResultsModel.consolidation(c).get(2).note());
    }

    @Test
    void thePlanInWords() {
        assertEquals("Approved plan, version 2", WhResultsModel.planPill(Docs.of("valid", true, "version", 2L)));
        assertEquals("FAILED validation", WhResultsModel.planPill(Docs.of("valid", false, "version", 2L)));
        assertEquals("Plan by Truck", WhResultsModel.planMode(Docs.of("mode", "by_truck")));
        assertEquals("Plan by Packed Status", WhResultsModel.planMode(Docs.of("mode", "by_packed", "reserve", false)));
        assertEquals("Plan by Packed Status with reserved space", WhResultsModel.planMode(Docs.of("mode", "by_packed", "reserve", true)));
    }

    private static Map<String, Object> metrics() {
        return Docs.of("boxes", Docs.of("actual", 16L, "loadable_now", 86L, "forecast_final", 86L),
                "product_volume_m3", Docs.of("actual", 1.0, "loadable_now", 5.0, "forecast_final", 6.0),
                "product_cube", Docs.of("actual", 0.011, "loadable_now", 0.05, "forecast_final", 0.06),
                "envelope_cube", Docs.of("actual", 0.02, "loadable_now", 0.1, "forecast_final", 0.12),
                "placed_pallets", 5L, "planned_pallets", 5L, "unplaced_pallets", 0L, "confirmed_loaded_now", 2L, "remaining_to_load_now", 3L,
                "reserved_positions", 0L, "stacks", 1L, "unverified_stacks", 0L, "forecast_stacks", 0L, "floor_positions", 4L, "floor_utilization", 0.2,
                "remaining_length_cm", 1200.0, "remaining_volume_m3", 80.0, "weight_status", "known", "loaded_weight_kg", 900.0, "payload_utilization", null,
                "front_rear", Docs.of("front_pct", 60.4, "rear_pct", 39.6), "left_right", null);
    }

    @Test
    void theTableOfThree() {
        List<WhResultsModel.Three> rows = WhResultsModel.table(metrics(), "cm");
        assertEquals(new WhResultsModel.Three("Boxes", null, "16", "86", "86"), rows.get(0));
        assertEquals(new WhResultsModel.Three("Product volume", "boxes only, each counted once", Units.formatVolume(1.0, "cm"), Units.formatVolume(5.0, "cm"),
                Units.formatVolume(6.0, "cm")), rows.get(1));
        assertEquals("Product cube utilization", rows.get(2).label());
        assertEquals(Format.percent(0.011, 1), rows.get(2).actual());
        assertEquals("Pallet outline cube utilization", rows.get(3).label());
        assertEquals("pallet outlines ÷ usable trailer volume: includes the pallets themselves and the air inside their outlines", rows.get(3).note());
    }

    @Test
    void theTrailerFigures() {
        List<WhResultsModel.Figure> f = WhResultsModel.trailer(metrics(), "cm", "kg");
        assertEquals(List.of("Pallets with a position", "Confirmed loaded", "Reserved positions", "Double stacks", "Floor positions",
                "Length left at the doors", "Weight", "Front / rear", "Left / right"), f.stream().map(WhResultsModel.Figure::label).toList());
        assertEquals(new WhResultsModel.Figure("Pallets with a position", "5 of 5", null, null, null), f.get(0));
        assertEquals(new WhResultsModel.Figure("Confirmed loaded", "2", "3 ready pallets still to load", Tone.SUCCESS, "res-confirmed"), f.get(1));
        assertEquals("all verified", f.get(3).note());
        assertEquals(Format.percent(0.2) + " of the floor", f.get(4).note());
        assertEquals(Units.formatVolume(80.0, "cm") + " free", f.get(5).note());
        assertEquals("no payload limit entered", f.get(6).note());
        assertEquals("60 / 40%", f.get(7).value());
        assertEquals("–", f.get(8).value());
        Map<String, Object> m = metrics();
        m.put("unverified_stacks", 1L);
        m.put("weight_status", "unknown");
        m.put("unplaced_pallets", 2L);
        List<WhResultsModel.Figure> g = WhResultsModel.trailer(m, "cm", "kg");
        assertEquals(Tone.WARNING, g.get(0).tone());
        assertEquals("1 UNVERIFIED", g.get(3).note());
        assertEquals(Tone.DANGER, g.get(3).tone());
        assertEquals("not verified", g.get(6).value());
        m.put("unverified_stacks", 0L);
        m.put("forecast_stacks", 2L);
        assertEquals("2 forecast", WhResultsModel.trailer(m, "cm", "kg").get(3).note());
    }

    @Test
    void palletsWithoutAPosition() {
        Map<String, Object> plan = Docs.of("unplaced", List.of(Docs.of("label", "A", "reason_text", null), Docs.of("label", "B", "reason_text", "too tall")),
                "excluded", List.of(Docs.of("label", "C", "reason", "on hold")));
        assertTrue(WhResultsModel.hasLeftOut(plan));
        assertFalse(WhResultsModel.hasLeftOut(Docs.of("unplaced", List.of(), "excluded", List.of())));
        List<String[]> rows = WhResultsModel.leftOut(plan);
        assertEquals("A: no room", rows.get(0)[0] + rows.get(0)[1]);
        assertEquals("B: too tall", rows.get(1)[0] + rows.get(1)[1]);
        assertEquals("C (not planned): on hold", rows.get(2)[0] + rows.get(2)[1]);
    }

    @Test
    void boxByBoxPlans() {
        assertEquals("This project also has 1 box-by-box plan: their results are in the ", WhResultsModel.boxPlans(1));
        assertEquals("This project also has 3 box-by-box plans: their results are in the ", WhResultsModel.boxPlans(3));
    }
}
