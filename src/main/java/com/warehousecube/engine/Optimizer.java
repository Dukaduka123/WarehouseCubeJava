package com.warehousecube.engine;

import com.warehousecube.util.Py;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.ToDoubleFunction;

/**
 * Runs several packing passes and ranks the resulting plans for the chosen objective.
 *
 * <p>The engine is a heuristic. It builds a number of complete plans, each with a different item
 * ordering and placement preference, checks every one of them with the independent checker in
 * {@link Verify}, and returns the best few for the objective the user picked. It does not prove
 * that no better plan exists.
 */
public final class Optimizer {
    private Optimizer() {
    }

    public static final String ENGINE_VERSION = "3.0.0";

    private static final double EPS = Models.EPS;
    private static final double INF = Models.INF;

    private static boolean notPositive(double v) {
        return !(v > 0) || v != v || v == INF;
    }

    /** Reject input the engine cannot plan with. Callers validate field by field first. */
    public static void checkInputs(Truck truck, List<ItemType> items) {
        String[] labels = {"length", "width", "height"};
        double[] size = {truck.length, truck.width, truck.height};
        for (int k = 0; k < 3; k++) {
            if (notPositive(size[k])) {
                throw new IllegalArgumentException("Trailer " + labels[k] + " must be a positive number.");
            }
        }
        if (!(truck.maxWeight > 0)) {
            throw new IllegalArgumentException("Trailer payload limit must be positive.");
        }
        for (int i = 1; i <= items.size(); i++) {
            ItemType it = items.get(i - 1);
            double[] dims = {it.length, it.width, it.height};
            for (int k = 0; k < 3; k++) {
                if (notPositive(dims[k])) {
                    throw new IllegalArgumentException("Item " + i + " (" + it.itemId + "): " + labels[k]
                            + " must be a positive number.");
                }
            }
            if (it.weight < 0 || it.weight != it.weight) {
                throw new IllegalArgumentException("Item " + i + " (" + it.itemId + "): weight cannot be negative.");
            }
            if (it.quantity < 0) {
                throw new IllegalArgumentException("Item " + i + " (" + it.itemId
                        + "): quantity must be a whole number, 0 or more.");
            }
        }
        checkObstacles(truck);
    }

    private static String label(Obstacle o) {
        return o.name() != null && !o.name().isEmpty() ? o.name() : o.kind();
    }

    /** Built-in structures must be boxes inside the trailer that do not reach into each other. */
    public static void checkObstacles(Truck truck) {
        List<Obstacle> obs = new ArrayList<>(truck.obstacles);
        for (Obstacle o : obs) {
            String label = label(o);
            for (double v : new double[] {o.x(), o.y(), o.z(), o.length(), o.width(), o.height()}) {
                if (v != v || v == INF || v == -INF) {
                    throw new IllegalArgumentException(label + ": every measurement must be a number.");
                }
            }
            if (!Models.OBSTACLE_KINDS.contains(o.kind())) {
                throw new IllegalArgumentException(label + ": unknown kind of structure '" + o.kind() + "'.");
            }
            if (o.length() <= 0 || o.width() <= 0 || o.height() <= 0) {
                throw new IllegalArgumentException(label + ": length, width and height must be positive.");
            }
            if (o.x() < -EPS || o.y() < -EPS || o.z() < -EPS || o.x2() > truck.length + EPS
                    || o.y2() > truck.width + EPS || o.z2() > truck.height + EPS) {
                throw new IllegalArgumentException(label + " reaches outside the trailer.");
            }
            if (o.maxLoad() != null && o.maxLoad() < 0) {
                throw new IllegalArgumentException(label + ": the load it carries cannot be negative.");
            }
        }
        for (int i = 0; i < obs.size(); i++) {
            Obstacle a = obs.get(i);
            for (int j = i + 1; j < obs.size(); j++) {
                Obstacle b = obs.get(j);
                if (a.x() < b.x2() - EPS && a.x2() > b.x() + EPS && a.y() < b.y2() - EPS && a.y2() > b.y() + EPS
                        && a.z() < b.z2() - EPS && a.z2() > b.z() + EPS) {
                    throw new IllegalArgumentException(label(a) + " and " + label(b) + " reach into each other.");
                }
            }
        }
    }

    private static Variant v(String ordering) {
        return new Variant(ordering);
    }

    private static Variant v(String ordering, String orient) {
        return new Variant(ordering).withOrient(orient);
    }

