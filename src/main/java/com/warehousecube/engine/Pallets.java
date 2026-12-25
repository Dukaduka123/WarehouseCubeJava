package com.warehousecube.engine;

import com.warehousecube.util.Py;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Building handling units: cartons on a pallet, items in a crate or a carton.
 *
 * <p>A handling unit is planned with the same engine as a trailer. A pallet is a small space whose
 * floor is the pallet's deck (a raised floor in the engine's terms) and whose height is the
 * tallest the finished pallet may be; a crate or carton is a box with its inside dimensions.
 * Whatever is built is replayed by the independent checker, like every trailer plan.
 *
 * <p>Two ways to fill a unit:
 * <ul>
 * <li><b>One product per unit.</b> Layers are laid out directly: a plain grid, or two blocks
 * turned against each other. {@code column} stacks identical layers; {@code interlock} turns
 * every other layer by 180 degrees so that the seams do not line up. Interlocking is only used
 * when the checker accepts it (every carton supported well enough); otherwise the layers are
 * stacked in columns and the result says so.</li>
 * <li><b>Mixed.</b> The general packing heuristic fills one unit after another.</li>
 * </ul>
 *
 * <p>Both are heuristics. Nothing here is called optimal, and nothing models stretch wrap, straps
 * or corner boards: stability is what the checker measures (support, load limits).
 *
 * <p>Levels nest by repetition: the finished units are freight like any other, so cartons built
 * here can be put on pallets, and pallets into a trailer.
 */
public final class Pallets {
    private Pallets() {
    }

    public static final List<String> KINDS = List.of("pallet", "crate", "carton");
    public static final List<String> PATTERNS = List.of("auto", "column", "interlock");
    public static final double EPS = 1e-6;
    public static final int MAX_UNITS = 2000;

    private static final double INF = Models.INF;

    /** The room inside a crate or carton. */
    public record Inner(double length, double width, double height) {
    }

    /**
     * What freight is built on or into. Lengths in cm, weights in kg.
     *
     * <p>For a pallet {@code length} x {@code width} is the deck and {@code height} its thickness;
     * for a crate or carton they are the outside, and {@code inner} is the room inside.
     *
     * @param maxHeight pallet: of the finished unit, deck included
     * @param maxGross  of the finished unit, tare included
     * @param overhang  pallet: cm freight may reach over each edge; negative keeps it inside
     */
    public record Packaging(String name, String kind, double length, double width, double height, Inner inner,
                            double tare, Double maxHeight, Double maxGross, double overhang, String pattern) {

        public Packaging(String name, String kind, double length, double width, double height) {
            this(name, kind, length, width, height, null, 0.0, null, null, 0.0, "auto");
        }

        public Packaging withName(String v) {
            return new Packaging(v, kind, length, width, height, inner, tare, maxHeight, maxGross, overhang, pattern);
        }

        public Packaging withKind(String v) {
            return new Packaging(name, v, length, width, height, inner, tare, maxHeight, maxGross, overhang, pattern);
        }

        public Packaging withLength(double v) {
            return new Packaging(name, kind, v, width, height, inner, tare, maxHeight, maxGross, overhang, pattern);
        }

        public Packaging withWidth(double v) {
            return new Packaging(name, kind, length, v, height, inner, tare, maxHeight, maxGross, overhang, pattern);
        }

        public Packaging withHeight(double v) {
            return new Packaging(name, kind, length, width, v, inner, tare, maxHeight, maxGross, overhang, pattern);
        }

        public Packaging withInner(Inner v) {
            return new Packaging(name, kind, length, width, height, v, tare, maxHeight, maxGross, overhang, pattern);
        }

        public Packaging withTare(double v) {
            return new Packaging(name, kind, length, width, height, inner, v, maxHeight, maxGross, overhang, pattern);
        }

        public Packaging withMaxHeight(Double v) {
            return new Packaging(name, kind, length, width, height, inner, tare, v, maxGross, overhang, pattern);
        }

        public Packaging withMaxGross(Double v) {
            return new Packaging(name, kind, length, width, height, inner, tare, maxHeight, v, overhang, pattern);
        }

        public Packaging withOverhang(double v) {
            return new Packaging(name, kind, length, width, height, inner, tare, maxHeight, maxGross, v, pattern);
        }

        public Packaging withPattern(String v) {
            return new Packaging(name, kind, length, width, height, inner, tare, maxHeight, maxGross, overhang, v);
        }
    }

