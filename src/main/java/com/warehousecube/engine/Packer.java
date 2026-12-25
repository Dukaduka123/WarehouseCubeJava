package com.warehousecube.engine;

import com.warehousecube.util.Py;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * WarehouseCube packing engine: the constructive extreme-point packer.
 *
 * <p>Plans how to load freight into a trailer so the space is used well, and returns the freight
 * in a loading order a person can actually follow.
 *
 * <p>Coordinates (all in centimetres): x = distance from the front wall (cab end) toward the
 * doors, y = distance from the left wall, z = height above the floor.
 *
 * <p>How one pass works: freight goes into free corners ("extreme points"), nearest the front
 * wall first, then lowest, then leftmost, in the first allowed orientation that fits. That keeps
 * the load tight against the cab and built from the floor up.
 *
 * <p>A pass also applies:
 * <ul>
 * <li>rules that are checked for every placement, whatever the objective: orientation, support
 * share and centred support, "nothing on top" / fragile freight, stack height, how much weight an
 * item may carry, heavy-on-light guard, payload, floor loading, door opening;</li>
 * <li>loading accessibility: a placement is only accepted when the straight path from the doors
 * to it is free of freight loaded earlier, and the loader does not have to reach further over
 * product than allowed;</li>
 * <li>delivery-stop order: freight for a later stop is never put where it would box in freight
 * for an earlier stop;</li>
 * <li>a second way of filling ("gap by gap"): take the corner nearest the front wall and put in
 * the first item that fits, instead of taking the next item and looking for a corner. Gaps are
 * filled before the load moves on, as a loader would;</li>
 * <li>a spatial index and failure caches, so thousands of units stay practical.</li>
 * </ul>
 *
 * <p>Several passes with different item orderings are run and compared by the optimizer.
 */
public final class Packer {
    private Packer() {
    }

    /** The default support share. The share in force is an option ({@link PackOptions#minSupport}). */
    public static final double MIN_SUPPORT = 0.75;

    private static final double EPS = Models.EPS;
    private static final double INF = Models.INF;

    /** An item ordering: the sort key of an item; the smallest key loads first. */
    @FunctionalInterface
    public interface Ordering {
        double[] key(ItemType it);
    }

    static double[] dims(ItemType it) {
        double[] d = {it.length, it.width, it.height};
        Arrays.sort(d);
        return d;
    }

    private static double max3(double a, double b, double c) {
        double m = a;
        if (b > m) {
            m = b;
        }
        if (c > m) {
            m = c;
        }
        return m;
    }

    /** Item orderings. Each returns a sort key; smallest key loads first. */
    public static final Map<String, Ordering> STRATEGIES;

    static {
        Map<String, Ordering> m = new LinkedHashMap<>();
        // the four orderings of the first engine version
        m.put("largest volume first", it -> new double[] {-it.volume(), -max3(it.length, it.width, it.height)});
        m.put("largest base first", it -> new double[] {-dims(it)[2] * dims(it)[1], -it.volume()});
        m.put("tallest first", it -> new double[] {-it.height, -it.volume()});
        m.put("longest side first", it -> new double[] {-max3(it.length, it.width, it.height), -it.volume()});
        // added later
        m.put("heaviest first", it -> new double[] {-it.weight, -it.volume()});
        m.put("densest first", it -> new double[] {-(it.volume() != 0.0 ? it.weight / it.volume() : 0.0), -it.volume()});
        m.put("smallest volume first", it -> new double[] {it.volume(), it.weight});
        STRATEGIES = Collections.unmodifiableMap(m);
    }

    public static final List<String> LEGACY_STRATEGIES =
            List.of("largest volume first", "largest base first", "tallest first", "longest side first");

    static final Set<String> ORIENT_POLICIES = Set.of("flat", "wall", "tall", "long");

    /**
     * Which orientation to try first. Ties are broken by how well the item fills the free width.
     *
     * <ul>
     * <li>"flat": lowest first, then largest base</li>
     * <li>"wall": shortest along the trailer first: thin walls across the full width</li>
     * <li>"tall": tallest first: use the height of the trailer</li>
     * <li>"long": long freight: lengthwise along the trailer; across it only when lengthwise does not fit</li>
     * </ul>
     */
    static double[] orientKey(String policy, double[] d) {
        switch (policy) {
            case "flat":
                return new double[] {d[2], -d[0] * d[1]};
            case "wall":
                return new double[] {d[0], d[2]};
            case "tall":
                return new double[] {-d[2]};
            case "long":
                return new double[] {-d[0], d[2]};
            default:
                throw new IllegalArgumentException(Models.quoted(policy));
        }
    }

