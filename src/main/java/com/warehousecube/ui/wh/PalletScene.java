package com.warehousecube.ui.wh;

import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.viewer.SceneData.SceneTag;
import com.warehousecube.ui.viewer.ViewerPaint;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What the two 3D views of the pallet sections draw, worked out from the documents: one
 * pallet with its boxes, and the trailer with the pallets of a plan (every pallet as its deck
 * and the boxes on it, coloured by what the pallet is right now). No controls in here.
 */
public final class PalletScene {
    private PalletScene() {
    }

    private static final Set<String> ARRANGED_SOURCES = Set.of("estimate", "arrangement", "forecast", "proposed");
    private static final List<String> LEGEND_ORDER = List.of("loaded", "ready", "consolidated", "in_packing", "forecast", "loose");

    /** One pallet as a small "truck" with one raised floor (the deck) and its boxes as placements. */
    public record Pallet(List<Map<String, Object>> placements, Map<String, Object> truck) {
    }

    /**
     * The pallets of a plan in the trailer: the unit of each step, the outline of each step (the
     * plan's own placement) and the parts that are drawn (decks, boxes, blocks, loose freight).
     */
    public record Trailer(Map<Long, Map<String, Object>> byStep, Map<Long, Map<String, Object>> outline, List<Map<String, Object>> parts) {
    }

