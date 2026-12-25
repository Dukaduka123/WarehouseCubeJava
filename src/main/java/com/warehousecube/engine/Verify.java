package com.warehousecube.engine;

import com.warehousecube.util.Py;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

/**
 * Independent check of a finished loading plan.
 *
 * <p>This class shares no code with the packer on purpose. It replays a plan step by step,
 * exactly as a loader would, and reports every rule that a step breaks. The optimizer runs it on
 * each plan it returns, and the tests run it on thousands of generated loads, so a mistake in the
 * packer shows up as a reported violation instead of a box floating in someone's trailer.
 *
 * <p>It also answers the question the packer cannot answer for a plan built without the access
 * rule: in which order can this arrangement be loaded at all ({@link #sequence})?
 */
public final class Verify {
    private Verify() {
    }

    private static final double EPS = Models.EPS;
    private static final double INF = Models.INF;
    /** Tolerance when matching a top surface to a base. */
    static final double TOL = 1e-5;
    static final Set<String> GEOMETRIC = Set.of("out_of_bounds", "overlap", "floating", "off_centre", "orientation",
            "sequence", "obstacle", "on_obstacle");

    /** What a box rests on: index and contact area, in the order they were found. */
    static final class Contact {
        int[] idx = new int[4];
        double[] area = new double[4];
        int n;

        void put(int j, double a) {
            for (int k = 0; k < n; k++) {
                if (idx[k] == j) {
                    area[k] = a;
                    return;
                }
            }
            if (n == idx.length) {
                idx = Arrays.copyOf(idx, n * 2);
                area = Arrays.copyOf(area, n * 2);
            }
            idx[n] = j;
            area[n] = a;
            n++;
        }

        boolean isEmpty() {
            return n == 0;
        }

        double sum() {
            Models.Sum s = new Models.Sum();
            for (int k = 0; k < n; k++) {
                s.add(area[k]);
            }
            return s.value();
        }
    }

    private static final class IntList {
        int[] v = new int[8];
        int n;

        void add(int x) {
            if (n == v.length) {
                v = Arrays.copyOf(v, n * 2);
            }
            v[n++] = x;
        }
    }

    static double slabFor(List<Placement> placements) {
        if (placements.isEmpty()) {
            return 100.0;
        }
        double[] lengths = new double[placements.size()];
        for (int i = 0; i < lengths.length; i++) {
            lengths[i] = placements.get(i).l;
        }
        Arrays.sort(lengths);
        double mid = lengths[lengths.length / 2];
        double atLeast = mid > 30.0 ? mid : 30.0;
        return atLeast < 200.0 ? atLeast : 200.0;
    }

    private static String percent(double share) {
        return Py.fixed(share * 100, 0) + "%";
    }

    private static String label(Obstacle o) {
        return o.name() != null && !o.name().isEmpty() ? o.name() : o.kind();
    }

    public static Map<String, Object> evaluate(Truck truck, List<Placement> placements, PackOptions opts) {
        return evaluate(truck, placements, opts, null);
    }

