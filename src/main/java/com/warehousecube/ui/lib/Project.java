package com.warehousecube.ui.lib;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/** Pure helpers around the project: new records, identifiers, outdated detection, sums. */
public final class Project {
    private Project() {
    }

    private static final SecureRandom RANDOM = new SecureRandom();

    /** A new identifier: the prefix, a dash and twelve hexadecimal digits. */
    public static String uid(String prefix) {
        byte[] bytes = new byte[6];
        RANDOM.nextBytes(bytes);
        StringBuilder sb = new StringBuilder(prefix).append('-');
        for (byte b : bytes) {
            sb.append(Character.forDigit((b >> 4) & 0xf, 16)).append(Character.forDigit(b & 0xf, 16));
        }
        return sb.toString();
    }

    private static List<Object> emptyList() {
        return Collections.unmodifiableList(new ArrayList<>());
    }

    public static final Map<String, Object> FALLBACK_SETTINGS = Collections.unmodifiableMap(Docs.of(
            "mode", "balanced", "time_limit_s", null, "objective", "max_volume", "min_support", 0.75, "require_centered_support", true,
            "enforce_access", true, "reach_limit_cm", 60L, "weight_guard_ratio", 1.5, "keep_orders_together", false, "enforce_stop_order", false,
            "stack_rules", emptyList(), "planning", "single", "auto_allocate", false, "auto_truck_id", null, "max_trucks", 20L));

    /** A 48 x 40 in pallet. The tare weight and the gross limit differ per warehouse: not assumed. */
    public static final Map<String, Object> FALLBACK_PALLET_SETTINGS = Collections.unmodifiableMap(Docs.of(
            "length_cm", 121.92, "width_cm", 101.6, "deck_height_cm", 15.24, "tare_kg", null, "max_height_cm", 182.88, "max_gross_kg", null, "overhang_cm", 0L,
            "stack_mode", "auto", "stack_clearance_cm", 5L, "stack_weight_ratio", 1L, "allow_unverified_stacks", false, "stack_same_destination", true,
            "min_top_coverage", 0.8, "allow_mixed_destinations", false, "keep_orders_separate", false, "separation_rules", emptyList(),
            "equipment_max_kg", null, "equipment_lift_height_cm", null, "strategy", "stack_pallets", "volume_goal_m3", null));

    public static final Map<String, Object> EMPTY_LOAD = Collections.unmodifiableMap(Docs.of(
            "mode", "by_truck", "reserve", false, "plan", null, "pending", null, "versions", emptyList(), "events", emptyList()));

    /**
     * A new, empty project. {@code boot} (may be null) is what the backend said at start-up:
     * its {@code default_settings} and {@code pallet_settings} are laid over the fallbacks.
     */
    public static Map<String, Object> newProject(Map<String, Object> boot, Map<String, Object> units) {
        return Docs.of(
                "format", "warehousecube-project", "version", 2L, "name", "Untitled load", "units", units,
                "trucks", new ArrayList<>(), "active_truck_id", null, "lines", new ArrayList<>(),
                "settings", Docs.merge(FALLBACK_SETTINGS, Docs.map(boot, "default_settings")),
                "plans", new ArrayList<>(), "remaining", new ArrayList<>(), "import_info", null,
                "pallets", new ArrayList<>(), "pallet_settings", Docs.merge(FALLBACK_PALLET_SETTINGS, Docs.map(boot, "pallet_settings")),
                "consolidations", new ArrayList<>(),
                "load", Docs.merge(EMPTY_LOAD));
    }

    private static Object or(Object v, Object otherwise) {
        return v != null ? v : otherwise;
    }

    /** Fill in whatever a stored project lacks, so the interface can rely on the shape. */
    public static Map<String, Object> normalizeProject(Map<String, Object> p, Map<String, Object> boot, Map<String, Object> units) {
        Map<String, Object> base = newProject(boot, units);
        Map<String, Object> out = Docs.merge(base, p);
        out.put("units", Docs.merge(Docs.map(base, "units"), Docs.map(p, "units")));
        out.put("trucks", or(p.get("trucks"), new ArrayList<>()));
        out.put("lines", or(p.get("lines"), new ArrayList<>()));
        out.put("plans", or(p.get("plans"), new ArrayList<>()));
        out.put("remaining", or(p.get("remaining"), new ArrayList<>()));
        out.put("settings", Docs.merge(Docs.map(base, "settings"), Docs.map(p, "settings")));
        Object active = p.get("active_truck_id");
        if (active == null) {
            List<Map<String, Object>> trucks = Docs.maps(p, "trucks");
            active = trucks.isEmpty() || trucks.get(0) == null ? null : trucks.get(0).get("id");
        }
        out.put("active_truck_id", active);
        out.put("import_info", p.get("import_info"));
        out.put("pallets", or(p.get("pallets"), new ArrayList<>()));
        out.put("consolidations", or(p.get("consolidations"), new ArrayList<>()));
        out.put("pallet_settings", Docs.merge(Docs.map(base, "pallet_settings"), Docs.map(p, "pallet_settings")));
        out.put("load", Docs.merge(Docs.map(base, "load"), Docs.map(p, "load")));
        return out;
    }

