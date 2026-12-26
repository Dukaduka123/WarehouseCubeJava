package com.warehousecube.core;

import com.warehousecube.util.Py;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Where airbags (inflatable dunnage bags) would go in a pallet loading plan: the voids between
 * neighbouring freight, and between freight and the side walls or the front wall, that are wide
 * enough to need filling and narrow enough for one bag. Pure geometry on the positions a plan
 * record holds; nothing of the plan is changed.
 *
 * <h2>The rule</h2>
 * <ol>
 * <li><b>Columns.</b> Every placed unit of the record is a box ({@code x} from the front wall,
 * {@code y} from the left wall, {@code z} above the floor, {@code l} along the trailer, {@code w}
 * across it, {@code h} high; a turned unit already has its sizes swapped). Units that stand on
 * another unit (a double stack, banded or not, and stacked loose freight) are taken together
 * with what carries them as one <i>column</i>: the footprint of the unit at the bottom, from its
 * underside to the top of the highest unit on it. One void beside a stack gets one bag, not one
 * per level.</li>
 * <li><b>Faces.</b> Across the width, the right side of one column faces the left side of every
 * column further right, the left wall faces the left sides and the right wall the right sides.
 * Along the length, the rear of one column faces the front of every column further back, and
 * the front wall faces the fronts. Nothing faces the doors: the space behind the last freight is
 * free trailer length, not a gap. Space above freight is no gap either.</li>
 * <li><b>The void between two faces</b> is as thick as their distance, as long as the stretch
 * over which they overlap in the other horizontal direction, and as high as the heights the two
 * share (the lower of the two for columns on the floor; a wall is as high as the column). An
 * overlap shorter or lower than {@link #MIN_FACE_CM} is ignored.</li>
 * <li><b>Neighbours only.</b> Whatever stands in that void (another column, a built-in structure
 * of the truck) is cut out of the stretch: where a third unit stands between two, those two are
 * not neighbours, and each has its own void towards the third. What is left of the stretch, in
 * pieces of at least {@link #MIN_FACE_CM}, are the gaps.</li>
 * <li><b>Big gaps.</b> A gap thinner than {@code min_gap_cm} is left alone. One of at most
 * {@code max_gap_cm} gets an airbag that fills it. A wider one is listed under
 * {@code too_wide}: it needs blocking, bracing or other void fill, not one airbag.</li>
 * <li><b>No space twice.</b> Should two gaps of different directions share space (a void with a
 * corner in it), the one that comes first in the order keeps it and the other is dropped;
 * airbags go before gaps that are too wide.</li>
 * </ol>
 *
 * <p>Order: front to back, left to right, bottom up. The airbags are named A1, A2, … in it.
 *
 * <p>The walls are those of the truck's inside ({@code width_cm}); the plan itself places freight
 * against the same walls. Built-in structures and keep-clear areas are obstacles for the plan's
 * placement, not walls: here they only keep a void from being measured through them, and no
 * airbag is put against one.
 */
public final class Airbags {
    private Airbags() {
    }

    /** A gap is "big" from this thickness on (about 4 in). */
    public static final double DEFAULT_MIN_GAP_CM = 10.0;

    /** The widest gap one airbag is made to fill (about 18 in). */
    public static final double DEFAULT_MAX_GAP_CM = 45.0;

    /** Two faces must overlap by at least this much, along and up, for a bag to hold between them. */
    public static final double MIN_FACE_CM = 30.0;

    /** Lengths closer than this are the same length (positions are kept to fractions of a millimetre). */
    private static final double EPS = 0.05;

    /** A stretch of a horizontal axis. */
    private record Span(double from, double to) {
        double length() {
            return to - from;
        }
    }

    /** A box in the trailer and what it is called. */
    private record Box(String label, double x, double y, double z, double l, double w, double h) {
        double x1() {
            return x + l;
        }

        double y1() {
            return y + w;
        }

        double z1() {
            return z + h;
        }
    }

    /** A void found between two faces, before it is named. */
    private record Gap(double x, double y, double z, double l, double w, double h, double gap, String across, String a, String b) {
        boolean overlaps(Gap o) {
            return x < o.x + o.l - EPS && o.x < x + l - EPS && y < o.y + o.w - EPS && o.y < y + w - EPS && z < o.z + o.h - EPS && o.z < z + h - EPS;
        }
    }

    /**
     * The options as they are used: {@code min_gap_cm} and {@code max_gap_cm}, the defaults for
     * what is not given.
     *
     * @throws IllegalArgumentException with words for the user when a value is not a length
     *                                  greater than zero, or the largest gap is below the smallest
     */
    public static Map<String, Object> options(Map<String, Object> given) {
        double min = length(given, "min_gap_cm", DEFAULT_MIN_GAP_CM, "The smallest gap that gets an airbag");
        double max = length(given, "max_gap_cm", DEFAULT_MAX_GAP_CM, "The largest gap one airbag fills");
        if (max < min) {
            throw new IllegalArgumentException("The largest gap one airbag fills must not be smaller than the smallest gap that gets an airbag.");
        }
        return Py.dict("min_gap_cm", min, "max_gap_cm", max);
    }

    private static double length(Map<String, Object> given, String key, double fallback, String what) {
        Object v = given == null ? null : given.get(key);
        if (v == null) {
            return fallback;
        }
        if (!(v instanceof Number n) || Double.isNaN(n.doubleValue()) || Double.isInfinite(n.doubleValue()) || n.doubleValue() <= 0) {
            throw new IllegalArgumentException(what + " must be a length greater than 0.");
        }
        return n.doubleValue();
    }

    /**
     * The airbags of a plan record.
     *
     * @param record  a pallet loading plan as it is made and stored ({@code units} with their
     *                positions, {@code plan.truck})
     * @param truck   the truck the plan is for; null: the truck kept in the plan
     * @param options {@code min_gap_cm}, {@code max_gap_cm}; null or without them: the defaults
     * @return {@code bags}, {@code count}, {@code volume_m3}, {@code too_wide},
     *         {@code too_wide_volume_m3}, {@code options}
     */
    public static Map<String, Object> of(Map<String, Object> record, Map<String, Object> truck, Map<String, Object> options) {
        Map<String, Object> opts = options(options);
        double min = (Double) opts.get("min_gap_cm");
        double max = (Double) opts.get("max_gap_cm");
        Map<String, Object> plan = record == null || !(record.get("plan") instanceof Map<?, ?>) ? null : Py.map(record.get("plan"));
        Map<String, Object> space = truck != null ? truck : plan != null && plan.get("truck") instanceof Map<?, ?> ? Py.map(plan.get("truck")) : null;
        Double width = space == null ? null : number(space.get("width_cm"));

        List<Box> columns = columns(record);
        List<Box> blocks = new ArrayList<>(columns);
        blocks.addAll(structures(space));

        List<Gap> found = new ArrayList<>();
        for (Box a : columns) {
            // against the walls: the left wall and the front wall are where the coordinates start
            between(found, blocks, null, a, "left wall", 0, a.y(), true);
            between(found, blocks, null, a, "front wall", 0, a.x(), false);
            if (width != null) {
                between(found, blocks, a, null, "right wall", a.y1(), width, true);
            }
            for (Box b : columns) {
                if (a == b) {
                    continue;
                }
                if (a.y1() <= b.y() + EPS) {
                    between(found, blocks, a, b, null, a.y1(), b.y(), true);
                }
                if (a.x1() <= b.x() + EPS) {
                    between(found, blocks, a, b, null, a.x1(), b.x(), false);
                }
            }
        }
        Comparator<Gap> order = Comparator.comparingDouble(Gap::x).thenComparingDouble(Gap::y).thenComparingDouble(Gap::z)
                .thenComparing(Gap::across).thenComparing(Gap::a).thenComparing(Gap::b);
        found.sort(order);

        // what one airbag fills first, then what is too wide; a void that is already taken is not counted again
        List<Gap> kept = new ArrayList<>();
        List<Gap> bags = new ArrayList<>();
        List<Gap> wide = new ArrayList<>();
        for (boolean fits : new boolean[] {true, false}) {
            for (Gap g : found) {
                if (g.gap() < min - EPS || (g.gap() <= max + EPS) != fits) {
                    continue;
                }
                boolean taken = false;
                for (Gap k : kept) {
                    taken |= k.overlaps(g);
                }
                if (!taken) {
                    kept.add(g);
                    (fits ? bags : wide).add(g);
                }
            }
        }

        List<Object> bagRows = new ArrayList<>();
        double volume = 0;
        for (int i = 0; i < bags.size(); i++) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", "A" + (i + 1));
            row.putAll(row(bags.get(i)));
            bagRows.add(row);
            volume += cubicMetres(bags.get(i));
        }
        List<Object> wideRows = new ArrayList<>();
        double wideVolume = 0;
        for (Gap g : wide) {
            wideRows.add(row(g));
            wideVolume += cubicMetres(g);
        }
        return Py.dict("bags", bagRows, "count", (long) bagRows.size(), "volume_m3", Py.round(volume, 4),
                "too_wide", wideRows, "too_wide_volume_m3", Py.round(wideVolume, 4), "options", opts);
    }

    private static double cubicMetres(Gap g) {
        return g.l() * g.w() * g.h() / 1e6;
    }

    private static Map<String, Object> row(Gap g) {
        List<Object> between = new ArrayList<>(List.of(g.a(), g.b()));
        return Py.dict("x", Py.round(g.x(), 2), "y", Py.round(g.y(), 2), "z", Py.round(g.z(), 2),
                "length", Py.round(g.l(), 2), "width", Py.round(g.w(), 2), "height", Py.round(g.h(), 2),
                "gap_cm", Py.round(g.gap(), 2), "across", g.across(), "between", between, "volume_m3", Py.round(cubicMetres(g), 4));
    }

    /**
     * The gaps between two faces that look at each other across {@code from}..{@code to}.
     * {@code a} is the column on the near side (towards the left wall or the front wall) and
     * {@code b} the one on the far side; one of them is null when that side is a wall, and
     * {@code wall} then names it. {@code acrossWidth}: the distance is measured across the
     * trailer (along y); otherwise along it (along x).
     */
    private static void between(List<Gap> out, List<Box> blocks, Box a, Box b, String wall, double from, double to, boolean acrossWidth) {
        double gap = to - from;
        if (gap <= EPS) {
            return;
        }
        Box one = a != null ? a : b;
        Box two = b != null ? b : a;
        // the stretch the two faces share in the other horizontal direction, and the heights they share
        double lo = acrossWidth ? Math.max(one.x(), two.x()) : Math.max(one.y(), two.y());
        double hi = acrossWidth ? Math.min(one.x1(), two.x1()) : Math.min(one.y1(), two.y1());
        double z0 = Math.max(one.z(), two.z());
        double z1 = Math.min(one.z1(), two.z1());
        if (hi - lo < MIN_FACE_CM - EPS || z1 - z0 < MIN_FACE_CM - EPS) {
            return;
        }
        // whatever stands between the faces takes its part of the stretch away
        List<Span> free = new ArrayList<>(List.of(new Span(lo, hi)));
        for (Box c : blocks) {
            if (c == a || c == b) {
                continue;
            }
            double c0 = acrossWidth ? c.y() : c.x();
            double c1 = acrossWidth ? c.y1() : c.x1();
            if (c0 >= to - EPS || c1 <= from + EPS || c.z() >= z1 - EPS || c.z1() <= z0 + EPS) {
                continue;
            }
            double s0 = acrossWidth ? c.x() : c.y();
            double s1 = acrossWidth ? c.x1() : c.y1();
            List<Span> rest = new ArrayList<>();
            for (Span s : free) {
                if (s1 <= s.from() + EPS || s0 >= s.to() - EPS) {
                    rest.add(s);
                    continue;
                }
                if (s0 > s.from() + EPS) {
                    rest.add(new Span(s.from(), s0));
                }
                if (s1 < s.to() - EPS) {
                    rest.add(new Span(s1, s.to()));
                }
            }
            free = rest;
        }
        String first = a != null ? a.label() : wall;
        String second = b != null ? b.label() : wall;
        for (Span s : free) {
            if (s.length() < MIN_FACE_CM - EPS) {
                continue;
            }
            out.add(acrossWidth ? new Gap(s.from(), from, z0, s.length(), gap, z1 - z0, gap, "width", first, second)
                    : new Gap(from, s.from(), z0, gap, s.length(), z1 - z0, gap, "length", first, second));
        }
    }

    /**
     * The placed units of a record as columns: a unit that stands on another (its underside
     * above the floor, its middle over the footprint of a column that begins lower) joins
     * that column; every other unit starts one. A column of two is called by both, from the
     * bottom up ("PLT-001 + PLT-002"); a higher one by the unit at the bottom and how many stand
     * on it ("LOOSE-004 + 3 more").
     */
    private static List<Box> columns(Map<String, Object> record) {
        List<Box> units = new ArrayList<>();
        if (record != null && record.get("units") instanceof List<?> rows) {
            for (Object each : rows) {
                if (!(each instanceof Map<?, ?>)) {
                    continue;
                }
                Map<String, Object> u = Py.map(each);
                Double x = number(u.get("x"));
                Double y = number(u.get("y"));
                Double z = number(u.get("z"));
                Double l = number(u.get("l"));
                Double w = number(u.get("w"));
                Double h = number(u.get("h"));
                if (!Py.truthy(u.get("placed")) || x == null || y == null || z == null || l == null || w == null || h == null
                        || l <= 0 || w <= 0 || h <= 0) {
                    continue;
                }
                units.add(new Box(u.get("label") == null ? "" : Py.str(u.get("label")), x, y, z, l, w, h));
            }
        }
        // from the floor up, so that what carries is there before what it carries; equal heights keep the record's order
        units.sort(Comparator.comparingDouble(Box::z));
        List<Box> columns = new ArrayList<>();
        List<String> bottoms = new ArrayList<>();
        List<Integer> carried = new ArrayList<>();
        for (Box u : units) {
            int under = -1;
            if (u.z() > EPS) {
                double cx = u.x() + u.l() / 2;
                double cy = u.y() + u.w() / 2;
                for (int i = 0; i < columns.size(); i++) {
                    Box c = columns.get(i);
                    // units do not reach into each other, so whatever begins lower under the middle of this one carries it,
                    // directly or through what stands between them; several pieces may stand side by side on one
                    if (cx > c.x() && cx < c.x1() && cy > c.y() && cy < c.y1() && c.z() < u.z() - EPS
                            && (under < 0 || c.z() > columns.get(under).z())) {
                        under = i;
                    }
                }
            }
            if (under < 0) {
                columns.add(u);
                bottoms.add(u.label());
                carried.add(0);
            } else {
                Box c = columns.get(under);
                int n = carried.get(under) + 1;
                carried.set(under, n);
                String label = bottoms.get(under) + " + " + (n == 1 ? u.label() : n + " more");
                columns.set(under, new Box(label, c.x(), c.y(), c.z(), c.l(), c.w(), Math.max(c.z1(), u.z1()) - c.z()));
            }
        }
        return columns;
    }

    /** The built-in structures and keep-clear areas of the truck as boxes; one without all its measurements is left out. */
    private static List<Box> structures(Map<String, Object> truck) {
        List<Box> out = new ArrayList<>();
        if (truck == null || !(truck.get("structures") instanceof List<?> list)) {
            return out;
        }
        for (Object each : list) {
            if (!(each instanceof Map<?, ?>)) {
                continue;
            }
            Map<String, Object> s = Py.map(each);
            Double x = number(s.get("x_cm"));
            Double y = number(s.get("y_cm"));
            Double z = number(s.get("z_cm"));
            Double l = number(s.get("length_cm"));
            Double w = number(s.get("width_cm"));
            Double h = number(s.get("height_cm"));
            if (x == null || y == null || z == null || l == null || w == null || h == null) {
                continue;
            }
            out.add(new Box(Py.truthy(s.get("name")) ? Py.str(s.get("name")) : "structure", x, y, z, l, w, h));
        }
        return out;
    }

    private static Double number(Object v) {
        return v instanceof Number n && !Double.isNaN(n.doubleValue()) && !Double.isInfinite(n.doubleValue()) ? (Double) n.doubleValue() : null;
    }
}
