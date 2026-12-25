package com.warehousecube.engine;

import com.warehousecube.util.Py;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Weight, stability and unloading reports for a finished plan, and the scores used to compare
 * plans.
 *
 * <p>Everything here is an estimate from the entered sizes and weights. Each item is treated as a
 * box of even density. The reports are decision support for the person releasing the load; they
 * do not replace load securement or an axle scale.
 */
public final class Analysis {
    private Analysis() {
    }

    private static final double EPS = Models.EPS;
    private static final double INF = Models.INF;

    private static final int BINS = 12;
    /** Shares of the loaded weight / trailer length at which a warning is raised. */
    public static final double LATERAL_WARN = 0.10;
    public static final double LATERAL_DANGER = 0.20;
    public static final double LONGITUDINAL_WARN = 0.10;
    public static final double LONGITUDINAL_DANGER = 0.20;
    public static final double HIGH_COG_SHARE = 0.55;
    /**
     * How much the weight matters. A few cartons at the front of an empty trailer are not an axle
     * problem: balance warnings are only raised once the load is a real share of the payload (or,
     * when no payload limit is known, a real weight).
     */
    public static final double LIGHT_SHARE = 0.15;
    public static final double MEDIUM_SHARE = 0.40;
    public static final double LIGHT_KG = 1000.0;
    public static final double MEDIUM_KG = 4000.0;

    /** The larger of two numbers; the first when neither is larger. */
    static double larger(double a, double b) {
        return b > a ? b : a;
    }

    /** The smaller of two numbers; the first when neither is smaller. */
    static double smaller(double a, double b) {
        return b < a ? b : a;
    }

    /** A share as a whole percentage: {@code 0.256} gives {@code 26%}. */
    static String percent(double share) {
        return Py.fixed(share * 100, 0) + "%";
    }

    /** "light", "medium" or "heavy": how seriously to take the balance of this load. */
    public static String weightClass(double total, Double limit) {
        if (limit != null && limit != 0.0) {
            double share = total / limit;
            return share < LIGHT_SHARE ? "light" : share < MEDIUM_SHARE ? "medium" : "heavy";
        }
        return total < LIGHT_KG ? "light" : total < MEDIUM_KG ? "medium" : "heavy";
    }

    private static double overlap(double a1, double a2, double b1, double b2) {
        return larger(0.0, smaller(a2, b2) - larger(a1, b1));
    }

    private static void warn(List<Object> warnings, String code, String severity, String message, Object... data) {
        warnings.add(Py.dict("code", code, "severity", severity, "message", message, "data", Py.dict(data)));
    }

    /** Never worse than "warning" for a load that is only a moderate share of the payload. */
    private static String grade(boolean danger, String klass) {
        return danger && klass.equals("heavy") ? "danger" : "warning";
    }