    /** The passes to try for a mode, most promising first. */
    public static List<Variant> buildVariants(PackOptions opts, List<ItemType> items) {
        if (opts.strategies != null && !opts.strategies.isEmpty()) {
            for (String s : opts.strategies) {
                if (!Packer.STRATEGIES.containsKey(s)) {
                    List<String> known = new ArrayList<>();
                    for (String name : Packer.STRATEGIES.keySet()) {
                        known.add(Models.quoted(name));
                    }
                    throw new IllegalArgumentException("Unknown strategy " + Models.quoted(s) + ". Known: ["
                            + String.join(", ", known) + "]");
                }
            }
            boolean byStop = opts.mode.equals("delivery_stop");
            List<Variant> out = new ArrayList<>();
            for (String s : opts.strategies) {
                for (String fill : List.of("points", "items")) {
                    out.add(new Variant(s).withByStop(byStop).withFill(fill));
                }
            }
            return out;
        }

        boolean hasWeight = false;
        boolean hasLong = false;
        Set<Integer> stopsSeen = new HashSet<>();
        for (ItemType it : items) {
            if (it.weight > 0) {
                hasWeight = true;
            }
            if ("long".equals(it.freightType)) {
                hasLong = true;
            }
            stopsSeen.add(it.stop);
        }
        boolean hasStops = stopsSeen.size() > 1;
        // Every ordering can be run gap by gap (default) or item by item as the first version did.
        List<Variant> base = new ArrayList<>();
        List<Variant> baseItems = new ArrayList<>();
        for (String s : Packer.LEGACY_STRATEGIES) {
            base.add(v(s));
            baseItems.add(v(s).withFill("items"));
        }
        List<Variant> tall = List.of(v("largest volume first", "tall"), v("largest base first", "tall"));
        List<Variant> wall = List.of(v("largest volume first", "wall"), v("longest side first", "wall"));
        List<Variant> heavy = hasWeight ? List.of(v("heaviest first"), v("densest first")) : List.of();
        List<Variant> small = List.of(v("smallest volume first"), v("smallest volume first", "tall"),
                v("smallest volume first").withFill("items"));
        List<Variant> spread = hasWeight
                ? List.of(v("heaviest first").withHeightCap(0.75), v("largest base first").withHeightCap(0.75),
                        v("heaviest first").withHeightCap(0.5), v("largest base first").withHeightCap(0.5))
                : List.of();
        List<Variant> stops = new ArrayList<>();
        for (String s : Packer.LEGACY_STRATEGIES) {
            stops.add(v(s).withByStop(true));
        }
        stops.add(v("largest volume first", "tall").withByStop(true));

        String mode = opts.mode;
        List<Variant> out = new ArrayList<>();
        switch (mode) {
            case "max_volume" -> {
                out.addAll(base);
                out.addAll(tall);
                out.addAll(baseItems);
                out.addAll(wall);
                out.addAll(heavy);
            }
            case "max_items" -> {
                out.addAll(small);
                out.addAll(base);
                out.addAll(tall);
                out.addAll(baseItems.subList(0, 2));
                out.addAll(wall);
            }
            case "max_priority" -> {
                for (Variant b : base) {
                    out.add(b.withStrictPriority(true));
                }
                out.addAll(base);
                out.addAll(baseItems);
                out.addAll(tall);
                out.addAll(heavy);
            }
            case "min_length" -> {
                out.addAll(tall);
                out.addAll(base);
                out.addAll(wall);
                out.addAll(baseItems);
                out.addAll(heavy);
            }
            case "weight_balance" -> {
                out.addAll(heavy);
                out.addAll(spread);
                out.addAll(base);
                out.addAll(tall);
                out.addAll(baseItems.subList(0, 2));
            }
            case "delivery_stop" -> {
                out.addAll(stops);
                for (Variant s : stops.subList(0, 4)) {
                    out.add(s.withFill("items"));
                }
                out.addAll(base);
            }
            case "max_orders" -> {
                // order by order, the smallest order first: that completes the most orders
                for (Variant b : base) {
                    out.add(b.withByGroup(true));
                }
                out.addAll(base);
                out.addAll(small.subList(0, 1));
                out.addAll(tall);
                out.addAll(baseItems.subList(0, 2));
            }
            case "fast_loading" -> {
                out.addAll(base);
                out.addAll(wall);
                out.addAll(tall);
                out.addAll(baseItems.subList(0, 2));
                out.addAll(heavy);
            }
            default -> {    // balanced
                out.addAll(base);
                out.addAll(heavy);
                if (hasStops) {
                    out.addAll(stops.subList(0, 2));
                }
                out.addAll(tall);
                out.addAll(baseItems.subList(0, 2));
                out.addAll(spread.subList(0, Math.min(2, spread.size())));
                out.addAll(wall.subList(0, 1));
            }
        }
        if (hasLong) {
            List<Variant> inTurn = new ArrayList<>();
            for (Variant first : out.subList(0, Math.min(2, out.size()))) {
                inTurn.add(first.withLongFirst(false));
            }
            out.addAll(inTurn);
        }
        if (!opts.enforceAccess) {
            // Under the first version's rules, also run its four passes unchanged, so the result is
            // never worse than what the first engine found.
            for (String s : Packer.LEGACY_STRATEGIES) {
                out.add(v(s, "v1").withFill("items").withLongFirst(false));
            }
        }
        return new ArrayList<>(new LinkedHashSet<>(out));
    }

    // ------------------------------------------------------------------ ranking
    private static double num(Object v) {
        return ((Number) v).doubleValue();
    }

    private static double metric(PackResult r, String key) {
        return num(r.metrics.get(key));
    }

    private static double scoreOf(PackResult r, String key) {
        return num(Py.map(r.metrics.get("scores")).get(key));
    }

    private static double orderCount(PackResult r, String key) {
        return num(Py.map(r.metrics.get("orders")).get(key));
    }

    /** The sort key of a plan for a mode: numbers, compared one after another; the larger key ranks first. */
    private static Object[] rankKey(String mode, PackResult r, double bestVolume) {
        double vol = metric(r, "volume");
        double units = metric(r, "units");
        double length = metric(r, "load_length");
        switch (mode) {
            case "max_volume":
                return new Object[] {vol, -length, scoreOf(r, "overall")};
            case "max_items":
                return new Object[] {units, vol, -length};
            case "max_priority": {
                List<Object> levels = Py.list(r.metrics.get("priority"));
                double[] loaded = new double[levels.size()];
                for (int k = 0; k < loaded.length; k++) {
                    loaded[k] = num(Py.map(levels.get(k)).get("loaded"));
                }
                return new Object[] {loaded, vol, -length};
            }
            case "min_length":
                return Py.b(r.metrics.get("all_loaded")) ? new Object[] {1.0, -length, vol}
                        : new Object[] {0.0, vol, -length};
            case "weight_balance":
                // do not leave freight behind for the sake of balance: stay within 1% of the fullest plan
                if (vol >= 0.99 * bestVolume - 1e-9) {
                    return new Object[] {1.0, scoreOf(r, "balance"), vol, -length};
                }
                return new Object[] {0.0, vol, scoreOf(r, "balance"), -length};
            case "delivery_stop": {
                Map<String, Object> unloading = Py.map(r.analysis.get("unloading"));
                double blocked = unloading == null || unloading.get("blocked_units") == null ? 0.0
                        : num(unloading.get("blocked_units"));
                return new Object[] {-blocked, vol, -length, scoreOf(r, "overall")};
            }
            case "max_orders":
                return new Object[] {orderCount(r, "complete"), -orderCount(r, "partial"), vol, -length};
            case "fast_loading":
                // the quickest plan among those that leave no more behind than the fullest one (within 1%)
                if (vol >= 0.99 * bestVolume - 1e-9) {
                    return new Object[] {1.0, -metric(r, "loading_time_s") / Math.max(1.0, units), vol};
                }
                return new Object[] {0.0, vol, -metric(r, "loading_time_s")};
            default:
                return new Object[] {scoreOf(r, "overall"), vol, -length};
        }
    }

