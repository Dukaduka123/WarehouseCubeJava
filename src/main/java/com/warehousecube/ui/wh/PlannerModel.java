package com.warehousecube.ui.wh;

import com.warehousecube.ui.kit.Tone;
import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.lib.Format;
import com.warehousecube.ui.lib.Js;
import com.warehousecube.ui.lib.Units;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** The rules and the words of the Load Planner section, apart from its controls. */
public final class PlannerModel {
    private PlannerModel() {
    }

    /** Cubic metres in a cubic foot. */
    public static final double M3_PER_FT3 = 0.028316846592;

    // ------------------------------------------------------------------ the settings at the left

    /** The size of the truck and what it carries, in one line. */
    public static String truckLine(Map<String, Object> truck, String lengthUnit, String weightUnit) {
        return Units.formatDims(Docs.num(truck, "length_cm"), Docs.num(truck, "width_cm"), Docs.num(truck, "height_cm"), lengthUnit) + " inside"
                + (Vals.truthy(truck, "max_payload_kg") ? " · carries " + Units.formatWeight(Docs.num(truck, "max_payload_kg"), weightUnit) : "");
    }

    /** "6 pallets packed · 0 in packing · 0 loaded · 20 boxes on no pallet yet" */
    public static String counts(Map<String, Object> totals) {
        return Format.plural(Vals.num(totals, "pallets_packed"), "pallet") + " packed · " + Vals.text(totals.get("pallets_in_packing")) + " in packing · "
                + Vals.text(totals.get("pallets_loaded")) + " loaded · " + Format.count(Vals.num(totals, "boxes") - Vals.num(totals, "on_pallets"))
                + " boxes on no pallet yet";
    }

    /** The action that chooses the planning mode. */
    public static Map<String, Object> modeAction(String mode, boolean reserve) {
        return Docs.of("type", "load_mode", "mode", mode, "reserve", reserve);
    }

    /** The volume goal as the field shows it: the number alone, in the unit of the project; empty when there is none. */
    public static String goalText(Double m3, String lengthUnit) {
        return m3 == null ? "" : Units.formatVolume(m3, lengthUnit, false).replaceAll("[^0-9.]", "");
    }

    /** The volume goal a typed text stands for, in cubic metres; null for no goal (nothing, no number, zero or less). */
    public static Double goalValue(String typed, String lengthUnit) {
        Double v = Units.parseNumber(typed);
        if (v == null || v <= 0) {
            return null;
        }
        return "ft³".equals(Units.volumeUnit(lengthUnit)) ? v * M3_PER_FT3 : v;
    }

    /** Is a typed goal another one than the stored. */
    public static boolean goalChanged(Double typed, Double stored) {
        return typed == null ? stored != null : stored == null || typed.doubleValue() != stored.doubleValue();
    }

    public static String planButton(boolean hasPlan) {
        return hasPlan ? "Replan the load" : "Plan the load";
    }

    // ------------------------------------------------------------------ which plan is shown

    /** The record on screen: the new plan while it is looked at (or when there is no approved one), else the approved plan. */
    public static Map<String, Object> record(Map<String, Object> load, String show) {
        Map<String, Object> pending = Docs.map(load, "pending");
        Map<String, Object> plan = Docs.map(load, "plan");
        return pending != null && ("pending".equals(show) || plan == null) ? pending : plan;
    }

    public static String showLabel(String which, Map<String, Object> load) {
        return "pending".equals(which) ? "New plan (not approved)" : "Approved plan, version " + Vals.text(Docs.map(load, "plan").get("version"));
    }

    /** Is the notice shown that the approved plan needs review. */
    public static boolean needsReview(Map<String, Object> wh, Map<String, Object> load) {
        return Vals.truthy(Docs.map(wh, "review"), "needs_review") && Docs.map(load, "plan") != null && Docs.map(load, "pending") == null;
    }

    public static List<String> reviewReasons(Map<String, Object> wh, int limit) {
        List<String> all = Vals.texts(Docs.map(wh, "review"), "reasons");
        return all.subList(0, Math.min(limit, all.size()));
    }

    // ------------------------------------------------------------------ a plan record

    public static String stateText(Map<String, Object> record, boolean pending) {
        return pending ? "New plan — not approved" : "Approved plan, version " + Vals.text(record.get("version"));
    }

    public static String modeLine(Map<String, Object> record) {
        return ("by_truck".equals(record.get("mode")) ? "Plan by Truck"
                : "Plan by Packed Status" + (Vals.truthy(record, "reserve") ? ", space reserved for incoming freight" : ""))
                + " · " + Format.dateTime(Docs.str(record, "created_at"));
    }