    /**
     * Replay the plan in step order and report what it finds.
     *
     * <p>{@code items} is the freight list the plan was made from. With it, the rules about what
     * must travel together are checked too (complete orders, complete product sets); without it
     * only what can be seen on the trailer is.
     *
     * <p>Fills in the per-step findings on each placement (support share, what it rests on,
     * whether the path from the doors was clear, reach, weight on top) and returns a document:
     * <pre>
     *   "ok":            no hard rule is broken,
     *   "geometric_ok":  inside the trailer, no overlaps, properly supported, legal orientation,
     *   "access_checked": true,
     *   "access_ok":     every step had a clear path (and was within reach, when limited),
     *   "blocked_steps", "reach_exceeded", "max_reach",
     *   "violations":    [{"step", "code", "message"}, ...],
     *   "counts":        {code: n}
     * </pre>
     */
    public static Map<String, Object> evaluate(Truck truck, List<Placement> placements, PackOptions opts,
                                               List<ItemType> items) {
        final double L = truck.length;
        final double W = truck.width;
        final double H = truck.height;
        final double S = slabFor(placements);
        final int nslab = whole(L / S) + 2;
        IntList[] slabs = new IntList[nslab];
        IntList[] floorSlabs = new IntList[nslab];
        for (int k = 0; k < nslab; k++) {
            slabs[k] = new IntList();
            floorSlabs[k] = new IntList();
        }
        int last = -1;
        final int n = placements.size();
        final Placement[] pl = placements.toArray(new Placement[0]);
        List<Map<String, Object>> violations = new ArrayList<>();

        Contact[] contact = new Contact[n];     // per box: supporter index and contact area
        double[] tiers = new double[n];
        double[] ceilings = new double[n];      // highest point anything resting on a box may reach
        double totalWeight = 0.0;
        boolean overweightReported = false;
        long blockedSteps = 0;
        long reachExceeded = 0;
        double maxReach = 0.0;
        final Double guard = opts.weightGuardRatio;
        final Double reachLimit = opts.reachLimit;
        // structures built into the trailer: what rests on each, and how much
        final Obstacle[] builtIn = truck.obstacles.toArray(new Obstacle[0]);
        Contact[] onBuiltIn = new Contact[n];
        int[] builtInStep = new int[builtIn.length];
        final double doorW = truck.doorW();
        final double doorH = truck.doorH();

        for (int i = 0; i < n; i++) {
            Placement p = pl[i];
            p.step = i + 1;
            ItemType it = p.item;
            final double x = p.x;
            final double y = p.y;
            final double z = p.z;
            final double x2 = p.x2();
            final double y2 = p.y2();
            final double z2 = p.z2();
            String name = it.name + " (" + it.itemId + " #" + p.unit + ")";

            boolean legal = false;
            for (double[] d : it.orientations()) {
                if (Math.abs(d[0] - p.l) < 1e-4 && Math.abs(d[1] - p.w) < 1e-4 && Math.abs(d[2] - p.h) < 1e-4) {
                    legal = true;
                    break;
                }
            }
            if (!legal) {
                bad(violations, p.step, "orientation", name + " is turned in a way its handling rules do not allow.");
            }
            if (x < -EPS || y < -EPS || z < -EPS || x2 > L + EPS || y2 > W + EPS || z2 > H + EPS) {
                bad(violations, p.step, "out_of_bounds", name + " reaches outside the trailer.");
            }
            if (p.w > doorW + EPS || p.h > doorH + EPS) {
                bad(violations, p.step, "door", name + " does not pass through the door opening the way it is placed.");
            }
            String zoneName = opts.zoneOf(it);
            if (zoneName != null && !zoneName.isEmpty()) {
                PackOptions.Span span = opts.zones.get(zoneName);
                if (span == null) {
                    bad(violations, p.step, "zone",
                            name + " belongs in loading zone '" + zoneName + "', which this plan does not have.");
                } else if (x < span.from() - TOL || x2 > (L < span.to() ? L : span.to()) + TOL) {
                    bad(violations, p.step, "zone", name + " stands outside its loading zone '" + zoneName + "'.");
                }
            }
            List<String> allowed = it.category != null && !it.category.isEmpty() ? opts.equipmentRules.get(it.category)
                    : null;
            if (allowed != null && !allowed.isEmpty() && !allowed.contains(truck.equipment)) {
                bad(violations, p.step, "equipment",
                        name + " (" + it.category + ") may not be loaded into this kind of equipment.");
            }
            double ownCeiling = it.maxStackHeight != null && it.maxStackHeight != 0.0 && it.maxStackHeight > 0
                    ? it.maxStackHeight : INF;
            if (z2 > ownCeiling + TOL) {
                bad(violations, p.step, "stack_height", name + " reaches " + Py.fixed(z2, 0)
                        + " cm, above its stacking height of " + Py.fixed(ownCeiling, 0) + " cm.");
            }

            final int k0 = Math.min(Math.max(whole(x / S), 0), nslab - 1);
            final int k1 = Math.min(Math.max(whole((x2 - EPS) / S), 0), nslab - 1);
            boolean overlap = false;
            boolean blocked = false;
            Contact sup = new Contact();
            for (int k = k0; k <= last; k++) {
                IntList slab = slabs[k];
                for (int e = 0; e < slab.n; e++) {
                    int j = slab.v[e];
                    Placement q = pl[j];
                    double qy2 = q.y + q.w;
                    if (q.y < y2 - EPS && qy2 > y + EPS) {
                        double qz2 = q.z + q.h;
                        double qx2 = q.x + q.l;
                        if (q.z < z2 - EPS && qz2 > z + EPS) {
                            if (qx2 > x + EPS) {
                                if (q.x < x2 - EPS) {
                                    overlap = true;
                                } else {
                                    blocked = true;
                                }
                            }
                        } else if (k <= k1 && Math.abs(qz2 - z) < TOL && q.x < x2 - EPS && qx2 > x + EPS) {
                            double a = ((x2 < qx2 ? x2 : qx2) - (x > q.x ? x : q.x))
                                    * ((y2 < qy2 ? y2 : qy2) - (y > q.y ? y : q.y));
                            if (a > 0) {
                                sup.put(j, a);
                            }
                        }
                    }
                }
            }
            if (overlap) {
                bad(violations, p.step, "overlap", name + " overlaps freight that is already loaded.");
            }
            Contact osup = new Contact();
            for (int oi = 0; oi < builtIn.length; oi++) {
                Obstacle o = builtIn[oi];
                if (!(o.y() < y2 - EPS && o.y2() > y + EPS)) {
                    continue;
                }
                if (o.z() < z2 - EPS && o.z2() > z + EPS) {
                    if (o.x() < x2 - EPS && o.x2() > x + EPS) {
                        bad(violations, p.step, "obstacle", name + " reaches into " + label(o) + ", "
                                + (o.solid() ? "which is part of the trailer." : "an area that must stay clear."));
                    } else if (o.solid() && o.x2() > x + EPS) {
                        blocked = true;
                    }
                } else if (o.solid() && Math.abs(o.z2() - z) < TOL && o.x() < x2 - EPS && o.x2() > x + EPS) {
                    double a = ((x2 < o.x2() ? x2 : o.x2()) - (x > o.x() ? x : o.x()))
                            * ((y2 < o.y2() ? y2 : o.y2()) - (y > o.y() ? y : o.y()));
                    if (a > 0) {
                        osup.put(oi, a);
                        builtInStep[oi] = p.step;
                        if (!o.bears()) {
                            bad(violations, p.step, "on_obstacle",
                                    name + " rests on " + label(o) + ", which must not carry freight.");
                        }
                    }
                }
            }
            onBuiltIn[i] = osup;
            boolean grounded = z <= EPS;
            if (!grounded && !osup.isEmpty() && sup.isEmpty()) {
                grounded = true;
                for (int k = 0; k < osup.n; k++) {
                    Obstacle o = builtIn[osup.idx[k]];
                    if (!(o.deck() && o.bears())) {
                        grounded = false;
                        break;
                    }
                }
            }
            if ("floor".equals(it.placement) && !grounded) {
                bad(violations, p.step, "floor_only", name + " must stand on the trailer floor.");
            } else if ("top".equals(it.placement) && grounded) {
                bad(violations, p.step, "upper_only", name + " must not be set on the trailer floor.");
            }

            // ---- support
            double myTiers = it.maxStack != null && it.maxStack > 0 ? it.maxStack - 1 : INF;
            double ratio = 1.0;
            if (z > EPS) {
                double base = p.l * p.w;
                double area = sup.sum() + osup.sum();
                if (base > 0) {
                    double r = area / base;
                    ratio = r < 1.0 ? r : 1.0;
                } else {
                    ratio = 0.0;
                }
                double need = it.minSupport != null && it.minSupport != 0.0 ? it.minSupport : opts.minSupport;
                if (area < need * base - 1e-6) {
                    boolean later = false;
                    for (int j = i + 1; j < n; j++) {
                        Placement q = pl[j];
                        if (Math.abs(q.z2() - z) < TOL && q.x < x2 - EPS && q.x2() > x + EPS
                                && q.y < y2 - EPS && q.y2() > y + EPS) {
                            later = true;
                            break;
                        }
                    }
                    if (later) {
                        bad(violations, p.step, "sequence", name + " is loaded before the freight it rests on.");
                    } else {
                        bad(violations, p.step, "floating", name + " has only " + percent(ratio)
                                + " of its base supported (needs " + percent(need) + ").");
                    }
                } else if (opts.requireCenteredSupport && (!sup.isEmpty() || !osup.isEmpty())) {
                    int count = sup.n + osup.n;
                    double sx1 = 0;
                    double sx2 = 0;
                    double sy1 = 0;
                    double sy2 = 0;
                    for (int k = 0; k < count; k++) {
                        double qx;
                        double qx2;
                        double qy;
                        double qy2;
                        if (k < sup.n) {
                            Placement q = pl[sup.idx[k]];
                            qx = q.x;
                            qx2 = q.x2();
                            qy = q.y;
                            qy2 = q.y2();
                        } else {
                            Obstacle o = builtIn[osup.idx[k - sup.n]];
                            qx = o.x();
                            qx2 = o.x2();
                            qy = o.y();
                            qy2 = o.y2();
                        }
                        double ax1 = qx > x ? qx : x;
                        double ax2 = qx2 < x2 ? qx2 : x2;
                        double ay1 = qy > y ? qy : y;
                        double ay2 = qy2 < y2 ? qy2 : y2;
                        if (k == 0 || ax1 < sx1) {
                            sx1 = ax1;
                        }
                        if (k == 0 || ax2 > sx2) {
                            sx2 = ax2;
                        }
                        if (k == 0 || ay1 < sy1) {
                            sy1 = ay1;
                        }
                        if (k == 0 || ay2 > sy2) {
                            sy2 = ay2;
                        }
                    }
                    double cx = x + p.l / 2;
                    double cy = y + p.w / 2;
                    if (cx < sx1 + 0.1 * p.l - TOL || cx > sx2 - 0.1 * p.l + TOL
                            || cy < sy1 + 0.1 * p.w - TOL || cy > sy2 - 0.1 * p.w + TOL) {
                        bad(violations, p.step, "off_centre", name + " is not centred over what holds it up.");
                    }
                }
                for (int k = 0; k < sup.n; k++) {
                    int j = sup.idx[k];
                    Placement q = pl[j];
                    ItemType qi = q.item;
                    String below = qi.name + " (" + qi.itemId + ")";
                    if (qi.topLoadLimit() <= 0) {
                        bad(violations, p.step, "on_non_stackable",
                                name + " rests on " + below + ", which must not carry freight.");
                    }
                    if (tiers[j] < 1) {
                        bad(violations, p.step, "stack_limit",
                                name + " makes the stack on " + below + " higher than allowed.");
                    }
                    if (guard != null && it.weight > 0 && qi.weight > 0 && it.weight > guard * qi.weight + 1e-6) {
                        bad(violations, p.step, "weight_guard", name + " (" + Py.general(it.weight)
                                + " kg) rests on lighter freight (" + Py.general(qi.weight) + " kg).");
                    }
                    if (tiers[j] - 1 < myTiers) {
                        myTiers = tiers[j] - 1;
                    }
                    if (z2 > ceilings[j] + TOL) {
                        bad(violations, p.step, "stack_height", name + " makes the stack on " + below
                                + " higher than " + Py.fixed(ceilings[j], 0) + " cm.");
                    }
                    if (ceilings[j] < ownCeiling) {
                        ownCeiling = ceilings[j];
                    }
                    if ((it.sameSkuStack || qi.sameSkuStack) && !qi.itemId.equals(it.itemId)) {
                        bad(violations, p.step, "mixed_stack", name + " is stacked with " + below
                                + "; one of them may only be stacked with its own kind.");
                    }
                    if (!opts.mayStack(qi.category, it.category)) {
                        bad(violations, p.step, "stack_incompatible",
                                name + " (" + orNoCategory(it.category) + ") rests on " + qi.name + " ("
                                        + orNoCategory(qi.category) + "): that combination is not allowed.");
                    }
                    if ("upright".equals(qi.bearsLoad) && Math.abs(q.h - qi.height) > 1e-4 && qi.topLoadLimit() > 0) {
                        bad(violations, p.step, "on_turned", name + " rests on " + below
                                + ", which carries freight only while it stands upright.");
                    }
                }
            }
            contact[i] = sup;
            tiers[i] = myTiers;
            ceilings[i] = ownCeiling;
            p.support = ratio;
            int[] on = new int[sup.n];
            for (int k = 0; k < sup.n; k++) {
                on[k] = sup.idx[k] + 1;
            }
            Arrays.sort(on);
            p.on = on;

            // ---- access: straight path from the doors, and reach
            double widest = opts.walkWidth > p.w ? opts.walkWidth : p.w;
            double laneW = widest < W ? widest : W;
            double laneFrom = y + p.w / 2 - laneW / 2;
            if (!(laneFrom > 0.0)) {
                laneFrom = 0.0;
            }
            double laneY = W - laneW < laneFrom ? W - laneW : laneFrom;
            double stand = x2;
            for (int k = k1; k <= last; k++) {
                IntList slab = floorSlabs[k];
                for (int e = 0; e < slab.n; e++) {
                    Placement q = pl[slab.v[e]];
                    if (q.y < laneY + laneW - EPS && q.y2() > laneY + EPS && q.x2() > stand) {
                        stand = q.x2();
                    }
                }
            }
            for (Obstacle o : builtIn) {
                // a structure standing on the floor in the lane, level with the spot or nearer the doors
                // (a raised floor is stood on, so it is not in the loader's way)
                if (o.solid() && o.z() <= EPS && !(o.deck() && o.bears()) && o.y() < laneY + laneW - EPS
                        && o.y2() > laneY + EPS && o.x2() > stand) {
                    stand = o.x2();
                }
            }
            p.reach = stand - x2;
            if (p.reach > maxReach) {
                maxReach = p.reach;
            }
            List<String> flags = new ArrayList<>();
            p.access = blocked ? "blocked" : "clear";
            if (blocked) {
                blockedSteps++;
                if (opts.enforceAccess) {
                    bad(violations, p.step, "blocked",
                            name + " cannot be carried straight in: earlier freight is in the way.");
                }
            }
            if (reachLimit != null && p.reach > reachLimit + 1e-6) {
                reachExceeded++;
                flags.add("reach_exceeded");
                if (opts.enforceAccess) {
                    bad(violations, p.step, "reach", name + " is " + Py.fixed(p.reach, 0) + " cm out of reach (limit "
                            + Py.fixed(reachLimit, 0) + " cm).");
                }
            }
            p.flags = List.copyOf(flags);

            totalWeight += it.weight;
            if (totalWeight > truck.maxWeight + 1e-6 && !overweightReported) {
                overweightReported = true;
                bad(violations, p.step, "overweight",
                        "The payload limit of " + Py.general(truck.maxWeight) + " kg is passed at this step.");
            }

            for (int k = k0; k <= k1; k++) {
                slabs[k].add(i);
                if (grounded) {
                    floorSlabs[k].add(i);
                }
            }
            if (k1 > last) {
                last = k1;
            }
        }

        // ---- weight carried by each item and by the floor
        double[] load = new double[n];
        double[] builtInLoad = new double[builtIn.length];
        for (int i : highestFirst(pl)) {
            Contact sup = contact[i];
            Contact osup = onBuiltIn[i];
            if (sup.isEmpty() && osup.isEmpty()) {
                continue;
            }
            double carried = pl[i].item.weight + load[i];
            double area = sup.sum() + osup.sum();
            for (int k = 0; k < sup.n; k++) {
                load[sup.idx[k]] += carried * sup.area[k] / area;
            }
            for (int k = 0; k < osup.n; k++) {
                builtInLoad[osup.idx[k]] += carried * osup.area[k] / area;
            }
        }
        for (int oi = 0; oi < builtIn.length; oi++) {
            Obstacle o = builtIn[oi];
            if (o.bears() && o.maxLoad() != null && builtInLoad[oi] > o.maxLoad() + 1e-6) {
                bad(violations, builtInStep[oi], "overload", label(o) + " carries " + Py.fixed(builtInLoad[oi], 0)
                        + " kg, more than the " + Py.fixed(o.maxLoad(), 0) + " kg it may carry.");
            }
        }
        for (int i = 0; i < n; i++) {
            Placement p = pl[i];
            p.loadAbove = load[i];
            double limit = p.item.topLoadLimit();
            String who = p.item.name + " (" + p.item.itemId + " #" + p.unit + ")";
            if (load[i] > limit + 1e-6) {
                bad(violations, p.step, "overload", who + " carries " + Py.fixed(load[i], 0) + " kg, more than the "
                        + Py.fixed(limit, 0) + " kg it may carry.");
            }
            if (truck.floorLoadLimit != null && p.z <= EPS) {
                double pressure = (p.item.weight + load[i]) / (p.l * p.w / 1e4);
                if (pressure > truck.floorLoadLimit + 1e-6) {
                    bad(violations, p.step, "floor_overload", who + " loads the floor with " + Py.fixed(pressure, 0)
                            + " kg/m\u00b2, more than the " + Py.fixed(truck.floorLoadLimit, 0) + " kg/m\u00b2 allowed.");
                }
            }
        }

        // ---- freight that must be kept apart
        Map<String, IntList> byCat = new HashMap<>();
        for (int i = 0; i < n; i++) {
            String cat = pl[i].item.category;
            if (cat != null && !cat.isEmpty()) {
                byCat.computeIfAbsent(cat, k -> new IntList()).add(i);
            }
        }
        for (Segregation rule : opts.segregation) {
            IntList first = byCat.get(rule.a());
            IntList second = byCat.get(rule.b());
            if (first == null || second == null || rule.a().equals(rule.b())) {
                continue;
            }
            if (rule.kind().equals("trailer")) {
                Placement later = pl[Math.max(first.v[0], second.v[0])];
                bad(violations, later.step, "segregation",
                        rule.a() + " and " + rule.b() + " freight may not travel in the same trailer.");
                continue;
            }
            for (int fi = 0; fi < first.n; fi++) {
                Placement a = pl[first.v[fi]];
                for (int si = 0; si < second.n; si++) {
                    Placement b = pl[second.v[si]];
                    double gx1 = b.x - a.x2();
                    double gx2 = a.x - b.x2();
                    double gx = gx2 > gx1 ? gx2 : gx1;
                    double gy1 = b.y - a.y2();
                    double gy2 = a.y - b.y2();
                    double gy = gy2 > gy1 ? gy2 : gy1;
                    if (gx < rule.distance() - TOL && gy < rule.distance() - TOL) {
                        Placement late = a.step > b.step ? a : b;
                        bad(violations, late.step, "separation",
                                a.item.name + " (" + a.item.itemId + " #" + a.unit + ") and " + b.item.name + " ("
                                        + b.item.itemId + " #" + b.unit + ") are closer than the "
                                        + Py.fixed(rule.distance(), 0) + " cm that " + rule.a() + " and " + rule.b()
                                        + " freight must keep.");
                    }
                }
            }
        }

        // ---- freight that must travel together
        if (items != null && (opts.keepGroups || !opts.sets.isEmpty())) {
            Map<Integer, Integer> loaded = new LinkedHashMap<>();
            Map<Integer, Integer> firstStep = new LinkedHashMap<>();
            for (Placement p : pl) {
                loaded.merge(p.line, 1, Integer::sum);
                firstStep.putIfAbsent(p.line, p.step);
            }
            if (opts.keepGroups) {
                for (GroupGap g : incompleteGroups(items, loaded, firstStep, opts.splitGroups)) {
                    bad(violations, g.step(), "group_split", "Only " + g.have() + " of the " + g.want() + " units of "
                            + g.group() + " are on this trailer.");
                }
            }
            for (SetGap g : incompleteSets(opts.sets, items, loaded, firstStep)) {
                bad(violations, g.step(), "incomplete_set",
                        "The freight of set '" + g.set().name() + "' is not in proportion: " + g.detail() + ".");
            }
        }

        if (opts.stopOrder() && opts.enforceAccess) {
            for (int i : unloadBlocked(placements)) {
                Placement p = pl[i];
                bad(violations, p.step, "unload_blocked", p.item.name + " (" + p.item.itemId + " #" + p.unit
                        + ") is boxed in by freight for a later stop.");
            }
        }

        Map<String, Object> counts = new LinkedHashMap<>();
        boolean geometricOk = true;
        for (Map<String, Object> v : violations) {
            String code = (String) v.get("code");
            counts.put(code, counts.containsKey(code) ? (Long) counts.get(code) + 1 : 1L);
            if (GEOMETRIC.contains(code)) {
                geometricOk = false;
            }
        }
        violations.sort((a, b) -> Long.compare((Long) a.get("step"), (Long) b.get("step")));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", violations.isEmpty());
        out.put("geometric_ok", geometricOk);
        out.put("access_checked", true);
        out.put("access_enforced", opts.enforceAccess);
        out.put("access_ok", blockedSteps == 0 && reachExceeded == 0);
        out.put("blocked_steps", blockedSteps);
        out.put("reach_exceeded", reachExceeded);
        out.put("max_reach", Py.round(maxReach, 2));
        out.put("violations", new ArrayList<Object>(violations));
        out.put("counts", counts);
        return out;
    }

