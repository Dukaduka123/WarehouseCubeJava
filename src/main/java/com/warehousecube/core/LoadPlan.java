package com.warehousecube.core;

import com.warehousecube.engine.PackOptions;
import com.warehousecube.engine.Truck;
import com.warehousecube.util.Json;
import com.warehousecube.util.Py;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.UUID;
import java.util.function.DoubleSupplier;
import java.util.function.Supplier;

/**
 * Loading pallets into the trailer: floor positions, double stacks, the two planning modes,
 * replanning around what is already loaded, and the loader's confirmations.
 *
 * <p>The loading unit here is the pallet. Each pallet goes to the engine as one piece of freight
 * with its outline and gross weight, so the trailer is planned by the same engine, under the same
 * rules, as a box-level plan, and every result goes through the same two independent checks
 * ({@link Planner#buildPlan}).
 *
 * <p>Double stacks are decided here, before the engine runs, because "the upper pallet is short
 * enough" is not a reason to stack. A pair is formed only when the checks in {@link #pairCheck}
 * pass; the engine then places the pair as one column, and the finished plan is re-checked with
 * the two pallets as separate units (the lower one carrying the upper one's weight). A pair is
 *
 * <ul>
 * <li><b>verified</b>: both gross weights are known and someone stated, or the boxes' ratings and
 * a confirmed arrangement show, that the lower pallet carries the upper one;
 * <li><b>forecast</b>: one of the two is not built yet; the figures are estimates;
 * <li><b>unverified</b>: information is missing. Not used unless the user allows unverified
 * stacks, and then shown as unverified everywhere.
 * </ul>
 *
 * <p>Nothing here marks a pallet as loaded. That takes {@link #aConfirmLoad}: the loader names the
 * pallet (label or barcode) and says it is on the trailer, as planned or somewhere else.
 */
public final class LoadPlan {
    private LoadPlan() {
    }

    /** Centimetres an upper pallet may be larger than the one it stands on. */
    public static final double FIT_TOL = 2.5;
    public static final List<String> REAL = List.of("loaded", "ready");
    public static final Map<String, String> KIND_LABELS = kindLabels();