    /** One finished handling unit, or several identical ones ({@code copies}). */
    public static final class Unit {
        public List<Placement> placements;
        /** line -> units inside one copy */
        public Map<Integer, Integer> counts;
        public double length;
        public double width;
        public double height;
        /** gross: contents and tare */
        public double weight;
        /** column | interlock | mixed */
        public String pattern;
        public Integer layers;
        /** as the independent checker measured it */
        public PackResult result;
        public Map<String, Object> metrics;
        public List<String> notes;
        public int copies = 1;

        public Unit(List<Placement> placements, Map<Integer, Integer> counts, double length, double width,
                    double height, double weight, String pattern, Integer layers, PackResult result,
                    Map<String, Object> metrics, List<String> notes) {
            this.placements = placements;
            this.counts = counts;
            this.length = length;
            this.width = width;
            this.height = height;
            this.weight = weight;
            this.pattern = pattern;
            this.layers = layers;
            this.result = result;
            this.metrics = metrics;
            this.notes = notes;
        }
    }

    /** Units of a line that were not packed, and why. */
    public record Left(int line, int count, String reason) {
    }

    /** What was built: the space the units were planned in, the units, and what was left. */
    public static final class Build {
        public Truck truck;
        public List<Unit> units;
        public List<Left> left;

        public Build(Truck truck, List<Unit> units, List<Left> left) {
            this.truck = truck;
            this.units = units;
            this.left = left;
        }
    }

    /** The part of the space freight may occupy. */
    public record Region(double xFrom, double xTo, double yFrom, double yTo, double floor) {
    }

    /** The space freight is planned into, and the part of it freight may occupy. */
    public record Space(Truck truck, Region region) {
    }

    private static double larger(double a, double b) {
        return Analysis.larger(a, b);
    }

    private static double smaller(double a, double b) {
        return Analysis.smaller(a, b);
    }

    /** How many whole times {@code b} goes into {@code a}, rounding toward minus infinity. */
    static double wholeTimes(double a, double b) {
        if (b == 0.0) {
            throw new ArithmeticException("float floor division by zero");
        }
        double mod = a % b;
        double div = (a - mod) / b;
        if (mod != 0.0 && (b < 0) != (mod < 0)) {
            div -= 1.0;
        }
        if (div != 0.0) {
            double floor = Math.floor(div);
            if (div - floor > 0.5) {
                floor += 1.0;
            }
            return floor;
        }
        return Math.copySign(0.0, a / b);
    }

    public static void checkPackaging(Packaging p) {
        if (!KINDS.contains(p.kind())) {
            throw new IllegalArgumentException("unknown kind of packaging '" + p.kind() + "'");
        }
        if (!PATTERNS.contains(p.pattern())) {
            throw new IllegalArgumentException("unknown stacking pattern '" + p.pattern() + "'");
        }
        if (smaller(p.length(), p.width()) <= 0 || p.height() < 0 || p.tare() < 0) {
            throw new IllegalArgumentException("the size of the packaging must be positive");
        }
        if (p.maxGross() != null && p.maxGross() <= p.tare()) {
            throw new IllegalArgumentException("the maximum gross weight must be more than the tare weight");
        }
        if (p.kind().equals("pallet")) {
            if (p.maxHeight() == null || p.maxHeight() <= p.height() + EPS) {
                throw new IllegalArgumentException("a pallet needs a maximum height that is more than its deck height");
            }
            if (p.overhang() < 0 && 2 * -p.overhang() >= smaller(p.length(), p.width()) - EPS) {
                throw new IllegalArgumentException("the underhang leaves no room on the deck");
            }
        } else {
            Inner in = p.inner();
            if (in == null || smaller(smaller(in.length(), in.width()), in.height()) <= 0) {
                throw new IllegalArgumentException("a crate or carton needs its inside dimensions");
            }
            if (in.length() > p.length() + EPS || in.width() > p.width() + EPS || in.height() > p.height() + EPS) {
                throw new IllegalArgumentException(
                        "the inside of a crate or carton cannot be larger than its outside");
            }
        }
    }