    /** Order of two keys, element by element. */
    static int compareKeys(double[] a, double[] b) {
        int n = Math.min(a.length, b.length);
        for (int k = 0; k < n; k++) {
            if (a[k] < b[k]) {
                return -1;
            }
            if (a[k] > b[k]) {
                return 1;
            }
        }
        return Integer.compare(a.length, b.length);
    }

    // ------------------------------------------------------------- the orientation order of the first engine
    private static final long HASH_MODULUS = (1L << 61) - 1;

    /** The hash of a number: equal for equal numbers whatever their notation, as the first engine's sets used it. */
    static long numberHash(double v) {
        if (Double.isInfinite(v)) {
            return v > 0 ? 314159 : -314159;
        }
        if (Double.isNaN(v) || v == 0.0) {
            return 0;
        }
        int sign = 1;
        double m = v;
        if (m < 0) {
            sign = -1;
            m = -m;
        }
        // m = fraction in [0.5, 1) times two to the power e
        int e = 0;
        if (m < Double.MIN_NORMAL) {
            m *= 0x1p54;
            e = -54;
        }
        int exp = Math.getExponent(m) + 1;
        m = Math.scalb(m, -exp);
        e += exp;
        long x = 0;
        while (m != 0.0) {
            x = ((x << 28) & HASH_MODULUS) | (x >>> (61 - 28));
            m *= 268435456.0;       // 2**28
            e -= 28;
            long y = (long) m;      // pull out the integer part
            m -= y;
            x += y;
            if (x >= HASH_MODULUS) {
                x -= HASH_MODULUS;
            }
        }
        // adjust for the exponent; first reduce it modulo 61
        e = e >= 0 ? e % 61 : 61 - 1 - ((-1 - e) % 61);
        x = ((x << e) & HASH_MODULUS) | (x >>> (61 - e));
        x = x * sign;
        if (x == -1) {
            x = -2;
        }
        return x;
    }

    /** The hash of a (length, width, height) triple. */
    static long tripleHash(double[] d) {
        final long p1 = 0x9E3779B185EBCA87L;    // 11400714785074694791
        final long p2 = 0xC2B2AE3D27D4EB4FL;    // 14029467366897019727
        final long p5 = 0x27D4EB2F165667C5L;    // 2870177450012600261
        long acc = p5;
        for (double v : d) {
            long lane = numberHash(v);
            acc += lane * p2;
            acc = Long.rotateLeft(acc, 31);
            acc *= p1;
        }
        acc += d.length ^ (p5 ^ 3527539L);
        if (acc == -1) {
            return 1546275796L;
        }
        return acc;
    }

