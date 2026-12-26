package com.warehousecube.core;

import com.warehousecube.engine.Instructions;
import com.warehousecube.engine.ItemType;
import com.warehousecube.engine.Models;
import com.warehousecube.engine.Obstacle;
import com.warehousecube.engine.Optimization;
import com.warehousecube.engine.Optimizer;
import com.warehousecube.engine.PackOptions;
import com.warehousecube.engine.PackResult;
import com.warehousecube.engine.Placement;
import com.warehousecube.engine.Truck;
import com.warehousecube.engine.Unplaced;
import com.warehousecube.engine.Verify;
import com.warehousecube.util.Json;
import com.warehousecube.util.Py;
import com.warehousecube.util.PyRandom;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.UUID;

/**
 * Planning: from the application's trucks and freight lines to checked loading plans.
 *
 * <p>All packing is done by the WarehouseCube engine in {@code com.warehousecube.engine}. This
 * class only
 *
 * <ul>
 * <li>converts the application's data to the engine's,</li>
 * <li>decides how much searching each optimization mode does, and</li>
 * <li>turns every result back into plain data <b>by re-checking its coordinates</b>: a plan is
 *     rebuilt from its numbers and run through the engine's independent checker
 *     ({@code Optimizer.assess} / {@code Verify.evaluate}) and through this application's own
 *     second checker ({@link Checks}) before it is called valid.</li>
 * </ul>
 */
public final class Planner {
    private Planner() {
    }

    /** The request cannot be planned; the message is for the user. */
    public static class PlanError extends IllegalArgumentException {
        private static final long serialVersionUID = 1L;

        public PlanError(String message) {
            super(message);
        }
    }

    /**
     * Something that is not a record stands where a record is read. This is a fault in what was
     * handed in that no reader of stored documents makes up for: it is never taken for a value
     * that is merely unusable.
     */
    public static class NotARecord extends ClassCastException {
        private static final long serialVersionUID = 1L;

        public NotARecord(String message) {
            super(message);
        }
    }

    /** Called during a search with {@code {"stage", "fraction", "plan"}}. */
    @FunctionalInterface
    public interface Progress {
        void accept(Map<String, Object> event);
    }