    /** A placement that carries nothing but its place: what the viewer needs to draw a box. */
    public static Map<String, Object> blankPlacement(long step, long line, long unit, Map<String, Object> b) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("step", step);
        p.put("line", line);
        p.put("unit", unit);
        p.put("unit_id", line + "#" + unit);
        for (String k : List.of("x", "y", "z", "l", "w", "h")) {
            p.put(k, b.get(k));
        }
        p.put("turn", "none");
        p.put("support", 1L);
        p.put("on", new ArrayList<>());
        p.put("access", "unchecked");
        p.put("reach", 0L);
        p.put("load_above_kg", 0L);
        p.put("flags", new ArrayList<>());
        p.put("locked", false);
        p.put("instruction", "");
        p.put("instruction_parts", new LinkedHashMap<String, Object>());
        p.put("notes", new ArrayList<>());
        return p;
    }

    /**
     * One pallet with its boxes. A box's step is its place in the build order (from 1), so
     * that the first boxes alone can be shown. Boxes of a line that is not in the project are
     * left out.
     */
    public static Pallet pallet(List<Map<String, Object>> boxes, Map<String, Object> space, List<Map<String, Object>> lines) {
        Map<String, Integer> index = new HashMap<>();
        for (int i = 0; i < lines.size(); i++) {
            index.put(Docs.str(lines.get(i), "id"), i);
        }
        Map<Integer, Long> seen = new HashMap<>();
        List<Map<String, Object>> placements = new ArrayList<>();
        Map<String, Object> deck = Docs.map(space, "deck");
        double deckHeight = Vals.num(deck, "height");
        double top = deckHeight;
        for (int i = 0; i < boxes.size(); i++) {
            Map<String, Object> b = boxes.get(i);
            top = Math.max(top, Vals.num(b, "z") + Vals.num(b, "h"));
            Integer line = index.get(Docs.str(b, "line_id"));
            if (line == null) {
                continue;
            }
            long unit = seen.getOrDefault(line, 0L) + 1;
            seen.put(line, unit);
            placements.add(blankPlacement(i + 1, line, unit, b));
        }
        Map<String, Object> structure = Docs.of("name", "Pallet", "kind", "raised_floor", "x_cm", deck == null ? null : deck.get("x"),
                "y_cm", deck == null ? null : deck.get("y"), "z_cm", 0L, "length_cm", deck == null ? null : deck.get("length"),
                "width_cm", deck == null ? null : deck.get("width"), "height_cm", deck == null ? null : deck.get("height"),
                "bears_load", true, "max_load_kg", null, "is_floor", true);
        Map<String, Object> truck = Docs.of("id", "pallet", "name", "Pallet", "preset", null, "verified", true,
                "length_cm", space.get("length"), "width_cm", space.get("width"), "height_cm", Math.max(top, deckHeight + 20),
                "max_payload_kg", null, "door_width_cm", null, "door_height_cm", null, "clearance_top_cm", 0L, "clearance_rear_cm", 0L,
                "front_support_cm", null, "rear_support_cm", null, "max_front_kg", null, "max_rear_kg", null, "axle_count", null,
                "floor_limit_kg_m2", null, "note", "", "structures", Docs.listOf(structure));
        return new Pallet(placements, truck);
    }

    /** The step of a placement or a unit as a whole number; null when it has none. */
    public static Long step(Map<String, Object> doc) {
        Double s = doc == null ? null : Docs.num(doc, "step");
        return s == null ? null : (Long) s.longValue();
    }

    private static Map<String, Object> box(double x, double y, double z, double l, double w, double h) {
        return Docs.of("x", x, "y", y, "z", z, "l", l, "w", w, "h", h);
    }

    /**
     * The trailer with the pallets of a plan. Loose freight has no pallet under it and is one
     * piece. A pallet is its deck and, on it, its boxes as arranged (recorded, estimated or
     * proposed) when that arrangement is what the outline was taken from and it lies inside
     * the outline; otherwise one block on the deck: the size is known, the arrangement is not.
     * A pallet turned a quarter has its boxes turned with it.
     */
    public static Trailer trailer(Map<String, Object> record, List<Map<String, Object>> pallets, double deckHeight) {
        Map<String, Object> plan = Docs.map(record, "plan");
        Map<Long, Map<String, Object>> byStep = new LinkedHashMap<>();
        for (Map<String, Object> u : Docs.maps(record, "units")) {
            Long s = step(u);
            if (s != null) {
                byStep.put(s, u);
            }
        }
        Map<String, Map<String, Object>> recorded = new HashMap<>();
        for (Map<String, Object> p : pallets) {
            recorded.put(Vals.lower(Docs.str(p, "label")), p);
        }
        Map<Long, Map<String, Object>> outline = new LinkedHashMap<>();
        List<Map<String, Object>> parts = new ArrayList<>();
        for (Map<String, Object> p : Docs.maps(plan, "placements")) {
            Long s = step(p);
            outline.put(s, p);
            Map<String, Object> u = byStep.get(s);
            if (u == null || Vals.truthy(u, "loose")) {
                parts.add(p);
                continue;
            }
            double px = Vals.num(p, "x");
            double py = Vals.num(p, "y");
            double pz = Vals.num(p, "z");
            double pl = Vals.num(p, "l");
            double pw = Vals.num(p, "w");
            double ph = Vals.num(p, "h");
            double deck = Math.min(deckHeight, ph / 2);
            parts.add(Docs.with(p, "h", deck, "flags", Docs.listOf("deck")));
            Map<String, Object> own = recorded.get(Vals.lower(Docs.str(u, "label")));
            Map<String, Object> arranged = Docs.map(u, "arrangement");
            if (arranged == null && !Vals.truthy(u, "consolidation") && own != null) {
                arranged = Docs.map(own, "arrangement");
                if (arranged == null) {
                    arranged = Docs.map(own, "estimate");
                }
            }
            List<Map<String, Object>> boxes = ARRANGED_SOURCES.contains(Vals.str(u, "dims_source")) && arranged != null
                    ? Docs.maps(arranged, "boxes") : List.of();
            boolean turned = Vals.truthy(u, "rotated");
            double along = turned ? pw : pl;
            List<Map<String, Object>> drawn = new ArrayList<>();
            for (Map<String, Object> b : boxes) {
                double bx = Vals.num(b, "x");
                double by = Vals.num(b, "y");
                double bz = Vals.num(b, "z");
                double bl = Vals.num(b, "l");
                double bw = Vals.num(b, "w");
                double bh = Vals.num(b, "h");
                drawn.add(turned ? box(px + by, py + (along - bx - bl), pz + bz, bw, bl, bh) : box(px + bx, py + by, pz + bz, bl, bw, bh));
            }
            boolean inside = !drawn.isEmpty();
            for (Map<String, Object> b : drawn) {
                inside &= Vals.num(b, "x") >= px - 0.6 && Vals.num(b, "y") >= py - 0.6 && Vals.num(b, "x") + Vals.num(b, "l") <= px + pl + 0.6
                        && Vals.num(b, "y") + Vals.num(b, "w") <= py + pw + 0.6 && Vals.num(b, "z") + Vals.num(b, "h") <= pz + ph + 0.6;
            }
            if (inside) {
                for (Map<String, Object> b : drawn) {
                    Map<String, Object> part = Docs.merge(p, b);
                    part.put("flags", new ArrayList<>());
                    parts.add(part);
                }
            } else {
                parts.add(Docs.with(p, "z", pz + deck, "h", ph - deck, "flags", new ArrayList<>()));
            }
        }
        return new Trailer(byStep, outline, parts);
    }

    /**
     * The airbags of a plan (the {@code bags} of the backend's answer) as boxes for the viewer. They belong to no step of the
     * loading sequence and to no freight line: step 0, so that they are there whatever part of the sequence is shown, and line -1.
     */
    public static List<Map<String, Object>> airbagParts(List<Map<String, Object>> bags) {
        List<Map<String, Object>> parts = new ArrayList<>();
        for (int i = 0; i < bags.size(); i++) {
            Map<String, Object> b = bags.get(i);
            Map<String, Object> part = blankPlacement(0, -1, i + 1, box(Vals.num(b, "x"), Vals.num(b, "y"), Vals.num(b, "z"),
                    Vals.num(b, "length"), Vals.num(b, "width"), Vals.num(b, "height")));
            part.put("flags", Docs.listOf("airbag"));
            parts.add(part);
        }
        return parts;
    }

    /** The number of every airbag as a text label on top of it, in its middle. */
    public static List<SceneTag> airbagMarks(List<Map<String, Object>> bags) {
        List<SceneTag> marks = new ArrayList<>();
        for (Map<String, Object> b : bags) {
            marks.add(new SceneTag("airbag-" + Docs.str(b, "id"), Vals.num(b, "x") + Vals.num(b, "length") / 2, Vals.num(b, "y") + Vals.num(b, "width") / 2,
                    Vals.num(b, "z") + Vals.num(b, "height"), Docs.str(b, "id"), false));
        }
        return marks;
    }

    /** Is this part an airbag. */
    public static boolean isAirbag(Map<String, Object> placement) {
        return Docs.list(placement, "flags").contains("airbag");
    }

    private static boolean isDeck(Map<String, Object> placement) {
        return Docs.list(placement, "flags").contains("deck");
    }

    /**
     * The colours of the pallets in the trailer and their legend. {@code kinds} (may be null)
     * gives, by label, the kind a pallet has at this moment where that differs from the plan's.
     * The legend names only what is in the plan; a deck and an unverified upper pallet have
     * entries of their own.
     */
    public static ViewerPaint paint(Map<String, Object> record, Map<String, String> kinds, Trailer scene) {
        return paint(record, kinds, scene, false);
    }

    /** The same; with {@code airbags} the legend also names the airbags, which are drawn solid in a colour of their own. */
    public static ViewerPaint paint(Map<String, Object> record, Map<String, String> kinds, Trailer scene, boolean airbags) {
        Map<Long, Map<String, Object>> byStep = scene.byStep();
        Set<String> present = new HashSet<>();
        boolean unverified = false;
        boolean decks = false;
        for (Map<String, Object> u : Docs.maps(record, "units")) {
            if (!Vals.truthy(u, "placed")) {
                continue;
            }
            present.add(Labels.showKind(u, kinds == null ? null : kinds.get(Docs.str(u, "label"))));
            unverified |= "unverified".equals(u.get("stack"));
            decks |= !Vals.truthy(u, "loose");
        }
        List<ViewerPaint.Entry> legend = new ArrayList<>();
        for (String k : LEGEND_ORDER) {
            if (present.contains(k)) {
                legend.add(new ViewerPaint.Entry(Labels.KIND_LABEL.get(k), Labels.KIND_COLOR.get(k), Labels.KIND_GLASS.get(k)));
            }
        }
        if (unverified) {
            legend.add(new ViewerPaint.Entry("UNVERIFIED stack (upper pallet)", Labels.UNVERIFIED));
        }
        if (decks) {
            legend.add(new ViewerPaint.Entry("Pallet (deck)", Labels.DECK_COLOR));
        }
        if (airbags) {
            legend.add(new ViewerPaint.Entry(Labels.AIRBAG_LABEL, Labels.AIRBAG_COLOR));
        }
        Map<String, String> now = kinds == null ? Map.of() : Map.copyOf(kinds);
        return new ViewerPaint("Pallet status", p -> {
            if (isAirbag(p)) {
                return Labels.AIRBAG_COLOR;
            }
            if (isDeck(p)) {
                return Labels.DECK_COLOR;
            }
            Map<String, Object> u = byStep.get(step(p));
            if (u != null && "unverified".equals(u.get("stack")) && "upper".equals(u.get("tier"))) {
                return Labels.UNVERIFIED;
            }
            return Labels.KIND_COLOR.get(kindOf(u, now));
        }, p -> !isAirbag(p) && Boolean.TRUE.equals(Labels.KIND_GLASS.get(kindOf(byStep.get(step(p)), now))), legend);
    }

    private static String kindOf(Map<String, Object> unit, Map<String, String> kinds) {
        return unit == null ? "ready" : Labels.showKind(unit, kinds.get(Docs.str(unit, "label")));
    }

    /** The step of the unit with this label, or null. */
    public static Long stepOf(Map<String, Object> record, String label) {
        if (label == null || label.isEmpty()) {
            return null;
        }
        for (Map<String, Object> u : Docs.maps(record, "units")) {
            if (label.equals(u.get("label"))) {
                return step(u);
            }
        }
        return null;
    }
}