    private static int compareNumbers(double[] a, double[] b) {
        int n = Math.min(a.length, b.length);
        for (int k = 0; k < n; k++) {
            int c = Models.cmp(a[k], b[k]);
            if (c != 0) {
                return c;
            }
        }
        return Integer.compare(a.length, b.length);
    }

    /** Order of two keys, element by element; a shorter key that is the start of a longer one comes first. */
    static int compareKeys(Object[] a, Object[] b) {
        int n = Math.min(a.length, b.length);
        for (int k = 0; k < n; k++) {
            int c = a[k] instanceof double[] x ? compareNumbers(x, (double[]) b[k])
                    : Models.cmp((Double) a[k], (Double) b[k]);
            if (c != 0) {
                return c;
            }
        }
        return Integer.compare(a.length, b.length);
    }

    /** The plans in order for a mode, best first. Plans that rate the same keep their order. */
    public static List<PackResult> rank(String mode, List<PackResult> results) {
        if (results.isEmpty()) {
            return new ArrayList<>();
        }
        double bestVolume = metric(results.get(0), "volume");
        for (PackResult r : results) {
            double vol = metric(r, "volume");
            if (vol > bestVolume) {
                bestVolume = vol;
            }
        }
        record Keyed(PackResult result, Object[] key) {
        }
        List<Keyed> keyed = new ArrayList<>();
        for (PackResult r : results) {
            keyed.add(new Keyed(r, rankKey(mode, r, bestVolume)));
        }
        keyed.sort((a, b) -> compareKeys(b.key(), a.key()));
        List<PackResult> out = new ArrayList<>();
        for (Keyed k : keyed) {
            out.add(k.result());
        }
        return out;
    }

    private static void measure(PackResult res, PackOptions opts) {
        res.metrics = Analysis.measure(res, opts);
        res.analysis.put("weight", Analysis.weightReport(res.truck, res.placements, opts));
        res.metrics.put("scores", Analysis.score(res));
    }