    private static String orNoCategory(String category) {
        return category != null && !category.isEmpty() ? category : "no category";
    }

    private static void bad(List<Map<String, Object>> violations, int step, String code, String message) {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("step", (long) step);
        v.put("code", code);
        v.put("message", message);
        violations.add(v);
    }

    /** Indices of the placements, the highest-standing first (equal heights in plan order). */
    private static int[] highestFirst(Placement[] pl) {
        Integer[] order = new Integer[pl.length];
        for (int i = 0; i < order.length; i++) {
            order[i] = i;
        }
        Arrays.sort(order, (a, b) -> Models.cmp(-pl[a].z, -pl[b].z));
        int[] out = new int[order.length];
        for (int i = 0; i < out.length; i++) {
            out[i] = order[i];
        }
        return out;
    }

    /** A group of which some, but not all, units are loaded. */
    public record GroupGap(String group, int step, int have, int want) {
    }

    public static List<GroupGap> incompleteGroups(List<ItemType> items, Map<Integer, Integer> loaded) {
        return incompleteGroups(items, loaded, null, Set.of());
    }

    public static List<GroupGap> incompleteGroups(List<ItemType> items, Map<Integer, Integer> loaded,
                                                  Map<Integer, Integer> firstStep) {
        return incompleteGroups(items, loaded, firstStep, Set.of());
    }