    private static Truck room(double l, double w, double h, double payload, String equipment,
                              List<Obstacle> obstacles) {
        return new Truck(l, w, h, payload, equipment, null, null, null, null, null, null, null, obstacles);
    }

    /** The space freight is planned into, and the part of it freight may occupy. */
    public static Space space(Packaging p) {
        checkPackaging(p);
        double payload = p.maxGross() == null ? INF : p.maxGross() - p.tare();
        if (!p.kind().equals("pallet")) {
            Inner in = p.inner();
            return new Space(room(in.length(), in.width(), in.height(), payload, p.kind(), List.of()),
                    new Region(0.0, in.length(), 0.0, in.width(), 0.0));
        }
        double m = larger(p.overhang(), 0.0);       // the space reaches this far beyond the deck on every side
        double u = larger(-p.overhang(), 0.0);      // freight keeps this far from the deck's edges
        final double L = p.length() + 2 * m;
        final double W = p.width() + 2 * m;
        final double H = p.maxHeight();
        List<Obstacle> obstacles = new ArrayList<>();
        if (p.height() > EPS) {
            obstacles.add(new Obstacle("Deck", m, m, 0.0, p.length(), p.width(), p.height(), "raised_floor", true,
                    null, true, true));
        }
        double[][] strips = {};
        if (m > EPS && p.height() > EPS) {          // nothing stands on the ground beside the pallet
            strips = new double[][] {{0.0, 0.0, 0.0, m, W, p.height()}, {m + p.length(), 0.0, 0.0, m, W, p.height()},
                {m, 0.0, 0.0, p.length(), m, p.height()}, {m, m + p.width(), 0.0, p.length(), m, p.height()}};
        } else if (u > EPS) {                       // nothing stands on the rim of the deck
            double z = p.height();
            double h = H - p.height();
            strips = new double[][] {{0.0, 0.0, z, u, W, h}, {L - u, 0.0, z, u, W, h},
                {u, 0.0, z, L - 2 * u, u, h}, {u, W - u, z, L - 2 * u, u, h}};
        }
        for (int i = 0; i < strips.length; i++) {
            double[] s = strips[i];
            obstacles.add(new Obstacle("Clear " + (i + 1), s[0], s[1], s[2], s[3], s[4], s[5], "keep_clear", false,
                    null, false, false));
        }
        return new Space(room(L, W, H, payload, "pallet", obstacles), new Region(u, L - u, u, W - u, p.height()));
    }

    public static PackOptions unitOptions(PackOptions options) {
        return unitOptions(options, 2.0);
    }

    /**
     * Engine options for building a unit: it is built from above, so nothing about doors, reach
     * or loading zones applies. Categories that must be kept apart in a trailer, in any way, are
     * not put into the same unit.
     */
    public static PackOptions unitOptions(PackOptions options, double timeLimit) {
        PackOptions base = options != null ? options : new PackOptions();
        List<Segregation> apart = new ArrayList<>();
        for (Segregation s : base.segregation) {
            apart.add(new Segregation(s.a(), s.b(), "trailer", 0.0));
        }
        return base.toBuilder().mode("max_volume").enforceAccess(false).reachLimit(null).enforceStopOrder(false)
                .timeLimit(timeLimit).maxAlternatives(1).strategies(null).zones(new LinkedHashMap<>())
                .categoryZones(new LinkedHashMap<>()).equipmentRules(new LinkedHashMap<>()).keepGroups(false)
                .splitGroups(Set.of()).sets(List.of()).segregation(apart).build();
    }