    public static String loadedStay(Map<String, Object> metrics) {
        return "The " + Format.plural(Vals.num(metrics, "loaded_pallets"), "loaded pallet") + " stay exactly where they are.";
    }

    /** A figure card: label, value, note, tone of the value, test identifier. */
    public record Figure(String label, String value, String note, Tone tone, String tid) {
    }

    public static List<Figure> figures(Map<String, Object> record, String lengthUnit, String weightUnit) {
        Map<String, Object> m = Docs.map(record, "metrics");
        double usable = Vals.num(Docs.map(Docs.map(record, "plan"), "summary"), "usable_volume_m3");
        List<Figure> out = new ArrayList<>();
        out.add(new Figure("Pallets with a position", Vals.text(m.get("placed_pallets")) + " of " + Vals.text(m.get("planned_pallets")), null,
                Vals.truthy(m, "unplaced_pallets") ? Tone.WARNING : null, "plan-placed"));
        boolean unverified = Vals.truthy(m, "unverified_stacks");
        out.add(new Figure("Double stacks", Vals.text(m.get("stacks")),
                unverified ? Vals.text(m.get("unverified_stacks")) + " UNVERIFIED" : Vals.text(m.get("floor_positions")) + " floor positions",
                unverified ? Tone.DANGER : null, "plan-stacks"));
        out.add(new Figure("Ready to load now", Vals.text(m.get("ready_pallets")),
                Vals.text(m.get("loaded_pallets")) + " loaded · " + Vals.text(m.get("reserved_positions")) + " reserved", null, null));
        out.add(new Figure("Floor used", Format.percent(Docs.num(m, "floor_utilization")),
                Units.formatLength(Docs.num(m, "remaining_length_cm"), lengthUnit) + " of length left", null, null));
        Map<String, Object> goal = Docs.map(m, "volume_goal");
        if (goal != null) {
            boolean met = Vals.truthy(goal, "met");
            out.add(new Figure("Volume goal " + Units.formatVolume(Docs.num(goal, "goal_m3"), lengthUnit),
                    Units.formatVolume(Docs.num(goal, "planned_m3"), lengthUnit) + " · " + Format.percent(Docs.num(goal, "reached")),
                    (met ? "goal reached" : Units.formatVolume(Docs.num(goal, "short_m3"), lengthUnit) + " short") + " · all freight "
                            + Units.formatVolume(Docs.num(goal, "all_freight_m3"), lengthUnit) + " = " + Js.toFixed(Vals.num(goal, "trucks_at_goal"), 2)
                            + " trucks at the goal", met ? Tone.SUCCESS : Tone.WARNING, "plan-volume-goal"));
        }
        Map<String, Object> productVolume = Docs.map(m, "product_volume_m3");
        Map<String, Object> productCube = Docs.map(m, "product_cube");
        Map<String, Object> envelopeCube = Docs.map(m, "envelope_cube");
        out.add(new Figure("Volume used (boxes only)", Units.formatVolume(Docs.num(productVolume, "forecast_final"), lengthUnit),
                Format.percent(Docs.num(productCube, "forecast_final"), 1) + " of " + Units.formatVolume(usable, lengthUnit) + " usable · loadable now "
                        + Units.formatVolume(Docs.num(productVolume, "loadable_now"), lengthUnit), null, "plan-product-cube"));
        out.add(new Figure("Volume used (pallet outlines)", Units.formatVolume(Vals.num(envelopeCube, "forecast_final") * usable, lengthUnit),
                Format.percent(Docs.num(envelopeCube, "forecast_final"), 1) + " of usable · includes pallets and the air inside their outlines", null,
                "plan-outline-volume"));
        out.add(new Figure("Volume free", Units.formatVolume(Docs.num(m, "remaining_volume_m3"), lengthUnit),
                "usable trailer volume not taken by pallet outlines", null, "plan-free-volume"));
        out.add(new Figure("Trailer volume (usable)", Units.formatVolume(usable, lengthUnit), null, null, null));
        boolean known = "known".equals(m.get("weight_status"));
        out.add(new Figure("Weight", known ? Units.formatWeight(Docs.num(m, "loaded_weight_kg"), weightUnit) : "not verified",
                known ? (Docs.num(m, "payload_utilization") != null ? Format.percent(Docs.num(m, "payload_utilization")) + " of payload" : null)
                        : "some gross weights are not known", known ? null : Tone.WARNING, null));
        out.add(new Figure("Balance front / rear", balance(Docs.map(m, "front_rear"), "front_pct", "rear_pct"), null, null, null));
        return out;
    }