    // ------------------------------------------------------------------ building constant tables
    private static Map<String, Object> row(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int k = 0; k < kv.length; k += 2) {
            m.put((String) kv[k], kv[k + 1]);
        }
        return Collections.unmodifiableMap(m);
    }

    private static List<String> keysOf(List<Map<String, Object>> rows) {
        List<String> out = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            out.add((String) r.get("key"));
        }
        return Collections.unmodifiableList(out);
    }

    public static final double INF = Double.POSITIVE_INFINITY;
    public static final List<String> FREIGHT_TYPE_KEYS = keysOf(Presets.FREIGHT_TYPES);
    public static final List<String> ROTATION_KEYS = List.of("any", "upright", "fixed");
    public static final List<String> AXES = List.of("length", "width", "height");
    public static final List<Map<String, Object>> STRUCTURE_KINDS = List.of(
            row("key", "wheel_well", "label", "Wheel well"),
            row("key", "refrigeration_unit", "label", "Refrigeration unit"),
            row("key", "beam", "label", "Beam"),
            row("key", "shelf", "label", "Shelf"),
            row("key", "raised_floor", "label", "Raised floor"),
            row("key", "obstruction", "label", "Other obstruction"),
            row("key", "keep_clear", "label", "Area to keep clear"));

    // ---------------------------------------------------------------------------- settings
    public static final List<Map<String, Object>> SEARCH_MODES = List.of(
            row("key", "quick", "label", "Quick", "time_limit_s", 2L,
                    "description",
                    "A valid loading plan in a few seconds. Tries the most promising loading strategies only."),
            row("key", "balanced", "label", "Balanced", "time_limit_s", 10L,
                    "description",
                    "Tries every loading strategy of the chosen objective and keeps the best valid plan."),
            row("key", "max_cube", "label", "Maximum Cube", "time_limit_s", 60L,
                    "description",
                    "Uses a larger time budget: every strategy, then the strategies of the other objectives and "
                            + "repeated runs with the freight in different orders. Keeps the highest valid cube "
                            + "utilization."));
    public static final List<String> SEARCH_MODE_KEYS = keysOf(SEARCH_MODES);
    public static final List<Map<String, Object>> OBJECTIVES = objectives();

    private static List<Map<String, Object>> objectives() {
        List<Map<String, Object>> sorted = new ArrayList<>(Presets.MODES);
        // the volume objective first, the others in their order
        sorted.sort((a, b) -> Boolean.compare(!"max_volume".equals(a.get("key")), !"max_volume".equals(b.get("key"))));
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> m : sorted) {
            out.add(row("key", m.get("key"),
                    "label", "max_volume".equals(m.get("key")) ? "Maximum cube (volume)" : m.get("label"),
                    "description", m.get("description")));
        }
        return Collections.unmodifiableList(out);
    }

    public static final Map<String, Object> DEFAULT_SETTINGS = row(
            "mode", "balanced", "time_limit_s", null, "objective", "max_volume",
            "min_support", 0.75, "require_centered_support", true, "enforce_access", true, "reach_limit_cm", 60.0,
            "weight_guard_ratio", 1.5, "keep_orders_together", false, "enforce_stop_order", false,
            "stack_rules", List.of(),
            "planning", "single", "auto_allocate", false, "auto_truck_id", null, "max_trucks", 20L);
    public static final long MAX_TIME_LIMIT_S = 1800;

    public static final Map<String, String> UNPLACED_REASONS = unplacedReasons();

    private static Map<String, String> unplacedReasons() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("space", "Insufficient space: could not be placed under the loading rules");
        m.put("floor_space",
                "Insufficient floor space: this freight must stand on the floor or cannot be stacked on");
        m.put("size", "Freight exceeds trailer dimensions: it does not fit in any allowed orientation");
        m.put("orientation",
                "Orientation restriction: it would only fit turned in a way its handling rules do not allow");
        m.put("door", "Does not pass through the door opening in any allowed orientation");
        m.put("payload", "Payload limit reached: it is heavier than the payload that is left");
        m.put("time", "Not reached before the planning time ran out (raise the time limit and run again)");
        m.put("group", "Left out so that its order is not split: the whole order does not fit on this truck");
        m.put("segregation", "Incompatible freight: may not travel with freight that is on the truck");
        m.put("zone", "Belongs in a loading zone that this truck does not have");
        m.put("equipment", "May not be loaded into this kind of equipment");
        m.put("set", "Would be part of an incomplete set");
        m.put("manual", "Not placed in the arrangement that was made by hand");
        m.put("missing_info",
                "Missing required information: it cannot be planned until its dimensions and quantity are valid");
        m.put("not_planned", "Not planned: the optimization was stopped before this freight was tried");
        m.put("no_truck", "No truck was left to load it on");
        return Collections.unmodifiableMap(m);
    }

    // ------------------------------------------------------------------ reading values
    private static boolean truthy(Object v) {
        return Py.truthy(v);
    }

    private static Object or(Object a, Object b) {
        return Py.truthy(a) ? a : b;
    }

    private static String str(Object v) {
        return Values.str(v);
    }

    /** The value under a key that must be there. */
    private static Object req(Map<String, Object> m, String key) {
        if (!m.containsKey(key)) {
            throw new NoSuchElementException(Values.repr(key));
        }
        return m.get(key);
    }

    /** A document that is expected to be a map: nothing at all counts as an empty one. */
    static Map<String, Object> rawMap(Object v) {
        if (!truthy(v)) {
            return null;
        }
        if (v instanceof Map<?, ?>) {
            return Py.map(v);
        }
        throw new NotARecord(Values.repr(v) + " is not a map");
    }

    /** The items of a value that is gone through one by one: a list, the keys of a map, the characters of text. */
    private static List<Object> each(Object v) {
        if (!truthy(v)) {
            return List.of();
        }
        if (v instanceof List<?>) {
            return Py.list(v);
        }
        if (v instanceof Map<?, ?> m) {
            return new ArrayList<>(m.keySet());
        }
        if (v instanceof CharSequence s) {
            List<Object> out = new ArrayList<>();
            s.toString().codePoints().forEach(c -> out.add(new String(Character.toChars(c))));
            return out;
        }
        throw new Values.Refused(Values.repr(v) + " is not a list");
    }

    private static Map<String, Object> merged(Map<String, Object> defaults, Map<String, Object> raw) {
        Map<String, Object> out = new LinkedHashMap<>(defaults);
        if (raw != null) {
            for (Map.Entry<String, Object> e : raw.entrySet()) {
                if (defaults.containsKey(e.getKey())) {
                    out.put(e.getKey(), e.getValue());
                }
            }
        }
        return out;
    }

    static Double num(Object value) {
        return (Double) num(value, null);
    }

    /**
     * A number from a value that may be a number or text. Nothing (null or empty text) gives
     * {@code otherwise} as it is; anything that is not a finite number is refused.
     */
    static Object num(Object value, Object otherwise) {
        if (value == null || (value instanceof CharSequence s && s.length() == 0)) {
            return otherwise;
        }
        if (value instanceof Boolean) {
            throw new PlanError("A number was expected.");
        }
        double v;
        try {
            v = Values.toFloat(value);
        } catch (Values.Refused e) {
            throw new PlanError("'" + str(value) + "' is not a number.");
        }
        if (v != v || v == INF || v == -INF) {
            throw new PlanError("A number was expected.");
        }
        return v;
    }

    private static Double numOrNull(Object value) {
        try {
            return num(value);
        } catch (PlanError e) {
            return null;
        }
    }

    public static Map<String, Object> normalizeSettings(Map<String, Object> raw) {
        Map<String, Object> s = merged(DEFAULT_SETTINGS, raw);
        if (!(s.get("mode") instanceof String) || !SEARCH_MODE_KEYS.contains(s.get("mode"))) {
            throw new PlanError("Unknown optimization mode '" + str(s.get("mode")) + "'.");
        }
        if (!(s.get("objective") instanceof String) || !Models.MODES.contains(s.get("objective"))) {
            throw new PlanError("Unknown objective '" + str(s.get("objective")) + "'.");
        }
        Double limit = num(s.get("time_limit_s"));
        if (limit != null && !(0.2 <= limit && limit <= MAX_TIME_LIMIT_S)) {
            throw new PlanError("The time limit must be between 0.2 and " + MAX_TIME_LIMIT_S + " seconds.");
        }
        s.put("time_limit_s", limit);
        Object support = num(s.get("min_support"), 0.75);
        s.put("min_support", support);
        double share = (Double) support;
        if (!(0.5 <= share && share <= 1.0)) {
            throw new PlanError("The supported share of the base must be between 50% and 100%.");
        }
        Double reach = num(s.get("reach_limit_cm"));
        s.put("reach_limit_cm", reach);
        if (reach != null && reach < 0) {
            throw new PlanError("The reach limit cannot be negative.");
        }
        Double guard = num(s.get("weight_guard_ratio"));
        s.put("weight_guard_ratio", guard);
        if (guard != null && guard <= 0) {
            throw new PlanError("The heavy-on-light ratio must be positive.");
        }
        for (String key : new String[] {"require_centered_support", "enforce_access", "keep_orders_together",
                "enforce_stop_order", "auto_allocate"}) {
            s.put(key, truthy(s.get(key)));
        }
        if (!"single".equals(s.get("planning")) && !"multi".equals(s.get("planning"))) {
            throw new PlanError("Planning is 'single' or 'multi'.");
        }
        Number trucks = Values.toInt(num(s.get("max_trucks"), 20L));
        s.put("max_trucks", Values.lt(trucks, 1L) ? 1L : Values.gt(trucks, 200L) ? 200L : (Object) trucks.longValue());
        List<Object> rules = new ArrayList<>();
        for (Object each : each(s.get("stack_rules"))) {
            Map<String, Object> r = Py.map(each);
            String lower = Values.strip(str(or(r.get("lower"), "")));
            String upper = Values.strip(str(or(r.get("upper"), "")));
            if (!lower.isEmpty() && !upper.isEmpty()) {
                rules.add(Py.dict("lower", lower, "upper", upper, "allowed", truthy(r.get("allowed"))));
            }
        }
        s.put("stack_rules", rules);
        return s;
    }

    public static double timeBudget(Map<String, Object> settings) {
        if (settings.get("time_limit_s") != null) {
            return Values.toFloat(settings.get("time_limit_s"));
        }
        for (Map<String, Object> m : SEARCH_MODES) {
            if (Values.eq(m.get("key"), settings.get("mode"))) {
                return Values.dbl(m.get("time_limit_s"));
            }
        }
        throw new NoSuchElementException("no search mode " + Values.repr(settings.get("mode")));
    }

    public static PackOptions packOptions(Map<String, Object> settings) {
        return packOptions(settings, null, null);
    }

    /** Engine options for these settings (the engine's own defaults for everything else). */
    public static PackOptions packOptions(Map<String, Object> settings, String mode, Double timeLimit) {
        Map<PackOptions.StackKey, Boolean> matrix = new LinkedHashMap<>();
        for (Object each : each(settings.get("stack_rules"))) {
            Map<String, Object> r = Py.map(each);
            matrix.put(new PackOptions.StackKey((String) r.get("lower"), (String) r.get("upper")),
                    truthy(r.get("allowed")));
        }
        return PackOptions.builder()
                .mode(truthy(mode) ? mode : (String) settings.get("objective"))
                .minSupport(Values.dbl(settings.get("min_support")))
                .requireCenteredSupport(truthy(settings.get("require_centered_support")))
                .enforceAccess(truthy(settings.get("enforce_access")))
                .reachLimit(Py.f(settings.get("reach_limit_cm")))
                .weightGuardRatio(Py.f(settings.get("weight_guard_ratio")))
                .enforceStopOrder(truthy(settings.get("enforce_stop_order")) ? Boolean.TRUE : null)
                .timeLimit(timeLimit != null ? timeLimit : timeBudget(settings))
                .maxAlternatives(5)
                .stackMatrix(matrix)
                .keepGroups(truthy(settings.get("keep_orders_together")))
                .build();
    }

    // ------------------------------------------------------------------------------- trucks
    public static final Map<String, Object> TRUCK_DEFAULTS = row(
            "id", "", "name", "", "preset", null, "verified", false,
            "length_cm", null, "width_cm", null, "height_cm", null, "max_payload_kg", null,
            "door_width_cm", null, "door_height_cm", null, "clearance_top_cm", 0.0, "clearance_rear_cm", 0.0,
            "front_support_cm", null, "rear_support_cm", null, "max_front_kg", null, "max_rear_kg", null,
            "axle_count", null, "floor_limit_kg_m2", null, "structures", List.of(), "note", "");
    static final List<String> TRUCK_NUMBERS = List.of("length_cm", "width_cm", "height_cm", "max_payload_kg",
            "door_width_cm", "door_height_cm", "clearance_top_cm", "clearance_rear_cm", "front_support_cm",
            "rear_support_cm", "max_front_kg", "max_rear_kg", "floor_limit_kg_m2");
    static final List<String> STRUCTURE_NUMBERS = List.of("x_cm", "y_cm", "z_cm", "length_cm", "width_cm",
            "height_cm");
    static final Map<String, String> TRUCK_LABELS = truckLabels();

    private static Map<String, String> truckLabels() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("length_cm", "Interior length");
        m.put("width_cm", "Interior width");
        m.put("height_cm", "Interior height");
        m.put("max_payload_kg", "Maximum payload");
        m.put("door_width_cm", "Door width");
        m.put("door_height_cm", "Door height");
        m.put("clearance_top_cm", "Top clearance");
        m.put("clearance_rear_cm", "Rear clearance");
        m.put("front_support_cm", "Front support position");
        m.put("rear_support_cm", "Rear axle position");
        m.put("max_front_kg", "Front support limit");
        m.put("max_rear_kg", "Rear axle limit");
        m.put("floor_limit_kg_m2", "Floor load limit");
        return Collections.unmodifiableMap(m);
    }

    /**
     * A truck with every field present and numbers as numbers. Unusable values stay as they
     * are ({@link #truckProblems} reports them) except text that is not a number, which becomes null.
     */
    public static Map<String, Object> normalizeTruck(Map<String, Object> raw) {
        Map<String, Object> t = merged(TRUCK_DEFAULTS, raw);
        for (String key : TRUCK_NUMBERS) {
            t.put(key, numOrNull(t.get(key)));
        }
        for (String key : new String[] {"clearance_top_cm", "clearance_rear_cm"}) {
            t.put(key, or(t.get(key), 0.0));
        }
        t.put("id", str(or(t.get("id"), "")));
        t.put("name", str(or(t.get("name"), "")));
        t.put("note", str(or(t.get("note"), "")));
        t.put("verified", truthy(t.get("verified")));
        Object axles = t.get("axle_count");
        if (axles == null || (axles instanceof CharSequence cs && cs.length() == 0)) {
            t.put("axle_count", null);
        } else {
            try {
                t.put("axle_count", Values.toInt(axles));
            } catch (Values.Refused e) {
                t.put("axle_count", null);
            }
        }
        List<Object> structures = new ArrayList<>();
        for (Object each : each(t.get("structures"))) {
            Map<String, Object> s = Py.map(each);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("name", str(or(s.get("name"), "")));
            row.put("kind", or(s.get("kind"), "obstruction"));
            row.put("bears_load", truthy(s.get("bears_load")));
            row.put("is_floor", truthy(s.get("is_floor")));
            for (String key : STRUCTURE_NUMBERS) {
                boolean position = key.equals("x_cm") || key.equals("y_cm") || key.equals("z_cm");
                try {
                    row.put(key, num(s.get(key), position ? (Object) 0.0 : null));
                } catch (PlanError e) {
                    row.put(key, null);
                }
            }
            row.put("max_load_kg", numOrNull(s.get("max_load_kg")));
            structures.add(row);
        }
        t.put("structures", structures);
        return t;
    }

    /** Why this truck cannot be planned with. Empty when it can. */
    public static List<Map<String, Object>> truckProblems(Map<String, Object> t) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (String key : new String[] {"length_cm", "width_cm", "height_cm"}) {
            if (t.get(key) == null) {
                out.add(Py.dict("field", key, "message", TRUCK_LABELS.get(key) + " is missing."));
            } else if (Values.le(t.get(key), 0L)) {
                out.add(Py.dict("field", key, "message", TRUCK_LABELS.get(key) + " must be greater than 0."));
            }
        }
        if (!out.isEmpty()) {
            return out;
        }
        for (String key : new String[] {"max_payload_kg", "door_width_cm", "door_height_cm", "max_front_kg",
                "max_rear_kg", "floor_limit_kg_m2"}) {
            if (t.get(key) != null && Values.le(t.get(key), 0L)) {
                out.add(Py.dict("field", key, "message", TRUCK_LABELS.get(key)
                        + " must be greater than 0 (leave it empty if it is not known)."));
            }
        }
        if (truthy(t.get("door_width_cm"))
                && Values.dbl(t.get("door_width_cm")) > Values.dbl(t.get("width_cm")) + 1e-6) {
            out.add(Py.dict("field", "door_width_cm", "message",
                    "The door cannot be wider than the inside of the truck."));
        }
        if (truthy(t.get("door_height_cm"))
                && Values.dbl(t.get("door_height_cm")) > Values.dbl(t.get("height_cm")) + 1e-6) {
            out.add(Py.dict("field", "door_height_cm", "message",
                    "The door cannot be higher than the inside of the truck."));
        }
        if (Values.lt(t.get("clearance_top_cm"), 0L) || Values.ge(t.get("clearance_top_cm"), t.get("height_cm"))) {
            out.add(Py.dict("field", "clearance_top_cm", "message",
                    "Top clearance must be 0 or more and less than the interior height."));
        }
        if (Values.lt(t.get("clearance_rear_cm"), 0L) || Values.ge(t.get("clearance_rear_cm"), t.get("length_cm"))) {
            out.add(Py.dict("field", "clearance_rear_cm", "message",
                    "Rear clearance must be 0 or more and less than the interior length."));
        }
        Object xf = t.get("front_support_cm");
        Object xr = t.get("rear_support_cm");
        if ((xf == null) != (xr == null)) {
            out.add(Py.dict("field", xr == null ? "rear_support_cm" : "front_support_cm", "message",
                    "Give both support positions, or neither: the load on each end is estimated from the two."));
        } else if (xf != null && !(Values.le(0L, xf) && Values.lt(xf, xr))) {
            out.add(Py.dict("field", "rear_support_cm", "message",
                    "The rear axle position must be further from the front wall than the front support."));
        }
        if (!out.isEmpty()) {
            return out;
        }
        try {
            effectiveTruck(t);
        } catch (IllegalArgumentException e) {
            out.add(Py.dict("field", "structures", "message", e.getMessage()));
        }
        return out;
    }

    /**
     * The space the engine may fill: the inside of the truck less the clearances.
     *
     * <p>Rear clearance shortens the loadable length (freight is measured from the front wall,
     * so coordinates do not shift); top clearance lowers the loadable height. Throws
     * {@code IllegalArgumentException} when a built-in structure is not a box inside that space.
     */
    public static Truck effectiveTruck(Map<String, Object> t) {
        double length = Values.dbl(t.get("length_cm")) - Values.dbl(t.get("clearance_rear_cm"));
        double height = Values.dbl(t.get("height_cm")) - Values.dbl(t.get("clearance_top_cm"));
        List<Obstacle> obstacles = new ArrayList<>();
        for (Object each : each(t.get("structures"))) {
            Map<String, Object> s = Py.map(each);
            Object kind = s.get("kind");
            String label = truthy(s.get("name")) ? str(s.get("name")) : ((String) kind).replace("_", " ");
            for (String k : STRUCTURE_NUMBERS) {
                if (s.get(k) == null) {
                    throw new IllegalArgumentException(label + ": every measurement is needed.");
                }
            }
            obstacles.add(new Obstacle(label, Values.dbl(s.get("x_cm")), Values.dbl(s.get("y_cm")),
                    Values.dbl(s.get("z_cm")), Values.dbl(s.get("length_cm")), Values.dbl(s.get("width_cm")),
                    Values.dbl(s.get("height_cm")), str(kind), truthy(s.get("bears_load")),
                    s.get("max_load_kg") == null ? null : (Double) Values.dbl(s.get("max_load_kg")),
                    truthy(s.get("is_floor")), !"keep_clear".equals(kind)));
        }
        Truck truck = new Truck(length, Values.dbl(t.get("width_cm")), height,
                truthy(t.get("max_payload_kg")) ? Values.dbl(t.get("max_payload_kg")) : INF,
                str(or(t.get("preset"), "")),
                optional(t.get("door_width_cm")), optional(t.get("door_height_cm")),
                optional(t.get("floor_limit_kg_m2")),
                optional(t.get("front_support_cm")), optional(t.get("rear_support_cm")),
                optional(t.get("max_front_kg")), optional(t.get("max_rear_kg")),
                obstacles);
        Optimizer.checkObstacles(truck);
        return truck;
    }

    private static Double optional(Object v) {
        return v == null ? null : (Double) Values.dbl(v);
    }

    // -------------------------------------------------------------------------------- lines
    public static final Map<String, Object> LINE_DEFAULTS = row(
            "id", "", "sku", "", "name", "", "description", "",
            "length_cm", null, "width_cm", null, "height_cm", null, "weight_kg", null, "quantity", 1L,
            "freight_type", "carton", "rotation", "any", "allowed_up", null, "stackable", true, "max_stack", null,
            "max_load_kg", null, "max_stack_height_cm", null, "fragile", false, "floor_only", false, "priority", 0L,
            "destination", "", "delivery_stop", null, "order_number", "", "category", "", "handling", "",
            "source_row", null,
            // ---- packing progress (see Warehouse): not part of what a box-level plan depends on
            "order_line", "", "qty_packed", 0L);
    /** 30 m: longer than any road trailer; larger values are entry mistakes. */
    public static final double MAX_DIMENSION_CM = 3000.0;
    public static final double MAX_WEIGHT_KG = 100000.0;
    public static final long MAX_UNITS_PER_LINE = 100000;
    /** Per optimization. */
    public static final long MAX_UNITS = 50000;

    public static String newLineId() {
        return "f-" + hex10();
    }

    private static String hex10() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 10);
    }

    private static boolean holds(Object container, String a) {
        if (container instanceof List<?> l) {
            for (Object x : l) {
                if (a.equals(x)) {
                    return true;
                }
            }
            return false;
        }
        if (container instanceof Map<?, ?> m) {
            return m.containsKey(a);
        }
        if (container instanceof CharSequence s) {
            return s.toString().contains(a);
        }
        throw new Values.Refused(Values.repr(container) + " is not a list");
    }

    /**
     * A freight line with every field present. Values that cannot be read become null and
     * are reported by {@link #lineProblems}; nothing is replaced by a guess.
     */
    public static Map<String, Object> normalizeLine(Map<String, Object> raw) {
        Map<String, Object> line = merged(LINE_DEFAULTS, raw);
        for (String key : new String[] {"length_cm", "width_cm", "height_cm", "weight_kg", "max_load_kg",
                "max_stack_height_cm"}) {
            line.put(key, numOrNull(line.get(key)));
        }
        if (line.get("weight_kg") != null && (Double) line.get("weight_kg") == 0) {
            line.put("weight_kg", null);            // a weight of 0 is not a weight: it is not known
        }
        for (String key : new String[] {"quantity", "max_stack", "delivery_stop", "priority", "source_row"}) {
            Double f = numOrNull(line.get(key));
            line.put(key, f == null ? null : f == Math.rint(f) ? (Object) Values.whole(f) : f);
        }
        line.put("priority", or(line.get("priority"), 0L));
        Object quantity = line.get("quantity");
        Object q = Values.isWholeType(quantity) && Values.gt(quantity, 0L) ? quantity : (Object) 0L;
        Object packed;
        try {
            packed = num(line.get("qty_packed"), 0L);
        } catch (PlanError e) {
            packed = 0L;
        }
        Number done = Values.toInt(or(packed, 0L));
        Object least = Values.lt(done, q) ? done : q;
        line.put("qty_packed", Values.gt(least, 0L) ? least : (Object) 0L);
        for (String key : new String[] {"id", "sku", "name", "description", "destination", "order_number", "category",
                "handling", "order_line"}) {
            line.put(key, Values.strip(str(or(line.get(key), ""))));
        }
        if (((String) line.get("id")).isEmpty()) {
            line.put("id", newLineId());
        }
        for (String key : new String[] {"stackable", "fragile", "floor_only"}) {
            line.put(key, truthy(line.get(key)));
        }
        if (truthy(line.get("allowed_up"))) {
            List<Object> axes = new ArrayList<>();
            for (String a : AXES) {
                if (holds(line.get("allowed_up"), a)) {
                    axes.add(a);
                }
            }
            line.put("allowed_up", !axes.isEmpty() && axes.size() < 3 ? axes : null);
        } else {
            line.put("allowed_up", null);
        }
        return line;
    }

    /** Everything that is wrong ({@code error}: cannot be planned) or worth a look ({@code warning}). */
    public static List<Map<String, Object>> lineProblems(Map<String, Object> line) {
        List<Map<String, Object>> out = new ArrayList<>();
        Object id = line.get("id");
        String[][] sizes = {{"length_cm", "Length"}, {"width_cm", "Width"}, {"height_cm", "Height"}};
        for (String[] size : sizes) {
            Object v = line.get(size[0]);
            if (v == null) {
                out.add(problem(id, size[0], "error", size[1] + " is missing."));
            } else if (Values.le(v, 0L)) {
                out.add(problem(id, size[0], "error", size[1] + " must be greater than 0."));
            } else if (Values.gt(v, MAX_DIMENSION_CM)) {
                out.add(problem(id, size[0], "error", size[1] + " is more than " + Py.general(MAX_DIMENSION_CM / 100)
                        + " m. Check the unit of measure."));
            }
        }
        Object q = line.get("quantity");
        if (q == null) {
            out.add(problem(id, "quantity", "error", "Quantity is missing."));
        } else if (!Values.isWholeValue(q) || Values.lt(q, 0L)) {
            out.add(problem(id, "quantity", "error", "Quantity must be a whole number, 0 or more."));
        } else if (Values.gt(q, MAX_UNITS_PER_LINE)) {
            out.add(problem(id, "quantity", "error", "Quantity is more than " + Py.grouped(MAX_UNITS_PER_LINE) + "."));
        } else if (Values.eq(q, 0L)) {
            out.add(problem(id, "quantity", "warning", "Quantity is 0: nothing of this freight will be loaded."));
        }
        Object w = line.get("weight_kg");
        if (w == null) {
            out.add(problem(id, "weight_kg", "warning", "Weight is not known: this freight is planned by size only."));
        } else if (Values.lt(w, 0L)) {
            out.add(problem(id, "weight_kg", "error", "Weight cannot be negative."));
        } else if (Values.gt(w, MAX_WEIGHT_KG)) {
            out.add(problem(id, "weight_kg", "error",
                    "Weight per unit is more than 100 tonnes. Check the unit of measure."));
        }
        if (!(line.get("freight_type") instanceof String) || !FREIGHT_TYPE_KEYS.contains(line.get("freight_type"))) {
            out.add(problem(id, "freight_type", "error",
                    "'" + str(line.get("freight_type")) + "' is not a supported freight type."));
        }
        if (!(line.get("rotation") instanceof String) || !ROTATION_KEYS.contains(line.get("rotation"))) {
            out.add(problem(id, "rotation", "error",
                    "'" + str(line.get("rotation")) + "' is not a rotation rule (any, upright, fixed)."));
        }
        Object ms = line.get("max_stack");
        if (ms != null && (!Values.isWholeValue(ms) || Values.lt(ms, 1L))) {
            out.add(problem(id, "max_stack", "error", "Maximum stacking layers must be a whole number, 1 or more."));
        }
        if (line.get("max_load_kg") != null && Values.lt(line.get("max_load_kg"), 0L)) {
            out.add(problem(id, "max_load_kg", "error", "Maximum supported weight cannot be negative."));
        }
        Object h = line.get("max_stack_height_cm");
        if (h != null && truthy(line.get("height_cm"))
                && Values.dbl(h) < Values.dbl(line.get("height_cm")) - 1e-6 && !"any".equals(line.get("rotation"))) {
            out.add(problem(id, "max_stack_height_cm", "error",
                    "Maximum stacking height is lower than the freight itself."));
        }
        Object ds = line.get("delivery_stop");
        if (ds != null && (!Values.isWholeValue(ds) || Values.lt(ds, 1L))) {
            out.add(problem(id, "delivery_stop", "error", "Delivery stop must be a whole number, 1 or more."));
        }
        if (!Values.isWholeValue(line.get("priority"))) {
            out.add(problem(id, "priority", "error", "Priority must be a whole number."));
        }
        if (!truthy(line.get("stackable")) && Values.gt(or(line.get("max_stack"), 0L), 1L)) {
            out.add(problem(id, "max_stack", "warning", "Marked not stackable, so the stacking layers are ignored."));
        }
        if (!truthy(line.get("stackable")) && truthy(line.get("max_load_kg"))) {
            out.add(problem(id, "max_load_kg", "warning", "Marked not stackable, so the supported weight is ignored."));
        }
        return out;
    }

    private static Map<String, Object> problem(Object lineId, String field, String severity, String message) {
        return Py.dict("line_id", lineId, "field", field, "severity", severity, "message", message);
    }

    public static boolean plannable(Map<String, Object> line) {
        for (Map<String, Object> p : lineProblems(line)) {
            if ("error".equals(p.get("severity"))) {
                return false;
            }
        }
        return true;
    }

    /** Totals of a freight list. Volume and weight count only records that have them. */
    public static Map<String, Object> linesSummary(List<Map<String, Object>> lines) {
        long records = lines.size();
        Number units = 0L;
        long valid = 0;
        long invalid = 0;
        long attention = 0;
        long missingWeight = 0;
        double volume = 0.0;
        double weight = 0.0;
        Map<DuplicateKey, Long> seen = new HashMap<>();
        long duplicates = 0;
        for (Map<String, Object> line : lines) {
            List<Map<String, Object>> problems = lineProblems(line);
            boolean errors = false;
            for (Map<String, Object> p : problems) {
                if ("error".equals(p.get("severity"))) {
                    errors = true;
                    break;
                }
            }
            Object quantity = line.get("quantity");
            Object q = Values.isWholeType(quantity) && Values.gt(quantity, 0L) ? quantity : (Object) 0L;
            if (errors) {
                invalid += 1;
            } else {
                valid += 1;
                units = Values.add(units, q);
                volume += Values.dbl(line.get("length_cm")) * Values.dbl(line.get("width_cm"))
                        * Values.dbl(line.get("height_cm")) * Values.dbl(q) / 1e6;
                if (line.get("weight_kg") != null) {
                    weight += Values.dbl(line.get("weight_kg")) * Values.dbl(q);
                }
            }
            if (line.get("weight_kg") == null) {
                missingWeight += 1;
            }
            long times = seen.merge(duplicateKey(line), 1L, Long::sum);
            if (times == 2) {
                duplicates += 2;
            } else if (times > 2) {
                duplicates += 1;
            }
            if (!problems.isEmpty()) {
                attention += 1;
            }
        }
        return Py.dict("records", records, "units", units, "valid", valid, "invalid", invalid,
                "attention", attention, "volume_m3", Py.round(volume, 4), "known_weight_kg", Py.round(weight, 3),
                "missing_weight_records", missingWeight, "duplicate_records", duplicates);
    }

    /**
     * What makes two freight records the same record entered twice: article, order, destination
     * (all without regard to case) and delivery stop.
     */
    public record DuplicateKey(String sku, String orderNumber, String destination, Object deliveryStop) {
        @Override
        public boolean equals(Object o) {
            return o instanceof DuplicateKey k && sku.equals(k.sku) && orderNumber.equals(k.orderNumber)
                    && destination.equals(k.destination) && Values.eq(deliveryStop, k.deliveryStop);
        }

        @Override
        public int hashCode() {
            int stop = Values.isNumeric(deliveryStop) ? Double.hashCode(Values.dbl(deliveryStop) + 0.0)
                    : java.util.Objects.hashCode(deliveryStop);
            return java.util.Objects.hash(sku, orderNumber, destination, stop);
        }

        /** The four parts in order, as a list. */
        public List<Object> toList() {
            return Py.listOf(sku, orderNumber, destination, deliveryStop);
        }
    }

    public static DuplicateKey duplicateKey(Map<String, Object> line) {
        return new DuplicateKey(((String) line.get("sku")).toLowerCase(Locale.ROOT),
                ((String) line.get("order_number")).toLowerCase(Locale.ROOT),
                ((String) line.get("destination")).toLowerCase(Locale.ROOT), line.get("delivery_stop"));
    }

    private static Integer optionalInt(Object v) {
        return v == null ? null : (Integer) Values.clampInt(Values.toInt(v));
    }

    /** The engine's view of a freight line. */
    public static ItemType lineToItem(Map<String, Object> line, Map<String, Object> settings) {
        List<String> up = null;
        if (truthy(line.get("allowed_up"))) {
            up = new ArrayList<>();
            for (Object a : each(line.get("allowed_up"))) {
                up.add((String) a);
            }
            up = Collections.unmodifiableList(up);
        }
        return new ItemType(
                (String) or(line.get("sku"), line.get("id")),
                (String) or(or(line.get("name"), line.get("sku")), line.get("id")),
                Values.dbl(line.get("length_cm")), Values.dbl(line.get("width_cm")), Values.dbl(line.get("height_cm")),
                // A weight that is not known is given to the engine as 0: it then takes no part in
                // any weight rule. The plan says so (see buildPlan) and claims no weight compliance.
                Values.dbl(or(line.get("weight_kg"), 0.0)),
                Values.clampInt(Values.toInt(or(line.get("quantity"), 0L))),
                "any".equals(line.get("rotation")), truthy(line.get("stackable")),
                Values.clampInt(Values.toInt(or(line.get("priority"), 0L))),
                (String) line.get("rotation"), (String) line.get("freight_type"), truthy(line.get("fragile")),
                optionalInt(line.get("max_stack")), optional(line.get("max_load_kg")),
                optionalInt(line.get("delivery_stop")),
                (String) line.get("destination"), (String) line.get("category"),
                truthy(line.get("floor_only")) ? "floor" : "any",
                false,
                optional(line.get("max_stack_height_cm")),
                null,
                up,
                "any",
                truthy(settings.get("keep_orders_together")) && truthy(line.get("order_number"))
                        ? "Order " + str(line.get("order_number")) : "",
                "");
    }

    static final List<String> HASH_LINE_FIELDS = without(LINE_DEFAULTS, "description", "handling", "source_row",
            "name", "order_line", "qty_packed");
    static final List<String> HASH_TRUCK_FIELDS = without(TRUCK_DEFAULTS, "id", "name", "note", "verified");

    private static List<String> without(Map<String, Object> defaults, String... left) {
        List<String> out = new ArrayList<>(defaults.keySet());
        out.removeAll(List.of(left));
        return Collections.unmodifiableList(out);
    }

    /** Fingerprint of everything a plan depends on, to tell when it is out of date. */
    public static String inputHash(List<Map<String, Object>> trucks, List<Map<String, Object>> lines,
                                   Map<String, Object> settings) {
        List<Object> truckRows = new ArrayList<>();
        for (Map<String, Object> t : trucks) {
            Map<String, Object> rowOf = new LinkedHashMap<>();
            for (String k : HASH_TRUCK_FIELDS) {
                rowOf.put(k, req(t, k));
            }
            truckRows.add(rowOf);
        }
        List<Object> lineRows = new ArrayList<>();
        for (Map<String, Object> line : lines) {
            List<Object> rowOf = new ArrayList<>();
            for (String k : HASH_LINE_FIELDS) {
                rowOf.add(req(line, k));
            }
            lineRows.add(rowOf);
        }
        Map<String, Object> payload = Py.dict("trucks", truckRows, "lines", lineRows, "settings", settings);
        return sha1(Json.dumps(payload, Json.style().sortKeys()));
    }

    static String sha1(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-1").digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder b = new StringBuilder(40);
            for (byte x : digest) {
                b.append(Character.forDigit((x >> 4) & 0xf, 16)).append(Character.forDigit(x & 0xf, 16));
            }
            return b.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    // ----------------------------------------------------------------- from numbers to a plan
    /** One row of the validation panel: its key, its label and the codes of the findings it counts. */
    public record Check(String key, String label, List<String> codes) {
    }

    static final List<Check> CHECKS = List.of(
            new Check("boundaries", "Inside the trailer and through the door",
                    List.of("out_of_bounds", "door", "app_bounds")),
            new Check("collisions", "No overlapping freight", List.of("overlap", "app_overlap")),
            new Check("support", "Supported, nothing floating", List.of("floating", "off_centre", "sequence")),
            new Check("stacking", "Stacking restrictions",
                    List.of("on_non_stackable", "stack_limit", "stack_height", "mixed_stack", "stack_incompatible",
                            "on_turned", "floor_only", "upper_only", "app_floor_only")),
            new Check("orientation", "Allowed orientations", List.of("orientation", "app_orientation")),
            new Check("weight", "Payload and stacking weight",
                    List.of("overweight", "overload", "floor_overload", "weight_guard", "app_payload")),
            new Check("duplicates", "Every unit assigned once",
                    List.of("app_duplicate", "app_unknown_unit", "app_count")),
            new Check("obstacles", "Clear of built-in structures", List.of("obstacle", "on_obstacle", "app_obstacle")),
            new Check("access", "Loading sequence is accessible", List.of("blocked", "reach", "unload_blocked")),
            new Check("grouping", "Grouping and compatibility rules",
                    List.of("group_split", "incomplete_set", "segregation", "separation", "zone", "equipment")));

    private static int index(Object v) {
        if (!Values.isWholeType(v)) {
            throw new ClassCastException("a position in a list must be a whole number, not " + Values.repr(v));
        }
        return Values.clampInt(Values.toInt(v));
    }

    private static <T> T at(List<T> list, Object position) {
        int i = index(position);
        return list.get(i < 0 ? i + list.size() : i);
    }

    static List<Placement> placementsFromRows(List<Map<String, Object>> rows, List<ItemType> items) {
        List<Placement> out = new ArrayList<>(rows.size());
        int n = 0;
        for (Map<String, Object> r : rows) {
            n++;
            out.add(new Placement(n, at(items, r.get("line")), Values.clampInt(Values.toInt(r.get("unit"))),
                    Values.toFloat(r.get("x")), Values.toFloat(r.get("y")), Values.toFloat(r.get("z")),
                    Values.toFloat(r.get("l")), Values.toFloat(r.get("w")), Values.toFloat(r.get("h")),
                    index(r.get("line"))));
        }
        return out;
    }

    /** Say more than the engine's code where the freight list itself shows the cause. */
    public static String refineReason(String reason, Map<String, Object> line, Truck truck) {
        if ("size".equals(reason)) {
            double[] dims = {Values.dbl(line.get("length_cm")), Values.dbl(line.get("width_cm")),
                    Values.dbl(line.get("height_cm"))};
            double[] room = {truck.length, truck.width, truck.height};
            java.util.Arrays.sort(dims);
            java.util.Arrays.sort(room);
            boolean fits = true;
            for (int k = 0; k < 3; k++) {
                if (!(dims[k] <= room[k] + 1e-6)) {
                    fits = false;
                    break;
                }
            }
            if (fits && !"any".equals(line.get("rotation"))) {
                // (a sufficient test for the three sorted sizes: some turn of the box fits the body)
                return "orientation";
            }
        }
        if ("space".equals(reason) && (truthy(line.get("floor_only")) || !truthy(line.get("stackable")))) {
            return "floor_space";
        }
        return reason;
    }

    private static String modeLabel(Map<String, Object> settings) {
        for (Map<String, Object> m : SEARCH_MODES) {
            if (Values.eq(m.get("key"), settings.get("mode"))) {
                return (String) m.get("label");
            }
        }
        throw new NoSuchElementException("no search mode " + Values.repr(settings.get("mode")));
    }

    private static String stripDots(String s) {
        int end = s.length();
        while (end > 0 && s.charAt(end - 1) == '.') {
            end--;
        }
        return s.substring(0, end);
    }

    private static void warn(List<Map<String, Object>> warnings, Object severity, Object code, Object message,
                             Object step) {
        warnings.add(Py.dict("severity", severity, "code", code, "message", message, "step", step));
    }

    public static Map<String, Object> buildPlan(Map<String, Object> truckDict, List<Map<String, Object>> lines,
                                                Map<String, Object> settings, List<Map<String, Object>> rows,
                                                List<Map<String, Object>> unplaced) {
        return buildPlan(truckDict, lines, settings, rows, unplaced, "", 0.0, 0, 0, null, 1, false, null, "", null,
                null);
    }

    /**
     * A plan as plain data, measured and checked from its coordinates.
     *
     * <p>{@code rows} are placements in loading order ({@code line, unit, x, y, z, l, w, h} and
     * optionally {@code locked}); {@code unplaced} rows are {@code {line, count, reason}}. Nothing
     * is taken on trust: the engine's checker replays the steps, and {@link Checks#inspect} checks
     * the same numbers again with separate code.
     */
    public static Map<String, Object> buildPlan(Map<String, Object> truckDict, List<Map<String, Object>> lines,
                                                Map<String, Object> settings, List<Map<String, Object>> rows,
                                                List<Map<String, Object>> unplaced, String strategy, double runtimeS,
                                                long variantsRun, long variantsTotal, List<String> notes,
                                                long loadNumber, boolean edited, List<Object> offsets,
                                                String hashValue, Object planId, String searchLabel) {
        Truck truck = effectiveTruck(truckDict);
        List<ItemType> items = new ArrayList<>(lines.size());
        for (Map<String, Object> line : lines) {
            items.add(lineToItem(line, settings));
        }
        PackOptions opts = packOptions(settings);
        List<Placement> placements = placementsFromRows(rows, items);
        List<Unplaced> left = new ArrayList<>();
        for (Map<String, Object> u : unplaced) {
            if (Values.gt(u.get("count"), 0L)) {
                left.add(new Unplaced(index(u.get("line")), at(items, u.get("line")),
                        Values.clampInt(Values.toInt(u.get("count"))), (String) u.get("reason")));
            }
        }
        PackResult res = Optimizer.assess(truck, placements, opts, left, strategy);
        if (truthy(settings.get("keep_orders_together"))) {
            res.validation = Verify.evaluate(truck, res.placements, opts, items);
        }
        Map<String, Object> engine = res.validation;
        List<Map<String, Object>> own = Checks.inspect(truckDict, truck, lines, rows, unplaced);
        List<Map<String, Object>> violations = new ArrayList<>(Py.maps(engine.get("violations")));
        violations.addAll(own);
        violations.sort((a, b) -> {
            Object x = or(a.get("step"), 0L);
            Object y = or(b.get("step"), 0L);
            return Values.lt(x, y) ? -1 : Values.lt(y, x) ? 1 : 0;
        });

        if (!truthy(offsets)) {
            offsets = new ArrayList<>();
            for (int i = 0; i < lines.size(); i++) {
                offsets.add(0L);
            }
        }
        Set<Integer> unknownLines = new HashSet<>();
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).get("weight_kg") == null) {
                unknownLines.add(i);
            }
        }
        long unknownUnits = 0;
        for (Map<String, Object> r : rows) {
            Object li = r.get("line");
            if (Values.isNumeric(li) && Values.isWholeValue(li) && unknownLines.contains(Values.clampInt(Values.toInt(li)))) {
                unknownUnits++;
            }
        }
        long loaded = rows.size();
        String weightStatus = unknownUnits == 0 ? "known" : unknownUnits == loaded ? "unknown" : "partial";
        if (loaded == 0) {
            weightStatus = "known";
        }

        List<Object> outRows = new ArrayList<>();
        int pairs = Math.min(res.placements.size(), rows.size());
        for (int n = 0; n < pairs; n++) {
            Placement p = res.placements.get(n);
            Map<String, Object> r = rows.get(n);
            Map<String, Object> line = lines.get(p.line);
            String text = Instructions.describe(p, truck, res.placements);
            String[] parts = text.split("\n", -1);
            List<String> where = new ArrayList<>();
            if (parts.length > 1) {
                String second = parts[1];
                String rest = second.length() > "Place it ".length() ? second.substring("Place it ".length()) : "";
                where = List.of(stripDots(rest).split(", ", -1));
            }
            int k = where.size();
            List<Object> on = new ArrayList<>(p.on.length);
            for (int below : p.on) {
                on.add((long) below);
            }
            List<Object> unitNotes = new ArrayList<>(Instructions.handlingNotes(p));
            if (truthy(line.get("handling"))) {
                unitNotes.add("Handling: " + str(line.get("handling")));
            }
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("step", (long) p.step);
            out.put("line", (long) p.line);
            out.put("unit", (long) p.unit);
            out.put("unit_id", str(line.get("id")) + "#" + str(Values.add((long) p.unit, at(offsets, (long) p.line))));
            out.put("x", p.x);
            out.put("y", p.y);
            out.put("z", p.z);
            out.put("l", p.l);
            out.put("w", p.w);
            out.put("h", p.h);
            out.put("turn", p.turn());
            out.put("support", Py.round(p.support, 4));
            out.put("on", on);
            out.put("access", p.access);
            out.put("reach", Py.round(p.reach, 2));
            out.put("load_above_kg", Py.round(p.loadAbove, 2));
            out.put("flags", new ArrayList<Object>(p.flags));
            out.put("locked", truthy(r.get("locked")));
            out.put("instruction", text);
            out.put("instruction_in", Instructions.describe(p, truck, res.placements, "in"));
            out.put("instruction_parts", Py.dict(
                    "where", k > 2 ? String.join(", ", where.subList(0, k - 2)) : k > 0 ? where.get(0) : "",
                    "front", k >= 2 ? where.get(k - 2) : "",
                    "side", k >= 2 ? where.get(k - 1) : ""));
            out.put("notes", unitNotes);
            outRows.add(out);
        }

        Map<String, Object> m = res.metrics;
        Map<String, Object> wr = Py.map(res.analysis.get("weight"));
        Map<String, Object> stability = Py.map(res.analysis.get("stability"));
        Map<String, Object> free = Optimizer.freeSpace(truck, res.placements);
        double usable = truck.usableVolume() / 1e6;
        List<Object> volumes = new ArrayList<>(rows.size());
        for (Map<String, Object> r : rows) {
            volumes.add(Values.mul(Values.mul(r.get("l"), r.get("w")), r.get("h")));
        }
        double loadedVolume = Values.dbl(Values.sum(volumes)) / 1e6;
        boolean known = weightStatus.equals("known") && loaded > 0;
        Object payload = truckDict.get("max_payload_kg");
        Object totalW = wr.get("total_weight");
        List<Object> counts = new ArrayList<>(unplaced.size());
        for (Map<String, Object> u : unplaced) {
            counts.add(u.get("count"));
        }
        Number unplacedUnits = Values.sum(counts);
        Object loadLength = m.get("load_length");
        double roomLeft = truck.length - Values.dbl(loadLength);
        double volumeLeft = usable - loadedVolume;

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("cube_utilization", usable != 0 ? Py.round(loadedVolume / usable, 4) : 0.0);
        summary.put("usable_volume_m3", Py.round(usable, 4));
        summary.put("loaded_volume_m3", Py.round(loadedVolume, 4));
        summary.put("remaining_volume_m3", Py.round(volumeLeft > 0.0 ? volumeLeft : 0.0, 4));
        summary.put("total_units", Values.add(loaded, unplacedUnits));
        summary.put("loaded_units", loaded);
        summary.put("unplaced_units", unplacedUnits);
        summary.put("weight_status", weightStatus);
        summary.put("unknown_weight_units", unknownUnits);
        summary.put("loaded_weight_kg", weightStatus.equals("unknown") ? null : Values.round(totalW, 3));
        summary.put("max_payload_kg", payload);
        summary.put("payload_utilization",
                known && truthy(payload) ? (Object) Py.round(Values.dbl(totalW) / Values.dbl(payload), 4) : null);
        summary.put("remaining_payload_kg",
                known && truthy(payload) ? Values.round(Values.sub(payload, totalW), 3) : null);
        summary.put("front_rear", null);
        summary.put("left_right", null);
        summary.put("axle_estimate", null);
        summary.put("load_length_cm", Values.round(loadLength, 2));
        summary.put("remaining_length_cm", Py.round(roomLeft > 0.0 ? roomLeft : 0.0, 2));
        summary.put("free_floor_m2", free.get("free_floor"));
        summary.put("runtime_s", Py.round(runtimeS, 2));
        summary.put("strategy", strategy);
        summary.put("mode", settings.get("mode"));
        summary.put("objective", settings.get("objective"));
        summary.put("variants_run", variantsRun);
        summary.put("variants_total", variantsTotal);
        summary.put("geometry_only", !weightStatus.equals("known"));
        summary.put("stability", Py.dict("tip_risk_units", stability.get("tip_risk")));
        summary.put("loading_time_estimate_s", m.get("loading_time_s"));
        if (known && Values.gt(totalW, 0L)) {
            double total = Values.dbl(totalW);
            double half = truck.length / 2;
            Models.Sum frontSum = new Models.Sum();
            boolean any = false;
            for (Placement p : res.placements) {
                double x2 = p.x2();
                double a = x2 <= half ? x2 : half;
                double b = p.x <= half ? p.x : half;
                double d = a - b;
                frontSum.add(p.item.weight * (d > 0.0 ? d : 0.0) / p.l);
                any = true;
            }
            double front = any ? frontSum.value() : 0.0;
            summary.put("front_rear", Py.dict("front_pct", Py.round(100 * front / total, 1),
                    "rear_pct", Py.round(100 - 100 * front / total, 1)));
            double leftW = Values.dbl(wr.get("left"));
            summary.put("left_right", Py.dict("left_pct", Py.round(100 * leftW / total, 1),
                    "right_pct", Py.round(100 - 100 * leftW / total, 1)));
            if (truthy(wr.get("supports"))) {
                Map<String, Object> s = Py.map(wr.get("supports"));
                summary.put("axle_estimate", Py.dict("front_kg", s.get("front"), "rear_kg", s.get("rear"),
                        "front_limit_kg", s.get("front_limit"), "rear_limit_kg", s.get("rear_limit")));
            }
        }

        // ---- warnings
        List<Map<String, Object>> warnings = new ArrayList<>();
        for (int i = 0; i < Math.min(200, violations.size()); i++) {
            Map<String, Object> v = violations.get(i);
            warn(warnings, "danger", v.get("code"), v.get("message"), v.get("step"));
        }
        if (violations.size() > 200) {
            warn(warnings, "danger", "more", "...and " + (violations.size() - 200) + " more failed checks.", null);
        }
        if (unknownUnits != 0) {
            long rest = loaded - unknownUnits;
            warn(warnings, "warning", "unknown_weight",
                    unknownUnits + " loaded unit" + (unknownUnits != 1 ? "s have" : " has") + " no known weight. "
                            + "This is a geometry-only plan: payload, stacking weight, axle and balance figures are "
                            + "NOT verified"
                            + (rest != 0 ? " (the weights shown cover only the other " + rest
                            + " units; the real load is heavier)." : "."), null);
        }
        if (!truthy(truckDict.get("verified"))) {
            warn(warnings, "info", "unverified_truck", truthy(truckDict.get("preset"))
                    ? "Truck dimensions are typical preset values, not measured. Verify them against the actual "
                    + "equipment before loading."
                    : "Truck dimensions have not been marked as verified against the actual equipment.", null);
        }
        if (weightStatus.equals("known")) {
            for (Map<String, Object> w : Py.maps(wr.get("warnings"))) {
                if (!"no_weights".equals(w.get("code"))) {
                    warn(warnings, w.get("severity"), w.get("code"), w.get("message"), null);
                }
            }
        }
        Object tips = stability.get("tip_risk");
        if (truthy(tips)) {
            warn(warnings, "warning", "tip_risk", str(tips) + " unit" + (!Values.eq(tips, 1L) ? "s stand" : " stands")
                    + " in a tall, narrow stack with nothing beside it. Secure such stacks so they cannot tip.", null);
        }
        if (!truthy(settings.get("enforce_access")) && truthy(engine.get("blocked_steps"))) {
            warn(warnings, "warning", "access_not_enforced", str(engine.get("blocked_steps"))
                    + " step(s) have no clear straight path from the doors. The loading-access rule "
                    + "is switched off, so this arrangement may not be loadable in the order shown.", null);
        }
        if (truthy(engine.get("reach_exceeded"))) {
            boolean reported = false;
            for (Map<String, Object> v : violations) {
                if ("reach".equals(v.get("code"))) {
                    reported = true;
                    break;
                }
            }
            if (!reported) {
                warn(warnings, "info", "reach",
                        str(engine.get("reach_exceeded")) + " unit(s) are set down beyond normal reach.", null);
            }
        }
        for (Map<String, Object> u : unplaced) {
            if ("time".equals(u.get("reason"))) {
                warn(warnings, "warning", "time", "Planning stopped at the time limit before every unit was tried. "
                        + "Raise the time limit or use Maximum Cube to plan the rest.", null);
                break;
            }
        }
        for (Map<String, Object> w : warnings) {
            severityRank(w.get("severity"));
        }
        warnings.sort((a, b) -> Integer.compare(severityRank(a.get("severity")), severityRank(b.get("severity"))));

        // ---- validation panel
        Map<Object, Long> codeCounts = new LinkedHashMap<>();
        for (Map<String, Object> v : violations) {
            codeCounts.merge(v.get("code"), 1L, Long::sum);
        }
        List<Object> checkRows = new ArrayList<>();
        Set<String> knownCodes = new HashSet<>();
        for (Check check : CHECKS) {
            long n = 0;
            for (String c : check.codes()) {
                n += codeCounts.getOrDefault(c, 0L);
                knownCodes.add(c);
            }
            Map<String, Object> rowOf = Py.dict("key", check.key(), "label", check.label(), "ok", n == 0,
                    "problems", n, "applies", true);
            String key = check.key();
            if (key.equals("weight") && unknownUnits != 0) {
                rowOf.put("applies", false);
                rowOf.put("note", "Not verified: " + unknownUnits + " loaded unit"
                        + (unknownUnits != 1 ? "s have" : " has") + " no known weight.");
            } else if (key.equals("weight") && !truthy(payload)) {
                rowOf.put("note",
                        "No payload limit is set for this truck: stacking weight was checked, payload was not.");
            } else if (key.equals("access") && !truthy(settings.get("enforce_access"))) {
                rowOf.put("applies", false);
                rowOf.put("note", "Not enforced: the loading-access rule is switched off.");
            } else if (key.equals("grouping")
                    && !(truthy(settings.get("keep_orders_together")) || truthy(settings.get("stack_rules")))) {
                rowOf.put("applies", false);
                rowOf.put("note", "No grouping or compatibility rule is switched on.");
            } else if (key.equals("obstacles") && !truthy(truckDict.get("structures"))) {
                rowOf.put("applies", false);
                rowOf.put("note", "This truck has no built-in structures.");
            }
            checkRows.add(rowOf);
        }
        long other = 0;
        for (Map.Entry<Object, Long> e : codeCounts.entrySet()) {
            if (!knownCodes.contains(e.getKey())) {
                other += e.getValue();
            }
        }
        if (other != 0) {
            checkRows.add(Py.dict("key", "other", "label", "Other rules", "ok", false, "problems", other,
                    "applies", true));
        }
        boolean valid = violations.isEmpty();

        String label = truthy(searchLabel) ? searchLabel : modeLabel(settings);
        String statement;
        if (edited) {
            statement = "Arranged by hand. " + (valid ? "Every check passed."
                    : "It does NOT pass the checks: see the failed checks before using it.");
        } else if (!valid) {
            statement = "This plan did NOT pass the independent checks and must not be used.";
        } else {
            String tried = variantsTotal != 0 ? ", " + variantsRun + " of " + variantsTotal + " strategies tried" : "";
            statement = "Best valid plan found within the " + label + " search (" + Py.fixed(runtimeS, 1) + " s"
                    + tried + "). A heuristic result, not a proven optimum.";
        }
        summary.put("result_statement", statement);

        List<Object> unplacedRows = new ArrayList<>();
        for (Map<String, Object> u : unplaced) {
            if (Values.gt(u.get("count"), 0L)) {
                Object reason = u.get("reason");
                unplacedRows.add(Py.dict("line", u.get("line"), "count", u.get("count"), "reason", reason,
                        "reason_text", reason instanceof String && UNPLACED_REASONS.containsKey(reason)
                                ? UNPLACED_REASONS.get(reason) : reason));
            }
        }
        Map<String, Object> plan = new LinkedHashMap<>();
        plan.put("id", truthy(planId) ? planId : "p-" + hex10());
        plan.put("truck_id", truckDict.get("id"));
        plan.put("truck", truckDict);
        plan.put("load_number", loadNumber);
        plan.put("lines", lines);
        plan.put("settings", settings);
        plan.put("input_hash", hashValue);
        plan.put("unit_offsets", offsets);
        plan.put("engine_version", Optimizer.ENGINE_VERSION);
        plan.put("valid", valid);
        plan.put("edited", edited);
        plan.put("placements", outRows);
        plan.put("unplaced", unplacedRows);
        plan.put("summary", summary);
        plan.put("warnings", warnings);
        plan.put("validation", Py.dict("ok", valid, "checks", checkRows,
                "violations", new ArrayList<Object>(violations.subList(0, Math.min(500, violations.size()))),
                "violations_total", (long) violations.size()));
        plan.put("notes", notes == null ? new ArrayList<Object>() : new ArrayList<Object>(notes));
        return plan;
    }

    private static int severityRank(Object severity) {
        if ("danger".equals(severity)) {
            return 0;
        }
        if ("warning".equals(severity)) {
            return 1;
        }
        if ("info".equals(severity)) {
            return 2;
        }
        throw new NoSuchElementException(Values.repr(severity));
    }

    // ------------------------------------------------------------------------------ searching
    /** The rows of an engine result: placements and what was left behind. */
    record Rows(List<Map<String, Object>> rows, List<Map<String, Object>> left) {
    }

    /** Engine result -> plain rows, with line numbers mapped back when the list was shuffled. */
    static Rows rowsOf(PackResult res, List<Integer> lineMap) {
        boolean mapped = lineMap != null && !lineMap.isEmpty();
        List<Map<String, Object>> rows = new ArrayList<>(res.placements.size());
        for (Placement p : res.placements) {
            rows.add(Py.dict("line", (long) (mapped ? lineMap.get(p.line) : p.line), "unit", (long) p.unit,
                    "x", p.x, "y", p.y, "z", p.z, "l", p.l, "w", p.w, "h", p.h));
        }
        List<Map<String, Object>> left = new ArrayList<>(res.unplacedDetail.size());
        for (Unplaced u : res.unplacedDetail) {
            left.add(Py.dict("line", (long) (mapped ? lineMap.get(u.line) : u.line), "count", (long) u.count,
                    "reason", u.reason));
        }
        return new Rows(rows, left);
    }

    /** A value that tells units of one line apart: numbers by their value, anything else as it is. */
    private static Object unitKey(Object unit) {
        return Values.isNumeric(unit) ? (Object) (Values.dbl(unit) + 0.0) : unit;
    }

    /**
     * Units of a line are numbered 1, 2, 3 ... without gaps or repeats. The first {@code kept}
     * rows keep their numbers (freight that was not moved).
     */
    static void renumberUnits(List<Map<String, Object>> rows, int kept) {
        Map<Object, Set<Object>> used = new HashMap<>();
        int fixed = Math.min(kept, rows.size());
        for (Map<String, Object> r : rows.subList(0, fixed)) {
            used.computeIfAbsent(unitKey(r.get("line")), x -> new HashSet<>()).add(unitKey(r.get("unit")));
        }
        Map<Object, Long> next = new HashMap<>();
        for (Map<String, Object> r : rows.subList(fixed, rows.size())) {
            Object line = unitKey(r.get("line"));
            Set<Object> taken = used.computeIfAbsent(line, x -> new HashSet<>());
            long n = next.getOrDefault(line, 1L);
            while (taken.contains((double) n)) {
                n += 1;
            }
            r.put("unit", n);
            taken.add((double) n);
            next.put(line, n + 1);
        }
    }

    /** One stage of a search: what it does, the engine objective it uses, and its seconds. */
    public record Stage(String kind, String mode, double seconds) {
    }

    /**
     * (kind, engine objective, seconds) for each search stage of a mode.
     *
     * <p>The first stage is always one call of the engine's {@code optimize} with the chosen
     * objective. Maximum Cube adds stages.
     */
    public static List<Stage> planStages(Map<String, Object> settings) {
        double budget = timeBudget(settings);
        String objective = (String) settings.get("objective");
        List<Stage> stages = new ArrayList<>();
        if (!"max_cube".equals(settings.get("mode"))) {
            stages.add(new Stage("engine", objective, budget));
            return stages;
        }
        stages.add(new Stage("engine", objective, budget * 0.4));
        List<String> others = new ArrayList<>();
        for (String m : new String[] {"max_volume", "min_length", "max_items", "balanced", "weight_balance"}) {
            if (!m.equals(objective)) {
                others.add(m);
            }
        }
        for (String m : others) {
            stages.add(new Stage("engine", m, budget * 0.3 / others.size()));
        }
        stages.add(new Stage("shuffle", objective, budget * 0.3));
        return stages;
    }

    public static Map<String, Object> planTruck(Map<String, Object> truckDict, List<Map<String, Object>> lines,
                                                Map<String, Object> settings) {
        return planTruck(truckDict, lines, settings, null, 1, null, "", "", null, 20240601);
    }

    /**
     * Search for the best valid plan of {@code lines} on one truck.
     *
     * <p>{@code progress} is called with {@code {"stage", "fraction", "plan"}}; {@code plan} is the
     * best <b>checked</b> plan so far whenever it changes, so a caller that stops the search early
     * still holds a valid result.
     */
    public static Map<String, Object> planTruck(Map<String, Object> truckDict, List<Map<String, Object>> lines,
                                                Map<String, Object> settings, Progress progress, long loadNumber,
                                                List<Object> offsets, String hashValue, String truckLabel,
                                                List<Map<String, Object>> keepRows, long seed) {
        return new Search(truckDict, lines, settings, progress, loadNumber, offsets, hashValue, truckLabel, keepRows)
                .run(seed);
    }

    /** One search on one truck: the candidates found so far and the best checked plan among them. */
    private static final class Search {
        final double t0 = Py.perfCounter();
        final Map<String, Object> truckDict;
        final List<Map<String, Object>> lines;
        final Map<String, Object> settings;
        final Progress progress;
        final long loadNumber;
        final List<Object> offsets;
        final String hashValue;
        final String truckLabel;
        final List<Map<String, Object>> keepRows;
        final Truck truck;
        final String objective;
        final int kept;

        /** Engine results (finished and checked by the engine). */
        final List<PackResult> pool = new ArrayList<>();
        final Map<PackResult, List<Integer>> origin = new IdentityHashMap<>();
        final Set<List<List<Double>>> seen = new HashSet<>();
        Map<String, Object> bestPlan;
        PackResult bestSig;
        long run;
        long total;
        final List<String> notes = new ArrayList<>();
        long rejected;

        Search(Map<String, Object> truckDict, List<Map<String, Object>> lines, Map<String, Object> settings,
               Progress progress, long loadNumber, List<Object> offsets, String hashValue, String truckLabel,
               List<Map<String, Object>> keepRows) {
            this.truckDict = truckDict;
            this.lines = lines;
            this.settings = settings;
            this.progress = progress;
            this.loadNumber = loadNumber;
            this.offsets = offsets;
            this.hashValue = hashValue;
            this.truckLabel = truckLabel;
            this.keepRows = keepRows == null ? List.of() : keepRows;
            this.truck = effectiveTruck(truckDict);
            this.objective = (String) settings.get("objective");
            this.kept = this.keepRows.size();
        }

        void report(String stage, double fraction, Map<String, Object> plan) {
            if (progress != null) {
                double capped = fraction < 1.0 ? fraction : 1.0;
                progress.accept(Py.dict("stage", truckLabel + stage, "fraction", capped > 0.0 ? capped : 0.0,
                        "plan", plan));
            }
        }

        private static double key(double v) {
            return Py.round(v, 3) + 0.0;
        }

        void consider(Optimization result, List<Integer> lineMap, boolean stageNotes) {
            if (stageNotes) {
                for (String n : result.notes) {
                    if (!notes.contains(n)) {
                        notes.add(n);
                    }
                }
            }
            for (PackResult alt : result.alternatives) {
                Rows found = rowsOf(alt, lineMap);
                List<List<Double>> sig = new ArrayList<>(found.rows().size());
                for (Map<String, Object> r : found.rows()) {
                    sig.add(List.of((double) (Long) r.get("line"), key((Double) r.get("x")), key((Double) r.get("y")),
                            key((Double) r.get("z")), key((Double) r.get("l")), key((Double) r.get("w")),
                            key((Double) r.get("h"))));
                }
                sig.sort((a, b) -> {
                    for (int k = 0; k < 7; k++) {
                        int c = Double.compare(a.get(k), b.get(k));
                        if (c != 0) {
                            return c;
                        }
                    }
                    return 0;
                });
                if (seen.contains(sig)) {
                    continue;
                }
                seen.add(sig);
                pool.add(alt);
                origin.put(alt, lineMap);
            }
            for (PackResult cand : Optimizer.rank(objective, pool)) {
                if (cand == bestSig) {
                    return;
                }
                Rows found = rowsOf(cand, origin.get(cand));
                List<Map<String, Object>> rows = found.rows();
                renumberUnits(rows, kept);
                for (int i = 0; i < Math.min(rows.size(), keepRows.size()); i++) {
                    Map<String, Object> k = keepRows.get(i);
                    rows.get(i).put("locked", k.containsKey("locked") ? truthy(k.get("locked")) : true);
                }
                for (Map<String, Object> u : found.left()) {
                    u.put("reason", refineReason((String) u.get("reason"), at(lines, u.get("line")), truck));
                }
                Map<String, Object> plan = buildPlan(truckDict, lines, settings, rows, found.left(), cand.strategy,
                        Py.perfCounter() - t0, run, total, notes, loadNumber, false, offsets, hashValue, null, null);
                if (truthy(plan.get("valid"))) {
                    bestPlan = plan;
                    bestSig = cand;
                    return;
                }
                rejected += 1;
                removeSame(pool, cand);     // never offered again: it failed the re-check of its coordinates
            }
        }

        private static void removeSame(List<PackResult> pool, PackResult cand) {
            for (int i = 0; i < pool.size(); i++) {
                if (pool.get(i) == cand) {
                    pool.remove(i);
                    return;
                }
            }
        }

        private boolean allLoaded() {
            return bestPlan != null && !truthy(bestPlan.get("unplaced"))
                    && (objective.equals("max_volume") || objective.equals("max_items"));
        }

        Map<String, Object> run(long seed) {
            List<ItemType> items = new ArrayList<>(lines.size());
            for (Map<String, Object> line : lines) {
                items.add(lineToItem(line, settings));
            }
            List<Stage> stages = planStages(settings);
            List<Object> seconds = new ArrayList<>();
            for (Stage s : stages) {
                seconds.add(s.seconds());
            }
            double totalTime = Values.dbl(Values.sum(seconds));
            if (totalTime == 0) {
                totalTime = 1.0;
            }
            List<Placement> standing = kept > 0 ? placementsFromRows(keepRows, items) : null;
            if (kept > 0) {
                // the engine is given what may still be loaded: the offered quantity less what stays in place
                Map<Integer, Integer> staying = new HashMap<>();
                for (Map<String, Object> r : keepRows) {
                    staying.merge(index(r.get("line")), 1, Integer::sum);
                }
                List<ItemType> reduced = new ArrayList<>(items.size());
                for (int i = 0; i < items.size(); i++) {
                    ItemType it = items.get(i);
                    reduced.add(it.withQuantity(Math.max(0, it.quantity - staying.getOrDefault(i, 0))));
                }
                items = reduced;
            }
            double doneTime = 0.0;
            PyRandom rng = new PyRandom(seed);
            int n = 0;
            for (Stage stage : stages) {
                n++;
                double secs = stage.seconds();
                String name = stages.size() > 1 ? "trying loading strategies (" + n + " of " + stages.size() + ")"
                        : "trying loading strategies";
                report(name, doneTime / totalTime, null);
                if (stage.kind().equals("engine")) {
                    PackOptions opts = packOptions(settings, stage.mode(), secs);
                    Optimization result = standing != null ? Optimizer.extend(truck, standing, items, opts)
                            : Optimizer.optimize(truck, items, opts);
                    run += result.variantsRun;
                    total += result.variantsTotal;
                    PackResult before = bestSig;
                    consider(result, null, n == 1);
                    if (bestSig != before) {
                        report(name, (doneTime + secs) / totalTime, bestPlan);
                    }
                } else {
                    // The same strategies again with the freight list in other orders: lines that tie
                    // in a strategy's ordering are then tried in a different sequence.
                    double stageEnd = Py.perfCounter() + secs;
                    double each = secs / 6;
                    PackOptions opts = packOptions(settings, stage.mode(), each > 0.3 ? each : 0.3);
                    int rounds = 0;
                    while (Py.perfCounter() < stageEnd && rounds < 200 && items.size() > 1) {
                        List<Integer> order = new ArrayList<>(items.size());
                        for (int i = 0; i < items.size(); i++) {
                            order.add(i);
                        }
                        rng.shuffle(order);
                        List<ItemType> shuffled = new ArrayList<>(items.size());
                        for (int i : order) {
                            shuffled.add(items.get(i));
                        }
                        Optimization result;
                        if (standing != null) {
                            int[] back = new int[order.size()];
                            for (int now = 0; now < order.size(); now++) {
                                back[order.get(now)] = now;
                            }
                            List<Placement> moved = new ArrayList<>(standing.size());
                            for (Placement p : standing) {
                                moved.add(p.withLine(back[p.line]));
                            }
                            result = Optimizer.extend(truck, moved, shuffled, opts);
                        } else {
                            result = Optimizer.optimize(truck, shuffled, opts);
                        }
                        rounds += 1;
                        run += result.variantsRun;
                        total += result.variantsTotal;
                        PackResult before = bestSig;
                        consider(result, order, false);
                        double remaining = stageEnd - Py.perfCounter();
                        double leftS = remaining > 0.0 ? remaining : 0.0;
                        report("trying other loading orders (round " + rounds + ")",
                                (doneTime + secs - leftS) / totalTime, bestSig != before ? bestPlan : null);
                        if (allLoaded()) {
                            break;          // everything is on the truck: no other order can load more
                        }
                    }
                }
                doneTime += secs;
                if (allLoaded() && n == 1) {
                    break;                  // everything fits already
                }
            }

            if (bestPlan == null) {
                // nothing passed (should not happen): an empty, checked plan, with all freight accounted for
                List<Map<String, Object>> left = new ArrayList<>();
                for (int i = 0; i < items.size(); i++) {
                    if (items.get(i).quantity != 0) {
                        left.add(Py.dict("line", (long) i, "count", (long) items.get(i).quantity, "reason", "space"));
                    }
                }
                List<Map<String, Object>> rows = new ArrayList<>();
                for (Map<String, Object> r : keepRows) {
                    rows.add(new LinkedHashMap<>(r));
                }
                bestPlan = buildPlan(truckDict, lines, settings, rows, left, "none", 0.0, 0, 0, null, loadNumber,
                        false, offsets, hashValue, null, null);
                notes.add("No candidate plan passed the checks.");
            }
            if (rejected != 0) {
                notes.add(rejected + " candidate plan(s) were discarded because they did not pass the re-check.");
            }
            // final figures: total runtime and how much was tried
            double elapsed = Py.perfCounter() - t0;
            Map<String, Object> summary = Py.map(bestPlan.get("summary"));
            summary.put("runtime_s", Py.round(elapsed, 2));
            summary.put("variants_run", run);
            summary.put("variants_total", total);
            if (truthy(bestPlan.get("valid")) && !truthy(bestPlan.get("edited"))) {
                summary.put("result_statement", "Best valid plan found within the " + modeLabel(settings)
                        + " search (" + Py.fixed(elapsed, 1) + " s, " + run + " strategy runs"
                        + (total > run ? ", " + (total - run) + " not reached in time" : "")
                        + "). A heuristic result, not a proven optimum.");
            }
            bestPlan.put("notes", new ArrayList<Object>(notes));
            report("done", 1.0, bestPlan);
            return bestPlan;
        }
    }

    /** Re-check a plan whose placements were changed by hand. Nothing is moved. */
    public static Map<String, Object> checkPlan(Map<String, Object> plan) {
        Map<String, Object> truckDict = normalizeTruck(rawMap(plan.get("truck")));
        List<Map<String, Object>> problems = truckProblems(truckDict);
        if (!problems.isEmpty()) {
            throw new PlanError((String) problems.get(0).get("message"));
        }
        Map<String, Object> settings = normalizeSettings(rawMap(plan.get("settings")));
        List<Map<String, Object>> lines = new ArrayList<>();
        for (Object line : each(plan.get("lines"))) {
            lines.add(normalizeLine(rawMap(line)));
        }
        for (Map<String, Object> line : lines) {
            if (!plannable(line)) {
                throw new PlanError("This plan contains freight that cannot be planned. Optimize again.");
            }
        }
        List<Number> offered = new ArrayList<>();
        for (Map<String, Object> line : lines) {
            offered.add(Values.toInt(or(line.get("quantity"), 0L)));
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        Map<Integer, Set<Object>> used = new HashMap<>();
        int n = 0;
        for (Object each : each(plan.get("placements"))) {
            n++;
            Number i;
            Map<String, Object> row = new LinkedHashMap<>();
            try {
                if (!(each instanceof Map<?, ?>)) {
                    throw new Values.Refused("a placement must be a map");
                }
                Map<String, Object> r = Py.map(each);
                i = Values.toInt(reqRow(r, "line"));
                row.put("line", i);
                row.put("unit", Values.toInt(or(r.get("unit"), 0L)));
                row.put("locked", truthy(r.get("locked")));
                for (String k : new String[] {"x", "y", "z", "l", "w", "h"}) {
                    row.put(k, Values.toFloat(reqRow(r, k)));
                }
            } catch (Values.Refused e) {
                throw new PlanError("Placement " + n + " is incomplete.");
            }
            if (!(Values.le(0L, i) && Values.lt(i, (long) lines.size()))) {
                throw new PlanError("Placement " + n + " refers to freight that is not on this plan.");
            }
            double least = (Double) row.get("l");
            if ((Double) row.get("w") < least) {
                least = (Double) row.get("w");
            }
            if ((Double) row.get("h") < least) {
                least = (Double) row.get("h");
            }
            if (least <= 0) {
                throw new PlanError("Placement " + n + " has no size.");
            }
            rows.add(row);
            used.computeIfAbsent(i.intValue(), x -> new HashSet<>());
        }
        // keep the unit numbers that were sent where they are usable; number the rest
        for (Map<String, Object> row : rows) {
            Set<Object> taken = used.get(((Number) row.get("line")).intValue());
            Object unit = row.get("unit");
            if (Values.lt(unit, 1L) || taken.contains(unit)) {
                row.put("unit", 0L);
            } else {
                taken.add(unit);
            }
        }
        for (Map<String, Object> row : rows) {
            if (Values.eq(row.get("unit"), 0L)) {
                Set<Object> taken = used.get(((Number) row.get("line")).intValue());
                long next = 1;
                while (taken.contains(next)) {
                    next += 1;
                }
                row.put("unit", next);
                taken.add(next);
            }
        }
        Map<Integer, Long> count = new HashMap<>();
        for (Map<String, Object> row : rows) {
            count.merge(((Number) row.get("line")).intValue(), 1L, Long::sum);
        }
        List<Map<String, Object>> unplaced = new ArrayList<>();
        List<Object> old = each(plan.get("unplaced"));
        for (int i = 0; i < offered.size(); i++) {
            Number missing = Values.sub(offered.get(i), count.getOrDefault(i, 0L));
            if (Values.gt(missing, 0L)) {
                // freight the search left behind keeps its reason; what was taken off by hand says so
                Map<String, Object> before = null;
                for (Object u : old) {
                    if (u instanceof Map<?, ?> m && Values.isNumeric(m.get("line")) && Values.eq(m.get("line"), (long) i)) {
                        before = Py.map(u);
                    }
                }
                boolean same = before != null && Values.eq(before.get("count"), missing)
                        && before.get("reason") instanceof String && UNPLACED_REASONS.containsKey(before.get("reason"));
                unplaced.add(Py.dict("line", (long) i, "count", missing, "reason",
                        same ? before.get("reason") : "manual"));
            }
        }
        Map<String, Object> s = rawMap(plan.get("summary"));
        Object given = plan.get("unit_offsets");
        List<Object> offsets = given instanceof List<?> l && l.size() == lines.size() ? Py.list(given) : null;
        List<String> notes = new ArrayList<>();
        notes.add("Adjusted by hand.");
        return buildPlan(truckDict, lines, settings, rows, unplaced, "manual",
                Values.toFloat(or(s == null ? null : s.get("runtime_s"), 0.0)), 0, 0, notes,
                Values.toInt(or(plan.get("load_number"), 1L)).longValue(), true, offsets,
                str(or(plan.get("input_hash"), "")), plan.get("id"), null);
    }

    private static Object reqRow(Map<String, Object> r, String key) {
        if (!r.containsKey(key)) {
            throw new Values.Refused("no " + key);
        }
        return r.get(key);
    }

    public static List<Map<String, Object>> orientations(Map<String, Object> plan, long lineIndex) {
        Map<String, Object> settings = normalizeSettings(rawMap(plan.get("settings")));
        List<Map<String, Object>> lines = new ArrayList<>();
        for (Object line : each(plan.get("lines"))) {
            lines.add(normalizeLine(rawMap(line)));
        }
        if (!(0 <= lineIndex && lineIndex < lines.size()) || !plannable(lines.get((int) lineIndex))) {
            throw new PlanError("That freight is not on this plan.");
        }
        ItemType item = lineToItem(lines.get((int) lineIndex), settings);
        List<Map<String, Object>> out = new ArrayList<>();
        for (double[] d : item.orientations()) {
            Placement p = new Placement(1, item, 1, 0, 0, 0, d[0], d[1], d[2]);
            out.add(Py.dict("l", d[0], "w", d[1], "h", d[2], "turn", p.turn()));
        }
        return out;
    }
}
