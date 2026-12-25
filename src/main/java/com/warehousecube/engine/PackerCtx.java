package com.warehousecube.engine;

import com.warehousecube.util.Py;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** An item line prepared for one pass. */
final class PackerCtx {
    static final int ANYWHERE = 0;
    static final int FLOOR = 1;
    static final int TOP = 2;

    private static final double EPS = Models.EPS;
    private static final double INF = Models.INF;

    final ItemType item;
    final int line;
    double[][] orients;
    /**
     * Lines with the same signature can use exactly the same positions; what a line carries on
     * top does not matter here, only what decides where the line itself may stand.
     */
    List<Object> sig;
    final double weight;
    final double cap;
    /** How many units high a stack starting at this item may be; 0 = not limited. */
    final int maxStack;
    final double stop;
    String problem;
    final double maxL;
    private final String policy;
    private final Map<Double, double[][]> ocache = new HashMap<>();
    private final Map<Double, double[][]> byWidth = new HashMap<>();
    private double lastWidth;
    private double[][] lastOrients;
    private final boolean fixed;
    // ---- rules of the item itself
    final String category;
    final int placement;
    final boolean same;
    final boolean hasHmax;
    final double hmax;
    final double minSupport;
    final boolean uprightOnly;
    // ---- rules of the plan that apply to this item
    boolean hasZone;
    double zone0;
    double zone1;
    /** (volume of its order, order): set per pass. */
    double groupVolume = INF;
    String groupName = "";
    /** Categories it may not share a trailer with. */
    Set<String> apart = Set.of();
    /** Categories it keeps a clear distance from, and that distance. */
    String[] distCats = new String[0];
    double[] distGap = new double[0];

    // scratch of the pass that is using this line
    PackPass sigOwner;
    int sigId;
    double reserve;

    PackerCtx(ItemType item, int line, Truck truck, String orient, PackOptions opts) {
        this.item = item;
        this.line = line;
        this.weight = item.weight != 0.0 ? item.weight : 0.0;
        this.cap = item.topLoadLimit();
        this.maxStack = item.maxStack != null && item.maxStack > 0 ? item.maxStack : 0;
        this.stop = item.stop == null ? INF : item.stop;
        this.category = item.category == null ? "" : item.category;
        this.placement = "floor".equals(item.placement) ? FLOOR : "top".equals(item.placement) ? TOP : ANYWHERE;
        this.same = item.sameSkuStack;
        this.hasHmax = item.maxStackHeight != null && item.maxStackHeight != 0.0 && item.maxStackHeight > 0;
        this.hmax = hasHmax ? item.maxStackHeight : 0.0;
        this.minSupport = item.minSupport != null && item.minSupport != 0.0 ? item.minSupport
                : (opts != null ? opts.minSupport : Packer.MIN_SUPPORT);
        this.uprightOnly = "upright".equals(item.bearsLoad);
        String ruleProblem = null;
        if (opts != null && opts.hasRules()) {
            List<String> allowed = opts.equipmentRules.get(category);
            if (allowed != null && !allowed.isEmpty() && !allowed.contains(truck.equipment)) {
                ruleProblem = "equipment";
            }
            String name = opts.zoneOf(item);
            if (name != null && !name.isEmpty()) {
                PackOptions.Span span = opts.zones.get(name);
                if (span == null || span.from() >= truck.length - EPS) {
                    ruleProblem = ruleProblem != null ? ruleProblem : "zone";
                } else {
                    hasZone = true;
                    zone0 = span.from();
                    zone1 = truck.length < span.to() ? truck.length : span.to();
                }
            }
            Set<String> apartSet = new TreeSet<>(Models::compareText);
            Map<String, Double> dist = new LinkedHashMap<>();
            for (Segregation r : opts.segregation) {
                String other = r.a().equals(category) ? r.b() : r.b().equals(category) ? r.a() : null;
                if (other == null || category.isEmpty()) {
                    continue;
                }
                if (r.kind().equals("trailer")) {
                    apartSet.add(other);
                } else {
                    double was = dist.getOrDefault(other, 0.0);
                    dist.put(other, r.distance() > was ? r.distance() : was);
                }
            }
            apart = apartSet;
            List<String> names = new ArrayList<>(dist.keySet());
            names.sort(Models::compareText);
            distCats = names.toArray(new String[0]);
            distGap = new double[distCats.length];
            for (int k = 0; k < distCats.length; k++) {
                distGap[k] = dist.get(distCats[k]);
            }
        }
        List<double[]> allowed = item.orientations();
        List<double[]> inside = new ArrayList<>();
        for (double[] d : allowed) {
            if (d[0] <= truck.length + EPS && d[1] <= truck.width + EPS && d[2] <= truck.height + EPS) {
                inside.add(d);
            }
        }
        List<double[]> through = new ArrayList<>();
        double doorW = truck.doorW();
        double doorH = truck.doorH();
        for (double[] d : inside) {
            if (d[1] <= doorW + EPS && d[2] <= doorH + EPS) {
                through.add(d);
            }
        }
        if (hasHmax && !through.isEmpty()) {
            List<double[]> low = new ArrayList<>();
            for (double[] d : through) {
                if (d[2] <= hmax + EPS) {
                    low.add(d);
                }
            }
            if (!low.isEmpty()) {
                through = low;
            } else {
                ruleProblem = ruleProblem != null ? ruleProblem : "size";      // taller than its own stacking height
            }
        }
        if (hasZone) {
            double room = zone1 - zone0;
            List<double[]> fits = new ArrayList<>();
            for (double[] d : through) {
                if (d[0] <= room + EPS) {
                    fits.add(d);
                }
            }
            if (!through.isEmpty() && fits.isEmpty()) {
                ruleProblem = ruleProblem != null ? ruleProblem : "zone";
            }
            if (!fits.isEmpty()) {
                through = fits;
            }
        }
        problem = null;
        if (inside.isEmpty()) {
            problem = "size";
        } else if (through.isEmpty()) {
            problem = "door";
        } else if (ruleProblem != null) {
            problem = ruleProblem;
        }
        fixed = "v1".equals(orient);
        if (fixed) {
            // the first-version pass: the orientation order of that engine, at every corner
            policy = "v1";
            List<double[]> kept = new ArrayList<>();
            for (double[] d : Packer.v1Orientations(item)) {
                for (double[] t : through) {
                    if (t[0] == d[0] && t[1] == d[1] && t[2] == d[2]) {
                        kept.add(d);
                        break;
                    }
                }
            }
            orients = kept.toArray(new double[0][]);
        } else {
            policy = "long".equals(item.freightType) ? "long" : orient;
            if (!Packer.ORIENT_POLICIES.contains(policy)) {
                throw new IllegalArgumentException(Models.quoted(policy));
            }
            List<double[]> sorted = new ArrayList<>(through);
            final String p = policy;
            sorted.sort((a, b) -> {
                int c = Packer.compareKeys(Packer.orientKey(p, a), Packer.orientKey(p, b));
                return c != 0 ? c : Models.cmp(a[0], b[0]);
            });
            orients = sorted.toArray(new double[0][]);
        }
        double longest = 0.0;
        boolean first = true;
        for (double[] d : through) {
            if (first || d[0] > longest) {
                longest = d[0];
                first = false;
            }
        }
        maxL = longest;
        List<double[]> ordered = new ArrayList<>(through);
        ordered.sort((a, b) -> Packer.compareKeys(a, b));
        List<Object> s = new ArrayList<>();
        for (double[] d : ordered) {
            s.add(d[0] + 0.0);
            s.add(d[1] + 0.0);
            s.add(d[2] + 0.0);
        }
        s.add("|");
        s.add(policy);
        s.add(weight + 0.0);
        s.add(stop + 0.0);
        s.add(category);
        s.add(placement);
        s.add(hasHmax ? (Object) (hmax + 0.0) : "none");
        s.add(minSupport + 0.0);
        s.add(hasZone ? (Object) List.of(zone0 + 0.0, zone1 + 0.0) : "none");
        s.add(new ArrayList<>(apart));
        List<Object> gaps = new ArrayList<>();
        for (int k = 0; k < distCats.length; k++) {
            gaps.add(distCats[k]);
            gaps.add(distGap[k] + 0.0);
        }
        s.add(gaps);
        sig = s;
    }

