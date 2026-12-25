package com.warehousecube.ui.wh;

import com.warehousecube.ui.kit.Tone;
import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.lib.Format;
import com.warehousecube.ui.lib.Units;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** The rules and the words of the Consolidation section, apart from its controls. */
public final class ConsolidationModel {
    private ConsolidationModel() {
    }

    /** What a plan's status reads as. */
    public static String statusLabel(String status) {
        return switch (status == null ? "" : status) {
            case "proposed" -> "Proposed — nothing changed";
            case "approved" -> "Approved — transfers not confirmed";
            case "confirmed" -> "Carried out and confirmed";
            case "rejected" -> "Rejected";
            default -> "";
        };
    }

    public static Tone statusTone(String status) {
        return switch (status == null ? "" : status) {
            case "proposed" -> Tone.INFO;
            case "approved" -> Tone.WARNING;
            case "confirmed" -> Tone.SUCCESS;
            default -> Tone.NEUTRAL;
        };
    }

    // ------------------------------------------------------------------ choosing the pallets

    /** The pallets that hold boxes: emptied pallets and pallets without boxes are not offered. */
    public static List<Map<String, Object>> views(Map<String, Object> wh) {
        return Docs.filter(Docs.maps(wh, "views"), v -> !"empty".equals(v.get("state")) && Vals.num(v, "boxes") > 0);
    }

    /** The destinations of those pallets, each once, in order of their letters. */
    public static List<String> destinations(List<Map<String, Object>> views) {
        Set<String> out = new TreeSet<>();
        for (Map<String, Object> v : views) {
            String d = Vals.str(v, "destination");
            if (!d.isEmpty()) {
                out.add(d);
            }
        }
        return new ArrayList<>(out);
    }

    /** The pallets listed: all, or those of one destination. */
    public static List<Map<String, Object>> shown(List<Map<String, Object>> views, String destination) {
        return Docs.filter(views, v -> destination == null || destination.isEmpty() || destination.equals(v.get("destination")));
    }

    /** The listed pallets that can be consolidated: the backend names no reason against it. */
    public static List<Map<String, Object>> eligible(List<Map<String, Object>> shown) {
        return Docs.filter(shown, v -> !Vals.truthy(v, "eligible"));
    }

    /** The labels of the picked pallets among those that can be consolidated, in the order of the list. */
    public static List<String> chosen(List<Map<String, Object>> eligible, Set<String> picked) {
        List<String> out = new ArrayList<>();
        for (Map<String, Object> v : eligible) {
            if (picked.contains(Docs.str(v, "label"))) {
                out.add(Docs.str(v, "label"));
            }
        }
        return out;
    }

    public static String pickAllText(int chosen, int eligible) {
        return chosen == eligible && eligible > 0 ? "Clear" : "All eligible (" + eligible + ")";
    }

    /** What "pick all" leaves picked: nothing when all are picked already, else every pallet that can be consolidated. */
    public static List<String> pickAll(int chosen, List<Map<String, Object>> eligible) {
        if (chosen == eligible.size()) {
            return List.of();
        }
        return eligible.stream().map(v -> Docs.str(v, "label")).toList();
    }

    /** The grey line of a pallet in the list. */
    public static String rowSummary(Map<String, Object> v, String lengthUnit) {
        String destination = Vals.str(v, "destination");
        return Format.plural(Vals.num(v, "boxes"), "box", "boxes") + " · "
                + (Vals.truthy(v, "height_cm") ? Units.formatLength(Docs.num(v, "height_cm"), lengthUnit) : "height ?")
                + ("estimate".equals(v.get("dims_source")) ? " (est.)" : "") + (destination.isEmpty() ? "" : " · " + destination);
    }

    public static String consolidateText(int chosen) {
        return "Consolidate " + (chosen >= 2 ? Format.plural(chosen, "pallet") : "Pallets");
    }

    /** The target number of pallets as it is sent: nothing typed and anything that is no number are "no target". */
    public static Number target(String typed) {
        if (typed == null || com.warehousecube.ui.lib.Js.trim(typed).isEmpty()) {
            return null;
        }
        double n = Vals.toNumber(typed);
        return Double.isNaN(n) || Double.isInfinite(n) ? null : Vals.number(n);
    }

    /** What the calculation is asked for. */
    public static Map<String, Object> request(List<String> chosen, Object strategy, String target) {
        return Docs.of("labels", new ArrayList<Object>(chosen), "strategy", strategy, "target", target(target));
    }

    // ------------------------------------------------------------------ a plan

    /** The plan shown: the chosen one, or the newest; null when there is none. */
    public static Map<String, Object> current(List<Map<String, Object>> plans, String selected) {
        Map<String, Object> plan = selected == null ? null : Docs.byKey(plans, "id", selected);
        if (plan != null) {
            return plan;
        }
        return plans.isEmpty() ? null : plans.get(plans.size() - 1);
    }