    private static Map<String, String> kindLabels() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("loaded", "Loaded");
        m.put("ready", "Packed, ready to load");
        m.put("in_packing", "Still in packing");
        m.put("forecast", "Proposed future pallet");
        return Collections.unmodifiableMap(m);
    }

    /** The forecasts worked out so far, by a fingerprint of the boxes they were made from. */
    static final Map<String, Palletize.Arranged> FORECASTS = new LinkedHashMap<>();

    // ------------------------------------------------------------------------ types and hooks

    /** A pallet that stays exactly where it is in the next layout: the unit, its freight line and its row. */
    public record Kept(Map<String, Object> unit, Map<String, Object> line, Map<String, Object> row) {
    }

    /** What {@link #match} found: the pairs, and the pallets that could not be verified for stacking. */
    public record Matched(List<Map<String, Object>> pairs, List<Map<String, Object>> unverified) {
    }

    /** The best layout, the pallets that could not be verified for stacking, and notes. */
    public record Best(Layout best, List<Map<String, Object>> unverified, List<String> notes) {
    }

    /** A fingerprint of what a plan was made from, and the figures it was taken of. */
    public record Fingerprint(String digest, Map<String, Object> snapshot) {
    }

    /** A number to maximise second when layouts are compared: the freight a later phase still fits. */
    public interface Then {
        long fit(Layout result);

        /** The most {@link #fit} can give. */
        long total();
    }

    /** One attempt at loading: the checked plan and, per unit, where it went. */
    public static final class Layout {
        public Map<String, Object> plan;
        /** The unit of each line of the plan. */
        public List<Map<String, Object>> units;
        /** By label: {@code index}, {@code tier}, {@code on}, {@code under}, {@code stack}, {@code stack_reasons}, {@code unplaced}. */
        public Map<String, Map<String, Object>> info;
        public List<Map<String, Object>> pairs;
        /** How many of the asked units have a place, and the volume of their boxes. */
        long placed;
        Number volume;
        long then;
        Layout later;
    }

    /** The search for floor positions, as this class calls it. */
    @FunctionalInterface
    interface TruckPlanner {
        Map<String, Object> plan(Map<String, Object> truck, List<Map<String, Object>> lines, Map<String, Object> settings,
                Planner.Progress progress, List<Map<String, Object>> keepRows);
    }

    static TruckPlanner planner = LoadPlan::planTruck;

    /** The clock for run times. */
    static DoubleSupplier perf = Py::perfCounter;

    /** Ten hex digits for the id of a new plan. */
    static Supplier<String> ids = LoadPlan::randomHex;

    static Map<String, Object> planTruck(Map<String, Object> truck, List<Map<String, Object>> lines,
            Map<String, Object> settings, Planner.Progress progress, List<Map<String, Object>> keepRows) {
        return Planner.planTruck(truck, lines, settings, progress, 1, null, "", "", keepRows, 20240601);
    }

    static String randomHex() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 10);
    }

    // ------------------------------------------------------------------------ small helpers
    private static double d(Object v) {
        return ((Number) v).doubleValue();
    }

    /** A value a record must have: there is no going on without it. */
    private static Object need(Map<String, Object> m, String key) {
        if (!m.containsKey(key)) {
            throw new Values.Refused("no " + key);
        }
        return m.get(key);
    }

    private static int index(Object v) {
        return ((Number) v).intValue();
    }

    private static String plural(long n) {
        return n != 1 ? "s" : "";
    }

    /** The smallest of the values that are there, the first of equals; null when there is none. */
    private static Object smallest(Iterable<?> values) {
        Object best = null;
        for (Object v : values) {
            if (v != null && (best == null || Values.lt(v, best))) {
                best = v;
            }
        }
        return best;
    }

    private static List<Object> sortedTexts(Set<String> values) {
        List<String> out = new ArrayList<>(values);
        out.sort(Json::compareCodePoints);
        return new ArrayList<>(out);
    }

    private static int byNumber(Object a, Object b) {
        return Values.lt(a, b) ? -1 : (Values.lt(b, a) ? 1 : 0);
    }

    private static List<Map<String, Object>> byStep(List<Map<String, Object>> rows) {
        List<Map<String, Object>> out = new ArrayList<>(rows);
        out.sort((a, b) -> byNumber(a.get("step"), b.get("step")));
        return out;
    }

    private static List<Object> unique(List<String> texts) {
        return new ArrayList<>(new LinkedHashSet<>(texts));
    }

    private static Map<String, Object> pick(Map<String, Object> from, String... keys) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (String k : keys) {
            out.put(k, need(from, k));
        }
        return out;
    }

    private static List<Map<String, Object>> unitsOf(Map<String, Object> record) {
        if (!Py.truthy(record) || !record.containsKey("units")) {
            return List.of();
        }
        return Py.maps(record.get("units"));
    }

    private static long quantity(Map<String, Object> line) {
        Object q = line.get("quantity");
        boolean number = q instanceof Number n && !(q instanceof Boolean) && !(Py.isFloat(q) && Double.isNaN(n.doubleValue()));
        if (!(number || q instanceof Boolean) || !Values.gt(q, 0L)) {
            return 0L;
        }
        Number n = Values.toInt(q);
        return n instanceof java.math.BigInteger ? Long.MAX_VALUE : n.longValue();
    }

    // ------------------------------------------------------------------------------- the units
    private static Object stop(Map<String, Object> project, Map<String, Object> palletView) {
        Map<String, Map<String, Object>> byId = Warehouse.linesById(project);
        List<Object> stops = new ArrayList<>();
        for (Map<String, Object> c : Py.maps(palletView.get("contents"))) {
            stops.add(need(lineOf(byId, c.get("line_id")), "delivery_stop"));
        }
        return smallest(stops);
    }

    private static Map<String, Object> lineOf(Map<String, Map<String, Object>> byId, Object lineId) {
        Map<String, Object> line = byId.get(lineId);
        if (line == null) {
            throw new Values.Refused("no line " + Values.repr(lineId));
        }
        return line;
    }

    /**
     * The pallet this one stands on when it reaches the trailer: a stack already built, or one of
     * an approved stacking of whole pallets (stacks are built and banded before loading).
     */
    public static Object standsOn(Map<String, Object> project, Map<String, Object> pallet) {
        if (Py.truthy(pallet.get("stacked_on"))) {
            return pallet.get("stacked_on");
        }
        for (Map<String, Object> c : Py.maps(project.get("consolidations"))) {
            if (Py.eq(c.get("status"), "approved") && Py.eq(c.get("kind"), "stack")) {
                for (Map<String, Object> t : Py.maps(c.get("transfers"))) {
                    if (Warehouse.keyOf(t.get("from")).equals(Warehouse.keyOf(pallet.get("label")))) {
                        return t.get("to");
                    }
                }
            }
        }
        return null;
    }

    static Map<String, Object> unit(Map<String, Object> project, Map<String, Object> pallet, Map<String, Object> v,
            String kind) {
        Map<String, Object> cap = Palletize.stackCapacity(project, pallet, v);
        return Py.dict(
                "label", pallet.get("label"), "kind", kind, "forecast", kind.equals("in_packing") || kind.equals("forecast"),
                "l", v.get("length_cm"), "w", v.get("width_cm"), "h", v.get("height_cm"), "dims_source", v.get("dims_source"),
                "gross_kg", v.get("gross_kg"), "weight_status", v.get("weight_status"),
                "destination", v.get("destination"), "stop", stop(project, v), "categories", v.get("categories"),
                "capacity", cap, "may_top", pallet.get("may_top"),
                "boxes", v.get("boxes"), "product_volume_m3", v.get("product_volume_m3"), "more_expected", v.get("more_expected"),
                "fits", v.get("fits"), "loaded", pallet.get("loaded"), "stacked_on", standsOn(project, pallet));
    }

    private record Future(List<Map<String, Object>> units, List<String> notes) {
    }

    private static final List<String> MEMO_FIELDS = List.of("length_cm", "width_cm", "height_cm", "weight_kg", "rotation",
            "allowed_up", "stackable", "fragile", "max_load_kg", "max_stack", "category");

    /**
     * Pallets that do not exist yet, for the boxes that are on no pallet: built by the engine from
     * the freight list, per destination. Forecasts, and labelled as such.
     */
    private static Future futurePallets(Map<String, Object> project) {
        Map<String, Long> on = Warehouse.onPallets(project);
        Map<String, Object> s = Py.map(project.get("pallet_settings"));
        Map<String, Map<String, Object>> byId = Warehouse.linesById(project);
        Map<Palletize.Group, Map<String, Long>> groups = new LinkedHashMap<>();
        List<String> notes = new ArrayList<>();
        long skipped = 0;
        for (Map<String, Object> line : Py.maps(project.get("lines"))) {
            Long held = on.get(line.get("id"));
            long free = quantity(line) - (held == null ? 0L : held);
            if (free <= 0) {
                continue;
            }
            if (!Planner.plannable(line)) {
                skipped += free;
                continue;
            }
            groups.computeIfAbsent(Palletize.groupOf(project, line), g -> new LinkedHashMap<>()).put((String) line.get("id"), free);
        }
        if (skipped != 0) {
            notes.add(skipped + " box" + (skipped != 1 ? "es have" : " has") + " no usable dimensions and no pallet: "
                    + "not part of the forecast.");
        }
        Map<String, Object> base = Warehouse.baseOf(project, Py.dict("base", null));
        List<Map<String, Object>> out = new ArrayList<>();
        long n = 0;
        List<Map<String, Object>> loose = new ArrayList<>();
        List<Palletize.Group> order = new ArrayList<>(groups.keySet());
        Collections.sort(order);
        for (Palletize.Group g : order) {
            // the same boxes give the same forecast: remembered, because every change of the
            // project asks for it again
            Map<String, Long> contents = groups.get(g);
            List<String> keys = new ArrayList<>(contents.keySet());
            keys.sort(Json::compareCodePoints);
            List<Object> rows = new ArrayList<>();
            for (String k : keys) {
                List<Object> fields = new ArrayList<>();
                for (String f : MEMO_FIELDS) {
                    fields.add(need(byId.get(k), f));
                }
                rows.add(Py.listOf(k, contents.get(k), fields));
            }
            String memo = Planner.sha1(Json.dumps(
                    Py.listOf(rows, base, need(s, "separation_rules"), project.get("settings")), Json.style().sortKeys()));
            Palletize.Arranged got;
            synchronized (FORECASTS) {
                got = FORECASTS.get(memo);
            }
            if (got == null) {
                try {
                    // enough time for the search to end by itself: cut short, a slower computer (or a larger
                    // freight list) gives other forecast pallets, and review() then says that the freight changed
                    got = Palletize.arrange(project, base, contents, null, 10);
                } catch (Warehouse.WarehouseError e) {
                    continue;
                }
                synchronized (FORECASTS) {
                    FORECASTS.put(memo, got);
                    while (FORECASTS.size() > 64) {
                        FORECASTS.remove(FORECASTS.keySet().iterator().next());
                    }
                }
            }
            for (Map<String, Object> x : got.left()) {
                Map<String, Object> line = lineOf(byId, x.get("line_id"));
                long count = ((Number) x.get("count")).longValue();
                for (long k = 0; k < count; k++) {
                    loose.add(looseUnit(line, loose.size() + 1));
                }
            }
            for (Map<String, Object> u : got.pallets()) {
                n += 1;
                List<Map<String, Object>> boxes = Py.maps(u.get("boxes"));
                Map<String, Object> m = Palletize.measure(project, base, boxes);
                Palletize.Capacity cap = Palletize.derivedCapacity(project, base, boxes, d(s.get("min_top_coverage")));
                Map<String, Object> counts = Py.map(u.get("counts"));
                List<Map<String, Object>> lines = new ArrayList<>();
                for (String k : counts.keySet()) {
                    lines.add(lineOf(byId, k));
                }
                List<Object> contentRows = new ArrayList<>();
                for (Map.Entry<String, Object> e : counts.entrySet()) {
                    Map<String, Object> line = byId.get(e.getKey());
                    contentRows.add(Py.dict("line_id", e.getKey(), "count", e.getValue(), "sku", line.get("sku"),
                            "name", line.get("name")));
                }
                Double kg = cap.kg();
                out.add(Py.dict(
                        "label", String.format(Locale.ROOT, "FUT-%03d", n), "kind", "forecast", "forecast", true,
                        "l", u.get("length_cm"), "w", u.get("width_cm"), "h", u.get("height_cm"), "dims_source", "forecast",
                        "gross_kg", m.get("gross_kg"), "weight_status", m.get("gross_kg") != null ? "known" : "partial",
                        "destination", oneDestination(lines), "stop", smallestStop(lines),
                        "categories", categoriesOf(lines),
                        "capacity", Py.dict("kg", kg, "status", kg != null && kg == 0 ? "no" : "unverified", "reason", cap.why()),
                        "may_top", true,
                        "boxes", m.get("boxes"), "product_volume_m3", m.get("product_volume_m3"), "more_expected", 0L,
                        "fits", true,
                        "loaded", null,
                        "contents", contentRows,
                        "arrangement", Py.dict("boxes", u.get("boxes"), "space", u.get("space"))));
            }
        }
        if (!loose.isEmpty()) {
            Set<Object> skus = new HashSet<>();
            for (Map<String, Object> u : loose) {
                skus.add(Py.maps(u.get("contents")).get(0).get("line_id"));
            }
            notes.add(loose.size() + " unit" + plural(loose.size()) + " of " + skus.size() + " SKU" + plural(skus.size())
                    + " fit on no pallet of the project's pallet type: planned as loose freight, each by its own size and "
                    + "stacking rules.");
        }
        out.addAll(loose);
        return new Future(out, notes);
    }

    /** The one destination of these lines, or nothing when there are several or none. */
    private static Object oneDestination(List<Map<String, Object>> lines) {
        Set<Object> dests = new LinkedHashSet<>();
        for (Map<String, Object> x : lines) {
            if (!"".equals(x.get("destination"))) {
                dests.add(x.get("destination"));
            }
        }
        return dests.size() == 1 ? dests.iterator().next() : "";
    }

    private static Object smallestStop(List<Map<String, Object>> lines) {
        List<Object> stops = new ArrayList<>();
        for (Map<String, Object> x : lines) {
            stops.add(x.get("delivery_stop"));
        }
        return smallest(stops);
    }

    private static List<Object> categoriesOf(List<Map<String, Object>> lines) {
        Set<String> found = new LinkedHashSet<>();
        for (Map<String, Object> x : lines) {
            if (!"".equals(x.get("category"))) {
                found.add((String) x.get("category"));
            }
        }
        return sortedTexts(found);
    }

    /**
     * One piece of freight that goes on the trailer without a pallet, because it fits on none:
     * planned by its own size and by its own stacking rules as the manifest gives them. Loose
     * pieces may stand on other loose pieces when their lines allow it; never on or under a pallet.
     */
    static Map<String, Object> looseUnit(Map<String, Object> line, long n) {
        double volume = d(line.get("length_cm")) * d(line.get("width_cm")) * d(line.get("height_cm")) / 1e6;
        Map<String, Object> capacity;
        if (!Py.truthy(line.get("stackable")) || (Py.truthy(line.get("fragile")) && line.get("max_load_kg") == null)) {
            capacity = Py.dict("kg", 0.0, "status", "no", "reason", "The manifest allows nothing on top of this piece.");
        } else if (line.get("max_load_kg") != null) {
            capacity = Py.dict("kg", line.get("max_load_kg"), "status", "verified",
                    "reason", "Supported weight entered on the manifest.");
        } else {
            capacity = Py.dict("kg", null, "status", "unverified",
                    "reason", "Marked stackable, but how much it can carry is not entered: only pieces that are not "
                            + "heavier are set on it. Not a validated stack.");
        }
        return Py.dict(
                "label", String.format(Locale.ROOT, "LOOSE-%03d", n), "kind", "forecast", "forecast", true, "loose", true,
                "l", line.get("length_cm"), "w", line.get("width_cm"), "h", line.get("height_cm"), "dims_source", "manifest",
                "gross_kg", line.get("weight_kg"), "weight_status", line.get("weight_kg") != null ? "known" : "partial",
                "destination", line.get("destination"), "stop", line.get("delivery_stop"),
                "categories", Py.truthy(line.get("category")) ? Py.listOf(line.get("category")) : new ArrayList<>(),
                "capacity", capacity,
                "rules", pick(line, "stackable", "max_stack", "max_load_kg", "max_stack_height_cm", "fragile",
                        "floor_only", "rotation", "allowed_up"),
                "may_top", false, "boxes", 1L, "product_volume_m3", Py.round(volume, 6), "more_expected", 0L, "fits", true,
                "loaded", null,
                "contents", Py.listOf(Py.dict("line_id", line.get("id"), "count", 1L, "sku", line.get("sku"),
                        "name", line.get("name"))),
                "arrangement", null);
    }

    private record Consolidated(Map<String, Object> changing, List<Map<String, Object>> units, List<String> notes) {
    }

    /**
     * What approved consolidations that are not carried out yet mean for a plan: the pallets they
     * change (label key to consolidation id), the pallets they will leave behind as units
     * (forecasts: they do not exist until the transfers are confirmed), and notes.
     */
    private static Consolidated consolidated(Map<String, Object> project) {
        Map<String, Object> s = Py.map(project.get("pallet_settings"));
        Map<String, Map<String, Object>> byId = Warehouse.linesById(project);
        Map<String, Object> changing = new LinkedHashMap<>();
        List<Map<String, Object>> units = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        long proposed = 0;
        for (Map<String, Object> c : Py.maps(project.get("consolidations"))) {
            if (Py.eq(c.get("status"), "proposed")) {
                proposed += 1;
            }
            if (!Py.eq(c.get("status"), "approved") || Py.eq(c.get("kind"), "stack")) {
                if (Py.eq(c.get("status"), "approved")) {
                    notes.add("An approved stacking of whole pallets is shown as it will reach the trailer: built and "
                            + "banded before loading. Confirm the stacks as built before they are loaded.");
                }
                continue;
            }
            Set<String> wanted = new HashSet<>();
            for (Object x : Py.list(c.get("labels"))) {
                wanted.add(Warehouse.keyOf(x));
            }
            List<Map<String, Object>> sources = new ArrayList<>();
            boolean anyLoaded = false;
            for (Map<String, Object> p : Py.maps(project.get("pallets"))) {
                if (wanted.contains(Warehouse.keyOf(p.get("label")))) {
                    sources.add(p);
                    anyLoaded |= Py.truthy(p.get("loaded"));
                }
            }
            if (sources.isEmpty() || anyLoaded) {
                continue;
            }
            Map<String, Object> base = Warehouse.baseOf(project, sources.get(0));
            long made = 0;
            List<Map<String, Object>> results = Py.maps(c.get("result"));
            for (Map<String, Object> r : results) {
                if (Py.truthy(need(r, "unchanged")) || !Py.truthy(r.get("arrangement"))) {
                    continue;
                }
                Map<String, Object> arrangement = Py.map(r.get("arrangement"));
                List<Map<String, Object>> boxes = Py.maps(need(arrangement, "boxes"));
                Map<String, Object> m = Py.truthy(r.get("metrics")) ? Py.map(r.get("metrics"))
                        : Palletize.measure(project, base, boxes);
                Palletize.Capacity cap = Palletize.derivedCapacity(project, base, boxes, d(s.get("min_top_coverage")));
                List<Map<String, Object>> lines = new ArrayList<>();
                List<Object> contents = new ArrayList<>();
                for (Map<String, Object> x : Py.maps(r.get("contents"))) {
                    if (byId.containsKey(x.get("line_id"))) {
                        lines.add(byId.get(x.get("line_id")));
                    }
                    contents.add(new LinkedHashMap<>(x));
                }
                Double kg = cap.kg();
                units.add(Py.dict(
                        "label", r.get("label"), "kind", "forecast", "forecast", true, "consolidation", c.get("id"),
                        "l", r.get("length_cm"), "w", r.get("width_cm"), "h", r.get("height_cm"), "dims_source", "proposed",
                        "gross_kg", m.get("gross_kg"), "weight_status", m.get("gross_kg") != null ? "known" : "partial",
                        "destination", oneDestination(lines), "stop", smallestStop(lines),
                        "categories", categoriesOf(lines),
                        "capacity", Py.dict("kg", kg, "status", kg != null && kg == 0 ? "no" : "unverified", "reason", cap.why()),
                        "may_top", true, "boxes", m.get("boxes"), "product_volume_m3", m.get("product_volume_m3"),
                        "more_expected", 0L, "fits", true, "loaded", null,
                        "contents", contents,
                        "arrangement", Py.dict("boxes", boxes,
                                "space", Py.truthy(arrangement.get("space")) ? arrangement.get("space") : new LinkedHashMap<>())));
                made += 1;
            }
            Set<String> unchanged = new HashSet<>();
            for (Map<String, Object> r : results) {
                if (Py.truthy(r.get("unchanged"))) {
                    unchanged.add(Warehouse.keyOf(r.get("label")));
                }
            }
            for (Map<String, Object> p : sources) {
                if (!unchanged.contains(Warehouse.keyOf(p.get("label")))) {
                    changing.put(Warehouse.keyOf(p.get("label")), c.get("id"));
                }
            }
            notes.add("Approved consolidation of " + Py.list(c.get("labels")).size() + " pallets into " + results.size()
                    + ": planned as it will be after the transfers (" + made + " rebuilt pallet" + plural(made)
                    + " as forecasts). Those pallets can be loaded once the transfers are confirmed.");
        }
        if (proposed != 0) {
            notes.add(proposed + " consolidation proposal" + (proposed != 1 ? "s are" : " is") + " not approved: the pallets "
                    + "are planned as they are now. Approve the consolidation to plan with its result.");
        }
        return new Consolidated(changing, units, notes);
    }

    /**
     * Sort the pallets into what a plan is made of.
     *
     * <ul>
     * <li>{@code fixed}: loaded pallets, kept exactly where they were confirmed
     * <li>{@code now}: pallets the plan may place and (when ready) the loader may load
     * <li>{@code later}: expected freight that space is only reserved for (Plan by Packed Status
     * with Reserve Space for Incoming Freight)
     * <li>{@code excluded}: pallets that are not planned, with the reason.
     * </ul>
     */
    public static Map<String, Object> collect(Map<String, Object> project, String mode, boolean reserve, Object truckId) {
        Palletize.refresh(project);
        Map<String, Map<String, Object>> byId = Warehouse.linesById(project);
        Set<String> assigned = Warehouse.assignedLabels(project);
        List<Map<String, Object>> fixed = new ArrayList<>();
        List<Map<String, Object>> ready = new ArrayList<>();
        List<Map<String, Object>> packing = new ArrayList<>();
        List<Object> excluded = new ArrayList<>();
        Consolidated con = consolidated(project);
        for (Map<String, Object> p : Py.maps(project.get("pallets"))) {
            if (Py.eq(p.get("state"), "empty") || !Py.truthy(p.get("contents"))) {
                continue;
            }
            if (con.changing().containsKey(Warehouse.keyOf(p.get("label"))) && !Py.truthy(p.get("loaded"))
                    && !Py.truthy(p.get("exception"))) {
                if (mode.equals("by_packed") && !reserve) {
                    excluded.add(Py.dict("label", p.get("label"), "reason", "It is part of an approved consolidation that is not "
                            + "carried out yet: confirm the transfers, then plan again."));
                }
                continue;                // the plan uses what the consolidation leaves behind
            }
            Map<String, Object> v = Warehouse.view(project, p, byId, assigned);
            if (Py.truthy(p.get("loaded"))) {
                Map<String, Object> ld = Py.map(p.get("loaded"));
                if (Py.eq(ld.get("truck_id"), truckId)) {
                    Map<String, Object> u = unit(project, p, v, "loaded");
                    u.put("l", ld.get("l"));
                    u.put("w", ld.get("w"));
                    u.put("h", ld.get("h"));
                    fixed.add(u);
                } else {
                    excluded.add(Py.dict("label", p.get("label"), "reason", "It is loaded on another truck."));
                }
                continue;
            }
            if (Py.truthy(p.get("exception"))) {
                Map<String, Object> ex = Py.map(p.get("exception"));
                excluded.add(Py.dict("label", p.get("label"), "reason", "Exception: "
                        + Warehouse.EXCEPTIONS.get((String) ex.get("reason")).toLowerCase(Locale.ROOT)
                        + (Py.truthy(ex.get("note")) ? " (" + Values.str(ex.get("note")) + ")" : "") + "."));
                continue;
            }
            if (v.get("height_cm") == null) {
                excluded.add(Py.dict("label", p.get("label"), "reason", "Its size is not known: measure it, or correct the "
                        + "dimensions of its boxes."));
                continue;
            }
            Object limit = Py.map(project.get("pallet_settings")).get("equipment_max_kg");
            if (Py.truthy(limit) && v.get("gross_kg") != null && d(v.get("gross_kg")) > d(limit) + 1e-6) {
                excluded.add(Py.dict("label", p.get("label"), "reason", "It is heavier than the handling equipment's limit."));
                continue;
            }
            boolean packed = Py.eq(p.get("packing_status"), "packed");
            (packed ? ready : packing).add(unit(project, p, v, packed ? "ready" : "in_packing"));
        }
        fixed.sort((a, b) -> byNumber(Py.map(a.get("loaded")).get("seq"), Py.map(b.get("loaded")).get("seq")));
        List<Map<String, Object>> future = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        if (mode.equals("by_truck") || reserve) {
            Future f = futurePallets(project);
            future = f.units();
            notes = f.notes();
        }
        List<Object> allNotes = new ArrayList<>(con.notes());
        allNotes.addAll(notes);
        if (mode.equals("by_truck")) {
            List<Object> now = new ArrayList<>(ready);
            now.addAll(packing);
            now.addAll(con.units());
            now.addAll(future);
            return Py.dict("fixed", fixed, "now", now, "later", new ArrayList<>(), "excluded", excluded, "notes", allNotes);
        }
        List<Object> later = new ArrayList<>();
        if (reserve) {
            later.addAll(packing);
            later.addAll(con.units());
            later.addAll(future);
        }
        return Py.dict("fixed", fixed, "now", ready, "later", later, "excluded", excluded, "notes", allNotes,
                "waiting", reserve ? 0L : (long) (packing.size() + con.units().size()));
    }

    // ------------------------------------------------------------------------------- stacking
    public static double usableHeight(Map<String, Object> truck) {
        double inside = d(truck.get("height_cm")) - d(truck.get("clearance_top_cm"));
        double door = Py.truthy(truck.get("door_height_cm")) ? d(truck.get("door_height_cm")) : inside;
        return door < inside ? door : inside;
    }

    public static Map<String, Object> pairCheck(Map<String, Object> project, Map<String, Object> truck,
            Map<String, Object> lower, Map<String, Object> upper, PackOptions opts) {
        return pairCheck(project, truck, lower, upper, opts, false);
    }

    /**
     * May {@code upper} be set on {@code lower}? {@code {"ok", "status", "reasons", "spin"}}:
     * {@code reasons} lists every check that failed or could not be made.
     */
    public static Map<String, Object> pairCheck(Map<String, Object> project, Map<String, Object> truck,
            Map<String, Object> lower, Map<String, Object> upper, PackOptions opts, boolean forecastAll) {
        Map<String, Object> s = Py.map(project.get("pallet_settings"));
        List<String> no = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        Object lowerLabel = lower.get("label");
        Object upperLabel = upper.get("label");
        if (Py.eq(lower.get("kind"), "loaded") && Py.eq(upper.get("kind"), "loaded")) {
            no.add("Both are already loaded.");
        }
        if (!Py.truthy(upper.get("may_top"))) {
            no.add(upperLabel + " is marked: never on top of another pallet.");
        }
        Boolean spin = null;
        for (boolean turned : new boolean[] {false, true}) {
            double ul = d(turned ? upper.get("w") : upper.get("l"));
            double uw = d(turned ? upper.get("l") : upper.get("w"));
            if (ul <= d(lower.get("l")) + FIT_TOL && uw <= d(lower.get("w")) + FIT_TOL) {
                spin = turned;
                break;
            }
        }
        if (spin == null) {
            no.add(upperLabel + " is larger than the top of " + lowerLabel + ": it would not be fully supported.");
        }
        double room = Py.truthy(truck) ? usableHeight(truck) - d(s.get("stack_clearance_cm")) : Double.POSITIVE_INFINITY;
        double together = d(lower.get("h")) + d(upper.get("h"));
        if (together > room + 1e-6) {
            no.add("Together they are " + Py.fixed(together, 0) + " cm high; " + Py.fixed(room, 0)
                    + " cm fits under the door and roof with the loading clearance.");
        }
        Object lift = s.get("equipment_lift_height_cm");
        if (Py.truthy(lift) && d(lower.get("h")) > d(lift) + 1e-6) {
            no.add("The handling equipment cannot lift a pallet that high.");
        }
        Map<String, Object> cap = Py.map(lower.get("capacity"));
        boolean carriesNothing = Py.eq(cap.get("status"), "no");
        if (carriesNothing) {
            no.add(lowerLabel + " carries nothing on top: " + cap.get("reason"));
        }
        Object upperKg = upper.get("gross_kg");
        Object lowerKg = lower.get("gross_kg");
        if (upperKg == null) {
            missing.add("The gross weight of " + upperLabel + " is not known.");
        }
        if (lowerKg == null) {
            missing.add("The gross weight of " + lowerLabel + " is not known.");
        }
        if (!carriesNothing) {
            if (cap.get("kg") == null) {
                missing.add("What " + lowerLabel + " can carry is not known: " + cap.get("reason"));
            } else if (upperKg != null && d(upperKg) > d(cap.get("kg")) + 1e-6) {
                no.add(upperLabel + " weighs " + Py.fixed(d(upperKg), 0) + " kg; " + lowerLabel + " carries "
                        + Py.fixed(d(cap.get("kg")), 0) + " kg.");
            }
        }
        if (upperKg != null && lowerKg != null && d(upperKg) > d(s.get("stack_weight_ratio")) * d(lowerKg) + 1e-6) {
            no.add(upperLabel + " is heavier than " + lowerLabel + " allows (the heavier pallet goes below).");
        }
        if (Py.truthy(s.get("stack_same_destination")) && Py.truthy(lower.get("destination"))
                && Py.truthy(upper.get("destination"))
                && !Labels.casefold((String) lower.get("destination")).equals(Labels.casefold((String) upper.get("destination")))) {
            no.add("They go to different destinations.");
        }
        for (Object a : categories(lower)) {
            for (Object b : categories(upper)) {
                if (!opts.mayStack((String) a, (String) b)) {
                    no.add("A stacking rule forbids " + (Py.truthy(b) ? b : "this freight") + " on "
                            + (Py.truthy(a) ? a : "this freight") + ".");
                }
            }
        }
        if (!no.isEmpty()) {
            return Py.dict("ok", false, "status", null, "reasons", unique(no), "spin", spin);
        }
        boolean real = REAL.contains(lower.get("kind")) && REAL.contains(upper.get("kind"));
        String status;
        if (!missing.isEmpty()) {
            status = "unverified";
        } else if (Py.eq(cap.get("status"), "verified") && real) {
            status = "verified";
        } else if (!real) {
            status = "forecast";
        } else {
            status = "unverified";
            missing.add("What " + lowerLabel + " can carry rests on an arrangement nobody confirmed.");
        }
        boolean ok = status.equals("verified") || status.equals("forecast") || Py.truthy(s.get("allow_unverified_stacks"));
        if (!ok && forecastAll) {
            boolean weightMissing = false;
            for (String m : missing) {
                String low = m.toLowerCase(Locale.ROOT);
                weightMissing |= low.contains("weight") && low.contains("gross");
            }
            ok = !weightMissing && cap.get("kg") != null;
        }
        return Py.dict("ok", ok, "status", status, "reasons", new ArrayList<Object>(missing), "spin", spin);
    }

    private static List<Object> categories(Map<String, Object> unit) {
        return Py.truthy(unit.get("categories")) ? Py.list(unit.get("categories")) : Py.listOf("");
    }

    private static double weight(Map<String, Object> u) {
        return u.get("gross_kg") != null ? d(u.get("gross_kg")) : -1.0;
    }

    public static Matched match(Map<String, Object> project, Map<String, Object> truck, List<Map<String, Object>> units,
            PackOptions opts) {
        return match(project, truck, units, opts, false);
    }

    /**
     * Pairs (lower, upper) among {@code units}, as many as a greedy search finds, and the list of
     * pallets that could not be verified for stacking. Heavier pallets become the lower ones.
     */
    public static Matched match(Map<String, Object> project, Map<String, Object> truck, List<Map<String, Object>> units,
            PackOptions opts, boolean forecastAll) {
        List<Map<String, Object>> best = new ArrayList<>();
        Map<String, Object> blocked = new LinkedHashMap<>();
        List<Map<String, Object>> heaviestFirst = new ArrayList<>(units);
        heaviestFirst.sort((a, b) -> {
            int c = Double.compare(-weight(a), -weight(b));
            if (c != 0) {
                return c;
            }
            c = Double.compare(-(d(a.get("l")) * d(a.get("w"))), -(d(b.get("l")) * d(b.get("w"))));
            return c != 0 ? c : Json.compareCodePoints((String) a.get("label"), (String) b.get("label"));
        });
        for (String order : List.of("heavy_upper", "tall_upper")) {
            Set<Object> used = new HashSet<>();
            List<Map<String, Object>> pairs = new ArrayList<>();
            for (Map<String, Object> lower : heaviestFirst) {
                if (used.contains(lower.get("label"))) {
                    continue;
                }
                Map<String, Object> chosen = null;
                Map<String, Object> chosenCheck = null;
                for (Map<String, Object> upper : units) {
                    if (upper == lower || used.contains(upper.get("label"))) {
                        continue;
                    }
                    Map<String, Object> c = pairCheck(project, truck, lower, upper, opts, forecastAll);
                    if (Py.b(c.get("ok"))) {
                        if (chosen == null || prefer(upper, chosen, order)) {
                            chosen = upper;
                            chosenCheck = c;
                        }
                    } else if ("unverified".equals(c.get("status"))) {
                        if (!blocked.containsKey((String) lower.get("label"))) {
                            blocked.put((String) lower.get("label"), Py.list(c.get("reasons")).get(0));
                        }
                    }
                }
                if (chosen == null) {
                    continue;
                }
                used.add(lower.get("label"));
                used.add(chosen.get("label"));
                pairs.add(Py.dict("lower", lower, "upper", chosen, "status", chosenCheck.get("status"),
                        "reasons", chosenCheck.get("reasons"), "spin", chosenCheck.get("spin")));
            }
            if (pairs.size() > best.size()) {
                best = pairs;
            }
        }
        Set<Object> inPair = new HashSet<>();
        for (Map<String, Object> p : best) {
            inPair.add(Py.map(p.get("lower")).get("label"));
            inPair.add(Py.map(p.get("upper")).get("label"));
        }
        List<String> labels = new ArrayList<>(blocked.keySet());
        labels.sort(Json::compareCodePoints);
        List<Map<String, Object>> unverified = new ArrayList<>();
        for (String k : labels) {
            if (!inPair.contains(k)) {
                unverified.add(Py.dict("label", k, "reason", blocked.get(k)));
            }
        }
        best.sort((a, b) -> {
            int c = Integer.compare(rank(a), rank(b));
            return c != 0 ? c : Double.compare(height(a), height(b));
        });
        return new Matched(best, unverified);
    }

    /** Is {@code a} strictly the better upper pallet than {@code b} in this order of preference? */
    private static boolean prefer(Map<String, Object> a, Map<String, Object> b, String order) {
        double[] ka = order.equals("heavy_upper") ? new double[] {weight(a), d(a.get("h"))} : new double[] {d(a.get("h")), weight(a)};
        double[] kb = order.equals("heavy_upper") ? new double[] {weight(b), d(b.get("h"))} : new double[] {d(b.get("h")), weight(b)};
        if (ka[0] != kb[0]) {
            return ka[0] > kb[0];
        }
        return ka[1] > kb[1];
    }

    private static int rank(Map<String, Object> pair) {
        Object status = pair.get("status");
        if ("verified".equals(status)) {
            return 0;
        }
        if ("forecast".equals(status)) {
            return 1;
        }
        if ("unverified".equals(status)) {
            return 2;
        }
        throw new Values.Refused("no rank for " + Values.repr(status));
    }

    private static double height(Map<String, Object> pair) {
        return d(Py.map(pair.get("lower")).get("h")) + d(Py.map(pair.get("upper")).get("h"));
    }

    // ------------------------------------------------------------------- pallets as engine freight
    public static Map<String, Object> planSettings(Map<String, Object> project) {
        return planSettings(project, null);
    }

    public static Map<String, Object> planSettings(Map<String, Object> project, Double seconds) {
        Map<String, Object> base = Py.map(project.get("settings"));
        Object mode = base.get("mode");
        double perMode;
        if ("quick".equals(mode)) {
            perMode = 1.0;
        } else if ("balanced".equals(mode)) {
            perMode = 2.5;
        } else if ("max_cube".equals(mode)) {
            perMode = 6.0;
        } else {
            throw new Values.Refused("no search mode " + Values.repr(mode));
        }
        double limit;
        if (seconds != null) {
            limit = seconds;
        } else {
            double wanted = Py.truthy(base.get("time_limit_s")) ? d(base.get("time_limit_s")) : perMode;
            limit = 20.0 < wanted ? 20.0 : wanted;
        }
        Map<String, Object> raw = new LinkedHashMap<>(base);
        raw.put("mode", "balanced");
        raw.put("time_limit_s", limit > 0.3 ? limit : 0.3);
        raw.put("planning", "single");
        raw.put("keep_orders_together", false);
        raw.put("reach_limit_cm", null);
        raw.put("stack_rules", new ArrayList<>());
        raw.put("weight_guard_ratio", Py.map(project.get("pallet_settings")).get("stack_weight_ratio"));
        return Planner.normalizeSettings(raw);
    }

    /** The freight line the engine sees for a column of two pallets. */
    private static Map<String, Object> columnLine(Map<String, Object> composite) {
        Map<String, Object> lo = Py.map(composite.get("lower"));
        Map<String, Object> up = Py.map(composite.get("upper"));
        boolean spin = Py.truthy(composite.get("spin"));
        double ul = d(spin ? up.get("w") : up.get("l"));
        double uw = d(spin ? up.get("l") : up.get("w"));
        Object weight = lo.get("gross_kg") == null || up.get("gross_kg") == null ? null
                : (Object) (d(lo.get("gross_kg")) + d(up.get("gross_kg")));
        List<Object> stop = new ArrayList<>();
        stop.add(lo.get("stop"));
        stop.add(up.get("stop"));
        double ll = d(lo.get("l"));
        double lw = d(lo.get("w"));
        return Planner.normalizeLine(Py.dict(
                "id", "col:" + lo.get("label") + "+" + up.get("label"), "sku", lo.get("label") + "+" + up.get("label"),
                "name", up.get("label") + " on " + lo.get("label"), "length_cm", ul > ll ? ul : ll, "width_cm", uw > lw ? uw : lw,
                "height_cm", d(lo.get("h")) + d(up.get("h")), "weight_kg", weight, "quantity", 1L, "freight_type", "pallet",
                "rotation", "upright", "stackable", false, "floor_only", true, "destination", lo.get("destination"),
                "delivery_stop", smallest(stop)));
    }

    private static Map<String, Object> line(Map<String, Object> u) {
        return line(u, null, false);
    }

    /**
     * The freight line the engine sees for a pallet. {@code carries}: what the pallet can carry,
     * when it is the lower one of a stack; {@code upper}: it stands on another pallet.
     */
    private static Map<String, Object> line(Map<String, Object> u, Map<String, Object> carries, boolean upper) {
        String name = "Pallet " + u.get("label");
        if (Py.truthy(u.get("loose"))) {
            Map<String, Object> c = Py.maps(u.get("contents")).get(0);
            name = "Loose freight " + u.get("label") + ": " + (Py.truthy(c.get("sku")) ? c.get("sku") : c.get("name"));
        }
        Map<String, Object> line = Py.dict(
                "id", "plt:" + u.get("label"), "sku", u.get("label"), "name", name, "length_cm", u.get("l"),
                "width_cm", u.get("w"), "height_cm", u.get("h"), "weight_kg", u.get("gross_kg"), "quantity", 1L,
                "freight_type", "pallet",
                "rotation", "upright", "stackable", false, "floor_only", !upper, "destination", u.get("destination"),
                "delivery_stop", u.get("stop"), "category", "");
        if (Py.truthy(u.get("loose")) && Py.truthy(u.get("rules"))) {     // a loose piece keeps the stacking rules of its manifest line
            line.putAll(Py.map(u.get("rules")));
            line.put("freight_type", "carton");
        }
        if (carries != null) {         // the lower pallet of a stack
            line.put("stackable", true);
            line.put("max_stack", 2L);
            line.put("max_load_kg", carries.get("kg"));
        }
        return Planner.normalizeLine(line);
    }

    private static Map<String, Object> asLoaded(Map<String, Object> u, Map<String, Object> ld) {
        Map<String, Object> out = new LinkedHashMap<>(u);
        out.put("l", need(ld, "l"));
        out.put("w", need(ld, "w"));
        out.put("h", need(ld, "h"));
        return out;
    }

    private static Map<String, Object> asReady(Map<String, Object> u) {
        Map<String, Object> out = new LinkedHashMap<>(u);
        out.put("kind", "ready");
        return out;
    }

    private record FixedRows(List<Map<String, Object>> lines, List<Map<String, Object>> rows) {
    }

    /**
     * Loaded pallets as lines and placements, in the order they were loaded. A stack that is
     * recorded on the trailer is a fact; whether it passes the stacking checks is said with it.
     */
    private static FixedRows fixedRows(Map<String, Object> project, Map<String, Object> truck,
            List<Map<String, Object>> fixed, PackOptions opts) {
        List<Map<String, Object>> lines = new ArrayList<>();
        List<Map<String, Object>> rows = new ArrayList<>();
        Map<String, Map<String, Object>> byKey = new LinkedHashMap<>();
        Map<String, Map<String, Object>> above = new LinkedHashMap<>();
        for (Map<String, Object> u : fixed) {
            byKey.put(Warehouse.keyOf(u.get("label")), u);
        }
        for (Map<String, Object> u : fixed) {
            Object on = need(Py.map(u.get("loaded")), "on");
            if (Py.truthy(on)) {
                above.put(Warehouse.keyOf(on), u);
            }
        }
        long i = 0;
        for (Map<String, Object> u : fixed) {
            Map<String, Object> ld = Py.map(u.get("loaded"));
            boolean onAnother = Py.truthy(ld.get("on"));
            Map<String, Object> upper = above.get(Warehouse.keyOf(u.get("label")));
            Map<String, Object> lower = onAnother ? byKey.get(Warehouse.keyOf(ld.get("on"))) : null;
            Map<String, Object> line = line(asLoaded(u, ld), Py.truthy(upper) ? Py.map(u.get("capacity")) : null, onAnother);
            Map<String, Object> info = Py.dict("tier", onAnother ? "upper" : "floor");
            Map<String, Object> pairLower = Py.truthy(upper) ? u : (Py.truthy(lower) ? lower : null);
            Map<String, Object> pairUpper = Py.truthy(upper) ? upper : (Py.truthy(lower) ? u : null);
            if (pairLower != null) {
                Map<String, Object> c = pairCheck(project, truck, asReady(pairLower), asReady(pairUpper), opts);
                info.put("stack", Py.b(c.get("ok")) && Py.truthy(c.get("status")) ? c.get("status") : "unverified");
                info.put("stack_reasons", c.get("reasons"));
                if (Py.truthy(upper)) {
                    info.put("under", upper.get("label"));
                } else {
                    info.put("on", lower.get("label"));
                }
            }
            lines.add(line);
            rows.add(Py.dict("line", i, "unit", 1L, "locked", true, "x", need(ld, "x"), "y", need(ld, "y"), "z", need(ld, "z"),
                    "l", need(ld, "l"), "w", need(ld, "w"), "h", need(ld, "h"), "_info", info));
            i += 1;
        }
        return new FixedRows(lines, rows);
    }

    /** One member of a layout: a pallet that stays, a single pallet, or a pair as one column. */
    private record Member(String kind, Map<String, Object> what) {
    }

    /** The rows of a layout while it is taken apart into one row per pallet. */
    private static final class Rows {
        final List<Map<String, Object>> lines = new ArrayList<>();
        final List<Map<String, Object>> rows = new ArrayList<>();
        final List<Map<String, Object>> units = new ArrayList<>();
        final Map<String, Map<String, Object>> info = new LinkedHashMap<>();
        void put(Map<String, Object> u, Map<String, Object> line, Map<String, Object> row, Map<String, Object> more) {
            lines.add(line);
            units.add(u);
            Map<String, Object> full = Py.dict("line", (long) (lines.size() - 1), "unit", 1L);
            full.putAll(row);
            rows.add(full);
            Map<String, Object> i = Py.dict("index", (long) (lines.size() - 1));
            i.putAll(more);
            info.put((String) u.get("label"), i);
        }
    }

    private static Map<String, Object> boxOf(Map<String, Object> row, boolean locked) {
        Map<String, Object> out = pick(row, "x", "y", "z", "l", "w", "h");
        out.put("locked", locked);
        return out;
    }

    private static String tierOf(Map<String, Object> row) {
        return d(row.get("z")) > 0.01 ? "upper" : "floor";
    }

    /**
     * One attempt: place {@code units} (with the given pairs as columns) around {@code kept}.
     *
     * <p>{@code kept} stay exactly where they are. Returns the checked plan and, per unit, where it
     * went.
     */
    public static Layout layout(Map<String, Object> project, Map<String, Object> truck, List<Kept> kept,
            List<Map<String, Object>> units, List<Map<String, Object>> pairs, double seconds, Planner.Progress progress,
            String label) {
        Map<String, Object> settings = planSettings(project, seconds);
        Set<Object> paired = new HashSet<>();
        for (Map<String, Object> p : pairs) {
            paired.add(Py.map(p.get("lower")).get("label"));
            paired.add(Py.map(p.get("upper")).get("label"));
        }
        List<Map<String, Object>> lines = new ArrayList<>();
        List<Map<String, Object>> keepRows = new ArrayList<>();
        List<Member> members = new ArrayList<>();
        for (Kept k : kept) {
            Map<String, Object> row = new LinkedHashMap<>(k.row());
            row.put("line", (long) lines.size());
            lines.add(k.line());
            keepRows.add(row);
            members.add(new Member("kept", k.unit()));
        }
        for (Map<String, Object> u : units) {
            if (!paired.contains(u.get("label"))) {
                lines.add(line(u));
                members.add(new Member("single", u));
            }
        }
        for (Map<String, Object> p : pairs) {
            lines.add(columnLine(p));
            members.add(new Member("pair", p));
        }
        int fresh = lines.size() - kept.size();
        List<Map<String, Object>> placed;
        Map<Long, Object> reasons = new LinkedHashMap<>();
        if (fresh != 0) {
            Planner.Progress relay = progress == null ? null
                    : ev -> progress.accept(Py.dict("stage", label + ev.get("stage"), "fraction", ev.get("fraction")));
            Map<String, Object> draft = planner.plan(truck, lines, settings, relay, keepRows.isEmpty() ? null : keepRows);
            placed = byStep(Py.maps(draft.get("placements")));
            for (Map<String, Object> u : Py.maps(draft.get("unplaced"))) {
                reasons.put(((Number) u.get("line")).longValue(), u.get("reason"));
            }
        } else {
            placed = new ArrayList<>();
            long n = 0;
            for (Map<String, Object> r : keepRows) {
                n += 1;
                Map<String, Object> row = new LinkedHashMap<>(r);
                row.put("step", n);
                placed.add(row);
            }
        }

        // ---- back to one row per pallet
        Rows out = new Rows();
        List<Map<String, Object>> left = new ArrayList<>();
        for (Map<String, Object> r : placed) {
            int at = index(r.get("line"));
            Member member = members.get(at);
            Map<String, Object> m = member.what();
            if (member.kind().equals("kept")) {
                Kept k = kept.get(at);
                Map<String, Object> row = k.row();
                out.put(m, k.line(), boxOf(row, true),
                        Py.truthy(row.get("_info")) ? Py.map(row.get("_info")) : Py.dict("tier", tierOf(row)));
            } else if (member.kind().equals("single")) {
                out.put(m, lines.get(at), boxOf(r, false), Py.dict("tier", tierOf(r)));
            } else {
                Map<String, Object> lo = Py.map(m.get("lower"));
                Map<String, Object> up = Py.map(m.get("upper"));
                double cl = d(lines.get(at).get("length_cm"));
                boolean spun = Math.abs(d(r.get("l")) - cl) > 1e-6;
                boolean spin = Py.truthy(m.get("spin"));
                double loL = d(lo.get("l"));
                double loW = d(lo.get("w"));
                double upL = d(spin ? up.get("w") : up.get("l"));
                double upW = d(spin ? up.get("l") : up.get("w"));
                double ll = spun ? loW : loL;
                double lw = spun ? loL : loW;
                double ul = spun ? upW : upL;
                double uw = spun ? upL : upW;
                double lx = d(r.get("x")) + (d(r.get("l")) - ll) / 2;
                double ly = d(r.get("y")) + (d(r.get("w")) - lw) / 2;
                out.put(lo, line(lo, Py.map(lo.get("capacity")), false),
                        Py.dict("x", lx, "y", ly, "z", r.get("z"), "l", ll, "w", lw, "h", lo.get("h"), "locked", false),
                        Py.dict("tier", "floor", "under", up.get("label"), "stack", m.get("status"),
                                "stack_reasons", m.get("reasons")));
                out.put(up, line(up, null, true),
                        Py.dict("x", lx + (ll - ul) / 2, "y", ly + (lw - uw) / 2, "z", d(r.get("z")) + d(lo.get("h")), "l", ul,
                                "w", uw, "h", up.get("h"), "locked", false),
                        Py.dict("tier", "upper", "on", lo.get("label"), "stack", m.get("status"),
                                "stack_reasons", m.get("reasons")));
            }
        }

        // loose pieces set on other loose pieces: name what each one mainly stands on
        for (int k = 0; k < out.units.size(); k++) {
            Map<String, Object> u = out.units.get(k);
            Map<String, Object> row = out.rows.get(k);
            Map<String, Object> own = out.info.get(u.get("label"));
            if (!Py.truthy(u.get("loose")) || d(row.get("z")) <= 0.01 || Py.truthy(own.get("on"))) {
                continue;
            }
            Map<String, Object> best = null;
            double area = 0.0;
            for (int j = 0; j < out.units.size(); j++) {
                Map<String, Object> below = out.rows.get(j);
                if (Math.abs(d(below.get("z")) + d(below.get("h")) - d(row.get("z"))) > 0.5) {
                    continue;
                }
                double a = overlap(d(row.get("x")), d(row.get("l")), d(below.get("x")), d(below.get("l")))
                        * overlap(d(row.get("y")), d(row.get("w")), d(below.get("y")), d(below.get("w")));
                if (a > area) {
                    best = out.units.get(j);
                    area = a;
                }
            }
            if (best != null) {
                Map<String, Object> cap = Py.map(best.get("capacity"));
                String status = Py.eq(cap.get("status"), "verified") ? "verified" : "unverified";
                List<Object> why = status.equals("verified") ? new ArrayList<>()
                        : Py.listOf(Py.truthy(cap.get("reason")) ? cap.get("reason") : "Load-bearing capacity not known.");
                own.put("on", best.get("label"));
                own.put("stack", status);
                own.put("stack_reasons", why);
                Map<String, Object> other = out.info.get(best.get("label"));
                if (!other.containsKey("under")) {
                    other.put("under", u.get("label"));
                }
                if (!other.containsKey("stack")) {
                    other.put("stack", status);
                }
            }
        }
        for (int i = 0; i < members.size(); i++) {
            if (!reasons.containsKey((long) i)) {
                continue;
            }
            Member member = members.get(i);
            List<Map<String, Object>> both = member.kind().equals("pair")
                    ? List.of(Py.map(member.what().get("lower")), Py.map(member.what().get("upper"))) : List.of(member.what());
            for (Map<String, Object> u : both) {
                out.lines.add(line(u));
                out.units.add(u);
                long at = out.lines.size() - 1;
                left.add(Py.dict("line", at, "count", 1L, "reason", reasons.get((long) i)));
                out.info.put((String) u.get("label"), Py.dict("index", at, "unplaced", reasons.get((long) i)));
            }
        }
        Layout result = new Layout();
        result.plan = Planner.buildPlan(truck, out.lines, settings, out.rows, left, "pallets", 0.0, 0, 0, null, 1, false,
                null, "", "lp-" + ids.get(), "pallet");
        result.units = out.units;
        result.info = out.info;
        result.pairs = pairs;
        return result;
    }

    private static double overlap(double a, double sizeA, double b, double sizeB) {
        double end = a + sizeA < b + sizeB ? a + sizeA : b + sizeB;
        double start = a > b ? a : b;
        double v = end - start;
        return v > 0.0 ? v : 0.0;
    }

    /** The placed pallets of a layout, as fixed rows for the next one. */
    private static List<Kept> keep(Layout result) {
        Map<String, Object> plan = result.plan;
        List<Kept> out = new ArrayList<>();
        List<Map<String, Object>> lines = Py.maps(plan.get("lines"));
        for (Map<String, Object> r : byStep(Py.maps(plan.get("placements")))) {
            Map<String, Object> u = result.units.get(index(r.get("line")));
            Map<String, Object> i = result.info.get(u.get("label"));
            Map<String, Object> row = pick(r, "x", "y", "z", "l", "w", "h");
            row.put("locked", true);
            row.put("unit", 1L);
            Map<String, Object> info = new LinkedHashMap<>(i);
            info.remove("index");
            row.put("_info", info);
            out.add(new Kept(u, lines.get(index(r.get("line"))), row));
        }
        return out;
    }

    private record Placed(long count, Number volume) {
    }

    private static Placed placed(Layout result, List<Map<String, Object>> units) {
        Set<Object> labels = new HashSet<>();
        for (Map<String, Object> u : units) {
            labels.add(u.get("label"));
        }
        long n = 0;
        List<Object> volumes = new ArrayList<>();
        for (Map<String, Object> r : Py.maps(result.plan.get("placements"))) {
            Map<String, Object> u = result.units.get(index(r.get("line")));
            if (labels.contains(u.get("label"))) {
                n += 1;
                volumes.add(u.get("product_volume_m3"));
            }
        }
        return new Placed(n, Values.sum(volumes));
    }

    /**
     * Try the stack choices the stacking mode allows and keep the best valid layout.
     *
     * <p>{@code then} gives a number to maximise second (the freight a later phase still fits).
     */
    public static Best bestLayout(Map<String, Object> project, Map<String, Object> truck, List<Kept> kept,
            List<Map<String, Object>> units, double seconds, Planner.Progress progress, String label, boolean forecastAll,
            Then then) {
        Map<String, Object> s = Py.map(project.get("pallet_settings"));
        PackOptions opts = Planner.packOptions(Py.map(project.get("settings")));
        Object mode = s.get("stack_mode");
        List<String> notes = new ArrayList<>();
        // pallets that already stand on one another, banded: a stack whatever the stacking mode says
        List<Map<String, Object>> built = new ArrayList<>();
        Set<Object> inStack = new HashSet<>();
        Map<String, Map<String, Object>> byKey = new LinkedHashMap<>();
        for (Map<String, Object> u : units) {
            byKey.put(Warehouse.keyOf(u.get("label")), u);
        }
        for (Map<String, Object> u : units) {
            Map<String, Object> lower = byKey.get(Warehouse.keyOf(Py.truthy(u.get("stacked_on")) ? u.get("stacked_on") : ""));
            if (lower == null || lower == u || inStack.contains(lower.get("label")) || inStack.contains(u.get("label"))) {
                continue;
            }
            Map<String, Object> c = pairCheck(project, truck, lower, u, opts, forecastAll);
            if (c.get("spin") == null) {
                notes.add(u.get("label") + " is recorded on top of " + lower.get("label") + " but is larger than it: planned as two "
                        + "pallets. Check the record.");
                continue;
            }
            Object status = "verified".equals(c.get("status")) || "forecast".equals(c.get("status")) ? c.get("status") : "unverified";
            built.add(Py.dict("lower", lower, "upper", u, "status", status, "reasons", c.get("reasons"), "spin", c.get("spin")));
            inStack.add(lower.get("label"));
            inStack.add(u.get("label"));
        }
        if (!built.isEmpty()) {
            notes.add(built.size() + " stack" + plural(built.size()) + " of two pallets already built and banded: "
                    + "each is planned as one column.");
        }
        List<Map<String, Object>> single = new ArrayList<>();
        for (Map<String, Object> u : units) {
            if (!inStack.contains(u.get("label"))) {
                single.add(u);
            }
        }
        Matched matched = Py.eq(mode, "single") ? new Matched(new ArrayList<>(), new ArrayList<>())
                : match(project, truck, single, opts, forecastAll);
        List<Map<String, Object>> pairs = matched.pairs();
        List<Map<String, Object>> unverified = new ArrayList<>(matched.unverified());
        for (Map<String, Object> p : built) {
            if ("unverified".equals(p.get("status"))) {
                List<Object> why = Py.list(p.get("reasons"));
                unverified.add(Py.dict("label", Py.map(p.get("upper")).get("label"),
                        "reason", Py.truthy(why) ? why.get(0) : "It did not pass the stacking checks."));
            }
        }
        Map<Integer, Layout> tried = new LinkedHashMap<>();
        java.util.function.IntFunction<Layout> run = k -> {
            Layout r = tried.get(k);
            if (r == null) {
                List<Map<String, Object>> chosen = new ArrayList<>(built);
                chosen.addAll(pairs.subList(0, Math.min(k, pairs.size())));
                r = layout(project, truck, kept, units, chosen, seconds, progress, label);
                Placed done = placed(r, units);
                r.placed = done.count();
                r.volume = done.volume();
                r.then = then != null && Py.truthy(r.plan.get("valid")) ? then.fit(r) : 0L;
                tried.put(k, r);
            }
            return r;
        };

        Layout base = run.apply(0);
        int count = pairs.size();
        boolean doubled = Py.eq(mode, "double");
        if (count != 0 && (doubled || base.placed < units.size() || (then != null && base.then < then.total()))) {
            long shortOf = units.size() - base.placed;
            Set<Integer> choices = new LinkedHashSet<>();
            if (doubled) {
                choices.add(count);
            } else {
                choices.add((int) Math.min(count, Math.max(1, shortOf)));
                choices.add(count);
            }
            for (int k : choices) {
                run.apply(k);
            }
            boolean allShort = true;
            for (Layout r : tried.values()) {
                allShort &= r.placed < units.size();
            }
            if (Py.eq(mode, "auto") && count > 2 && allShort) {
                run.apply(Math.max(1, count / 2));
            }
        }
        Map<Integer, Layout> valid = new LinkedHashMap<>();
        for (Map.Entry<Integer, Layout> e : tried.entrySet()) {
            if (Py.truthy(e.getValue().plan.get("valid"))) {
                valid.put(e.getKey(), e.getValue());
            }
        }
        if (valid.isEmpty()) {
            valid.put(0, base);
        }
        int sign = doubled ? 1 : -1;         // Double Stack Allowed prefers stacks, Automatic avoids them
        Integer kBest = null;
        for (Integer k : valid.keySet()) {
            if (kBest == null || better(valid.get(k), sign * k, valid.get(kBest), sign * kBest)) {
                kBest = k;
            }
        }
        Layout best = valid.get(kBest);
        if (tried.size() > 1) {
            List<Integer> ks = new ArrayList<>(tried.keySet());
            Collections.sort(ks);
            List<String> names = new ArrayList<>();
            for (int k : ks) {
                names.add(k + " stacks");
            }
            notes.add(tried.size() + " stack arrangements were tried (" + String.join(", ", names) + "); "
                    + "the one with " + kBest + " is kept.");
        }
        return new Best(best, unverified, notes);
    }

    private static boolean better(Layout a, int ka, Layout b, int kb) {
        if (a.placed != b.placed) {
            return a.placed > b.placed;
        }
        if (a.then != b.then) {
            return a.then > b.then;
        }
        Object va = Values.round(a.volume, 4);
        Object vb = Values.round(b.volume, 4);
        if (!Values.eq(va, vb)) {
            return Values.gt(va, vb);
        }
        return ka > kb;
    }

    // ----------------------------------------------------------------------------- making a plan
    public static Map<String, Object> activeTruck(Map<String, Object> project) {
        List<Map<String, Object>> trucks = Py.maps(project.get("trucks"));
        Map<String, Object> truck = null;
        for (Map<String, Object> t : trucks) {
            if (Py.eq(t.get("id"), project.get("active_truck_id"))) {
                truck = t;
                break;
            }
        }
        if (!Py.truthy(truck)) {
            truck = Py.truthy(trucks) ? trucks.get(0) : null;
        }
        if (truck == null) {
            throw new Warehouse.WarehouseError("Add and select a truck first.");
        }
        List<Map<String, Object>> problems = Planner.truckProblems(truck);
        if (!problems.isEmpty()) {
            throw new Warehouse.WarehouseError((Py.truthy(truck.get("name")) ? Values.str(truck.get("name")) : "The truck")
                    + ": " + problems.get(0).get("message"));
        }
        return truck;
    }

    private record Committed(Map<String, Object> unit, Map<String, Object> lower, Map<String, Object> check) {
    }

    /**
     * Stacks of the approved plan whose lower pallet is loaded and whose upper pallet is not: the
     * upper pallet keeps its place on top, as long as the pair still passes the checks.
     */
    private static List<Committed> committed(Map<String, Object> project, Map<String, Object> truck,
            List<Map<String, Object>> fixed, List<Map<String, Object>> free, PackOptions opts) {
        Object approved = Py.map(project.get("load")).get("plan");
        List<Map<String, Object>> old = Py.truthy(approved) && Py.truthy(Py.map(approved).get("units"))
                ? Py.maps(Py.map(approved).get("units")) : List.of();
        Map<String, String> want = new LinkedHashMap<>();
        for (Map<String, Object> u : old) {
            if (Py.truthy(u.get("on")) && Py.truthy(u.get("placed"))) {
                want.put(Warehouse.keyOf(need(u, "label")), Warehouse.keyOf(u.get("on")));
            }
        }
        Map<String, Map<String, Object>> loaded = new LinkedHashMap<>();
        Set<String> hasTop = new HashSet<>();
        for (Map<String, Object> u : fixed) {
            loaded.put(Warehouse.keyOf(u.get("label")), u);
        }
        for (Map<String, Object> u : fixed) {
            Object on = Py.map(u.get("loaded")).get("on");
            if (Py.truthy(on)) {
                hasTop.add(Warehouse.keyOf(on));
            }
        }
        List<Committed> out = new ArrayList<>();
        for (Map<String, Object> u : free) {
            String wanted = want.get(Warehouse.keyOf(u.get("label")));
            Map<String, Object> lower = loaded.get(wanted == null ? "" : wanted);
            if (lower == null || hasTop.contains(Warehouse.keyOf(lower.get("label")))
                    || d(Py.map(lower.get("loaded")).get("z")) > 0.01) {
                continue;
            }
            Map<String, Object> c = pairCheck(project, truck, lower, u, opts);
            if (Py.b(c.get("ok"))) {
                hasTop.add(Warehouse.keyOf(lower.get("label")));
                out.add(new Committed(u, lower, c));
            }
        }
        return out;
    }

    /** What a plan was made from, to tell later whether it still describes the warehouse. */
    public static Fingerprint fingerprint(Map<String, Object> project, Map<String, Object> truck, Map<String, Object> sets) {
        Map<String, Object> snap = new LinkedHashMap<>();
        for (String group : List.of("fixed", "now", "later")) {
            for (Map<String, Object> u : Py.maps(sets.get(group))) {
                Map<String, Object> cap = Py.map(u.get("capacity"));
                Object pos = null;
                if (Py.truthy(u.get("loaded"))) {
                    Map<String, Object> ld = Py.map(u.get("loaded"));
                    pos = Py.listOf(Values.round(need(ld, "x"), 2), Values.round(need(ld, "y"), 2), Values.round(need(ld, "z"), 2));
                }
                snap.put((String) u.get("label"), Py.dict("kind", u.get("kind"), "group", group, "l", Values.round(u.get("l"), 2),
                        "w", Values.round(u.get("w"), 2),
                        "h", Values.round(u.get("h"), 2), "gross_kg", u.get("gross_kg"), "cap", cap.get("kg"),
                        "cap_status", cap.get("status"), "may_top", u.get("may_top"),
                        "destination", u.get("destination"),
                        "pos", pos));
            }
        }
        Map<String, Object> truckFields = new LinkedHashMap<>();
        for (String k : Planner.HASH_TRUCK_FIELDS) {
            truckFields.put(k, need(truck, k));
        }
        Map<String, Object> ps = Py.map(project.get("pallet_settings"));
        List<String> keys = new ArrayList<>(ps.keySet());
        keys.sort(Json::compareCodePoints);
        List<Object> settings = new ArrayList<>();
        for (String k : keys) {
            settings.add(ps.get(k));
        }
        Map<String, Object> load = Py.map(project.get("load"));
        Map<String, Object> payload = Py.dict("units", snap, "truck", truckFields, "settings", settings,
                "mode", Py.listOf(need(load, "mode"), need(load, "reserve")));
        return new Fingerprint(Planner.sha1(Json.dumps(payload, Json.style().sortKeys())), snap);
    }

    public static Map<String, Object> makePlan(Map<String, Object> project) {
        return makePlan(project, null);
    }

    /**
     * Plan the trailer from the project's pallets, in the project's planning mode. Returns the
     * record that becomes {@code load.pending}: nothing is applied until the user approves it.
     */
    public static Map<String, Object> makePlan(Map<String, Object> project, Planner.Progress progress) {
        double t0 = perf.getAsDouble();
        Map<String, Object> truck = activeTruck(project);
        Map<String, Object> load = Py.map(project.get("load"));
        String mode = (String) load.get("mode");
        boolean reserve = Py.truthy(load.get("reserve")) && "by_packed".equals(mode);
        Map<String, Object> sets = collect(project, mode, reserve, truck.get("id"));
        List<Map<String, Object>> fixed = Py.maps(sets.get("fixed"));
        List<Map<String, Object>> now = Py.maps(sets.get("now"));
        List<Map<String, Object>> later = Py.maps(sets.get("later"));
        List<Map<String, Object>> excluded = Py.maps(sets.get("excluded"));
        if (fixed.isEmpty() && now.isEmpty() && later.isEmpty()) {
            boolean consolidation = false;
            for (Map<String, Object> x : excluded) {
                consolidation |= ((String) x.get("reason")).contains("approved consolidation");
            }
            if ("by_packed".equals(mode) && consolidation) {
                throw new Warehouse.WarehouseError("Every packed pallet is part of an approved consolidation that is not carried out "
                        + "yet. Confirm the transfers in the Consolidation section, or use Plan by Truck to "
                        + "see the load as it will be after them.");
            }
            if ("by_packed".equals(mode) && Py.truthy(sets.get("waiting"))) {
                throw new Warehouse.WarehouseError("No pallet is packed and ready to load yet. Plan by Packed Status only uses "
                        + "completed pallets: mark pallets as Packed when they are finished, or use Plan by Truck.");
            }
            throw new Warehouse.WarehouseError("There is nothing to plan: no pallet holds boxes yet. Import pallet assignments or "
                    + "put boxes on pallets first.");
        }
        PackOptions opts = Planner.packOptions(Py.map(project.get("settings")));
        double seconds = d(planSettings(project).get("time_limit_s"));
        FixedRows fixedRows = fixedRows(project, truck, fixed, opts);
        List<Kept> kept = new ArrayList<>();
        for (int k = 0; k < fixed.size(); k++) {
            kept.add(new Kept(fixed.get(k), fixedRows.lines().get(k), fixedRows.rows().get(k)));
        }
        List<Map<String, Object>> free = new ArrayList<>(now);
        List<Object> notes = new ArrayList<>(Py.list(sets.get("notes")));
        for (Committed c : committed(project, truck, fixed, free, opts)) {
            Map<String, Object> u = c.unit();
            Map<String, Object> lower = c.lower();
            Map<String, Object> ld = Py.map(lower.get("loaded"));
            boolean spin = Py.truthy(c.check().get("spin"));
            Object ul = spin ? u.get("w") : u.get("l");
            Object uw = spin ? u.get("l") : u.get("w");
            Map<String, Object> row = Py.dict("x", d(ld.get("x")) + (d(ld.get("l")) - d(ul)) / 2,
                    "y", d(ld.get("y")) + (d(ld.get("w")) - d(uw)) / 2, "z", Values.add(ld.get("z"), ld.get("h")),
                    "l", ul, "w", uw, "h", u.get("h"), "locked", true, "unit", 1L, "line", 0L,
                    "_info", Py.dict("tier", "upper", "on", lower.get("label"), "stack", c.check().get("status"),
                            "stack_reasons", c.check().get("reasons"), "committed", true));
            int i = -1;
            for (int k = 0; k < kept.size(); k++) {
                if (kept.get(k).unit() == lower) {
                    i = k;
                    break;
                }
            }
            Map<String, Object> lowerRow = new LinkedHashMap<>(kept.get(i).row());
            lowerRow.put("_info", Py.dict("tier", "floor", "under", u.get("label"), "stack", c.check().get("status"),
                    "stack_reasons", c.check().get("reasons")));
            kept.set(i, new Kept(lower, line(asLoaded(lower, ld), Py.map(lower.get("capacity")), false), lowerRow));
            kept.add(new Kept(u, line(u, null, true), row));
            for (int k = 0; k < free.size(); k++) {
                if (free.get(k) == u || Py.eq(free.get(k), u)) {
                    free.remove(k);
                    break;
                }
            }
            notes.add(u.get("label") + " keeps its place on top of " + lower.get("label") + ", which is already loaded.");
        }

        Then laterFit = new Then() {
            @Override
            public long fit(Layout result) {
                if (later.isEmpty()) {
                    return 0;
                }
                Best b = bestLayout(project, truck, keep(result), later, seconds < 1.5 ? seconds : 1.5, null, "", false, null);
                result.later = b.best();
                return placed(b.best(), later).count();
            }
            @Override
            public long total() {
                return later.size();
            }
        };

        String label = "Loading the pallets: ";
        Best firstBest = bestLayout(project, truck, kept, free, seconds, progress, label, false, later.isEmpty() ? null : laterFit);
        Layout first = firstBest.best();
        List<Map<String, Object>> unverified = firstBest.unverified();
        notes.addAll(firstBest.notes());
        Layout last = first;
        if (!later.isEmpty()) {
            last = first.later != null ? first.later
                    : bestLayout(project, truck, keep(first), later, seconds, null, "", false, null).best();
        }
        Map<String, Object> plan = last.plan;
        plan.put("truck_id", truck.get("id"));
        List<Map<String, Object>> placements = Py.maps(plan.get("placements"));

        // ---- what is recorded as loaded is a fact: its own faults are reported, they do not void the plan
        Set<Object> loadedLabels = new HashSet<>();
        for (Map<String, Object> u : fixed) {
            loadedLabels.add(u.get("label"));
        }
        Set<Object> loadedSteps = new HashSet<>();
        for (Map<String, Object> r : placements) {
            if (loadedLabels.contains(last.units.get(index(r.get("line"))).get("label"))) {
                loadedSteps.add(r.get("step"));
            }
        }
        Map<String, Object> validation = Py.map(plan.get("validation"));
        List<Map<String, Object>> recorded = new ArrayList<>();
        List<Object> rest = new ArrayList<>();
        for (Map<String, Object> v : Py.maps(validation.get("violations"))) {
            if (loadedSteps.contains(v.get("step"))) {
                recorded.add(v);
            } else {
                rest.add(v);
            }
        }
        if (!recorded.isEmpty()) {
            Map<Object, Long> counts = new LinkedHashMap<>();
            for (Object v : rest) {
                counts.merge(Py.map(v).get("code"), 1L, Long::sum);
            }
            for (Map<String, Object> row : Py.maps(validation.get("checks"))) {
                List<String> codes = List.of();
                for (Planner.Check c : Planner.CHECKS) {
                    if (Py.eq(c.key(), row.get("key"))) {
                        codes = c.codes();
                        break;
                    }
                }
                long problems = 0;
                for (String c : codes) {
                    problems += counts.getOrDefault(c, 0L);
                }
                row.put("problems", problems);
                row.put("ok", problems == 0);
            }
            validation.put("violations", rest);
            validation.put("violations_total", (long) rest.size());
            validation.put("ok", rest.isEmpty());
            plan.put("valid", rest.isEmpty());
            List<Object> warnings = new ArrayList<>();
            for (Map<String, Object> w : Py.maps(plan.get("warnings"))) {
                if (!(Py.eq(w.get("severity"), "danger") && loadedSteps.contains(w.get("step")))) {
                    warnings.add(w);
                }
            }
            for (Map<String, Object> v : recorded.subList(0, Math.min(20, recorded.size()))) {
                warnings.add(0, Py.dict("severity", "warning", "code", "recorded", "step", v.get("step"),
                        "message", "As recorded on the trailer: " + v.get("message")));
            }
            plan.put("warnings", warnings);
        }

        // ---- one record per pallet
        Map<Object, Map<String, Object>> stepRows = new LinkedHashMap<>();
        Map<Object, Object> stepOf = new LinkedHashMap<>();
        for (Map<String, Object> r : placements) {
            stepRows.put(r.get("step"), r);
            stepOf.put(last.units.get(index(r.get("line"))).get("label"), r.get("step"));
        }
        List<Map<String, Object>> unitsOut = new ArrayList<>();
        Map<String, List<Map<String, Object>>> groups = new LinkedHashMap<>();
        groups.put("fixed", fixed);
        groups.put("now", now);
        groups.put("later", later);
        for (Map.Entry<String, List<Map<String, Object>>> g : groups.entrySet()) {
            String group = g.getKey();
            for (Map<String, Object> u : g.getValue()) {
                Map<String, Object> i = last.info.get(u.get("label"));
                if (!Py.truthy(i)) {
                    i = first.info.get(u.get("label"));
                }
                if (!Py.truthy(i)) {
                    i = new LinkedHashMap<>();
                }
                Object step = stepOf.get(u.get("label"));
                Map<String, Object> r = Py.truthy(step) ? stepRows.get(step) : null;
                List<Object> warnings = new ArrayList<>();
                if (!Py.eq(u.get("weight_status"), "known")) {
                    warnings.add("Gross weight not known: weight limits are not verified for this pallet.");
                }
                if (Py.truthy(u.get("loose"))) {
                    Map<String, Object> c = Py.maps(u.get("contents")).get(0);
                    warnings.add(rstrip("Loose freight, not on a pallet: " + Values.str(c.get("sku")) + " " + Values.str(c.get("name")))
                            + ". It fits on no pallet of the project's pallet type.");
                }
                if (Py.truthy(u.get("consolidation"))) {
                    warnings.add("After consolidation: this pallet does not exist yet. Carry out and confirm the "
                            + "transfers before loading it.");
                }
                Object source = u.get("dims_source");
                if ("estimate".equals(source) || "forecast".equals(source) || "proposed".equals(source)) {
                    warnings.add("Its size is an estimate: measure the finished pallet.");
                }
                if (Boolean.FALSE.equals(u.get("fits"))) {
                    warnings.add("By estimate its boxes do not fit on one pallet: the outline is the tallest permitted pallet.");
                }
                if (Py.eq(i.get("stack"), "unverified")) {
                    List<String> why = new ArrayList<>();
                    if (Py.truthy(i.get("stack_reasons"))) {
                        for (Object x : Py.list(i.get("stack_reasons"))) {
                            why.add((String) x);
                        }
                    }
                    warnings.add("UNVERIFIED stack: " + String.join(" ", why));
                } else if (Py.eq(i.get("stack"), "forecast")) {
                    warnings.add("Forecast stack: confirm the stacking checks when both pallets are built.");
                }
                if (Py.truthy(u.get("more_expected"))) {
                    warnings.add("Still in packing: " + Values.str(u.get("more_expected")) + " more box(es) of its orders are not packed yet.");
                }
                Object unplaced = Py.truthy(i.get("unplaced")) ? i.get("unplaced") : "space";
                Map<String, Object> row = Py.dict(
                        "label", u.get("label"), "kind", u.get("kind"), "forecast", u.get("forecast"), "group", group,
                        "reserved", group.equals("later") || "in_packing".equals(u.get("kind")) || "forecast".equals(u.get("kind")),
                        "placed", r != null, "step", step, "line", r != null ? r.get("line") : i.get("index"),
                        "tier", r != null ? i.get("tier") : null, "on", r != null ? i.get("on") : null,
                        "under", r != null ? i.get("under") : null, "stack", r != null ? i.get("stack") : null,
                        "stack_reasons", Py.truthy(i.get("stack_reasons")) ? i.get("stack_reasons") : new ArrayList<>(),
                        "reason", r != null ? null : unplaced,
                        "reason_text", r != null ? null : Planner.UNPLACED_REASONS.get(unplaced),
                        "gross_kg", u.get("gross_kg"), "weight_status", u.get("weight_status"), "dims_source", u.get("dims_source"),
                        "destination", u.get("destination"), "stop", u.get("stop"), "boxes", u.get("boxes"),
                        "product_volume_m3", u.get("product_volume_m3"), "warnings", warnings,
                        "capacity", u.get("capacity"), "loose", Py.truthy(u.get("loose")), "consolidation", u.get("consolidation"));
                if (r != null) {
                    for (String k : List.of("x", "y", "z", "l", "w", "h", "turn", "access")) {
                        row.put(k, need(r, k));
                    }
                    row.put("position", need(r, "instruction_parts"));
                    row.put("rotated", Math.abs(d(r.get("l")) - d(u.get("l"))) > 0.01);
                }
                if ("forecast".equals(u.get("kind"))) {
                    row.put("contents", u.get("contents"));
                    row.put("arrangement", u.get("arrangement"));
                }
                unitsOut.add(row);
            }
        }

        // a stack that was built and banded before loading goes into the trailer in one move
        Map<String, Map<String, Object>> rows = new LinkedHashMap<>();
        for (Map<String, Object> x : unitsOut) {
            rows.put(Warehouse.keyOf(x.get("label")), x);
        }
        Map<String, Object> banded = new LinkedHashMap<>();
        for (List<Map<String, Object>> members : groups.values()) {
            for (Map<String, Object> u : members) {
                banded.put(Warehouse.keyOf(u.get("label")), u.get("stacked_on"));
            }
        }
        for (Map<String, Object> x : unitsOut) {
            x.put("built", false);
        }
        for (Map<String, Object> x : unitsOut) {
            Map<String, Object> lower = Py.truthy(x.get("placed")) && Py.truthy(x.get("on")) ? rows.get(Warehouse.keyOf(x.get("on")))
                    : null;
            Object below = banded.get(Warehouse.keyOf(x.get("label")));
            if (Py.truthy(lower) && Py.truthy(below) && Warehouse.keyOf(below).equals(Warehouse.keyOf(lower.get("label")))) {
                x.put("built", true);
                lower.put("built", true);
                Py.list(x.get("warnings")).add("Banded to " + lower.get("label") + " before loading: the two go in as one stack.");
                Py.list(lower.get("warnings")).add("Carries " + x.get("label") + ", banded to it before loading: the two go in as one stack.");
            }
        }
        Fingerprint fp = fingerprint(project, truck, sets);
        Map<String, Object> ps = Py.map(project.get("pallet_settings"));
        Map<String, Object> record = Py.dict(
                "id", plan.get("id"), "created_at", Warehouse.now(), "mode", mode, "reserve", reserve,
                "stack_mode", ps.get("stack_mode"), "truck_id", truck.get("id"),
                "fingerprint", fp.digest(), "snapshot", fp.snapshot(), "plan", plan, "units", unitsOut,
                "excluded", sets.get("excluded"), "unverified", unverified, "notes", notes,
                "waiting_in_packing", sets.containsKey("waiting") ? sets.get("waiting") : (Object) 0L);
        record.put("metrics", metrics(project, record));
        record.put("diff", diff(Py.map(load.get("plan")), record));
        double elapsed = perf.getAsDouble() - t0;
        Map<String, Object> summary = Py.map(plan.get("summary"));
        summary.put("runtime_s", Py.round(elapsed, 2));
        Map<String, Object> m = Py.map(record.get("metrics"));
        long looseAll = 0;
        long looseIn = 0;
        for (Map<String, Object> u : unitsOut) {
            if (Py.truthy(u.get("loose"))) {
                looseAll += 1;
                looseIn += Py.truthy(u.get("placed")) ? 1 : 0;
            }
        }
        long stacks = Py.i(m.get("stacks"));
        String statement = "Best valid pallet layout found in " + Py.fixed(elapsed, 1) + " s: "
                + (Py.i(m.get("placed_pallets")) - looseIn) + " of " + (Py.i(m.get("planned_pallets")) - looseAll)
                + " pallets, " + m.get("double_stacked") + " of them in " + stacks + " double stack" + plural(stacks)
                + (looseAll != 0 ? ", and " + looseIn + " of " + looseAll + " pieces of loose freight that fit on no pallet" : "")
                + ". A heuristic result, not a proven optimum.";
        Map<String, Object> g = Py.map(m.get("volume_goal"));
        if (Py.truthy(g)) {
            statement += " Volume goal " + cubicFeet(g.get("goal_m3")) + " of freight a truck: this plan carries "
                    + cubicFeet(g.get("planned_m3")) + " (" + Py.fixed(d(g.get("reached")) * 100, 0) + "% of the goal"
                    + (Py.truthy(g.get("met")) ? "" : ", " + cubicFeet(g.get("short_m3")) + " short")
                    + "). All freight of this plan is " + cubicFeet(g.get("all_freight_m3")) + ": "
                    + Py.fixed(d(g.get("trucks_at_goal")), 2) + " truckloads at the goal.";
        }
        if (Py.truthy(m.get("loose_stacked"))) {
            long n = Py.i(m.get("loose_stacked"));
            long bad = Py.i(m.get("loose_stacked_unverified"));
            statement += " " + n + " piece" + plural(n) + " of loose freight stand" + (n != 1 ? "" : "s") + " on other loose "
                    + "freight, as the manifest's stacking rules allow"
                    + (bad != 0 ? "; for " + bad + " of them what the piece below can carry is NOT known (unverified)" : "")
                    + ". Block, bar or strap stacked loose freight so it cannot tip or shift: the program does not "
                    + "plan securement.";
        }
        if (!Py.truthy(plan.get("valid"))) {
            statement = "This layout did NOT pass the independent checks and must not be used.";
        }
        if (Py.truthy(m.get("unverified_stacks"))) {
            statement += " It contains " + m.get("unverified_stacks") + " UNVERIFIED stack(s): not a validated double-stack arrangement.";
        }
        long builtCount = 0;
        boolean anyConsolidated = false;
        boolean anyForecast = false;
        for (Map<String, Object> u : unitsOut) {
            if (!Py.truthy(u.get("placed"))) {
                continue;
            }
            builtCount += Py.truthy(u.get("built")) && Py.eq(u.get("tier"), "upper") ? 1 : 0;
            anyConsolidated |= Py.truthy(u.get("consolidation"));
            anyForecast |= Py.truthy(u.get("forecast")) && !Py.truthy(u.get("loose")) && !Py.truthy(u.get("consolidation"));
        }
        if (builtCount != 0) {
            statement += " " + builtCount + " stack" + plural(builtCount) + " of two " + (builtCount != 1 ? "are" : "is")
                    + " built and banded before loading and " + (builtCount != 1 ? "go" : "goes") + " in as one unit each.";
        }
        if (anyConsolidated) {
            statement += " Consolidated pallets are shown as they will be after the approved transfers: confirm the "
                    + "transfers before loading them.";
        }
        if (anyForecast) {
            statement += " Positions of pallets that are not finished are forecasts, not confirmed placements.";
        }
        record.put("statement", statement);
        summary.put("result_statement", statement);
        return record;
    }

    private static String cubicFeet(Object cubicMetres) {
        return Py.grouped(d(cubicMetres) * 35.3146667, 0) + " cu ft";
    }

    private static String rstrip(String s) {
        int end = s.length();
        while (end > 0) {
            int c = s.codePointBefore(end);
            if (!Values.isSpace(c)) {
                break;
            }
            end -= Character.charCount(c);
        }
        return s.substring(0, end);
    }

    private static double envelope(List<Map<String, Object>> rows) {
        List<Object> volumes = new ArrayList<>();
        for (Map<String, Object> u : rows) {
            volumes.add(d(need(u, "l")) * d(need(u, "w")) * d(need(u, "h")));
        }
        return d(Values.sum(volumes)) / 1e6;
    }

    private static Number total(List<Map<String, Object>> rows, String key) {
        List<Object> values = new ArrayList<>();
        for (Map<String, Object> u : rows) {
            values.add(need(u, key));
        }
        return Values.sum(values);
    }

    private static Object ratio(Object v, double usable) {
        return usable != 0 ? Py.round(d(v) / usable, 4) : 0.0;
    }

    private static List<Map<String, Object>> both(List<Map<String, Object>> a, List<Map<String, Object>> b) {
        List<Map<String, Object>> out = new ArrayList<>(a);
        out.addAll(b);
        return out;
    }

    public static Map<String, Object> metrics(Map<String, Object> project, Map<String, Object> record) {
        Map<String, Object> plan = Py.map(need(record, "plan"));
        List<Map<String, Object>> units = Py.maps(need(record, "units"));
        Map<String, Object> summary = Py.map(need(plan, "summary"));
        double usable = Py.truthy(need(summary, "usable_volume_m3")) ? d(summary.get("usable_volume_m3")) : 0.0;
        Map<String, Object> truck = Py.map(need(plan, "truck"));
        double floorArea = d(need(truck, "length_cm")) * d(need(truck, "width_cm")) / 1e4;
        List<Map<String, Object>> placed = new ArrayList<>();
        List<Map<String, Object>> loaded = new ArrayList<>();
        List<Map<String, Object>> ready = new ArrayList<>();
        List<Map<String, Object>> reserved = new ArrayList<>();
        List<Map<String, Object>> stacks = new ArrayList<>();
        List<Map<String, Object>> looseUp = new ArrayList<>();
        for (Map<String, Object> u : units) {
            if (!Py.truthy(need(u, "placed"))) {
                continue;
            }
            placed.add(u);
            Object kind = need(u, "kind");
            if (Py.eq(kind, "loaded")) {
                loaded.add(u);
            }
            if (Py.eq(kind, "ready")) {
                ready.add(u);
            }
            if (Py.eq(kind, "in_packing") || Py.eq(kind, "forecast")) {
                reserved.add(u);
            }
            if (Py.eq(need(u, "tier"), "upper")) {
                (Py.truthy(u.get("loose")) ? looseUp : stacks).add(u);
            }
        }
        Object goal = Py.map(project.get("pallet_settings")).get("volume_goal_m3");
        Map<String, Object> goalInfo = null;
        if (Py.truthy(goal)) {
            Number inTruck = total(placed, "product_volume_m3");
            Number everything = total(units, "product_volume_m3");
            Number shortBy = Values.sub(goal, inTruck);
            goalInfo = Py.dict("goal_m3", goal, "planned_m3", Values.round(inTruck, 4),
                    "reached", Py.round(d(inTruck) / d(goal), 4),
                    "short_m3", Values.round(Values.gt(shortBy, 0.0) ? shortBy : (Object) 0.0, 4),
                    "all_freight_m3", Values.round(everything, 4),
                    "trucks_at_goal", Py.round(d(everything) / d(goal), 3), "met", d(inTruck) >= d(goal) - 1e-9);
        }
        long looseUnverified = 0;
        for (Map<String, Object> u : looseUp) {
            looseUnverified += Py.eq(need(u, "stack"), "verified") ? 0 : 1;
        }
        long unverifiedStacks = 0;
        long forecastStacks = 0;
        for (Map<String, Object> u : stacks) {
            unverifiedStacks += Py.eq(need(u, "stack"), "unverified") ? 1 : 0;
            forecastStacks += Py.eq(need(u, "stack"), "forecast") ? 1 : 0;
        }
        List<Object> floor = new ArrayList<>();
        for (Map<String, Object> u : placed) {
            if (!Py.eq(u.get("tier"), "upper")) {
                floor.add(d(need(u, "l")) * d(need(u, "w")));
            }
        }
        List<Map<String, Object>> loadable = both(loaded, ready);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("planned_pallets", (long) units.size());
        out.put("placed_pallets", (long) placed.size());
        out.put("unplaced_pallets", (long) (units.size() - placed.size()));
        out.put("loaded_pallets", (long) loaded.size());
        out.put("ready_pallets", (long) ready.size());
        out.put("reserved_positions", (long) reserved.size());
        out.put("pallets_remaining_to_load", (long) ready.size());
        out.put("stacks", (long) stacks.size());
        out.put("double_stacked", 2L * stacks.size());
        out.put("single_stacked", (long) placed.size() - 2L * stacks.size());
        out.put("volume_goal", goalInfo);
        out.put("loose_stacked", (long) looseUp.size());
        out.put("loose_stacked_unverified", looseUnverified);
        out.put("unverified_stacks", unverifiedStacks);
        out.put("forecast_stacks", forecastStacks);
        out.put("floor_positions", (long) (placed.size() - stacks.size()));
        out.put("floor_utilization", floorArea != 0 ? Py.round(d(Values.sum(floor)) / 1e4 / floorArea, 4) : 0.0);
        // pallet outlines against the trailer: includes the air inside each pallet's outline
        out.put("envelope_cube", Py.dict("actual", ratio(envelope(loaded), usable), "loadable_now", ratio(envelope(loadable), usable),
                "forecast_final", ratio(envelope(placed), usable)));
        // boxes only: each box is counted once, never together with its pallet's outline
        out.put("product_cube", Py.dict("actual", ratio(total(loaded, "product_volume_m3"), usable),
                "loadable_now", ratio(total(loadable, "product_volume_m3"), usable),
                "forecast_final", ratio(total(placed, "product_volume_m3"), usable)));
        out.put("product_volume_m3", Py.dict("actual", Values.round(total(loaded, "product_volume_m3"), 4),
                "loadable_now", Values.round(total(loadable, "product_volume_m3"), 4),
                "forecast_final", Values.round(total(placed, "product_volume_m3"), 4)));
        out.put("boxes", Py.dict("actual", total(loaded, "boxes"), "loadable_now", total(loadable, "boxes"),
                "forecast_final", total(placed, "boxes")));
        out.put("reserved_volume_m3", Py.round(envelope(reserved), 4));
        out.put("remaining_volume_m3", need(summary, "remaining_volume_m3"));
        out.put("remaining_length_cm", need(summary, "remaining_length_cm"));
        out.put("load_length_cm", need(summary, "load_length_cm"));
        out.put("payload_utilization", need(summary, "payload_utilization"));
        out.put("loaded_weight_kg", need(summary, "loaded_weight_kg"));
        out.put("weight_status", need(summary, "weight_status"));
        out.put("front_rear", need(summary, "front_rear"));
        out.put("left_right", need(summary, "left_right"));
        out.put("excluded_pallets", (long) Py.list(need(record, "excluded")).size());
        return out;
    }

    private static Object orNull(Object v) {
        return Py.truthy(v) ? v : null;
    }

    /** What changes for each pallet between the approved plan and a new one. */
    public static Map<String, Object> diff(Map<String, Object> old, Map<String, Object> fresh) {
        if (!Py.truthy(old)) {
            return Py.dict("first", true, "changes", new ArrayList<>(), "summary", "First plan for this load.");
        }
        Map<Object, Map<String, Object>> before = new LinkedHashMap<>();
        for (Map<String, Object> u : Py.maps(need(old, "units"))) {
            before.put(need(u, "label"), u);
        }
        List<Object> changes = new ArrayList<>();
        for (Map<String, Object> u : Py.maps(need(fresh, "units"))) {
            Object label = need(u, "label");
            Map<String, Object> b = before.remove(label);
            if (b == null) {
                if (!Py.truthy(need(u, "forecast")) || Py.eq(need(u, "kind"), "in_packing")) {
                    changes.add(Py.dict("label", label, "change", "added", "text", "New in the plan"
                            + (Py.truthy(need(u, "placed")) ? "" : " (no room for it)")));
                }
                continue;
            }
            boolean was = Py.truthy(need(b, "placed"));
            boolean is = Py.truthy(need(u, "placed"));
            if (was && !is) {
                changes.add(Py.dict("label", label, "change", "unplaced", "text", "No longer has a place"));
            } else if (!was && is) {
                changes.add(Py.dict("label", label, "change", "placed", "text", "Has a place now"));
            } else if (is) {
                boolean moved = false;
                for (String k : List.of("x", "y", "z")) {
                    if (Math.abs(d(need(b, k)) - d(need(u, k))) > 0.5) {
                        moved = true;
                        break;
                    }
                }
                boolean turned = Math.abs(d(need(b, "l")) - d(need(u, "l"))) > 0.5;
                if (!Py.eq(orNull(b.get("on")), orNull(u.get("on")))) {
                    changes.add(Py.dict("label", label, "change", "stack",
                            "text", Py.truthy(u.get("on")) ? "Now on top of " + Values.str(u.get("on")) : "Now on the floor"));
                } else if (moved || turned) {
                    changes.add(Py.dict("label", label, "change", "moved", "text", "Different position"
                            + (turned ? " and turned" : "")));
                } else if (!Py.eq(need(b, "step"), need(u, "step"))) {
                    changes.add(Py.dict("label", label, "change", "sequence",
                            "text", "Step " + Values.str(b.get("step")) + " becomes step " + Values.str(u.get("step"))));
                }
            }
        }
        for (Map.Entry<Object, Map<String, Object>> e : before.entrySet()) {
            Map<String, Object> b = e.getValue();
            if (!Py.truthy(need(b, "forecast")) || Py.eq(need(b, "kind"), "in_packing")) {
                changes.add(Py.dict("label", e.getKey(), "change", "removed", "text", "No longer in the plan"));
            }
        }
        String summary = changes.isEmpty() ? "No pallet changes position." : changes.size() + " pallet(s) change.";
        return Py.dict("first", false, "changes", changes, "summary", summary);
    }

    private static boolean isFuture(String label) {
        return label.startsWith("FUT-");
    }

    /** Does the approved plan still describe the pallets? {@code {"needs_review", "reasons"}}. */
    public static Map<String, Object> review(Map<String, Object> project) {
        Map<String, Object> record = Py.map(Py.map(project.get("load")).get("plan"));
        if (!Py.truthy(record)) {
            return Py.dict("needs_review", false, "reasons", new ArrayList<>());
        }
        Map<String, Object> truck = null;
        for (Map<String, Object> t : Py.maps(project.get("trucks"))) {
            if (Py.eq(t.get("id"), need(record, "truck_id"))) {
                truck = t;
                break;
            }
        }
        if (truck == null) {
            return Py.dict("needs_review", true, "reasons", Py.listOf("The truck of this plan is no longer in the project."));
        }
        List<String> reasons = new ArrayList<>();
        Map<String, Object> planned = Py.map(Py.map(need(record, "plan")).get("truck"));
        for (String k : Planner.HASH_TRUCK_FIELDS) {
            if (!Py.eq(need(truck, k), planned.get(k))) {
                reasons.add("The truck was changed.");
                break;
            }
        }
        String mode = (String) need(record, "mode");
        Map<String, Object> sets = collect(project, mode, Py.truthy(need(record, "reserve")), truck.get("id"));
        Map<String, Object> now = fingerprint(project, truck, sets).snapshot();
        Map<String, Object> old = Py.map(need(record, "snapshot"));
        List<Map<String, Object>> units = Py.maps(need(record, "units"));
        Set<Object> stacked = new HashSet<>();
        for (Map<String, Object> u : units) {
            if (Py.truthy(u.get("on")) || Py.truthy(u.get("under"))) {
                stacked.add(need(u, "label"));
            }
        }
        for (Map.Entry<String, Object> e : now.entrySet()) {
            String label = e.getKey();
            Map<String, Object> n = Py.map(e.getValue());
            Map<String, Object> o = Py.map(old.get(label));
            boolean real = !isFuture(label);
            if (o == null) {
                if (real) {
                    reasons.add(label + " is not in the plan yet" + (Py.eq(n.get("kind"), "ready") ? " (it is ready to load)." : "."));
                }
                continue;
            }
            if (Py.eq(n.get("kind"), "loaded") && !Py.eq(need(o, "kind"), "loaded")) {
                Map<String, Object> row = null;
                for (Map<String, Object> u : units) {
                    if (Py.eq(need(u, "label"), label)) {
                        row = u;
                        break;
                    }
                }
                boolean elsewhere = !Py.truthy(row) || !Py.truthy(need(row, "placed"));
                if (!elsewhere) {
                    List<Object> pos = Py.list(n.get("pos"));
                    String[] axes = {"x", "y", "z"};
                    for (int k = 0; k < axes.length && k < pos.size(); k++) {
                        if (Math.abs(d(need(row, axes[k])) - d(pos.get(k))) > 0.5) {
                            elsewhere = true;
                            break;
                        }
                    }
                }
                if (elsewhere) {
                    reasons.add(label + " was loaded at a different position than planned.");
                }
                continue;
            }
            boolean resized = false;
            for (String k : List.of("l", "w", "h")) {
                if (Math.abs(d(n.get(k)) - d(need(o, k))) > 0.05) {
                    resized = true;
                    break;
                }
            }
            if (resized) {
                reasons.add("The size of " + label + " changed.");
            } else if (!Py.eq(n.get("gross_kg"), need(o, "gross_kg"))) {
                reasons.add("The weight of " + label + " changed.");
            } else if (stacked.contains(label) && !(Py.eq(n.get("cap"), need(o, "cap"))
                    && Py.eq(n.get("cap_status"), need(o, "cap_status")) && Py.eq(n.get("may_top"), need(o, "may_top")))) {
                reasons.add("The stacking information of " + label + " changed.");
            } else if (!Py.eq(n.get("kind"), need(o, "kind")) && mode.equals("by_packed") && Py.eq(n.get("kind"), "ready")) {
                reasons.add(label + " became ready to load.");
            }
            if (Py.eq(n.get("kind"), "loaded") && Py.eq(need(o, "kind"), "loaded") && !Py.eq(n.get("pos"), need(o, "pos"))) {
                reasons.add("The recorded position of " + label + " changed.");
            }
        }
        List<String> futureOld = new ArrayList<>();
        List<String> futureNew = new ArrayList<>();
        for (String k : old.keySet()) {
            if (!now.containsKey(k) && !isFuture(k)) {
                reasons.add(k + " is no longer available (removed, emptied, or marked as an exception).");
            }
            if (isFuture(k)) {
                futureOld.add(k);
            }
        }
        for (String k : now.keySet()) {
            if (isFuture(k)) {
                futureNew.add(k);
            }
        }
        futureOld.sort(Json::compareCodePoints);
        futureNew.sort(Json::compareCodePoints);
        boolean forecastChanged = !futureOld.equals(futureNew);
        if (!forecastChanged) {
            for (String k : futureNew) {
                if (old.containsKey(k)
                        && Math.abs(d(Py.map(now.get(k)).get("h")) - d(need(Py.map(old.get(k)), "h"))) > 0.05) {
                    forecastChanged = true;
                    break;
                }
            }
        }
        if (forecastChanged) {
            reasons.add("The freight that is not on pallets yet changed, so the forecast pallets changed.");
        }
        List<Object> distinct = unique(reasons);
        return Py.dict("needs_review", !distinct.isEmpty(),
                "reasons", new ArrayList<>(distinct.subList(0, Math.min(40, distinct.size()))));
    }

    // --------------------------------------------------------------------- trailer fit of a consolidation

    /**
     * Which of these pallets may be set on which, by the stacking checks: for consolidation by
     * stacking whole pallets. Height is checked against the selected truck when there is one.
     */
    public static Palletize.Stacking stackPairs(Map<String, Object> project, List<Map<String, Object>> pallets) {
        Map<String, Object> truck = Py.truthy(project.get("trucks")) ? activeTruck(project) : null;
        PackOptions opts = Planner.packOptions(Py.map(project.get("settings")));
        List<Map<String, Object>> units = new ArrayList<>();
        for (Map<String, Object> p : pallets) {
            Map<String, Object> v = Warehouse.view(project, p);
            if (v.get("height_cm") != null) {
                units.add(unit(project, p, v, Py.eq(p.get("packing_status"), "packed") ? "ready" : "in_packing"));
            }
        }
        Matched matched = match(project, truck, units, opts);
        List<Map<String, Object>> pairs = new ArrayList<>();
        for (Map<String, Object> x : matched.pairs()) {
            pairs.add(Py.dict("lower", Py.map(x.get("lower")).get("label"), "upper", Py.map(x.get("upper")).get("label"),
                    "status", x.get("status"), "reasons", x.get("reasons")));
        }
        return new Palletize.Stacking(pairs, matched.unverified());
    }

    private static void countAsVerified(Map<String, Object> u) {
        Map<String, Object> cap = Py.map(u.get("capacity"));
        if (Py.eq(cap.get("status"), "unverified") && cap.get("kg") != null) {
            Map<String, Object> stated = new LinkedHashMap<>(cap);
            stated.put("status", "verified");
            u.put("capacity", stated);
        }
    }

    /**
     * How the project's pallets load into the selected truck when the chosen pallets are replaced
     * by a consolidation's result ({@code results}; null = as they are). Quick, and a forecast:
     * stacks count wherever the figures allow them, built or not.
     */
    public static Map<String, Object> trailerFit(Map<String, Object> project, List<Map<String, Object>> chosen,
            List<Map<String, Object>> results) {
        Map<String, Object> truck = activeTruck(project);
        Map<String, Object> s = Py.map(project.get("pallet_settings"));
        Set<String> skip = new HashSet<>();
        if (results != null) {
            for (Map<String, Object> p : chosen) {
                skip.add(Warehouse.keyOf(p.get("label")));
            }
        }
        Palletize.refresh(project);
        List<Map<String, Object>> units = new ArrayList<>();
        for (Map<String, Object> p : Py.maps(project.get("pallets"))) {
            if (Py.eq(p.get("state"), "empty") || !Py.truthy(p.get("contents")) || Py.truthy(p.get("exception"))
                    || Py.truthy(p.get("loaded")) || skip.contains(Warehouse.keyOf(p.get("label")))) {
                continue;
            }
            Map<String, Object> v = Warehouse.view(project, p);
            if (v.get("height_cm") == null) {
                continue;
            }
            Map<String, Object> u = unit(project, p, v, "ready");
            countAsVerified(u);
            units.add(u);
        }
        Map<String, Object> base = Warehouse.baseOf(project, chosen.get(0));
        Map<String, Map<String, Object>> byId = Warehouse.linesById(project);
        if (Py.truthy(results)) {
            for (Map<String, Object> r : results) {
                Map<String, Object> u;
                if (Py.truthy(need(r, "unchanged"))) {
                    Map<String, Object> p = Warehouse.find(project, need(r, "label"));
                    u = unit(project, p, Warehouse.view(project, p), "ready");
                    if (u.get("l") == null) {
                        continue;
                    }
                } else {
                    List<Map<String, Object>> boxes = Py.maps(need(r, "boxes"));
                    Map<String, Object> m = Py.truthy(r.get("metrics")) ? Py.map(r.get("metrics"))
                            : Palletize.measure(project, base, boxes);
                    Palletize.Capacity cap = Palletize.derivedCapacity(project, base, boxes, d(s.get("min_top_coverage")));
                    List<Map<String, Object>> lines = new ArrayList<>();
                    for (String k : Py.map(need(r, "contents")).keySet()) {
                        lines.add(lineOf(byId, k));
                    }
                    Double kg = cap.kg();
                    u = Py.dict("label", need(r, "label"), "kind", "ready", "forecast", false, "l", need(r, "length_cm"),
                            "w", need(r, "width_cm"),
                            "h", need(r, "height_cm"), "dims_source", "proposed", "gross_kg", need(m, "gross_kg"),
                            "weight_status", m.get("gross_kg") != null ? "known" : "partial",
                            "destination", oneDestination(lines), "stop", smallestStop(lines),
                            "categories", categoriesOf(lines),
                            "capacity", Py.dict("kg", kg, "status", kg != null && kg == 0 ? "no" : (kg != null ? "verified" : "unverified"),
                                    "reason", cap.why()),
                            "may_top", true, "boxes", need(m, "boxes"), "product_volume_m3", need(m, "product_volume_m3"),
                            "more_expected", 0L, "fits", true, "loaded", null);
                }
                countAsVerified(u);
                units.add(u);
            }
        }
        if (units.isEmpty()) {
            return Py.dict("loaded_pallets", 0L, "total_pallets", 0L, "loaded_boxes", 0L, "loaded_product_m3", 0.0, "stacks", 0L,
                    "load_length_cm", 0.0, "product_cube", 0.0);
        }
        Layout best = bestLayout(project, truck, new ArrayList<>(), units, 0.8, null, "", true, null).best();
        Map<String, Object> plan = best.plan;
        Map<String, Object> summary = Py.map(plan.get("summary"));
        List<Map<String, Object>> done = new ArrayList<>();
        for (Map<String, Object> r : Py.maps(plan.get("placements"))) {
            done.add(best.units.get(index(r.get("line"))));
        }
        double usable = Py.truthy(summary.get("usable_volume_m3")) ? d(summary.get("usable_volume_m3")) : 1.0;
        Number volume = total(done, "product_volume_m3");
        long stacks = 0;
        for (Map<String, Object> i : best.info.values()) {
            stacks += Py.eq(i.get("tier"), "upper") ? 1 : 0;
        }
        return Py.dict("loaded_pallets", (long) done.size(), "total_pallets", (long) units.size(),
                "loaded_boxes", total(done, "boxes"),
                "loaded_product_m3", Values.round(volume, 4), "product_cube", Py.round(d(volume) / usable, 4),
                "stacks", stacks,
                "load_length_cm", summary.get("load_length_cm"), "valid", plan.get("valid"));
    }

    // ------------------------------------------------------------------------------- decisions
    private static Map<String, Object> version(Map<String, Object> record, Object n, String reason) {
        Map<String, Object> m = Py.map(need(record, "metrics"));
        Map<String, Object> positions = new LinkedHashMap<>();
        for (Map<String, Object> u : Py.maps(need(record, "units"))) {
            if (Py.truthy(need(u, "placed"))) {
                positions.put((String) need(u, "label"), pick(u, "step", "x", "y", "z", "l", "w", "h", "on", "kind"));
            }
        }
        Map<String, Object> difference = Py.map(need(record, "diff"));
        List<Object> changes = Py.list(need(difference, "changes"));
        return Py.dict("n", n, "at", Warehouse.now(), "plan_id", need(record, "id"), "reason", reason, "mode", need(record, "mode"),
                "reserve", need(record, "reserve"), "stack_mode", need(record, "stack_mode"),
                "placed_pallets", need(m, "placed_pallets"), "planned_pallets", need(m, "planned_pallets"),
                "stacks", need(m, "stacks"),
                "product_cube", need(Py.map(need(m, "product_cube")), "forecast_final"),
                "envelope_cube", need(Py.map(need(m, "envelope_cube")), "forecast_final"),
                "changes", new ArrayList<>(changes.subList(0, Math.min(200, changes.size()))),
                "summary", need(difference, "summary"),
                "positions", positions);
    }

    public static String aLoadDecide(Map<String, Object> project, Map<String, Object> a) {
        Map<String, Object> load = Py.map(project.get("load"));
        Map<String, Object> pending = Py.map(load.get("pending"));
        if (!Py.truthy(pending)) {
            throw new Warehouse.WarehouseError("There is no new plan waiting for approval.");
        }
        if (Py.eq(a.get("decision"), "reject")) {
            load.put("pending", null);
            return Py.truthy(load.get("plan")) ? "The new plan was rejected. The approved plan stays as it was."
                    : "The plan was rejected.";
        }
        if (!Py.eq(a.get("decision"), "approve")) {
            throw new Warehouse.WarehouseError("Approve or reject the plan.");
        }
        if (!Py.truthy(need(Py.map(need(pending, "plan")), "valid"))) {
            throw new Warehouse.WarehouseError("This plan did not pass the independent checks and cannot be approved.");
        }
        List<Object> versions = Py.list(load.get("versions"));
        Object n = Py.truthy(versions) ? Values.add(need(Py.map(versions.get(versions.size() - 1)), "n"), 1L) : (Object) 1L;
        Object given = a.get("reason");
        String reason = Labels.first(Values.str(Py.truthy(given) ? given : (Py.eq(n, 1L) ? "First plan" : "Replanned")), 300);
        List<Object> all = new ArrayList<>(versions);
        all.add(version(pending, n, reason));
        load.put("versions", new ArrayList<>(all.subList(Math.max(0, all.size() - Warehouse.MAX_VERSIONS), all.size())));
        pending.put("version", n);
        load.put("plan", pending);
        load.put("pending", null);
        Warehouse.event(project, "plan_approved", "Loading plan version " + Values.str(n) + " approved (" + reason + ").");
        return "Loading plan version " + Values.str(n) + " is approved. Pallets on it are assigned; none is loaded until it is confirmed.";
    }

    public static String aLoadClear(Map<String, Object> project, Map<String, Object> a) {
        Map<String, Object> load = Py.map(project.get("load"));
        load.put("pending", null);
        load.put("plan", null);
        return "The loading plan was removed. Recorded loaded pallets are kept.";
    }

    /**
     * Why a pallet cannot be where it is said to be: outside the trailer, or where another loaded
     * pallet or a built-in structure already is.
     */
    private static List<String> geometryProblems(Map<String, Object> project, Map<String, Object> truck,
            Map<String, Object> pallet, Map<String, Object> box) {
        Truck eff = Planner.effectiveTruck(truck);
        List<String> out = new ArrayList<>();
        double x = d(box.get("x"));
        double y = d(box.get("y"));
        double z = d(box.get("z"));
        double l = d(box.get("l"));
        double w = d(box.get("w"));
        double h = d(box.get("h"));
        if (x < -0.01 || y < -0.01 || x + l > d(truck.get("length_cm")) + 0.01 || y + w > eff.width + 0.01
                || z + h > d(truck.get("height_cm")) + 0.01) {
            out.add("That position reaches outside the trailer.");
        }
        for (Map<String, Object> other : Py.maps(project.get("pallets"))) {
            Map<String, Object> o = Py.map(other.get("loaded"));
            if (other == pallet || !Py.truthy(o) || !Py.eq(o.get("truck_id"), truck.get("id"))) {
                continue;
            }
            if (x < d(o.get("x")) + d(o.get("l")) - 0.01 && x + l > d(o.get("x")) + 0.01
                    && y < d(o.get("y")) + d(o.get("w")) - 0.01 && y + w > d(o.get("y")) + 0.01
                    && z < d(o.get("z")) + d(o.get("h")) - 0.01 && z + h > d(o.get("z")) + 0.01) {
                out.add("That position overlaps " + other.get("label") + ", which is recorded as loaded there.");
            }
        }
        for (Map<String, Object> st : Py.maps(truck.get("structures"))) {
            if (x < d(st.get("x_cm")) + d(st.get("length_cm")) - 0.01 && x + l > d(st.get("x_cm")) + 0.01
                    && y < d(st.get("y_cm")) + d(st.get("width_cm")) - 0.01 && y + w > d(st.get("y_cm")) + 0.01
                    && z < d(st.get("z_cm")) + d(st.get("height_cm")) - 0.01 && z + h > d(st.get("z_cm")) + 0.01) {
                out.add("That position reaches into "
                        + (Py.truthy(st.get("name")) ? st.get("name") : ((String) st.get("kind")).replace('_', ' ')) + ".");
            }
        }
        return out;
    }

    private static Map<String, Object> with(Map<String, Object> a, String key, Object value) {
        Map<String, Object> out = new LinkedHashMap<>(a);
        out.put(key, value);
        return out;
    }

    /**
     * Confirm a pallet as loaded. A stack that was built and banded before loading is one move:
     * confirming either of its pallets confirms both, the lower one first.
     */
    public static String aConfirmLoad(Map<String, Object> project, Map<String, Object> a) {
        Map<String, Object> record = Py.map(Py.map(project.get("load")).get("plan"));
        Map<String, Object> pallet = Warehouse.find(project, a.get("label"));
        Map<String, Object> upper = null;
        if (Py.truthy(pallet.get("stacked_on"))) {
            upper = pallet;
        } else {
            for (Map<String, Object> p : Py.maps(project.get("pallets"))) {
                if (Py.truthy(p.get("stacked_on"))
                        && Warehouse.keyOf(p.get("stacked_on")).equals(Warehouse.keyOf(pallet.get("label")))) {
                    upper = p;
                    break;
                }
            }
        }
        Map<String, Object> row = null;
        for (Map<String, Object> u : unitsOf(record)) {
            if (Warehouse.keyOf(need(u, "label")).equals(Warehouse.keyOf(pallet.get("label")))) {
                row = u;
                break;
            }
        }
        if (upper == null && Py.truthy(row) && Py.truthy(row.get("built")) && !Py.truthy(pallet.get("loaded"))
                && a.get("actual") == null) {
            Object other = Py.truthy(row.get("on")) ? row.get("on") : row.get("under");
            throw new Warehouse.WarehouseError("The plan shows " + pallet.get("label") + " banded in one stack with "
                    + Values.str(other) + ", and that stack is not "
                    + "confirmed as built. Confirm the stacks in Consolidation first, or make a new plan.");
        }
        if (upper == null || Py.truthy(upper.get("loaded"))) {
            return confirmOne(project, a, false);
        }
        Map<String, Object> lower = Warehouse.find(project, upper.get("stacked_on"));
        Object actual = a.get("actual");
        if (Py.truthy(lower.get("loaded"))) {                         // the lower one went in by itself earlier: only the upper is left
            return confirmOne(project, with(a, "label", upper.get("label")), false);
        }
        if (actual == null) {
            Map<String, Object> top = null;
            for (Map<String, Object> u : unitsOf(record)) {
                if (Warehouse.keyOf(need(u, "label")).equals(Warehouse.keyOf(upper.get("label")))) {
                    top = u;
                }
            }
            if (!(Py.truthy(top) && Py.truthy(top.get("built")) && Py.truthy(top.get("placed"))
                    && Warehouse.keyOf(top.get("on")).equals(Warehouse.keyOf(lower.get("label"))))) {
                throw new Warehouse.WarehouseError(upper.get("label") + " is banded on top of " + lower.get("label")
                        + ", but the approved plan does not "
                        + "show them as one stack. Make a new plan first.");
            }
            confirmOne(project, Py.dict("label", lower.get("label")), false);
            confirmOne(project, Py.dict("label", upper.get("label")), true);
        } else {
            Map<String, Object> where = Py.map(actual);
            confirmOne(project, Py.dict("label", lower.get("label"), "actual", with(where, "on", "")), false);
            confirmOne(project, Py.dict("label", upper.get("label"), "actual", with(where, "on", lower.get("label"))), false);
        }
        Warehouse.event(project, "loaded_stack", lower.get("label") + " with " + upper.get("label")
                + " banded on top went in as one stack.", Py.dict("labels", Py.listOf(lower.get("label"), upper.get("label"))));
        return lower.get("label") + " with " + upper.get("label") + " banded on top is confirmed as loaded: one stack"
                + (actual == null ? "." : ", recorded where it was actually put. Review the rest of the plan.");
    }

    /**
     * The loader confirms that a pallet is physically on the trailer.
     *
     * <p>Without {@code actual} it is where the approved plan put it, and it must be the next
     * pallet of the loading sequence. With {@code actual} ({@code x_cm} from the front wall,
     * {@code y_cm} from the left wall, {@code rotated}, {@code on}: label of the pallet below, or
     * empty for the floor) the real position is recorded instead, and the rest of the plan is to
     * be reviewed.
     */
    static String confirmOne(Map<String, Object> project, Map<String, Object> a, boolean inStack) {
        Map<String, Object> record = Py.map(Py.map(project.get("load")).get("plan"));
        Map<String, Object> pallet = Warehouse.find(project, a.get("label"));
        Object label = pallet.get("label");
        String key = Warehouse.keyOf(label);
        if (Py.truthy(pallet.get("loaded"))) {
            throw new Warehouse.WarehouseError(label + " is already recorded as loaded.");
        }
        if (Py.truthy(pallet.get("exception"))) {
            throw new Warehouse.WarehouseError(label + " is marked as an exception. Clear the exception before loading it.");
        }
        if (!Py.eq(pallet.get("packing_status"), "packed") || !Py.truthy(pallet.get("contents"))) {
            throw new Warehouse.WarehouseError(label + " is still in packing. Only a completed pallet can be loaded: mark it as "
                    + "Packed first.");
        }
        Map<String, Object> truck = activeTruck(project);
        if (Py.truthy(record) && !Py.eq(need(record, "truck_id"), truck.get("id"))) {
            throw new Warehouse.WarehouseError("The approved plan is for another truck. Select that truck, or make a new plan.");
        }
        Map<String, Object> planned = null;
        for (Map<String, Object> u : unitsOf(record)) {
            if (Warehouse.keyOf(need(u, "label")).equals(key)) {
                planned = u;
                break;
            }
        }
        if (Py.truthy(planned) && Py.truthy(planned.get("consolidation"))) {
            throw new Warehouse.WarehouseError("The plan shows " + label + " as it will be after an approved consolidation, and the transfers "
                    + "are not confirmed. Confirm the consolidation first, then plan again.");
        }
        Palletize.refresh(project);
        Map<String, Object> v = Warehouse.view(project, pallet);
        Object highest = null;
        for (Map<String, Object> p : Py.maps(project.get("pallets"))) {
            if (Py.truthy(p.get("loaded"))) {
                Object recorded = need(Py.map(p.get("loaded")), "seq");
                if (highest == null || Values.gt(recorded, highest)) {
                    highest = recorded;
                }
            }
        }
        Object seq = Values.add(highest == null ? (Object) 0L : highest, 1L);
        Object actual = a.get("actual");
        if (actual == null) {
            if (!Py.truthy(record)) {
                throw new Warehouse.WarehouseError("There is no approved loading plan. Make and approve a plan, or record where the "
                        + "pallet was actually put.");
            }
            List<Map<String, Object>> units = Py.maps(need(record, "units"));
            Map<String, Object> unit = null;
            for (Map<String, Object> u : units) {
                if (Warehouse.keyOf(need(u, "label")).equals(key)) {
                    unit = u;
                    break;
                }
            }
            if (unit == null || !Py.truthy(need(unit, "placed"))) {
                throw new Warehouse.WarehouseError(label + " has no position on the approved plan. Make a new plan, or record where "
                        + "it was actually put.");
            }
            boolean changed = v.get("height_cm") == null;
            if (!changed) {
                double a1 = d(v.get("length_cm"));
                double a2 = d(v.get("width_cm"));
                double b1 = d(need(unit, "l"));
                double b2 = d(need(unit, "w"));
                changed = Math.abs(Math.min(a1, a2) - Math.min(b1, b2)) > 0.5 || Math.abs(Math.max(a1, a2) - Math.max(b1, b2)) > 0.5
                        || Math.abs(d(v.get("height_cm")) - d(need(unit, "h"))) > 0.5;
            }
            if (changed) {
                throw new Warehouse.WarehouseError("The size of " + label + " changed after the plan was made. Replan before loading it.");
            }
            Set<String> loaded = new HashSet<>();
            for (Map<String, Object> p : Py.maps(project.get("pallets"))) {
                if (Py.truthy(p.get("loaded"))) {
                    loaded.add(Warehouse.keyOf(p.get("label")));
                }
            }
            List<Map<String, Object>> sequence = new ArrayList<>();
            for (Map<String, Object> u : units) {
                if (Py.truthy(need(u, "placed"))) {
                    sequence.add(u);
                }
            }
            Map<String, Object> first = null;
            for (Map<String, Object> u : byStep(sequence)) {
                if (!loaded.contains(Warehouse.keyOf(need(u, "label")))) {
                    first = u;
                    break;
                }
            }
            if (first != null && !Warehouse.keyOf(first.get("label")).equals(key) && !inStack) {
                String why = Py.truthy(need(first, "forecast")) ? first.get("label") + " is not ready yet"
                        : first.get("label") + " comes first";
                throw new Warehouse.WarehouseError(
                        label + " is step " + Values.str(need(unit, "step")) + " of the plan, and the next step is "
                        + Values.str(need(first, "step")) + ": " + why + ". Loading out "
                        + "of order can block positions further in. Load in order, replan with what is ready, or record where "
                        + "the pallet was actually put.");
            }
            Map<String, Object> box = pick(unit, "x", "y", "z", "l", "w", "h");
            List<String> problems = geometryProblems(project, truck, pallet, box);
            if (!problems.isEmpty()) {
                throw new Warehouse.WarehouseError(problems.get(0) + " Replan before loading this pallet.");
            }
            Object on = need(unit, "on");
            if (Py.truthy(on) && !loaded.contains(Warehouse.keyOf(on))) {
                throw new Warehouse.WarehouseError(label + " goes on top of " + Values.str(on) + ", which is not loaded yet.");
            }
            Map<String, Object> entry = Py.dict("truck_id", truck.get("id"));
            entry.putAll(box);
            entry.put("on", on);
            entry.put("seq", seq);
            entry.put("at", Warehouse.now());
            entry.put("as_planned", true);
            pallet.put("loaded", entry);
            Warehouse.event(project, "loaded", label + " confirmed loaded as planned (step " + Values.str(unit.get("step")) + ").",
                    Py.dict("label", label));
            return label + " is confirmed as loaded (step " + Values.str(unit.get("step")) + ").";
        }
        if (v.get("height_cm") == null) {
            throw new Warehouse.WarehouseError("The size of " + label + " is not known. Measure it first.");
        }
        Map<String, Object> where = Py.map(actual);
        double x;
        double y;
        try {
            x = Values.toFloat(where.get("x_cm"));
            y = Values.toFloat(where.get("y_cm"));
        } catch (Values.Refused e) {
            throw new Warehouse.WarehouseError("Give the distance from the front wall and from the left wall.");
        }
        boolean rotated = Py.truthy(where.get("rotated"));
        Object l = rotated ? v.get("width_cm") : v.get("length_cm");
        Object w = rotated ? v.get("length_cm") : v.get("width_cm");
        Object z = 0.0;
        Object on = null;
        if (Py.truthy(where.get("on"))) {
            Map<String, Object> lower = Warehouse.find(project, where.get("on"));
            Map<String, Object> below = Py.map(lower.get("loaded"));
            if (lower == pallet || !Py.truthy(below) || !Py.eq(below.get("truck_id"), truck.get("id"))) {
                throw new Warehouse.WarehouseError(lower.get("label") + " is not recorded as loaded, so nothing can be recorded on top of it.");
            }
            for (Map<String, Object> p : Py.maps(project.get("pallets"))) {
                if (Py.truthy(p.get("loaded"))
                        && Warehouse.keyOf(need(Py.map(p.get("loaded")), "on")).equals(Warehouse.keyOf(lower.get("label")))) {
                    throw new Warehouse.WarehouseError("Another pallet is already recorded on top of " + lower.get("label") + ".");
                }
            }
            z = Values.add(need(below, "z"), need(below, "h"));
            on = lower.get("label");
        }
        Map<String, Object> box = Py.dict("x", x, "y", y, "z", z, "l", l, "w", w, "h", v.get("height_cm"));
        List<String> problems = geometryProblems(project, truck, pallet, box);
        if (!problems.isEmpty()) {
            throw new Warehouse.WarehouseError(problems.get(0) + " Check the measurements: a pallet cannot be recorded there.");
        }
        Map<String, Object> entry = Py.dict("truck_id", truck.get("id"));
        entry.putAll(box);
        entry.put("on", on);
        entry.put("seq", seq);
        entry.put("at", Warehouse.now());
        entry.put("as_planned", false);
        pallet.put("loaded", entry);
        Warehouse.event(project, "loaded_elsewhere", label + " recorded as loaded at a position other than planned.",
                Py.dict("label", label));
        return label + " is recorded where it was actually put. Review the rest of the plan.";
    }

    /**
     * Check a stored pallet plan again from its coordinates (a file may have been edited).
     * Returns false, and marks the plan invalid, when it no longer passes.
     */
    public static boolean recheck(Map<String, Object> record) {
        Map<String, Object> plan = Py.map(need(record, "plan"));
        Map<String, Object> fresh;
        try {
            fresh = Planner.checkPlan(plan);
        } catch (Planner.PlanError | Values.Refused | NoSuchElementException e) {
            plan.put("valid", false);
            return false;
        }
        List<Object> loaded = new ArrayList<>();
        for (Map<String, Object> u : Py.maps(need(record, "units"))) {
            if (Py.eq(u.get("kind"), "loaded")) {
                loaded.add(need(u, "step"));
            }
        }
        Map<String, Object> validation = Py.map(fresh.get("validation"));
        boolean faults = false;
        for (Map<String, Object> v : Py.maps(validation.get("violations"))) {
            boolean recorded = false;
            for (Object step : loaded) {
                if (Py.eq(step, v.get("step"))) {
                    recorded = true;
                    break;
                }
            }
            if (!recorded) {
                faults = true;
                break;
            }
        }
        if (faults && Py.truthy(plan.get("valid"))) {
            plan.put("valid", false);
            plan.put("validation", validation);
            plan.put("warnings", fresh.get("warnings"));
            String statement = "This layout did NOT pass the independent checks and must not be used.";
            Map<String, Object> summary = Py.map(need(plan, "summary"));
            summary.put("result_statement", statement);
            record.put("statement", statement);
            return false;
        }
        return true;
    }

    public static final Map<String, Warehouse.Action> ACTIONS = actions();

    private static Map<String, Warehouse.Action> actions() {
        Map<String, Warehouse.Action> m = new LinkedHashMap<>();
        m.put("load_decide", LoadPlan::aLoadDecide);
        m.put("load_clear", LoadPlan::aLoadClear);
        m.put("confirm_load", LoadPlan::aConfirmLoad);
        return Collections.unmodifiableMap(m);
    }

    private static Number metric(List<Map<String, Object>> plans, String key) {
        List<Object> values = new ArrayList<>();
        for (Map<String, Object> c : plans) {
            values.add(need(Py.map(need(c, "metrics")), key));
        }
        return Values.sum(values);
    }

    /** The figures of the Results section, each marked as actual, proposed or forecast. */
    public static Map<String, Object> results(Map<String, Object> project) {
        Map<String, Object> t = Warehouse.totals(project);
        List<Map<String, Object>> confirmed = new ArrayList<>();
        List<Map<String, Object>> open = new ArrayList<>();
        for (Map<String, Object> c : Py.maps(project.get("consolidations"))) {
            Object status = need(c, "status");
            if (Py.eq(status, "confirmed")) {
                confirmed.add(c);
            }
            if (Py.eq(status, "proposed") || Py.eq(status, "approved")) {
                open.add(c);
            }
        }
        Map<String, Object> record = Py.map(Py.map(project.get("load")).get("plan"));
        Map<String, Object> out = Py.dict(
                "totals", t,
                "consolidation", Py.dict(
                        "proposed_plans", (long) open.size(),
                        "proposed_pallets", metric(open, "proposed_pallets"),
                        "proposed_eliminated", metric(open, "eliminated"),
                        "confirmed_plans", (long) confirmed.size(),
                        "confirmed_pallets", metric(confirmed, "proposed_pallets"),
                        "confirmed_eliminated", metric(confirmed, "eliminated"),
                        "boxes_to_transfer", metric(open, "boxes_to_transfer"),
                        "boxes_transferred", metric(confirmed, "boxes_to_transfer"),
                        "handling_minutes_estimate", metric(open, "handling_minutes_estimate")),
                "plan", null, "accounting", new ArrayList<Object>(Warehouse.account(project)));
        if (Py.truthy(record)) {
            Set<String> loadedNow = new HashSet<>();
            for (Map<String, Object> p : Py.maps(project.get("pallets"))) {
                if (Py.truthy(p.get("loaded"))) {
                    loadedNow.add(Warehouse.keyOf(p.get("label")));
                }
            }
            Map<String, Object> m = new LinkedHashMap<>(Py.map(need(record, "metrics")));
            long confirmedNow = 0;
            long remaining = 0;
            List<Object> unplaced = new ArrayList<>();
            List<Map<String, Object>> units = Py.maps(need(record, "units"));
            for (Map<String, Object> u : units) {
                boolean there = loadedNow.contains(Warehouse.keyOf(need(u, "label")));
                confirmedNow += there ? 1 : 0;
            }
            for (Map<String, Object> u : units) {
                if (Py.truthy(need(u, "placed")) && !Py.truthy(need(u, "forecast"))
                        && !loadedNow.contains(Warehouse.keyOf(u.get("label")))) {
                    remaining += 1;
                }
            }
            m.put("confirmed_loaded_now", confirmedNow);
            m.put("remaining_to_load_now", remaining);
            Map<String, Object> plan = Py.map(need(record, "plan"));
            List<Object> warnings = Py.list(need(plan, "warnings"));
            for (Map<String, Object> u : units) {
                if (!Py.truthy(need(u, "placed"))) {
                    unplaced.add(Py.dict("label", u.get("label"), "reason_text", need(u, "reason_text"), "kind", need(u, "kind")));
                }
            }
            out.put("plan", Py.dict("metrics", m, "valid", need(plan, "valid"), "statement", need(record, "statement"),
                    "version", record.get("version"), "mode", need(record, "mode"), "reserve", need(record, "reserve"),
                    "warnings", new ArrayList<>(warnings.subList(0, Math.min(50, warnings.size()))),
                    "unplaced", unplaced,
                    "excluded", need(record, "excluded"), "unverified", need(record, "unverified")));
        }
        return out;
    }
}