    /**
     * Groups of which some, but not all, units are loaded: (group, step, units loaded, units wanted).
     * A line's wanted quantity is what {@code items} asks for, or what is loaded if that is more
     * (freight that was already on the trailer). Groups in {@code exempt} may be split and are not
     * reported.
     */
    public static List<GroupGap> incompleteGroups(List<ItemType> items, Map<Integer, Integer> loaded,
                                                  Map<Integer, Integer> firstStep, Set<String> exempt) {
        Map<String, List<Integer>> groups = new LinkedHashMap<>();
        for (int line = 0; line < items.size(); line++) {
            ItemType it = items.get(line);
            if (it.group != null && !it.group.isEmpty() && !exempt.contains(it.group)) {
                groups.computeIfAbsent(it.group, k -> new ArrayList<>()).add(line);
            }
        }
        boolean steps = firstStep != null && !firstStep.isEmpty();
        List<GroupGap> out = new ArrayList<>();
        for (Map.Entry<String, List<Integer>> e : groups.entrySet()) {
            int have = 0;
            int want = 0;
            for (int line : e.getValue()) {
                int got = loaded.getOrDefault(line, 0);
                have += got;
                want += Math.max(items.get(line).quantity, got);
            }
            if (0 < have && have < want) {
                int step = 0;
                if (steps) {
                    boolean any = false;
                    for (int line : e.getValue()) {
                        if (loaded.getOrDefault(line, 0) != 0) {
                            int s = firstStep.getOrDefault(line, 0);
                            if (!any || s < step) {
                                step = s;
                                any = true;
                            }
                        }
                    }
                }
                out.add(new GroupGap(e.getKey(), step, have, want));
            }
        }
        return out;
    }