    /** One line of the list of plans. */
    public static String planOption(Map<String, Object> p) {
        Map<String, Object> m = Docs.map(p, "metrics");
        return Format.dateTime(Docs.str(p, "created_at")) + " · " + Vals.text(m.get("original_pallets")) + " → " + Vals.text(m.get("proposed_pallets"))
                + " pallets · " + statusLabel(Docs.str(p, "status"));
    }

    public static boolean stacking(Map<String, Object> plan) {
        return "stack".equals(plan.get("kind"));
    }

    public static boolean allDone(Map<String, Object> plan) {
        return Docs.maps(plan, "transfers").stream().allMatch(t -> Vals.truthy(t, "done"));
    }

    /**
     * May the plan not be approved now: while another change is on its way, when it did not pass
     * the checks, or when it has nothing to do. A plan that stacks whole pallets moves no box
     * and can be approved: what counts is that it has steps to carry out.
     */
    public static boolean approveDisabled(Map<String, Object> plan, boolean busy) {
        return busy || !Vals.truthy(Docs.map(plan, "validation"), "ok") || Docs.list(plan, "transfers").isEmpty();
    }

    public static String strategyLine(Map<String, Object> plan, List<Map<String, Object>> strategies) {
        Map<String, Object> strategy = Docs.byKey(strategies, "key", plan.get("strategy"));
        return (strategy != null ? Vals.str(strategy, "label") : Vals.str(plan, "strategy")) + " · " + Format.dateTime(Docs.str(plan, "created_at"));
    }

    /** A figure card of a plan: label, value, note, and whether the value is set off (success or warning). */
    public record Figure(String label, String value, String note, Tone tone) {
    }

    public static List<Figure> figures(Map<String, Object> plan, String lengthUnit, String weightUnit) {
        Map<String, Object> m = Docs.map(plan, "metrics");
        boolean stacking = stacking(plan);
        List<Figure> out = new ArrayList<>();
        double stacks = Vals.num(m, "stacks");
        if (stacking) {
            out.add(new Figure("Floor positions", Vals.text(m.get("floor_positions_before")) + " → " + Vals.text(m.get("floor_positions_after")),
                    Format.plural(stacks, "stack") + " of two pallets", stacks > 0 ? Tone.SUCCESS : null));
            out.add(new Figure("Boxes moved by hand", "0", Format.plural(Vals.num(m, "transfer_steps"), "pallet lift") + " with the handling equipment", null));
        } else {
            out.add(new Figure("Pallets", Vals.text(m.get("original_pallets")) + " → " + Vals.text(m.get("proposed_pallets")),
                    Vals.text(m.get("eliminated")) + " eliminated (" + Vals.text(m.get("reduction_pct")) + "%)", Vals.num(m, "eliminated") > 0 ? Tone.SUCCESS : null));
            out.add(new Figure("Boxes to transfer", Format.count(Docs.num(m, "boxes_to_transfer")), Format.plural(Vals.num(m, "transfer_steps"), "move")
                    + " · about " + Vals.text(m.get("handling_minutes_estimate")) + " min by hand (assumption)", null));
        }
        out.add(new Figure("Tallest pallet", Units.formatLength(Docs.num(m, "tallest_before_cm"), lengthUnit) + " → "
                + Units.formatLength(Docs.num(m, "tallest_after_cm"), lengthUnit), null, null));
        boolean validated = Vals.truthy(Docs.map(plan, "validation"), "weight_validated");
        out.add(new Figure("Gross weight", Labels.grossText(Docs.num(m, "gross_after_kg"), weightUnit), validated ? "weights known" : "NOT validated",
                validated ? null : Tone.WARNING));
        return out;
    }

    /** How a set of pallets loads into the selected truck, in words. */
    public static String fitText(Map<String, Object> f, String lengthUnit) {
        if (f == null) {
            return "not evaluated";
        }
        return Vals.text(f.get("loaded_pallets")) + " of " + Vals.text(f.get("total_pallets")) + " pallets, "
                + Units.formatVolume(Docs.num(f, "loaded_product_m3"), lengthUnit) + " of product, " + Vals.text(f.get("stacks")) + " stacks, "
                + Units.formatLength(Docs.num(f, "load_length_cm"), lengthUnit) + " of floor length";
    }

    /** The notes of a plan: those of its checks, then its own. */
    public static List<String> notes(Map<String, Object> plan) {
        List<String> out = new ArrayList<>(Vals.texts(Docs.map(plan, "validation"), "notes"));
        out.addAll(Vals.texts(plan, "notes"));
        return out;
    }

    public static Tone noteTone(String note) {
        return note.contains("NOT") ? Tone.WARNING : Tone.INFO;
    }