    /**
     * How the loaded weight is spread: left and right, front, middle and rear, per slice of the
     * trailer length, the centre of gravity, the floor loading, the share on each support, and
     * the warnings that follow from them.
     */
    public static Map<String, Object> weightReport(Truck truck, List<Placement> placements, PackOptions opts) {
        final double L = truck.length;
        final double W = truck.width;
        final double H = truck.height;
        Double limit = truck.maxWeight == INF ? null : truck.maxWeight;
        boolean limited = limit != null && limit != 0.0;
        double total = 0.0;
        double left = 0.0;
        double right = 0.0;
        double[] thirds = {0.0, 0.0, 0.0};
        double bw = L / BINS;
        double[][] bins = new double[BINS][2];      // [left, right] per slice of trailer length
        double mx = 0.0;
        double my = 0.0;
        double mz = 0.0;
        double floorMax = 0.0;
        for (Placement p : placements) {
            double wt = p.item.weight;
            if (p.z <= EPS) {
                double pressure = (wt + p.loadAbove) / (p.l * p.w / 1e4);
                floorMax = larger(floorMax, pressure);
            }
            if (wt <= 0) {
                continue;
            }
            total += wt;
            mx += wt * (p.x + p.l / 2);
            my += wt * (p.y + p.w / 2);
            mz += wt * (p.z + p.h / 2);
            double shareLeft = overlap(p.y, p.y2(), 0.0, W / 2) / p.w;
            left += wt * shareLeft;
            right += wt * (1.0 - shareLeft);
            for (int t = 0; t < 3; t++) {
                thirds[t] += wt * overlap(p.x, p.x2(), t * L / 3, (t + 1) * L / 3) / p.l;
            }
            int first = Math.max(0, (int) (p.x / bw));
            int last = Math.min(BINS - 1, (int) ((p.x2() - EPS) / bw));
            for (int b = first; b <= last; b++) {
                double part = wt * overlap(p.x, p.x2(), b * bw, (b + 1) * bw) / p.l;
                bins[b][0] += part * shareLeft;
                bins[b][1] += part * (1.0 - shareLeft);
            }
        }

        String klass = weightClass(total, limit);
        List<Object> binDocs = new ArrayList<>();
        for (int b = 0; b < BINS; b++) {
            binDocs.add(Py.dict("from", Py.round(b * bw, 2), "to", Py.round((b + 1) * bw, 2),
                    "left", Py.round(bins[b][0], 3), "right", Py.round(bins[b][1], 3),
                    "weight", Py.round(bins[b][0] + bins[b][1], 3)));
        }
        List<Object> warnings = new ArrayList<>();
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("total_weight", Py.round(total, 3));
        report.put("payload_limit", limit);
        report.put("remaining_capacity", limit == null ? null : (Object) Py.round(limit - total, 3));
        report.put("payload_utilization", !limited ? null : (Object) Py.round(total / limit, 4));
        report.put("left", Py.round(left, 3));
        report.put("right", Py.round(right, 3));
        report.put("front", Py.round(thirds[0], 3));
        report.put("middle", Py.round(thirds[1], 3));
        report.put("rear", Py.round(thirds[2], 3));
        report.put("lateral_imbalance", total > 0 ? Py.round(Math.abs(left - right) / total, 4) : 0.0);
        report.put("cog", null);
        report.put("cog_x_share", null);
        report.put("cog_target_share", opts.cogTarget);
        report.put("weight_class", klass);
        report.put("bins", binDocs);
        report.put("floor_pressure_max", Py.round(floorMax, 1));
        report.put("floor_load_limit", truck.floorLoadLimit);
        report.put("supports", null);
        report.put("warnings", warnings);

        if (total <= 0) {
            if (!placements.isEmpty()) {
                warn(warnings, "no_weights", "info",
                        "No weights were entered, so weight distribution cannot be assessed.");
            }
            return report;
        }

        double cx = mx / total;
        double cy = my / total;
        double cz = mz / total;
        report.put("cog", Py.dict("x", Py.round(cx, 2), "y", Py.round(cy, 2), "z", Py.round(cz, 2)));
        report.put("cog_x_share", Py.round(cx / L, 4));

        double imbalance = Math.abs(left - right) / total;
        String heavySide = left > right ? "left" : "right";
        if (!klass.equals("light") && imbalance > LATERAL_WARN) {
            warn(warnings, "lateral_imbalance", grade(imbalance > LATERAL_DANGER, klass),
                    "The " + heavySide + " side carries " + percent(larger(left, right) / total) + " of the weight.",
                    "side", heavySide, "share", Py.round(larger(left, right) / total, 4));
        }

        double dev = cx / L - opts.cogTarget;
        if (!klass.equals("light") && Math.abs(dev) > LONGITUDINAL_WARN) {
            String toward = dev < 0 ? "front" : "rear";
            warn(warnings, "cog_" + toward, grade(Math.abs(dev) > LONGITUDINAL_DANGER, klass),
                    "The weight sits toward the " + toward + ": centre of gravity at " + percent(cx / L)
                            + " of the trailer length (target " + percent(opts.cogTarget) + ").",
                    "share", Py.round(cx / L, 4), "target", opts.cogTarget);
        }
        if (!klass.equals("light") && cz > HIGH_COG_SHARE * H) {
            warn(warnings, "high_cog", "warning",
                    "The centre of gravity is high (" + Py.fixed(cz, 0) + " cm above the floor).",
                    "height", Py.round(cz, 1));
        }
        if (limited && total >= 0.95 * limit) {
            warn(warnings, "payload_near_limit", "info",
                    "The load uses " + percent(total / limit) + " of the payload limit.",
                    "share", Py.round(total / limit, 4));
        }

        Double xf = truck.frontSupportX;
        Double xr = truck.rearSupportX;
        if (xf != null && xr != null && xr - xf > EPS) {
            double rear = total * (cx - xf) / (xr - xf);
            double front = total - rear;
            report.put("supports", Py.dict("front", Py.round(front, 1), "rear", Py.round(rear, 1),
                    "front_limit", truck.maxFrontLoad, "rear_limit", truck.maxRearLoad));
            if (truck.maxFrontLoad != null && front > truck.maxFrontLoad + 1e-6) {
                warn(warnings, "front_overload", "danger",
                        "About " + Py.fixed(front, 0) + " kg of the payload rests on the front support (limit "
                                + Py.fixed(truck.maxFrontLoad, 0) + " kg).",
                        "load", Py.round(front, 1), "limit", truck.maxFrontLoad);
            }
            if (truck.maxRearLoad != null && rear > truck.maxRearLoad + 1e-6) {
                warn(warnings, "rear_overload", "danger",
                        "About " + Py.fixed(rear, 0) + " kg of the payload rests on the rear axle group (limit "
                                + Py.fixed(truck.maxRearLoad, 0) + " kg).",
                        "load", Py.round(rear, 1), "limit", truck.maxRearLoad);
            }
            if (front < -1e-6 || rear < -1e-6) {
                warn(warnings, "cog_outside_supports", "danger",
                        "The centre of gravity lies outside the supports: one end would lift.");
            }
        }
        return report;
    }