    /**
     * Flip whole cross-walls of the load left-to-right so their side weights even out.
     *
     * <p>The load is cut wherever no item crosses a plane across the trailer. Each slice keeps its
     * own shape (so every support stays as it is) and is only mirrored.
     */
    private static PackResult mirrorWalls(PackResult res, PackOptions opts) {
        List<Placement> ps = res.placements;
        final double W = res.truck.width;
        Models.Sum weights = new Models.Sum();
        for (Placement p : ps) {
            weights.add(p.item.weight);
        }
        double total = weights.value();
        if (total <= 0 || ps.size() < 2) {
            return null;
        }
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < ps.size(); i++) {
            order.add(i);
        }
        order.sort((a, b) -> Models.cmp(ps.get(a).x, ps.get(b).x));
        List<List<Integer>> walls = new ArrayList<>();
        List<Integer> cur = new ArrayList<>();
        double edge = 0.0;
        for (int i : order) {
            Placement p = ps.get(i);
            if (!cur.isEmpty() && p.x >= edge - EPS) {
                walls.add(cur);
                cur = new ArrayList<>();
            }
            cur.add(i);
            edge = Analysis.larger(edge, p.x2());
        }
        walls.add(cur);
        if (walls.size() < 2) {
            return null;
        }
        double[] moments = new double[walls.size()];
        Models.Sum all = new Models.Sum();
        for (int k = 0; k < moments.length; k++) {
            Models.Sum m = new Models.Sum();
            for (int i : walls.get(k)) {
                Placement p = ps.get(i);
                m.add(p.item.weight * (p.y + p.w / 2 - W / 2));
            }
            moments[k] = m.value();
            all.add(moments[k]);
        }
        double before = Math.abs(all.value());
        double running = 0.0;
        boolean[] flip = new boolean[moments.length];
        List<Integer> heaviest = new ArrayList<>();
        for (int k = 0; k < moments.length; k++) {
            heaviest.add(k);
        }
        heaviest.sort((a, b) -> Models.cmp(-Math.abs(moments[a]), -Math.abs(moments[b])));
        for (int k : heaviest) {
            if (Math.abs(running - moments[k]) < Math.abs(running + moments[k])) {
                running -= moments[k];
                flip[k] = true;
            } else {
                running += moments[k];
            }
        }
        if (Math.abs(running) > before - 0.01 * total * W / 2) {        // not worth it: gain under 1%
            return null;
        }
        boolean[] flipped = new boolean[ps.size()];
        for (int k = 0; k < flip.length; k++) {
            if (flip[k]) {
                for (int i : walls.get(k)) {
                    flipped[i] = true;
                }
            }
        }
        List<Placement> mirrored = new ArrayList<>(ps.size());
        for (int i = 0; i < ps.size(); i++) {
            Placement p = ps.get(i);
            mirrored.add(flipped[i] ? p.withY(W - p.y2()) : p.copy());
        }
        PackResult out = res.copy();
        out.placements = mirrored;
        out.strategy = res.strategy + ", walls alternated for side balance";
        out.metrics = new LinkedHashMap<>();
        out.analysis = new LinkedHashMap<>();
        out.validation = new LinkedHashMap<>();
        out.labels = new ArrayList<>();
        return out;
    }

    public static PackResult planPass(Truck truck, List<ItemType> items, PackOptions opts, Variant variant) {
        return planPass(truck, items, opts, variant, null, null, null);
    }

    private static Map<Integer, Integer> perLine(List<Placement> placements) {
        Map<Integer, Integer> counts = new LinkedHashMap<>();
        if (placements != null) {
            for (Placement p : placements) {
                counts.merge(p.line, 1, Integer::sum);
            }
        }
        return counts;
    }

    /**
     * One pass that also keeps orders and product sets complete.
     *
     * <p>The constructive pass loads what fits. If that leaves an order half on the trailer, or
     * chairs without their table, the pass is run again with less freight until what is on the
     * trailer is whole: an order that cannot be completed is left out entirely, and a product set
     * is cut back to the number of complete sets that fit. Freight left behind for that reason is
     * reported with the reason "group" or "set".
     *
     * <p>This is a search by trial, not a proof: leaving out a different order might have let
     * more on.
     */
    public static PackResult planPass(Truck truck, List<ItemType> items, PackOptions opts, Variant variant,
                                      Double slab, Double deadline, List<Placement> standing) {
        if (!(opts.keepGroups || !opts.sets.isEmpty())) {
            return Packer.runVariant(truck, items, opts, variant, slab, deadline, standing);
        }
        Map<Integer, Integer> already = perLine(standing);
        List<ItemType> wanted = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            ItemType it = items.get(i);
            wanted.add(it.withQuantity(it.quantity + already.getOrDefault(i, 0)));
        }
        Set<String> standingGroups = new HashSet<>();
        for (int i : already.keySet()) {
            String g = items.get(i).group;
            if (g != null && !g.isEmpty()) {
                standingGroups.add(g);
            }
        }
        Map<String, List<Integer>> linesOf = new LinkedHashMap<>();
        for (ProductSet s : opts.sets) {
            for (ProductSet.Part part : s.parts()) {
                List<Integer> lines = new ArrayList<>();
                for (int i = 0; i < items.size(); i++) {
                    if (part.itemId().equals(items.get(i).itemId)) {
                        lines.add(i);
                    }
                }
                linesOf.put(part.itemId(), lines);
            }
        }
        // complete sets to aim for: at most what is there
        Map<String, Integer> target = new LinkedHashMap<>();
        for (ProductSet s : opts.sets) {
            int fewest = 0;
            boolean first = true;
            for (ProductSet.Part part : s.parts()) {
                int there = 0;
                for (int i : linesOf.get(part.itemId())) {
                    there += wanted.get(i).quantity;
                }
                int sets = Math.floorDiv(there, part.units());
                if (first || sets < fewest) {
                    fewest = sets;
                    first = false;
                }
            }
            target.put(s.name(), fewest);
        }
        Set<String> leftOut = new HashSet<>();
        Map<Integer, String> why = new LinkedHashMap<>();
        PackResult res = null;
        for (int attempt = 0; attempt < 48; attempt++) {
            int[] caps = new int[items.size()];
            for (int i = 0; i < caps.length; i++) {
                ItemType it = items.get(i);
                caps[i] = it.group != null && !it.group.isEmpty() && leftOut.contains(it.group) ? 0 : it.quantity;
            }
            for (ProductSet s : opts.sets) {
                for (ProductSet.Part part : s.parts()) {
                    int there = 0;
                    for (int i : linesOf.get(part.itemId())) {
                        there += already.getOrDefault(i, 0);
                    }
                    int more = Math.max(0, target.get(s.name()) * part.units() - there);
                    for (int i : linesOf.get(part.itemId())) {
                        int take = Math.min(caps[i], more);
                        if (take < caps[i]) {
                            why.putIfAbsent(i, "set");
                        }
                        caps[i] = take;
                        more -= take;
                    }
                }
            }
            List<ItemType> capped = new ArrayList<>();
            for (int i = 0; i < caps.length; i++) {
                capped.add(items.get(i).withQuantity(caps[i]));
            }
            res = Packer.runVariant(truck, capped, opts, variant, slab, deadline, standing);
            Map<Integer, Integer> loaded = perLine(res.placements);
            boolean changed = false;
            for (ProductSet s : opts.sets) {
                int t = target.get(s.name());
                Map<String, Integer> have = new LinkedHashMap<>();
                for (ProductSet.Part part : s.parts()) {
                    int n = 0;
                    for (int i : linesOf.get(part.itemId())) {
                        n += loaded.getOrDefault(i, 0);
                    }
                    have.put(part.itemId(), n);
                }
                boolean lacking = false;
                for (ProductSet.Part part : s.parts()) {
                    if (have.get(part.itemId()) < t * part.units()) {
                        lacking = true;
                        break;
                    }
                }
                if (t > 0 && lacking) {
                    int complete = 0;
                    boolean first = true;
                    for (ProductSet.Part part : s.parts()) {
                        int sets = Math.floorDiv(have.get(part.itemId()), part.units());
                        if (first || sets < complete) {
                            complete = sets;
                            first = false;
                        }
                    }
                    // aim for what was reached; if not even one set came together, try half as many
                    target.put(s.name(), 1 <= complete && complete < t ? complete : Math.floorDiv(t, 2));
                    changed = true;
                }
            }
            if (!changed && opts.keepGroups) {
                List<Verify.GroupGap> partial = new ArrayList<>();
                for (Verify.GroupGap g : Verify.incompleteGroups(wanted, loaded, null, opts.splitGroups)) {
                    if (!leftOut.contains(g.group()) && !standingGroups.contains(g.group())) {
                        partial.add(g);
                    }
                }
                if (!partial.isEmpty()) {
                    // one order at a time (the least important, then the one furthest from complete):
                    // leaving it out may be what lets the others on. After a few rounds, all at once.
                    Map<String, Integer> prio = new LinkedHashMap<>();
                    for (Verify.GroupGap g : partial) {
                        Integer top = null;
                        for (ItemType it : items) {
                            if (g.group().equals(it.group) && (top == null || it.priority > top)) {
                                top = it.priority;
                            }
                        }
                        prio.put(g.group(), top);
                    }
                    partial.sort((a, b) -> {
                        int c = Integer.compare(prio.get(a.group()), prio.get(b.group()));
                        if (c == 0) {
                            c = Models.cmp((double) a.have() / (double) a.want(), (double) b.have() / (double) b.want());
                        }
                        return c != 0 ? c : Models.compareText(a.group(), b.group());
                    });
                    for (Verify.GroupGap g : attempt >= 8 ? partial : partial.subList(0, 1)) {
                        leftOut.add(g.group());
                        for (int i = 0; i < items.size(); i++) {
                            if (g.group().equals(items.get(i).group)) {
                                why.put(i, "group");
                            }
                        }
                        changed = true;
                    }
                }
            }
            if (!changed) {
                break;
            }
        }
        // report against what was asked for, not against the reduced quantities
        Map<Integer, Integer> loaded = new LinkedHashMap<>();
        for (Placement p : res.placements) {
            loaded.merge(p.line, 1, Integer::sum);
            p.item = items.get(p.line);
        }
        Map<Integer, String> reasons = new LinkedHashMap<>();
        for (Unplaced u : res.unplacedDetail) {
            reasons.put(u.line, u.reason);
        }
        res.unplaced = new ArrayList<>();
        res.unplacedDetail = new ArrayList<>();
        int asked = 0;
        Models.Sum volume = new Models.Sum();
        for (int i = 0; i < items.size(); i++) {
            ItemType it = items.get(i);
            int missing = it.quantity - (loaded.getOrDefault(i, 0) - already.getOrDefault(i, 0));
            if (missing > 0) {
                res.unplaced.add(new PackResult.Left(it, missing));
                String reason = why.get(i);
                if (reason == null || reason.isEmpty()) {
                    reason = reasons.getOrDefault(i, "space");
                }
                res.unplacedDetail.add(new Unplaced(i, it, missing, reason));
            }
            asked += it.quantity;
            volume.add(it.volume() * it.quantity);
        }
        Models.Sum standingVolume = new Models.Sum();
        if (standing != null) {
            for (Placement p : standing) {
                standingVolume.add(p.l * p.w * p.h);
            }
        }
        res.totalUnits = asked + (standing == null ? 0 : standing.size());
        res.totalVolume = volume.value() + standingVolume.value();
        return res;
    }

    /** Order, check and assess a plan. False if the checker found a broken rule. */
    private static boolean finish(PackResult res, PackOptions opts, List<ItemType> items, boolean reorder) {
        if (reorder && !opts.enforceAccess) {
            res.placements = Verify.sequence(res.placements);
        }
        res.validation = Verify.evaluate(res.truck, res.placements, opts, items);
        measure(res, opts);
        res.analysis.put("stability", Analysis.stabilityReport(res.truck, res.placements, opts));
        res.analysis.put("unloading", Analysis.unloadingReport(res.placements, opts));
        res.metrics.put("scores", Analysis.score(res));
        return Py.b(res.validation.get("ok"));
    }

    /** Names the plan that leads on a figure, unless all plans are level on it. */
    private static void crown(List<PackResult> alternatives, String label, ToDoubleFunction<PackResult> value,
                              boolean highest) {
        double[] values = new double[alternatives.size()];
        for (int k = 0; k < values.length; k++) {
            values[k] = value.applyAsDouble(alternatives.get(k));
        }
        int hi = 0;
        int lo = 0;
        for (int k = 1; k < values.length; k++) {
            if (values[k] > values[hi]) {
                hi = k;
            }
            if (values[k] < values[lo]) {
                lo = k;
            }
        }
        if (values[hi] == values[lo]) {
            return;                     // all the same: the label would say nothing
        }
        alternatives.get(highest ? hi : lo).labels.add(label);
    }

    private static void label(List<PackResult> alternatives, PackOptions opts) {
        if (alternatives.isEmpty()) {
            return;
        }
        alternatives.get(0).labels.add("Recommended");
        if (alternatives.size() < 2) {
            return;
        }
        crown(alternatives, "Most volume", r -> metric(r, "volume"), true);
        crown(alternatives, "Most items", r -> metric(r, "units"), true);
        crown(alternatives, "Shortest load", r -> metric(r, "load_length"), false);
        crown(alternatives, "Best weight balance", r -> scoreOf(r, "balance"), true);
        crown(alternatives, "Most stable", r -> scoreOf(r, "stability"), true);
        crown(alternatives, "Easiest unloading", r -> scoreOf(r, "unloading"), true);
        crown(alternatives, "Most complete orders", r -> orderCount(r, "complete"), true);
        crown(alternatives, "Fastest to load", r -> metric(r, "loading_time_s") / Math.max(1.0, metric(r, "units")),
                false);
    }

    private static boolean holds(List<PackResult> list, PackResult r) {
        for (PackResult x : list) {
            if (x == r) {
                return true;
            }
        }
        return false;
    }

    private static int unitsAsked(List<ItemType> items) {
        int n = 0;
        for (ItemType it : items) {
            n += it.quantity;
        }
        return n;
    }

    private static double volumeAsked(List<ItemType> items) {
        Models.Sum v = new Models.Sum();
        for (ItemType it : items) {
            v.add(it.volume() * it.quantity);
        }
        return v.value();
    }

    private static double volumeOf(List<Placement> placements) {
        Models.Sum v = new Models.Sum();
        for (Placement p : placements) {
            v.add(p.l * p.w * p.h);
        }
        return v.value();
    }

    public static Optimization optimize(Truck truck, List<ItemType> items) {
        return optimize(truck, items, null);
    }

    /** Plan a load: try several passes, check them, and rank them for {@code options.mode}. */
    public static Optimization optimize(Truck truck, List<ItemType> items, PackOptions options) {
        PackOptions opts = options != null ? options : new PackOptions();
        if (!Models.MODES.contains(opts.mode)) {
            throw new IllegalArgumentException("Unknown optimization mode " + Models.quoted(opts.mode) + ".");
        }
        checkInputs(truck, items);
        double t0 = Py.perfCounter();
        List<String> notes = new ArrayList<>();
        List<Variant> variants = buildVariants(opts, items);
        double slab = Packer.slabSize(items);
        double soft = t0 + Analysis.larger(0.2, opts.timeLimit) * 0.7;
        double hard = t0 + Analysis.larger(0.2, opts.timeLimit) * 3 + 5;

        List<PackResult> candidates = new ArrayList<>();
        Set<List<List<Double>>> seen = new HashSet<>();
        int run = 0;
        for (Variant v : variants) {
            if (run != 0 && Py.perfCounter() > soft) {
                break;
            }
            PackResult res = planPass(truck, items, opts, v, slab, hard, null);
            run++;
            List<List<Double>> sig = res.signature();
            if (seen.contains(sig)) {
                continue;
            }
            seen.add(sig);
            measure(res, opts);
            candidates.add(res);
        }
        if (run < variants.size()) {
            notes.add("Tried " + run + " of " + variants.size() + " packing variants within the time limit.");
        }

        // Shortlist: the leaders for the chosen mode plus the leader for each other objective,
        // so the user can compare real alternatives.
        List<PackResult> ordered = rank(opts.mode, candidates);
        List<PackResult> shortlist = new ArrayList<>(ordered.subList(0, Math.min(4, ordered.size())));
        List<String> others = new ArrayList<>(
                List.of("max_volume", "max_items", "min_length", "weight_balance", "fast_loading"));
        for (ItemType it : items) {
            if (it.group != null && !it.group.isEmpty()) {
                others.add("max_orders");
                break;
            }
        }
        for (String other : others) {
            List<PackResult> lead = rank(other, candidates);
            if (!lead.isEmpty() && !holds(shortlist, lead.get(0))) {
                shortlist.add(lead.get(0));
            }
        }

        List<PackResult> finished = new ArrayList<>();
        int rejected = 0;
        boolean distanceRule = false;
        for (Segregation r : opts.segregation) {
            if ("distance".equals(r.kind())) {
                distanceRule = true;
            }
        }
        for (PackResult res : shortlist.subList(0, Math.min(9, shortlist.size()))) {
            List<PackResult> pool = new ArrayList<>();
            pool.add(res);
            // mirrored walls would move freight across a separation distance, so not with such rules
            // ...and into built-in structures, so not in a trailer that has any
            if ((opts.mode.equals("weight_balance") || opts.mode.equals("balanced")) && truck.obstacles.isEmpty()
                    && !distanceRule) {
                PackResult mirrored = mirrorWalls(res, opts);
                if (mirrored != null) {
                    pool.add(0, mirrored);
                }
            }
            for (PackResult cand : pool) {
                if (finish(cand, opts, items, true)) {
                    finished.add(cand);
                    break;
                }
                rejected++;
            }
        }
        if (rejected != 0) {
            notes.add(rejected + " candidate plan(s) were discarded by the plan checker.");
        }

        List<PackResult> ranked = rank(opts.mode, finished);
        List<PackResult> alternatives =
                new ArrayList<>(ranked.subList(0, Math.min(Math.max(1, opts.maxAlternatives), ranked.size())));
        if (alternatives.isEmpty()) {
            // Nothing survived the checker (should not happen): return an empty, valid plan.
            PackResult empty = new PackResult(truck, new ArrayList<>(), "none", opts.mode);
            empty.totalUnits = unitsAsked(items);
            empty.totalVolume = volumeAsked(items);
            finish(empty, opts, null, true);    // (an empty plan is checked without the freight list: nothing is on it)
            alternatives = new ArrayList<>();
            alternatives.add(empty);
            notes.add("No candidate plan passed the plan checker.");
        }
        label(alternatives, opts);
        PackResult best = alternatives.get(0);
        for (Unplaced u : best.unplacedDetail) {
            if ("time".equals(u.reason)) {
                notes.add("Planning stopped at the time limit before every item was tried. "
                        + "Raise the time limit to plan the remaining freight.");
                break;
            }
        }
        if (opts.mode.equals("delivery_stop") && !opts.enforceAccess) {
            notes.add("Delivery-stop order needs the loading-access rule: it is reported but not enforced.");
        }
        return new Optimization(best, alternatives, opts.mode, opts, variants.size(), run,
                Py.round(Py.perfCounter() - t0, 3), notes);
    }

    /**
     * One plan for each objective in {@code modes}, for a side-by-side comparison.
     *
     * <p>Each plan is the best this engine found for its objective in an equal share of the time
     * limit, and each has been through the independent checker. Two objectives may lead to the
     * same arrangement; it is then returned once, named for both. The plans are ranked for
     * {@code options.mode}.
     */
    public static Optimization compare(Truck truck, List<ItemType> items, PackOptions options, List<String> modes) {
        PackOptions opts = options != null ? options : new PackOptions();
        List<String> wanted = new ArrayList<>();
        for (int i = 0; i < modes.size(); i++) {
            String m = modes.get(i);
            if (Models.MODES.contains(m) && !modes.subList(0, i).contains(m)) {
                wanted.add(m);
            }
        }
        if (wanted.isEmpty()) {
            return optimize(truck, items, opts);
        }
        double t0 = Py.perfCounter();
        double share = Analysis.larger(0.3, opts.timeLimit / wanted.size());
        Map<List<List<Double>>, PackResult> found = new LinkedHashMap<>();
        Map<List<List<Double>>, List<String>> won = new LinkedHashMap<>();
        List<String> notes = new ArrayList<>();
        int run = 0;
        int total = 0;
        for (String mode : wanted) {
            Optimization result = optimize(truck, items,
                    opts.toBuilder().mode(mode).timeLimit(share).maxAlternatives(1).build());
            PackResult best = result.best;
            List<List<Double>> sig = best.signature();
            if (!found.containsKey(sig)) {
                best.labels = new ArrayList<>();
                best.mode = opts.mode;
                found.put(sig, best);
            }
            won.computeIfAbsent(sig, k -> new ArrayList<>()).add(Models.MODE_LABELS.get(mode));
            run += result.variantsRun;
            total += result.variantsTotal;
            List<String> fresh = new ArrayList<>();
            for (String n : result.notes) {
                if (!notes.contains(n)) {
                    fresh.add(n);
                }
            }
            notes.addAll(fresh);
        }
        List<PackResult> ranked = rank(opts.mode, new ArrayList<>(found.values()));
        label(ranked, opts);
        for (PackResult res : ranked) {
            List<String> labels = new ArrayList<>();
            for (String name : won.get(res.signature())) {
                labels.add("Best for: " + name);
            }
            labels.addAll(res.labels);
            res.labels = labels;
        }
        notes.add(0, "One plan was searched for each of " + wanted.size() + " objectives, " + Py.fixed(share, 1)
                + " s each. " + ranked.size() + " different plan(s) came out.");
        return new Optimization(ranked.get(0), ranked, opts.mode, opts, total, run,
                Py.round(Py.perfCounter() - t0, 3), notes);
    }

    private record Fault(long step, String code) {
    }

    private static Fault fault(Object violation) {
        Map<String, Object> v = Py.map(violation);
        return new Fault(Py.i(v.get("step")), Py.s(v.get("code")));
    }

    public static Optimization extend(Truck truck, List<Placement> standing, List<ItemType> items) {
        return extend(truck, standing, items, null);
    }

    /**
     * Add freight to a load without moving what is on it.
     *
     * <p>{@code standing} are the placements that stay exactly where they are (in loading order).
     * {@code items} is the whole freight list: the lines of the standing freight (a placement's
     * {@code line} is its index here) and the lines that could be added. A line's
     * {@code quantity} is how many more of it may be loaded; give 0 for lines that are only
     * standing.
     *
     * <p>Every candidate is found by actually placing the units, under the same rules as a new
     * plan, and the combined arrangement is replayed by the independent checker. Faults that the
     * standing freight has by itself are reported but do not disqualify an addition; anything the
     * addition causes does.
     */
    public static Optimization extend(Truck truck, List<Placement> standing, List<ItemType> items,
                                      PackOptions options) {
        PackOptions opts = options != null ? options : new PackOptions();
        checkInputs(truck, items);
        for (Placement p : standing) {
            if (!(0 <= p.line && p.line < items.size())) {
                throw new IllegalArgumentException(
                        "A standing placement refers to a freight line that is not in the list.");
            }
        }
        double t0 = Py.perfCounter();
        List<Placement> inPlace = new ArrayList<>();
        for (Placement p : standing) {
            inPlace.add(p.withItem(items.get(p.line)));
        }
        PackResult baseRes = new PackResult(truck, inPlace, "", opts.mode);
        Set<Fault> baseline = new HashSet<>();
        for (Object v : Py.list(Verify.evaluate(truck, baseRes.placements, opts).get("violations"))) {
            baseline.add(fault(v));
        }
        List<ItemType> toAdd = new ArrayList<>();
        for (ItemType it : items) {
            if (it.quantity > 0) {
                toAdd.add(it);
            }
        }
        List<Variant> variants = buildVariants(opts, toAdd.isEmpty() ? items : toAdd);
        double slab = Packer.slabSize(items);
        double soft = t0 + Analysis.larger(0.2, opts.timeLimit) * 0.7;
        double hard = t0 + Analysis.larger(0.2, opts.timeLimit) * 3 + 5;
        List<PackResult> kept = new ArrayList<>();
        Set<List<List<Double>>> seen = new HashSet<>();
        int run = 0;
        int rejected = 0;
        for (Variant v : variants) {
            if (run != 0 && Py.perfCounter() > soft) {
                break;
            }
            PackResult res = planPass(truck, items, opts, v, slab, hard, baseRes.placements);
            run++;
            List<List<Double>> sig = res.signature();
            if (seen.contains(sig)) {
                continue;
            }
            seen.add(sig);
            finish(res, opts, null, false);
            boolean caused = false;
            for (Object violation : Py.list(res.validation.get("violations"))) {
                if (!baseline.contains(fault(violation))) {
                    caused = true;
                    break;
                }
            }
            if (caused) {
                rejected++;
                continue;
            }
            res.validation.put("standing_faults", (long) baseline.size());
            res.metrics.put("added_units", (long) (res.placements.size() - standing.size()));
            res.metrics.put("added_volume", Py.round(
                    volumeOf(res.placements.subList(Math.min(standing.size(), res.placements.size()),
                            res.placements.size())) / 1e6, 4));
            kept.add(res);
        }
        List<String> notes = new ArrayList<>();
        if (rejected != 0) {
            notes.add(rejected + " candidate addition(s) were discarded by the plan checker.");
        }
        if (run < variants.size()) {
            notes.add("Tried " + run + " of " + variants.size() + " packing variants within the time limit.");
        }
        if (kept.isEmpty()) {
            PackResult nothing = baseRes.copy();
            nothing.placements = new ArrayList<>(baseRes.placements);
            nothing.unplacedDetail = new ArrayList<>();
            nothing.unplaced = new ArrayList<>();
            for (int i = 0; i < items.size(); i++) {
                ItemType it = items.get(i);
                if (it.quantity != 0) {
                    nothing.unplacedDetail.add(new Unplaced(i, it, it.quantity, "space"));
                    nothing.unplaced.add(new PackResult.Left(it, it.quantity));
                }
            }
            nothing.totalUnits = standing.size() + unitsAsked(items);
            nothing.totalVolume = volumeOf(standing) + volumeAsked(items);
            finish(nothing, opts, null, false);
            nothing.metrics.put("added_units", 0L);
            nothing.metrics.put("added_volume", 0.0);
            kept.add(nothing);
        }
        boolean byUnits = opts.mode.equals("max_items");
        kept.sort((a, b) -> {
            int c = Models.cmp(metric(b, byUnits ? "added_units" : "added_volume"),
                    metric(a, byUnits ? "added_units" : "added_volume"));
            if (c == 0) {
                c = Models.cmp(metric(b, "added_units"), metric(a, "added_units"));
            }
            return c != 0 ? c : Models.cmp(-metric(b, "load_length"), -metric(a, "load_length"));
        });
        List<PackResult> alternatives =
                new ArrayList<>(kept.subList(0, Math.min(Math.max(1, opts.maxAlternatives), kept.size())));
        label(alternatives, opts);
        return new Optimization(alternatives.get(0), alternatives, opts.mode, opts, variants.size(), run,
                Py.round(Py.perfCounter() - t0, 3), notes);
    }

    /** What is left of a trailer: the clear block at the doors, and volume and payload overall. */
    public static Map<String, Object> freeSpace(Truck truck, List<Placement> placements) {
        double length = 0.0;
        boolean any = false;
        for (Placement p : placements) {
            if (!any || p.x2() > length) {
                length = p.x2();
                any = true;
            }
        }
        for (Obstacle o : truck.obstacles) {
            if (!any || o.x2() > length) {
                length = o.x2();
                any = true;
            }
        }
        double used = volumeOf(placements);
        Models.Sum weights = new Models.Sum();
        Models.Sum freight = new Models.Sum();
        for (Placement p : placements) {
            weights.add(p.item.weight);
            if (p.z <= EPS) {
                freight.add(p.l * p.w);
            }
        }
        Models.Sum built = new Models.Sum();
        for (Obstacle o : truck.obstacles) {
            if (o.z() <= EPS) {
                built.add(o.length() * o.width());
            }
        }
        double weight = weights.value();
        double floor = freight.value() + built.value();
        double clear = Analysis.larger(0.0, truck.length - length);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("clear_length", Py.round(clear, 2));        // full width and height, at the doors
        out.put("clear_width", Py.round(truck.width, 2));
        out.put("clear_height", Py.round(truck.height, 2));
        out.put("clear_volume", Py.round(clear * truck.width * truck.height / 1e6, 4));
        // everything not filled, gaps included
        out.put("free_volume", Py.round(Analysis.larger(0.0, truck.usableVolume() - used) / 1e6, 4));
        out.put("free_floor", Py.round(Analysis.larger(0.0, truck.length * truck.width - floor) / 1e4, 4));
        out.put("payload_left", truck.maxWeight == INF ? null
                : (Object) Py.round(Analysis.larger(0.0, truck.maxWeight - weight), 3));
        return out;
    }

    public static PackResult assess(Truck truck, List<Placement> placements) {
        return assess(truck, placements, null, null, "");
    }

    public static PackResult assess(Truck truck, List<Placement> placements, PackOptions options) {
        return assess(truck, placements, options, null, "");
    }

    /**
     * Check and measure an arrangement exactly as given, in the order given.
     *
     * <p>{@link #optimize} builds its own plans. This is for an arrangement that comes from
     * somewhere else: freight that is already on the trailer followed by a new plan for the rest,
     * or a stored plan that is checked again before it is used. Nothing is moved or re-ordered;
     * the independent checker replays the steps and reports what it finds.
     */
    public static PackResult assess(Truck truck, List<Placement> placements, PackOptions options,
                                    List<Unplaced> unplaced, String strategy) {
        PackOptions opts = options != null ? options : new PackOptions();
        PackResult res = new PackResult(truck, new ArrayList<>(placements), strategy, opts.mode);
        res.unplacedDetail = unplaced == null ? new ArrayList<>() : new ArrayList<>(unplaced);
        res.unplaced = new ArrayList<>();
        int left = 0;
        Models.Sum leftVolume = new Models.Sum();
        for (Unplaced u : res.unplacedDetail) {
            res.unplaced.add(new PackResult.Left(u.item, u.count));
            left += u.count;
            leftVolume.add(u.item.volume() * u.count);
        }
        res.totalUnits = res.placements.size() + left;
        res.totalVolume = volumeOf(res.placements) + leftVolume.value();
        res.validation = Verify.evaluate(truck, res.placements, opts);
        measure(res, opts);
        res.analysis.put("stability", Analysis.stabilityReport(truck, res.placements, opts));
        res.analysis.put("unloading", Analysis.unloadingReport(res.placements, opts));
        res.metrics.put("scores", Analysis.score(res));
        return res;
    }

    public static PackResult pack(Truck truck, List<ItemType> items) {
        return pack(truck, items, null, null);
    }

    public static PackResult pack(Truck truck, List<ItemType> items, List<String> strategies) {
        return pack(truck, items, strategies, null);
    }

    /**
     * The entry point of the first engine version: try several orderings and keep the plan that
     * loads the most volume.
     *
     * <p>With {@code options} the full rule set and objectives are available; without, the plan
     * is the fullest one found (then the shortest), under the current safety rules.
     */
    public static PackResult pack(Truck truck, List<ItemType> items, List<String> strategies, PackOptions options) {
        PackOptions opts = options != null ? options : PackOptions.builder().mode("max_volume").build();
        if (strategies != null && !strategies.isEmpty()) {
            opts = opts.withStrategies(new ArrayList<>(strategies));
        }
        return optimize(truck, items, opts).best;
    }
}
