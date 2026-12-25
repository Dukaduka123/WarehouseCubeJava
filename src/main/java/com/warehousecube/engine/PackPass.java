package com.warehousecube.engine;

import com.warehousecube.util.Py;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** State of one pass: what is loaded, where the free corners are. */
final class PackPass {
    /** Outcome of testing one position. */
    static final int OK = 0;
    /** Can never become possible (more freight only makes it worse). */
    static final int PERM = 1;
    /** Not possible now, but freight placed later could change that (e.g. more support). */
    static final int FIX = 2;
    /** Out of the loader's reach; a position nearer the doors may still work. */
    static final int REACH = 3;
    /** Too close to freight it must keep a distance from; further toward the doors may work. */
    static final int APART = 4;

    private static final double EPS = Models.EPS;
    private static final double INF = Models.INF;

    /** The boxes that reach into one slab of the trailer: six coordinates and the box index each. */
    private static final class Slab {
        double[] d = new double[48];
        int[] idx = new int[8];
        int n;

        void add(double x, double y, double z, double x2, double y2, double z2, int i) {
            if (n == idx.length) {
                idx = Arrays.copyOf(idx, n * 2);
                d = Arrays.copyOf(d, n * 12);
            }
            int o = n * 6;
            d[o] = x;
            d[o + 1] = y;
            d[o + 2] = z;
            d[o + 3] = x2;
            d[o + 4] = y2;
            d[o + 5] = z2;
            idx[n++] = i;
        }
    }

    /** What was last noted for a (corner, shape) pair: a table of whole numbers by a whole-number key. */
    private static final class Memo {
        private long[] keys = new long[1024];
        private int[] values = new int[1024];
        private boolean[] used = new boolean[1024];
        private int size;

        private static int slot(long key, int mask) {
            long h = key * 0x9E3779B97F4A7C15L;
            return (int) (h >>> 40) & mask;
        }

        /** The value noted for the key, or {@code otherwise}. */
        int get(long key, int otherwise) {
            int mask = keys.length - 1;
            int i = slot(key, mask);
            while (used[i]) {
                if (keys[i] == key) {
                    return values[i];
                }
                i = (i + 1) & mask;
            }
            return otherwise;
        }

        void put(long key, int value) {
            if (size * 2 >= keys.length) {
                long[] oldKeys = keys;
                int[] oldValues = values;
                boolean[] oldUsed = used;
                keys = new long[oldKeys.length * 2];
                values = new int[oldKeys.length * 2];
                used = new boolean[oldKeys.length * 2];
                size = 0;
                for (int k = 0; k < oldKeys.length; k++) {
                    if (oldUsed[k]) {
                        put(oldKeys[k], oldValues[k]);
                    }
                }
            }
            int mask = keys.length - 1;
            int i = slot(key, mask);
            while (used[i]) {
                if (keys[i] == key) {
                    values[i] = value;
                    return;
                }
                i = (i + 1) & mask;
            }
            used[i] = true;
            keys[i] = key;
            values[i] = value;
            size++;
        }
    }

    /** A rounded corner position, to recognise corners that were already entered. */
    private record Corner(double x, double y, double z) {
        static Corner of(double x, double y, double z) {
            return new Corner(Py.round(x, 4) + 0.0, Py.round(y, 4) + 0.0, Py.round(z, 4) + 0.0);
        }
    }

    final Truck truck;
    final boolean v1Points;
    final double L;
    final double W;
    final double H;
    final double capH;
    final double maxWeight;
    final boolean hasFloorLimit;
    final double floorLimit;
    final double minSupport;
    final boolean centered;
    final boolean access;
    /** Reach and stop order describe the loading sequence, so they need the access rule. */
    final boolean hasReach;
    final double reach;
    final double walk;
    final boolean hasGuard;
    final double guard;
    final boolean stopRule;
    boolean limits;

    /**
     * Spatial index: slabs across the trailer, {@code S} cm thick. Every box is listed in each
     * slab it reaches into.
     */
    final double S;
    private final Slab[] slabs;
    private final Slab[] floor;          // boxes standing on the floor
    int maxSlab = -1;
    private final int[] slabVer;         // how many boxes each slab has received

    private double[] box = new double[6 * 64];   // (x, y, z, x2, y2, z2)
    private int nbox;
    private int[] bSlab0 = new int[64];          // first slab of each box
    private double[] bWeight = new double[64];
    private double[] bCap = new double[64];      // kg it may carry
    private double[] bTiers = new double[64];    // how many more tiers may go on top of it
    private double[] bLoad = new double[64];     // kg resting on it now
    private int[][] bSupIdx = new int[64][];     // what it rests on: index ...
    private double[][] bSupShare = new double[64][];   // ... and share of its weight
    private double[] bStop = new double[64];
    private double[] bMinstop = new double[64];  // earliest stop of it and everything underneath
    final List<Placement> placed = new ArrayList<>();
    // ---- stacking, segregation and zone rules
    final PackOptions opts;
    private String[] bCat = new String[64];      // category of each box
    private String[] bItem = new String[64];     // item id of each box
    private boolean[] bSame = new boolean[64];   // stacked with its own kind only
    private double[] bCeil = new double[64];     // highest point anything resting on it may reach
    final Set<String> cats = new HashSet<>();    // categories on the trailer
    private final Map<String, int[]> catBoxes = new HashMap<>();
    private final Map<String, Integer> catCount = new HashMap<>();
    private final boolean matrix;
    private final Map<PackOptions.StackKey, Boolean> stackOk = new HashMap<>();

    // Free corners, kept sorted: (x, z, y, id) = front first, then low, then left.
    private double[] ptX = new double[256];
    private double[] ptZ = new double[256];
    private double[] ptY = new double[256];
    private int[] ptId = new int[256];
    private int npts;
    private final Set<Corner> ptSeen = new HashSet<>();
    private int nextPid = 1;

    double weight;
    int version;                         // counts placements
    private final Map<List<Object>, Integer> sigIds = new HashMap<>();
    private final List<BitSet> dead = new ArrayList<>();     // corners an item shape can never use
    private int[] failVersion = new int[16];                 // shape failed everywhere at this version
    double minStopPlaced = INF;
    String reason = "space";
    private double stand;
    private double apartX;

    // what the last accepted test found: what the unit rests on, contact area, support share, reach
    private int[] evalIdx = new int[16];
    private double[] evalArea = new double[16];
    private int evalN;
    private double evalAreaSum;
    private double evalRatio = 1.0;
    private double evalReach;
    private int[] sup = new int[16];