    /** A growing list of indices. */
    private static final class Ints {
        int[] v = new int[8];
        int n;

        void add(int x) {
            if (n == v.length) {
                v = Arrays.copyOf(v, n * 2);
            }
            v[n++] = x;
        }
    }

    /**
     * Which stacks could tip, judged on the finished load.
     *
     * <p>A stack (an item with everything under it) is flagged when it is more than
     * {@code tipFreeRatio} times as tall as its base and has nothing beside it, or more than
     * {@code tipLeanRatio} times as tall with something on one side only. Walls and neighbouring
     * freight count as support; the doors do not.
     *
     * <p>Adds the flag "tip_risk" to the placements concerned.
     */
    public static Map<String, Object> stabilityReport(Truck truck, List<Placement> placements, PackOptions opts) {
        final int n = placements.size();
        long[] bySide = new long[4];                // front, rear, left, right
        long partialSupport = 0;
        double minSupport = 1.0;
        long risky = 0;
        double worst = 0.0;
        List<Object> notes = new ArrayList<>();
        if (n == 0) {
            return stabilityDoc(n, 0, bySide, 0.0, 0, 1.0, notes);
        }
        final double W = truck.width;
        double[] lengths = new double[n];
        for (int i = 0; i < n; i++) {
            lengths[i] = placements.get(i).l;
        }
        Arrays.sort(lengths);
        final double S = smaller(larger(lengths[n / 2], 30.0), 200.0);
        final int nslab = (int) (truck.length / S) + 3;
        Ints[] slabs = new Ints[nslab];
        for (int k = 0; k < nslab; k++) {
            slabs[k] = new Ints();
        }
        for (int i = 0; i < n; i++) {
            Placement p = placements.get(i);
            int last = (int) ((p.x2() - EPS) / S);
            for (int k = (int) (p.x / S); k <= last; k++) {
                // a slab before the first counts from the end; beyond the last there is none
                int at = k < 0 ? k + nslab : k;
                if (at < 0 || at >= nslab) {
                    throw new IndexOutOfBoundsException("list index out of range");
                }
                slabs[at].add(i);
            }
        }

        final double tol = 1e-4;
        boolean[][] held = new boolean[n][];        // front, rear, left, right
        int[] seen = new int[n];
        Arrays.fill(seen, -1);
        for (int i = 0; i < n; i++) {
            Placement p = placements.get(i);
            double zm = p.z + p.h / 2;
            double needX = smaller(0.25 * p.w, 40.0);       // contact needed on the front / rear faces
            double needY = smaller(0.25 * p.l, 40.0);       // ... and on the left / right faces
            double[] got = {0.0, 0.0, 0.0, 0.0};
            int from = Math.max(0, (int) (p.x / S) - 1);
            int to = Math.min(nslab - 1, (int) ((p.x2() - EPS) / S) + 1);
            for (int k = from; k <= to; k++) {
                Ints slab = slabs[k];
                for (int e = 0; e < slab.n; e++) {
                    int j = slab.v[e];
                    if (j == i || seen[j] == i) {
                        continue;
                    }
                    seen[j] = i;
                    Placement q = placements.get(j);
                    if (q.z > zm + tol || q.z2() < zm - tol) {
                        continue;
                    }
                    double oy = overlap(p.y, p.y2(), q.y, q.y2());
                    double ox = overlap(p.x, p.x2(), q.x, q.x2());
                    if (oy > 0) {
                        if (Math.abs(q.x2() - p.x) < tol) {
                            got[0] += oy;
                        } else if (Math.abs(q.x - p.x2()) < tol) {
                            got[1] += oy;
                        }
                    }
                    if (ox > 0) {
                        if (Math.abs(q.y2() - p.y) < tol) {
                            got[2] += ox;
                        } else if (Math.abs(q.y - p.y2()) < tol) {
                            got[3] += ox;
                        }
                    }
                }
            }
            held[i] = new boolean[] {
                p.x < tol || got[0] >= needX - tol,
                got[1] >= needX - tol,
                p.y < tol || got[2] >= needY - tol,
                p.y2() > W - tol || got[3] >= needY - tol};
        }

        Verify.Contact[] sups = Verify.supporters(placements);
        int[] main = new int[n];
        for (int i = 0; i < n; i++) {
            Verify.Contact s = sups[i];
            int best = -1;
            double bestArea = 0.0;
            for (int k = 0; k < s.n; k++) {
                if (best < 0 || s.area[k] > bestArea) {
                    best = s.idx[k];
                    bestArea = s.area[k];
                }
            }
            main[i] = best;
        }
        final double free = opts.tipFreeRatio;
        final double lean = opts.tipLeanRatio;
        for (int i = 0; i < n; i++) {
            Placement p = placements.get(i);
            if (p.support < 0.999) {
                partialSupport++;
            }
            minSupport = smaller(minSupport, p.support);
            double top = p.z2();
            boolean[] open = new boolean[4];
            boolean[] neg = {false, false};
            boolean[] pos = {false, false};
            int b = i;
            int hops = 0;
            while (b >= 0 && hops < 64) {
                Placement q = placements.get(b);
                for (int axis = 0; axis < 2; axis++) {
                    neg[axis] = neg[axis] || held[b][axis * 2];
                    pos[axis] = pos[axis] || held[b][axis * 2 + 1];
                    double base = axis == 0 ? q.l : q.w;
                    double height = top - q.z;
                    double ratio = base > 0 ? height / base : INF;
                    if (ratio > worst) {
                        worst = ratio;
                    }
                    if (ratio <= free + 1e-9) {
                        continue;
                    }
                    if (neg[axis] && pos[axis]) {
                        continue;
                    }
                    if ((neg[axis] || pos[axis]) && ratio <= lean + 1e-9) {
                        continue;
                    }
                    if (!neg[axis]) {
                        open[axis * 2] = true;
                    }
                    if (!pos[axis]) {
                        open[axis * 2 + 1] = true;
                    }
                }
                b = main[b];
                hops++;
            }
            if (open[0] || open[1] || open[2] || open[3]) {
                risky++;
                for (int s = 0; s < 4; s++) {
                    if (open[s]) {
                        bySide[s]++;
                    }
                }
                if (!p.flags.contains("tip_risk")) {
                    List<String> flags = new ArrayList<>(p.flags);
                    flags.add("tip_risk");
                    p.flags = flags;
                }
            }
        }
        if (bySide[1] != 0) {
            notes.add("Tall stacks at the rear face are open toward the doors: "
                    + "fit load bars or straps behind the load.");
        }
        if (bySide[2] != 0 || bySide[3] != 0) {
            notes.add("Some tall stacks have a gap beside them: fill the gap with dunnage or strap them.");
        }
        return stabilityDoc(n, risky, bySide, Py.round(worst, 2), partialSupport, Py.round(minSupport, 4), notes);
    }

