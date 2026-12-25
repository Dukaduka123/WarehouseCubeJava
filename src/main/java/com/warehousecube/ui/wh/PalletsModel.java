package com.warehousecube.ui.wh;

import com.warehousecube.ui.kit.Tone;
import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.lib.Format;
import com.warehousecube.ui.lib.Js;
import com.warehousecube.ui.lib.Units;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The rules and the words of the Pallets section, apart from its controls. */
public final class PalletsModel {
    private PalletsModel() {
    }

    /** Where the outline of a pallet comes from, in words. */
    public static final Map<String, String> DIMS_SOURCE = ordered("measured", "measured", "arrangement", "from the confirmed arrangement",
            "estimate", "ESTIMATE, not measured", "measured_height", "height measured", "empty", "empty pallet", "unknown", "not known");
    /** How a pallet came into the records, in words. */
    public static final Map<String, String> SOURCE = ordered("imported", "Imported with the manifest", "manual", "Entered by hand",
            "generated", "Label generated here", "consolidated", "Made by a consolidation", "simulated", "SIMULATED picking (not real)");
    /** The choices of the list's filter, in order: value, words. "all" gets the number of pallets added. */
    public static final Map<String, String> FILTERS = ordered("all", "All pallets", "in_packing", "In Packing", "packed", "Packed",
            "loaded", "Loaded", "exception", "With an exception", "empty", "Emptied by a consolidation");

