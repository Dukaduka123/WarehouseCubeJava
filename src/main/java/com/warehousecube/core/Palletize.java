package com.warehousecube.core;

import com.warehousecube.engine.ItemType;
import com.warehousecube.engine.Models;
import com.warehousecube.engine.PackOptions;
import com.warehousecube.engine.Pallets;
import com.warehousecube.engine.Placement;
import com.warehousecube.engine.Segregation;
import com.warehousecube.engine.Truck;
import com.warehousecube.util.Json;
import com.warehousecube.util.Py;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.DoubleSupplier;
import java.util.function.Supplier;

/**
 * Pallets as small loading spaces: arranging the boxes of one pallet, and consolidating several.
 *
 * <p>All arranging is done by the WarehouseCube engine's own pallet builder
 * ({@link Pallets}), which plans a pallet with the same heuristics as a trailer and has every
 * result replayed by the engine's independent checker. This class
 *
 * <ul>
 * <li>turns a pallet record and its boxes into the engine's objects and back,
 * <li>estimates the size of a pallet nobody measured (and says it is an estimate),
 * <li>proposes a better arrangement of one pallet ({@link #optimizePallet}),
 * <li>proposes how to consolidate several pallets ({@link #consolidate}): which boxes to move
 *     from which label to which, and
 * <li>works out what a pallet can carry when another pallet is set on it
 *     ({@link #stackCapacity}).
 * </ul>
 *
 * <p>A proposal changes nothing. Pallet contents change only when the user confirms that the
 * transfers were physically done ({@link #aConsolidationConfirm}), and that step re-counts
 * every box before and after.
 *
 * <p>These are heuristics. Nothing here is called optimal, and nothing models stretch wrap,
 * straps or corner boards.
 */
public final class Palletize {
    private Palletize() {
    }

    /** cm: boxes whose tops are this close to the highest point carry a pallet set on top */
    public static final double TOP_TOL = 2.5;
    /** the engine's planning assumption for moving one box by hand (not a measurement) */
    public static final double SECONDS_PER_BOX = 35.0;
    /** widest unsupported strip under an upper pallet that rests on spread boxes */
    public static final double MAX_BEARER_GAP_CM = 25.0;
    /** and the least share of the deck those boxes cover */
    public static final double MIN_BEARER_COVERAGE = 0.45;

    /**
     * How a result loads into the selected truck: {@code fit(project, chosen, results)} gives the
     * figures for the project's pallets when the chosen ones are replaced by {@code results}
     * ({@code null}: as they are). May refuse with a {@link Planner.PlanError}.
     */
    @FunctionalInterface
    public interface TrailerFit {
        Map<String, Object> fit(Map<String, Object> project, List<Map<String, Object>> chosen,
                List<Map<String, Object>> results);
    }

    /** The stacking checks: which of the pallets may stand on which, and why the others may not. */
    @FunctionalInterface
    public interface StackPairs {
        Stacking pairs(Map<String, Object> project, List<Map<String, Object>> pallets);
    }

    /**
     * @param pairs   {@code {lower, upper, status, reasons}} for every stack of two
     * @param blocked {@code {label, reason}} for pallets that found no partner
     */
    public record Stacking(List<Map<String, Object>> pairs, List<Map<String, Object>> blocked) {
    }

    /** Pallets built from boxes, and what fits on no pallet at all (with the reason). */
    public record Arranged(List<Map<String, Object>> pallets, List<Map<String, Object>> left) {
    }

    /** What a pallet may carry on top (kg, or null when that cannot be said) and why. */
    public record Capacity(Double kg, String why) {
    }

    /** Freight that may share a pallet: the same destination and order, as far as the settings ask for it. */
    public record Group(String destination, String order) implements Comparable<Group> {
        @Override
        public int compareTo(Group o) {
            int c = Json.compareCodePoints(destination, o.destination);
            return c != 0 ? c : Json.compareCodePoints(order, o.order);
        }
    }

    /** The engine's pallet builder, as this class calls it. */
    @FunctionalInterface
    interface Builder {
        Pallets.Build build(Pallets.Packaging p, List<ItemType> items, boolean mixed, PackOptions options, double timeLimit);
    }

    /** Who builds the pallets; tests put a builder with other time limits here. */
    static Builder builder = Pallets::build;
    /** The clock for run times and deadlines; tests put a fixed one here. */
    static DoubleSupplier perf = Py::perfCounter;
    /** Where the ten hexadecimal digits of a new plan's id come from; tests put a counter here. */
    static Supplier<String> ids = Palletize::randomHex;