    // ------------------------------------------------------------------------- one product per unit
    /** One way to lay a layer: rectangles (x, y, l, w) from the layer's own corner, and the layer's height. */
    private static final class Layer {
        final List<double[]> rects;
        final double h;
        final boolean mixed;
        final double bx;
        final double by;

        Layer(List<double[]> rects, double h, boolean mixed) {
            this.rects = rects;
            this.h = h;
            this.mixed = mixed;
            double x = rects.get(0)[0] + rects.get(0)[2];
            double y = rects.get(0)[1] + rects.get(0)[3];
            for (double[] r : rects) {
                x = larger(x, r[0] + r[2]);
                y = larger(y, r[1] + r[3]);
            }
            this.bx = x;
            this.by = y;
        }
    }

    private static int compareRows(double[] a, double[] b) {
        for (int k = 0; k < a.length; k++) {
            int c = Models.cmp(a[k], b[k]);
            if (c != 0) {
                return c;
            }
        }
        return 0;
    }

    private static List<double[]> sortedRows(List<double[]> rows) {
        List<double[]> out = new ArrayList<>(rows);
        out.sort(Pallets::compareRows);
        return out;
    }

    private static boolean holds(List<double[]> triples, double a, double b, double c) {
        for (double[] t : triples) {
            if (t[0] == a && t[1] == b && t[2] == c) {
                return true;
            }
        }
        return false;
    }

    private static List<double[]> block(double x0, double y0, double l, double w, long nx, long ny) {
        List<double[]> out = new ArrayList<>();
        for (long i = 0; i < nx; i++) {
            for (long j = 0; j < ny; j++) {
                out.add(new double[] {x0 + i * l, y0 + j * w, l, w});
            }
        }
        return out;
    }

    private static void addLayer(List<Layer> out, Set<List<Double>> seen, List<double[]> rects, double h,
                                 boolean mixed) {
        if (rects.isEmpty()) {
            return;
        }
        List<Double> key = new ArrayList<>(1 + 4 * rects.size());
        key.add(h + 0.0);
        for (double[] r : sortedRows(rects)) {
            for (double v : r) {
                key.add(v + 0.0);
            }
        }
        if (!seen.add(key)) {
            return;
        }
        out.add(new Layer(rects, h, mixed));
    }

    private static List<double[]> joined(List<double[]> a, List<double[]> b) {
        List<double[]> out = new ArrayList<>(a);
        out.addAll(b);
        return out;
    }

    /** Ways to lay one layer of this product, most cartons first. */
    private static List<Layer> layerPatterns(ItemType item, double roomL, double roomW, double roomH) {
        List<double[]> allowed = new ArrayList<>();
        for (double[] o : item.orientations()) {
            double l = Py.round(o[0], 6);
            double w = Py.round(o[1], 6);
            double h = Py.round(o[2], 6);
            if (!holds(allowed, l, w, h)) {
                allowed.add(new double[] {l, w, h});
            }
        }
        List<Layer> out = new ArrayList<>();
        Set<List<Double>> seen = new HashSet<>();
        for (double[] t : sortedRows(allowed)) {
            double a = t[0];
            double b = t[1];
            double h = t[2];
            if (h > roomH + EPS || a > roomL + EPS || b > roomW + EPS) {
                continue;
            }
            long nx = (long) wholeTimes(roomL + EPS, a);
            long ny = (long) wholeTimes(roomW + EPS, b);
            addLayer(out, seen, block(0.0, 0.0, a, b, nx, ny), h, false);
            if (Math.abs(a - b) < EPS || !holds(allowed, b, a, h)) {
                continue;
            }
            for (long k = 1; k <= nx; k++) {            // k columns as entered, the rest of the length turned
                long nx2 = (long) wholeTimes(roomL - k * a + EPS, b);
                long ny2 = (long) wholeTimes(roomW + EPS, a);
                if (nx2 != 0 && ny2 != 0) {
                    addLayer(out, seen, joined(block(0.0, 0.0, a, b, k, ny), block(k * a, 0.0, b, a, nx2, ny2)), h,
                            true);
                }
            }
            for (long j = 1; j <= ny; j++) {            // j rows as entered, the rest of the width turned
                long nx2 = (long) wholeTimes(roomL + EPS, b);
                long ny2 = (long) wholeTimes(roomW - j * b + EPS, a);
                if (nx2 != 0 && ny2 != 0) {
                    addLayer(out, seen, joined(block(0.0, 0.0, a, b, nx, j), block(0.0, j * b, b, a, nx2, ny2)), h,
                            true);
                }
            }
        }
        out.sort((p, q) -> {
            int c = Integer.compare(-p.rects.size(), -q.rects.size());
            if (c == 0) {
                c = Models.cmp(p.h, q.h);
            }
            return c != 0 ? c : Boolean.compare(p.mixed, q.mixed);
        });
        return out;
    }