    /** A product set, the units loaded per item id, and the complete sets those make. */
    public record SetCount(ProductSet set, Map<String, Integer> have, int complete) {
    }

    /** For each product set: (set, units loaded per item id, complete sets those make). */
    public static List<SetCount> setCounts(List<ProductSet> sets, List<ItemType> items, Map<Integer, Integer> loaded) {
        Map<String, Integer> byId = new HashMap<>();
        for (int line = 0; line < items.size(); line++) {
            byId.merge(items.get(line).itemId, loaded.getOrDefault(line, 0), Integer::sum);
        }
        List<SetCount> out = new ArrayList<>();
        for (ProductSet s : sets) {
            Map<String, Integer> have = new LinkedHashMap<>();
            for (ProductSet.Part part : s.parts()) {
                have.put(part.itemId(), byId.getOrDefault(part.itemId(), 0));
            }
            if (s.parts().isEmpty()) {
                throw new IllegalArgumentException("min() iterable argument is empty");
            }
            int complete = 0;
            boolean first = true;
            for (ProductSet.Part part : s.parts()) {
                int whole = Math.floorDiv(have.get(part.itemId()), part.units());
                if (first || whole < complete) {
                    complete = whole;
                    first = false;
                }
            }
            out.add(new SetCount(s, have, complete));
        }
        return out;
    }

