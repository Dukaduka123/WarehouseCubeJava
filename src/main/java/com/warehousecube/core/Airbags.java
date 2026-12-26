package com.warehousecube.core;

import com.warehousecube.util.Py;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * Where airbags (inflatable dunnage bags) would go in a pallet loading plan: every empty piece
 * of trailer floor inside the load that is wide enough to need filling gets airbags, as many
 * side by side as it takes. Pure geometry on the positions a plan record holds; nothing of the
 * plan is changed.
 *
 * <h2>The rule</h2>
 * <ol>
 * <li><b>Columns.</b> Every placed unit of the record is a box ({@code x} from the front wall,
 * {@code y} from the left wall, {@code z} above the floor, {@code l} along the trailer, {@code w}
 * across it, {@code h} high; a turned unit already has its sizes swapped). Units that stand on
 * another unit (a double stack, banded or not, and stacked loose freight) are taken together
 * with what carries them as one <i>column</i>: the footprint of the unit at the bottom, from the
 * underside of that unit to the top of the highest unit on it.</li>
 * <li><b>The floor plan.</b> The floor from the front wall to the rear end of the rear-most
 * freight, between the side walls, less the footprints of the columns and of the truck's
 * built-in structures and keep-clear areas, is the empty floor inside the load. The trailer
 * behind the rear-most freight is free length, not a gap, and space above freight is none
 * either.</li>
 * <li><b>Voids.</b> The empty floor is cut into rectangles, the largest first: again and again
 * the largest empty rectangle whose smaller side is at least {@code min_gap_cm} (and whose
 * larger side is at least {@link #MIN_FACE_CM}) is taken out as a void, until none is left.
 * Voids therefore never share floor with each other or with freight, and what remains
 * uncovered is narrower than the smallest gap that gets a bag.</li>
 * <li><b>Across which way.</b> The bags of a void press across its smaller side: across the
 * trailer ("width") or along it ("length"). A void that reaches the rear end of the load has
 * nothing behind it to press against, so its bags go across the width, and it counts only when
 * it is at least {@link #MIN_FACE_CM} long.</li>
 * <li><b>Side by side.</b> One bag fills up to {@code max_gap_cm}. A wider void gets
 * {@code ceil(gap / max_gap_cm)} bags of equal thickness next to each other.</li>
 * <li><b>Along the void.</b> A void that runs past several columns is divided where the
 * columns at its two pressing sides begin and end, so that every bag stands between the same
 * two neighbours over its whole length (pieces shorter than {@link #MIN_FACE_CM} go with the
 * piece before them).</li>
 * <li><b>Height.</b> A bag is as high as the lowest column standing directly at its two
 * pressing sides (within less than the smallest gap). Where a piece has no column there, the
 * lowest at the pressing sides of the whole void counts, and failing that the lowest anywhere
 * around the void. Columns lower than {@link #MIN_FACE_CM} hold no bag and are not counted.
 * Where a unit higher up in a stack reaches out over the void, the bag ends below it; a bag
 * that would be lower than {@link #MIN_FACE_CM} then is left out.</li>
 * </ol>
 *
 * <p>Order: voids front to back, then left to right (V1, V2, …); the bags are numbered through
 * them (A1, A2, …), along a void and then across it.
 *
 * <p>The walls are those of the truck's inside ({@code width_cm}); the plan itself places freight
 * against the same walls. Built-in structures and keep-clear areas are obstacles for the plan's
 * placement, not walls: here their floor is simply not empty, and no bag is sized by them.
 */
public final class Airbags {
    private Airbags() {
    }

    /** A gap is "big" from this width on (about 4 in). */
    public static final double DEFAULT_MIN_GAP_CM = 10.0;

    /** The thickness one airbag is made to fill (about 18 in). */
    public static final double DEFAULT_MAX_GAP_CM = 45.0;

    /** A void must be at least this long, and a column at least this high, for a bag to hold against it. */
    public static final double MIN_FACE_CM = 30.0;

    /** Lengths closer than this are the same length (positions are kept to fractions of a millimetre). */
    private static final double EPS = 0.05;

    /** Two faces lie along each other when they share more than this. */
    private static final double TOUCH = 1.0;

    /** No plan has this many voids; the search for them ends here whatever the positions are. */
    private static final int MAX_VOIDS = 500;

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

    /** A rectangle of empty floor. */
    private record Rect(double x0, double y0, double x1, double y1) {
    }

    /** A column at a side of a void, and the stretch of that side it stands at. */
    private record Side(Box box, double from, double to) {
    }

    /**
     * The options as they are used: {@code min_gap_cm} and {@code max_gap_cm}, the defaults for
     * what is not given.
     *
     * @throws IllegalArgumentException with words for the user when a value is not a length
     *                                  greater than zero, or the second is below the first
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
     * @return {@code bags} (each {@code id}, {@code void}, {@code of}, its box, {@code gap_cm},
     *         {@code across}, {@code between}, {@code volume_m3}), {@code count},
     *         {@code volume_m3}, {@code voids}, {@code options}
     */
    public static Map<String, Object> of(Map<String, Object> record, Map<String, Object> truck, Map<String, Object> options) {
        Map<String, Object> opts = options(options);
        double min = (Double) opts.get("min_gap_cm");
        double max = (Double) opts.get("max_gap_cm");
        Map<String, Object> plan = record == null || !(record.get("plan") instanceof Map<?, ?>) ? null : Py.map(record.get("plan"));
        Map<String, Object> space = truck != null ? truck : plan != null && plan.get("truck") instanceof Map<?, ?> ? Py.map(plan.get("truck")) : null;

        // what takes floor: the columns (freight), and the truck's own structures
        List<Box> placed = placed(record);
        List<Box> columns = columns(placed);
        double loadEnd = 0;
        double reach = 0;
        for (Box c : columns) {
            loadEnd = Math.max(loadEnd, c.x1());
            reach = Math.max(reach, c.y1());
        }
        Double inside = space == null ? null : number(space.get("width_cm"));
        double width = inside != null && inside > 0 ? inside : reach;
        List<Box> taken = new ArrayList<>(columns);
        taken.addAll(structures(space));

        List<Object> bagRows = new ArrayList<>();
        List<Object> voidRows = new ArrayList<>();
        double total = 0;
        for (Rect r : voids(taken, loadEnd, width, min)) {
            double lenX = r.x1() - r.x0();
            double lenY = r.y1() - r.y0();
            // across the smaller side; at the rear end of the load only the width has something at both ends
            boolean acrossWidth = r.x1() >= loadEnd - EPS || lenY <= lenX;
            double gap = acrossWidth ? lenY : lenX;
            double s0 = acrossWidth ? r.x0() : r.y0();
            double s1 = acrossWidth ? r.x1() : r.y1();
            List<Side> low = sides(columns, r, acrossWidth, true, min);
            List<Side> high = sides(columns, r, acrossWidth, false, min);
            Double fallback = lowest(low, high, s0, s1);
            if (fallback == null) {
                fallback = lowest(sides(columns, r, !acrossWidth, true, min), sides(columns, r, !acrossWidth, false, min),
                        acrossWidth ? r.y0() : r.x0(), acrossWidth ? r.y1() : r.x1());
            }
            if (fallback == null) {
                continue;   // nothing around it that a bag could hold against
            }
            // the bags stand where the freight around them stands: on the floor, or on a raised floor
            double floor = Double.POSITIVE_INFINITY;
            for (boolean way : new boolean[] {true, false}) {
                for (boolean end : new boolean[] {true, false}) {
                    for (Side s : sides(columns, r, way, end, min)) {
                        floor = Math.min(floor, s.box().z());
                    }
                }
            }
            floor = Math.min(floor, fallback - MIN_FACE_CM);
            String lowWall = acrossWidth ? (r.y0() <= EPS ? "left wall" : null) : (r.x0() <= EPS ? "front wall" : null);
            String highWall = acrossWidth && r.y1() >= width - EPS ? "right wall" : null;
            int layers = Math.max(1, (int) Math.ceil((gap - EPS) / max));
            double thick = gap / layers;
            String voidId = "V" + (voidRows.size() + 1);
            long bags = 0;
            double volume = 0;
            double top = 0;
            for (double[] piece : pieces(low, high, s0, s1, acrossWidth && r.x1() >= loadEnd - EPS)) {
                Double own = lowest(low, high, piece[0], piece[1]);
                double height = Math.max(own != null ? own : fallback, floor + MIN_FACE_CM) - floor;
                // freight that reaches over the void from a stack beside it: the bags end below it
                double x0 = acrossWidth ? piece[0] : r.x0();
                double x1 = acrossWidth ? piece[1] : r.x1();
                double y0 = acrossWidth ? r.y0() : piece[0];
                double y1 = acrossWidth ? r.y1() : piece[1];
                for (Box u : placed) {
                    if (u.z() > floor + TOUCH && Math.min(u.x1(), x1) - Math.max(u.x(), x0) > TOUCH && Math.min(u.y1(), y1) - Math.max(u.y(), y0) > TOUCH) {
                        height = Math.min(height, u.z() - floor);
                    }
                }
                if (height < MIN_FACE_CM - EPS) {
                    continue;
                }
                List<Object> between = new ArrayList<>();
                between.add(lowWall != null ? lowWall : name(low, piece[0], piece[1]));
                between.add(highWall != null ? highWall : name(high, piece[0], piece[1]));
                for (int k = 0; k < layers; k++) {
                    double at = (acrossWidth ? r.y0() : r.x0()) + k * thick;
                    double bl = acrossWidth ? piece[1] - piece[0] : thick;
                    double bw = acrossWidth ? thick : piece[1] - piece[0];
                    double m3 = bl * bw * height / 1e6;
                    bagRows.add(Py.dict("id", "A" + (bagRows.size() + 1), "void", voidId, "of", (long) layers,
                            "x", Py.round(acrossWidth ? piece[0] : at, 2), "y", Py.round(acrossWidth ? at : piece[0], 2), "z", Py.round(floor, 2),
                            "length", Py.round(bl, 2), "width", Py.round(bw, 2), "height", Py.round(height, 2),
                            "gap_cm", Py.round(gap, 2), "across", acrossWidth ? "width" : "length", "between", new ArrayList<>(between),
                            "volume_m3", Py.round(m3, 4)));
                    bags++;
                    volume += m3;
                    top = Math.max(top, height);
                }
            }
            if (bags == 0) {
                continue;
            }
            total += volume;
            voidRows.add(Py.dict("id", voidId, "x", Py.round(r.x0(), 2), "y", Py.round(r.y0(), 2), "z", Py.round(floor, 2),
                    "length", Py.round(lenX, 2), "width", Py.round(lenY, 2), "height", Py.round(top, 2),
                    "gap_cm", Py.round(gap, 2), "across", acrossWidth ? "width" : "length", "side_by_side", (long) layers,
                    "bags", bags, "volume_m3", Py.round(volume, 4)));
        }
        return Py.dict("bags", bagRows, "count", (long) bagRows.size(), "volume_m3", Py.round(total, 4), "voids", voidRows, "options", opts);
    }

    // ------------------------------------------------------------------ the empty floor

    /**
     * The empty floor between the front wall and {@code loadEnd}, between the side walls, as
     * rectangles that share no floor, front to back and left to right. The floor is laid out on
     * the lines where a footprint begins or ends; the largest empty rectangle whose smaller side
     * is at least {@code min} is taken out, and so on until there is none.
     */
    private static List<Rect> voids(List<Box> taken, double loadEnd, double width, double min) {
        List<Rect> out = new ArrayList<>();
        if (loadEnd <= EPS || width <= EPS) {
            return out;
        }
        double[] xs = lines(taken, loadEnd, true);
        double[] ys = lines(taken, width, false);
        int nx = xs.length - 1;
        int ny = ys.length - 1;
        boolean[][] full = new boolean[nx][ny];
        for (Box b : taken) {
            for (int i = 0; i < nx; i++) {
                double cx = (xs[i] + xs[i + 1]) / 2;
                if (cx <= b.x() || cx >= b.x1()) {
                    continue;
                }
                for (int j = 0; j < ny; j++) {
                    double cy = (ys[j] + ys[j + 1]) / 2;
                    if (cy > b.y() && cy < b.y1()) {
                        full[i][j] = true;
                    }
                }
            }
        }
        boolean[] open = new boolean[ny];
        while (out.size() < MAX_VOIDS) {
            double best = 0;
            int[] at = null;
            for (int i = 0; i < nx; i++) {
                Arrays.fill(open, true);
                for (int j = i; j < nx; j++) {
                    boolean any = false;
                    for (int k = 0; k < ny; k++) {
                        open[k] &= !full[j][k];
                        any |= open[k];
                    }
                    if (!any) {
                        break;
                    }
                    double lenX = xs[j + 1] - xs[i];
                    // the runs of bands that are empty all the way from line i to line j + 1
                    for (int k = 0; k < ny; k++) {
                        if (!open[k]) {
                            continue;
                        }
                        int end = k;
                        while (end + 1 < ny && open[end + 1]) {
                            end++;
                        }
                        double lenY = ys[end + 1] - ys[k];
                        // at the rear end of the load the bags can only go across the width, so the void must be long enough for that
                        boolean fits = j == nx - 1 ? lenY >= min - EPS && lenX >= MIN_FACE_CM - EPS
                                : Math.min(lenX, lenY) >= min - EPS && Math.max(lenX, lenY) >= MIN_FACE_CM - EPS;
                        if (fits && lenX * lenY > best + 1e-6) {
                            best = lenX * lenY;
                            at = new int[] {i, j, k, end};
                        }
                        k = end;
                    }
                }
            }
            if (at == null) {
                break;
            }
            for (int i = at[0]; i <= at[1]; i++) {
                for (int k = at[2]; k <= at[3]; k++) {
                    full[i][k] = true;
                }
            }
            out.add(new Rect(xs[at[0]], ys[at[2]], xs[at[1] + 1], ys[at[3] + 1]));
        }
        out.sort(Comparator.comparingDouble(Rect::x0).thenComparingDouble(Rect::y0));
        return out;
    }

    /** The lines of the floor plan along one axis, from 0 to {@code end}: where a footprint begins or ends. */
    private static double[] lines(List<Box> taken, double end, boolean alongLength) {
        TreeSet<Double> seen = new TreeSet<>();
        seen.add(0.0);
        for (Box b : taken) {
            for (double v : new double[] {alongLength ? b.x() : b.y(), alongLength ? b.x1() : b.y1()}) {
                if (v > EPS && v < end - EPS) {
                    seen.add(v);
                }
            }
        }
        // lines closer than a hair are one line
        List<Double> kept = new ArrayList<>();
        for (double v : seen) {
            if (kept.isEmpty() || v - kept.get(kept.size() - 1) > EPS) {
                kept.add(v);
            }
        }
        kept.add(end);
        double[] out = new double[kept.size()];
        for (int i = 0; i < out.length; i++) {
            out[i] = kept.get(i);
        }
        return out;
    }

    // ------------------------------------------------------------------ what stands at a void

    /**
     * The columns standing directly at one side of a void (closer than the smallest gap, so that
     * no other void lies between) and sharing more than a touch of that side. {@code acrossWidth}
     * chooses the two sides that look across the trailer, {@code low} the one of them towards
     * the left wall (or, of the other two, towards the front wall).
     */
    private static List<Side> sides(List<Box> columns, Rect r, boolean acrossWidth, boolean low, double min) {
        List<Side> out = new ArrayList<>();
        double s0 = acrossWidth ? r.x0() : r.y0();
        double s1 = acrossWidth ? r.x1() : r.y1();
        double edge = acrossWidth ? (low ? r.y0() : r.y1()) : (low ? r.x0() : r.x1());
        for (Box c : columns) {
            if (c.h() < MIN_FACE_CM - EPS) {
                continue;
            }
            double face = acrossWidth ? (low ? c.y1() : c.y()) : (low ? c.x1() : c.x());
            double away = low ? edge - face : face - edge;
            if (away < -EPS || away >= min - EPS) {
                continue;
            }
            double from = Math.max(s0, acrossWidth ? c.x() : c.y());
            double to = Math.min(s1, acrossWidth ? c.x1() : c.y1());
            if (to - from > TOUCH) {
                out.add(new Side(c, from, to));
            }
        }
        out.sort(Comparator.comparingDouble(Side::from));
        return out;
    }

    /** The top of the lowest column at the two sides along {@code from}..{@code to}; null when none stands there. */
    private static Double lowest(List<Side> low, List<Side> high, double from, double to) {
        Double best = null;
        for (List<Side> side : List.of(low, high)) {
            for (Side s : side) {
                if (Math.min(to, s.to()) - Math.max(from, s.from()) > TOUCH && (best == null || s.box().z1() < best)) {
                    best = s.box().z1();
                }
            }
        }
        return best;
    }

    /** The column that takes most of a side along {@code from}..{@code to}; "empty floor" when none stands there. */
    private static String name(List<Side> side, double from, double to) {
        String best = "empty floor";
        double most = TOUCH;
        for (Side s : side) {
            double shared = Math.min(to, s.to()) - Math.max(from, s.from());
            if (shared > most) {
                most = shared;
                best = s.box().label();
            }
        }
        return best;
    }

    /**
     * A void along its length, divided where a column at one of its pressing sides begins or
     * ends. A piece shorter than {@link #MIN_FACE_CM} goes with the piece before it (the first
     * one with the piece after it). With {@code open}, the void ends at the rear end of the load:
     * a short end there that no column stands at is left without a bag, so that no bag sticks out
     * behind the freight it holds.
     */
    private static List<double[]> pieces(List<Side> low, List<Side> high, double s0, double to, boolean open) {
        TreeSet<Double> cuts = new TreeSet<>();
        for (List<Side> side : List.of(low, high)) {
            for (Side s : side) {
                cuts.add(s.from());
                cuts.add(s.to());
            }
        }
        double s1 = open && !cuts.isEmpty() && to - cuts.last() < MIN_FACE_CM - EPS && cuts.last() - s0 >= MIN_FACE_CM - EPS ? cuts.last() : to;
        List<Double> marks = new ArrayList<>();
        marks.add(s0);
        for (double c : cuts) {
            if (c - marks.get(marks.size() - 1) >= MIN_FACE_CM - EPS && s1 - c >= MIN_FACE_CM - EPS) {
                marks.add(c);
            }
        }
        marks.add(s1);
        List<double[]> out = new ArrayList<>();
        for (int i = 0; i + 1 < marks.size(); i++) {
            out.add(new double[] {marks.get(i), marks.get(i + 1)});
        }
        return out;
    }

    // ------------------------------------------------------------------ reading the record

    /** Every unit of the record that has a position, with the sizes it has in the trailer. */
    private static List<Box> placed(Map<String, Object> record) {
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
        return units;
    }

    /**
     * The placed units of a record as columns: a unit that stands on another (its underside
     * above the floor, its middle over the footprint of a column that begins lower) joins
     * that column; every other unit starts one. A column of two is called by both, from the
     * bottom up ("PLT-001 + PLT-002"); a higher one by the unit at the bottom and how many stand
     * on it ("LOOSE-004 + 3 more").
     */
    private static List<Box> columns(List<Box> placed) {
        List<Box> units = new ArrayList<>(placed);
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

    /**
     * The built-in structures and keep-clear areas of the truck that take floor, as boxes; one
     * without all its measurements is left out, and so is a raised floor, which freight stands on.
     */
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
            if (x == null || y == null || z == null || l == null || w == null || h == null || z >= TOUCH || Py.truthy(s.get("is_floor"))) {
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
