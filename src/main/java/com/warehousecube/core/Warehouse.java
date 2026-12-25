package com.warehousecube.core;

import com.warehousecube.util.Json;
import com.warehousecube.util.Py;
import com.warehousecube.util.PyRandom;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Warehouse records: packing status, pallet labels and what stands on each pallet.
 *
 * <p>A project's freight lines say what was ordered. This class adds what the warehouse has
 * done with it so far:
 *
 * <ul>
 * <li>how many boxes of a line are packed ({@code qty_packed}, 0 .. quantity),
 * <li>the pallets (one record per physical pallet, identified by its label),
 * <li>which boxes are on which pallet ({@code contents}: line id -> number of boxes).
 * </ul>
 *
 * <p>Boxes of one freight line are interchangeable, so the link between a box and its pallet is
 * kept as a count per line and pallet. {@link #unitAssignments} turns the counts into one row per
 * box ({@code <line id>#<n>}) for exports. A SKU is never an identifier here: lines have their own
 * ids, and the same SKU can be on any number of lines and pallets.
 *
 * <p>Every change goes through {@link #apply}: it checks the request, changes a copy and re-checks
 * that every box is still accounted for exactly once. Nothing is guessed: a weight that is
 * not known stays unknown, and a pallet's size is one of
 *
 * <pre>
 *     measured        someone measured the finished pallet
 *     arrangement     the boxes were confirmed to stand as an arrangement says
 *     estimate        computed from the contents by the packing engine; says so everywhere
 * </pre>
 *
 * <p>Lengths are centimetres and weights kilograms, as everywhere behind the interface.
 */
public final class Warehouse {
    private Warehouse() {
    }

    public static final List<String> PACKING = List.of("in_packing", "packed");
    public static final List<String> LOADING = List.of("not_ready", "ready", "assigned", "loaded", "exception");
    public static final Map<String, String> PACKING_LABELS = texts("in_packing", "In Packing", "packed", "Packed");
    public static final Map<String, String> LOADING_LABELS = texts("not_ready", "Not Ready", "ready", "Ready to Load",
            "assigned", "Assigned", "loaded", "Loaded", "exception", "Exception");
    public static final List<String> SOURCES = List.of("imported", "manual", "generated", "consolidated", "simulated");
    public static final Map<String, String> EXCEPTIONS = texts("damaged", "Freight is damaged", "missing",
            "Freight is missing", "hold", "On hold", "other", "Other problem");
    public static final List<Map<String, Object>> STACK_MODES = List.of(
            option("single", "Single Stack Only", "Every pallet stands on the trailer floor."),
            option("double", "Double Stack Allowed",
                    "Pallets are stacked two high wherever the stacking checks allow it."),
            option("auto", "Automatic Stack Selection",
                    "Stacks only as many pallets as are needed to load the freight, and keeps the rest on the floor."));
    public static final List<Map<String, Object>> STRATEGIES = List.of(
            option("stack_pallets", "Stack Whole Pallets",
                    "Sets complete pallets on top of each other, to be banded together. No box is moved by hand. "
                            + "Only pairs that pass the stacking checks."),
            option("balanced", "Balanced",
                    "Weighs pallet count, handling work and how the result loads into the selected truck."),
            option("min_pallets", "Minimum Pallets", "The fewest pallets the checks allow."),
            option("max_utilization", "Maximum Pallet Utilization",
                    "The densest pallets: the least empty space inside each pallet's outline."),
            option("min_handling", "Minimum Handling",
                    "Empties whole pallets onto others and moves as few boxes as possible."),
            option("best_trailer_fit", "Best Trailer Fit",
                    "Tries each result in the selected truck and keeps the one that loads the most freight, "
                            + "even when that means more, shorter pallets that can be double stacked."));

    /**
     * A 48 x 40 in pallet is the default footprint. Deck height, tare weight and the height and
     * weight limits differ from warehouse to warehouse: the tare weight and the gross limit
     * start empty (not known), and nothing is called weight-validated while they are.
     * {@code volume_goal_m3} is the freight volume (boxes only) a truck is meant to carry;
     * null: no goal.
     */
    public static final Map<String, Object> PALLET_SETTINGS = Collections.unmodifiableMap(Py.dict(
            "length_cm", 121.92, "width_cm", 101.6, "deck_height_cm", 15.24, "tare_kg", null,
            "max_height_cm", 182.88, "max_gross_kg", null, "overhang_cm", 0.0,
            "stack_mode", "auto", "stack_clearance_cm", 5.0, "stack_weight_ratio", 1.0, "allow_unverified_stacks", false,
            "stack_same_destination", true, "min_top_coverage", 0.8,
            "allow_mixed_destinations", false, "keep_orders_separate", false, "separation_rules", List.of(),
            "equipment_max_kg", null, "equipment_lift_height_cm", null,
            "strategy", "stack_pallets",
            "volume_goal_m3", null));
    /** {@code stacked_on} is the label of the pallet this one stands on, banded to it (a stack of two). */
    public static final Map<String, Object> PALLET_DEFAULTS = Collections.unmodifiableMap(Py.dict(
            "label", "", "barcode", "", "source", "manual", "simulated", false, "state", "active",
            "packing_status", "in_packing", "contents", List.of(), "base", null, "measured", null,
            "arrangement", null, "proposal", null, "estimate", null,
            "stackable", null, "may_top", true, "max_top_load_kg", null,
            "destination", "", "note", "", "exception", null, "loaded", null, "origin", List.of(), "created_at", "",
            "sim_raised", null,
            "stacked_on", null));
    public static final Map<String, Object> LOAD_DEFAULTS = Collections.unmodifiableMap(Py.dict(
            "mode", "by_truck", "reserve", false, "plan", null, "pending", null, "versions", List.of(),
            "events", List.of()));
    public static final int MAX_PALLETS = 2000;
    public static final int MAX_VERSIONS = 30;
    public static final int MAX_EVENTS = 300;
    public static final double TOL = 1e-6;

    private static Map<String, String> texts(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int k = 0; k < kv.length; k += 2) {
            m.put(kv[k], kv[k + 1]);
        }
        return Collections.unmodifiableMap(m);
    }

    private static Map<String, Object> option(String key, String label, String description) {
        return Collections.unmodifiableMap(Py.dict("key", key, "label", label, "description", description));
    }

    /** The request cannot be carried out; the message is for the user. */
    public static class WarehouseError extends Planner.PlanError {
        private static final long serialVersionUID = 1L;

        public WarehouseError(String message) {
            super(message);
        }
    }

    /** One kind of change to a project: carries it out in place and returns a sentence for the user. */
    @FunctionalInterface
    public interface Action {
        String run(Map<String, Object> project, Map<String, Object> action);
    }

    /** Says whether boxes (line id -> number of boxes) can be built on one pallet of the project's type. */
    @FunctionalInterface
    public interface Fits {
        boolean fits(Map<String, Long> contents);
    }

    /** The changed project and a sentence for the user. */
    public record Result(Map<String, Object> project, String message) {
    }

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss'+00:00'", Locale.ROOT);

    /** Where the time of day comes from; tests put a fixed clock here. */
    static Supplier<String> clock = Warehouse::systemNow;

    static String systemNow() {
        return OffsetDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.SECONDS).format(STAMP);
    }

    /** The current time, universal time to the second: {@code 2026-01-31T12:00:00+00:00}. */
    public static String now() {
        return clock.get();
    }

    /** Labels are compared without regard to case and surrounding blanks. */
    public static String keyOf(Object label) {
        return Labels.casefold(Values.strip(Labels.collapse(text(label))));
    }

    public static String cleanLabel(Object label) {
        return Labels.first(Values.strip(Labels.collapse(text(label))), 64);
    }

    // --------------------------------------------------------------------- reading values
    /** The text of a value, nothing ("", 0, null, an empty list) being the empty text. */
    private static String text(Object v) {
        return Py.truthy(v) ? Values.str(v) : "";
    }

    /** A value that is not there, where one is needed to go on: the record it is part of is not usable. */
    private static Object need(Map<String, Object> m, String key) {
        if (!m.containsKey(key)) {
            throw new Values.Refused("no " + key);
        }
        return m.get(key);
    }

    /** A whole number of any size as a count; beyond the range of counts it stops at the ends. */
    private static long clamp(Number n) {
        if (n instanceof BigInteger big) {
            return big.signum() < 0 ? Long.MIN_VALUE : Long.MAX_VALUE;
        }
        return n.longValue();
    }

    /**
     * The number of boxes in one entry of a pallet's contents. A count beyond anything that
     * can stand in a warehouse (it does not fit a 64-bit number) counts as the largest one.
     */
    private static long held(Map<String, Object> entry) {
        return clamp((Number) entry.get("count"));
    }

    private static long whole(Object v) {
        return clamp(Values.toInt(v));
    }

    private static BigInteger big(Number n) {
        return n instanceof BigInteger b ? b : BigInteger.valueOf(n.longValue());
    }

    /**
     * The members of a list that may be missing. Text counts as its characters and a map as
     * its keys; a number or a truth value is not a list of anything and cannot be worked with.
     */
    private static List<Object> each(Object v) {
        if (!Py.truthy(v)) {
            return List.of();
        }
        if (v instanceof List<?> l) {
            return new ArrayList<>(l);
        }
        if (v instanceof CharSequence s) {
            List<Object> out = new ArrayList<>();
            s.toString().codePoints().forEach(c -> out.add(new String(Character.toChars(c))));
            return out;
        }
        if (v instanceof Map<?, ?> m) {
            return new ArrayList<>(m.keySet());
        }
        throw new IllegalArgumentException("A list was expected, not " + Values.repr(v) + ".");
    }

    /** The map a value is, an empty one for nothing; anything else cannot be worked with. */
    private static Map<String, Object> mapOrEmpty(Object v) {
        if (!Py.truthy(v)) {
            return new LinkedHashMap<>();
        }
        if (v instanceof Map<?, ?>) {
            return Py.map(v);
        }
        throw new IllegalArgumentException("A record was expected, not " + Values.repr(v) + ".");
    }

    /** Is the value one of the keys? A list or a record can never be looked up and cannot be worked with. */
    private static boolean isKey(Map<String, ?> table, Object v) {
        if (v instanceof List<?> || v instanceof Map<?, ?>) {
            throw new IllegalArgumentException("A name was expected, not " + Values.repr(v) + ".");
        }
        return v instanceof String s && table.containsKey(s);
    }

    /** Is the value one of these names? */
    private static boolean oneOf(List<String> names, Object v) {
        return v instanceof String s && names.contains(s);
    }

    private static boolean isMap(Object v) {
        return v instanceof Map<?, ?>;
    }

    private static <T> List<T> last(List<T> list, int n) {
        return list.size() <= n ? list : new ArrayList<>(list.subList(list.size() - n, list.size()));
    }

    // ------------------------------------------------------------------------- normalizing
    private static Double num(Object value, Double otherwise, boolean positive, Double minimum) {
        Double v;
        try {
            v = Planner.num(value);
        } catch (Planner.PlanError e) {
            return otherwise;
        }
        if (v == null || (positive && v <= 0) || (minimum != null && v < minimum)) {
            return otherwise;
        }
        return v;
    }

    private static List<String> keys(List<Map<String, Object>> options) {
        List<String> out = new ArrayList<>();
        for (Map<String, Object> m : options) {
            out.add((String) m.get("key"));
        }
        return out;
    }

    public static Map<String, Object> normalizeSettings(Map<String, Object> raw) {
        Map<String, Object> s = new LinkedHashMap<>(PALLET_SETTINGS);
        for (Map.Entry<String, Object> e : mapOrEmpty(raw).entrySet()) {
            if (PALLET_SETTINGS.containsKey(e.getKey())) {
                s.put(e.getKey(), e.getValue());
            }
        }
        for (String key : List.of("length_cm", "width_cm", "max_height_cm")) {
            s.put(key, num(s.get(key), (Double) PALLET_SETTINGS.get(key), true, null));
        }
        s.put("deck_height_cm", num(s.get("deck_height_cm"), (Double) PALLET_SETTINGS.get("deck_height_cm"), false, 0.0));
        if (Py.f(s.get("max_height_cm")) <= Py.f(s.get("deck_height_cm")) + 1) {
            s.put("max_height_cm", PALLET_SETTINGS.get("max_height_cm"));
        }
        for (String key : List.of("tare_kg", "max_gross_kg", "equipment_max_kg", "equipment_lift_height_cm")) {
            s.put(key, num(s.get(key), null, true, null));
        }
        s.put("volume_goal_m3", num(s.get("volume_goal_m3"), null, true, null));
        s.put("overhang_cm", larger(0.0, smaller(15.0, num(s.get("overhang_cm"), 0.0, false, null))));
        s.put("stack_clearance_cm", num(s.get("stack_clearance_cm"), 5.0, false, 0.0));
        s.put("stack_weight_ratio", num(s.get("stack_weight_ratio"), 1.0, true, null));
        s.put("min_top_coverage", larger(0.5, smaller(1.0, num(s.get("min_top_coverage"), 0.8, false, null))));
        if (!keys(STACK_MODES).contains(s.get("stack_mode"))) {
            s.put("stack_mode", "auto");
        }
        if (!keys(STRATEGIES).contains(s.get("strategy"))) {
            s.put("strategy", "balanced");
        }
        for (String key : List.of("allow_unverified_stacks", "stack_same_destination", "allow_mixed_destinations",
                "keep_orders_separate")) {
            s.put(key, Py.truthy(s.get(key)));
        }
        List<Object> rules = new ArrayList<>();
        for (Object r : each(s.get("separation_rules"))) {
            if (r instanceof Map<?, ?>) {
                Map<String, Object> rule = Py.map(r);
                String a = Values.strip(text(rule.get("a")));
                String b = Values.strip(text(rule.get("b")));
                if (!a.isEmpty() && !b.isEmpty()) {
                    rules.add(Py.dict("a", a, "b", b));
                }
            }
        }
        s.put("separation_rules", rules);
        return s;
    }

    /** The second value when it is the smaller one, else the first (which also stands when they cannot be ordered). */
    private static double smaller(double a, double b) {
        return b < a ? b : a;
    }

    private static double larger(double a, double b) {
        return b > a ? b : a;
    }

    private static final List<String> BOX_NUMBERS = List.of("x", "y", "z", "l", "w", "h");

    private static List<Object> boxes(Object raw) {
        List<Object> out = new ArrayList<>();
        for (Object b : each(raw)) {
            try {
                if (!(b instanceof Map<?, ?>)) {
                    throw new Values.Refused("not a box");
                }
                Map<String, Object> box = Py.map(b);
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("line_id", Values.str(need(box, "line_id")));
                for (String k : BOX_NUMBERS) {
                    row.put(k, Values.toFloat(need(box, k)));
                }
                out.add(row);
            } catch (Values.Refused e) {
                return new ArrayList<>();
            }
        }
        return out;
    }

    private static Map<String, Object> arrangement(Object value) {
        if (!(value instanceof Map<?, ?>)) {
            return null;
        }
        Map<String, Object> raw = Py.map(value);
        List<Object> boxes = boxes(raw.get("boxes"));
        if (boxes.isEmpty()) {
            return null;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        try {
            out.put("boxes", boxes);
            out.put("key", text(raw.get("key")));
            out.put("length_cm", Values.toFloat(need(raw, "length_cm")));
            out.put("width_cm", Values.toFloat(need(raw, "width_cm")));
            out.put("height_cm", Values.toFloat(need(raw, "height_cm")));
            out.put("space", isMap(raw.get("space")) ? raw.get("space") : new LinkedHashMap<String, Object>());
            out.put("source", text(raw.get("source")));
            out.put("at", text(raw.get("at")));
        } catch (Values.Refused e) {
            return null;
        }
        for (String key : List.of("metrics", "steps", "validation", "before", "notes")) {
            if (raw.containsKey(key)) {
                out.put(key, raw.get(key));
            }
        }
        return out;
    }

    public static Map<String, Object> normalizePallet(Map<String, Object> raw) {
        Map<String, Object> p = new LinkedHashMap<>(PALLET_DEFAULTS);
        for (Map.Entry<String, Object> e : mapOrEmpty(raw).entrySet()) {
            if (PALLET_DEFAULTS.containsKey(e.getKey())) {
                p.put(e.getKey(), e.getValue());
            }
        }
        p.put("label", cleanLabel(p.get("label")));
        p.put("barcode", Labels.first(Values.strip(text(p.get("barcode"))), 64));
        p.put("source", p.get("source") instanceof String s && SOURCES.contains(s) ? s : "manual");
        p.put("simulated", Py.truthy(p.get("simulated")) || "simulated".equals(p.get("source")));
        p.put("state", "empty".equals(p.get("state")) ? "empty" : "active");
        p.put("packing_status", p.get("packing_status") instanceof String s && PACKING.contains(s) ? s : "in_packing");
        Map<String, BigInteger> merged = new LinkedHashMap<>();
        for (Object item : each(p.get("contents"))) {
            if (!(item instanceof Map<?, ?>)) {
                continue;
            }
            Map<String, Object> c = Py.map(item);
            BigInteger n;
            try {
                n = big(Values.toInt(need(c, "count")));
            } catch (Values.Refused e) {
                continue;
            }
            if (n.signum() > 0 && Py.truthy(c.get("line_id"))) {
                merged.merge(Values.str(c.get("line_id")), n, BigInteger::add);
            }
        }
        List<Object> contents = new ArrayList<>();
        for (Map.Entry<String, BigInteger> e : merged.entrySet()) {
            BigInteger n = e.getValue();
            contents.add(Py.dict("line_id", e.getKey(), "count", n.bitLength() < 64 ? (Object) n.longValue() : n));
        }
        p.put("contents", contents);
        Map<String, Object> base = isMap(p.get("base")) ? Py.map(p.get("base")) : null;
        if (Py.truthy(base)) {
            Map<String, Object> kept = new LinkedHashMap<>();
            for (String k : List.of("length_cm", "width_cm", "deck_height_cm", "tare_kg", "max_height_cm", "max_gross_kg")) {
                boolean deck = k.equals("deck_height_cm");
                Double v = num(base.get(k), null, !deck, deck ? 0.0 : null);
                if (v != null) {
                    kept.put(k, v);
                }
            }
            base = kept.isEmpty() ? null : kept;
        }
        p.put("base", base);
        Map<String, Object> m = isMap(p.get("measured")) ? Py.map(p.get("measured")) : null;
        if (Py.truthy(m)) {
            Map<String, Object> read = new LinkedHashMap<>();
            boolean any = false;
            for (String k : List.of("length_cm", "width_cm", "height_cm", "gross_kg")) {
                Double v = num(m.get(k), null, true, null);
                read.put(k, v);
                any = any || v != null;
            }
            m = any ? read : null;
        }
        p.put("measured", m);
        p.put("arrangement", arrangement(p.get("arrangement")));
        p.put("proposal", arrangement(p.get("proposal")));
        Map<String, Object> e = isMap(p.get("estimate")) ? Py.map(p.get("estimate")) : null;
        Map<String, Object> estimate = null;
        if (Py.truthy(e)) {
            try {
                estimate = new LinkedHashMap<>();
                estimate.put("key", Values.str(need(e, "key")));
                estimate.put("length_cm", Values.toFloat(need(e, "length_cm")));
                estimate.put("width_cm", Values.toFloat(need(e, "width_cm")));
                estimate.put("height_cm", Values.toFloat(need(e, "height_cm")));
                estimate.put("fits", Py.truthy(need(e, "fits")));
                estimate.put("pallets_needed", narrow(Values.toInt(Py.truthy(e.get("pallets_needed")) ? e.get("pallets_needed") : 1L)));
                estimate.put("top_coverage", num(e.get("top_coverage"), null, false, null));
                estimate.put("boxes", boxes(e.get("boxes")));
                estimate.put("space", isMap(e.get("space")) ? e.get("space") : new LinkedHashMap<String, Object>());
            } catch (Values.Refused | IllegalArgumentException x) {
                estimate = null;
            }
        }
        p.put("estimate", estimate);
        p.put("stackable", p.get("stackable") == null ? null : Py.truthy(p.get("stackable")));
        p.put("may_top", Py.truthy(p.get("may_top")));
        p.put("max_top_load_kg", num(p.get("max_top_load_kg"), null, false, 0.0));
        p.put("destination", Labels.first(Values.strip(text(p.get("destination"))), 120));
        p.put("note", Labels.first(text(p.get("note")), 2000));
        Map<String, Object> x = isMap(p.get("exception")) ? Py.map(p.get("exception")) : null;
        p.put("exception", !Py.truthy(x) ? null : Py.dict(
                "reason", isKey(EXCEPTIONS, x.get("reason")) ? x.get("reason") : "other",
                "note", Labels.first(text(x.get("note")), 500), "at", text(x.get("at"))));
        Map<String, Object> ld = isMap(p.get("loaded")) ? Py.map(p.get("loaded")) : null;
        Map<String, Object> loaded = null;
        if (Py.truthy(ld)) {
            try {
                loaded = new LinkedHashMap<>();
                loaded.put("truck_id", text(ld.get("truck_id")));
                for (String k : BOX_NUMBERS) {
                    loaded.put(k, Values.toFloat(need(ld, k)));
                }
                String on = cleanLabel(ld.get("on"));
                loaded.put("on", on.isEmpty() ? null : on);
                loaded.put("seq", narrow(Values.toInt(Py.truthy(ld.get("seq")) ? ld.get("seq") : 0L)));
                loaded.put("at", text(ld.get("at")));
                loaded.put("as_planned", !ld.containsKey("as_planned") || Py.truthy(ld.get("as_planned")));
            } catch (Values.Refused r) {
                loaded = null;
            }
        }
        p.put("loaded", loaded);
        List<Object> origin = new ArrayList<>();
        for (Object o : each(p.get("origin"))) {
            String label = cleanLabel(o);
            if (!label.isEmpty()) {
                origin.add(label);
            }
        }
        p.put("origin", origin);
        p.put("created_at", text(p.get("created_at")));
        Map<String, Object> raised = isMap(p.get("sim_raised")) && Py.b(p.get("simulated")) ? Py.map(p.get("sim_raised")) : null;
        Map<String, Object> simRaised = null;
        if (Py.truthy(raised)) {
            try {
                simRaised = new LinkedHashMap<>();
                for (Map.Entry<String, Object> r : raised.entrySet()) {
                    simRaised.put(String.valueOf(r.getKey()), narrow(Values.toInt(r.getValue())));
                }
            } catch (Values.Refused r) {
                simRaised = null;
            }
        }
        p.put("sim_raised", simRaised);
        return p;
    }

    /** A whole number as documents hold it. */
    private static Object narrow(Number n) {
        return n instanceof BigInteger ? n : (Object) n.longValue();
    }

    /**
     * Bring the warehouse part of a project into shape, in place. Returns notices.
     *
     * <p>A project saved before pallets existed has none of it: every line starts with nothing
     * packed and there are no pallets. Records that contradict each other are repaired in the
     * direction that loses nothing: a pallet never holds more boxes of a line than the line has.
     */
    public static List<String> normalize(Map<String, Object> project) {
        List<String> notices = new ArrayList<>();
        project.put("pallet_settings", normalizeSettings(mapOrEmpty(project.get("pallet_settings"))));
        List<Map<String, Object>> lines = new ArrayList<>();
        for (Object line : each(project.get("lines"))) {
            lines.add(Py.map(line));
        }
        Map<String, Map<String, Object>> byId = new LinkedHashMap<>();
        for (Map<String, Object> line : lines) {
            byId.put((String) line.get("id"), line);
        }
        List<Map<String, Object>> pallets = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Object raw : each(project.get("pallets"))) {
            if (!(raw instanceof Map<?, ?>)) {
                continue;
            }
            Map<String, Object> p = normalizePallet(Py.map(raw));
            String label = (String) p.get("label");
            if (label.isEmpty() || seen.contains(keyOf(label))) {
                notices.add("A pallet record without a usable, unique label (" + (label.isEmpty() ? "no label" : label)
                        + ") was left out.");
                continue;
            }
            seen.add(keyOf(label));
            List<Object> kept = new ArrayList<>();
            for (Map<String, Object> c : Py.maps(p.get("contents"))) {
                if (byId.containsKey(c.get("line_id"))) {
                    kept.add(c);
                }
            }
            p.put("contents", kept);
            pallets.add(p);
        }
        if (pallets.size() > MAX_PALLETS) {
            pallets = new ArrayList<>(pallets.subList(0, MAX_PALLETS));
        }
        Map<String, Long> on = new LinkedHashMap<>();
        for (Map<String, Object> p : pallets) {
            List<Object> kept = new ArrayList<>();
            for (Map<String, Object> c : Py.maps(p.get("contents"))) {
                String lineId = (String) c.get("line_id");
                long q = quantity(byId.get(lineId));
                long room = q - on.getOrDefault(lineId, 0L);
                if (held(c) > room) {
                    Object sku = byId.get(lineId).get("sku");
                    notices.add("Pallet " + p.get("label") + " listed more boxes of " + Values.str(Py.truthy(sku) ? sku : lineId)
                            + " than the freight list has: the extra boxes were left off the pallet.");
                    c.put("count", Math.max(0L, room));
                }
                on.merge(lineId, held(c), Long::sum);
                if (held(c) > 0) {
                    kept.add(c);
                }
            }
            p.put("contents", kept);
        }
        // a stack is two pallets that both hold freight; the lower one stands on nothing and carries one
        Map<String, Map<String, Object>> byKey = new LinkedHashMap<>();
        for (Map<String, Object> p : pallets) {
            byKey.put(keyOf(p.get("label")), p);
        }
        Set<String> carrying = new HashSet<>();
        for (Map<String, Object> p : pallets) {
            Map<String, Object> lower = p.get("stacked_on") instanceof String s && !s.isEmpty() ? byKey.get(keyOf(s)) : null;
            if (lower == null || lower == p || !Py.truthy(p.get("contents")) || !Py.truthy(lower.get("contents"))
                    || "empty".equals(lower.get("state")) || carrying.contains(keyOf(lower.get("label")))) {
                p.put("stacked_on", null);
                continue;
            }
            p.put("stacked_on", lower.get("label"));
            carrying.add(keyOf(lower.get("label")));
        }
        for (Map<String, Object> p : pallets) {      // two high: what carries a pallet does not stand on one itself
            if (carrying.contains(keyOf(p.get("label")))) {
                p.put("stacked_on", null);
            }
        }
        for (Map<String, Object> line : lines) {
            long q = quantity(line);
            Object value = line.get("qty_packed");
            long packed = countable(value) ? clamp(Values.toInt(value)) : 0L;
            line.put("qty_packed", Math.max(on.getOrDefault((String) line.get("id"), 0L), Math.min(q, Math.max(0L, packed))));
        }
        project.put("pallets", pallets);
        List<Object> cons = new ArrayList<>();
        for (Object c : each(project.get("consolidations"))) {
            if (c instanceof Map<?, ?> m && Py.truthy(m.get("id"))
                    && oneOf(List.of("proposed", "approved", "confirmed", "rejected"), m.get("status"))) {
                cons.add(c);
            }
        }
        project.put("consolidations", last(cons, 20));
        Map<String, Object> given = isMap(project.get("load")) ? Py.map(project.get("load")) : new LinkedHashMap<>();
        Map<String, Object> load = Py.copyMap(LOAD_DEFAULTS);
        for (Map.Entry<String, Object> e : given.entrySet()) {
            if (LOAD_DEFAULTS.containsKey(e.getKey())) {
                load.put(e.getKey(), e.getValue());
            }
        }
        load.put("mode", "by_truck".equals(load.get("mode")) || "by_packed".equals(load.get("mode")) ? load.get("mode") : "by_truck");
        load.put("reserve", Py.truthy(load.get("reserve")));
        for (String key : List.of("plan", "pending")) {
            if (!(load.get(key) instanceof Map<?, ?> record && record.get("plan") instanceof Map<?, ?>
                    && record.get("units") instanceof List<?>)) {
                load.put(key, null);
            }
        }
        for (String key : List.of("versions", "events")) {
            List<Object> kept = new ArrayList<>();
            for (Object v : each(load.get(key))) {
                if (v instanceof Map<?, ?>) {
                    kept.add(v);
                }
            }
            load.put(key, last(kept, key.equals("versions") ? MAX_VERSIONS : MAX_EVENTS));
        }
        project.put("load", load);
        return notices;
    }

    /** A number that is a number: not "not a number". Truth values count as 1 and 0. */
    private static boolean countable(Object v) {
        if (v instanceof Boolean) {
            return true;
        }
        return v instanceof Number n && !(Py.isFloat(v) && Double.isNaN(n.doubleValue()));
    }

    private static long quantity(Map<String, Object> line) {
        Object q = line.get("quantity");
        return countable(q) && Values.gt(q, 0L) ? clamp(Values.toInt(q)) : 0L;
    }

    /** The packed count of a line as recorded, nothing being 0. */
    private static long packedOf(Map<String, Object> line) {
        Object v = line.get("qty_packed");
        return Py.truthy(v) ? whole(v) : 0L;
    }

    // ------------------------------------------------------------------------------ lookups
    public static Map<String, Object> find(Map<String, Object> project, Object label) {
        String k = keyOf(label);
        for (Map<String, Object> p : Py.maps(project.get("pallets"))) {
            if (keyOf(p.get("label")).equals(k) || (Py.truthy(p.get("barcode")) && keyOf(p.get("barcode")).equals(k))) {
                return p;
            }
        }
        throw new WarehouseError("There is no pallet with the label or barcode '" + cleanLabel(label) + "'.");
    }

    public static Map<String, Map<String, Object>> linesById(Map<String, Object> project) {
        Map<String, Map<String, Object>> out = new LinkedHashMap<>();
        for (Map<String, Object> line : Py.maps(project.get("lines"))) {
            out.put((String) line.get("id"), line);
        }
        return out;
    }

    public static Map<String, Long> onPallets(Map<String, Object> project) {
        Map<String, Long> out = new LinkedHashMap<>();
        for (Map<String, Object> p : Py.maps(project.get("pallets"))) {
            for (Map<String, Object> c : Py.maps(p.get("contents"))) {
                out.merge((String) c.get("line_id"), held(c), Long::sum);
            }
        }
        return out;
    }

    /** The pallet a label stands for: the project's pallet type, with this pallet's own values where given. */
    public static Map<String, Object> baseOf(Map<String, Object> project, Map<String, Object> pallet) {
        Map<String, Object> s = Py.map(project.get("pallet_settings"));
        Map<String, Object> base = new LinkedHashMap<>();
        for (String k : List.of("length_cm", "width_cm", "deck_height_cm", "tare_kg", "max_height_cm", "max_gross_kg",
                "overhang_cm")) {
            base.put(k, s.get(k));
        }
        if (Py.truthy(pallet.get("base"))) {
            base.putAll(Py.map(pallet.get("base")));
        }
        if (Py.f(base.get("max_height_cm")) <= Py.f(base.get("deck_height_cm")) + 1) {
            base.put("max_height_cm", Py.f(base.get("deck_height_cm")) + 1.0);
        }
        return base;
    }

    /** Fingerprint of everything a pallet's computed size depends on. */
    public static String contentsKey(Map<String, Object> project, Map<String, Object> pallet) {
        Map<String, Map<String, Object>> byId = linesById(project);
        List<Map<String, Object>> contents = new ArrayList<>(Py.maps(pallet.get("contents")));
        contents.sort((a, b) -> Json.compareCodePoints((String) a.get("line_id"), (String) b.get("line_id")));
        List<Object> rows = new ArrayList<>();
        for (Map<String, Object> c : contents) {
            Map<String, Object> line = byId.get(c.get("line_id"));
            if (Py.truthy(line)) {
                rows.add(Py.listOf(c.get("line_id"), c.get("count"), line.get("length_cm"), line.get("width_cm"),
                        line.get("height_cm"), line.get("weight_kg"), line.get("rotation"), line.get("allowed_up"),
                        line.get("stackable"), line.get("fragile"), line.get("max_load_kg"), line.get("max_stack"),
                        line.get("category")));
            }
        }
        List<Object> payload = Py.listOf(rows, baseOf(project, pallet),
                Py.map(project.get("pallet_settings")).get("separation_rules"));
        return sha1(Json.dumps(payload, Json.style().sortKeys())).substring(0, 16);
    }

    private static String sha1(String text) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-1").digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder b = new StringBuilder(40);
            for (byte x : hash) {
                b.append(Character.forDigit((x >> 4) & 15, 16)).append(Character.forDigit(x & 15, 16));
            }
            return b.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public static String loadingStatus(Map<String, Object> pallet, Set<String> assigned) {
        if (Py.truthy(pallet.get("exception"))) {
            return "exception";
        }
        if (Py.truthy(pallet.get("loaded"))) {
            return "loaded";
        }
        if (!"packed".equals(pallet.get("packing_status")) || "empty".equals(pallet.get("state"))
                || !Py.truthy(pallet.get("contents"))) {
            return "not_ready";
        }
        return assigned.contains(keyOf(pallet.get("label"))) ? "assigned" : "ready";
    }

    public static Set<String> assignedLabels(Map<String, Object> project) {
        Object load = project.get("load");
        Object plan = Py.truthy(load) ? Py.map(load).get("plan") : null;
        Set<String> out = new LinkedHashSet<>();
        if (!Py.truthy(plan)) {
            return out;
        }
        for (Map<String, Object> u : Py.maps(Py.map(plan).get("units"))) {
            if (Py.truthy(u.get("step")) && !Py.truthy(u.get("forecast"))) {
                out.add(keyOf(need(u, "label")));
            }
        }
        return out;
    }

    // -------------------------------------------------------------------------------- views
    public static Map<String, Object> view(Map<String, Object> project, Map<String, Object> pallet) {
        return view(project, pallet, null, null);
    }

    /** Everything the interface shows about a pallet, worked out from the records. */
    public static Map<String, Object> view(Map<String, Object> project, Map<String, Object> pallet,
            Map<String, Map<String, Object>> linesById, Set<String> assignedLabels) {
        Map<String, Map<String, Object>> byId = Py.truthy(linesById) ? linesById : linesById(project);
        Set<String> assigned = assignedLabels == null ? assignedLabels(project) : assignedLabels;
        Map<String, Object> base = baseOf(project, pallet);
        List<Object> rows = new ArrayList<>();
        long boxes = 0;
        double volume = 0.0;
        double known = 0.0;
        long unknownBoxes = 0;
        Set<String> destinations = new LinkedHashSet<>();
        Set<String> orders = new LinkedHashSet<>();
        Set<String> categories = new LinkedHashSet<>();
        Set<String> skus = new LinkedHashSet<>();
        Object fragile = false;
        boolean nonStackable = false;
        long remainingHere = 0;
        for (Map<String, Object> c : Py.maps(pallet.get("contents"))) {
            Map<String, Object> line = byId.get(c.get("line_id"));
            if (!Py.truthy(line)) {
                continue;
            }
            long n = held(c);
            boxes += n;
            boolean ok = Py.truthy(line.get("length_cm")) && Py.truthy(line.get("width_cm")) && Py.truthy(line.get("height_cm"));
            if (ok) {
                volume += Py.f(line.get("length_cm")) * Py.f(line.get("width_cm")) * Py.f(line.get("height_cm")) * n / 1e6;
            }
            if (line.get("weight_kg") == null) {
                unknownBoxes += n;
            } else {
                known += Py.f(line.get("weight_kg")) * n;
            }
            if (!Py.truthy(fragile)) {
                fragile = Py.truthy(line.get("fragile")) ? (Object) (line.get("max_load_kg") == null) : line.get("fragile");
            }
            nonStackable = nonStackable || !Py.truthy(line.get("stackable"));
            if (Py.truthy(line.get("destination"))) {
                destinations.add((String) line.get("destination"));
            }
            if (Py.truthy(line.get("order_number"))) {
                orders.add((String) line.get("order_number"));
            }
            if (Py.truthy(line.get("category"))) {
                categories.add((String) line.get("category"));
            }
            skus.add((String) (Py.truthy(line.get("sku")) ? line.get("sku") : line.get("id")));
            long left = quantity(line) - packedOf(line);
            remainingHere += left;
            rows.add(Py.dict("line_id", line.get("id"), "sku", line.get("sku"), "name", line.get("name"), "count", n,
                    "order_number", line.get("order_number"),
                    "order_line", line.containsKey("order_line") ? line.get("order_line") : "",
                    "destination", line.get("destination"), "weight_kg", line.get("weight_kg"),
                    "length_cm", line.get("length_cm"), "width_cm", line.get("width_cm"), "height_cm", line.get("height_cm"),
                    "fragile", line.get("fragile"), "stackable", line.get("stackable"), "max_load_kg", line.get("max_load_kg"),
                    "rotation", line.get("rotation"), "handling", line.get("handling"),
                    "line_quantity", quantity(line), "line_remaining", left));
        }
        String key = contentsKey(project, pallet);
        Map<String, Object> measured = Py.truthy(pallet.get("measured")) ? Py.map(pallet.get("measured")) : new LinkedHashMap<>();
        Map<String, Object> arr = Py.truthy(pallet.get("arrangement")) && key.equals(Py.map(pallet.get("arrangement")).get("key"))
                ? Py.map(pallet.get("arrangement")) : null;
        Map<String, Object> est = Py.truthy(pallet.get("estimate")) && key.equals(Py.map(pallet.get("estimate")).get("key"))
                ? Py.map(pallet.get("estimate")) : null;
        Object[] dims;
        String source;
        if (Py.truthy(measured.get("length_cm")) && Py.truthy(measured.get("width_cm")) && Py.truthy(measured.get("height_cm"))) {
            dims = new Object[] {measured.get("length_cm"), measured.get("width_cm"), measured.get("height_cm")};
            source = "measured";
        } else if (Py.truthy(arr)) {
            dims = new Object[] {arr.get("length_cm"), arr.get("width_cm"), arr.get("height_cm")};
            source = "arrangement";
            if (Py.truthy(measured.get("height_cm"))) {
                dims[2] = measured.get("height_cm");
            }
        } else if (Py.truthy(est) && boxes != 0) {
            dims = new Object[] {est.get("length_cm"), est.get("width_cm"), est.get("height_cm")};
            source = "estimate";
            if (Py.truthy(measured.get("height_cm"))) {
                dims[2] = measured.get("height_cm");
                source = "measured_height";
            }
        } else if (boxes == 0) {
            dims = new Object[] {base.get("length_cm"), base.get("width_cm"), base.get("deck_height_cm")};
            source = "empty";
        } else {
            dims = null;
            source = "unknown";
        }
        Object tare = base.get("tare_kg");
        Object gross;
        String weightStatus;
        String weightNote;
        if (Py.truthy(measured.get("gross_kg"))) {
            gross = measured.get("gross_kg");
            weightStatus = "known";
            weightNote = "Weighed.";
        } else if (boxes == 0) {
            gross = tare;
            weightStatus = tare != null ? "known" : "unknown";
            weightNote = "";
        } else if (unknownBoxes == 0 && tare != null) {
            gross = known + Py.f(tare);
            weightStatus = "known";
            weightNote = "";
        } else {
            gross = null;
            weightStatus = unknownBoxes == boxes ? "unknown" : "partial";
            List<String> missing = new ArrayList<>();
            if (unknownBoxes != 0) {
                missing.add(unknownBoxes + " box" + (unknownBoxes != 1 ? "es have" : " has") + " no known weight");
            }
            if (tare == null) {
                missing.add("the pallet's own (tare) weight is not entered");
            }
            weightNote = "Gross weight not known: " + String.join(" and ", missing) + ".";
        }
        Object dest = Py.truthy(pallet.get("destination")) ? pallet.get("destination")
                : (destinations.size() == 1 ? destinations.iterator().next() : "");
        Map<String, Object> proposal = Py.truthy(pallet.get("proposal")) ? Py.map(pallet.get("proposal")) : null;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("label", pallet.get("label"));
        out.put("barcode", pallet.get("barcode"));
        out.put("source", pallet.get("source"));
        out.put("simulated", pallet.get("simulated"));
        out.put("state", pallet.get("state"));
        out.put("packing_status", pallet.get("packing_status"));
        out.put("loading_status", loadingStatus(pallet, assigned));
        out.put("contents", rows);
        out.put("boxes", boxes);
        out.put("skus", (long) skus.size());
        out.put("mixed", skus.size() > 1);
        out.put("product_volume_m3", Py.round(volume, 5));
        out.put("base", base);
        out.put("contents_key", key);
        out.put("length_cm", dims != null ? dims[0] : null);
        out.put("width_cm", dims != null ? dims[1] : null);
        out.put("height_cm", dims != null ? dims[2] : null);
        out.put("dims_source", source);
        out.put("fits", List.of("measured", "arrangement", "empty").contains(source) ? (Object) true
                : (Py.truthy(est) ? est.get("fits") : null));
        out.put("pallets_needed", Py.truthy(est) ? est.get("pallets_needed") : null);
        out.put("over_height", dims != null && Py.f(dims[2]) > Py.f(base.get("max_height_cm")) + 0.01);
        out.put("known_weight_kg", Py.round(known, 3));
        out.put("unknown_weight_boxes", unknownBoxes);
        out.put("tare_kg", tare);
        out.put("gross_kg", gross == null ? null : Values.round(gross, 3));
        out.put("weight_status", weightStatus);
        out.put("weight_note", weightNote);
        out.put("over_weight", gross != null && Py.truthy(base.get("max_gross_kg"))
                && Py.f(gross) > Py.f(base.get("max_gross_kg")) + 1e-6);
        out.put("destination", dest);
        out.put("destinations", sorted(destinations));
        out.put("orders", sorted(orders));
        out.put("categories", sorted(categories));
        out.put("fragile", fragile);
        out.put("non_stackable", nonStackable);
        out.put("has_arrangement", Py.truthy(arr));
        out.put("has_proposal", proposal != null && key.equals(proposal.get("key")));
        out.put("stale_proposal", proposal != null && !key.equals(proposal.get("key")));
        out.put("more_expected", "in_packing".equals(pallet.get("packing_status")) ? remainingHere : 0L);
        out.put("exception", pallet.get("exception"));
        out.put("loaded", pallet.get("loaded"));
        out.put("origin", pallet.get("origin"));
        out.put("stacked_on", pallet.get("stacked_on"));
        out.put("note", pallet.get("note"));
        out.put("stackable", pallet.get("stackable"));
        out.put("may_top", pallet.get("may_top"));
        out.put("max_top_load_kg", pallet.get("max_top_load_kg"));
        return out;
    }

    private static List<Object> sorted(Set<String> values) {
        List<String> out = new ArrayList<>(values);
        out.sort(Json::compareCodePoints);
        return new ArrayList<>(out);
    }

    public static List<Map<String, Object>> views(Map<String, Object> project) {
        Map<String, Map<String, Object>> byId = linesById(project);
        Set<String> assigned = assignedLabels(project);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> p : Py.maps(project.get("pallets"))) {
            out.add(view(project, p, byId, assigned));
        }
        return out;
    }

    /** One row per order: what was ordered, what is packed, and on which pallets it stands. */
    public static List<Map<String, Object>> orderRows(Map<String, Object> project) {
        Map<String, Long> on = onPallets(project);
        Map<String, Set<String>> palletsOf = new LinkedHashMap<>();
        for (Map<String, Object> p : Py.maps(project.get("pallets"))) {
            for (Map<String, Object> c : Py.maps(p.get("contents"))) {
                palletsOf.computeIfAbsent((String) c.get("line_id"), k -> new LinkedHashSet<>()).add((String) p.get("label"));
            }
        }
        Map<String, Map<String, Object>> orders = new LinkedHashMap<>();
        Map<String, Set<String>> destinations = new LinkedHashMap<>();
        Map<String, Set<String>> pallets = new LinkedHashMap<>();
        for (Map<String, Object> line : Py.maps(project.get("lines"))) {
            String key = (String) line.get("order_number");
            Map<String, Object> o = orders.get(key);
            if (o == null) {
                o = Py.dict("order_number", key, "lines", 0L, "ordered", 0L, "packed", 0L, "on_pallets", 0L,
                        "destinations", null, "pallets", null);
                orders.put(key, o);
                destinations.put(key, new LinkedHashSet<>());
                pallets.put(key, new LinkedHashSet<>());
            }
            long q = quantity(line);
            o.put("lines", Py.i(o.get("lines")) + 1);
            o.put("ordered", Py.i(o.get("ordered")) + q);
            o.put("packed", Py.i(o.get("packed")) + packedOf(line));
            o.put("on_pallets", Py.i(o.get("on_pallets")) + on.getOrDefault((String) line.get("id"), 0L));
            if (Py.truthy(line.get("destination"))) {
                destinations.get(key).add((String) line.get("destination"));
            }
            pallets.get(key).addAll(palletsOf.getOrDefault((String) line.get("id"), Set.of()));
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map.Entry<String, Map<String, Object>> e : orders.entrySet()) {
            Map<String, Object> o = e.getValue();
            long remaining = Py.i(o.get("ordered")) - Py.i(o.get("packed"));
            o.put("remaining", remaining);
            o.put("status", Py.i(o.get("ordered")) > 0 && remaining == 0 ? "packed" : "in_packing");
            o.put("destinations", sorted(destinations.get(e.getKey())));
            o.put("pallets", sorted(pallets.get(e.getKey())));
            out.add(o);
        }
        return out;
    }

    public static Map<String, Object> totals(Map<String, Object> project) {
        Map<String, Long> on = onPallets(project);
        long boxes = 0;
        long packed = 0;
        Set<Object> orders = new HashSet<>();
        for (Map<String, Object> line : Py.maps(project.get("lines"))) {
            boxes += quantity(line);
            packed += packedOf(line);
            orders.add(line.get("order_number"));
        }
        long onSum = 0;
        for (long n : on.values()) {
            onSum += n;
        }
        List<Map<String, Object>> all = Py.maps(project.get("pallets"));
        long active = 0;
        long activePacked = 0;
        long loaded = 0;
        long exception = 0;
        long simulated = 0;
        for (Map<String, Object> p : all) {
            if (!"active".equals(p.get("state"))) {
                continue;
            }
            active++;
            activePacked += "packed".equals(p.get("packing_status")) ? 1 : 0;
            loaded += Py.truthy(p.get("loaded")) ? 1 : 0;
            exception += Py.truthy(p.get("exception")) ? 1 : 0;
            simulated += Py.truthy(p.get("simulated")) ? 1 : 0;
        }
        return Py.dict(
                "boxes", boxes, "packed", packed, "in_packing", boxes - packed,
                "on_pallets", onSum, "packed_not_on_pallet", packed - onSum,
                "pallets", active,
                "pallets_packed", activePacked,
                "pallets_in_packing", active - activePacked,
                "pallets_loaded", loaded,
                "pallets_exception", exception,
                "pallets_empty", all.size() - active,
                "simulated_pallets", simulated,
                "orders", (long) orders.size());
    }

    /**
     * Problems in the bookkeeping. Empty when every box is counted once: for each line,
     * boxes on pallets <= boxes packed <= boxes ordered, and a pallet names real lines.
     */
    public static List<String> account(Map<String, Object> project) {
        List<String> out = new ArrayList<>();
        Map<String, Map<String, Object>> byId = linesById(project);
        Map<String, Long> on = new LinkedHashMap<>();
        Set<String> labels = new HashSet<>();
        for (Map<String, Object> p : Py.maps(project.get("pallets"))) {
            if (labels.contains(keyOf(p.get("label")))) {
                out.add("Pallet label " + Values.str(p.get("label")) + " is used twice.");
            }
            labels.add(keyOf(p.get("label")));
            for (Map<String, Object> c : Py.maps(p.get("contents"))) {
                if (!byId.containsKey(c.get("line_id"))) {
                    out.add("Pallet " + Values.str(p.get("label")) + " holds freight that is not in the freight list.");
                }
                on.merge((String) c.get("line_id"), held(c), Long::sum);
            }
            if ("empty".equals(p.get("state")) && Py.truthy(p.get("contents"))) {
                out.add("Pallet " + Values.str(p.get("label")) + " is marked empty but holds boxes.");
            }
        }
        for (Map<String, Object> line : Py.maps(project.get("lines"))) {
            long q = quantity(line);
            long packed = packedOf(line);
            long n = on.getOrDefault((String) line.get("id"), 0L);
            String name = nameOf(line);
            if (n > q) {
                out.add(name + ": " + n + " boxes are assigned to pallets, but only " + q + " exist.");
            } else if (n > packed) {
                out.add(name + ": " + n + " boxes are on pallets, but only " + packed + " are recorded as packed.");
            }
            if (packed > q) {
                out.add(name + ": " + packed + " boxes are recorded as packed, but only " + q + " were ordered.");
            }
        }
        return out;
    }

    /** What a line is called in a message: its SKU, or its id when it has none. */
    private static String nameOf(Map<String, Object> line) {
        return Values.str(Py.truthy(line.get("sku")) ? line.get("sku") : line.get("id"));
    }

    /** The SKU of a line, or its name when it has none. */
    private static String skuOrName(Map<String, Object> line) {
        return Values.str(Py.truthy(line.get("sku")) ? line.get("sku") : line.get("name"));
    }

    /**
     * One row per box: its unit id and where it is. Boxes of a line are numbered pallet by
     * pallet in the order of the pallet list, then the packed boxes that are on no pallet,
     * then the boxes still in packing.
     */
    public static List<Map<String, Object>> unitAssignments(Map<String, Object> project) {
        List<Map<String, Object>> out = new ArrayList<>();
        Map<String, Long> next = new LinkedHashMap<>();
        for (Map<String, Object> line : Py.maps(project.get("lines"))) {
            next.put((String) line.get("id"), 1L);
        }
        Map<String, Map<String, Object>> byId = linesById(project);
        for (Map<String, Object> p : Py.maps(project.get("pallets"))) {
            for (Map<String, Object> c : Py.maps(p.get("contents"))) {
                Map<String, Object> line = byId.get(c.get("line_id"));
                if (line == null) {
                    throw new IllegalStateException("Pallet " + p.get("label") + " holds freight that is not in the freight list.");
                }
                String id = (String) line.get("id");
                for (long k = 0; k < held(c); k++) {
                    out.add(Py.dict("unit_id", id + "#" + next.get(id), "line_id", id, "sku", line.get("sku"),
                            "order_number", line.get("order_number"), "pallet", p.get("label"), "packing_status", "packed"));
                    next.put(id, next.get(id) + 1);
                }
            }
        }
        for (Map<String, Object> line : Py.maps(project.get("lines"))) {
            String id = (String) line.get("id");
            long q = quantity(line);
            long packed = packedOf(line);
            while (next.get(id) <= q) {
                long n = next.get(id);
                out.add(Py.dict("unit_id", id + "#" + n, "line_id", id, "sku", line.get("sku"),
                        "order_number", line.get("order_number"), "pallet", "",
                        "packing_status", n <= packed ? "packed" : "in_packing"));
                next.put(id, n + 1);
            }
        }
        return out;
    }

    // ------------------------------------------------------------------------------ actions
    public static String nextLabel(Map<String, Object> project) {
        return nextLabel(project, "PLT");
    }

    public static String nextLabel(Map<String, Object> project, String prefix) {
        Set<String> taken = new HashSet<>();
        for (Map<String, Object> p : Py.maps(project.get("pallets"))) {
            taken.add(keyOf(p.get("label")));
        }
        BigInteger n = BigInteger.ONE;
        Pattern numbered = Pattern.compile(Pattern.quote(prefix) + "-(\\d+)",
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.UNICODE_CHARACTER_CLASS);
        for (Map<String, Object> p : Py.maps(project.get("pallets"))) {
            Matcher m = numbered.matcher((String) p.get("label"));
            if (m.matches()) {
                n = n.max(new BigInteger(m.group(1)).add(BigInteger.ONE));
            }
        }
        while (taken.contains(keyOf(numberedLabel(prefix, n)))) {
            n = n.add(BigInteger.ONE);
        }
        return numberedLabel(prefix, n);
    }

    private static String numberedLabel(String prefix, BigInteger n) {
        String digits = n.toString();
        return prefix + "-" + "0".repeat(Math.max(0, 3 - digits.length())) + digits;
    }

    public static Map<String, Object> newPallet(Map<String, Object> project) {
        return newPallet(project, null, null);
    }

    public static Map<String, Object> newPallet(Map<String, Object> project, Object label) {
        return newPallet(project, label, null);
    }

    /**
     * Adds a pallet record. {@code fields} are the pallet's other values; {@code prefix} among
     * them is not one of them but the start of the label that is made up when none is given.
     */
    public static Map<String, Object> newPallet(Map<String, Object> project, Object labelGiven, Map<String, Object> fieldsGiven) {
        Map<String, Object> fields = fieldsGiven == null ? new LinkedHashMap<>() : new LinkedHashMap<>(fieldsGiven);
        Object prefix = fields.containsKey("prefix") ? fields.remove("prefix") : "PLT";
        String label = cleanLabel(labelGiven);
        if (label.isEmpty()) {
            label = nextLabel(project, (String) prefix);
        }
        List<Map<String, Object>> pallets = Py.maps(project.get("pallets"));
        for (Map<String, Object> p : pallets) {
            if (keyOf(p.get("label")).equals(keyOf(label))) {
                throw new WarehouseError("Pallet label " + label + " already exists. Every physical pallet needs its own label.");
            }
        }
        String code = Values.strip(text(fields.get("barcode")));
        if (!code.isEmpty()) {
            for (Map<String, Object> p : pallets) {
                if (keyOf(code).equals(keyOf(p.get("barcode"))) || keyOf(code).equals(keyOf(p.get("label")))) {
                    throw new WarehouseError("Barcode " + code + " already belongs to another pallet.");
                }
            }
        }
        if (pallets.size() >= MAX_PALLETS) {
            throw new WarehouseError("A project holds up to " + Py.grouped(MAX_PALLETS) + " pallets.");
        }
        Map<String, Object> raw = Py.dict("label", label, "created_at", now());
        raw.putAll(fields);
        Map<String, Object> pallet = normalizePallet(raw);
        pallets.add(pallet);
        return pallet;
    }

    static void event(Map<String, Object> project, String kind, String text) {
        event(project, kind, text, null);
    }

    /** Adds a line to the log of what happened to pallets and plans; the log keeps its newest entries. */
    static void event(Map<String, Object> project, String kind, String text, Map<String, Object> more) {
        Map<String, Object> load = Py.map(project.get("load"));
        List<Object> events = new ArrayList<>(Py.list(load.get("events")));
        Map<String, Object> entry = Py.dict("at", now(), "kind", kind, "text", text);
        if (more != null) {
            entry.putAll(more);
        }
        events.add(entry);
        load.put("events", last(events, MAX_EVENTS));
    }

    static void mustBeFree(Map<String, Object> pallet, String what) {
        if (Py.truthy(pallet.get("loaded"))) {
            throw new WarehouseError("Pallet " + pallet.get("label") + " is recorded as loaded on the trailer. Confirm that it was "
                    + "unloaded before " + what + ".");
        }
    }

    static void put(Map<String, Object> project, Map<String, Object> pallet, String lineId, long count) {
        List<Map<String, Object>> contents = Py.maps(pallet.get("contents"));
        boolean found = false;
        for (Map<String, Object> c : contents) {
            if (lineId.equals(c.get("line_id"))) {
                c.put("count", held(c) + count);
                found = true;
                break;
            }
        }
        if (!found) {
            contents.add(Py.dict("line_id", lineId, "count", count));
        }
        pallet.put("contents", holding(contents));
        if (Py.truthy(pallet.get("contents")) && "empty".equals(pallet.get("state"))) {
            pallet.put("state", "active");
        }
    }

    private static List<Object> holding(List<Map<String, Object>> contents) {
        List<Object> kept = new ArrayList<>();
        for (Map<String, Object> c : contents) {
            if (held(c) > 0) {
                kept.add(c);
            }
        }
        return kept;
    }

    static void take(Map<String, Object> pallet, String lineId, long count, String name) {
        List<Map<String, Object>> contents = Py.maps(pallet.get("contents"));
        long have = 0;
        for (Map<String, Object> c : contents) {
            if (lineId.equals(c.get("line_id"))) {
                have = held(c);
                break;
            }
        }
        if (count > have) {
            throw new WarehouseError("Pallet " + pallet.get("label") + " holds " + have + " of " + name + ", not " + count + ".");
        }
        for (Map<String, Object> c : contents) {
            if (lineId.equals(c.get("line_id"))) {
                c.put("count", held(c) - count);
            }
        }
        pallet.put("contents", holding(contents));
    }

    static long count(Object value) {
        return count(value, "The number of boxes");
    }

    /** A count typed or sent by the interface: a whole number, 1 or more, written as one. */
    static long count(Object value, String what) {
        Number n;
        try {
            n = Values.toInt(value);
        } catch (Values.Refused e) {
            throw new WarehouseError(what + " must be a whole number.");
        }
        boolean asWritten;
        if (value instanceof CharSequence s) {
            asWritten = Values.strip(s.toString()).equals(n.toString());
        } else {
            asWritten = Values.eq(n, value);
        }
        if (big(n).signum() < 1 || !asWritten) {
            throw new WarehouseError(what + " must be a whole number, 1 or more.");
        }
        return clamp(n);
    }

    static Map<String, Object> line(Map<String, Object> project, Object lineId) {
        Map<String, Object> line = linesById(project).get(Values.str(lineId));
        if (line == null) {
            throw new WarehouseError("That freight record is not in the freight list.");
        }
        return line;
    }

    private static Set<String> texts(Object values) {
        Set<String> out = new HashSet<>();
        for (Object v : each(values)) {
            out.add(Values.str(v));
        }
        return out;
    }

    /** Packed quantity of freight lines: {@code qty} (a number), or {@code status} packed / in_packing. */
    public static String aSetPacked(Map<String, Object> project, Map<String, Object> a) {
        Set<String> ids = texts(a.get("line_ids"));
        Map<String, Long> on = onPallets(project);
        long changed = 0;
        long held = 0;
        for (Map<String, Object> line : Py.maps(project.get("lines"))) {
            String id = (String) line.get("id");
            if (!ids.contains(id)) {
                continue;
            }
            long q = quantity(line);
            long want;
            if ("packed".equals(a.get("status"))) {
                want = q;
            } else if ("in_packing".equals(a.get("status"))) {
                want = on.getOrDefault(id, 0L);          // what stands on a pallet stays packed
                held += want != 0 ? 1 : 0;
            } else {
                BigInteger asked;
                try {
                    asked = big(Values.toInt(a.get("qty")));
                } catch (Values.Refused e) {
                    throw new WarehouseError("The packed quantity must be a whole number.");
                }
                if (asked.signum() < 0 || asked.compareTo(BigInteger.valueOf(q)) > 0) {
                    throw new WarehouseError(nameOf(line) + ": the packed quantity must be between 0 and " + q + ".");
                }
                want = asked.longValue();
                if (want < on.getOrDefault(id, 0L)) {
                    throw new WarehouseError(nameOf(line) + ": " + on.get(id) + " boxes are on pallets, so at "
                            + "least that many are packed. Take boxes off the pallets first.");
                }
            }
            if (!Values.eq(want, line.get("qty_packed"))) {
                line.put("qty_packed", want);
                changed += 1;
            }
        }
        String note = held != 0 ? " " + held + " record(s) keep the boxes that are on pallets as packed." : "";
        return changed + " freight record" + (changed != 1 ? "s" : "") + " updated." + note;
    }

    public static String aOrderStatus(Map<String, Object> project, Map<String, Object> a) {
        Set<String> orders = texts(a.get("orders"));
        List<Object> ids = new ArrayList<>();
        for (Map<String, Object> line : Py.maps(project.get("lines"))) {
            if (orders.contains(line.get("order_number"))) {
                ids.add(line.get("id"));
            }
        }
        if (ids.isEmpty()) {
            throw new WarehouseError("Choose at least one order.");
        }
        if (!oneOf(PACKING, a.get("status"))) {
            throw new WarehouseError("The packing status is Packed or In Packing.");
        }
        return aSetPacked(project, Py.dict("line_ids", ids, "status", a.get("status")));
    }

    public static String aPalletCreate(Map<String, Object> project, Map<String, Object> a) {
        Map<String, Object> pallet = newPallet(project, a.get("label"), Py.dict(
                "barcode", Py.truthy(a.get("barcode")) ? a.get("barcode") : "",
                "source", Py.truthy(a.get("label")) ? "manual" : "generated",
                "note", Py.truthy(a.get("note")) ? a.get("note") : ""));
        return "Pallet " + pallet.get("label") + " created.";
    }

    /** The label of the pallet a loaded pallet stands on, as a key; empty for the floor and for pallets not loaded. */
    private static String standsOn(Map<String, Object> pallet) {
        Object loaded = pallet.get("loaded");
        return keyOf(Py.truthy(loaded) ? Py.map(loaded).get("on") : null);
    }

    public static String aPalletUpdate(Map<String, Object> project, Map<String, Object> a) {
        Map<String, Object> pallet = find(project, a.get("label"));
        Map<String, Object> patch = new LinkedHashMap<>(mapOrEmpty(a.get("patch")));
        List<Map<String, Object>> pallets = Py.maps(project.get("pallets"));
        if (patch.containsKey("label")) {
            String name = cleanLabel(patch.remove("label"));
            if (name.isEmpty()) {
                throw new WarehouseError("A pallet needs a label.");
            }
            String own = keyOf(pallet.get("label"));
            if (!keyOf(name).equals(own)) {
                for (Map<String, Object> p : pallets) {
                    if (keyOf(p.get("label")).equals(keyOf(name))) {
                        throw new WarehouseError("Pallet label " + name + " already exists. Every physical pallet needs its own label.");
                    }
                }
            }
            boolean carries = false;
            for (Map<String, Object> p : pallets) {
                carries = carries || standsOn(p).equals(own);
            }
            if (Py.truthy(pallet.get("loaded")) || carries) {
                mustBeFree(pallet, "renaming it");
            }
            Object old = pallet.get("label");
            pallet.put("label", name);
            for (Map<String, Object> p : pallets) {
                List<Object> origin = new ArrayList<>();
                for (Object o : Py.list(p.get("origin"))) {
                    origin.add(keyOf(o).equals(keyOf(old)) ? name : o);
                }
                p.put("origin", origin);
            }
        }
        if (patch.containsKey("barcode")) {
            String code = Values.strip(text(patch.get("barcode")));
            if (!code.isEmpty()) {
                for (Map<String, Object> p : pallets) {
                    if (p != pallet && (keyOf(code).equals(keyOf(p.get("barcode"))) || keyOf(code).equals(keyOf(p.get("label"))))) {
                        throw new WarehouseError("Barcode " + code + " already belongs to another pallet.");
                    }
                }
            }
        }
        if ("packed".equals(patch.get("packing_status")) && !Py.truthy(pallet.get("contents"))) {
            throw new WarehouseError("Pallet " + pallet.get("label") + " is empty: there is nothing to mark as packed.");
        }
        if (patch.containsKey("packing_status") && !oneOf(PACKING, patch.get("packing_status"))) {
            throw new WarehouseError("The packing status is Packed or In Packing.");
        }
        if ("in_packing".equals(patch.get("packing_status"))) {
            mustBeFree(pallet, "reopening it");
        }
        List<String> allowed = List.of("barcode", "packing_status", "base", "measured", "stackable", "may_top",
                "max_top_load_kg", "destination", "note");
        Map<String, Object> merged = new LinkedHashMap<>(pallet);
        for (Map.Entry<String, Object> e : patch.entrySet()) {
            if (allowed.contains(e.getKey())) {
                merged.put(e.getKey(), e.getValue());
            }
        }
        pallet.putAll(normalizePallet(merged));
        return "Pallet " + pallet.get("label") + " updated.";
    }

    public static String aPalletStatus(Map<String, Object> project, Map<String, Object> a) {
        Object status = a.get("status");
        if (!oneOf(PACKING, status)) {
            throw new WarehouseError("The packing status is Packed or In Packing.");
        }
        long done = 0;
        List<String> skipped = new ArrayList<>();
        for (Object label : each(a.get("labels"))) {
            Map<String, Object> pallet = find(project, label);
            if ("packed".equals(status) && !Py.truthy(pallet.get("contents"))) {
                skipped.add(pallet.get("label") + " (empty)");
            } else if ("in_packing".equals(status) && Py.truthy(pallet.get("loaded"))) {
                skipped.add(pallet.get("label") + " (loaded)");
            } else {
                done += status.equals(pallet.get("packing_status")) ? 0 : 1;
                pallet.put("packing_status", status);
            }
        }
        return done + " pallet" + (done != 1 ? "s" : "") + " marked " + PACKING_LABELS.get(status) + "."
                + (!skipped.isEmpty() ? " Left as they were: " + String.join(", ", skipped) + "." : "");
    }

    /**
     * Put boxes on a pallet. A box on a pallet is a packed box, so the packed quantity of
     * its line rises when it has to. No box is put on two pallets.
     */
    public static String aPalletAssign(Map<String, Object> project, Map<String, Object> a) {
        Map<String, Object> pallet = find(project, a.get("label"));
        mustBeFree(pallet, "adding boxes to it");
        Map<String, Object> line = line(project, a.get("line_id"));
        long n = count(a.get("count"));
        String id = (String) line.get("id");
        long free = quantity(line) - onPallets(project).getOrDefault(id, 0L);
        if (n > free) {
            throw new WarehouseError("Only " + free + " box" + (free != 1 ? "es" : "") + " of " + nameOf(line) + " "
                    + (free != 1 ? "are" : "is") + " not on a pallet yet. A box cannot be on two pallets.");
        }
        put(project, pallet, id, n);
        long on = onPallets(project).get(id);
        if (Values.gt(on, line.get("qty_packed"))) {
            line.put("qty_packed", on);
        }
        return n + " \u00d7 " + skuOrName(line) + " added to " + pallet.get("label") + ".";
    }

    public static String aPalletUnassign(Map<String, Object> project, Map<String, Object> a) {
        Map<String, Object> pallet = find(project, a.get("label"));
        mustBeFree(pallet, "taking boxes off it");
        Map<String, Object> line = line(project, a.get("line_id"));
        long n = count(a.get("count"));
        take(pallet, (String) line.get("id"), n, nameOf(line));
        return n + " \u00d7 " + skuOrName(line) + " taken off " + pallet.get("label") + ". They stay packed, on no pallet.";
    }

    public static String aPalletTransfer(Map<String, Object> project, Map<String, Object> a) {
        Map<String, Object> src = find(project, a.get("from"));
        Map<String, Object> dst = find(project, a.get("to"));
        if (src == dst) {
            throw new WarehouseError("Choose two different pallets.");
        }
        mustBeFree(src, "taking boxes off it");
        mustBeFree(dst, "adding boxes to it");
        Map<String, Object> line = line(project, a.get("line_id"));
        long n = count(a.get("count"));
        take(src, (String) line.get("id"), n, nameOf(line));
        put(project, dst, (String) line.get("id"), n);
        List<Object> origin = Py.list(dst.get("origin"));
        if (!origin.contains(src.get("label"))) {
            origin.add(src.get("label"));
        }
        return n + " \u00d7 " + skuOrName(line) + " moved from " + src.get("label") + " to " + dst.get("label") + ".";
    }

    public static String aPalletDelete(Map<String, Object> project, Map<String, Object> a) {
        Map<String, Object> pallet = find(project, a.get("label"));
        mustBeFree(pallet, "removing it");
        List<Map<String, Object>> pallets = Py.maps(project.get("pallets"));
        for (Map<String, Object> p : pallets) {
            if (standsOn(p).equals(keyOf(pallet.get("label")))) {
                throw new WarehouseError("Another pallet is recorded as loaded on top of " + pallet.get("label") + ".");
            }
        }
        long n = 0;
        for (Map<String, Object> c : Py.maps(pallet.get("contents"))) {
            n += held(c);
        }
        List<Object> kept = new ArrayList<>();
        for (Map<String, Object> p : pallets) {
            if (p != pallet) {
                kept.add(p);
            }
        }
        project.put("pallets", kept);
        return "Pallet " + pallet.get("label") + " removed."
                + (n != 0 ? " Its " + n + " box" + (n != 1 ? "es stay" : " stays") + " packed, on no pallet." : "");
    }

    public static String aPalletException(Map<String, Object> project, Map<String, Object> a) {
        Map<String, Object> pallet = find(project, a.get("label"));
        if (Py.truthy(a.get("clear"))) {
            pallet.put("exception", null);
            return "The exception on " + pallet.get("label") + " was cleared.";
        }
        String reason = isKey(EXCEPTIONS, a.get("reason")) ? (String) a.get("reason") : "other";
        pallet.put("exception", Py.dict("reason", reason, "note", Labels.first(text(a.get("note")), 500), "at", now()));
        return "Pallet " + pallet.get("label") + " is marked as an exception: " + EXCEPTIONS.get(reason).toLowerCase(Locale.ROOT) + ".";
    }

    /** Someone confirms that a loaded pallet was taken off the trailer again. */
    public static String aPalletUnload(Map<String, Object> project, Map<String, Object> a) {
        Map<String, Object> pallet = find(project, a.get("label"));
        if (!Py.truthy(pallet.get("loaded"))) {
            throw new WarehouseError("Pallet " + pallet.get("label") + " is not recorded as loaded.");
        }
        for (Map<String, Object> p : Py.maps(project.get("pallets"))) {
            if (Py.truthy(p.get("loaded")) && keyOf(need(Py.map(p.get("loaded")), "on")).equals(keyOf(pallet.get("label")))) {
                throw new WarehouseError(p.get("label") + " is recorded as standing on " + pallet.get("label")
                        + ". Record its unloading first.");
            }
        }
        pallet.put("loaded", null);
        event(project, "unloaded", pallet.get("label") + " was confirmed as unloaded from the trailer.",
                Py.dict("label", pallet.get("label")));
        return "Pallet " + pallet.get("label") + " is recorded as unloaded and available again.";
    }

    /** The user confirms the pallet was physically rebuilt as proposed, or discards the proposal. */
    public static String aArrangement(Map<String, Object> project, Map<String, Object> a) {
        Map<String, Object> pallet = find(project, a.get("label"));
        Object prop = pallet.get("proposal");
        if (!Py.truthy(prop)) {
            throw new WarehouseError("There is no proposed arrangement for " + pallet.get("label") + ".");
        }
        if ("reject".equals(a.get("decision"))) {
            pallet.put("proposal", null);
            return "The proposed arrangement of " + pallet.get("label") + " was discarded. Nothing was changed.";
        }
        if (!contentsKey(project, pallet).equals(Py.map(prop).get("key"))) {
            throw new WarehouseError("The contents of " + pallet.get("label") + " changed after the arrangement was proposed. "
                    + "Optimize the pallet again.");
        }
        mustBeFree(pallet, "rearranging it");
        Map<String, Object> arrangement = new LinkedHashMap<>(Py.map(prop));
        arrangement.put("at", now());
        pallet.put("arrangement", arrangement);
        pallet.put("proposal", null);
        pallet.put("measured", null);           // measurements taken before the rebuild no longer describe it
        return "Pallet " + pallet.get("label") + " is recorded as rebuilt in the proposed arrangement.";
    }

    /** The stack was taken apart: the pallet named (upper or lower) stands by itself again. */
    public static String aPalletUnstack(Map<String, Object> project, Map<String, Object> a) {
        Map<String, Object> pallet = find(project, a.get("label"));
        Map<String, Object> upper = null;
        if (Py.truthy(pallet.get("stacked_on"))) {
            upper = pallet;
        } else {
            for (Map<String, Object> p : Py.maps(project.get("pallets"))) {
                if (Py.truthy(p.get("stacked_on")) && keyOf(p.get("stacked_on")).equals(keyOf(pallet.get("label")))) {
                    upper = p;
                    break;
                }
            }
        }
        if (upper == null) {
            throw new WarehouseError(pallet.get("label") + " is not part of a stack.");
        }
        if (Py.truthy(upper.get("loaded"))) {
            throw new WarehouseError(upper.get("label") + " is recorded as loaded. Record its unloading first.");
        }
        Object lower = upper.get("stacked_on");
        upper.put("stacked_on", null);
        event(project, "unstacked", upper.get("label") + " was taken off " + Values.str(lower) + ".",
                Py.dict("labels", Py.listOf(upper.get("label"), lower)));
        return upper.get("label") + " no longer stands on " + Values.str(lower) + ".";
    }

    public static String aSimulate(Map<String, Object> project, Map<String, Object> a) {
        return aSimulate(project, a, null);
    }

    /**
     * Simulated picking, for trying the planner out: boxes that are on no pallet are picked in a
     * random order (fixed by {@code seed}) onto new pallets marked as simulated. Recorded pallets and
     * their contents are never touched, and {@link #aSimulateClear} takes all of it back.
     *
     * <p>{@code fits} says whether boxes can be built on one pallet of the project's type. With
     * it a box joins a pallet only when the pallet can still be built, and a box that fits on no
     * pallet by itself stays off pallets, as loose freight. Without it pallets are filled by
     * volume alone.
     */
    public static String aSimulate(Map<String, Object> project, Map<String, Object> a, Fits fits) {
        Number seed;
        try {
            Object given = a.get("seed");
            seed = Values.toInt(given == null || "".equals(given) ? (Object) 1L : given);
        } catch (Values.Refused e) {
            throw new WarehouseError("The random seed must be a whole number.");
        }
        PyRandom rng = new PyRandom(big(seed).longValueExact());
        Map<String, Long> on = onPallets(project);
        Map<String, Object> s = Py.map(project.get("pallet_settings"));
        double room = Py.f(s.get("length_cm")) * Py.f(s.get("width_cm"))
                * (Py.f(s.get("max_height_cm")) - Py.f(s.get("deck_height_cm"))) / 1e6;
        double share;
        try {
            share = Values.toFloat(Py.truthy(a.get("fill")) ? a.get("fill") : (Object) 0.6);
        } catch (Values.Refused e) {
            throw new IllegalArgumentException("The fill share is not a number: " + Values.repr(a.get("fill")) + ".");
        }
        double fill = larger(0.2, smaller(0.9, share)) * room;
        Map<String, List<String>> pool = new LinkedHashMap<>();
        Map<String, Map<String, Object>> byId = linesById(project);
        for (Map<String, Object> line : Py.maps(project.get("lines"))) {
            String id = (String) line.get("id");
            long free = quantity(line) - on.getOrDefault(id, 0L);
            if (free > 0 && Planner.plannable(line)) {
                String group = Py.truthy(s.get("allow_mixed_destinations")) ? "" : (String) line.get("destination");
                List<String> ids = pool.computeIfAbsent(group, k -> new ArrayList<>());
                for (long k = 0; k < free; k++) {
                    ids.add(id);
                }
            }
        }
        if (pool.isEmpty()) {
            throw new WarehouseError("Every box is on a pallet already: there is nothing to simulate.");
        }
        Map<String, Boolean> alone = new LinkedHashMap<>();
        long made = 0;
        long boxes = 0;
        Map<String, Long> loose = new LinkedHashMap<>();
        List<String> groups = new ArrayList<>(pool.keySet());
        groups.sort(Json::compareCodePoints);
        for (String group : groups) {
            List<String> ids = pool.get(group);
            rng.shuffle(ids);
            Map<String, Object> current = null;
            double volume = 0.0;
            Map<String, Object> raised = new LinkedHashMap<>();
            Map<String, Long> held = new LinkedHashMap<>();
            for (String lineId : ids) {
                Map<String, Object> line = byId.get(lineId);
                if (fits != null) {
                    if (!alone.containsKey(lineId)) {
                        Map<String, Long> single = new LinkedHashMap<>();
                        single.put(lineId, 1L);
                        alone.put(lineId, fits.fits(single));
                    }
                    if (!alone.get(lineId)) {
                        loose.merge(lineId, 1L, Long::sum);
                        continue;
                    }
                }
                double v = Py.f(line.get("length_cm")) * Py.f(line.get("width_cm")) * Py.f(line.get("height_cm")) / 1e6;
                Map<String, Long> joined = new LinkedHashMap<>(held);
                joined.put(lineId, held.getOrDefault(lineId, 0L) + 1);
                if (current == null || volume + v > fill || (fits != null && !fits.fits(joined))) {
                    current = newPallet(project, null, Py.dict("prefix", "SIM", "source", "simulated", "simulated", true,
                            "packing_status", "packed",
                            "note", "Simulated picking, random seed " + seed + ". Not a real pallet."));
                    raised = new LinkedHashMap<>();
                    current.put("sim_raised", raised);
                    volume = 0.0;
                    made += 1;
                    joined = new LinkedHashMap<>();
                    joined.put(lineId, 1L);
                }
                held = joined;
                put(project, current, lineId, 1);
                volume += v;
                boxes += 1;
                if (Values.gt(onPallets(project).get(lineId), line.get("qty_packed"))) {
                    line.put("qty_packed", Values.add(line.get("qty_packed"), 1L));
                    raised.put(lineId, Py.i(raised.get(lineId), 0L) + 1);
                }
            }
        }
        String text = "Simulated picking (seed " + seed + "): " + boxes + " boxes on " + made + " simulated pallets.";
        if (!loose.isEmpty()) {
            long n = 0;
            for (long k : loose.values()) {
                n += k;
            }
            text += " " + n + " box" + (n != 1 ? "es" : "") + " of " + loose.size() + " SKU" + (loose.size() != 1 ? "s" : "")
                    + " fit on no pallet of this type and were left off pallets, as loose freight.";
        }
        return text;
    }

    public static String aSimulateClear(Map<String, Object> project, Map<String, Object> a) {
        List<Map<String, Object>> gone = new ArrayList<>();
        List<Object> kept = new ArrayList<>();
        for (Map<String, Object> p : Py.maps(project.get("pallets"))) {
            if (Py.truthy(p.get("simulated"))) {
                gone.add(p);
            } else {
                kept.add(p);
            }
        }
        for (Map<String, Object> p : gone) {
            if (Py.truthy(p.get("loaded"))) {
                throw new WarehouseError("A simulated pallet is recorded as loaded. Record its unloading first.");
            }
        }
        Map<String, Map<String, Object>> byId = linesById(project);
        for (Map<String, Object> p : gone) {
            if (!Py.truthy(p.get("sim_raised"))) {
                continue;
            }
            for (Map.Entry<String, Object> e : Py.map(p.get("sim_raised")).entrySet()) {
                Map<String, Object> line = byId.get(e.getKey());
                if (line != null) {
                    Number left = Values.sub(line.get("qty_packed"), Values.toInt(e.getValue()));
                    line.put("qty_packed", Values.gt(left, 0L) ? left : (Object) 0L);
                }
            }
        }
        project.put("pallets", kept);
        Map<String, Long> on = onPallets(project);
        for (Map<String, Object> line : Py.maps(project.get("lines"))) {
            long n = on.getOrDefault((String) line.get("id"), 0L);
            if (Values.gt(n, line.get("qty_packed"))) {
                line.put("qty_packed", n);
            }
        }
        return gone.size() + " simulated pallet" + (gone.size() != 1 ? "s" : "") + " removed.";
    }

    public static String aSettings(Map<String, Object> project, Map<String, Object> a) {
        Map<String, Object> merged = new LinkedHashMap<>(Py.map(project.get("pallet_settings")));
        merged.putAll(mapOrEmpty(a.get("patch")));
        project.put("pallet_settings", normalizeSettings(merged));
        return "Pallet settings updated.";
    }

    public static String aLoadMode(Map<String, Object> project, Map<String, Object> a) {
        Map<String, Object> load = Py.map(project.get("load"));
        if ("by_truck".equals(a.get("mode")) || "by_packed".equals(a.get("mode"))) {
            load.put("mode", a.get("mode"));
        }
        if (a.containsKey("reserve")) {
            load.put("reserve", Py.truthy(a.get("reserve")));
        }
        return "Planning mode updated.";
    }

    /** The changes this class knows, by the {@code type} of the request. */
    public static final Map<String, Action> ACTIONS = actions();

    private static Map<String, Action> actions() {
        Map<String, Action> m = new LinkedHashMap<>();
        m.put("set_packed", Warehouse::aSetPacked);
        m.put("order_status", Warehouse::aOrderStatus);
        m.put("pallet_create", Warehouse::aPalletCreate);
        m.put("pallet_update", Warehouse::aPalletUpdate);
        m.put("pallet_status", Warehouse::aPalletStatus);
        m.put("pallet_assign", Warehouse::aPalletAssign);
        m.put("pallet_unassign", Warehouse::aPalletUnassign);
        m.put("pallet_transfer", Warehouse::aPalletTransfer);
        m.put("pallet_unstack", Warehouse::aPalletUnstack);
        m.put("pallet_delete", Warehouse::aPalletDelete);
        m.put("pallet_exception", Warehouse::aPalletException);
        m.put("pallet_unload", Warehouse::aPalletUnload);
        m.put("arrangement", Warehouse::aArrangement);
        m.put("simulate", Warehouse::aSimulate);
        m.put("simulate_clear", Warehouse::aSimulateClear);
        m.put("settings", Warehouse::aSettings);
        m.put("load_mode", Warehouse::aLoadMode);
        return Collections.unmodifiableMap(m);
    }

    /** The project as an action sees it: a private, normalized copy of what the interface sent. */
    public static Map<String, Object> prepare(Map<String, Object> raw) {
        Map<String, Object> project = Py.copyMap(mapOrEmpty(raw));
        List<Object> lines = new ArrayList<>();
        for (Object line : each(project.get("lines"))) {
            if (line instanceof Map<?, ?>) {
                lines.add(Planner.normalizeLine(Py.map(line)));
            }
        }
        project.put("lines", lines);
        List<Object> trucks = new ArrayList<>();
        for (Object t : each(project.get("trucks"))) {
            if (t instanceof Map<?, ?>) {
                trucks.add(Planner.normalizeTruck(Py.map(t)));
            }
        }
        project.put("trucks", trucks);
        project.put("settings", Planner.normalizeSettings(
                isMap(project.get("settings")) ? Py.map(project.get("settings")) : new LinkedHashMap<>()));
        normalize(project);
        return project;
    }

    public static Result apply(Map<String, Object> raw, Map<String, Object> action) {
        return apply(raw, action, null);
    }

    /**
     * Carry out one action on a copy of the project. Returns the changed project and a
     * sentence for the user. Throws {@link WarehouseError} (and changes nothing) when it cannot.
     * {@code extra} holds the actions of other parts of the application, by type; they come
     * before the ones of {@link #ACTIONS} with the same type.
     */
    public static Result apply(Map<String, Object> raw, Map<String, Object> action, Map<String, Action> extra) {
        Object type = mapOrEmpty(action).get("type");
        String name = Values.str(type);
        Action handler = extra != null && extra.containsKey(name) ? extra.get(name) : ACTIONS.get(name);
        if (handler == null) {
            throw new WarehouseError("That action is not known.");
        }
        Map<String, Object> project = prepare(raw);
        long before = boxCount(project);
        String message = handler.run(project, action);
        List<String> problems = account(project);
        if (!problems.isEmpty()) {         // an action that breaks the bookkeeping is a fault here: refuse it
            throw new WarehouseError("That change was not made because it would break the freight count: " + problems.get(0));
        }
        if (boxCount(project) != before) {
            throw new WarehouseError("That change was not made because it would change the number of boxes.");
        }
        return new Result(project, message);
    }

    private static long boxCount(Map<String, Object> project) {
        long n = 0;
        for (Map<String, Object> line : Py.maps(project.get("lines"))) {
            n += quantity(line);
        }
        return n;
    }

    // ------------------------------------------------------------------------------- imports
    private static List<String> matchKey(Map<String, Object> line) {
        return List.of(Labels.casefold((String) line.get("order_number")), Labels.casefold(text(line.get("order_line"))),
                Labels.casefold((String) line.get("sku")), Labels.casefold((String) line.get("destination")));
    }

    /**
     * Bring an imported file into the project.
     *
     * <p>{@code replace}: the file is the whole manifest. Freight, pallets, consolidations and the
     * pallet loading plan are replaced (refused while a pallet is recorded as loaded).
     * {@code update}: the file is newer news about the same manifest. A row that matches a freight
     * record (same order, order line, SKU and destination) updates it and keeps its identity;
     * other rows are added. A pallet named in the file gets the file's boxes for the records
     * the file lists; boxes of other records stay on it. Loaded pallets are not changed.
     * Nothing is assigned twice: an update that would put more boxes on pallets than a
     * record has is refused as a whole.
     */
    public static Result mergeImport(Map<String, Object> raw, List<Map<String, Object>> lines, List<Map<String, Object>> pallets,
            String mode) {
        Map<String, Object> project = prepare(raw);
        List<Map<String, Object>> newLines = new ArrayList<>();
        for (Map<String, Object> line : lines) {
            newLines.add(Planner.normalizeLine(line));
        }
        if (!"update".equals(mode) || !Py.truthy(project.get("lines"))) {
            for (Map<String, Object> p : Py.maps(project.get("pallets"))) {
                if (Py.truthy(p.get("loaded"))) {
                    throw new WarehouseError("Pallets of this project are recorded as loaded. Import the file as an update, or "
                            + "record the unloading first.");
                }
            }
            project.put("lines", new ArrayList<Object>(newLines));
            project.put("pallets", new ArrayList<Object>());
            project.put("consolidations", new ArrayList<Object>());
            Map<String, Object> was = Py.map(project.get("load"));
            Map<String, Object> load = Py.copyMap(LOAD_DEFAULTS);
            load.put("mode", was.get("mode"));
            load.put("reserve", was.get("reserve"));
            project.put("load", load);
            for (Map<String, Object> p : pallets) {
                newPallet(project, need(p, "label"), Py.dict(
                        "barcode", Py.truthy(p.get("barcode")) ? p.get("barcode") : "", "source", "imported",
                        "packing_status", Py.truthy(p.get("packing_status")) ? p.get("packing_status") : "in_packing",
                        "contents", Py.truthy(p.get("contents")) ? p.get("contents") : new ArrayList<Object>()));
            }
            normalize(project);
            int made = Py.list(project.get("pallets")).size();
            return new Result(project, newLines.size() + " freight record" + (newLines.size() != 1 ? "s" : "") + " and "
                    + made + " pallet" + (made != 1 ? "s" : "") + " imported.");
        }
        Map<List<String>, List<Map<String, Object>>> existing = new LinkedHashMap<>();
        for (Map<String, Object> line : Py.maps(project.get("lines"))) {
            existing.computeIfAbsent(matchKey(line), k -> new ArrayList<>()).add(line);
        }
        Map<String, String> ids = new LinkedHashMap<>();        // id in the file -> id in the project
        long updated = 0;
        long added = 0;
        Set<String> touched = new HashSet<>();
        for (Map<String, Object> line : newLines) {
            String fileId = (String) line.get("id");
            List<Map<String, Object>> pool = existing.get(matchKey(line));
            if (pool != null && !pool.isEmpty()) {
                Map<String, Object> old = pool.remove(0);
                ids.put(fileId, (String) old.get("id"));
                for (Map.Entry<String, Object> e : line.entrySet()) {
                    if (!e.getKey().equals("id")) {
                        old.put(e.getKey(), e.getValue());
                    }
                }
                updated += 1;
            } else {
                ids.put(fileId, fileId);
                Py.list(project.get("lines")).add(line);
                added += 1;
            }
            touched.add(ids.get(fileId));
        }
        List<String> skipped = new ArrayList<>();
        long made = 0;
        for (Map<String, Object> p : pallets) {
            Map<String, Long> contents = new LinkedHashMap<>();
            for (Object item : each(p.get("contents"))) {
                Map<String, Object> c = Py.map(item);
                Object fileId = need(c, "line_id");
                isKey(ids, fileId);
                String k = fileId instanceof String s ? ids.get(s) : null;
                if (Py.truthy(k)) {
                    contents.merge(k, wholeOrFail(need(c, "count")), Long::sum);
                }
            }
            Map<String, Object> pallet;
            Object label = need(p, "label");
            try {
                pallet = find(project, label);
            } catch (WarehouseError e) {
                pallet = newPallet(project, label, Py.dict(
                        "barcode", Py.truthy(p.get("barcode")) ? p.get("barcode") : "", "source", "imported"));
                made += 1;
            }
            if (Py.truthy(pallet.get("loaded"))) {
                skipped.add((String) pallet.get("label"));
                continue;
            }
            List<Object> kept = new ArrayList<>();
            for (Map<String, Object> c : Py.maps(pallet.get("contents"))) {
                if (!touched.contains(c.get("line_id"))) {
                    kept.add(c);
                }
            }
            for (Map.Entry<String, Long> e : contents.entrySet()) {
                if (e.getValue() > 0) {
                    kept.add(Py.dict("line_id", e.getKey(), "count", e.getValue()));
                }
            }
            pallet.put("contents", kept);
            if (!kept.isEmpty()) {
                pallet.put("state", "active");
            }
            pallet.put("packing_status", oneOf(PACKING, p.get("packing_status")) && !kept.isEmpty()
                    ? p.get("packing_status") : "in_packing");
        }
        Map<String, Long> on = onPallets(project);
        Map<String, Map<String, Object>> byId = linesById(project);
        for (Map.Entry<String, Long> e : on.entrySet()) {
            Map<String, Object> line = byId.get(e.getKey());
            if (line == null) {
                throw new IllegalStateException("A pallet holds freight that is not in the freight list.");
            }
            if (e.getValue() > quantity(line)) {
                throw new WarehouseError(
                        "Duplicate freight assignment: after this update " + e.getValue() + " boxes of "
                                + Values.str(Py.truthy(line.get("sku")) ? line.get("sku") : e.getKey())
                                + (Py.truthy(line.get("order_number")) ? " (order " + line.get("order_number") + ")" : "")
                                + " would be on pallets, but only " + quantity(line) + " exist. A pallet that is not in the file still "
                                + "holds some of them. Nothing was imported: correct the file or the pallets first.");
            }
        }
        for (Map<String, Object> line : Py.maps(project.get("lines"))) {
            line.put("qty_packed", Math.max(on.getOrDefault((String) line.get("id"), 0L), Math.min(quantity(line), packedOf(line))));
        }
        normalize(project);
        List<String> problems = account(project);
        if (!problems.isEmpty()) {
            throw new WarehouseError("Nothing was imported because the freight count would not add up: " + problems.get(0));
        }
        String note = !skipped.isEmpty() ? " Loaded pallets were left as they are: " + String.join(", ", skipped) + "." : "";
        return new Result(project, "Update imported: " + updated + " freight record" + (updated != 1 ? "s" : "") + " updated, "
                + added + " added, " + made + " new pallet" + (made != 1 ? "s" : "") + "." + note);
    }

    /** A count in an imported file; a file whose counts are not numbers cannot be worked with. */
    private static long wholeOrFail(Object v) {
        try {
            return whole(v);
        } catch (Values.Refused e) {
            throw new IllegalArgumentException("A whole number was expected, not " + Values.repr(v) + ".");
        }
    }
}