    /**
     * Orientations to try at a corner, best first.
     *
     * <p>Among orientations the policy rates the same, the one that fills the free width with the
     * least left over comes first (two crates across beat one crate and a gap), then the one that
     * takes the least trailer length.
     */
    double[][] orientsAt(double freeWidth) {
        if (fixed) {
            return orients;
        }
        // the same free width asks for the same list: looked up by the exact width first, since
        // rounding it is the costly part
        if (freeWidth == lastWidth && lastOrients != null) {
            return lastOrients;
        }
        Double exact = freeWidth + 0.0;
        double[][] known = byWidth.get(exact);
        if (known != null) {
            lastWidth = freeWidth;
            lastOrients = known;
            return known;
        }
        Double key = Py.round(freeWidth, 3) + 0.0;
        double[][] got = ocache.get(key);
        if (got == null) {
            int n = orients.length;
            double[][] keys = new double[n][];
            Integer[] order = new Integer[n];
            for (int i = 0; i < n; i++) {
                double[] d = orients[i];
                long across = (long) ((freeWidth + EPS) / d[1]);
                double waste = across > 0 ? freeWidth - across * d[1] : INF;
                double[] base = Packer.orientKey(policy, d);
                double[] k = java.util.Arrays.copyOf(base, base.length + 2);
                k[base.length] = waste;
                k[base.length + 1] = d[0];
                keys[i] = k;
                order[i] = i;
            }
            java.util.Arrays.sort(order, (a, b) -> Packer.compareKeys(keys[a], keys[b]));
            got = new double[n][];
            for (int i = 0; i < n; i++) {
                got[i] = orients[order[i]];
            }
            ocache.put(key, got);
        }
        byWidth.put(exact, got);
        lastWidth = freeWidth;
        lastOrients = got;
        return got;
    }
}