    /**
     * The order in which the first engine met a group of distinct triples: it kept them in a hash
     * table (eight slots, growing once it is three fifths full) and read the table front to back.
     * Orientations it rated the same were tried in that order, so plans made "as v1" depend on it.
     */
    static List<double[]> tableOrder(List<double[]> entered) {
        int mask = 7;
        double[][] keys = new double[8][];
        long[] hashes = new long[8];
        int fill = 0;
        for (double[] key : entered) {
            long hash = tripleHash(key);
            long perturb = hash;
            int i = (int) (hash & mask);
            boolean placed = false;
            boolean known = false;
            while (!placed && !known) {
                int probes = i + 9 <= mask ? 9 : 0;
                for (int j = 0; j <= probes; j++) {
                    int at = i + j;
                    if (keys[at] == null) {
                        keys[at] = key;
                        hashes[at] = hash;
                        placed = true;
                        break;
                    }
                    if (hashes[at] == hash && keys[at][0] == key[0] && keys[at][1] == key[1] && keys[at][2] == key[2]) {
                        known = true;
                        break;
                    }
                }
                perturb >>>= 5;
                i = (int) ((i * 5L + 1 + perturb) & mask);
            }
            if (!placed) {
                continue;
            }
            fill++;
            if (fill * 5 >= mask * 3) {
                int size = 8;
                while (size <= fill * 4) {
                    size <<= 1;
                }
                double[][] newKeys = new double[size][];
                long[] newHashes = new long[size];
                int newMask = size - 1;
                for (int s = 0; s <= mask; s++) {
                    if (keys[s] == null) {
                        continue;
                    }
                    long h = hashes[s];
                    long pb = h;
                    int q = (int) (h & newMask);
                    while (true) {
                        if (newKeys[q] == null) {
                            break;
                        }
                        boolean found = false;
                        if (q + 9 <= newMask) {
                            for (int j = 1; j <= 9; j++) {
                                if (newKeys[q + j] == null) {
                                    q = q + j;
                                    found = true;
                                    break;
                                }
                            }
                        }
                        if (found) {
                            break;
                        }
                        pb >>>= 5;
                        q = (int) ((q * 5L + 1 + pb) & newMask);
                    }
                    newKeys[q] = keys[s];
                    newHashes[q] = h;
                }
                keys = newKeys;
                hashes = newHashes;
                mask = newMask;
            }
        }
        List<double[]> out = new ArrayList<>();
        for (double[] k : keys) {
            if (k != null) {
                out.add(k);
            }
        }
        return out;
    }

    /** Orientation order exactly as the first engine produced it (equally rated ones in its table order). */
    static List<double[]> v1Orientations(ItemType it) {
        double l = it.length;
        double w = it.width;
        double h = it.height;
        String mode = it.rotationMode();
        List<double[]> entered = new ArrayList<>();
        if (mode.equals("any")) {
            entered.add(new double[] {l, w, h});
            entered.add(new double[] {l, h, w});
            entered.add(new double[] {w, l, h});
            entered.add(new double[] {w, h, l});
            entered.add(new double[] {h, l, w});
            entered.add(new double[] {h, w, l});
        } else if (mode.equals("upright")) {
            entered.add(new double[] {l, w, h});
            entered.add(new double[] {w, l, h});
        } else {
            entered.add(new double[] {l, w, h});
        }
        List<double[]> dims = tableOrder(entered);
        dims.sort((a, b) -> {
            int c = Models.cmp(a[2], b[2]);
            return c != 0 ? c : Models.cmp(-a[0] * a[1], -b[0] * b[1]);
        });
        return dims;
    }

    // -------------------------------------------------------------------------- one pass
    /** Thickness of the index slabs: about the middle size of the freight. */
    public static double slabSize(List<ItemType> items) {
        List<double[]> mids = new ArrayList<>();
        for (ItemType it : items) {
            if (it.quantity > 0) {
                mids.add(new double[] {dims(it)[1], it.quantity});
            }
        }
        if (mids.isEmpty()) {
            return 100.0;
        }
        mids.sort(Packer::compareKeys);
        long total = 0;
        for (double[] m : mids) {
            total += (long) m[1];
        }
        double half = total / 2.0;
        long seen = 0;
        double size = mids.get(mids.size() - 1)[0];
        for (double[] m : mids) {
            seen += (long) m[1];
            if (seen >= half) {
                size = m[0];
                break;
            }
        }
        double atLeast = size > 30.0 ? size : 30.0;
        return atLeast < 200.0 ? atLeast : 200.0;
    }

    /** The place of a line in the loading order of a variant. */
    private static final class SortKey {
        double negStop;
        double groupVolume;
        String groupName;
        int negPriority;
        int zoned;
        double zoneStart;
        int longRank;
        boolean carriesNothing;
        double[] strategy;
    }