    private static Map<String, String> ordered(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put(kv[i], kv[i + 1]);
        }
        return java.util.Collections.unmodifiableMap(m);
    }

    // ------------------------------------------------------------------ the list

    /** What is searched for: the typed text without the blanks around it, in small letters. */
    public static String needle(String query) {
        return Vals.key(query);
    }

    /**
     * The pallets the list shows. Emptied pallets are shown only under "all" and "empty". The
     * search looks at the label, the barcode, the destination and the SKUs and order numbers
     * of what is on the pallet.
     */
    public static List<Map<String, Object>> shown(List<Map<String, Object>> views, String filter, String q) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> v : views) {
            boolean empty = "empty".equals(v.get("state"));
            if ("empty".equals(filter) ? !empty : empty && !"all".equals(filter)) {
                continue;
            }
            if ("packed".equals(filter) && !"packed".equals(v.get("packing_status"))) {
                continue;
            }
            if ("in_packing".equals(filter) && !"in_packing".equals(v.get("packing_status"))) {
                continue;
            }
            if ("loaded".equals(filter) && !"loaded".equals(v.get("loading_status"))) {
                continue;
            }
            if ("exception".equals(filter) && !Vals.truthy(v, "exception")) {
                continue;
            }
            if (q.isEmpty() || matches(v, q)) {
                out.add(v);
            }
        }
        return out;
    }

    private static boolean matches(Map<String, Object> v, String q) {
        if (Vals.lower(Vals.str(v, "label")).contains(q) || Vals.lower(Vals.str(v, "barcode")).contains(q)
                || Vals.lower(Vals.str(v, "destination")).contains(q)) {
            return true;
        }
        for (Map<String, Object> c : Docs.maps(v, "contents")) {
            if (Vals.lower(Vals.str(c, "sku")).contains(q) || Vals.lower(Vals.str(c, "order_number")).contains(q)) {
                return true;
            }
        }
        return false;
    }

    /** The pallet a scanned text names: by its label or its barcode, without regard to case. Null when none. */
    public static Map<String, Object> scanHit(List<Map<String, Object>> views, String q) {
        for (Map<String, Object> v : views) {
            String barcode = Vals.str(v, "barcode");
            if (Vals.lower(Vals.str(v, "label")).equals(q) || (!barcode.isEmpty() && Vals.lower(barcode).equals(q))) {
                return v;
            }
        }
        return null;
    }

    /** "All pallets (6)" */
    public static String allLabel(int pallets) {
        return "All pallets (" + pallets + ")";
    }

    /** The grey line of a row of the list: boxes, SKU, height, destination. */
    public static String rowSummary(Map<String, Object> v, String lengthUnit) {
        List<Map<String, Object>> contents = Docs.maps(v, "contents");
        String sku;
        if (Vals.truthy(v, "mixed")) {
            sku = Vals.text(v.get("skus")) + " SKUs";
        } else {
            Object first = contents.isEmpty() ? null : contents.get(0).get("sku");
            sku = first == null ? "no SKU" : Vals.text(first);
        }
        String height = Vals.truthy(v, "height_cm") ? Units.formatLength(Docs.num(v, "height_cm"), lengthUnit) + " high" : "height not known";
        String destination = Vals.str(v, "destination");
        return Format.plural(Vals.num(v, "boxes"), "box", "boxes") + " · " + sku + " · " + height + (destination.isEmpty() ? "" : " · " + destination);
    }

    /** "6 pallets · 66 boxes on them" */
    public static String countText(Map<String, Object> wh) {
        Map<String, Object> totals = Docs.map(wh, "totals");
        return Format.plural(Vals.num(totals, "pallets"), "pallet") + " · " + Format.count(Docs.num(totals, "on_pallets")) + " boxes on them";
    }

    /** The picked pallets that still exist, in the order of the list. */
    public static List<String> chosen(List<Map<String, Object>> views, java.util.Set<String> picked) {
        List<String> out = new ArrayList<>();
        for (Map<String, Object> v : views) {
            String label = Docs.str(v, "label");
            if (picked.contains(label)) {
                out.add(label);
            }
        }
        return out;
    }

    /** Boxes of the manifest that stand on no pallet. */
    public static double freeBoxes(Map<String, Object> wh) {
        Map<String, Object> totals = Docs.map(wh, "totals");
        return Vals.num(totals, "boxes") - Vals.num(totals, "on_pallets");
    }

    /** The seed of a simulation: the typed number, 1 when it is none or zero. */
    public static Number seed(String typed) {
        double n = Vals.toNumber(typed);
        return Double.isNaN(n) || n == 0 ? 1L : Vals.number(n);
    }

    /** The pallets boxes can be moved to from the pallet with this label: not loaded, not emptied. */
    public static List<String> others(List<Map<String, Object>> views, String label) {
        List<String> out = new ArrayList<>();
        for (Map<String, Object> v : views) {
            if (!label.equals(v.get("label")) && !Vals.truthy(v, "loaded") && !"empty".equals(v.get("state"))) {
                out.add(Docs.str(v, "label"));
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ adding boxes

    /** A freight line with boxes that are on no pallet. */
    public record Free(Map<String, Object> line, double free) {
    }

    /** The lines that still have boxes on no pallet, in the order of the manifest. */
    public static List<Free> freeLines(List<Map<String, Object>> lines, List<Map<String, Object>> pallets) {
        Map<String, Double> on = new LinkedHashMap<>();
        for (Map<String, Object> p : pallets) {
            for (Map<String, Object> c : Docs.maps(p, "contents")) {
                on.merge(Vals.str(c, "line_id"), Vals.num(c, "count"), Double::sum);
            }
        }
        List<Free> out = new ArrayList<>();
        for (Map<String, Object> l : lines) {
            double free = Vals.num(l, "quantity") - on.getOrDefault(Vals.str(l, "id"), 0.0);
            if (free > 0) {
                out.add(new Free(l, free));
            }
        }
        return out;
    }

    /** "C-300 · SO-2 (20 not on a pallet)" */
    public static String freeLabel(Free f) {
        String sku = Vals.str(f.line(), "sku");
        String order = Vals.str(f.line(), "order_number");
        return (!sku.isEmpty() ? sku : Vals.str(f.line(), "name")) + (order.isEmpty() ? "" : " · " + order) + " (" + Js.str(f.free()) + " not on a pallet)";
    }

    /** The action that puts boxes of a line on a pallet. */
    public static Map<String, Object> assignAction(String label, String lineId, long count) {
        return Docs.of("type", "pallet_assign", "label", label, "line_id", lineId, "count", count);
    }

    /** The action that moves boxes to another pallet, or off the pallet when {@code to} is empty. */
    public static Map<String, Object> moveAction(String from, String to, String lineId, long count) {
        return to != null && !to.isEmpty()
                ? Docs.of("type", "pallet_transfer", "from", from, "to", to, "line_id", lineId, "count", count)
                : Docs.of("type", "pallet_unassign", "label", from, "line_id", lineId, "count", count);
    }

    // ------------------------------------------------------------------ the detail

    /** The arrangement a pallet has now: the confirmed one, or the estimate when it has boxes. Null when neither. */
    public static Map<String, Object> currentArrangement(Map<String, Object> pallet) {
        Map<String, Object> arrangement = Docs.map(pallet, "arrangement");
        if (arrangement != null) {
            return arrangement;
        }
        Map<String, Object> estimate = Docs.map(pallet, "estimate");
        return estimate != null && !Docs.list(estimate, "boxes").isEmpty() ? estimate : null;
    }

    /** Can an arrangement be drawn: it has boxes and its space has a deck. */
    public static boolean drawable(Map<String, Object> arrangement) {
        return arrangement != null && !Docs.list(arrangement, "boxes").isEmpty() && Docs.map(arrangement, "space") != null
                && Docs.map(arrangement, "space").containsKey("deck");
    }

    /** What the arrangement on screen is, in words. */
    public static String arrangementKind(boolean showingProposal, Map<String, Object> pallet) {
        return showingProposal ? "Proposed arrangement (not applied)" : Docs.map(pallet, "arrangement") != null ? "Confirmed arrangement"
                : "Estimated arrangement — nobody recorded how this pallet is built";
    }

    /** Why there is nothing to draw; null for an empty pallet, which needs no words. */
    public static String noArrangementWords(Map<String, Object> view) {
        if (Vals.num(view, "boxes") <= 0) {
            return null;
        }
        return Boolean.FALSE.equals(view.get("fits"))
                ? "By estimate these boxes do not fit on one pallet of this type (about " + Vals.text(view.get("pallets_needed"))
                        + " needed). Check the box sizes and the maximum pallet height."
                : "The size of some boxes is not known, so the pallet cannot be drawn.";
    }

    public static String boxesFact(Map<String, Object> view) {
        double skus = Vals.num(view, "skus");
        return Format.count(Docs.num(view, "boxes")) + " (" + Js.str(skus) + " SKU" + (skus == 1 ? "" : "s") + ")";
    }

    public static String boxWeightFact(Map<String, Object> view, String weightUnit) {
        double unknown = Vals.num(view, "unknown_weight_boxes");
        return Units.formatWeight(Docs.num(view, "known_weight_kg"), weightUnit)
                + (unknown != 0 ? " + " + Format.plural(unknown, "box", "boxes") + " of unknown weight" : "");
    }

    /** What a pallet can carry on top, in words: "Nothing", "Not known" or the weight. */
    public static String capacityText(Map<String, Object> capacity, String weightUnit) {
        if ("no".equals(Docs.str(capacity, "status"))) {
            return "Nothing";
        }
        Double kg = Docs.num(capacity, "kg");
        return kg == null ? "Not known" : Units.formatWeight(kg, weightUnit);
    }

    public static String capacityPill(Map<String, Object> capacity) {
        String status = Docs.str(capacity, "status");
        return "verified".equals(status) ? "verified" : "no".equals(status) ? "not stackable" : "UNVERIFIED";
    }

    public static Tone capacityTone(Map<String, Object> capacity) {
        String status = Docs.str(capacity, "status");
        return "verified".equals(status) ? Tone.SUCCESS : "no".equals(status) ? Tone.NEUTRAL : Tone.WARNING;
    }

    public static String destinationFact(Map<String, Object> view) {
        String destination = Vals.str(view, "destination");
        if (!destination.isEmpty()) {
            return destination;
        }
        List<String> all = Vals.texts(view, "destinations");
        return all.size() > 1 ? "Mixed: " + String.join(", ", all) : "–";
    }

    public static String ordersFact(Map<String, Object> view) {
        String joined = String.join(", ", Vals.texts(view, "orders"));
        return joined.isEmpty() ? "–" : joined;
    }

    public static String sourceFact(Map<String, Object> view) {
        String source = Vals.str(view, "source");
        return SOURCE.getOrDefault(source, source);
    }

    /** Where a loaded pallet stands on the trailer. */
    public static String loadedFact(Map<String, Object> loaded, String lengthUnit) {
        return Units.formatLength(Docs.num(loaded, "x"), lengthUnit) + " from the front wall, " + Units.formatLength(Docs.num(loaded, "y"), lengthUnit)
                + " from the left wall" + (Vals.truthy(loaded, "on") ? ", on top of " + Vals.text(loaded.get("on")) : ", on the floor")
                + (Vals.truthy(loaded, "as_planned") ? "" : " (not as planned)");
    }

    /** The label of the pallet that stands on this one, banded to it; null when none does. */
    public static String carries(Map<String, Object> wh, String label) {
        for (Map<String, Object> v : Docs.maps(wh, "views")) {
            if (label.equals(v.get("stacked_on"))) {
                return Docs.str(v, "label");
            }
        }
        return null;
    }

    /** Is the measuring block open to begin with: a packed pallet whose size is only an estimate. */
    public static boolean measureOpen(Map<String, Object> view) {
        return "estimate".equals(view.get("dims_source")) && "packed".equals(view.get("packing_status"));
    }

    // ------------------------------------------------------------------ the proposal

    /** One row of the comparison of a proposal with the pallet as it is: what, now, proposed. */
    public record Compare(String what, String now, String proposed) {
    }

    public static List<Compare> compare(Map<String, Object> proposal, String lengthUnit, String weightUnit) {
        Map<String, Object> m = Docs.map(proposal, "metrics");
        if (m == null) {
            return List.of();
        }
        Map<String, Object> before = Docs.map(proposal, "before");
        Double beforeHeight = Docs.num(before, "height_cm");
        double height = Vals.num(m, "height_cm");
        Double lower = beforeHeight != null ? (Double) (beforeHeight - height) : null;
        List<Compare> rows = new ArrayList<>();
        rows.add(new Compare("Loaded height",
                beforeHeight != null ? Units.formatLength(beforeHeight, lengthUnit) + (Vals.truthy(before, "actual_known") ? "" : " (estimate)") : "not measured",
                Units.formatLength(height, lengthUnit) + (lower != null && lower > 0.5 ? " (" + Units.formatLength(lower, lengthUnit) + " lower)" : "")));
        rows.add(new Compare("Space used inside the outline", Format.percent(Docs.num(before, "envelope_utilization")),
                Format.percent(Docs.num(m, "envelope_utilization"))));
        rows.add(new Compare("Layers", "–", Vals.text(m.get("layers"))));
        rows.add(new Compare("Top surface covered", "–", Format.percent(Docs.num(m, "top_coverage"))));
        rows.add(new Compare("Gross weight", Labels.grossText(Docs.num(before, "gross_kg"), weightUnit), Labels.grossText(Docs.num(m, "gross_kg"), weightUnit)));
        return rows;
    }

    /** May the proposal be confirmed: not when the pallet changed since, nor when it failed the checks. */
    public static boolean confirmDisabled(Map<String, Object> view, Map<String, Object> proposal) {
        Map<String, Object> validation = Docs.map(proposal, "validation");
        return Vals.truthy(view, "stale_proposal") || (validation != null && Boolean.FALSE.equals(validation.get("ok")));
    }

    public static String stepsToggleText(boolean open, Map<String, Object> proposal) {
        return (open ? "Hide" : "Show") + " the " + Docs.list(proposal, "steps").size() + " build steps";
    }

    /** One build step in words; the name of what is placed comes first and is set in bold by the screen. */
    public static String stepWords(Map<String, Object> s, String lengthUnit) {
        return ", layer " + Vals.text(s.get("layer")) + ": " + Units.formatLength(Docs.num(s, "from_front_cm"), lengthUnit) + " from the front edge, "
                + Units.formatLength(Docs.num(s, "from_left_cm"), lengthUnit) + " from the left edge"
                + (Vals.truthy(s, "on_deck") ? ", on the pallet deck" : ", " + Units.formatLength(Docs.num(s, "up_cm"), lengthUnit) + " above the deck")
                + (Vals.truthy(s, "turned") ? " — placed " + Units.formatDims(Docs.num(s, "l"), Docs.num(s, "w"), Docs.num(s, "h"), lengthUnit)
                        + (Vals.truthy(s, "upright") ? " (turned, still upright)" : " (laid on another side)") : "");
    }

    public static String stepName(Map<String, Object> s) {
        String sku = Vals.str(s, "sku");
        return !sku.isEmpty() ? sku : Vals.str(s, "name");
    }

    // ------------------------------------------------------------------ contents

    public static String orderCell(Map<String, Object> c) {
        String number = Vals.str(c, "order_number");
        String line = Vals.str(c, "order_line");
        return (number.isEmpty() ? "–" : number) + (line.isEmpty() ? "" : " / " + line);
    }

    /** A size that is zero is not known. */
    public static String sizeCell(Map<String, Object> c, String lengthUnit) {
        return Units.formatDims(orNull(c, "length_cm"), orNull(c, "width_cm"), orNull(c, "height_cm"), lengthUnit);
    }

    private static Double orNull(Map<String, Object> doc, String key) {
        return Vals.truthy(doc, key) ? Docs.num(doc, key) : null;
    }

    /** What deleting a pallet does to its boxes; null when it has none. */
    public static String deleteWords(Map<String, Object> view) {
        double boxes = Vals.num(view, "boxes");
        return boxes > 0 ? "Its " + Format.plural(boxes, "box", "boxes") + " stay on the manifest as packed boxes on no pallet." : null;
    }
}