    /** A product set whose loaded units are not whole sets. */
    public record SetGap(ProductSet set, int step, String detail) {
    }

    public static List<SetGap> incompleteSets(List<ProductSet> sets, List<ItemType> items,
                                              Map<Integer, Integer> loaded) {
        return incompleteSets(sets, items, loaded, null);
    }

    /** Product sets whose loaded units are not whole sets: (set, step, what is wrong). */
    public static List<SetGap> incompleteSets(List<ProductSet> sets, List<ItemType> items,
                                              Map<Integer, Integer> loaded, Map<Integer, Integer> firstStep) {
        List<SetGap> out = new ArrayList<>();
        for (SetCount sc : setCounts(sets, items, loaded)) {
            ProductSet s = sc.set();
            int complete = sc.complete();
            Map<String, Integer> extra = new LinkedHashMap<>();
            for (ProductSet.Part part : s.parts()) {
                int have = sc.have().get(part.itemId());
                if (have > complete * part.units()) {
                    extra.put(part.itemId(), have - complete * part.units());
                }
            }
            if (!extra.isEmpty()) {
                List<Integer> lines = new ArrayList<>();
                for (int line = 0; line < items.size(); line++) {
                    if (extra.containsKey(items.get(line).itemId) && loaded.getOrDefault(line, 0) != 0) {
                        lines.add(line);
                    }
                }
                int step = 0;
                if (firstStep != null && !firstStep.isEmpty() && !lines.isEmpty()) {
                    boolean any = false;
                    for (int line : lines) {
                        int at = firstStep.getOrDefault(line, 0);
                        if (!any || at < step) {
                            step = at;
                            any = true;
                        }
                    }
                }
                List<String> skus = new ArrayList<>(extra.keySet());
                skus.sort(Models::compareText);
                List<String> parts = new ArrayList<>();
                for (String sku : skus) {
                    parts.add(extra.get(sku) + " " + sku + " too many for " + complete + " set"
                            + (complete != 1 ? "s" : ""));
                }
                out.add(new SetGap(s, step, String.join(", ", parts)));
            }
        }
        return out;
    }