    private static List<PackerCtx> sorted(List<PackerCtx> ctxs, Variant variant) {
        Ordering key = STRATEGIES.get(variant.ordering());
        if (key == null) {
            throw new IllegalArgumentException(Models.quoted(variant.ordering()));
        }
        Map<PackerCtx, SortKey> keys = new HashMap<>();
        for (PackerCtx c : ctxs) {
            ItemType it = c.item;
            SortKey k = new SortKey();
            k.longRank = variant.longFirst() && "long".equals(it.freightType) ? 0 : 1;
            // Freight that can carry nothing goes last so it ends up on top / near the doors.
            k.carriesNothing = it.topLoadLimit() <= 0 || "top".equals(it.placement);
            // freight tied to a loading zone goes in first, the zone nearest the front wall first
            k.zoned = c.hasZone ? 0 : 1;
            k.zoneStart = c.hasZone ? c.zone0 : 0.0;
            k.negPriority = -it.priority;
            k.strategy = key.key(it);
            k.groupVolume = c.groupVolume;
            k.groupName = c.groupName;
            k.negStop = -c.stop;        // last stop first; freight without a stop goes in deepest
            keys.put(c, k);
        }
        final boolean byStop = variant.byStop();
        final boolean byGroup = variant.byGroup();
        List<PackerCtx> out = new ArrayList<>(ctxs);
        out.sort((ca, cb) -> {
            SortKey a = keys.get(ca);
            SortKey b = keys.get(cb);
            int c;
            if (byStop) {
                c = Models.cmp(a.negStop, b.negStop);
                if (c != 0) {
                    return c;
                }
            }
            if (byGroup) {
                c = Models.cmp(a.groupVolume, b.groupVolume);
                if (c != 0) {
                    return c;
                }
                c = Models.compareText(a.groupName, b.groupName);
                if (c != 0) {
                    return c;
                }
            }
            c = Integer.compare(a.negPriority, b.negPriority);
            if (c != 0) {
                return c;
            }
            c = Integer.compare(a.zoned, b.zoned);
            if (c != 0) {
                return c;
            }
            c = Models.cmp(a.zoneStart, b.zoneStart);
            if (c != 0) {
                return c;
            }
            c = Integer.compare(a.longRank, b.longRank);
            if (c != 0) {
                return c;
            }
            c = Boolean.compare(a.carriesNothing, b.carriesNothing);
            if (c != 0) {
                return c;
            }
            return compareKeys(a.strategy, b.strategy);
        });
        return out;
    }

    /** A line and the number of one of its units. */
    record CtxUnit(PackerCtx ctx, int unit) {
    }

    /** Loading order of the units for an item-driven pass. */
    static List<CtxUnit> orderUnits(List<PackerCtx> ctxs, Variant variant) {
        List<CtxUnit> out = new ArrayList<>();
        for (PackerCtx c : sorted(ctxs, variant)) {
            for (int n = 1; n <= c.item.quantity; n++) {
                out.add(new CtxUnit(c, n));
            }
        }
        return out;
    }

    /** Item lines in order of preference, split into groups that are loaded one after another. */
    static List<List<PackerCtx>> groups(List<PackerCtx> ctxs, Variant variant) {
        List<List<PackerCtx>> groups = new ArrayList<>();
        for (PackerCtx c : sorted(ctxs, variant)) {
            boolean together = false;
            if (!groups.isEmpty()) {
                PackerCtx f = groups.get(groups.size() - 1).get(0);
                together = (!variant.byStop() || -f.stop == -c.stop)
                        && (!variant.strictPriority() || f.item.priority == c.item.priority)
                        && (!variant.byGroup() || (f.groupVolume == c.groupVolume && f.groupName.equals(c.groupName)));
            }
            if (together) {
                groups.get(groups.size() - 1).add(c);
            } else {
                List<PackerCtx> g = new ArrayList<>();
                g.add(c);
                groups.add(g);
            }
        }
        return groups;
    }

    private record LeftUnit(PackerCtx ctx, int unit, String reason) {
    }

    public static PackResult runVariant(Truck truck, List<ItemType> items, PackOptions opts, Variant variant) {
        return runVariant(truck, items, opts, variant, null, null, null);
    }

    public static PackResult runVariant(Truck truck, List<ItemType> items, PackOptions opts, Variant variant,
                                        Double slab, Double deadline) {
        return runVariant(truck, items, opts, variant, slab, deadline, null);
    }