    private static final Map<String, Object> EMPTY_TRUCK = Collections.unmodifiableMap(Docs.of(
            "preset", null, "verified", false, "length_cm", 0L, "width_cm", 0L, "height_cm", 0L, "max_payload_kg", null,
            "door_width_cm", null, "door_height_cm", null, "clearance_top_cm", 0L, "clearance_rear_cm", 0L,
            "front_support_cm", null, "rear_support_cm", null, "max_front_kg", null, "max_rear_kg", null, "axle_count", null,
            "floor_limit_kg_m2", null, "structures", emptyList(), "note", ""));

    private static final Pattern TRAILING_NUMBER = Pattern.compile(Js.WS + "+\\d+$");

    /** A name not used yet: "53 ft dry van", "53 ft dry van 2", … */
    public static String uniqueName(String wanted, List<String> taken) {
        String base = Js.trim(wanted);
        if (base.isEmpty()) {
            base = "Truck";
        }
        if (!taken.contains(base)) {
            return base;
        }
        String stem = TRAILING_NUMBER.matcher(base).replaceFirst("");
        for (long n = 2; ; n++) {
            String name = stem + " " + n;
            if (!taken.contains(name)) {
                return name;
            }
        }
    }

    /**
     * A truck of the project from a preset, a saved configuration or another truck: its own
     * identity, a name not taken yet and its own copies of the structures.
     */
    public static Map<String, Object> truckFrom(Map<String, Object> template, String name, List<String> taken, String presetKey) {
        Map<String, Object> t = template == null ? Map.of() : template;
        Map<String, Object> out = Docs.merge(EMPTY_TRUCK, t);
        List<Object> structures = new ArrayList<>();
        for (Map<String, Object> s : Docs.maps(t.get("structures"))) {
            structures.add(new LinkedHashMap<>(s));
        }
        out.put("structures", structures);
        out.put("preset", presetKey != null ? presetKey : t.get("preset"));
        out.put("id", uid("t"));
        out.put("name", uniqueName(name, taken));
        return out;
    }

    public static Map<String, Object> newLine() {
        return newLine(null);
    }

    /** A new freight record with its own identifier; {@code defaults} (may be null) are laid over the empty record. */
    public static Map<String, Object> newLine(Map<String, Object> defaults) {
        Map<String, Object> line = Docs.of(
                "id", uid("f"), "sku", "", "name", "", "description", "", "length_cm", 0L, "width_cm", 0L, "height_cm", 0L, "weight_kg", null, "quantity", 1L,
                "freight_type", "carton", "rotation", "any", "allowed_up", null, "stackable", true, "max_stack", null, "max_load_kg", null,
                "max_stack_height_cm", null, "fragile", false, "floor_only", false, "priority", 0L, "destination", "", "delivery_stop", null,
                "order_number", "", "category", "", "handling", "", "source_row", null, "order_line", "", "qty_packed", 0L);
        if (defaults != null) {
            line.putAll(defaults);
        }
        return line;
    }

    /**
     * Is what the screen shows as "the plan" still the plan for the current trucks, freight and
     * settings? {@code current} holds, per plan id, the hash the backend gives for the inputs as they
     * are now (a key with a null value: the plan's truck is gone; no key: not known yet). A plan is
     * outdated when its own hash differs. No plans: nothing to be outdated.
     */
    public static boolean plansOutdated(List<Map<String, Object>> plans, Map<String, String> current) {
        for (Map<String, Object> p : plans) {
            String id = Docs.str(p, "id");
            if (!current.containsKey(id)) {
                continue;
            }
            String now = current.get(id);
            if (now == null || !now.equals(p.get("input_hash"))) {
                return true;
            }
        }
        return false;
    }

    /** Plain sums over the freight list. */
    public record FreightTotals(long records, double units, double volumeM3, double knownWeightKg, long missingWeightRecords, double missingWeightUnits) {
    }

