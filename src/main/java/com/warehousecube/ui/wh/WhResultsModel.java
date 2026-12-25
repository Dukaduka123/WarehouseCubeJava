package com.warehousecube.ui.wh;

import com.warehousecube.ui.kit.Tone;
import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.lib.Format;
import com.warehousecube.ui.lib.Units;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** The figures and the words of the pallet results, apart from their controls. */
public final class WhResultsModel {
    private WhResultsModel() {
    }

    /** A figure card: label, value, note, tone of the value, test identifier. */
    public record Figure(String label, String value, String note, Tone tone, String tid) {
    }

    /** A line of the table of actual, loadable and forecast figures. */
    public record Three(String label, String note, String actual, String loadableNow, String forecastFinal) {
    }

    private static Three three(String label, Map<String, Object> value, Function<Double, String> format, String note) {
        return new Three(label, note, format.apply(Docs.num(value, "actual")), format.apply(Docs.num(value, "loadable_now")),
                format.apply(Docs.num(value, "forecast_final")));
    }

    /** The sentence that every box is accounted for. */
    public static String accounted(Map<String, Object> t) {
        return "Every box is accounted for: " + Format.count(Docs.num(t, "boxes")) + " on the manifest = " + Format.count(Docs.num(t, "on_pallets"))
                + " on pallets + " + Format.count(Docs.num(t, "packed_not_on_pallet")) + " packed on no pallet + " + Format.count(Docs.num(t, "in_packing"))
                + " still in packing.";
    }

    public static List<Figure> packing(Map<String, Object> t) {
        List<Figure> out = new ArrayList<>();
        out.add(new Figure("Boxes", Format.count(Docs.num(t, "boxes")), null, null, "res-boxes"));
        out.add(new Figure("Packed", Format.count(Docs.num(t, "packed")),
                Vals.truthy(t, "boxes") ? Format.percent(Vals.num(t, "packed") / Vals.num(t, "boxes")) : null, Tone.SUCCESS, null));
        out.add(new Figure("In Packing", Format.count(Docs.num(t, "in_packing")), null, Vals.truthy(t, "in_packing") ? Tone.WARNING : null, null));
        out.add(new Figure("Pallets", Format.count(Docs.num(t, "pallets")),
                Vals.text(t.get("pallets_packed")) + " packed · " + Vals.text(t.get("pallets_in_packing")) + " in packing", null, "res-pallets"));
        out.add(new Figure("Pallets loaded", Format.count(Docs.num(t, "pallets_loaded")), "confirmed by the loader",
                Vals.truthy(t, "pallets_loaded") ? Tone.SUCCESS : null, "res-loaded"));
        out.add(new Figure("Exceptions", Format.count(Docs.num(t, "pallets_exception")), null, Vals.truthy(t, "pallets_exception") ? Tone.DANGER : null, null));
        return out;
    }

    /** The warning about simulated pallets; null when there are none. */
    public static String simulated(Map<String, Object> t) {
        return Vals.num(t, "simulated_pallets") > 0 ? Vals.text(t.get("simulated_pallets")) + " of the pallets are SIMULATED picking, not recorded pallets. "
                + "Figures that include them describe a simulation." : null;
    }

    public static List<Figure> consolidation(Map<String, Object> c) {
        List<Figure> out = new ArrayList<>();
        out.add(new Figure("Pallets eliminated (confirmed)", Format.count(Docs.num(c, "confirmed_eliminated")),
                Vals.text(c.get("confirmed_plans")) + " consolidation(s) carried out · " + Format.count(Docs.num(c, "boxes_transferred")) + " boxes moved",
                Vals.truthy(c, "confirmed_eliminated") ? Tone.SUCCESS : null, null));
        out.add(new Figure("Pallets that would be eliminated (proposed)", Format.count(Docs.num(c, "proposed_eliminated")),
                Vals.text(c.get("proposed_plans")) + " open plan(s) · not carried out", null, null));
        out.add(new Figure("Boxes still to transfer", Format.count(Docs.num(c, "boxes_to_transfer")),
                Vals.truthy(c, "boxes_to_transfer") ? "about " + Vals.text(c.get("handling_minutes_estimate")) + " min by hand (assumption)" : null, null, null));
        return out;
    }

    public static String planPill(Map<String, Object> plan) {
        return Vals.truthy(plan, "valid") ? "Approved plan, version " + Vals.text(plan.get("version")) : "FAILED validation";
    }