    /**
     * Run one constructive pass and return its plan.
     *
     * <p>{@code standing} is freight that is already in place and is not moved: the pass loads the
     * quantities in {@code items} around and after it. Its placements come first in the result.
     *
     * @param slab     thickness of the index slabs; null: chosen from the freight
     * @param deadline moment on the {@link Py#perfCounter()} clock after which nothing more is tried; null: no limit
     */
    public static PackResult runVariant(Truck truck, List<ItemType> items, PackOptions opts, Variant variant,
                                        Double slab, Double deadline, List<Placement> standing) {
        List<PackerCtx> ctxs = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i).quantity > 0) {
                ctxs.add(new PackerCtx(items.get(i), i, truck, variant.orient(), opts));
            }
        }
        Map<String, Double> volumes = new HashMap<>();
        for (PackerCtx c : ctxs) {
            String g = c.item.group;
            if (g != null && !g.isEmpty()) {
                volumes.put(g, volumes.getOrDefault(g, 0.0) + c.item.volume() * c.item.quantity);
            }
        }
        for (PackerCtx c : ctxs) {
            String g = c.item.group;
            if (g != null && !g.isEmpty()) {
                c.groupVolume = volumes.get(g);
                c.groupName = g;
            }
        }
        boolean sameSku = false;
        for (ItemType it : items) {
            if (it.sameSkuStack) {
                sameSku = true;
                break;
            }
        }
        if (sameSku) {
            // where a unit may stand then depends on which item it is, not only on its shape
            for (PackerCtx c : ctxs) {
                c.sig.add("#");
                c.sig.add(c.item.itemId);
            }
        }
        boolean hasStanding = standing != null && !standing.isEmpty();
        boolean limits = false;
        for (PackerCtx c : ctxs) {
            if (c.cap < INF) {
                limits = true;
                break;
            }
        }
        if (!limits && standing != null) {
            for (Placement p : standing) {
                if (items.get(p.line).topLoadLimit() < INF) {
                    limits = true;
                    break;
                }
            }
        }
        Double cap = null;
        if (variant.heightCap() < 1.0) {
            double tallest = 0.0;
            boolean first = true;
            for (PackerCtx c : ctxs) {
                if (c.orients.length == 0) {
                    continue;
                }
                double lowest = c.orients[0][2];
                for (double[] d : c.orients) {
                    if (d[2] < lowest) {
                        lowest = d[2];
                    }
                }
                if (first || lowest > tallest) {
                    tallest = lowest;
                    first = false;
                }
            }
            double share = truck.height * variant.heightCap();
            cap = tallest > share ? tallest : share;
        }
        double slabUsed = slab != null && slab != 0.0 ? slab : slabSize(items);
        PackPass packer = new PackPass(truck, opts, slabUsed, cap, limits, "v1".equals(variant.orient()));
        // Freight that is already in place (`standing`): its lines are in `items` with the
        // quantity still to be loaded, and its units are numbered from 1.
        int[] firstUnit = new int[items.size()];
        if (hasStanding) {
            Map<Integer, PackerCtx> byLine = new HashMap<>();
            for (PackerCtx c : ctxs) {
                byLine.put(c.line, c);
            }
            for (Placement p : standing) {
                PackerCtx c = byLine.get(p.line);
                if (c == null) {
                    c = new PackerCtx(items.get(p.line), p.line, truck, variant.orient(), opts);
                    byLine.put(p.line, c);
                }
                packer.preload(c, p.unit, p.x, p.y, p.z, p.l, p.w, p.h);
                if (p.unit > firstUnit[p.line]) {
                    firstUnit[p.line] = p.unit;
                }
            }
        }

        List<LeftUnit> left = new ArrayList<>();
        boolean timedOut = false;
        if ("points".equals(variant.fill())) {
            int[] remaining = new int[items.size()];
            for (PackerCtx c : ctxs) {
                remaining[c.line] = c.item.quantity;
            }
            for (List<PackerCtx> group : groups(ctxs, variant)) {
                if (deadline != null && Py.perfCounter() > deadline) {
                    timedOut = true;
                    break;
                }
                packer.fillPoints(group, remaining, firstUnit);
            }
            for (PackerCtx c : sorted(ctxs, variant)) {
                int done = c.item.quantity - remaining[c.line];
                String why = timedOut ? "time"
                        : c.problem != null ? c.problem : (packer.keptApart(c) ? "segregation" : "space");
                for (int unit = done + 1; unit <= c.item.quantity; unit++) {
                    left.add(new LeftUnit(c, unit + firstUnit[c.line], why));
                }
            }
        } else {
            int n = 0;
            for (CtxUnit cu : orderUnits(ctxs, variant)) {
                PackerCtx ctx = cu.ctx();
                int unit = cu.unit() + firstUnit[ctx.line];
                if (deadline != null && (n & 63) == 0 && Py.perfCounter() > deadline) {
                    timedOut = true;
                }
                n++;
                if (timedOut) {
                    left.add(new LeftUnit(ctx, unit, "time"));
                    continue;
                }
                if (packer.tryPlace(ctx, unit) == null) {
                    left.add(new LeftUnit(ctx, unit, packer.reason));
                }
            }
        }

        // Freight placed later creates new surfaces: give what was left behind another chance.
        for (int round = 0; round < 3; round++) {
            if (timedOut || left.isEmpty()) {
                break;
            }
            boolean progress = false;
            List<LeftUnit> still = new ArrayList<>();
            for (LeftUnit u : left) {
                if (u.reason().equals("size") || u.reason().equals("door")) {
                    still.add(u);
                } else if (packer.tryPlace(u.ctx(), u.unit()) == null) {
                    still.add(new LeftUnit(u.ctx(), u.unit(), packer.reason));
                } else {
                    progress = true;
                }
            }
            left = still;
            if (!progress) {
                break;
            }
        }

        PackResult res = new PackResult(truck, packer.placed, variant.label(), opts.mode);
        int units = 0;
        Models.Sum volume = new Models.Sum();
        for (PackerCtx c : ctxs) {
            units += c.item.quantity;
            volume.add(c.item.volume() * c.item.quantity);
        }
        Models.Sum standingVolume = new Models.Sum();
        if (standing != null) {
            for (Placement p : standing) {
                standingVolume.add(p.l * p.w * p.h);
            }
        }
        res.totalUnits = units + (standing == null ? 0 : standing.size());
        res.totalVolume = volume.value() + standingVolume.value();
        Map<Integer, Map<String, Integer>> counts = new TreeMap<>();
        for (LeftUnit u : left) {
            Map<String, Integer> byReason = counts.computeIfAbsent(u.ctx().line, k -> new LinkedHashMap<>());
            byReason.merge(u.reason(), 1, Integer::sum);
        }
        for (Map.Entry<Integer, Map<String, Integer>> e : counts.entrySet()) {
            int line = e.getKey();
            int total = 0;
            String reason = null;
            int most = 0;
            for (Map.Entry<String, Integer> r : e.getValue().entrySet()) {
                total += r.getValue();
                if (reason == null || r.getValue() > most) {
                    reason = r.getKey();
                    most = r.getValue();
                }
            }
            res.unplaced.add(new PackResult.Left(items.get(line), total));
            res.unplacedDetail.add(new Unplaced(line, items.get(line), total, reason));
        }
        return res;
    }

    // ------------------------------------------------------------- entry point of the first version, kept working
    public static PackResult pack(Truck truck, List<ItemType> items) {
        return Optimizer.pack(truck, items, null, null);
    }

    public static PackResult pack(Truck truck, List<ItemType> items, List<String> strategies) {
        return Optimizer.pack(truck, items, strategies, null);
    }

    /** Try several orderings and return the best plan (see {@link Optimizer#optimize}). */
    public static PackResult pack(Truck truck, List<ItemType> items, List<String> strategies, PackOptions options) {
        return Optimizer.pack(truck, items, strategies, options);
    }

    /** An item and the number of one of its units. */
    public record ItemUnit(ItemType item, int unit) {
    }

    /** Units in loading order for a sort key, the way the first engine version ordered them. */
    static List<ItemUnit> expand(List<ItemType> items, Ordering key) {
        List<ItemType> ordered = new ArrayList<>(items);
        ordered.sort((a, b) -> {
            int c = Integer.compare(-a.priority, -b.priority);
            if (c != 0) {
                return c;
            }
            c = Boolean.compare(!a.stackable, !b.stackable);
            if (c != 0) {
                return c;
            }
            return compareKeys(key.key(a), key.key(b));
        });
        List<ItemUnit> out = new ArrayList<>();
        for (ItemType it : ordered) {
            for (int n = 1; n <= it.quantity; n++) {
                out.add(new ItemUnit(it, n));
            }
        }
        return out;
    }
}