    /** "58 / 42%", or a dash when the balance is not known. */
    public static String balance(Map<String, Object> shares, String a, String b) {
        return shares == null ? "–" : Js.str(Js.round(Vals.num(shares, a))) + " / " + Js.str(Js.round(Vals.num(shares, b))) + "%";
    }

    /** One check of a plan in a line, and how it is set off: "danger", "warning" or "muted". */
    public record CheckLine(String text, String kind) {
    }

    public static List<CheckLine> checks(Map<String, Object> record) {
        List<CheckLine> out = new ArrayList<>();
        for (Map<String, Object> c : Docs.maps(Docs.map(Docs.map(record, "plan"), "validation"), "checks")) {
            boolean ok = Vals.truthy(c, "ok");
            boolean applies = Vals.truthy(c, "applies");
            String note = Vals.str(c, "note");
            out.add(new CheckLine((ok ? (applies ? "✓" : "–") : "✗") + " " + Vals.str(c, "label") + (!applies && ok ? " (not verified)" : "")
                    + (note.isEmpty() ? "" : ": " + note), !ok ? "danger" : !applies ? "warning" : "muted"));
        }
        return out;
    }

    /** The warnings of a plan that are shown: not the merely informative, the first {@code limit}. */
    public static List<Map<String, Object>> warnings(List<Map<String, Object>> warnings, int limit) {
        List<Map<String, Object>> shown = Docs.filter(warnings, w -> !"info".equals(w.get("severity")));
        return shown.subList(0, Math.min(limit, shown.size()));
    }

    public static Tone warningTone(Map<String, Object> warning) {
        return "danger".equals(warning.get("severity")) ? Tone.DANGER : Tone.WARNING;
    }

    public static boolean hasLeftOut(Map<String, Object> record) {
        return !Docs.list(record, "excluded").isEmpty() || !Docs.list(record, "unverified").isEmpty() || Vals.num(record, "waiting_in_packing") > 0;
    }

    public static String waitingText(Map<String, Object> record) {
        return Format.plural(Vals.num(record, "waiting_in_packing"), "pallet") + " still in packing: not planned in this mode.";
    }

    // ------------------------------------------------------------------ the pallets in loading order

    /** The units of a plan in loading order; those without a step come last, in the order they have. */
    public static List<Map<String, Object>> ordered(Map<String, Object> record) {
        List<Map<String, Object>> rows = new ArrayList<>(Docs.maps(record, "units"));
        rows.sort(Comparator.comparingDouble(u -> Docs.num(u, "step", 1e9)));
        return rows;
    }

    /** What a unit is, in words. */
    public static String unitKindText(Map<String, Object> u) {
        if (Vals.truthy(u, "loose")) {
            List<Map<String, Object>> contents = Docs.maps(u, "contents");
            Map<String, Object> first = contents.isEmpty() ? null : contents.get(0);
            String sku = Vals.str(first, "sku");
            return Labels.KIND_LABEL.get("loose") + ": " + (!sku.isEmpty() ? sku : Vals.str(first, "name"));
        }
        return Labels.KIND_LABEL.get(Labels.showKind(u));
    }

    public static String stepText(Map<String, Object> u) {
        return u.get("step") == null ? "–" : Vals.text(u.get("step"));
    }

    /** Where a unit goes (or why it has no place) and what it weighs. */
    public static String unitLine(Map<String, Object> u, String lengthUnit, String weightUnit) {
        String where = Vals.truthy(u, "placed") ? Labels.positionText(u, lengthUnit)
                : "Not placed: " + (u.get("reason_text") == null ? "no room" : Vals.text(u.get("reason_text")));
        return where + " · " + Labels.grossText(Docs.num(u, "gross_kg"), weightUnit);
    }

    /** The first two warnings of a unit. */
    public static List<String> unitWarnings(Map<String, Object> u) {
        List<String> all = Vals.texts(u, "warnings");
        return all.subList(0, Math.min(2, all.size()));
    }

    /** One version of the history: its heading and the grey line under it. */
    public static String versionTitle(Map<String, Object> v) {
        return "Version " + Vals.text(v.get("n")) + " · " + Format.dateTime(Docs.str(v, "at"));
    }

    public static String versionLine(Map<String, Object> v) {
        return Vals.str(v, "reason") + " · " + Vals.text(v.get("placed_pallets")) + " of " + Vals.text(v.get("planned_pallets")) + " pallets, "
                + Vals.text(v.get("stacks")) + " stacks · " + Vals.str(v, "summary");
    }