    // weight a unit adds to everything below it
    private boolean deltaSet;
    private int[] deltaIdx = new int[16];
    private int deltaN;
    private double[] deltaVal = new double[64];
    private int[] deltaMark = new int[64];
    private int deltaRound;
    private double[] heapKey = new double[16];
    private int[] heapBox = new int[16];
    private int heapN;

    // ---- structures built into the trailer. Solid ones are boxes like freight (they come
    // first, so box index = placement index + nfix); areas to keep clear are only tested.
    private boolean[] bDeck = new boolean[64];   // the top of the box is a floor
    int nfix;
    boolean anyDeck;
    private final double[] keepClear;

    PackPass(Truck truck, PackOptions opts, double slab, Double heightCap, boolean limits, boolean v1Points) {
        this.truck = truck;
        this.v1Points = v1Points;
        this.L = truck.length;
        this.W = truck.width;
        this.H = truck.height;
        this.capH = heightCap != null && heightCap != 0.0 ? (heightCap < H ? heightCap : H) : H;
        this.maxWeight = truck.maxWeight;
        this.hasFloorLimit = truck.floorLoadLimit != null;
        this.floorLimit = hasFloorLimit ? truck.floorLoadLimit : 0.0;
        this.minSupport = opts.minSupport;
        this.centered = opts.requireCenteredSupport;
        this.access = opts.enforceAccess;
        this.hasReach = opts.enforceAccess && opts.reachLimit != null;
        this.reach = hasReach ? opts.reachLimit : 0.0;
        this.walk = opts.walkWidth;
        this.hasGuard = opts.weightGuardRatio != null;
        this.guard = hasGuard ? opts.weightGuardRatio : 0.0;
        this.stopRule = opts.stopOrder() && opts.enforceAccess;
        this.limits = limits || hasFloorLimit;

        this.S = slab;
        int n = (int) (L / slab) + 2;
        slabs = new Slab[n];
        floor = new Slab[n];
        for (int k = 0; k < n; k++) {
            slabs[k] = new Slab();
            floor[k] = new Slab();
        }
        slabVer = new int[n];

        this.opts = opts;
        this.matrix = !opts.stackMatrix.isEmpty();

        ptX[0] = 0.0;
        ptZ[0] = 0.0;
        ptY[0] = 0.0;
        ptId[0] = 0;
        npts = 1;
        ptSeen.add(new Corner(0.0, 0.0, 0.0));
        // every loading zone starts with a corner of its own on the floor
        List<PackOptions.Span> spans = new ArrayList<>(opts.zones.values());
        spans.sort((a, b) -> {
            int c = Models.cmp(a.from(), b.from());
            return c != 0 ? c : Models.cmp(a.to(), b.to());
        });
        for (PackOptions.Span span : spans) {
            double start = span.from();
            Corner key = new Corner(Py.round(start, 4) + 0.0, 0.0, 0.0);
            if (0 < start && start < L - EPS && !ptSeen.contains(key)) {
                ptSeen.add(key);
                insertPoint(start, 0.0, 0.0, nextPid);
                nextPid++;
            }
        }

        List<Obstacle> clear = new ArrayList<>();
        for (Obstacle o : truck.obstacles) {
            if (!o.solid()) {
                clear.add(o);
            }
        }
        keepClear = new double[clear.size() * 6];
        for (int k = 0; k < clear.size(); k++) {
            Obstacle o = clear.get(k);
            keepClear[k * 6] = o.x();
            keepClear[k * 6 + 1] = o.y();
            keepClear[k * 6 + 2] = o.z();
            keepClear[k * 6 + 3] = o.x2();
            keepClear[k * 6 + 4] = o.y2();
            keepClear[k * 6 + 5] = o.z2();
        }
        for (Obstacle o : truck.obstacles) {
            if (o.solid()) {
                fix(o);
            }
        }
    }

    private void growBoxes() {
        if (nbox < bSlab0.length) {
            return;
        }
        int n = nbox * 2;
        box = Arrays.copyOf(box, n * 6);
        bSlab0 = Arrays.copyOf(bSlab0, n);
        bWeight = Arrays.copyOf(bWeight, n);
        bCap = Arrays.copyOf(bCap, n);
        bTiers = Arrays.copyOf(bTiers, n);
        bLoad = Arrays.copyOf(bLoad, n);
        bSupIdx = Arrays.copyOf(bSupIdx, n);
        bSupShare = Arrays.copyOf(bSupShare, n);
        bStop = Arrays.copyOf(bStop, n);
        bMinstop = Arrays.copyOf(bMinstop, n);
        bCat = Arrays.copyOf(bCat, n);
        bItem = Arrays.copyOf(bItem, n);
        bSame = Arrays.copyOf(bSame, n);
        bCeil = Arrays.copyOf(bCeil, n);
        bDeck = Arrays.copyOf(bDeck, n);
        deltaVal = Arrays.copyOf(deltaVal, n);
        deltaMark = Arrays.copyOf(deltaMark, n);
    }

    /** Enter a built-in structure as a box that is never moved, weighed or unloaded. */
    private void fix(Obstacle o) {
        growBoxes();
        int i = nbox;
        double x = o.x();
        double y = o.y();
        double z = o.z();
        double x2 = o.x2();
        double y2 = o.y2();
        double z2 = o.z2();
        int k0 = (int) (x / S);
        int k1 = Math.min((int) ((x2 - EPS) / S), slabs.length - 1);
        boolean raised = o.deck() && o.bears();
        for (int k = k0; k <= k1; k++) {
            int at = k < 0 ? k + slabs.length : k;
            slabs[at].add(x, y, z, x2, y2, z2, i);
            slabVer[at]++;
            if (z <= EPS && !raised) {
                floor[at].add(x, y, z, x2, y2, z2, i);    // a raised floor can be stood on: it is not in the loader's way
            }
        }
        if (k1 > maxSlab) {
            maxSlab = k1;
        }
        int o6 = i * 6;
        box[o6] = x;
        box[o6 + 1] = y;
        box[o6 + 2] = z;
        box[o6 + 3] = x2;
        box[o6 + 4] = y2;
        box[o6 + 5] = z2;
        bSlab0[i] = k0;
        bWeight[i] = 0.0;
        bCap[i] = o.bears() ? (o.maxLoad() == null ? INF : o.maxLoad()) : 0.0;
        bTiers[i] = INF;
        bLoad[i] = 0.0;
        bSupIdx[i] = null;
        bSupShare[i] = null;
        bStop[i] = INF;
        bMinstop[i] = INF;
        bCat[i] = "";
        bItem[i] = "";
        bSame[i] = false;
        bCeil[i] = INF;
        bDeck[i] = raised;
        nbox++;
        nfix++;
        if (raised) {
            anyDeck = true;
        }
        if (o.bears() && o.maxLoad() != null) {
            limits = true;
        }
        updatePoints(x, y, z, x2, y2, z2, o.bears());
    }