    static String randomHex() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 10);
    }

    // ------------------------------------------------------------------------ small helpers
    private static double d(Object v) {
        return ((Number) v).doubleValue();
    }

    private static double num(Map<String, Object> m, String key) {
        return ((Number) m.get(key)).doubleValue();
    }

    private static long whole(Object v) {
        if (v instanceof java.math.BigInteger big) {
            return big.bitLength() < 64 ? big.longValue() : big.signum() < 0 ? Long.MIN_VALUE : Long.MAX_VALUE;
        }
        return ((Number) v).longValue();
    }

    /** The larger of two, the first when neither is larger. */
    private static double larger(double a, double b) {
        return b > a ? b : a;
    }

    /** The smaller of two, the first when neither is smaller. */
    private static double smaller(double a, double b) {
        return b < a ? b : a;
    }

    /** A quotient; dividing by nothing is a fault, not a figure. */
    private static double div(double a, double b) {
        if (b == 0.0) {
            throw new ArithmeticException("float division by zero");
        }
        return a / b;
    }

    private static int cmp(double a, double b) {
        return a < b ? -1 : a > b ? 1 : 0;
    }

    private static double overhangOf(Map<String, Object> base) {
        Object o = base.get("overhang_cm");
        return larger(Py.truthy(o) ? d(o) : 0.0, 0.0);
    }

    private static double top(Map<String, Object> b) {
        return num(b, "z") + num(b, "h");
    }

    private static double highest(List<Map<String, Object>> boxes) {
        double best = top(boxes.get(0));
        for (Map<String, Object> b : boxes) {
            best = larger(best, top(b));
        }
        return best;
    }

    private static String nameOf(Map<String, Object> line, String otherwise) {
        return Py.truthy(line.get("sku")) ? Values.str(line.get("sku")) : otherwise;
    }

    /** The boxes on a pallet, by freight record, in the order of the record. */
    private static Map<String, Object> contentsOf(Map<String, Object> pallet) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map<String, Object> c : Py.maps(pallet.get("contents"))) {
            out.put((String) c.get("line_id"), c.get("count"));
        }
        return out;
    }

    private static List<Map<String, Object>> boxesOf(Object v) {
        return Py.maps(v);
    }

    private static List<String> sortedTexts(Set<String> values) {
        List<String> out = new ArrayList<>(values);
        out.sort(Json::compareCodePoints);
        return out;
    }

    private static String listed(List<String> names) {
        return String.join(", ", names.subList(0, Math.min(6, names.size()))) + (names.size() > 6 ? " and others" : "");
    }

    /** What a request gives as a list: a list as it is, text as its characters, a map as its keys. */
    private static List<Object> each(Object v) {
        if (!Py.truthy(v)) {
            return List.of();
        }
        if (v instanceof List<?> l) {
            return new ArrayList<>(l);
        }
        if (v instanceof CharSequence s) {
            List<Object> out = new ArrayList<>();
            s.toString().codePoints().forEach(c -> out.add(new String(Character.toChars(c))));
            return out;
        }
        if (v instanceof Map<?, ?> m) {
            return new ArrayList<>(m.keySet());
        }
        throw new IllegalStateException("A list was expected, not " + Values.repr(v) + ".");
    }

    /** The members of a list a stored plan must have: there is no going on without it. */
    private static List<Object> members(Object v) {
        if (v instanceof List<?> || v instanceof CharSequence || v instanceof Map<?, ?>) {
            return each(v);
        }
        throw new IllegalStateException("A list was expected, not " + Values.repr(v) + ".");
    }

    private static <T> T firstMin(List<T> rows, Comparator<T> order) {
        T best = rows.get(0);
        for (T r : rows) {
            if (order.compare(r, best) < 0) {
                best = r;
            }
        }
        return best;
    }

    /** The largest of the values, the first of equals; whole numbers and floats compare by value. */
    private static Object firstMax(List<Object> values) {
        Object best = values.get(0);
        for (Object v : values) {
            if (Values.gt(v, best)) {
                best = v;
            }
        }
        return best;
    }

    // --------------------------------------------------------------- to the engine and back
    public static Pallets.Packaging packaging(Map<String, Object> base) {
        return packaging(base, null, "Pallet");
    }

    public static Pallets.Packaging packaging(Map<String, Object> base, Double maxHeight) {
        return packaging(base, maxHeight, "Pallet");
    }

    public static Pallets.Packaging packaging(Map<String, Object> base, Double maxHeight, String name) {
        double tare = Py.truthy(base.get("tare_kg")) ? num(base, "tare_kg") : 0.0;
        Object gross = base.get("max_gross_kg");
        double limit = num(base, "max_height_cm");
        double top = Py.truthy(maxHeight) ? smaller(limit, maxHeight) : limit;
        double deck = num(base, "deck_height_cm");
        Object overhang = base.get("overhang_cm");
        return new Pallets.Packaging(name, "pallet", num(base, "length_cm"), num(base, "width_cm"), deck, null, tare,
                larger(top, deck + 1.0), Py.truthy(gross) && d(gross) > tare ? (Double) d(gross) : null,
                Py.truthy(overhang) ? d(overhang) : 0.0, "auto");
    }

    /** The project's loading rules, plus the pairs of product categories that may not share a pallet. */
    public static PackOptions engineOptions(Map<String, Object> project) {
        List<Segregation> rules = new ArrayList<>();
        for (Map<String, Object> r : Py.maps(Py.map(project.get("pallet_settings")).get("separation_rules"))) {
            rules.add(new Segregation((String) r.get("a"), (String) r.get("b"), "trailer", 0.0));
        }
        return Planner.packOptions(Py.map(project.get("settings"))).withSegregation(rules).withKeepGroups(false);
    }

    private record Items(List<ItemType> items, List<String> ids) {
    }

    private static Items items(Map<String, Object> project, Map<String, ?> contents) {
        Map<String, Map<String, Object>> byId = Warehouse.linesById(project);
        List<ItemType> items = new ArrayList<>();
        List<String> ids = new ArrayList<>();
        for (Map.Entry<String, ?> e : contents.entrySet()) {
            Map<String, Object> line = byId.get(e.getKey());
            if (line == null || !Values.gt(e.getValue(), 0L)) {
                continue;
            }
            if (!Planner.plannable(line)) {
                throw new Warehouse.WarehouseError(nameOf(line, e.getKey()) + " has no usable dimensions, so a pallet with "
                        + "it cannot be arranged. Correct the freight record first.");
            }
            items.add(Planner.lineToItem(line, Py.map(project.get("settings")))
                    .withQuantity(Values.clampInt((Number) e.getValue())).withGroup(""));
            ids.add(e.getKey());
        }
        return new Items(items, ids);
    }

    static Map<String, Object> spaceInfo(Map<String, Object> base, double length, double width, double height) {
        double m = overhangOf(base);
        return Py.dict("length", length, "width", width, "height", height,
                "deck", Py.dict("x", m, "y", m, "length", base.get("length_cm"), "width", base.get("width_cm"),
                        "height", base.get("deck_height_cm")));
    }

    /** The widest part of [lo, hi] that none of the spans covers. */
    static double widestGap(List<double[]> spans, double lo, double hi) {
        List<double[]> sorted = new ArrayList<>(spans);
        sorted.sort((p, q) -> {
            int c = cmp(p[0], q[0]);
            return c != 0 ? c : cmp(p[1], q[1]);
        });
        double gap = 0.0;
        double at = lo;
        for (double[] s : sorted) {
            gap = larger(gap, s[0] - at);
            at = larger(at, s[1]);
        }
        return larger(gap, hi - at);
    }

    private static List<Map<String, Object>> topBoxes(List<Map<String, Object>> boxes) {
        double top = highest(boxes);
        List<Map<String, Object>> up = new ArrayList<>();
        for (Map<String, Object> b : boxes) {
            if (top(b) >= top - TOP_TOL) {
                up.add(b);
            }
        }
        return up;
    }

    /**
     * True when the highest boxes do not make a full layer but are spread like bearers: they
     * cover at least 45 % of the deck and leave no strip wider than 25 cm unsupported along or
     * across the pallet. An upper pallet then rests on them at both sides and in between.
     */
    public static boolean bearsEvenly(List<Map<String, Object>> boxes, Map<String, Object> base) {
        if (boxes.isEmpty()) {
            return false;
        }
        List<Map<String, Object>> up = topBoxes(boxes);
        double m = overhangOf(base);
        Models.Sum area = new Models.Sum();
        for (Map<String, Object> b : up) {
            area.add(num(b, "l") * num(b, "w"));
        }
        if (area.value() < MIN_BEARER_COVERAGE * num(base, "length_cm") * num(base, "width_cm")) {
            return false;
        }
        List<double[]> along = new ArrayList<>();
        List<double[]> across = new ArrayList<>();
        for (Map<String, Object> b : up) {
            along.add(new double[] {num(b, "x"), num(b, "x") + num(b, "l")});
            across.add(new double[] {num(b, "y"), num(b, "y") + num(b, "w")});
        }
        return widestGap(along, m, m + num(base, "length_cm")) <= MAX_BEARER_GAP_CM + 1e-6
                && widestGap(across, m, m + num(base, "width_cm")) <= MAX_BEARER_GAP_CM + 1e-6;
    }

    /**
     * A top layer that is not full, set out so that a pallet can stand on it: the same boxes,
     * spread evenly from one side of the layer below to the other instead of side by side.
     * Returns the boxes unchanged unless every moved box still stands fully on the layer below
     * and the result bears evenly.
     */
    public static List<Map<String, Object>> spreadTop(List<Map<String, Object>> boxes, Map<String, Object> base,
            double coverageNeeded) {
        if (boxes.size() < 3 || topCoverage(boxes, base) >= coverageNeeded || bearsEvenly(boxes, base)) {
            return boxes;
        }
        List<Map<String, Object>> up = topBoxes(boxes);
        double z = num(up.get(0), "z");
        List<Map<String, Object>> below = new ArrayList<>();
        for (Map<String, Object> b : boxes) {
            if (Math.abs(top(b) - z) <= 0.01) {
                below.add(b);
            }
        }
        boolean uneven = false;
        Set<List<Double>> sizes = new HashSet<>();
        for (Map<String, Object> b : up) {
            if (Math.abs(num(b, "z") - z) > 0.01) {
                uneven = true;
            }
            sizes.add(List.of(Py.round(num(b, "l"), 2) + 0.0, Py.round(num(b, "w"), 2) + 0.0));
        }
        if (up.size() < 2 || below.isEmpty() || uneven || sizes.size() != 1) {
            return boxes;
        }
        String across = num(up.get(0), "l") >= num(up.get(0), "w") ? "y" : "x";       // spread over their short side
        String size = across.equals("y") ? "w" : "l";
        String other = across.equals("y") ? "x" : "y";
        String otherSize = across.equals("y") ? "l" : "w";
        double lo = num(below.get(0), across);
        double hi = num(below.get(0), across) + num(below.get(0), size);
        double oLo = num(below.get(0), other);
        double oHi = num(below.get(0), other) + num(below.get(0), otherSize);
        for (Map<String, Object> b : below) {
            lo = smaller(lo, num(b, across));
            hi = larger(hi, num(b, across) + num(b, size));
            oLo = smaller(oLo, num(b, other));
            oHi = larger(oHi, num(b, other) + num(b, otherSize));
        }
        double width = num(up.get(0), size);
        double step = (hi - lo - width) / (up.size() - 1);
        if (step < width - 0.01) {
            return boxes;
        }
        List<Map<String, Object>> ordered = new ArrayList<>(up);
        ordered.sort((p, q) -> cmp(num(p, across), num(q, across)));
        List<Map<String, Object>> moved = new ArrayList<>();
        for (int i = 0; i < ordered.size(); i++) {
            Map<String, Object> b = ordered.get(i);
            Map<String, Object> n = new LinkedHashMap<>(b);
            n.put(across, Py.round(lo + i * step, 4));
            n.put(other, Py.round(oLo + larger(0.0, (oHi - oLo - num(b, otherSize)) / 2), 4));
            Models.Sum under = new Models.Sum();
            for (Map<String, Object> o : below) {
                under.add(larger(0.0, smaller(num(n, "x") + num(n, "l"), num(o, "x") + num(o, "l"))
                        - larger(num(n, "x"), num(o, "x")))
                        * larger(0.0, smaller(num(n, "y") + num(n, "w"), num(o, "y") + num(o, "w"))
                                - larger(num(n, "y"), num(o, "y"))));
            }
            if (under.value() < 0.97 * num(n, "l") * num(n, "w")) {
                return boxes;
            }
            moved.add(n);
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> b : boxes) {
            boolean isUp = false;
            for (Map<String, Object> u : up) {
                if (b == u) {
                    isUp = true;
                    break;
                }
            }
            if (!isUp) {
                out.add(b);
            }
        }
        out.addAll(moved);
        return bearsEvenly(out, base) ? out : boxes;
    }

    /** Share of the deck area covered by boxes whose tops are level with the highest point. */
    public static double topCoverage(List<Map<String, Object>> boxes, Map<String, Object> base) {
        if (boxes.isEmpty()) {
            return 0.0;
        }
        Models.Sum area = new Models.Sum();
        for (Map<String, Object> b : topBoxes(boxes)) {
            area.add(num(b, "l") * num(b, "w"));
        }
        return Py.round(div(area.value(), num(base, "length_cm") * num(base, "width_cm")), 4);
    }

    /** Figures of an arrangement, from its coordinates. */
    public static Map<String, Object> measure(Map<String, Object> project, Map<String, Object> base,
            List<Map<String, Object>> boxes) {
        Map<String, Map<String, Object>> byId = Warehouse.linesById(project);
        double deck = num(base, "deck_height_cm");
        double area = num(base, "length_cm") * num(base, "width_cm");
        double height = boxes.isEmpty() ? deck : highest(boxes);
        Models.Sum volumeSum = new Models.Sum();
        Models.Sum knownSum = new Models.Sum();
        Models.Sum floorSum = new Models.Sum();
        long unknown = 0;
        Set<Double> levels = new HashSet<>();
        for (Map<String, Object> b : boxes) {
            volumeSum.add(num(b, "l") * num(b, "w") * num(b, "h"));
        }
        for (Map<String, Object> b : boxes) {
            Object w = byId.get(b.get("line_id")).get("weight_kg");
            knownSum.add(Py.truthy(w) ? d(w) : 0.0);
        }
        for (Map<String, Object> b : boxes) {
            if (byId.get(b.get("line_id")).get("weight_kg") == null) {
                unknown += 1;
            }
            if (num(b, "z") <= deck + 0.01) {
                floorSum.add(num(b, "l") * num(b, "w"));
            }
            levels.add(Py.round(num(b, "z"), 1) + 0.0);
        }
        double volume = volumeSum.value() / 1e6;
        double known = knownSum.value();
        Object tare = base.get("tare_kg");
        Double gross = unknown == 0 && tare != null ? (Double) (known + d(tare)) : null;
        double envelope = area * (height - deck) / 1e6;
        double room = area * (num(base, "max_height_cm") - deck) / 1e6;
        double floor = floorSum.value();
        Map<String, Object> cog = null;
        if (unknown == 0 && known > 0) {
            double m = overhangOf(base);
            Models.Sum sx = new Models.Sum();
            Models.Sum sy = new Models.Sum();
            Models.Sum sz = new Models.Sum();
            for (Map<String, Object> b : boxes) {
                double w = d(byId.get(b.get("line_id")).get("weight_kg"));
                sx.add(w * (num(b, "x") + num(b, "l") / 2));
                sy.add(w * (num(b, "y") + num(b, "w") / 2));
                sz.add(w * (num(b, "z") + num(b, "h") / 2));
            }
            double cx = sx.value() / known - m;
            double cy = sy.value() / known - m;
            double cz = sz.value() / known;
            cog = Py.dict("along_pct", Py.round(div(100 * cx, num(base, "length_cm")), 1),
                    "across_pct", Py.round(div(100 * cy, num(base, "width_cm")), 1), "height_cm", Py.round(cz, 1));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("boxes", (long) boxes.size());
        out.put("height_cm", Py.round(height, 3));
        out.put("product_volume_m3", Py.round(volume, 5));
        out.put("footprint_utilization", area != 0 ? Py.round(smaller(1.0, floor / area), 4) : 0.0);
        out.put("envelope_utilization", envelope > 0 ? Py.round(volume / envelope, 4) : 0.0);
        out.put("room_utilization", room > 0 ? Py.round(volume / room, 4) : 0.0);
        out.put("height_utilization", Py.round(div(height, num(base, "max_height_cm")), 4));
        out.put("layers", (long) levels.size());
        out.put("top_coverage", topCoverage(boxes, base));
        out.put("known_weight_kg", boxes.isEmpty() ? (Object) 0L : (Object) Py.round(known, 3));
        out.put("unknown_weight_boxes", unknown);
        out.put("gross_kg", gross == null ? null : (Object) Py.round(gross, 3));
        out.put("centre_of_gravity", cog);
        return out;
    }

    public static Arranged arrange(Map<String, Object> project, Map<String, Object> base, Map<String, ?> contents) {
        return arrange(project, base, contents, null, 0.5);
    }

    /**
     * Build pallets from boxes. Returns (pallets, left): each pallet is
     * {@code {"counts": {line id: boxes}, "boxes": [...], "length_cm", "width_cm", "height_cm", "space", "ok"}}
     * and {@code left} lists what fits on no pallet at all, with the reason.
     */
    public static Arranged arrange(Map<String, Object> project, Map<String, Object> base, Map<String, ?> contents,
            Double maxHeight, double timeLimit) {
        Items made = items(project, contents);
        List<ItemType> items = made.items();
        List<String> ids = made.ids();
        if (items.isEmpty()) {
            return new Arranged(new ArrayList<>(), new ArrayList<>());
        }
        PackOptions opts = engineOptions(project);
        List<Pallets.Build> runs = new ArrayList<>();
        runs.add(builder.build(packaging(base, maxHeight), items, true, opts, timeLimit));
        if (items.size() == 1) {            // one product: layer patterns (columns, interlocked layers) are often lower
            runs.add(builder.build(packaging(base, maxHeight), items, false, opts, timeLimit));
        }
        Pallets.Build best = firstMin(runs, (p, q) -> {
            double[] a = sizeOf(p);
            double[] b = sizeOf(q);
            for (int k = 0; k < 3; k++) {
                int c = cmp(a[k], b[k]);
                if (c != 0) {
                    return c;
                }
            }
            return 0;
        });
        List<Map<String, Object>> out = new ArrayList<>();
        double coverage = num(Py.map(project.get("pallet_settings")), "min_top_coverage");
        for (Pallets.Unit u : best.units) {
            List<Placement> placed = new ArrayList<>(u.placements);
            placed.sort((p, q) -> {
                int c = cmp(Py.round(p.z, 3), Py.round(q.z, 3));
                if (c == 0) {
                    c = cmp(Py.round(p.x, 3), Py.round(q.x, 3));
                }
                return c != 0 ? c : cmp(Py.round(p.y, 3), Py.round(q.y, 3));
            });
            List<Map<String, Object>> boxes = new ArrayList<>();
            for (Placement p : placed) {
                boxes.add(Py.dict("line_id", ids.get(p.line), "x", Py.round(p.x, 4), "y", Py.round(p.y, 4),
                        "z", Py.round(p.z, 4), "l", Py.round(p.l, 4), "w", Py.round(p.w, 4), "h", Py.round(p.h, 4)));
            }
            boxes = spreadTop(boxes, base, coverage);
            for (int k = 0; k < u.copies; k++) {
                Map<String, Object> counts = new LinkedHashMap<>();
                for (Map.Entry<Integer, Integer> e : u.counts.entrySet()) {
                    counts.put(ids.get(e.getKey()), (long) e.getValue());
                }
                List<Object> copies = new ArrayList<>();
                for (Map<String, Object> b : boxes) {
                    copies.add(new LinkedHashMap<>(b));
                }
                Truck t = best.truck;
                out.add(Py.dict("counts", counts, "boxes", copies, "length_cm", u.length, "width_cm", u.width,
                        "height_cm", u.height, "space", spaceInfo(base, t.length, t.width, t.height),
                        "ok", Py.truthy(u.result.validation.get("ok")), "notes", new ArrayList<Object>(u.notes)));
            }
        }
        List<Map<String, Object>> left = new ArrayList<>();
        for (Pallets.Left l : best.left) {
            left.add(Py.dict("line_id", ids.get(l.line()), "count", (long) l.count(), "reason", l.reason()));
        }
        return new Arranged(out, left);
    }

    private static double[] sizeOf(Pallets.Build b) {
        long left = 0;
        for (Pallets.Left l : b.left) {
            left += l.count();
        }
        long copies = 0;
        double height = 0;
        boolean first = true;
        for (Pallets.Unit u : b.units) {
            copies += u.copies;
            height = first ? u.height : larger(height, u.height);
            first = false;
        }
        return new double[] {left, copies, height};
    }

    private static boolean restsOn(Map<String, Object> b, Map<String, Object> o) {
        return num(o, "x") < num(b, "x") + num(b, "l") - 0.01 && num(o, "x") + num(o, "l") > num(b, "x") + 0.01
                && num(o, "y") < num(b, "y") + num(b, "w") - 0.01 && num(o, "y") + num(o, "w") > num(b, "y") + 0.01;
    }

    /**
     * A second look at an arrangement with code that shares nothing with the engine: the right
     * boxes, each once, inside the pallet's space, none overlapping, none floating in the air.
     */
    public static List<String> recheck(Map<String, Object> project, Map<String, Object> base, Map<String, Object> arrangement,
            Map<String, ?> contents) {
        List<String> problems = new ArrayList<>();
        Map<String, Map<String, Object>> byId = Warehouse.linesById(project);
        List<Map<String, Object>> boxes = boxesOf(arrangement.get("boxes"));
        Map<String, Long> have = new LinkedHashMap<>();
        Map<String, Object> space = Py.truthy(arrangement.get("space")) ? Py.map(arrangement.get("space"))
                : spaceInfo(base, num(base, "length_cm"), num(base, "width_cm"), num(base, "max_height_cm"));
        double deck = num(base, "deck_height_cm");
        for (Map<String, Object> b : boxes) {
            have.merge((String) b.get("line_id"), 1L, Long::sum);
            Map<String, Object> line = byId.get(b.get("line_id"));
            if (line == null) {
                problems.add("A box of the arrangement is not in the freight list.");
                continue;
            }
            boolean allowed = false;
            for (Checks.Size s : Checks.allowedSizes(line)) {
                if (Math.abs(num(b, "l") - s.l()) <= 0.01 && Math.abs(num(b, "w") - s.w()) <= 0.01
                        && Math.abs(num(b, "h") - s.h()) <= 0.01) {
                    allowed = true;
                    break;
                }
            }
            String name = nameOf(line, Values.str(line.get("id")));
            if (!allowed) {
                problems.add(name + " is turned in a way its handling rules do not allow.");
            }
            if (num(b, "x") < -0.01 || num(b, "y") < -0.01 || num(b, "z") < deck - 0.01
                    || num(b, "x") + num(b, "l") > num(space, "length") + 0.01
                    || num(b, "y") + num(b, "w") > num(space, "width") + 0.01
                    || num(b, "z") + num(b, "h") > num(base, "max_height_cm") + 0.01) {
                problems.add(name + " reaches outside the pallet's permitted space.");
            }
        }
        Map<String, Long> wanted = new LinkedHashMap<>();
        boolean same = true;
        for (Map.Entry<String, ?> e : contents.entrySet()) {
            if (Values.gt(e.getValue(), 0L)) {
                wanted.put(e.getKey(), 0L);
                if (!have.containsKey(e.getKey()) || !Values.eq(have.get(e.getKey()), e.getValue())) {
                    same = false;
                }
            }
        }
        if (!same || wanted.size() != have.size()) {
            problems.add("The arrangement does not hold exactly the boxes of the pallet.");
        }
        List<double[]> cubes = new ArrayList<>();
        for (Map<String, Object> b : boxes) {
            cubes.add(new double[] {num(b, "x"), num(b, "y"), num(b, "z"), num(b, "x") + num(b, "l"),
                num(b, "y") + num(b, "w"), num(b, "z") + num(b, "h")});
        }
        if (!Checks.overlaps(cubes).isEmpty()) {
            problems.add("Two boxes of the arrangement overlap.");
        }
        for (Map<String, Object> b : boxes) {
            if (num(b, "z") > deck + 0.01) {
                boolean held = false;
                for (Map<String, Object> o : boxes) {
                    if (o != b && Math.abs(top(o) - num(b, "z")) <= 0.01 && restsOn(b, o)) {
                        held = true;
                        break;
                    }
                }
                if (!held) {
                    problems.add("A box of the arrangement rests on nothing.");
                    break;
                }
            }
        }
        Object gross = measure(project, base, boxes).get("gross_kg");
        if (gross != null && Py.truthy(base.get("max_gross_kg")) && d(gross) > num(base, "max_gross_kg") + 1e-6) {
            problems.add("The pallet is heavier than its maximum gross weight.");
        }
        return new ArrayList<>(new LinkedHashSet<>(problems));
    }

    /** What was checked, and what could not be. */
    public static Map<String, Object> validation(Map<String, Object> project, Map<String, Object> base,
            Map<String, Object> arrangement, Map<String, ?> contents) {
        Map<String, Map<String, Object>> byId = Warehouse.linesById(project);
        List<String> problems = recheck(project, base, arrangement, contents);
        if (arrangement.containsKey("ok") && !Py.truthy(arrangement.get("ok"))) {
            problems.add(0, "The engine's checker did not accept this arrangement.");
        }
        Set<String> without = new HashSet<>();
        for (String k : contents.keySet()) {
            if (byId.get(k).get("weight_kg") == null) {
                without.add(nameOf(byId.get(k), k));
            }
        }
        List<String> noWeight = sortedTexts(without);
        Set<String> unrated = new HashSet<>();
        for (String k : carryingLines(boxesOf(arrangement.get("boxes")))) {
            Map<String, Object> line = byId.get(k);
            if (line.get("max_load_kg") == null && Py.truthy(line.get("stackable")) && !Py.truthy(line.get("fragile"))) {
                unrated.add(nameOf(line, k));
            }
        }
        List<String> noRating = sortedTexts(unrated);
        List<Object> notes = new ArrayList<>();
        if (!noWeight.isEmpty()) {
            notes.add("Weight NOT validated: no weight is known for " + listed(noWeight)
                    + ". These boxes took no part in any weight rule.");
        }
        if (base.get("tare_kg") == null) {
            notes.add("The pallet's own (tare) weight is not entered, so the gross weight is not known.");
        }
        if (!noRating.isEmpty()) {
            notes.add("Load bearing NOT verified for " + listed(noRating)
                    + ": no maximum supported weight is given, so these boxes were allowed to carry what stands on them.");
        }
        return Py.dict("ok", problems.isEmpty(), "problems", new ArrayList<Object>(problems),
                "weight_validated", noWeight.isEmpty() && base.get("tare_kg") != null,
                "load_bearing_validated", noRating.isEmpty() && noWeight.isEmpty(), "notes", notes);
    }

    static Set<String> carryingLines(List<Map<String, Object>> boxes) {
        Set<String> out = new LinkedHashSet<>();
        for (Map<String, Object> b : boxes) {
            double top = top(b);
            for (Map<String, Object> o : boxes) {
                if (Math.abs(num(o, "z") - top) <= 0.01 && restsOn(b, o)) {
                    out.add((String) b.get("line_id"));
                    break;
                }
            }
        }
        return out;
    }

    /**
     * How to build an arrangement, bottom layer first. Plain data: the interface writes the
     * sentences in the user's units.
     */
    public static List<Map<String, Object>> buildSteps(Map<String, Object> project, Map<String, Object> base,
            List<Map<String, Object>> boxes) {
        Map<String, Map<String, Object>> byId = Warehouse.linesById(project);
        double m = overhangOf(base);
        double deck = num(base, "deck_height_cm");
        TreeSet<Double> distinct = new TreeSet<>();
        for (Map<String, Object> b : boxes) {
            distinct.add(Py.round(num(b, "z"), 1) + 0.0);
        }
        List<Double> levels = new ArrayList<>(distinct);
        List<Map<String, Object>> ordered = new ArrayList<>(boxes);
        ordered.sort((p, q) -> {
            int c = cmp(Py.round(num(p, "z"), 1), Py.round(num(q, "z"), 1));
            if (c == 0) {
                c = cmp(Py.round(num(p, "x"), 2), Py.round(num(q, "x"), 2));
            }
            return c != 0 ? c : cmp(Py.round(num(p, "y"), 2), Py.round(num(q, "y"), 2));
        });
        List<Map<String, Object>> steps = new ArrayList<>();
        long n = 0;
        for (Map<String, Object> b : ordered) {
            n += 1;
            Map<String, Object> line = byId.get(b.get("line_id"));
            boolean turned = Math.abs(num(b, "l") - num(line, "length_cm")) > 0.01
                    || Math.abs(num(b, "w") - num(line, "width_cm")) > 0.01
                    || Math.abs(num(b, "h") - num(line, "height_cm")) > 0.01;
            Map<String, Object> step = new LinkedHashMap<>();
            step.put("n", n);
            step.put("line_id", line.get("id"));
            step.put("sku", line.get("sku"));
            step.put("name", line.get("name"));
            step.put("layer", (long) levels.indexOf(Py.round(num(b, "z"), 1) + 0.0) + 1);
            step.put("on_deck", num(b, "z") <= deck + 0.01);
            step.put("from_front_cm", Py.round(num(b, "x") - m, 2));
            step.put("from_left_cm", Py.round(num(b, "y") - m, 2));
            step.put("up_cm", Py.round(num(b, "z") - deck, 2));
            step.put("l", b.get("l"));
            step.put("w", b.get("w"));
            step.put("h", b.get("h"));
            step.put("turned", turned);
            step.put("upright", Math.abs(num(b, "h") - num(line, "height_cm")) <= 0.01);
            steps.add(step);
        }
        return steps;
    }

    // ---------------------------------------------------------------------------- estimates
    /**
     * Look for a lower one-pallet arrangement than {@code start} by lowering the permitted height:
     * halfway towards the height the boxes' volume alone would need while that is far off, then
     * a centimetre at a time. Returns the lowest arrangement found ({@code start} if none).
     */
    public static Map<String, Object> lowest(Map<String, Object> project, Map<String, Object> base, Map<String, ?> contents,
            Map<String, Object> start, int rounds, double timeLimit) {
        Map<String, Object> best = start;
        Map<String, Object> space = Py.truthy(start.get("space")) ? Py.map(start.get("space")) : new LinkedHashMap<>();
        double area = (Py.truthy(space.get("length")) ? num(space, "length") : num(base, "length_cm"))
                * (Py.truthy(space.get("width")) ? num(space, "width") : num(base, "width_cm"));
        Models.Sum volume = new Models.Sum();
        for (Map<String, Object> b : boxesOf(start.get("boxes"))) {
            volume.add(num(b, "l") * num(b, "w") * num(b, "h"));
        }
        double floor = num(base, "deck_height_cm") + div(volume.value(), area);
        for (int k = 0; k < rounds; k++) {
            double height = num(best, "height_cm");
            if (height - floor < 1.0) {
                break;
            }
            boolean step = height - floor > 12.0;
            double cap = step ? (floor + height) / 2 : height - 1.0;
            Arranged tried;
            try {
                tried = arrange(project, base, contents, cap, timeLimit);
            } catch (Warehouse.WarehouseError e) {
                break;
            }
            if (tried.pallets().size() == 1 && tried.left().isEmpty()
                    && num(tried.pallets().get(0), "height_cm") < height - 0.01) {
                best = tried.pallets().get(0);
            } else if (step) {
                floor = cap;                // nothing at half way: look between there and the best so far
            } else {
                break;
            }
        }
        return best;
    }

    public static long refresh(Map<String, Object> project) {
        return refresh(project, null);
    }

    /**
     * Estimate the size of every pallet whose contents changed since its last estimate.
     * Returns how many were worked out. Estimates are stored so they are computed once.
     *
     * @param labels the keys ({@link Warehouse#keyOf}) of the pallets to look at; null: all
     */
    public static long refresh(Map<String, Object> project, Set<String> labels) {
        long done = 0;
        for (Map<String, Object> p : Py.maps(project.get("pallets"))) {
            if (labels != null && !labels.contains(Warehouse.keyOf(p.get("label")))) {
                continue;
            }
            String key = Warehouse.contentsKey(project, p);
            if (Py.truthy(p.get("arrangement")) && !Py.eq(Py.map(p.get("arrangement")).get("key"), key)) {
                p.put("arrangement", null);         // the boxes are no longer the ones that were arranged
            }
            if (!Py.truthy(p.get("contents"))) {
                p.put("estimate", null);
                continue;
            }
            if (Py.truthy(p.get("estimate")) && Py.eq(Py.map(p.get("estimate")).get("key"), key)) {
                continue;
            }
            Map<String, Object> base = Warehouse.baseOf(project, p);
            Map<String, Object> contents = contentsOf(p);
            Arranged got;
            try {
                got = arrange(project, base, contents, null, 0.4);
            } catch (Warehouse.WarehouseError e) {
                p.put("estimate", null);
                continue;
            }
            done += 1;
            List<Map<String, Object>> units = got.pallets();
            if (units.size() == 1 && got.left().isEmpty()) {
                // the first arrangement found is often needlessly tall (cartons stood on end): look lower
                Map<String, Object> u = lowest(project, base, contents, units.get(0), 6, 0.3);
                p.put("estimate", Py.dict("key", key, "length_cm", u.get("length_cm"), "width_cm", u.get("width_cm"),
                        "height_cm", u.get("height_cm"), "fits", true, "pallets_needed", 1L,
                        "top_coverage", topCoverage(boxesOf(u.get("boxes")), base), "boxes", u.get("boxes"),
                        "space", u.get("space")));
            } else {
                // more than one pallet's worth by this heuristic: the outline is the tallest permitted pallet
                p.put("estimate", Py.dict("key", key, "length_cm", base.get("length_cm"), "width_cm", base.get("width_cm"),
                        "height_cm", base.get("max_height_cm"), "fits", false,
                        "pallets_needed", Math.max(2L, units.size() + (got.left().isEmpty() ? 0L : 1L)),
                        "top_coverage", null, "boxes", new ArrayList<Object>(), "space", new LinkedHashMap<String, Object>()));
            }
        }
        return done;
    }

    // ------------------------------------------------------------ single-pallet optimization
    /**
     * Propose a lower, tidier arrangement of one pallet's own boxes. Stored as the pallet's
     * {@code proposal}; the pallet itself is unchanged until the user confirms it was rebuilt.
     */
    public static String optimizePallet(Map<String, Object> project, Object label) {
        Map<String, Object> pallet = Warehouse.find(project, label);
        String name = Values.str(pallet.get("label"));
        if (!Py.truthy(pallet.get("contents"))) {
            throw new Warehouse.WarehouseError("Pallet " + name + " is empty.");
        }
        if (Py.truthy(pallet.get("loaded"))) {
            throw new Warehouse.WarehouseError("Pallet " + name + " is loaded on the trailer and cannot be rearranged.");
        }
        Map<String, Object> base = Warehouse.baseOf(project, pallet);
        Map<String, Object> contents = contentsOf(pallet);
        Map<String, Object> before = Warehouse.view(project, pallet);
        Arranged got = arrange(project, base, contents, null, 1.0);
        List<Map<String, Object>> units = got.pallets();
        if (units.size() != 1 || !got.left().isEmpty()) {
            long needed = units.size() + (got.left().isEmpty() ? 0 : 1);
            String why = got.left().isEmpty() ? "" : " Some boxes fit on no pallet of this type at all.";
            throw new Warehouse.WarehouseError("No arrangement of " + name + " was found that holds all "
                    + Values.str(before.get("boxes")) + " boxes within the pallet's limits: this heuristic needs "
                    + Math.max(needed, 2) + " pallets." + why + " Check the maximum pallet height and weight, "
                    + "or split the pallet.");
        }
        Map<String, Object> best = lowest(project, base, contents, units.get(0), 10, 0.6);
        Map<String, Object> check = validation(project, base, best, contents);
        if (!Py.truthy(check.get("ok"))) {
            throw new Warehouse.WarehouseError("The arrangement that was found did not pass the checks: "
                    + Py.list(check.get("problems")).get(0));
        }
        List<Map<String, Object>> boxes = boxesOf(best.get("boxes"));
        Map<String, Object> metrics = measure(project, base, boxes);
        Object source = before.get("dims_source");
        boolean knownBefore = "measured".equals(source) || "arrangement".equals(source) || "measured_height".equals(source);
        Object volume = before.get("product_volume_m3");
        double area = num(base, "length_cm") * num(base, "width_cm");
        Object bHeight = before.get("height_cm");
        Double bEnv = Py.truthy(bHeight) ? (Double) (area * (d(bHeight) - num(base, "deck_height_cm")) / 1e6) : null;
        Map<String, Object> proposal = new LinkedHashMap<>();
        proposal.put("key", before.get("contents_key"));
        proposal.put("boxes", best.get("boxes"));
        proposal.put("length_cm", best.get("length_cm"));
        proposal.put("width_cm", best.get("width_cm"));
        proposal.put("height_cm", best.get("height_cm"));
        proposal.put("space", best.get("space"));
        proposal.put("source", "optimize");
        proposal.put("at", Warehouse.now());
        proposal.put("metrics", metrics);
        proposal.put("steps", buildSteps(project, base, boxes));
        proposal.put("validation", check);
        proposal.put("before", Py.dict("height_cm", bHeight, "length_cm", before.get("length_cm"),
                "width_cm", before.get("width_cm"), "source", source, "gross_kg", before.get("gross_kg"),
                "product_volume_m3", volume,
                "envelope_utilization", Py.truthy(bEnv) && bEnv > 0 ? (Object) Py.round(d(volume) / bEnv, 4) : null,
                "actual_known", knownBefore));
        proposal.put("notes", best.get("notes"));
        pallet.put("proposal", proposal);
        double height = num(best, "height_cm");
        String gain;
        if (knownBefore && bHeight != null) {
            double delta = d(bHeight) - height;
            gain = delta > 0.5 ? Py.fixed(delta, 1) + " cm lower than the pallet is now"
                    : delta > -0.5 ? "no lower than the pallet is now" : Py.fixed(-delta, 1) + " cm higher than the pallet is now";
        } else {
            gain = "the present arrangement was never measured, so there is nothing to compare it with";
        }
        return "Proposed arrangement for " + name + ": " + Values.str(metrics.get("layers")) + " layers, "
                + Py.fixed(height, 1) + " cm high (" + gain + "). A heuristic result, not a proven optimum.";
    }

    public static String aOptimizePallet(Map<String, Object> project, Map<String, Object> a) {
        return optimizePallet(project, a.get("label"));
    }

    // -------------------------------------------------------------- what a pallet can carry
    private static String percent(double share) {
        return Py.fixed(share * 100.0, 0) + "%";
    }

    /**
     * How heavy a pallet set on top of this arrangement may be, from the boxes' own ratings.
     *
     * <p>The weight on top is taken to rest on the boxes whose tops are level with the highest
     * point, in proportion to their area, and to pass down through whatever each box stands on
     * in proportion to the area it stands on. Every box must then carry no more than its
     * maximum supported weight. Returns (kg, why); kg is null when a rating or weight needed
     * for the answer is missing, and 0 when the pallet may carry nothing.
     */
    public static Capacity derivedCapacity(Map<String, Object> project, Map<String, Object> base,
            List<Map<String, Object>> boxes, double coverageNeeded) {
        Map<String, Map<String, Object>> byId = Warehouse.linesById(project);
        if (boxes == null || boxes.isEmpty()) {
            return new Capacity(null, "The arrangement of the boxes is not known.");
        }
        double top = highest(boxes);
        int n = boxes.size();
        double[] area = new double[n];
        boolean[] isTop = new boolean[n];
        Models.Sum topArea = new Models.Sum();
        for (int i = 0; i < n; i++) {
            Map<String, Object> b = boxes.get(i);
            area[i] = num(b, "l") * num(b, "w");
            isTop[i] = top(b) >= top - TOP_TOL;
            if (isTop[i]) {
                topArea.add(area[i]);
            }
        }
        double aTop = topArea.value();
        double coverage = div(aTop, num(base, "length_cm") * num(base, "width_cm"));
        if (coverage < coverageNeeded - 1e-9 && !bearsEvenly(boxes, base)) {
            return new Capacity(0.0, "The top of the pallet is not level: only " + percent(coverage)
                    + " of the deck area is at full height (" + percent(coverageNeeded) + " is needed to set a pallet on it).");
        }
        // what each box stands on, and with how much of its base
        List<List<double[]>> under = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            List<double[]> row = new ArrayList<>();
            Map<String, Object> b = boxes.get(i);
            for (int j = 0; j < n; j++) {
                Map<String, Object> o = boxes.get(j);
                if (i == j || Math.abs(top(o) - num(b, "z")) > 0.01) {
                    continue;
                }
                double ox = smaller(num(b, "x") + num(b, "l"), num(o, "x") + num(o, "l")) - larger(num(b, "x"), num(o, "x"));
                double oy = smaller(num(b, "y") + num(b, "w"), num(o, "y") + num(o, "w")) - larger(num(b, "y"), num(o, "y"));
                if (ox > 0.01 && oy > 0.01) {
                    row.add(new double[] {j, ox * oy});
                }
            }
            under.add(row);
        }
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            order.add(i);
        }
        order.sort((p, q) -> cmp(-num(boxes.get(p), "z"), -num(boxes.get(q), "z")));
        double[] own = new double[n];               // kg of this pallet's boxes resting on box i
        double[] share = new double[n];             // part of the upper pallet passing through box i
        boolean unknownWeight = false;
        for (int i = 0; i < n; i++) {
            share[i] = isTop[i] ? div(area[i], aTop) : 0.0;
            if (byId.get(boxes.get(i).get("line_id")).get("weight_kg") == null) {
                unknownWeight = true;
            }
        }
        for (int i : order) {
            Object weight = byId.get(boxes.get(i).get("line_id")).get("weight_kg");
            double w = Py.truthy(weight) ? d(weight) : 0.0;
            Models.Sum totalSum = new Models.Sum();
            for (double[] u : under.get(i)) {
                totalSum.add(u[1]);
            }
            double total = totalSum.value();
            for (double[] u : under.get(i)) {
                int j = (int) u[0];
                own[j] += div((w + own[i]) * u[1], total);
                share[j] += div(share[i] * u[1], total);
            }
        }
        double limit = Double.POSITIVE_INFINITY;
        for (int i = 0; i < n; i++) {
            if (share[i] <= 1e-9) {
                continue;
            }
            Map<String, Object> line = byId.get(boxes.get(i).get("line_id"));
            String name = nameOf(line, Values.str(line.get("id")));
            if (!Py.truthy(line.get("stackable"))) {
                return new Capacity(0.0, name + " is marked not stackable and would carry the upper pallet.");
            }
            if (line.get("max_load_kg") == null) {
                if (Py.truthy(line.get("fragile"))) {
                    return new Capacity(0.0, name + " is fragile and would carry the upper pallet.");
                }
                return new Capacity(null, "No maximum supported weight is given for " + name + ".");
            }
            if (unknownWeight) {
                return new Capacity(null, "A box weight on this pallet is not known.");
            }
            limit = smaller(limit, div(num(line, "max_load_kg") - own[i], share[i]));
        }
        if (limit == Double.POSITIVE_INFINITY) {
            return new Capacity(null, "No load-bearing information.");
        }
        return new Capacity(larger(0.0, Py.round(limit, 2)), "From the boxes' maximum supported weights and the arrangement.");
    }

    public static Map<String, Object> stackCapacity(Map<String, Object> project, Map<String, Object> pallet) {
        return stackCapacity(project, pallet, null);
    }

    /**
     * May another pallet be set on this one, and how heavy?
     *
     * <p>{@code status}: "verified" (someone stated what the pallet carries, or the boxes' ratings
     * and a confirmed arrangement give it), "unverified" (information is missing, or rests on an
     * arrangement nobody confirmed), "no" (it must not carry a pallet).
     */
    public static Map<String, Object> stackCapacity(Map<String, Object> project, Map<String, Object> pallet,
            Map<String, Object> view) {
        Map<String, Object> v = Py.truthy(view) ? view : Warehouse.view(project, pallet);
        Map<String, Object> s = Py.map(project.get("pallet_settings"));
        if (Boolean.FALSE.equals(pallet.get("stackable"))) {
            return Py.dict("kg", 0.0, "status", "no", "reason", "Marked: nothing may be stacked on this pallet.");
        }
        if (Py.truthy(v.get("non_stackable"))) {
            return Py.dict("kg", 0.0, "status", "no", "reason", "It holds freight that is marked not stackable.");
        }
        if (Py.truthy(v.get("fragile"))) {
            return Py.dict("kg", 0.0, "status", "no", "reason", "It holds fragile freight with no stated supported weight.");
        }
        if (!Py.truthy(v.get("boxes"))) {
            return Py.dict("kg", 0.0, "status", "no", "reason", "The pallet is empty.");
        }
        Object entered = pallet.get("max_top_load_kg");
        if (entered != null) {
            return Py.dict("kg", entered, "status", Values.gt(entered, 0L) ? "verified" : "no",
                    "reason", "Entered for this pallet.");
        }
        Map<String, Object> base = Py.map(v.get("base"));
        Object key = v.get("contents_key");
        double coverage = num(s, "min_top_coverage");
        if (Py.truthy(pallet.get("arrangement")) && Py.eq(Py.map(pallet.get("arrangement")).get("key"), key)) {
            Capacity c = derivedCapacity(project, base, boxesOf(Py.map(pallet.get("arrangement")).get("boxes")), coverage);
            if (c.kg() == null) {
                return Py.dict("kg", null, "status", "unverified", "reason", c.why());
            }
            return Py.dict("kg", c.kg(), "status", c.kg() > 0 ? "verified" : "no", "reason", c.why());
        }
        Object boxes = null;
        if (Py.truthy(pallet.get("proposal")) && Py.eq(Py.map(pallet.get("proposal")).get("key"), key)) {
            boxes = Py.map(pallet.get("proposal")).get("boxes");
        } else if (Py.truthy(pallet.get("estimate")) && Py.eq(Py.map(pallet.get("estimate")).get("key"), key)
                && Py.truthy(Py.map(pallet.get("estimate")).get("boxes"))) {
            boxes = Py.map(pallet.get("estimate")).get("boxes");
        }
        if (Py.truthy(boxes)) {
            Capacity c = derivedCapacity(project, base, boxesOf(boxes), coverage);
            if (c.kg() != null && c.kg() <= 0) {
                return Py.dict("kg", 0.0,
                        "status", c.why().contains("fragile") || c.why().contains("not stackable") ? "no" : "unverified",
                        "reason", c.why());
            }
            return Py.dict("kg", c.kg(), "status", "unverified",
                    "reason", c.kg() == null ? c.why() : "Worked out from an arrangement nobody has confirmed: enter what "
                            + "this pallet can carry, or confirm how it is built.");
        }
        return Py.dict("kg", null, "status", "unverified",
                "reason", "No load-bearing information: enter what this pallet can carry on top.");
    }

    // ------------------------------------------------------------------------ consolidation
    /** The freight a line may share a pallet with, under the project's pallet settings. */
    public static Group groupOf(Map<String, Object> project, Map<String, Object> line) {
        Map<String, Object> s = Py.map(project.get("pallet_settings"));
        return new Group(Py.truthy(s.get("allow_mixed_destinations")) ? "" : (String) line.get("destination"),
                Py.truthy(s.get("keep_orders_separate")) ? (String) line.get("order_number") : "");
    }

    /** Why a pallet cannot take part in a consolidation, or null. */
    public static String eligible(Map<String, Object> project, Map<String, Object> pallet) {
        if (Py.eq(pallet.get("state"), "empty") || !Py.truthy(pallet.get("contents"))) {
            return "it is empty";
        }
        if (Py.truthy(pallet.get("loaded"))) {
            return "it is loaded on the trailer (record its unloading first)";
        }
        if (Py.truthy(pallet.get("exception"))) {
            return "it is marked as an exception";
        }
        boolean stacked = Py.truthy(pallet.get("stacked_on"));
        if (!stacked) {
            for (Map<String, Object> p : Py.maps(project.get("pallets"))) {
                if (Py.truthy(p.get("stacked_on"))
                        && Warehouse.keyOf(p.get("stacked_on")).equals(Warehouse.keyOf(pallet.get("label")))) {
                    stacked = true;
                    break;
                }
            }
        }
        if (stacked) {
            return "it is part of a stack of two pallets (take the stack apart first)";
        }
        String own = Warehouse.keyOf(pallet.get("label"));
        for (Map<String, Object> c : Py.maps(project.get("consolidations"))) {
            if (Py.eq(c.get("status"), "approved")) {
                for (Object label : members(c.get("labels"))) {
                    if (Warehouse.keyOf(label).equals(own)) {
                        return "it is part of a consolidation that was approved and is not finished";
                    }
                }
            }
        }
        return null;
    }

    static Map<String, Object> result(Map<String, Object> unit) {
        return Py.dict("contents", new LinkedHashMap<>(Py.map(unit.get("counts"))), "boxes", unit.get("boxes"),
                "length_cm", unit.get("length_cm"), "width_cm", unit.get("width_cm"), "height_cm", unit.get("height_cm"),
                "space", unit.get("space"), "ok", unit.get("ok"), "unchanged", false);
    }

    static Arranged pooled(Map<String, Object> project, Map<String, Object> base,
            Map<Group, Map<String, Object>> groups, Double cap, double timeLimit) {
        List<Map<String, Object>> out = new ArrayList<>();
        List<Map<String, Object>> left = new ArrayList<>();
        List<Group> keys = new ArrayList<>(groups.keySet());
        Collections.sort(keys);
        for (Group g : keys) {
            Arranged got = arrange(project, base, groups.get(g), cap, timeLimit);
            for (Map<String, Object> u : got.pallets()) {
                out.add(result(u));
            }
            left.addAll(got.left());
        }
        return new Arranged(out, left);
    }

    private static final class Standing {
        Object label;
        Map<String, Object> contents;
        Map<String, Object> unit;
        Set<Group> groups;
        boolean gone;
        double volume;
    }

    private static double volumeOf(Map<String, Map<String, Object>> byId, Map<String, Object> contents) {
        Models.Sum sum = new Models.Sum();
        for (Map.Entry<String, Object> e : contents.entrySet()) {
            Map<String, Object> line = byId.get(e.getKey());
            sum.add(num(line, "length_cm") * num(line, "width_cm") * num(line, "height_cm") * d(e.getValue()));
        }
        return sum.value();
    }

    /**
     * Empty whole pallets onto others where everything then still fits on one pallet. Boxes of
     * the receiving pallet are counted as staying where they are.
     */
    static List<Map<String, Object>> mergeWhole(Map<String, Object> project, Map<String, Object> base,
            List<Map<String, Object>> pallets, double deadline) {
        Map<String, Map<String, Object>> byId = Warehouse.linesById(project);
        double room = num(base, "length_cm") * num(base, "width_cm") * (num(base, "max_height_cm") - num(base, "deck_height_cm"));
        List<Standing> state = new ArrayList<>();
        for (Map<String, Object> p : pallets) {
            Standing s = new Standing();
            s.label = p.get("label");
            s.contents = contentsOf(p);
            s.groups = new HashSet<>();
            for (Map<String, Object> c : Py.maps(p.get("contents"))) {
                s.groups.add(groupOf(project, byId.get(c.get("line_id"))));
            }
            state.add(s);
        }
        List<Standing> donors = new ArrayList<>(state);
        for (Standing s : state) {
            s.volume = volumeOf(byId, s.contents);
        }
        donors.sort((p, q) -> cmp(p.volume, q.volume));
        for (Standing donor : donors) {
            if (perf.getAsDouble() > deadline) {
                break;
            }
            if (donor.groups.size() != 1 || donor.unit != null) {
                continue;
            }
            List<Standing> receivers = new ArrayList<>(state);
            for (Standing s : state) {
                s.volume = volumeOf(byId, s.contents);
            }
            receivers.sort((p, q) -> cmp(-p.volume, -q.volume));
            for (Standing recv : receivers) {
                if (recv == donor || recv.gone || !recv.groups.equals(donor.groups)) {
                    continue;
                }
                Map<String, Object> combined = new LinkedHashMap<>(recv.contents);
                for (Map.Entry<String, Object> e : donor.contents.entrySet()) {
                    combined.put(e.getKey(), whole(combined.getOrDefault(e.getKey(), 0L)) + whole(e.getValue()));
                }
                if (volumeOf(byId, combined) > room * 0.98) {
                    continue;
                }
                Arranged got = arrange(project, base, combined, null, 0.4);
                if (got.pallets().size() == 1 && got.left().isEmpty() && Py.truthy(got.pallets().get(0).get("ok"))) {
                    recv.contents = combined;
                    recv.unit = got.pallets().get(0);
                    donor.gone = true;
                    break;
                }
            }
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Standing s : state) {
            if (s.gone) {
                continue;
            }
            if (s.unit != null) {
                Map<String, Object> r = result(s.unit);
                r.put("label", s.label);
                out.add(r);
            } else {
                out.add(Py.dict("contents", s.contents, "label", s.label, "unchanged", true, "boxes", new ArrayList<Object>(),
                        "ok", true));
            }
        }
        return out;
    }

    private static Map<String, Map<String, Object>> contentsByLabel(List<Map<String, Object>> pallets) {
        Map<String, Map<String, Object>> before = new LinkedHashMap<>();
        for (Map<String, Object> p : pallets) {
            before.put((String) p.get("label"), contentsOf(p));
        }
        return before;
    }

    private static long held(Map<String, Object> contents, String lineId) {
        Object n = contents == null ? null : contents.get(lineId);
        return n == null ? 0L : whole(n);
    }

    /**
     * Give each resulting pallet the label of the original pallet it shares most boxes with,
     * so that as few boxes as possible change pallets; the rest get new labels.
     */
    static void labelResults(Map<String, Object> project, List<Map<String, Object>> pallets,
            List<Map<String, Object>> results) {
        Map<String, Map<String, Object>> before = contentsByLabel(pallets);
        Set<String> free = new LinkedHashSet<>(before.keySet());
        List<Map<String, Object>> todo = new ArrayList<>();
        for (Map<String, Object> r : results) {
            if (!Py.truthy(r.get("label"))) {
                todo.add(r);
            }
        }
        for (Map<String, Object> r : results) {
            free.remove(r.get("label"));
        }
        record Scored(long score, String label, int i) {
        }
        List<Scored> scored = new ArrayList<>();
        for (int i = 0; i < todo.size(); i++) {
            for (String label : free) {
                long score = 0;
                for (Map.Entry<String, Object> e : Py.map(todo.get(i).get("contents")).entrySet()) {
                    score += Math.min(whole(e.getValue()), held(before.get(label), e.getKey()));
                }
                scored.add(new Scored(score, label, i));
            }
        }
        scored.sort((p, q) -> {
            int c = Long.compare(q.score(), p.score());
            if (c == 0) {
                c = Json.compareCodePoints(p.label(), q.label());
            }
            return c != 0 ? c : Integer.compare(p.i(), q.i());
        });
        Set<Integer> done = new HashSet<>();
        for (Scored s : scored) {
            if (s.score() <= 0 || done.contains(s.i()) || !free.contains(s.label())) {
                continue;
            }
            todo.get(s.i()).put("label", s.label());
            done.add(s.i());
            free.remove(s.label());
        }
        Set<String> taken = new HashSet<>();
        for (Map<String, Object> p : Py.maps(project.get("pallets"))) {
            taken.add(Warehouse.keyOf(p.get("label")));
        }
        long n = 1;
        for (Map<String, Object> r : todo) {
            if (Py.truthy(r.get("label"))) {
                continue;
            }
            while (taken.contains(Warehouse.keyOf(newLabel(n)))) {
                n += 1;
            }
            r.put("label", newLabel(n));
            r.put("new", true);
            taken.add(Warehouse.keyOf(r.get("label")));
        }
    }

    private static String newLabel(long n) {
        return "CON-" + String.format(Locale.ROOT, "%03d", n);
    }

    /**
     * The box moves that turn the original pallets into the resulting ones. Boxes of a line
     * that are on a pallet before and after stay; the rest go from the pallets that have too
     * many to the pallets that have too few.
     */
    static List<Map<String, Object>> transfers(Map<String, Object> project, List<Map<String, Object>> pallets,
            List<Map<String, Object>> results) {
        Map<String, Map<String, Object>> byId = Warehouse.linesById(project);
        Map<String, Map<String, Object>> before = contentsByLabel(pallets);
        Map<String, Map<String, Object>> after = new LinkedHashMap<>();
        for (Map<String, Object> r : results) {
            after.put((String) r.get("label"), Py.map(r.get("contents")));
        }
        Set<String> lineIds = new HashSet<>();
        before.values().forEach(c -> lineIds.addAll(c.keySet()));
        after.values().forEach(c -> lineIds.addAll(c.keySet()));
        List<Map<String, Object>> out = new ArrayList<>();
        for (String lineId : sortedTexts(lineIds)) {
            List<Object[]> give = new ArrayList<>();
            List<Object[]> take = new ArrayList<>();
            for (Map.Entry<String, Map<String, Object>> e : before.entrySet()) {
                long n = held(e.getValue(), lineId) - held(after.get(e.getKey()), lineId);
                if (n > 0) {
                    give.add(new Object[] {e.getKey(), n});
                }
            }
            for (Map.Entry<String, Map<String, Object>> e : after.entrySet()) {
                long n = held(e.getValue(), lineId) - held(before.get(e.getKey()), lineId);
                if (n > 0) {
                    take.add(new Object[] {e.getKey(), n});
                }
            }
            Map<String, Object> line = byId.get(lineId);
            if (line == null) {
                throw new IllegalStateException("No freight record " + lineId + ".");
            }
            for (Object[] t : take) {
                for (Object[] g : give) {
                    if ((long) t[1] <= 0) {
                        break;
                    }
                    long n = Math.min((long) t[1], (long) g[1]);
                    if (n > 0) {
                        out.add(Py.dict("line_id", lineId, "sku", line.get("sku"), "name", line.get("name"), "from", g[0],
                                "to", t[0], "count", n, "done", false));
                        t[1] = (long) t[1] - n;
                        g[1] = (long) g[1] - n;
                    }
                }
            }
        }
        out.sort((p, q) -> {
            int c = Json.compareCodePoints((String) p.get("from"), (String) q.get("from"));
            if (c == 0) {
                c = Json.compareCodePoints((String) p.get("to"), (String) q.get("to"));
            }
            return c != 0 ? c : Json.compareCodePoints((String) p.get("sku"), (String) q.get("sku"));
        });
        return out;
    }

    static boolean conserved(List<Map<String, Object>> pallets, List<Map<String, Object>> results) {
        Map<String, Long> a = new HashMap<>();
        Map<String, Long> b = new HashMap<>();
        for (Map<String, Object> p : pallets) {
            for (Map<String, Object> c : Py.maps(p.get("contents"))) {
                a.merge((String) c.get("line_id"), whole(c.get("count")), Long::sum);
            }
        }
        for (Map<String, Object> r : results) {
            for (Map.Entry<String, Object> e : Py.map(r.get("contents")).entrySet()) {
                b.merge(e.getKey(), whole(e.getValue()), Long::sum);
            }
        }
        b.values().removeIf(v -> v == 0);
        return a.equals(b);
    }

    private static List<Object> contentRows(Map<String, Map<String, Object>> byId, Map<String, Object> contents) {
        List<Map.Entry<String, Object>> entries = new ArrayList<>(contents.entrySet());
        entries.sort((p, q) -> Json.compareCodePoints((String) byId.get(p.getKey()).get("sku"),
                (String) byId.get(q.getKey()).get("sku")));
        List<Object> out = new ArrayList<>();
        for (Map.Entry<String, Object> e : entries) {
            Map<String, Object> line = byId.get(e.getKey());
            out.add(Py.dict("line_id", e.getKey(), "count", e.getValue(), "sku", line.get("sku"), "name", line.get("name")));
        }
        return out;
    }

    private static Map<String, Object> beforeOf(List<Map<String, Object>> chosen, Map<String, Map<String, Object>> views) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map<String, Object> p : chosen) {
            Map<String, Object> v = views.get(p.get("label"));
            out.put((String) p.get("label"), Py.dict("contents", contentsOf(p), "height_cm", v.get("height_cm"),
                    "gross_kg", v.get("gross_kg"), "dims_source", v.get("dims_source"), "boxes", v.get("boxes"),
                    "packing_status", p.get("packing_status")));
        }
        return out;
    }

    private static boolean actualSize(Object source) {
        return "measured".equals(source) || "arrangement".equals(source) || "measured_height".equals(source);
    }

    private static List<Object> labelsOf(List<Map<String, Object>> chosen) {
        List<Object> out = new ArrayList<>();
        for (Map<String, Object> p : chosen) {
            out.add(p.get("label"));
        }
        return out;
    }

    private static Map<String, Object> notRebuilt() {
        return Py.dict("ok", true, "problems", new ArrayList<Object>(),
                "notes", Py.listOf("Not rebuilt: this pallet stays as it is."));
    }

    /**
     * Consolidation without touching a box: whole pallets set on top of each other and banded
     * together. {@code stackPairs(project, pallets)} gives (pairs, why not) from the stacking checks.
     */
    private static Map<String, Object> stackPlan(Map<String, Object> project, List<Map<String, Object>> chosen,
            StackPairs stackPairs, TrailerFit trailerFit, double t0) {
        if (stackPairs == null) {
            throw new Warehouse.WarehouseError("Stacking whole pallets is not available here.");
        }
        refresh(project);
        Map<String, Map<String, Object>> byId = Warehouse.linesById(project);
        Map<String, Map<String, Object>> views = new LinkedHashMap<>();
        for (Map<String, Object> p : chosen) {
            views.put((String) p.get("label"), Warehouse.view(project, p));
        }
        Stacking found = stackPairs.pairs(project, chosen);
        List<Map<String, Object>> pairs = found.pairs();
        List<Map<String, Object>> blocked = found.blocked();
        Map<String, Object> role = new LinkedHashMap<>();
        for (Map<String, Object> x : pairs) {
            role.put((String) x.get("lower"), Py.dict("role", "lower", "with", x.get("upper"), "status", x.get("status")));
            role.put((String) x.get("upper"), Py.dict("role", "upper", "with", x.get("lower"), "status", x.get("status")));
        }
        List<Object> rows = new ArrayList<>();
        for (Map<String, Object> p : chosen) {
            Map<String, Object> v = views.get(p.get("label"));
            Map<String, Object> contents = contentsOf(p);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("label", p.get("label"));
            row.put("new", false);
            row.put("unchanged", true);
            row.put("contents", contentRows(byId, contents));
            row.put("boxes_total", v.get("boxes"));
            row.put("sources", Py.dict(p.get("label"), v.get("boxes")));
            row.put("length_cm", v.get("length_cm"));
            row.put("width_cm", v.get("width_cm"));
            row.put("height_cm", v.get("height_cm"));
            row.put("gross_kg", v.get("gross_kg"));
            row.put("dims_source", v.get("dims_source"));
            row.put("arrangement", null);
            row.put("metrics", null);
            row.put("validation", notRebuilt());
            row.put("restrictions", restrictions(project, contents));
            row.put("stack", role.get(p.get("label")));
            rows.add(row);
        }
        List<Map<String, Object>> moves = new ArrayList<>();
        for (Map<String, Object> x : pairs) {
            Map<String, Object> lower = views.get(x.get("lower"));
            Map<String, Object> upper = views.get(x.get("upper"));
            Map<String, Object> move = new LinkedHashMap<>();
            move.put("kind", "stack");
            move.put("line_id", "");
            move.put("sku", "");
            move.put("name", "");
            move.put("from", x.get("upper"));
            move.put("to", x.get("lower"));
            move.put("count", upper.get("boxes"));
            move.put("done", false);
            move.put("status", x.get("status"));
            move.put("reasons", x.get("reasons"));
            move.put("height_cm", Values.round(Values.add(Objects.requireNonNull(lower.get("height_cm")),
                    Objects.requireNonNull(upper.get("height_cm"))), 2));
            move.put("gross_kg", lower.get("gross_kg") == null || upper.get("gross_kg") == null ? null
                    : Values.round(Values.add(lower.get("gross_kg"), upper.get("gross_kg")), 2));
            moves.add(move);
        }
        long n = chosen.size();
        long k = pairs.size();
        Map<String, Object> fitBefore = null;
        Map<String, Object> fitAfter = null;
        if (trailerFit != null) {
            fitBefore = trailerFit.fit(project, chosen, null);
            Map<String, Object> after = Py.copyMap(project);
            for (Map<String, Object> x : pairs) {
                Warehouse.find(after, x.get("upper")).put("stacked_on", x.get("lower"));
            }
            fitAfter = trailerFit.fit(after, chosen, null);
        }
        List<Object> heights = new ArrayList<>();
        List<Object> gross = new ArrayList<>();
        boolean grossKnown = true;
        boolean estimated = false;
        List<Object> boxCounts = new ArrayList<>();
        for (Map<String, Object> v : views.values()) {
            if (v.get("height_cm") != null) {
                heights.add(v.get("height_cm"));
            }
            gross.add(v.get("gross_kg"));
            grossKnown &= v.get("gross_kg") != null;
            estimated |= !actualSize(v.get("dims_source"));
            boxCounts.add(v.get("boxes"));
        }
        Object total = grossKnown ? Values.round(Values.sum(gross), 2) : null;
        long unverified = 0;
        for (Map<String, Object> x : pairs) {
            if (!Py.eq(x.get("status"), "verified")) {
                unverified += 1;
            }
        }
        List<Object> notes = new ArrayList<>();
        if (estimated) {
            notes.add("Heights of the pallets are estimates where nobody measured them.");
        }
        List<Object> left = new ArrayList<>();
        for (Map<String, Object> p : chosen) {
            if (!role.containsKey(p.get("label"))) {
                left.add(p.get("label"));
            }
        }
        if (!left.isEmpty()) {
            Object why = null;
            for (Map<String, Object> b : blocked) {
                if (left.contains(b.get("label"))) {
                    why = b.get("reason");
                    break;
                }
            }
            notes.add(left.size() + " pallet" + (left.size() != 1 ? "s stay" : " stays") + " on the floor by "
                    + (left.size() != 1 ? "themselves" : "itself") + ": no partner passed the stacking checks"
                    + (Py.truthy(why) ? " (" + Values.str(why) + ")" : "") + ".");
        }
        if (pairs.isEmpty()) {
            notes.add("No change is proposed: no two of these pallets may be stacked. Enter the pallet's own weight "
                    + "and what a pallet can carry on top, or use another strategy.");
        }
        List<Object> vnotes = Py.listOf("Stack only on a level top, with the upper pallet fully supported, and band the two "
                + "pallets together before they are moved.");
        if (unverified != 0) {
            vnotes.add(unverified + " stack" + (unverified != 1 ? "s are" : " is") + " UNVERIFIED: a weight or a load-bearing "
                    + "figure is missing. Not a validated stack.");
        }
        String statement = "Whole-pallet stacking: " + n + " pallets become " + (n - k) + " floor positions in " + k
                + " stack" + (k != 1 ? "s" : "") + " of two. No box is moved by hand. A heuristic pairing, not a proven maximum.";
        if (total == null) {
            statement += " Weights are NOT validated: see the notes.";
            vnotes.add("Weight NOT validated: the gross weight of at least one of these pallets is not known.");
        }
        Object tallestAfter = null;
        if (!heights.isEmpty()) {
            List<Object> all = new ArrayList<>();
            for (Map<String, Object> m : moves) {
                all.add(m.get("height_cm"));
            }
            all.addAll(heights);
            tallestAfter = firstMax(all);
        }
        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("original_pallets", n);
        metrics.put("proposed_pallets", n);
        metrics.put("eliminated", 0L);
        metrics.put("reduction_pct", 0.0);
        metrics.put("stacks", k);
        metrics.put("floor_positions_before", n);
        metrics.put("floor_positions_after", n - k);
        metrics.put("boxes_total", Values.sum(boxCounts));
        metrics.put("boxes_to_transfer", 0L);
        metrics.put("transfer_steps", k);
        metrics.put("pallets_touched", 2 * k);
        metrics.put("handling_minutes_estimate", 0.0);
        metrics.put("tallest_before_cm", heights.isEmpty() ? null : firstMax(heights));
        metrics.put("tallest_after_cm", tallestAfter);
        metrics.put("gross_before_kg", total);
        metrics.put("gross_after_kg", total);
        metrics.put("envelope_utilization_after", null);
        metrics.put("trailer_before", fitBefore);
        metrics.put("trailer_after", fitAfter);
        metrics.put("runtime_s", Py.round(perf.getAsDouble() - t0, 2));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", "con-" + ids.get());
        out.put("created_at", Warehouse.now());
        out.put("status", "proposed");
        out.put("kind", "stack");
        out.put("strategy", "stack_pallets");
        out.put("target", null);
        out.put("target_met", null);
        out.put("labels", labelsOf(chosen));
        out.put("before", beforeOf(chosen, views));
        out.put("result", rows);
        out.put("eliminated", new ArrayList<Object>());
        out.put("transfers", moves);
        out.put("metrics", metrics);
        out.put("validation", Py.dict("ok", true, "problems", new ArrayList<Object>(),
                "weight_validated", total != null && unverified == 0, "notes", vnotes));
        out.put("candidates", new ArrayList<Object>());
        out.put("notes", notes);
        out.put("statement", statement);
        return out;
    }

    private static final class Candidate {
        String name;
        List<Map<String, Object>> results;
        List<Map<String, Object>> transfers;
        long count;
        long moved;
        double envelopeUtilization;
        Map<String, Object> fit;

        Candidate(String name, List<Map<String, Object>> results, List<Map<String, Object>> transfers, long count,
                long moved, double envelopeUtilization) {
            this.name = name;
            this.results = results;
            this.transfers = transfers;
            this.count = count;
            this.moved = moved;
            this.envelopeUtilization = envelopeUtilization;
        }

        double fitFigure(String key) {
            Object v = fit == null ? null : fit.get(key);
            return Py.truthy(v) ? d(v) : 0.0;
        }
    }

    private static int byCountThenMoved(Candidate p, Candidate q) {
        int c = Long.compare(p.count, q.count);
        return c != 0 ? c : Long.compare(p.moved, q.moved);
    }

    public static Map<String, Object> consolidate(Map<String, Object> project, Map<String, Object> request) {
        return consolidate(project, request, null, null, null);
    }

    /**
     * Propose a consolidation of the chosen pallets. Returns the plan; stores nothing.
     *
     * <p>{@code request}: {@code labels} (or {@code all}: every eligible pallet, optionally of one
     * {@code destination}), {@code strategy}, {@code target} (wanted number of resulting pallets,
     * optional). {@code trailerFit(project, chosen, results)} gives figures of how a result loads
     * into the selected truck, or is null when there is no truck.
     */
    public static Map<String, Object> consolidate(Map<String, Object> project, Map<String, Object> request,
            Planner.Progress progress, TrailerFit trailerFit, StackPairs stackPairs) {
        final double t0 = perf.getAsDouble();
        Map<String, Object> s = Py.map(project.get("pallet_settings"));
        Object strategy = Py.truthy(request.get("strategy")) ? request.get("strategy") : s.get("strategy");
        String strategyLabel = null;
        for (Map<String, Object> x : Warehouse.STRATEGIES) {
            if (Py.eq(x.get("key"), strategy)) {
                strategyLabel = (String) x.get("label");
                break;
            }
        }
        if (strategyLabel == null) {
            throw new Warehouse.WarehouseError("That consolidation strategy is not known.");
        }
        List<String> refused = new ArrayList<>();
        List<Map<String, Object>> chosen = new ArrayList<>();
        if (Py.truthy(request.get("all"))) {
            Object destination = request.get("destination");
            String want = Labels.casefold(Values.strip(Py.truthy(destination) ? (String) destination : ""));
            for (Map<String, Object> p : Py.maps(project.get("pallets"))) {
                if (eligible(project, p) != null) {
                    continue;
                }
                if (!want.isEmpty() && !Labels.casefold((String) Warehouse.view(project, p).get("destination")).equals(want)) {
                    continue;
                }
                chosen.add(p);
            }
        } else {
            Set<String> keys = new LinkedHashSet<>();
            for (Object x : each(request.get("labels"))) {
                keys.add(Warehouse.keyOf(x));
            }
            for (String label : keys) {
                Map<String, Object> p = Warehouse.find(project, label);
                String why = eligible(project, p);
                if (why != null) {
                    refused.add(Values.str(p.get("label")) + ": " + why);
                } else {
                    chosen.add(p);
                }
            }
        }
        if (!refused.isEmpty()) {
            throw new Warehouse.WarehouseError("These pallets cannot be consolidated. " + String.join("; ", refused) + ".");
        }
        if (chosen.size() < 2) {
            throw new Warehouse.WarehouseError("Choose at least two pallets that hold boxes and are not loaded.");
        }
        Map<String, Object> base = Warehouse.baseOf(project, chosen.get(0));
        for (Map<String, Object> p : chosen) {
            if (!Py.eq(Warehouse.baseOf(project, p), base)) {
                throw new Warehouse.WarehouseError(
                        "The chosen pallets are of different pallet types. Consolidate pallets of one type at a time.");
            }
        }
        if ("stack_pallets".equals(strategy)) {
            return stackPlan(project, chosen, stackPairs, trailerFit, t0);
        }
        Object targetGiven = request.get("target");
        Number targetValue = null;
        if (targetGiven != null && !"".equals(targetGiven)) {
            try {
                targetValue = Values.toInt(targetGiven);
            } catch (Values.Refused e) {
                throw new Warehouse.WarehouseError("The target number of pallets must be a whole number.");
            }
            if (whole(targetValue) < 1) {
                throw new Warehouse.WarehouseError("The target number of pallets must be 1 or more.");
            }
        }
        final boolean hasTarget = targetValue != null;
        final long target = hasTarget ? whole(targetValue) : 0;

        Map<String, Map<String, Object>> byId = Warehouse.linesById(project);
        Map<Group, Map<String, Object>> groups = new LinkedHashMap<>();
        for (Map<String, Object> p : chosen) {
            for (Map<String, Object> c : Py.maps(p.get("contents"))) {
                Map<String, Object> g = groups.computeIfAbsent(groupOf(project, byId.get(c.get("line_id"))),
                        x -> new LinkedHashMap<>());
                String lineId = (String) c.get("line_id");
                g.put(lineId, held(g, lineId) + whole(c.get("count")));
            }
        }
        final long original = chosen.size();
        List<Object> notes = new ArrayList<>();
        int[] step = {0};
        java.util.function.Consumer<String> tick = text -> {
            step[0] += 1;
            if (progress != null) {
                progress.accept(Py.dict("stage", text, "fraction", smaller(0.95, step[0] / 8.0)));
            }
        };

        Map<String, List<Map<String, Object>>> cands = new LinkedHashMap<>();
        tick.accept("Arranging the boxes on as few pallets as possible");
        Arranged fullRun = pooled(project, base, groups, null, 1.0);
        List<Map<String, Object>> full = fullRun.pallets();
        if (!fullRun.left().isEmpty()) {
            Set<String> names = new HashSet<>();
            for (Map<String, Object> x : fullRun.left()) {
                names.add(nameOf(byId.get(x.get("line_id")), (String) x.get("line_id")));
            }
            List<String> sorted = sortedTexts(names);
            throw new Warehouse.WarehouseError("Some boxes (" + String.join(", ", sorted.subList(0, Math.min(5, sorted.size())))
                    + ") fit on no pallet of this type within its limits, so these pallets "
                    + "cannot be rebuilt. Check the pallet's maximum height and weight.");
        }
        cands.put("Fewest pallets", full);
        tick.accept("Trying to empty whole pallets onto others");
        cands.put("Whole pallets moved", mergeWhole(project, base, chosen, t0 + 20));
        Map<String, Object> truck = null;
        List<Map<String, Object>> trucks = Py.maps(project.get("trucks"));
        for (Map<String, Object> t : trucks) {
            if (Py.eq(t.get("id"), project.get("active_truck_id"))) {
                truck = t;
                break;
            }
        }
        if (!Py.truthy(truck)) {
            truck = trucks.isEmpty() ? null : trucks.get(0);
        }
        if (Py.truthy(truck) && Planner.truckProblems(truck).isEmpty() && !Py.eq(s.get("stack_mode"), "single")) {
            double usable = smaller(num(truck, "height_cm") - num(truck, "clearance_top_cm"),
                    Py.truthy(truck.get("door_height_cm")) ? num(truck, "door_height_cm") : num(truck, "height_cm"));
            double half = (usable - num(s, "stack_clearance_cm")) / 2;
            if (num(base, "deck_height_cm") + 10 < half && half < num(base, "max_height_cm")) {
                tick.accept("Trying shorter pallets that can be double stacked");
                Arranged shortRun = pooled(project, base, groups, half, 0.8);
                if (shortRun.left().isEmpty()) {
                    cands.put("Short pallets for double stacking", shortRun.pallets());
                }
            }
        }
        Boolean targetMet = null;
        if (hasTarget) {
            long least = full.size();
            if (target < least) {
                targetMet = false;
                notes.add("A target of " + target + " pallet" + (target != 1 ? "s" : "") + " was not reached: the fewest pallets "
                        + "found within the pallet limits is " + least + ".");
            } else {
                tick.accept("Looking for an arrangement on " + target + " pallets");
                double lo = num(base, "deck_height_cm") + 5.0;
                double hi = num(base, "max_height_cm");
                List<Map<String, Object>> found = least == target ? full : null;
                for (int round = 0; round < 9; round++) {
                    if (found != null && found.size() == target) {
                        break;
                    }
                    double mid = (lo + hi) / 2;
                    Arranged tried = pooled(project, base, groups, mid, 0.5);
                    List<Map<String, Object>> units = tried.pallets();
                    if (!tried.left().isEmpty() || units.size() > target) {
                        lo = mid;
                    } else {
                        hi = mid;
                        if (found == null || Math.abs(units.size() - target) <= Math.abs(found.size() - target)) {
                            found = units;
                        }
                    }
                }
                if (found != null) {
                    cands = new LinkedHashMap<>();
                    cands.put("On " + found.size() + " pallets", found);
                    targetMet = found.size() == target;
                    if (!targetMet) {
                        notes.add("No arrangement on exactly " + target + " pallets was found; the closest has "
                                + found.size() + ".");
                    }
                }
                if (target >= original) {
                    notes.add("The target (" + target + ") is not lower than the number of pallets chosen (" + original + ").");
                }
            }
        }

        // ---- measure every candidate
        List<Candidate> rows = new ArrayList<>();
        for (Map.Entry<String, List<Map<String, Object>>> cand : cands.entrySet()) {
            List<Map<String, Object>> results = cand.getValue();
            if (!conserved(chosen, results)) {
                continue;                       // never offered: boxes would be lost or doubled
            }
            labelResults(project, chosen, results);
            List<Map<String, Object>> moves = transfers(project, chosen, results);
            long bad = 0;
            for (Map<String, Object> r : results) {
                if (Py.truthy(r.get("unchanged"))) {
                    continue;
                }
                Map<String, Object> check = validation(project, base, r, Py.map(r.get("contents")));
                r.put("validation", check);
                r.put("metrics", measure(project, base, boxesOf(r.get("boxes"))));
                bad += Py.truthy(check.get("ok")) ? 0 : 1;
            }
            if (bad != 0) {
                continue;
            }
            long moved = 0;
            for (Map<String, Object> m : moves) {
                moved += whole(m.get("count"));
            }
            Models.Sum envSum = new Models.Sum();
            Models.Sum volSum = new Models.Sum();
            for (Map<String, Object> r : results) {
                if (!Py.truthy(r.get("unchanged"))) {
                    Map<String, Object> m = Py.map(r.get("metrics"));
                    envSum.add(num(base, "length_cm") * num(base, "width_cm") * (num(m, "height_cm") - num(base, "deck_height_cm")));
                    volSum.add(num(m, "product_volume_m3"));
                }
            }
            double env = envSum.value() / 1e6;
            double vol = volSum.value();
            rows.add(new Candidate(cand.getKey(), results, moves, results.size(), moved,
                    env > 0 ? Py.round(vol / env, 4) : 0.0));
        }
        if (rows.isEmpty()) {
            throw new Warehouse.WarehouseError("No consolidation of these pallets passed the checks.");
        }
        // leaving the pallets as they are is always a candidate, so a proposal is never worse than doing nothing
        List<Map<String, Object>> keep = new ArrayList<>();
        for (Map<String, Object> p : chosen) {
            keep.add(Py.dict("contents", contentsOf(p), "label", p.get("label"), "unchanged", true,
                    "boxes", new ArrayList<Object>(), "ok", true));
        }
        rows.add(new Candidate("No change", keep, new ArrayList<>(), original, 0, 0.0));

        boolean useFit = trailerFit != null && truck != null && ("best_trailer_fit".equals(strategy) || "balanced".equals(strategy));
        Map<String, Object> fitBefore = null;
        if (trailerFit != null && truck != null) {
            tick.accept("Loading each result into the selected truck");
            try {
                fitBefore = trailerFit.fit(project, chosen, null);
                for (Candidate row : rows) {
                    if (useFit || !row.name.equals("No change")) {
                        row.fit = row.name.equals("No change") ? fitBefore : trailerFit.fit(project, chosen, row.results);
                    }
                }
            } catch (Planner.PlanError e) {
                notes.add("The trailer fit was not evaluated: " + e.getMessage());
                useFit = false;
            }
        }

        List<Candidate> real = new ArrayList<>();
        for (Candidate r : rows) {
            if (!r.name.equals("No change")) {
                real.add(r);
            }
        }
        Candidate best;
        if ("min_pallets".equals(strategy)) {
            best = firstMin(rows, Palletize::byCountThenMoved);
        } else if ("max_utilization".equals(strategy)) {
            List<Candidate> fewer = new ArrayList<>();
            for (Candidate r : real) {
                if (r.count < original) {
                    fewer.add(r);
                }
            }
            best = firstMin(fewer.isEmpty() ? real : fewer, (p, q) -> {
                int c = cmp(-p.envelopeUtilization, -q.envelopeUtilization);
                return c != 0 ? c : byCountThenMoved(p, q);
            });
        } else if ("min_handling".equals(strategy)) {
            List<Candidate> fewer = new ArrayList<>();
            for (Candidate r : rows) {
                if (r.count < original) {
                    fewer.add(r);
                }
            }
            best = fewer.isEmpty() ? rows.get(rows.size() - 1) : firstMin(fewer, (p, q) -> {
                int c = Long.compare(p.moved, q.moved);
                return c != 0 ? c : Long.compare(p.count, q.count);
            });
        } else if ("best_trailer_fit".equals(strategy) && useFit) {
            best = firstMin(rows, (p, q) -> {
                int c = cmp(-p.fitFigure("loaded_product_m3"), -q.fitFigure("loaded_product_m3"));
                if (c == 0) {
                    c = cmp(-p.fitFigure("loaded_boxes"), -q.fitFigure("loaded_boxes"));
                }
                if (c == 0) {
                    c = cmp(p.fitFigure("load_length_cm"), q.fitFigure("load_length_cm"));
                }
                return c != 0 ? c : byCountThenMoved(p, q);
            });
        } else {
            // balanced: pallets saved count most, then how the result loads, then the handling work
            long boxes = 0;
            for (Map<String, Object> p : chosen) {
                for (Map<String, Object> c : Py.maps(p.get("contents"))) {
                    boxes += whole(c.get("count"));
                }
            }
            final long totalBoxes = boxes != 0 ? boxes : 1;
            double highestFit = rows.get(0).fitFigure("loaded_product_m3");
            long fewest = rows.get(0).count;
            for (Candidate r : rows) {
                highestFit = larger(highestFit, r.fitFigure("loaded_product_m3"));
                fewest = Math.min(fewest, r.count);
            }
            final double topFit = highestFit != 0 ? highestFit : 1.0;
            final long mostSaved = Math.max(1, original - fewest);
            final boolean withFit = useFit;
            java.util.function.ToDoubleFunction<Candidate> score = r -> {
                double saved = (double) (original - r.count) / mostSaved;
                double handling = (double) r.moved / totalBoxes;
                double fit = withFit ? r.fitFigure("loaded_product_m3") / topFit : 0.0;
                return -(0.5 * saved + (withFit ? 0.3 * fit : 0.0) - 0.2 * handling);
            };
            best = firstMin(rows, (p, q) -> {
                int c = cmp(Py.round(score.applyAsDouble(p), 6), Py.round(score.applyAsDouble(q), 6));
                return c != 0 ? c : byCountThenMoved(p, q);
            });
            if ("best_trailer_fit".equals(strategy)) {
                notes.add("No usable truck is selected, so the Balanced ranking was used instead of Best Trailer Fit.");
            }
        }
        if (hasTarget && targetMet != null) {
            List<Candidate> onTarget = new ArrayList<>();
            for (Candidate r : real) {
                if (r.count == target) {
                    onTarget.add(r);
                }
            }
            best = firstMin(onTarget.isEmpty() ? real : onTarget, (p, q) -> {
                int c = Long.compare(Math.abs(p.count - target), Math.abs(q.count - target));
                return c != 0 ? c : Long.compare(p.moved, q.moved);
            });
        }

        List<Map<String, Object>> results = best.results;
        List<Map<String, Object>> moves = best.transfers;
        Map<String, Map<String, Object>> views = new LinkedHashMap<>();
        for (Map<String, Object> p : chosen) {
            views.put((String) p.get("label"), Warehouse.view(project, p));
        }
        Set<Object> afterLabels = new HashSet<>();
        for (Map<String, Object> r : results) {
            afterLabels.add(r.get("label"));
        }
        List<Object> eliminated = new ArrayList<>();
        for (Map<String, Object> p : chosen) {
            if (!afterLabels.contains(p.get("label"))) {
                eliminated.add(p.get("label"));
            }
        }
        List<Map<String, Object>> outResults = new ArrayList<>();
        for (Map<String, Object> r : results) {
            Map<String, Object> sources = new LinkedHashMap<>();
            Map<String, Object> before = views.get(r.get("label"));
            Map<String, Object> own = new LinkedHashMap<>();
            for (Map<String, Object> p : chosen) {
                if (Py.eq(p.get("label"), r.get("label"))) {
                    own = contentsOf(p);
                    break;
                }
            }
            Map<String, Object> contents = Py.map(r.get("contents"));
            long stay = 0;
            long boxesTotal = 0;
            for (Map.Entry<String, Object> e : contents.entrySet()) {
                stay += Math.min(whole(e.getValue()), held(own, e.getKey()));
                boxesTotal += whole(e.getValue());
            }
            if (stay != 0) {
                sources.put((String) r.get("label"), stay);
            }
            for (Map<String, Object> m : moves) {
                if (Py.eq(m.get("to"), r.get("label"))) {
                    String from = (String) m.get("from");
                    sources.put(from, held(sources, from) + whole(m.get("count")));
                }
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("label", r.get("label"));
            row.put("new", Py.truthy(r.get("new")));
            row.put("unchanged", Py.truthy(r.get("unchanged")));
            row.put("contents", contentRows(byId, contents));
            row.put("boxes_total", boxesTotal);
            row.put("sources", sources);
            if (Py.truthy(r.get("unchanged"))) {
                row.put("length_cm", before.get("length_cm"));
                row.put("width_cm", before.get("width_cm"));
                row.put("height_cm", before.get("height_cm"));
                row.put("gross_kg", before.get("gross_kg"));
                row.put("dims_source", before.get("dims_source"));
                row.put("arrangement", null);
                row.put("metrics", null);
                row.put("validation", notRebuilt());
                row.put("restrictions", restrictions(project, contents));
            } else {
                row.put("length_cm", r.get("length_cm"));
                row.put("width_cm", r.get("width_cm"));
                row.put("height_cm", r.get("height_cm"));
                row.put("gross_kg", Py.map(r.get("metrics")).get("gross_kg"));
                row.put("dims_source", "proposed");
                row.put("arrangement", Py.dict("boxes", r.get("boxes"), "length_cm", r.get("length_cm"),
                        "width_cm", r.get("width_cm"), "height_cm", r.get("height_cm"), "space", r.get("space"),
                        "source", "consolidation", "steps", buildSteps(project, base, boxesOf(r.get("boxes")))));
                row.put("metrics", r.get("metrics"));
                row.put("validation", r.get("validation"));
                row.put("restrictions", restrictions(project, contents));
            }
            outResults.add(row);
        }

        long moved = 0;
        Set<Object> touched = new HashSet<>();
        for (Map<String, Object> m : moves) {
            moved += whole(m.get("count"));
            touched.add(m.get("from"));
            touched.add(m.get("to"));
        }
        List<Object> heightsBefore = new ArrayList<>();
        List<Object> grossBefore = new ArrayList<>();
        List<Object> boxCounts = new ArrayList<>();
        boolean grossBeforeKnown = true;
        boolean allKnown = true;
        boolean estimated = false;
        for (Map<String, Object> v : views.values()) {
            if (v.get("height_cm") != null) {
                heightsBefore.add(v.get("height_cm"));
            }
            grossBefore.add(v.get("gross_kg"));
            grossBeforeKnown &= v.get("gross_kg") != null;
            allKnown &= Py.eq(v.get("weight_status"), "known");
            estimated |= !actualSize(v.get("dims_source"));
            boxCounts.add(v.get("boxes"));
        }
        boolean builtValidated = true;
        List<Object> heightsAfter = new ArrayList<>();
        List<Object> grossAfter = new ArrayList<>();
        boolean grossAfterKnown = true;
        for (Map<String, Object> r : outResults) {
            if (!Py.truthy(r.get("unchanged")) && !Py.truthy(Py.map(r.get("validation")).get("weight_validated"))) {
                builtValidated = false;
            }
            if (r.get("height_cm") != null) {
                heightsAfter.add(r.get("height_cm"));
            }
            grossAfter.add(r.get("gross_kg"));
            grossAfterKnown &= r.get("gross_kg") != null;
        }
        boolean weightOk = builtValidated && allKnown;
        long proposed = outResults.size();
        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("original_pallets", original);
        metrics.put("proposed_pallets", proposed);
        metrics.put("eliminated", original - proposed);
        metrics.put("reduction_pct", Py.round(100.0 * (original - proposed) / original, 1));
        metrics.put("boxes_total", Values.sum(boxCounts));
        metrics.put("boxes_to_transfer", moved);
        metrics.put("transfer_steps", (long) moves.size());
        metrics.put("pallets_touched", (long) touched.size());
        metrics.put("handling_minutes_estimate", Py.round(moved * SECONDS_PER_BOX / 60, 1));
        metrics.put("tallest_before_cm", heightsBefore.isEmpty() ? null : firstMax(heightsBefore));
        metrics.put("tallest_after_cm", heightsAfter.isEmpty() ? null : firstMax(heightsAfter));
        metrics.put("gross_before_kg", grossBeforeKnown ? Values.round(Values.sum(grossBefore), 2) : null);
        metrics.put("gross_after_kg", grossAfterKnown ? Values.round(Values.sum(grossAfter), 2) : null);
        metrics.put("envelope_utilization_after", best.envelopeUtilization != 0 ? (Object) best.envelopeUtilization : null);
        metrics.put("trailer_before", fitBefore);
        metrics.put("trailer_after", best.fit);
        metrics.put("runtime_s", Py.round(perf.getAsDouble() - t0, 2));
        if (estimated) {
            notes.add("Heights of the original pallets are estimates where nobody measured them.");
        }
        if (moved == 0) {
            notes.add("No change is proposed: no consolidation of these pallets was better under the chosen strategy.");
        }
        List<Object> problems = new ArrayList<>();
        Set<Object> distinctNotes = new LinkedHashSet<>();
        for (Map<String, Object> r : outResults) {
            Map<String, Object> check = Py.map(r.get("validation"));
            for (Object p : Py.list(check.get("problems"))) {
                problems.add(Values.str(r.get("label")) + ": " + Values.str(p));
            }
            if (check.get("notes") != null) {
                for (Object n : Py.list(check.get("notes"))) {
                    if (!((String) n).startsWith("Not rebuilt")) {
                        distinctNotes.add(n);
                    }
                }
            }
        }
        List<Object> vnotes = new ArrayList<>(distinctNotes);
        String statement = "Best consolidation found with the " + strategyLabel + " strategy: " + original
                + " pallets become " + proposed + ". A heuristic result, not a proven minimum.";
        if (!weightOk) {
            statement += " Weights are NOT validated: see the notes.";
            boolean said = false;
            for (Object n : vnotes) {
                if (((String) n).startsWith("Weight NOT validated") || ((String) n).contains("tare")) {
                    said = true;
                    break;
                }
            }
            if (!said) {
                vnotes.add("Weight NOT validated: the gross weight of at least one of these pallets is not known.");
            }
        }
        List<Object> candidates = new ArrayList<>();
        for (Candidate r : rows) {
            candidates.add(Py.dict("name", r.name, "pallets", r.count, "boxes_to_transfer", r.moved,
                    "envelope_utilization", r.envelopeUtilization != 0 ? (Object) r.envelopeUtilization : null,
                    "fit", r.fit, "chosen", r == best));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", "con-" + ids.get());
        out.put("created_at", Warehouse.now());
        out.put("status", "proposed");
        out.put("strategy", strategy);
        out.put("target", targetValue);
        out.put("target_met", targetMet);
        out.put("labels", labelsOf(chosen));
        out.put("before", beforeOf(chosen, views));
        out.put("result", outResults);
        out.put("eliminated", eliminated);
        out.put("transfers", moves);
        out.put("metrics", metrics);
        out.put("validation", Py.dict("ok", problems.isEmpty(), "problems", problems, "weight_validated", weightOk,
                "notes", vnotes));
        out.put("candidates", candidates);
        out.put("notes", notes);
        out.put("statement", statement);
        return out;
    }

    static List<Object> restrictions(Map<String, Object> project, Map<String, Object> contents) {
        Map<String, Map<String, Object>> byId = Warehouse.linesById(project);
        boolean notStackable = false;
        boolean fragile = false;
        boolean upright = false;
        boolean noWeight = false;
        boolean noRating = false;
        for (String k : contents.keySet()) {
            Map<String, Object> x = byId.get(k);
            notStackable |= !Py.truthy(x.get("stackable"));
            fragile |= Py.truthy(x.get("fragile"));
            upright |= !Py.eq(x.get("rotation"), "any");
            noWeight |= x.get("weight_kg") == null;
            noRating |= x.get("max_load_kg") == null;
        }
        List<Object> out = new ArrayList<>();
        if (notStackable) {
            out.add("Holds freight marked not stackable: nothing on top");
        }
        if (fragile) {
            out.add("Holds fragile freight");
        }
        if (upright) {
            out.add("Holds freight that must stay upright");
        }
        if (noWeight) {
            out.add("Weight not known for some boxes");
        }
        if (noRating) {
            out.add("No supported-weight rating for some boxes: stacking on this pallet is unverified");
        }
        return out;
    }

    // ---- decisions on a stored plan
    static Map<String, Object> plan(Map<String, Object> project, Object planId) {
        for (Map<String, Object> c : Py.maps(project.get("consolidations"))) {
            if (Py.eq(c.get("id"), planId)) {
                return c;
            }
        }
        throw new Warehouse.WarehouseError("That consolidation plan is no longer in the project.");
    }

    static String unchangedSince(Map<String, Object> project, Map<String, Object> plan) {
        for (Map.Entry<String, Object> e : Py.map(plan.get("before")).entrySet()) {
            String label = e.getKey();
            Map<String, Object> p;
            try {
                p = Warehouse.find(project, label);
            } catch (Warehouse.WarehouseError x) {
                return "Pallet " + label + " no longer exists.";
            }
            if (!Py.eq(contentsOf(p), Py.map(e.getValue()).get("contents"))) {
                return "The contents of " + label + " changed after this plan was made.";
            }
            Map<String, Object> others = new LinkedHashMap<>(project);
            List<Object> rest = new ArrayList<>();
            for (Map<String, Object> c : Py.maps(project.get("consolidations"))) {
                if (c != plan) {
                    rest.add(c);
                }
            }
            others.put("consolidations", rest);
            String why = eligible(others, p);
            if (why != null) {
                return "Pallet " + label + " cannot be consolidated now: " + why + ".";
            }
        }
        return null;
    }

    public static String aConsolidationDecide(Map<String, Object> project, Map<String, Object> a) {
        Map<String, Object> plan = plan(project, a.get("id"));
        Object decision = a.get("decision");
        if (Py.eq(decision, "reject")) {
            if (Py.eq(plan.get("status"), "confirmed")) {
                throw new Warehouse.WarehouseError("This consolidation was already carried out and confirmed.");
            }
            plan.put("status", "rejected");
            for (Map<String, Object> t : Py.maps(plan.get("transfers"))) {
                t.put("done", false);
            }
            return "The consolidation plan was rejected. No pallet was changed.";
        }
        if (!Py.eq(decision, "approve") || !Py.eq(plan.get("status"), "proposed")) {
            throw new Warehouse.WarehouseError("Only a proposed consolidation can be approved.");
        }
        if (!Py.truthy(Py.map(plan.get("validation")).get("ok"))) {
            throw new Warehouse.WarehouseError("This plan did not pass the checks and cannot be approved.");
        }
        String stale = unchangedSince(project, plan);
        if (stale != null) {
            throw new Warehouse.WarehouseError(stale + " Make a new consolidation plan.");
        }
        plan.put("status", "approved");
        return "Consolidation approved. Move the boxes as listed, then confirm the transfers. Pallet records change only "
                + "after that confirmation.";
    }

    public static String aTransferDone(Map<String, Object> project, Map<String, Object> a) {
        Map<String, Object> plan = plan(project, a.get("id"));
        if (!Py.eq(plan.get("status"), "approved")) {
            throw new Warehouse.WarehouseError("Approve the consolidation before ticking off transfers.");
        }
        List<Map<String, Object>> transfers = Py.maps(plan.get("transfers"));
        boolean done = a.containsKey("done") ? Py.truthy(a.get("done")) : true;
        if (Py.truthy(a.get("all"))) {
            for (Map<String, Object> t : transfers) {
                t.put("done", done);
            }
        } else {
            Number i = Values.toInt(a.containsKey("index") ? a.get("index") : (Object) (-1L));
            if (!(Values.ge(i, 0L) && Values.lt(i, (long) transfers.size()))) {
                throw new Warehouse.WarehouseError("That transfer is not on the list.");
            }
            transfers.get(i.intValue()).put("done", done);
        }
        long ticked = 0;
        for (Map<String, Object> t : transfers) {
            if (Py.truthy(t.get("done"))) {
                ticked += 1;
            }
        }
        return ticked + " of " + transfers.size() + " transfers ticked off.";
    }

    /** The physical transfers were made: now, and only now, the pallet records change. */
    public static String aConsolidationConfirm(Map<String, Object> project, Map<String, Object> a) {
        Map<String, Object> plan = plan(project, a.get("id"));
        if (!Py.eq(plan.get("status"), "approved")) {
            throw new Warehouse.WarehouseError("Only an approved consolidation can be confirmed.");
        }
        List<Map<String, Object>> transfers = Py.maps(plan.get("transfers"));
        long open = 0;
        for (Map<String, Object> t : transfers) {
            if (!Py.truthy(t.get("done"))) {
                open += 1;
            }
        }
        if (open != 0) {
            throw new Warehouse.WarehouseError(open + " transfer" + (open != 1 ? "s are" : " is") + " not ticked off yet. "
                    + "Confirm every transfer first.");
        }
        String stale = unchangedSince(project, plan);
        if (stale != null) {
            throw new Warehouse.WarehouseError(stale + " The plan can no longer be applied: reject it and make a new one.");
        }
        Map<String, Long> countBefore = Warehouse.onPallets(project);
        List<Map<String, Object>> sources = new ArrayList<>();
        for (Object label : members(plan.get("labels"))) {
            sources.add(Warehouse.find(project, label));
        }
        boolean allPacked = true;
        Map<String, Object> destination = new LinkedHashMap<>();
        for (Map<String, Object> p : sources) {
            allPacked &= Py.eq(p.get("packing_status"), "packed");
            destination.put(Warehouse.keyOf(p.get("label")), p.get("destination"));
        }
        for (Map<String, Object> p : sources) {
            p.put("contents", new ArrayList<Object>());
        }
        List<Map<String, Object>> rows = Py.maps(plan.get("result"));
        for (Map<String, Object> r : rows) {
            Map<String, Object> p;
            try {
                p = Warehouse.find(project, r.get("label"));
            } catch (Warehouse.WarehouseError e) {
                p = Warehouse.newPallet(project, r.get("label"), Py.dict("source", "consolidated"));
            }
            List<Object> contents = new ArrayList<>();
            for (Map<String, Object> c : Py.maps(r.get("contents"))) {
                contents.add(Py.dict("line_id", c.get("line_id"), "count", c.get("count")));
            }
            p.put("contents", contents);
            p.put("state", "active");
            List<Object> origin = Py.list(p.get("origin"));
            for (Object src : members(r.get("sources"))) {
                if (!Warehouse.keyOf(src).equals(Warehouse.keyOf(p.get("label"))) && !holds(origin, src)) {
                    origin.add(src);
                }
            }
            if (!Py.truthy(r.get("unchanged"))) {
                p.put("measured", null);
                p.put("arrangement", null);
                p.put("estimate", null);
                p.put("source", Py.truthy(r.get("new")) ? "consolidated" : p.get("source"));
                Map<String, Object> proposal = new LinkedHashMap<>(Py.map(Objects.requireNonNull(r.get("arrangement"))));
                proposal.put("key", Warehouse.contentsKey(project, p));
                proposal.put("at", Warehouse.now());
                proposal.put("metrics", r.get("metrics"));
                proposal.put("validation", r.get("validation"));
                p.put("proposal", proposal);
                p.put("packing_status", allPacked ? "packed" : "in_packing");
            }
            if (!Py.truthy(p.get("destination"))) {
                Object to = "";
                for (Object src : members(r.get("sources"))) {
                    Object known = destination.get(Warehouse.keyOf(src));
                    if (Py.truthy(known)) {
                        to = known;
                        break;
                    }
                }
                p.put("destination", to);
            }
        }
        for (Object label : members(plan.get("eliminated"))) {
            Map<String, Object> p = Warehouse.find(project, label);
            p.put("state", "empty");
            p.put("contents", new ArrayList<Object>());
            p.put("packing_status", "in_packing");
            p.put("measured", null);
            p.put("arrangement", null);
            p.put("proposal", null);
            p.put("estimate", null);
        }
        if (!Warehouse.onPallets(project).equals(countBefore)) {        // every box is on a pallet exactly as often as before
            throw new Warehouse.WarehouseError("The transfers were not applied: the box count would not match.");
        }
        List<Map<String, Object>> stacks = new ArrayList<>();
        for (Map<String, Object> t : transfers) {
            if (Py.eq(t.get("kind"), "stack")) {
                stacks.add(t);
            }
        }
        for (Map<String, Object> t : stacks) {
            Warehouse.find(project, t.get("from")).put("stacked_on", Warehouse.find(project, t.get("to")).get("label"));
        }
        plan.put("status", "confirmed");
        plan.put("confirmed_at", Warehouse.now());
        int labels = members(plan.get("labels")).size();
        if (!stacks.isEmpty()) {
            Warehouse.event(project, "stacked", stacks.size() + " stack" + (stacks.size() != 1 ? "s" : "")
                    + " of two pallets confirmed as built and banded.", Py.dict("labels", plan.get("labels")));
            return "Stacks confirmed. " + stacks.size() + " pallet" + (stacks.size() != 1 ? "s stand" : " stands")
                    + " on another now; no box was moved.";
        }
        Warehouse.event(project, "consolidated", "Consolidation confirmed: " + labels + " pallets became " + rows.size() + ".",
                Py.dict("labels", plan.get("labels")));
        List<Object> eliminated = members(plan.get("eliminated"));
        List<String> names = new ArrayList<>();
        for (Object x : eliminated) {
            names.add((String) x);
        }
        String gone = String.join(", ", names);
        return "Transfers confirmed. " + rows.size() + " pallets hold the freight now"
                + (!gone.isEmpty() ? "; " + gone + " " + (eliminated.size() != 1 ? "are" : "is") + " marked empty." : ".");
    }

    private static boolean holds(List<Object> values, Object wanted) {
        for (Object v : values) {
            if (Py.eq(v, wanted)) {
                return true;
            }
        }
        return false;
    }

    public static String aConsolidationDelete(Map<String, Object> project, Map<String, Object> a) {
        Map<String, Object> plan = plan(project, a.get("id"));
        if (Py.eq(plan.get("status"), "approved")) {
            throw new Warehouse.WarehouseError("Reject the approved consolidation before removing it.");
        }
        List<Object> rest = new ArrayList<>();
        for (Map<String, Object> c : Py.maps(project.get("consolidations"))) {
            if (c != plan) {
                rest.add(c);
            }
        }
        project.put("consolidations", rest);
        return "The consolidation plan was removed from the list.";
    }

    /**
     * Simulated picking that only makes pallets this program can also build: the same
     * arrangement search as the estimates decides whether a box still fits.
     */
    public static String aSimulate(Map<String, Object> project, Map<String, Object> a) {
        Map<String, Object> base = Warehouse.baseOf(project, new LinkedHashMap<>());
        Map<Map<String, Long>, Boolean> seen = new HashMap<>();
        Warehouse.Fits fits = contents -> {
            Map<String, Long> key = new TreeMap<>(contents);
            Boolean known = seen.get(key);
            if (known == null) {
                try {
                    Arranged got = arrange(project, base, contents, null, 0.4);
                    known = got.pallets().size() == 1 && got.left().isEmpty();
                } catch (Warehouse.WarehouseError e) {
                    known = false;
                }
                seen.put(key, known);
            }
            return known;
        };
        return Warehouse.aSimulate(project, a, fits);
    }

    /** The changes this class knows, by the {@code type} of the request; given to {@link Warehouse#apply} as extra actions. */
    public static final Map<String, Warehouse.Action> ACTIONS = actions();

    private static Map<String, Warehouse.Action> actions() {
        Map<String, Warehouse.Action> m = new LinkedHashMap<>();
        m.put("simulate", Palletize::aSimulate);
        m.put("optimize_pallet", Palletize::aOptimizePallet);
        m.put("consolidation_decide", Palletize::aConsolidationDecide);
        m.put("transfer_done", Palletize::aTransferDone);
        m.put("consolidation_confirm", Palletize::aConsolidationConfirm);
        m.put("consolidation_delete", Palletize::aConsolidationDelete);
        return Collections.unmodifiableMap(m);
    }
}