    private static Map<String, Object> stabilityDoc(int assessed, long tipRisk, long[] bySide, double maxSlenderness,
                                                    long partialSupport, double minSupport, List<Object> notes) {
        return Py.dict("assessed", (long) assessed, "tip_risk", tipRisk,
                "by_side", Py.dict("front", bySide[0], "rear", bySide[1], "left", bySide[2], "right", bySide[3]),
                "max_slenderness", maxSlenderness, "partial_support", partialSupport, "min_support", minSupport,
                "notes", notes);
    }

    /** The delivery stops on the trailer and the units that are boxed in when their stop comes. */
    public static Map<String, Object> unloadingReport(List<Placement> placements, PackOptions opts) {
        TreeSet<Integer> stops = new TreeSet<>();
        for (Placement p : placements) {
            if (p.item.stop != null) {
                stops.add(p.item.stop);
            }
        }
        List<Object> stopList = new ArrayList<>();
        for (int s : stops) {
            stopList.add((long) s);
        }
        List<Integer> blocked = Verify.unloadBlocked(placements);
        List<Object> steps = new ArrayList<>();
        for (int k = 0; k < Math.min(500, blocked.size()); k++) {
            steps.add((long) placements.get(blocked.get(k)).step);
        }
        return Py.dict("stops", stopList, "enforced", opts.stopOrder() && opts.enforceAccess,
                "blocked_units", (long) blocked.size(), "blocked_steps", steps);
    }