    private static double orZero(Double v) {
        return v == null || v.isNaN() ? 0 : v;
    }

    /** Plain sums over the freight list. A missing weight is counted as missing, never as zero. */
    public static FreightTotals freightTotals(List<Map<String, Object>> lines) {
        double units = 0;
        double volume = 0;
        double known = 0;
        long missingRecords = 0;
        double missingUnits = 0;
        for (Map<String, Object> l : lines) {
            Double quantity = Docs.num(l, "quantity");
            double q = quantity != null && !quantity.isNaN() && !quantity.isInfinite() ? quantity : 0;
            units += q;
            volume += (orZero(Docs.num(l, "length_cm")) * orZero(Docs.num(l, "width_cm")) * orZero(Docs.num(l, "height_cm")) * q) / 1e6;
            Double weight = Docs.num(l, "weight_kg");
            if (weight == null) {
                missingRecords++;
                missingUnits += q;
            } else {
                known += weight * q;
            }
        }
        return new FreightTotals(lines.size(), units, volume, known, missingRecords, missingUnits);
    }

    /**
     * Layer by layer: the distinct heights at which units stand, lowest first. Heights closer
     * than a millimetre are one tier.
     */
    public static List<Double> tiers(List<Map<String, Object>> placements) {
        TreeSet<Double> seen = new TreeSet<>();
        for (Map<String, Object> p : placements) {
            seen.add(Js.round(Docs.num(p, "z", Double.NaN) * 10) / 10 + 0.0);
        }
        return new ArrayList<>(seen);
    }

    /** The unit a placement speaks about, stable across re-numbering of steps. */
    public static String unitKey(Map<String, Object> placement) {
        return Js.str(Docs.num(placement, "line", Double.NaN)) + "#" + Js.str(Docs.num(placement, "unit", Double.NaN));
    }

    public static String unitKey(long line, long unit) {
        return line + "#" + unit;
    }

    /** Loaded volume over usable volume of all plans together, or null when there is no usable volume. */
    public static Double overallUtilization(List<Map<String, Object>> plans) {
        double usable = 0;
        for (Map<String, Object> p : plans) {
            usable += Docs.num(Docs.map(p, "summary"), "usable_volume_m3", Double.NaN);
        }
        if (!(usable > 0)) {
            return null;
        }
        double loaded = 0;
        for (Map<String, Object> p : plans) {
            loaded += Docs.num(Docs.map(p, "summary"), "loaded_volume_m3", Double.NaN);
        }
        return loaded / usable;
    }

    private static final Map<String, Integer> SEVERITY_RANK = Map.of("danger", 0, "error", 0, "warning", 1, "info", 2);

    private static int rank(Map<String, Object> m) {
        Integer r = SEVERITY_RANK.get(Docs.str(m, "severity", ""));
        return r == null ? 3 : r;
    }

    /** The same records, the gravest first; records of one severity keep their order. */
    public static List<Map<String, Object>> bySeverity(List<Map<String, Object>> list) {
        List<Map<String, Object>> out = new ArrayList<>(list);
        out.sort((a, b) -> Integer.compare(rank(a), rank(b)));
        return out;
    }

    /**
     * The steps of units that are not locked although a locked unit rests on them, directly or
     * through other units. A locked unit can only stay where it is if those stay too.
     */
    public static List<Long> unlockedSupports(List<Map<String, Object>> placements) {
        Map<Long, Map<String, Object>> byStep = new HashMap<>();
        for (Map<String, Object> p : placements) {
            byStep.put(Docs.integer(p, "step", 0), p);
        }
        Set<Long> need = new TreeSet<>();
        Set<Long> seen = new HashSet<>();
        for (Map<String, Object> p : placements) {
            if (Docs.bool(p, "locked")) {
                visit(Docs.integer(p, "step", 0), byStep, need, seen);
            }
        }
        return new ArrayList<>(need);
    }

    private static void visit(long step, Map<Long, Map<String, Object>> byStep, Set<Long> need, Set<Long> seen) {
        if (!seen.add(step)) {
            return;
        }
        Map<String, Object> p = byStep.get(step);
        if (p == null) {
            return;
        }
        for (Object o : Docs.list(p, "on")) {
            long below = ((Number) o).longValue();
            Map<String, Object> q = byStep.get(below);
            if (q == null) {
                continue;
            }
            if (!Docs.bool(q, "locked")) {
                need.add(below);
            }
            visit(below, byStep, need, seen);
        }
    }
}