    /**
     * The whole number of a quotient, towards zero. A quotient that is not a number cannot be
     * placed in a slab or a cell and is refused; an infinite one overflows.
     */
    static int whole(double q) {
        if (Double.isNaN(q)) {
            throw new NumberFormatException("cannot convert float NaN to integer");
        }
        if (Double.isInfinite(q)) {
            throw new ArithmeticException("cannot convert float infinity to integer");
        }
        return (int) q;
    }

    private static long cellKey(int cy, int cz) {
        return ((long) cy << 32) ^ (cz & 0xffffffffL);
    }

    private static Map<Long, IntList> yzGrid(List<Placement> placements, double cell) {
        Map<Long, IntList> grid = new HashMap<>();
        for (int i = 0; i < placements.size(); i++) {
            Placement p = placements.get(i);
            int cy1 = whole((p.y2() - EPS) / cell);
            int cz1 = whole((p.z2() - EPS) / cell);
            for (int cy = whole(p.y / cell); cy <= cy1; cy++) {
                for (int cz = whole(p.z / cell); cz <= cz1; cz++) {
                    grid.computeIfAbsent(cellKey(cy, cz), k -> new IntList()).add(i);
                }
            }
        }
        return grid;
    }

    private static double cellFor(List<Placement> placements) {
        double[] sizes = new double[placements.size()];
        for (int i = 0; i < sizes.length; i++) {
            Placement p = placements.get(i);
            sizes[i] = p.h < p.w ? p.h : p.w;
        }
        Arrays.sort(sizes);
        double mid = sizes[sizes.length / 2];
        double atLeast = mid > 20.0 ? mid : 20.0;
        return atLeast < 120.0 ? atLeast : 120.0;
    }

    /** For every box, what it rests on: index and contact area. */
    static Contact[] supporters(List<Placement> placements) {
        Map<Long, IntList> byTop = new HashMap<>();
        for (int i = 0; i < placements.size(); i++) {
            byTop.computeIfAbsent(Py.round(placements.get(i).z2() * 1000), k -> new IntList()).add(i);
        }
        Contact[] out = new Contact[placements.size()];
        for (int i = 0; i < out.length; i++) {
            Placement p = placements.get(i);
            Contact sup = new Contact();
            if (p.z > EPS) {
                IntList tops = byTop.get(Py.round(p.z * 1000));
                if (tops != null) {
                    double px2 = p.x2();
                    double py2 = p.y2();
                    for (int e = 0; e < tops.n; e++) {
                        int j = tops.v[e];
                        Placement q = placements.get(j);
                        double qx2 = q.x2();
                        double qy2 = q.y2();
                        if (q.x < px2 - EPS && qx2 > p.x + EPS && q.y < py2 - EPS && qy2 > p.y + EPS) {
                            sup.put(j, ((px2 < qx2 ? px2 : qx2) - (p.x > q.x ? p.x : q.x))
                                    * ((py2 < qy2 ? py2 : qy2) - (p.y > q.y ? p.y : q.y)));
                        }
                    }
                }
            }
            out[i] = sup;
        }
        return out;
    }

    /** For every box, the boxes that stand between it and the doors. */
    static int[][] doorSide(List<Placement> placements) {
        if (placements.isEmpty()) {
            return new int[0][];
        }
        double cell = cellFor(placements);
        Map<Long, IntList> grid = yzGrid(placements, cell);
        int n = placements.size();
        int[][] out = new int[n][];
        int[] mark = new int[n];
        Arrays.fill(mark, -1);
        IntList found = new IntList();
        for (int i = 0; i < n; i++) {
            Placement p = placements.get(i);
            found.n = 0;
            double px2 = p.x2();
            double py2 = p.y2();
            double pz2 = p.z2();
            int cy1 = whole((py2 - EPS) / cell);
            int cz1 = whole((pz2 - EPS) / cell);
            for (int cy = whole(p.y / cell); cy <= cy1; cy++) {
                for (int cz = whole(p.z / cell); cz <= cz1; cz++) {
                    IntList here = grid.get(cellKey(cy, cz));
                    if (here == null) {
                        continue;
                    }
                    for (int e = 0; e < here.n; e++) {
                        int j = here.v[e];
                        if (j == i || mark[j] == i) {
                            continue;
                        }
                        Placement q = placements.get(j);
                        if (q.x >= px2 - EPS && q.y < py2 - EPS && q.y2() > p.y + EPS
                                && q.z < pz2 - EPS && q.z2() > p.z + EPS) {
                            mark[j] = i;
                            found.add(j);
                        }
                    }
                }
            }
            int[] sorted = Arrays.copyOf(found.v, found.n);
            Arrays.sort(sorted);
            out[i] = sorted;
        }
        return out;
    }