    private static List<Placement> stack(ItemType item, int line, Layer pattern, long layers, long units,
                                         boolean interlock, Region region) {
        double x0 = region.xFrom() + (region.xTo() - region.xFrom() - pattern.bx) / 2;      // centred on the deck
        double y0 = region.yFrom() + (region.yTo() - region.yFrom() - pattern.by) / 2;
        List<double[]> rects = sortedRows(pattern.rects);
        List<Placement> placements = new ArrayList<>();
        for (long layer = 0; layer < layers; layer++) {
            for (double[] r : rects) {
                if (placements.size() >= units) {
                    return placements;
                }
                double x = r[0];
                double y = r[1];
                double l = r[2];
                double w = r[3];
                if (interlock && layer % 2 != 0) {          // turned by 180 degrees
                    x = pattern.bx - x - l;
                    y = pattern.by - y - w;
                }
                int n = placements.size() + 1;
                placements.add(new Placement(n, item, n, x0 + x, y0 + y, region.floor() + layer * pattern.h, l, w,
                        pattern.h, line));
            }
        }
        return placements;
    }

    private record Filled(List<Placement> placements, PackResult result, String pattern, Integer layers,
                          List<String> notes) {
    }

    /** The fullest unit of one product the checker accepts, with at most {@code want} units. */
    private static Filled fillSingle(Packaging p, Truck truck, Region region, ItemType item, int line, int want,
                                     PackOptions opts) {
        double roomH = truck.height - region.floor();
        List<Layer> patterns = layerPatterns(item, region.xTo() - region.xFrom(), region.yTo() - region.yFrom(),
                roomH);
        if (patterns.isEmpty()) {
            return null;
        }
        long byWeight = item.weight <= 0 || truck.maxWeight == INF ? want
                : (long) wholeTimes(truck.maxWeight + EPS, item.weight);
        Filled best = null;
        int tried = 0;
        for (Layer pattern : patterns) {
            long perLayer = pattern.rects.size();
            long layers = (long) wholeTimes(roomH + EPS, pattern.h);
            if (item.topLoadLimit() <= 0) {
                layers = 1;
            }
            if (item.maxStack != null) {
                layers = Math.min(layers, Math.max(1, item.maxStack));
            }
            long cap = Math.min(Math.min(want, byWeight), perLayer * layers);
            if (cap <= 0 || (best != null && cap <= best.placements().size())) {
                continue;
            }
            tried++;
            if (tried > 6) {
                break;
            }
            boolean wantInterlock = pattern.mixed && (p.pattern().equals("auto") || p.pattern().equals("interlock"));
            List<String> notes = new ArrayList<>();
            if (p.pattern().equals("interlock") && !pattern.mixed) {
                notes.add("Interlocking is not possible with this layer: every carton lies the same way.");
            }
            Filled found = null;
            long units = cap;
            while (units > 0 && found == null) {
                long need = -Math.floorDiv(-units, perLayer);
                boolean[] ways = wantInterlock && need > 1 ? new boolean[] {true, false} : new boolean[] {false};
                for (boolean interlock : ways) {
                    List<Placement> placed = stack(item, line, pattern, need, units, interlock, region);
                    PackResult res = Optimizer.assess(truck, placed, opts);
                    if (Py.truthy(res.validation.get("ok"))) {
                        if (wantInterlock && need > 1 && !interlock) {
                            notes.add("Interlocked layers did not pass the check (not every carton would be "
                                    + "supported well enough), so the layers are stacked in columns.");
                        }
                        found = new Filled(res.placements, res, interlock ? "interlock" : "column", (int) need,
                                notes);
                        break;
                    }
                }
                if (found == null) {            // take the top layer off and try again
                    units = (need - 1) * perLayer;
                }
            }
            if (found != null && (best == null || found.placements().size() > best.placements().size())) {
                best = found;
            }
        }
        return best;
    }