    // --------------------------------------------------------------------------- scores
    /** Numbers that describe a plan. Cheap: computed for every candidate. */
    public static Map<String, Object> measure(PackResult res, PackOptions opts) {
        Truck truck = res.truck;
        int units = res.placements.size();
        double volume = res.usedVolume();
        double weight = res.usedWeight();
        double length = res.loadLength();
        TreeMap<Integer, long[]> byPriority = new TreeMap<>();
        Map<Integer, Long> seenLines = new LinkedHashMap<>();
        for (Placement p : res.placements) {
            seenLines.merge(p.line, 1L, Long::sum);
            byPriority.computeIfAbsent(p.item.priority, k -> new long[2])[0] += 1;
        }
        Map<Integer, Long> totals = new LinkedHashMap<>();
        for (Placement p : res.placements) {
            totals.putIfAbsent(p.line, (long) p.item.quantity);
        }
        for (Unplaced u : res.unplacedDetail) {
            long loaded = seenLines.getOrDefault(u.line, 0L);
            totals.putIfAbsent(u.line, loaded + u.count);
        }
        // every line appears either among the placements or the unplaced freight
        Map<Integer, Integer> prioOfLine = new LinkedHashMap<>();
        for (Placement p : res.placements) {
            prioOfLine.put(p.line, p.item.priority);
        }
        for (Unplaced u : res.unplacedDetail) {
            prioOfLine.put(u.line, u.item.priority);
        }
        for (Map.Entry<Integer, Long> e : totals.entrySet()) {
            byPriority.computeIfAbsent(prioOfLine.get(e.getKey()), k -> new long[2])[1] += e.getValue();
        }
        List<Object> priority = new ArrayList<>();
        Map<Integer, Integer> rank = new LinkedHashMap<>();
        for (int lv : byPriority.keySet()) {
            rank.put(lv, rank.size() + 1);
        }
        long want = 0;
        long got = 0;
        for (int lv : byPriority.descendingKeySet()) {
            long[] pair = byPriority.get(lv);
            priority.add(Py.dict("priority", (long) lv, "loaded", pair[0], "total", pair[1]));
            want += rank.get(lv) * pair[1];
            got += rank.get(lv) * pair[0];
        }
        // orders (groups of freight that belong together): how many are on the trailer completely
        Map<Integer, String> groupOf = new LinkedHashMap<>();
        for (Placement p : res.placements) {
            groupOf.put(p.line, p.item.group);
        }
        for (Unplaced u : res.unplacedDetail) {
            groupOf.put(u.line, u.item.group);
        }
        Map<String, long[]> groups = new LinkedHashMap<>();
        for (Map.Entry<Integer, String> e : groupOf.entrySet()) {
            String group = e.getValue();
            if (group != null && !group.isEmpty()) {
                long[] pair = groups.computeIfAbsent(group, k -> new long[2]);
                pair[0] += seenLines.getOrDefault(e.getKey(), 0L);
                pair[1] += totals.getOrDefault(e.getKey(), 0L);
            }
        }
        long complete = 0;
        long partial = 0;
        long leftOut = 0;
        for (long[] pair : groups.values()) {
            if (pair[0] == pair[1] && pair[1] > 0) {
                complete++;
            }
            if (0 < pair[0] && pair[0] < pair[1]) {
                partial++;
            }
            if (pair[0] == 0) {
                leftOut++;
            }
        }
        Map<String, Object> orders = Py.dict("total", (long) groups.size(), "complete", complete, "partial", partial,
                "left_out", leftOut);
        Map<String, Object> timing = loadingTime(res, opts);
        Map<String, Object> loading = new LinkedHashMap<>();
        for (String k : List.of("seconds", "work_seconds", "loaders", "basis", "counts")) {
            loading.put(k, timing.get(k));
        }
        double usable = truck.usableVolume();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("orders", orders);
        m.put("loading_time_s", timing.get("seconds"));
        m.put("loading", loading);
        m.put("units", (long) units);
        m.put("total_units", (long) res.totalUnits);
        m.put("volume", Py.round(volume / 1e6, 4));                         // m3
        m.put("total_volume", Py.round(res.totalVolume / 1e6, 4));          // m3 of everything requested
        m.put("volume_utilization", usable != 0.0 ? Py.round(volume / usable, 4) : 0.0);
        m.put("loaded_fraction", res.totalVolume != 0.0 ? Py.round(volume / res.totalVolume, 4) : 1.0);
        // the weight of nothing is the whole number 0
        m.put("weight", res.placements.isEmpty() ? (Object) 0L : (Object) Py.round(weight, 3));
        m.put("load_length", Py.round(length, 2));
        m.put("length_share", truck.length != 0.0 ? Py.round(length / truck.length, 4) : 0.0);
        m.put("priority", priority);
        m.put("priority_score", want != 0 ? Py.round((double) got / (double) want, 4) : 1.0);
        m.put("all_loaded", units == res.totalUnits);
        return m;
    }