    // ------------------------------------------------------------------ testing a position
    int check(double x, double y, double z, double l, double w, double h, PackerCtx ctx) {
        double x2 = x + l;
        double y2 = y + w;
        double z2 = z + h;
        if (x2 > L + EPS || y2 > W + EPS || z2 > capH + EPS) {
            return PERM;
        }
        if (ctx.hasZone && (x < ctx.zone0 - EPS || x2 > ctx.zone1 + EPS)) {
            return PERM;
        }
        if (ctx.hasHmax && z2 > ctx.hmax + EPS) {
            return PERM;
        }
        if (ctx.placement != PackerCtx.ANYWHERE) {
            // floor-only freight is not stacked; upper-layer freight is not set on the floor.
            // Above the floor it depends on whether the spot is a raised floor: decided below.
            if (z <= EPS) {
                if (ctx.placement == PackerCtx.TOP) {
                    return PERM;
                }
            } else if (!anyDeck && ctx.placement == PackerCtx.FLOOR) {
                return PERM;
            }
        }
        final double[] kc6 = keepClear;
        for (int o = 0; o < kc6.length; o += 6) {
            if (kc6[o] < x2 - EPS && kc6[o + 3] > x + EPS && kc6[o + 1] < y2 - EPS && kc6[o + 4] > y + EPS
                    && kc6[o + 2] < z2 - EPS && kc6[o + 5] > z + EPS) {
                return PERM;        // reaches into an area that must stay clear
            }
        }
        final double xe = x + EPS;
        final double ye = y + EPS;
        final double ze = z + EPS;
        final double x2e = x2 - EPS;
        final double y2e = y2 - EPS;
        final double z2e = z2 - EPS;
        final int k0 = (int) (x / S);
        final int k1 = (int) (x2e / S);
        final int last = maxSlab;
        final int kc = k1 < last ? k1 : last;
        final boolean access = this.access;
        final Slab[] slabs = this.slabs;
        final boolean stacked = z > EPS;
        int nsup = 0;
        if (stacked) {
            final int[] slab0 = bSlab0;
            final double zlo = z - EPS;
            for (int k = k0; k <= kc; k++) {
                final Slab s = slabs[k];
                final double[] d = s.d;
                final int n6 = s.n * 6;
                for (int o = 0; o < n6; o += 6) {
                    if (d[o + 1] < y2e && d[o + 4] > ye && d[o + 2] < z2e) {
                        final double bz2 = d[o + 5];
                        if (bz2 > ze) {
                            // shares height with the item: in the way, or between it and the doors
                            if (d[o + 3] > xe && (access || d[o] < x2e)) {
                                return PERM;
                            }
                        } else if (bz2 > zlo && d[o] < x2e && d[o + 3] > xe) {
                            // its top is at the item's base: it helps to hold the item up
                            final int bi = s.idx[o / 6];
                            final int s0 = slab0[bi];
                            if ((s0 > k0 ? s0 : k0) == k) {
                                if (nsup == sup.length) {
                                    sup = Arrays.copyOf(sup, nsup * 2);
                                }
                                sup[nsup++] = bi;
                            }
                        }
                    }
                }
            }
        } else {
            for (int k = k0; k <= kc; k++) {
                final Slab s = slabs[k];
                final double[] d = s.d;
                final int n6 = s.n * 6;
                for (int o = 0; o < n6; o += 6) {
                    if (d[o + 1] < y2e && d[o + 4] > ye && d[o + 2] < z2e && d[o + 3] > xe && (access || d[o] < x2e)) {
                        return PERM;
                    }
                }
            }
        }
        if (access) {
            // nothing loaded earlier may stand between the item and the doors
            for (int k = kc + 1; k <= last; k++) {
                final Slab s = slabs[k];
                final double[] d = s.d;
                final int n6 = s.n * 6;
                for (int o = 0; o < n6; o += 6) {
                    if (d[o + 1] < y2e && d[o + 4] > ye && d[o + 2] < z2e && d[o + 5] > ze) {
                        return PERM;
                    }
                }
            }
        }

        int nparts = 0;
        double area = 0.0;
        double ratio = 1.0;
        deltaSet = false;
        final double wt = ctx.weight;
        if (stacked) {
            if (nsup == 0) {
                return FIX;
            }
            final double[] box = this.box;
            final double[] caps = bCap;
            final double[] tiers = bTiers;
            final double[] bw = bWeight;
            final double[] ceil = bCeil;
            final boolean[] same = bSame;
            final String[] ids = bItem;
            final String itemId = ctx.item.itemId;
            final int nfix = this.nfix;
            double sx1 = INF;
            double sy1 = INF;
            double sx2 = -INF;
            double sy2 = -INF;
            if (evalIdx.length < nsup) {
                evalIdx = new int[nsup * 2];
                evalArea = new double[nsup * 2];
            }
            for (int q = 0; q < nsup; q++) {
                final int bi = sup[q];
                final int o = bi * 6;
                final double bx = box[o];
                final double by = box[o + 1];
                final double bx2 = box[o + 3];
                final double by2 = box[o + 4];
                final double ox1 = bx > x ? bx : x;
                final double ox2 = bx2 < x2 ? bx2 : x2;
                final double oy1 = by > y ? by : y;
                final double oy2 = by2 < y2 ? by2 : y2;
                final double a = (ox2 - ox1) * (oy2 - oy1);
                if (a <= 0) {
                    continue;
                }
                if (caps[bi] <= 0 || tiers[bi] < 1) {
                    return PERM;            // nothing may be put on it
                }
                if (z2 > ceil[bi] + EPS) {
                    return PERM;            // the stack would rise above what the freight below allows
                }
                if (bi >= nfix && (ctx.same || same[bi]) && !ids[bi].equals(itemId)) {
                    return PERM;            // stacked with its own kind only
                }
                if (matrix && bi >= nfix && !mayStack(bCat[bi], ctx.category)) {
                    return PERM;            // this category may not rest on that one
                }
                if (hasGuard && wt > 0 && bw[bi] > 0 && wt > guard * bw[bi] + EPS) {
                    return PERM;            // too heavy for what it would stand on
                }
                area += a;
                evalIdx[nparts] = bi;
                evalArea[nparts] = a;
                nparts++;
                if (ox1 < sx1) {
                    sx1 = ox1;
                }
                if (ox2 > sx2) {
                    sx2 = ox2;
                }
                if (oy1 < sy1) {
                    sy1 = oy1;
                }
                if (oy2 > sy2) {
                    sy2 = oy2;
                }
            }
            final double base = l * w;
            if (area < ctx.minSupport * base - EPS) {
                return FIX;
            }
            if (anyDeck && ctx.placement != PackerCtx.ANYWHERE) {
                final boolean[] deck = bDeck;
                boolean grounded = true;
                for (int q = 0; q < nparts; q++) {
                    if (!deck[evalIdx[q]]) {
                        grounded = false;
                        break;
                    }
                }
                if (grounded != (ctx.placement == PackerCtx.FLOOR)) {
                    return PERM;        // floor-only freight stands on a floor, upper-layer freight on freight
                }
            }
            if (centered) {
                final double cx = x + l / 2;
                final double cy = y + w / 2;
                if (cx < sx1 + 0.1 * l - EPS || cx > sx2 - 0.1 * l + EPS
                        || cy < sy1 + 0.1 * w - EPS || cy > sy2 - 0.1 * w + EPS) {
                    return FIX;
                }
            }
            if (stopRule) {
                final double[] ms = bMinstop;
                final double stop = ctx.stop;
                for (int q = 0; q < nparts; q++) {
                    if (ms[evalIdx[q]] < stop) {
                        return PERM;        // would sit on freight that comes off first
                    }
                }
            }
            if (limits && wt > 0 && !bearingOk(nparts, area, wt)) {
                return FIX;
            }
            ratio = area < base ? area / base : 1.0;
        } else if (hasFloorLimit && wt > 0) {
            if (wt / (l * w / 1e4) > floorLimit + EPS) {
                return PERM;
            }
        }

        if (ctx.distCats.length > 0) {
            // clear space to freight it must be kept apart from, along the trailer or across it
            final double[] box = this.box;
            double clear = -1.0;
            for (int c = 0; c < ctx.distCats.length; c++) {
                final double dd = ctx.distGap[c];
                final int[] list = catBoxes.get(ctx.distCats[c]);
                if (list == null) {
                    continue;
                }
                final int count = catCount.get(ctx.distCats[c]);
                for (int q = 0; q < count; q++) {
                    final int o = list[q] * 6;
                    final double bx = box[o];
                    final double by = box[o + 1];
                    final double bx2 = box[o + 3];
                    final double by2 = box[o + 4];
                    final double gx = bx > x2 ? bx - x2 : x - bx2;
                    final double gy = by > y2 ? by - y2 : y - by2;
                    if (gx < dd - EPS && gy < dd - EPS && bx2 + dd > clear) {
                        clear = bx2 + dd;
                    }
                }
            }
            if (clear >= 0) {
                apartX = clear;       // the nearest spot toward the doors that keeps the distance
                return APART;
            }
        }

        if (stopRule && minStopPlaced < ctx.stop) {
            // With a clear path, everything sharing this cross-section stands behind the item.
            // Freight for an earlier stop there would be boxed in by it.
            final double[] st = bStop;
            final double stop = ctx.stop;
            final double[] box = this.box;
            for (int i = nbox - 1; i >= 0; i--) {
                if (st[i] < stop) {
                    final int o = i * 6;
                    if (box[o + 1] < y2e && box[o + 4] > ye && box[o + 2] < z2e && box[o + 5] > ze) {
                        return PERM;
                    }
                }
            }
        }

        double stand = x2;
        if (hasReach) {
            // The loader stands on clear floor in front of the spot, in a lane at least
            // `walk` wide. Floor freight in that lane pushes the standing place toward the doors.
            double laneW = w > walk ? w : walk;
            if (laneW > W) {
                laneW = W;
            }
            double laneY = y + w / 2 - laneW / 2;
            if (laneY < 0) {
                laneY = 0.0;
            } else if (laneY > W - laneW) {
                laneY = W - laneW;
            }
            final double ly1 = laneY + EPS;
            final double ly2 = laneY + laneW - EPS;
            final Slab[] floor = this.floor;
            for (int k = k1; k <= last; k++) {
                final Slab s = floor[k];
                final double[] d = s.d;
                final int n6 = s.n * 6;
                for (int o = 0; o < n6; o += 6) {
                    if (d[o + 1] < ly2 && d[o + 4] > ly1 && d[o + 3] > stand) {
                        stand = d[o + 3];
                    }
                }
            }
            if (stand - x2 > reach + EPS) {
                this.stand = stand;
                return REACH;
            }
        }

        evalN = nparts;
        evalAreaSum = area;
        evalRatio = ratio;
        evalReach = stand - x2;
        return OK;
    }