    private static Unit finish(Packaging p, Truck truck, Region region, List<Placement> placements, PackResult res,
                               String pattern, Integer layers, List<String> notes) {
        Map<Integer, Integer> counts = new LinkedHashMap<>();
        Models.Sum weights = new Models.Sum();
        Models.Sum volumes = new Models.Sum();
        for (Placement q : placements) {
            counts.merge(q.line, 1, Integer::sum);
            weights.add(q.item.weight);
            volumes.add(q.l * q.w * q.h);
        }
        double contents = weights.value();
        double volume = volumes.value();
        double room = (region.xTo() - region.xFrom()) * (region.yTo() - region.yFrom())
                * (truck.height - region.floor());
        double length;
        double width;
        double height;
        double over;
        if (p.kind().equals("pallet")) {
            double m = larger(p.overhang(), 0.0);
            Placement q0 = placements.get(0);
            double minX = q0.x;
            double maxX = q0.x + q0.l;
            double minY = q0.y;
            double maxY = q0.y + q0.w;
            height = q0.z + q0.h;
            for (Placement q : placements) {
                minX = smaller(minX, q.x);
                maxX = larger(maxX, q.x + q.l);
                minY = smaller(minY, q.y);
                maxY = larger(maxY, q.y + q.w);
                height = larger(height, q.z + q.h);
            }
            double x1 = minX - m;
            double x2 = maxX - m;
            double y1 = minY - m;
            double y2 = maxY - m;
            length = larger(p.length(), x2) - smaller(0.0, x1);
            width = larger(p.width(), y2) - smaller(0.0, y1);
            over = larger(larger(larger(larger(0.0, -x1), x2 - p.length()), -y1), y2 - p.width());
        } else {
            length = p.length();
            width = p.width();
            height = p.height();
            over = 0.0;
        }
        double gross = contents + p.tare();
        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("units", (long) placements.size());
        metrics.put("contents_volume", volume);
        metrics.put("volume_utilization", room != 0.0 ? volume / room : 0.0);
        metrics.put("contents_weight", contents);
        metrics.put("gross_weight", gross);
        metrics.put("weight_utilization",
                p.maxGross() != null && p.maxGross() != 0.0 ? (Object) (gross / p.maxGross()) : null);
        metrics.put("height", height);
        metrics.put("height_utilization",
                p.maxHeight() != null && p.maxHeight() != 0.0 ? (Object) (height / p.maxHeight()) : null);
        metrics.put("overhang", Py.round(over, 4));
        metrics.put("layers", layers == null ? null : (Object) (long) layers);
        return new Unit(placements, counts, Py.round(length, 4), Py.round(width, 4), Py.round(height, 4), gross,
                pattern, layers, res, metrics, new ArrayList<>(new LinkedHashSet<>(notes)));
    }