    private static boolean defaultRates(HandlingRates r) {
        HandlingRates d = new HandlingRates();
        return r.baseS() == d.baseS() && r.palletS() == d.palletS() && r.walkMS() == d.walkMS()
                && r.stagingM() == d.stagingM() && r.liftS() == d.liftS() && r.liftAboveCm() == d.liftAboveCm()
                && r.heavyKg() == d.heavyKg() && r.heavyFactor() == d.heavyFactor() && r.loaders() == d.loaders();
    }

    /**
     * An estimate of how long loading takes, from the handling rates in the options.
     *
     * <p>For every unit: a handling time (by hand, or by pallet jack for pallets and crates;
     * longer for a heavy unit carried by hand), the walk from the staging area to where it stands
     * and back, and an allowance for setting it down above shoulder height. The sum is divided by
     * the number of people loading at the same time.
     *
     * <p>It is a planning estimate from stated assumptions. It is not a measurement, and it says
     * nothing about waiting, searching for freight, or paperwork.
     */
    public static Map<String, Object> loadingTime(PackResult res, PackOptions opts) {
        HandlingRates rates = opts.handling;
        final double L = res.truck.length;
        double total = 0.0;
        long lifts = 0;
        long heavy = 0;
        long wheeled = 0;
        for (Placement p : res.placements) {
            ItemType it = p.item;
            double t;
            if ("pallet".equals(it.freightType) || "crate".equals(it.freightType)) {
                t = rates.palletS();
                wheeled++;
            } else {
                t = rates.baseS();
                if (it.weight >= rates.heavyKg() && rates.heavyKg() > 0) {
                    t *= rates.heavyFactor();
                    heavy++;
                }
            }
            double distanceM = rates.stagingM() + larger(0.0, L - (p.x + p.l / 2)) / 100.0;
            t += rates.walkMS() > 0 ? 2 * distanceM / rates.walkMS() : 0.0;
            if (p.z >= rates.liftAboveCm()) {
                t += rates.liftS();
                lifts++;
            }
            total += t;
        }
        long loaders = Math.max(1, rates.loaders());
        double seconds = total / loaders;
        List<Object> assumptions = new ArrayList<>();
        assumptions.add(Py.general(rates.baseS()) + " s to pick up, carry in and set down a unit by hand; "
                + Py.general(rates.palletS()) + " s for a pallet or crate moved with equipment.");
        assumptions.add("A unit of " + Py.general(rates.heavyKg()) + " kg or more carried by hand takes "
                + Py.general(rates.heavyFactor()) + " times as long.");
        assumptions.add("Walking at " + Py.general(rates.walkMS()) + " m/s from a staging area "
                + Py.general(rates.stagingM()) + " m from the doors to where the unit stands, and back.");
        assumptions.add(Py.general(rates.liftS()) + " s more for a unit set down " + Py.general(rates.liftAboveCm())
                + " cm or more above the floor.");
        assumptions.add(loaders + " " + (loaders == 1 ? "person loads" : "people load")
                + " at the same time, without waiting for each other.");
        assumptions.add("Waiting, looking for freight, wrapping and paperwork are not included.");
        return Py.dict("seconds", Py.round(seconds, 1), "work_seconds", Py.round(total, 1),
                "units", (long) res.placements.size(), "loaders", loaders,
                "basis", defaultRates(rates) ? "default handling rates" : "this organization's handling rates",
                "counts", Py.dict("moved_with_equipment", wheeled, "heavy_by_hand", heavy, "set_down_high", lifts),
                "assumptions", assumptions);
    }