    private boolean mayStack(String lower, String upper) {
        PackOptions.StackKey key = new PackOptions.StackKey(lower, upper);
        Boolean ok = stackOk.get(key);
        if (ok == null) {
            ok = opts.mayStack(lower, upper);
            stackOk.put(key, ok);
        }
        return ok;
    }

    /** Is freight on the trailer that this line may not travel with? */
    boolean keptApart(PackerCtx ctx) {
        if (ctx.apart.isEmpty()) {
            return false;
        }
        for (String c : ctx.apart) {
            if (cats.contains(c)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Put a unit where it already stands (freight that is on the trailer, or a plan that is being
     * added to). Nothing is checked: the position is a fact. What it rests on and the weight it
     * adds to the freight below are worked out, so that the rules hold for everything placed
     * afterwards.
     */
    Placement preload(PackerCtx ctx, int unit, double x, double y, double z, double l, double w, double h) {
        double x2 = x + l;
        double y2 = y + w;
        int nparts = 0;
        double area = 0.0;
        if (z > EPS) {
            int k0 = (int) (x / S);
            int k1 = Math.min((int) ((x2 - EPS) / S), maxSlab);
            for (int k = k0; k <= k1; k++) {
                Slab s = slabs[k];
                for (int e = 0; e < s.n; e++) {
                    int o = e * 6;
                    int bi = s.idx[e];
                    double bx = s.d[o];
                    double by = s.d[o + 1];
                    double bx2 = s.d[o + 3];
                    double by2 = s.d[o + 4];
                    double bz2 = s.d[o + 5];
                    boolean seen = false;
                    for (int q = 0; q < nparts; q++) {
                        if (evalIdx[q] == bi) {
                            seen = true;
                            break;
                        }
                    }
                    if (seen || Math.abs(bz2 - z) > 1e-4) {
                        continue;
                    }
                    double a = ((x2 < bx2 ? x2 : bx2) - (x > bx ? x : bx)) * ((y2 < by2 ? y2 : by2) - (y > by ? y : by));
                    if (bx < x2 - EPS && bx2 > x + EPS && by < y2 - EPS && by2 > y + EPS && a > 0) {
                        if (nparts == evalIdx.length) {
                            evalIdx = Arrays.copyOf(evalIdx, nparts * 2);
                            evalArea = Arrays.copyOf(evalArea, nparts * 2);
                        }
                        evalIdx[nparts] = bi;
                        evalArea[nparts] = a;
                        nparts++;
                        area += a;
                    }
                }
            }
        }
        deltaSet = false;
        if (nparts > 0 && ctx.weight > 0) {
            spread(nparts, area, ctx.weight);
        }
        double base = l * w;
        evalN = nparts;
        evalAreaSum = area;
        if (nparts > 0 && base != 0.0) {
            double r = area / base;
            evalRatio = r < 1.0 ? r : 1.0;
        } else {
            evalRatio = 1.0;
        }
        evalReach = 0.0;
        return commit(ctx, unit, x, y, z, l, w, h);
    }

    // ---- a small heap of boxes, highest first (ties: the box entered first)
    private void heapPush(double key, int bi) {
        if (heapN == heapKey.length) {
            heapKey = Arrays.copyOf(heapKey, heapN * 2);
            heapBox = Arrays.copyOf(heapBox, heapN * 2);
        }
        int i = heapN++;
        while (i > 0) {
            int parent = (i - 1) >> 1;
            if (heapKey[parent] < key || (heapKey[parent] == key && heapBox[parent] < bi)) {
                break;
            }
            heapKey[i] = heapKey[parent];
            heapBox[i] = heapBox[parent];
            i = parent;
        }
        heapKey[i] = key;
        heapBox[i] = bi;
    }

    private int heapPop() {
        int top = heapBox[0];
        heapN--;
        if (heapN > 0) {
            double key = heapKey[heapN];
            int bi = heapBox[heapN];
            int i = 0;
            while (true) {
                int child = 2 * i + 1;
                if (child >= heapN) {
                    break;
                }
                int right = child + 1;
                if (right < heapN && (heapKey[right] < heapKey[child]
                        || (heapKey[right] == heapKey[child] && heapBox[right] < heapBox[child]))) {
                    child = right;
                }
                if (key < heapKey[child] || (key == heapKey[child] && bi < heapBox[child])) {
                    break;
                }
                heapKey[i] = heapKey[child];
                heapBox[i] = heapBox[child];
                i = child;
            }
            heapKey[i] = key;
            heapBox[i] = bi;
        }
        return top;
    }

    private void deltaStart() {
        deltaRound++;
        deltaN = 0;
        heapN = 0;
    }

    /** Adds to the weight a box receives; a box met for the first time is queued. */
    private void deltaAdd(int j, double v) {
        if (deltaMark[j] == deltaRound) {
            deltaVal[j] += v;
        } else {
            deltaMark[j] = deltaRound;
            deltaVal[j] = v;
            if (deltaN == deltaIdx.length) {
                deltaIdx = Arrays.copyOf(deltaIdx, deltaN * 2);
            }
            deltaIdx[deltaN++] = j;
            heapPush(-box[j * 6 + 2], j);
        }
    }

    /** Work out the weight a unit adds to everything below it (no limits applied). */
    private void spread(int nparts, double area, double wt) {
        deltaStart();
        for (int q = 0; q < nparts; q++) {
            int bi = evalIdx[q];
            // a box listed once: its share by contact area
            deltaMark[bi] = deltaRound;
            deltaVal[bi] = wt * evalArea[q] / area;
            if (deltaN == deltaIdx.length) {
                deltaIdx = Arrays.copyOf(deltaIdx, deltaN * 2);
            }
            deltaIdx[deltaN++] = bi;
            heapPush(-box[bi * 6 + 2], bi);
        }
        while (heapN > 0) {
            int i = heapPop();
            int[] below = bSupIdx[i];
            if (below != null) {
                double[] share = bSupShare[i];
                for (int q = 0; q < below.length; q++) {
                    deltaAdd(below[q], deltaVal[i] * share[q]);
                }
            }
        }
        deltaSet = true;
    }

    /**
     * Would the freight underneath (and the floor) carry {@code wt} more kilograms?
     *
     * <p>The weight is shared between the items below in proportion to the contact area, and
     * passed on down the stack the same way.
     */
    private boolean bearingOk(int nparts, double area, double wt) {
        deltaStart();
        final double[] box = this.box;
        for (int q = 0; q < nparts; q++) {
            int bi = evalIdx[q];
            deltaMark[bi] = deltaRound;
            deltaVal[bi] = wt * evalArea[q] / area;
            if (deltaN == deltaIdx.length) {
                deltaIdx = Arrays.copyOf(deltaIdx, deltaN * 2);
            }
            deltaIdx[deltaN++] = bi;
            heapPush(-box[bi * 6 + 2], bi);
        }
        final double[] caps = bCap;
        final double[] load = bLoad;
        while (heapN > 0) {
            int i = heapPop();
            double d = deltaVal[i];
            if (load[i] + d > caps[i] + EPS) {
                return false;
            }
            int[] below = bSupIdx[i];
            if (below != null) {
                double[] share = bSupShare[i];
                for (int q = 0; q < below.length; q++) {
                    deltaAdd(below[q], d * share[q]);
                }
            } else if (hasFloorLimit) {
                int o = i * 6;
                double m2 = (box[o + 3] - box[o]) * (box[o + 4] - box[o + 1]) / 1e4;
                if ((bWeight[i] + load[i] + d) / m2 > floorLimit + EPS) {
                    return false;
                }
            }
        }
        deltaSet = true;
        return true;
    }

    // ------------------------------------------------------------------ placing
    /** After {@link #placeAt} found no place: is the corner finished for that item shape for good? */
    private boolean placePermanent;

    /**
     * Try every orientation of an item at one corner.
     *
     * <p>Returns the placement if one worked; otherwise null, and {@code placePermanent} tells
     * whether the corner is finished for this item shape for good.
     */
    private Placement placeAt(PackerCtx ctx, int unit, double px, double py, double pz) {
        boolean permanent = true;
        double[][] orients = ctx.orientsAt(W - py);
        for (double[] d : orients) {
            double l = d[0];
            double w = d[1];
            double h = d[2];
            int r = check(px, py, pz, l, w, h, ctx);
            if (r == OK) {
                placePermanent = false;
                return commit(ctx, unit, px, py, pz, l, w, h);
            }
            if (r == REACH) {
                // Too deep to reach: try the same spot as far in as the loader can reach.
                r = PERM;
                double ax = stand - reach - l;
                if (ax > px + EPS) {
                    r = check(ax, py, pz, l, w, h, ctx);
                    if (r == OK) {
                        placePermanent = false;
                        return commit(ctx, unit, ax, py, pz, l, w, h);
                    }
                    if (r == REACH) {
                        r = PERM;
                    }
                }
            } else if (r == APART) {
                // Too close to freight it must be kept away from: the same spot, moved toward
                // the doors by just enough.
                r = PERM;
                double ax = apartX;
                if (ax > px + EPS && ax + l <= L + EPS) {
                    r = check(ax, py, pz, l, w, h, ctx);
                    if (r == OK) {
                        placePermanent = false;
                        return commit(ctx, unit, ax, py, pz, l, w, h);
                    }
                    if (r == REACH || r == APART) {
                        r = PERM;
                    }
                }
            }
            if (r == FIX) {
                permanent = false;
            }
        }
        placePermanent = permanent;
        return null;
    }

    /** The number of a line's shape in this pass: lines with equal signatures share it. */
    private int sigId(PackerCtx ctx) {
        if (ctx.sigOwner != this) {
            Integer id = sigIds.get(ctx.sig);
            if (id == null) {
                id = sigIds.size();
                sigIds.put(ctx.sig, id);
                dead.add(null);
                if (id >= failVersion.length) {
                    failVersion = Arrays.copyOf(failVersion, id * 2);
                }
                failVersion[id] = -1;
            }
            ctx.sigOwner = this;
            ctx.sigId = id;
        }
        return ctx.sigId;
    }

    /** Item-driven step: put one unit into the first corner it fits. */
    Placement tryPlace(PackerCtx ctx, int unit) {
        if (ctx.problem != null) {
            reason = ctx.problem;
            return null;
        }
        if (weight + ctx.weight > maxWeight + EPS) {
            reason = "payload";
            return null;
        }
        if (keptApart(ctx)) {
            reason = "segregation";
            return null;
        }
        reason = "space";
        int sig = sigId(ctx);
        if (failVersion[sig] == version) {
            return null;                    // nothing has changed since this shape last failed
        }
        BitSet dead = this.dead.get(sig);
        if (dead == null) {
            dead = new BitSet();
            this.dead.set(sig, dead);
        }
        // Fill from the front wall toward the doors, floor first, left to right.
        for (int i = 0; i < npts; i++) {
            int pid = ptId[i];
            if (dead.get(pid)) {
                continue;
            }
            Placement pl = placeAt(ctx, unit, ptX[i], ptY[i], ptZ[i]);
            if (pl != null) {
                return pl;
            }
            if (placePermanent) {
                dead.set(pid);
            }
        }
        failVersion[sig] = version;
        return null;
    }

    /**
     * Point-driven fill: corner by corner from the front wall, first item that fits.
     *
     * <p>{@code order} lists the item lines in order of preference; {@code remaining} holds the
     * units still to load per line and is counted down. A gap gets whatever fits into it before
     * the load moves on toward the doors, so little space is walled in.
     */
    void fillPoints(List<PackerCtx> order, int[] remaining, int[] firstUnit) {
        List<PackerCtx> active = new ArrayList<>();
        for (PackerCtx c : order) {
            if (remaining[c.line] > 0 && c.problem == null) {
                active.add(c);
            }
        }
        BitSet finished = new BitSet();             // corners nothing in this group can ever use
        Memo memo = new Memo();                     // (corner, shape) -> surroundings when it last failed
        final double S = this.S;
        final int[] ver = slabVer;
        final int nslab = ver.length;
        final double maxWeight = this.maxWeight;
        final boolean limited = maxWeight < INF;
        while (!active.isEmpty()) {
            // weight still to come from more important freight: its payload is not for fillers
            if (limited) {
                List<Integer> levels = new ArrayList<>();
                for (PackerCtx c : active) {
                    if (!levels.contains(c.item.priority)) {
                        levels.add(c.item.priority);
                    }
                }
                levels.sort((a, b) -> Integer.compare(b, a));
                double ahead = 0.0;
                for (int lv : levels) {
                    Models.Sum coming = new Models.Sum();
                    for (PackerCtx c : active) {
                        if (c.item.priority == lv) {
                            c.reserve = ahead;
                            coming.add(c.weight * remaining[c.line]);
                        }
                    }
                    ahead += coming.value();
                }
            }
            PackerCtx placedCtx = null;
            for (int i = 0; i < npts; i++) {
                final int pid = ptId[i];
                if (finished.get(pid)) {
                    continue;
                }
                final double px = ptX[i];
                final double py = ptY[i];
                final double pz = ptZ[i];
                boolean permanent = true;
                final int k0 = (int) (px / S);
                for (PackerCtx c : active) {
                    if (!c.apart.isEmpty() && keptApart(c)) {
                        continue;            // may not travel with freight that is on the trailer now
                    }
                    if (limited) {
                        if (weight + c.weight > maxWeight + EPS) {
                            continue;        // can never be loaded any more (dropped below)
                        }
                        if (weight + c.weight + c.reserve > maxWeight + EPS) {
                            permanent = false;
                            continue;
                        }
                    }
                    final int sig = sigId(c);
                    BitSet dead = this.dead.get(sig);
                    if (dead == null) {
                        dead = new BitSet();
                        this.dead.set(sig, dead);
                    } else if (dead.get(pid)) {
                        continue;
                    }
                    int k1 = (int) ((px + c.maxL) / S) + 1;
                    if (k1 > nslab) {
                        k1 = nslab;
                    }
                    int stamp = 0;
                    for (int k = k0; k < k1; k++) {
                        stamp += ver[k];
                    }
                    final long mkey = ((long) pid << 24) | sig;
                    if (memo.get(mkey, -1) == stamp) {
                        permanent = false;
                        continue;            // failed here before and nothing nearby has changed
                    }
                    int unit = c.item.quantity - remaining[c.line] + 1;
                    unit += firstUnit[c.line];
                    Placement pl = placeAt(c, unit, px, py, pz);
                    if (pl != null) {
                        placedCtx = c;
                        break;
                    }
                    if (placePermanent) {
                        dead.set(pid);
                    } else {
                        memo.put(mkey, stamp);
                        permanent = false;
                    }
                }
                if (placedCtx != null) {
                    break;
                }
                if (permanent) {
                    finished.set(pid);
                }
            }
            if (placedCtx == null) {
                break;
            }
            remaining[placedCtx.line] -= 1;
            if (remaining[placedCtx.line] <= 0 || limited) {
                List<PackerCtx> still = new ArrayList<>(active.size());
                for (PackerCtx c : active) {
                    if (remaining[c.line] > 0 && weight + c.weight <= maxWeight + EPS) {
                        still.add(c);
                    }
                }
                active = still;
            }
        }
    }

    private Placement commit(PackerCtx ctx, int unit, double x, double y, double z, double l, double w, double h) {
        final int nparts = evalN;
        final double area = evalAreaSum;
        growBoxes();
        final int i = nbox;
        final double x2 = x + l;
        final double y2 = y + w;
        final double z2 = z + h;
        final int k0 = (int) (x / S);
        final int k1 = (int) ((x2 - EPS) / S);
        for (int k = k0; k <= k1; k++) {
            slabs[k].add(x, y, z, x2, y2, z2, i);
            slabVer[k]++;
        }
        boolean grounded = z <= EPS;
        if (!grounded && anyDeck && nparts > 0) {
            grounded = true;                      // it stands on a raised floor
            for (int q = 0; q < nparts; q++) {
                if (!bDeck[evalIdx[q]]) {
                    grounded = false;
                    break;
                }
            }
        }
        if (grounded) {
            for (int k = k0; k <= k1; k++) {
                floor[k].add(x, y, z, x2, y2, z2, i);
            }
        }
        if (k1 > maxSlab) {
            maxSlab = k1;
        }
        final int o6 = i * 6;
        box[o6] = x;
        box[o6 + 1] = y;
        box[o6 + 2] = z;
        box[o6 + 3] = x2;
        box[o6 + 4] = y2;
        box[o6 + 5] = z2;
        bSlab0[i] = k0;
        bWeight[i] = ctx.weight;
        // freight that carries a load only while it stands as entered carries none when turned
        final double cap = !(ctx.uprightOnly && Math.abs(h - ctx.item.height) > EPS) ? ctx.cap : 0.0;
        bCap[i] = cap;
        bLoad[i] = 0.0;
        bStop[i] = ctx.stop;
        double tiers = ctx.maxStack != 0 ? ctx.maxStack - 1 : INF;
        double minstop = ctx.stop;
        double ceiling = ctx.hasHmax ? ctx.hmax : INF;
        int[] on;
        if (nparts > 0) {
            int[] supIdx = new int[nparts];
            double[] supShare = new double[nparts];
            int above = 0;
            for (int q = 0; q < nparts; q++) {
                int bi = evalIdx[q];
                supIdx[q] = bi;
                supShare[q] = evalArea[q] / area;
                if (bi >= nfix) {
                    above++;
                }
            }
            bSupIdx[i] = supIdx;
            bSupShare[i] = supShare;
            for (int q = 0; q < nparts; q++) {
                int bi = supIdx[q];
                double t = bTiers[bi] - 1;
                if (t < tiers) {
                    tiers = t;
                }
                if (bMinstop[bi] < minstop) {
                    minstop = bMinstop[bi];
                }
                if (bCeil[bi] < ceiling) {
                    ceiling = bCeil[bi];
                }
            }
            on = new int[above];
            int a = 0;
            for (int q = 0; q < nparts; q++) {
                if (supIdx[q] >= nfix) {
                    on[a++] = supIdx[q] + 1 - nfix;
                }
            }
        } else {
            bSupIdx[i] = null;
            bSupShare[i] = null;
            on = new int[0];
        }
        bTiers[i] = tiers;
        bMinstop[i] = minstop;
        bCeil[i] = ceiling;
        bCat[i] = ctx.category;
        bItem[i] = ctx.item.itemId;
        bSame[i] = ctx.same;
        bDeck[i] = false;
        nbox++;
        if (!ctx.category.isEmpty()) {
            cats.add(ctx.category);
            int[] list = catBoxes.get(ctx.category);
            int count = list == null ? 0 : catCount.get(ctx.category);
            if (list == null) {
                list = new int[8];
                catBoxes.put(ctx.category, list);
            } else if (count == list.length) {
                list = Arrays.copyOf(list, count * 2);
                catBoxes.put(ctx.category, list);
            }
            list[count] = i;
            catCount.put(ctx.category, count + 1);
        }
        if (deltaSet && deltaN > 0) {
            final double[] load = bLoad;
            for (int q = 0; q < deltaN; q++) {
                int j = deltaIdx[q];
                load[j] += deltaVal[j];
            }
        }
        deltaSet = false;
        weight += ctx.weight;
        version++;
        if (ctx.stop < minStopPlaced) {
            minStopPlaced = ctx.stop;
        }
        Placement pl = new Placement(placed.size() + 1, ctx.item, unit, x, y, z, l, w, h);
        pl.line = ctx.line;
        pl.support = evalRatio;
        pl.on = on;
        pl.access = access ? "clear" : "unchecked";
        pl.reach = hasReach ? evalReach : 0.0;
        placed.add(pl);
        updatePoints(x, y, z, x2, y2, z2, cap > 0 && tiers >= 1 && z2 < ceiling - EPS);
        return pl;
    }

    // ------------------------------------------------------------------ free corners
    /** Index of the first corner whose distance from the front wall is at least {@code v}. */
    private int firstAt(double v) {
        int lo = 0;
        int hi = npts;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (ptX[mid] < v) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        return lo;
    }

    /** Enters a corner at its place in the order, after any equal one. */
    private void insertPoint(double px, double pz, double py, int pid) {
        int lo = 0;
        int hi = npts;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            boolean before;         // is the new corner before corner `mid`?
            if (px != ptX[mid]) {
                before = px < ptX[mid];
            } else if (pz != ptZ[mid]) {
                before = pz < ptZ[mid];
            } else if (py != ptY[mid]) {
                before = py < ptY[mid];
            } else {
                before = pid < ptId[mid];
            }
            if (before) {
                hi = mid;
            } else {
                lo = mid + 1;
            }
        }
        if (npts == ptId.length) {
            int n = npts * 2;
            ptX = Arrays.copyOf(ptX, n);
            ptZ = Arrays.copyOf(ptZ, n);
            ptY = Arrays.copyOf(ptY, n);
            ptId = Arrays.copyOf(ptId, n);
        }
        int tail = npts - lo;
        System.arraycopy(ptX, lo, ptX, lo + 1, tail);
        System.arraycopy(ptZ, lo, ptZ, lo + 1, tail);
        System.arraycopy(ptY, lo, ptY, lo + 1, tail);
        System.arraycopy(ptId, lo, ptId, lo + 1, tail);
        ptX[lo] = px;
        ptZ[lo] = pz;
        ptY[lo] = py;
        ptId[lo] = pid;
        npts++;
    }

    private void updatePoints(double x, double y, double z, double x2, double y2, double z2, boolean topUsable) {
        // Corners swallowed by the new box. With the access rule a corner is also finished
        // as soon as the box stands between it and the doors.
        int hi = firstAt(x2 - EPS);
        int lo = access ? 0 : firstAt(x - EPS);
        if (hi > lo) {
            double ylo = y - EPS;
            double yhi = y2 - EPS;
            double zlo = z - EPS;
            double zhi = z2 - EPS;
            int keep = lo;
            for (int i = lo; i < hi; i++) {
                if (!(ylo <= ptY[i] && ptY[i] < yhi && zlo <= ptZ[i] && ptZ[i] < zhi)) {
                    if (keep != i) {
                        ptX[keep] = ptX[i];
                        ptZ[keep] = ptZ[i];
                        ptY[keep] = ptY[i];
                        ptId[keep] = ptId[i];
                    }
                    keep++;
                }
            }
            if (keep != hi) {
                int tail = npts - hi;
                System.arraycopy(ptX, hi, ptX, keep, tail);
                System.arraycopy(ptZ, hi, ptZ, keep, tail);
                System.arraycopy(ptY, hi, ptY, keep, tail);
                System.arraycopy(ptId, hi, ptId, keep, tail);
                npts -= hi - keep;
            }
        }

        double[] fresh = new double[12];
        int nf = 0;
        fresh[0] = x2;
        fresh[1] = y;
        fresh[2] = z;
        fresh[3] = x;
        fresh[4] = y2;
        fresh[5] = z;
        nf = 2;
        if (topUsable) {
            fresh[6] = x;
            fresh[7] = y;
            fresh[8] = z2;
            nf = 3;
        }
        // The corner between this box's right face and whatever stands behind that spot.
        if (!v1Points) {
            double back = back(x, y2, z);
            if (back < x - EPS) {
                fresh[nf * 3] = back;
                fresh[nf * 3 + 1] = y2;
                fresh[nf * 3 + 2] = z;
                nf++;
            }
        }
        final double Lm = L - EPS;
        final double Wm = W - EPS;
        final double Hm = capH - EPS;
        for (int f = 0; f < nf; f++) {
            double fx = fresh[f * 3];
            double fy = fresh[f * 3 + 1];
            double fz = fresh[f * 3 + 2];
            // also drop each corner onto the surface below it, so freight does not float in gaps
            double dropZ = drop(fx, fy, fz);
            for (int pass = 0; pass < 2; pass++) {
                double pz = pass == 0 ? fz : dropZ;
                if (fx >= Lm || fy >= Wm || pz >= Hm) {
                    continue;
                }
                Corner key = Corner.of(fx, fy, pz);
                if (ptSeen.contains(key)) {
                    continue;
                }
                ptSeen.add(key);
                if (buried(fx, fy, pz)) {
                    continue;
                }
                insertPoint(fx, pz, fy, nextPid);
                nextPid++;
            }
        }
    }

    /** Drop a point onto the highest surface beneath it: the height it comes to rest at. */
    private double drop(double x, double y, double z) {
        if (z <= EPS) {
            return z;
        }
        double top = 0.0;
        int k = (int) (x / S);
        if (k <= maxSlab) {
            double zl = z + EPS;
            Slab s = slabs[k];
            double[] d = s.d;
            int n6 = s.n * 6;
            for (int o = 0; o < n6; o += 6) {
                double bz2 = d[o + 5];
                if (d[o] - EPS <= x && x < d[o + 3] - EPS && d[o + 1] - EPS <= y && y < d[o + 4] - EPS
                        && top < bz2 && bz2 <= zl) {
                    top = bz2;
                }
            }
        }
        return top;
    }

    /** How far toward the front wall the point can slide before it meets freight. */
    private double back(double x, double y, double z) {
        int k = (int) (x / S);
        if (k > maxSlab) {
            k = maxSlab;
        }
        double xl = x + EPS;
        while (k >= 0) {
            double best = -1.0;
            Slab s = slabs[k];
            double[] d = s.d;
            int n6 = s.n * 6;
            for (int o = 0; o < n6; o += 6) {
                double bx2 = d[o + 3];
                if (bx2 <= xl && d[o + 1] - EPS <= y && y < d[o + 4] - EPS && d[o + 2] - EPS <= z && z < d[o + 5] - EPS
                        && bx2 > best) {
                    best = bx2;
                }
            }
            if (best >= 0) {
                return best;
            }
            k--;
        }
        return 0.0;
    }

    /** Is the point inside a box, or (with the access rule) walled in behind one? */
    private boolean buried(double x, double y, double z) {
        int k = (int) (x / S);
        int last = maxSlab;
        if (!access) {
            if (k > last) {
                return false;
            }
            Slab s = slabs[k];
            double[] d = s.d;
            int n6 = s.n * 6;
            for (int o = 0; o < n6; o += 6) {
                if (d[o] - EPS <= x && x < d[o + 3] - EPS && d[o + 1] - EPS <= y && y < d[o + 4] - EPS
                        && d[o + 2] - EPS <= z && z < d[o + 5] - EPS) {
                    return true;
                }
            }
            return false;
        }
        for (int kk = k; kk <= last; kk++) {
            Slab s = slabs[kk];
            double[] d = s.d;
            int n6 = s.n * 6;
            for (int o = 0; o < n6; o += 6) {
                if (d[o + 1] - EPS <= y && y < d[o + 4] - EPS && d[o + 2] - EPS <= z && z < d[o + 5] - EPS
                        && d[o + 3] - EPS > x) {
                    return true;
                }
            }
        }
        return false;
    }
}