    public static String planMode(Map<String, Object> plan) {
        return "by_truck".equals(plan.get("mode")) ? "Plan by Truck" : "Plan by Packed Status" + (Vals.truthy(plan, "reserve") ? " with reserved space" : "");
    }

    public static List<Three> table(Map<String, Object> m, String lengthUnit) {
        List<Three> out = new ArrayList<>();
        out.add(three("Boxes", Docs.map(m, "boxes"), n -> Format.count(n), null));
        out.add(three("Product volume", Docs.map(m, "product_volume_m3"), n -> Units.formatVolume(n, lengthUnit), "boxes only, each counted once"));
        out.add(three("Product cube utilization", Docs.map(m, "product_cube"), n -> Format.percent(n, 1), "product volume ÷ usable trailer volume"));
        out.add(three("Pallet outline cube utilization", Docs.map(m, "envelope_cube"), n -> Format.percent(n, 1),
                "pallet outlines ÷ usable trailer volume: includes the pallets themselves and the air inside their outlines"));
        return out;
    }

    public static List<Figure> trailer(Map<String, Object> m, String lengthUnit, String weightUnit) {
        List<Figure> out = new ArrayList<>();
        out.add(new Figure("Pallets with a position", Vals.text(m.get("placed_pallets")) + " of " + Vals.text(m.get("planned_pallets")), null,
                Vals.truthy(m, "unplaced_pallets") ? Tone.WARNING : null, null));
        out.add(new Figure("Confirmed loaded", Format.count(Docs.num(m, "confirmed_loaded_now")),
                Format.count(Docs.num(m, "remaining_to_load_now")) + " ready pallets still to load", Tone.SUCCESS, "res-confirmed"));
        out.add(new Figure("Reserved positions", Format.count(Docs.num(m, "reserved_positions")), "forecast, not to be loaded yet", null, null));
        boolean unverified = Vals.truthy(m, "unverified_stacks");
        out.add(new Figure("Double stacks", Format.count(Docs.num(m, "stacks")), unverified ? Vals.text(m.get("unverified_stacks")) + " UNVERIFIED"
                : Vals.truthy(m, "forecast_stacks") ? Vals.text(m.get("forecast_stacks")) + " forecast" : "all verified", unverified ? Tone.DANGER : null, null));
        out.add(new Figure("Floor positions", Format.count(Docs.num(m, "floor_positions")), Format.percent(Docs.num(m, "floor_utilization")) + " of the floor",
                null, null));
        out.add(new Figure("Length left at the doors", Units.formatLength(Docs.num(m, "remaining_length_cm"), lengthUnit),
                Units.formatVolume(Docs.num(m, "remaining_volume_m3"), lengthUnit) + " free", null, null));
        boolean known = "known".equals(m.get("weight_status"));
        out.add(new Figure("Weight", known ? Units.formatWeight(Docs.num(m, "loaded_weight_kg"), weightUnit) : "not verified",
                known ? (Docs.num(m, "payload_utilization") != null ? Format.percent(Docs.num(m, "payload_utilization")) + " of the payload"
                        : "no payload limit entered") : "some gross weights are not known", known ? null : Tone.WARNING, null));
        out.add(new Figure("Front / rear", PlannerModel.balance(Docs.map(m, "front_rear"), "front_pct", "rear_pct"), null, null, null));
        out.add(new Figure("Left / right", PlannerModel.balance(Docs.map(m, "left_right"), "left_pct", "right_pct"), null, null, null));
        return out;
    }

    public static boolean hasLeftOut(Map<String, Object> plan) {
        return !Docs.list(plan, "unplaced").isEmpty() || !Docs.list(plan, "excluded").isEmpty();
    }

    /** The pallets without a position: the label, then the words after it. */
    public static List<String[]> leftOut(Map<String, Object> plan) {
        List<String[]> out = new ArrayList<>();
        for (Map<String, Object> u : Docs.maps(plan, "unplaced")) {
            out.add(new String[] {Vals.str(u, "label"), ": " + (u.get("reason_text") == null ? "no room" : Vals.text(u.get("reason_text")))});
        }
        for (Map<String, Object> u : Docs.maps(plan, "excluded")) {
            out.add(new String[] {Vals.str(u, "label"), " (not planned): " + Vals.str(u, "reason")});
        }
        return out;
    }

    /** "This project also has 2 box-by-box plans: their results are in the " — the link follows. */
    public static String boxPlans(int n) {
        return "This project also has " + n + " box-by-box plan" + (n == 1 ? "" : "s") + ": their results are in the ";
    }
}