    private static String whyNot(Packaging p, Truck truck, Region region, ItemType item) {
        double roomL = region.xTo() - region.xFrom();
        double roomW = region.yTo() - region.yFrom();
        double roomH = truck.height - region.floor();
        boolean fits = false;
        for (double[] o : item.orientations()) {
            if (o[0] <= roomL + EPS && o[1] <= roomW + EPS && o[2] <= roomH + EPS) {
                fits = true;
                break;
            }
        }
        if (!fits) {
            return "size";
        }
        if (item.weight > truck.maxWeight + EPS) {
            return "weight";
        }
        return "space";
    }

    private static int copiesOf(List<Unit> units) {
        int n = 0;
        for (Unit u : units) {
            n += u.copies;
        }
        return n;
    }

    public static Build build(Packaging p, List<ItemType> items, boolean mixed) {
        return build(p, items, mixed, null, 2.0);
    }

    public static Build build(Packaging p, List<ItemType> items, boolean mixed, PackOptions options) {
        return build(p, items, mixed, options, 2.0);
    }

    /**
     * Build handling units from {@code items} (line = index in the list). With {@code mixed} the
     * products share units; without, every unit holds one product.
     */
    public static Build build(Packaging p, List<ItemType> items, boolean mixed, PackOptions options,
                              double timeLimit) {
        Space space = space(p);
        Truck truck = space.truck();
        Region region = space.region();
        PackOptions opts = unitOptions(options, timeLimit);
        List<Unit> units = new ArrayList<>();
        List<Left> left = new ArrayList<>();
        if (!mixed) {
            for (int line = 0; line < items.size(); line++) {
                ItemType item = items.get(line);
                int remaining = item.quantity;
                while (remaining > 0 && copiesOf(units) < MAX_UNITS) {
                    Filled found = fillSingle(p, truck, region, item, line, remaining, opts);
                    if (found == null) {
                        break;
                    }
                    Unit unit = finish(p, truck, region, found.placements(), found.result(), found.pattern(),
                            found.layers(), found.notes());
                    int n = unit.placements.size();
                    unit.copies = n < remaining ? Math.floorDiv(remaining, n) : 1;      // full units are all alike
                    remaining -= n * unit.copies;
                    units.add(unit);
                }
                if (remaining > 0) {
                    left.add(new Left(line, remaining, whyNot(p, truck, region, item)));
                }
            }
            return new Build(truck, units, left);
        }

        int[] remaining = new int[items.size()];
        for (int i = 0; i < remaining.length; i++) {
            remaining[i] = items.get(i).quantity;
        }
        Map<Integer, String> reasons = new LinkedHashMap<>();
        while (anyLeft(remaining) && copiesOf(units) < MAX_UNITS) {
            List<ItemType> rest = new ArrayList<>();
            for (int i = 0; i < remaining.length; i++) {
                rest.add(items.get(i).withQuantity(remaining[i]));
            }
            PackResult best = Optimizer.optimize(truck, rest, opts).best;
            reasons = new LinkedHashMap<>();
            for (Unplaced u : best.unplacedDetail) {
                reasons.put(u.line, u.reason);
            }
            if (best.placements.isEmpty() || !Py.truthy(best.validation.get("ok"))) {
                break;
            }
            Unit unit = finish(p, truck, region, best.placements, best, "mixed", null, new ArrayList<>());
            for (Map.Entry<Integer, Integer> e : unit.counts.entrySet()) {
                remaining[e.getKey()] -= e.getValue();
            }
            Unit last = units.isEmpty() ? null : units.get(units.size() - 1);
            if (last != null && last.counts.equals(unit.counts) && last.result.signature().equals(best.signature())) {
                last.copies += 1;
            } else {
                units.add(unit);
            }
        }
        for (int line = 0; line < remaining.length; line++) {
            if (remaining[line] > 0) {
                String why = whyNot(p, truck, region, items.get(line));
                left.add(new Left(line, remaining[line],
                        !why.equals("space") ? why : reasons.getOrDefault(line, "space")));
            }
        }
        return new Build(truck, units, left);
    }

    private static boolean anyLeft(int[] remaining) {
        for (int n : remaining) {
            if (n != 0) {
                return true;
            }
        }
        return false;
    }
}