    /** 1 = centred and on target, 0 = badly out. Plans without weights count as neutral. */
    public static double balanceScore(Map<String, Object> weight) {
        if (weight == null || weight.isEmpty() || !Py.truthy(weight.get("total_weight"))
                || weight.get("cog_x_share") == null) {
            return 1.0;
        }
        double lateral = smaller(1.0, Py.f(weight.get("lateral_imbalance")) / 0.30);
        double longitudinal = smaller(1.0,
                Math.abs(Py.f(weight.get("cog_x_share")) - Py.f(weight.get("cog_target_share"))) / 0.30);
        return Py.round(1.0 - 0.5 * lateral - 0.5 * longitudinal, 4);
    }

    public static final Map<String, Double> SCORE_WEIGHTS;

    static {
        Map<String, Double> w = new LinkedHashMap<>();
        w.put("fill", 0.45);
        w.put("priority", 0.15);
        w.put("compact", 0.10);
        w.put("balance", 0.12);
        w.put("stability", 0.10);
        w.put("unloading", 0.08);
        SCORE_WEIGHTS = Collections.unmodifiableMap(w);
    }

    /** Component scores (0..1) and the weighted overall score used by the balanced mode. */
    public static Map<String, Object> score(PackResult res) {
        Map<String, Object> m = res.metrics;
        Map<String, Object> a = res.analysis;
        double units = Math.max(1L, Py.i(m.get("units"), 0L));
        Map<String, Object> stability = Py.map(a.get("stability"));
        Map<String, Object> unloading = Py.map(a.get("unloading"));
        Map<String, Double> parts = new LinkedHashMap<>();
        parts.put("fill", Py.f(m.get("loaded_fraction"), 0.0));
        parts.put("priority", Py.f(m.get("priority_score"), 0.0));
        parts.put("compact", 1.0 - Py.f(m.get("length_share"), 0.0));
        parts.put("balance", balanceScore(a.get("weight") == null ? Py.dict() : Py.map(a.get("weight"))));
        parts.put("stability", stability != null && !stability.isEmpty()
                ? 1.0 - Py.f(stability.get("tip_risk")) / units : 1.0);
        parts.put("unloading", unloading != null && !unloading.isEmpty()
                ? 1.0 - Py.f(unloading.get("blocked_units")) / units : 1.0);
        Models.Sum overall = new Models.Sum();
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<String, Double> e : parts.entrySet()) {
            overall.add(SCORE_WEIGHTS.get(e.getKey()) * e.getValue());
            out.put(e.getKey(), Py.round(e.getValue(), 4));
        }
        out.put("overall", Py.round(overall.value(), 4));
        return out;
    }
}