    // ------------------------------------------------------------------ airbags

    /**
     * A gap gets an airbag from this width on until the user says otherwise (cm): 4 in where
     * lengths are shown in inches or feet, 10 cm otherwise, so that the field shows a round figure.
     */
    public static double airbagMinGap(String lengthUnit) {
        return Units.isImperial(lengthUnit) ? 4 * 2.54 : 10.0;
    }

    /** The thickness one airbag fills until the user says otherwise (cm): 18 in, or 45 cm. A wider gap gets several side by side. */
    public static double airbagMaxGap(String lengthUnit) {
        return Units.isImperial(lengthUnit) ? 18 * 2.54 : 45.0;
    }

    /** Said under the list of airbags: the positions are a suggestion, not a securement plan. */
    public static final String AIRBAG_NOTE = "Airbag positions are a planning suggestion from the plan's geometry. Follow your approved securement procedure.";

    /** Words under the two fields. */
    public static final String AIRBAG_HELP = "A gap in the plan at least this wide gets airbags; each airbag fills up to the second value.";

    /** Has the plan airbags to show. */
    public static boolean hasAirbags(Map<String, Object> airbags) {
        return airbags != null && Vals.num(airbags, "count") > 0;
    }

    /** Are these two widths a usable range: both greater than zero, the second not below the first. */
    public static boolean airbagRange(Double minCm, Double maxCm) {
        return minCm != null && maxCm != null && minCm > 0 && maxCm >= minCm;
    }

    /**
     * A small volume for reading, in the volume unit of the project: airbags are a few cubic
     * feet or a fraction of a cubic metre each, so small figures keep two decimals.
     */
    public static String airbagVolume(Double m3, String lengthUnit) {
        if (m3 == null) {
            return "–";
        }
        String unit = Units.volumeUnit(lengthUnit);
        double v = "ft³".equals(unit) ? m3 / M3_PER_FT3 : m3;
        return Js.grouped(v, v >= 100 ? 0 : v >= 10 ? 1 : 2) + " " + unit;
    }

    /** The tile of the result: how many airbags, and the space they take up in total. */
    public static Figure airbagFigure(Map<String, Object> airbags, String lengthUnit) {
        Map<String, Object> options = Docs.map(airbags, "options");
        return new Figure("Airbags", Vals.text(airbags.get("count")) + " · " + airbagVolume(Docs.num(airbags, "volume_m3"), lengthUnit),
                "space the airbags take up in total · " + Format.plural(Docs.list(airbags, "voids").size(), "gap") + " of "
                        + Units.formatLength(Docs.num(options, "min_gap_cm"), lengthUnit) + " or more, up to "
                        + Units.formatLength(Docs.num(options, "max_gap_cm"), lengthUnit) + " per airbag", null, "plan-airbags");
    }

    /** The line about gaps so wide that more than three airbags stand side by side in them; null when there are none. */
    public static String airbagLarge(Map<String, Object> airbags) {
        int n = Docs.filter(Docs.maps(airbags, "voids"), v -> Vals.num(v, "side_by_side") > 3).size();
        if (n == 0) {
            return null;
        }
        return n == 1 ? "1 large gap needs more than three airbags: consider blocking or bracing as well."
                : Format.count(n) + " large gaps need more than three airbags each: consider blocking or bracing as well.";
    }

    /** Where an airbag goes: "Between PLT-001 and PLT-002", "Between the left wall and PLT-001". */
    public static String airbagWhere(Map<String, Object> bag) {
        List<String> sides = new ArrayList<>();
        for (Object side : Docs.list(bag, "between")) {
            String s = Vals.text(side);
            sides.add(s.endsWith(" wall") ? "the " + s : s);
        }
        return sides.size() == 2 ? "Between " + sides.get(0) + " and " + sides.get(1) : "";
    }

    /** The gap an airbag stands in (and how many share it side by side), its size and its volume, in one line. */
    public static String airbagLine(Map<String, Object> bag, String lengthUnit) {
        double of = Vals.num(bag, "of");
        return "Gap " + Units.formatLength(Docs.num(bag, "gap_cm"), lengthUnit) + " " + ("length".equals(bag.get("across")) ? "along the length" : "across the width")
                + (of > 1 ? ", " + Format.count(of) + " airbags side by side" : "")
                + " · " + Units.formatDims(Docs.num(bag, "length"), Docs.num(bag, "width"), Docs.num(bag, "height"), lengthUnit)
                + " · " + airbagVolume(Docs.num(bag, "volume_m3"), lengthUnit);
    }
}