    private record SeqKey(double x, double z, double y, int i) implements Comparable<SeqKey> {
        @Override
        public int compareTo(SeqKey o) {
            int c = Models.cmp(x, o.x);
            if (c == 0) {
                c = Models.cmp(z, o.z);
            }
            if (c == 0) {
                c = Models.cmp(y, o.y);
            }
            return c != 0 ? c : Integer.compare(i, o.i);
        }
    }

    /**
     * Put a finished arrangement into an order it can be loaded in.
     *
     * <p>A box comes after everything that holds it up, and before everything that stands between
     * it and the doors. Among the boxes that are free to go next, the one nearest the front wall
     * goes first, then lowest, then leftmost. If the arrangement has no fully workable order, the
     * remaining boxes follow in the same front-to-doors order (the checker then reports them as
     * blocked).
     */
    public static List<Placement> sequence(List<Placement> placements) {
        int n = placements.size();
        if (n == 0) {
            return new ArrayList<>();
        }
        IntList[] after = new IntList[n];
        for (int i = 0; i < n; i++) {
            after[i] = new IntList();
        }
        int[] indeg = new int[n];
        Contact[] sups = supporters(placements);
        for (int i = 0; i < n; i++) {
            for (int k = 0; k < sups[i].n; k++) {
                after[sups[i].idx[k]].add(i);
                indeg[i]++;
            }
        }
        int[][] blockers = doorSide(placements);
        for (int i = 0; i < n; i++) {
            for (int j : blockers[i]) {
                after[i].add(j);
                indeg[j]++;
            }
        }

        SeqKey[] key = new SeqKey[n];
        for (int i = 0; i < n; i++) {
            Placement p = placements.get(i);
            key[i] = new SeqKey(Py.round(p.x, 4), Py.round(p.z, 4), Py.round(p.y, 4), i);
        }
        PriorityQueue<SeqKey> heap = new PriorityQueue<>();
        List<SeqKey> waiting = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            if (indeg[i] == 0) {
                heap.add(key[i]);
            } else {
                waiting.add(key[i]);
            }
        }
        waiting.sort(null);
        boolean[] done = new boolean[n];
        List<Integer> order = new ArrayList<>(n);
        int w = 0;
        while (order.size() < n) {
            if (heap.isEmpty()) {
                // no workable next step: take the front-most remaining box and carry on
                while (w < waiting.size() && done[waiting.get(w).i()]) {
                    w++;
                }
                heap.add(waiting.get(w));
                indeg[waiting.get(w).i()] = 0;
            }
            int i = heap.poll().i();
            if (done[i]) {
                continue;
            }
            done[i] = true;
            order.add(i);
            for (int k = 0; k < after[i].n; k++) {
                int j = after[i].v[k];
                if (!done[j]) {
                    indeg[j]--;
                    if (indeg[j] == 0) {
                        heap.add(key[j]);
                    }
                }
            }
        }
        List<Placement> out = new ArrayList<>(n);
        int step = 0;
        for (int i : order) {
            Placement p = placements.get(i);
            p.step = ++step;
            out.add(p);
        }
        return out;
    }

    /**
     * Indices of placements that are boxed in by freight for a later delivery stop.
     *
     * <p>Freight for stop 1 comes off first. A box is boxed in when something that is still on the
     * trailer at its stop rests on it, or stands between it and the doors. Freight without a stop
     * number stays on until the end.
     */
    public static List<Integer> unloadBlocked(List<Placement> placements) {
        int n = placements.size();
        List<Integer> blocked = new ArrayList<>();
        if (n == 0) {
            return blocked;
        }
        double[] stops = new double[n];
        boolean differ = false;
        for (int i = 0; i < n; i++) {
            Integer stop = placements.get(i).item.stop;
            stops[i] = stop == null ? INF : stop;
            if (stops[i] != stops[0]) {
                differ = true;
            }
        }
        if (!differ) {
            return blocked;
        }
        // latest stop of anything resting on each box, directly or through other boxes
        double[] above = new double[n];
        Arrays.fill(above, -INF);
        Contact[] sups = supporters(placements);
        for (int i : highestFirst(placements.toArray(new Placement[0]))) {
            double top = above[i] > stops[i] ? above[i] : stops[i];
            for (int k = 0; k < sups[i].n; k++) {
                int j = sups[i].idx[k];
                if (top > above[j]) {
                    above[j] = top;
                }
            }
        }
        int[][] blockers = doorSide(placements);
        for (int i = 0; i < n; i++) {
            boolean boxed = above[i] > stops[i];
            if (!boxed) {
                for (int j : blockers[i]) {
                    if (stops[j] > stops[i]) {
                        boxed = true;
                        break;
                    }
                }
            }
            if (boxed) {
                blocked.add(i);
            }
        }
        return blocked;
    }
}