    /** The first five problems of a plan that failed its checks, as one paragraph. */
    public static String problems(Map<String, Object> plan) {
        List<String> all = Vals.texts(Docs.map(plan, "validation"), "problems");
        return String.join(" ", all.subList(0, Math.min(5, all.size())));
    }

    /** The grey words after a stacking move: height and weight of the stack. */
    public static String stackWords(Map<String, Object> t, String lengthUnit, String weightUnit) {
        return "· " + Units.formatLength(Docs.num(t, "height_cm"), lengthUnit) + " high · " + Labels.grossText(Docs.num(t, "gross_kg"), weightUnit);
    }

    /** Is a step shown as done: struck through once the plan is approved. */
    public static boolean struck(Map<String, Object> plan, Map<String, Object> transfer) {
        return Vals.truthy(transfer, "done") && !"proposed".equals(plan.get("status"));
    }

    public static String transferNote(boolean stacking) {
        return stacking
                ? "Nothing is stacked by approving. After approval, tick each stack as it is built and banded; the pallet records change only when you "
                        + "confirm them all."
                : "Nothing is moved by approving. After approval, tick each transfer as it is done; the pallet records change only when you confirm "
                        + "them all.";
    }

    /** The question before the plan is confirmed: title, words, button. */
    public static String[] confirmQuestion(Map<String, Object> plan) {
        Map<String, Object> m = Docs.map(plan, "metrics");
        if (stacking(plan)) {
            return new String[] {"Were all stacks built and banded?", "Confirming records " + Format.plural(Vals.num(m, "stacks"), "stack")
                    + " of two pallets. Confirm only when each upper pallet physically stands on the pallet named and the two are banded together.",
                "Yes, record the stacks"};
        }
        return new String[] {"Were all transfers carried out?", "Confirming updates the pallet records: "
                + Format.plural(Vals.num(m, "boxes_to_transfer"), "box", "boxes") + " move, " + Format.plural(Vals.num(m, "eliminated"), "pallet")
                + " become empty. Confirm only when the boxes physically stand on the pallets named.", "Yes, update the pallets"};
    }

    // ------------------------------------------------------------------ resulting pallets

    /** "8 × A-100, 20 × B-200" */
    public static String contentsText(Map<String, Object> r) {
        List<String> parts = new ArrayList<>();
        for (Map<String, Object> c : Docs.maps(r, "contents")) {
            parts.add(Vals.text(c.get("count")) + " × " + nameOf(c));
        }
        return String.join(", ", parts);
    }

    public static String nameOf(Map<String, Object> c) {
        String sku = Vals.str(c, "sku");
        return !sku.isEmpty() ? sku : Vals.str(c, "name");
    }

    /** "PLT-002 (18), PLT-004 (10)" */
    public static String sourcesText(Map<String, Object> r) {
        List<String> parts = new ArrayList<>();
        Map<String, Object> sources = Docs.map(r, "sources");
        if (sources != null) {
            for (Map.Entry<String, Object> e : sources.entrySet()) {
                parts.add(e.getKey() + " (" + Vals.text(e.getValue()) + ")");
            }
        }
        return String.join(", ", parts);
    }

    public static String heightCell(Map<String, Object> r, String lengthUnit) {
        return Units.formatLength(Docs.num(r, "height_cm"), lengthUnit) + (Vals.truthy(r, "unchanged") ? "" : " (proposed)");
    }

    /** The grey line under the name of a resulting pallet. */
    public static String resultSummary(Map<String, Object> r, String lengthUnit, String weightUnit) {
        String height = Vals.truthy(r, "height_cm")
                ? Units.formatLength(Docs.num(r, "height_cm"), lengthUnit) + " high (" + (Vals.truthy(r, "unchanged") ? Vals.str(r, "dims_source") : "proposed") + ")"
                : "height not known";
        return Format.plural(Vals.num(r, "boxes_total"), "box", "boxes") + " · " + height + " · gross " + Labels.grossText(Docs.num(r, "gross_kg"), weightUnit);
    }

    public static String resultMetrics(Map<String, Object> metrics) {
        return Vals.text(metrics.get("layers")) + " layers · " + Format.percent(Docs.num(metrics, "envelope_utilization")) + " of the outline used · top "
                + Format.percent(Docs.num(metrics, "top_coverage")) + " covered";
    }

    public static String fromText(Map<String, Object> r) {
        String sources = sourcesText(r);
        return "From: " + (sources.isEmpty() ? "–" : sources);
    }

    /** How a compared approach would load, in a few words. */
    public static String candidateFit(Map<String, Object> c) {
        Map<String, Object> fit = Docs.map(c, "fit");
        return fit == null ? "–" : Vals.text(fit.get("loaded_pallets")) + "/" + Vals.text(fit.get("total_pallets")) + " pallets, " + Vals.text(fit.get("stacks")) + " stacks";
    }
}
