package com.warehousecube.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reference data: trailer presets, freight types, optimization modes.
 *
 * <p>Trailer presets are typical inside dimensions. Real equipment differs by manufacturer,
 * model year and options (liners, logistics posts, reefer units), so every value can be
 * edited after a preset is chosen.
 *
 * <p>The tables cannot be changed; take a copy ({@code Py.deepCopy}) before editing an entry.
 */
public final class Presets {
    private Presets() {
    }

    public static final double IN = 2.54;
    public static final double LB = 0.45359237;

    private static Map<String, Object> row(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int k = 0; k < kv.length; k += 2) {
            m.put((String) kv[k], kv[k + 1]);
        }
        return Collections.unmodifiableMap(m);
    }

    private static List<Map<String, Object>> table(List<Map<String, Object>> rows) {
        return Collections.unmodifiableList(new ArrayList<>(rows));
    }

    /** A preset entered in inches and pounds. */
    private static Map<String, Object> us(String key, String label, long lengthIn, long widthIn, long heightIn,
                                          long doorWIn, long doorHIn, long payloadLb, Long kingpinIn, Long axleIn,
                                          Long axles, String note) {
        return row(
                "key", key, "label", label, "native_units", "imperial",
                "length_cm", lengthIn * IN, "width_cm", widthIn * IN, "height_cm", heightIn * IN,
                "door_width_cm", doorWIn * IN, "door_height_cm", doorHIn * IN,
                "max_payload_kg", payloadLb * LB,
                "front_support_cm", kingpinIn != null ? (Object) (kingpinIn * IN) : null,
                "rear_support_cm", axleIn != null ? (Object) (axleIn * IN) : null,
                "axle_count", axles, "note", note);
    }

    /** A preset entered in centimetres and kilograms. */
    private static Map<String, Object> metric(String key, String label, double length, double width, double height,
                                              double doorW, double doorH, double payloadKg, Double kingpin,
                                              Double axle, Long axles, String note) {
        return row(
                "key", key, "label", label, "native_units", "metric",
                "length_cm", length, "width_cm", width, "height_cm", height,
                "door_width_cm", doorW, "door_height_cm", doorH,
                "max_payload_kg", payloadKg,
                "front_support_cm", kingpin, "rear_support_cm", axle, "axle_count", axles, "note", note);
    }

    public static final List<Map<String, Object>> TRAILER_PRESETS = table(List.of(
            us("dry_van_53", "53 ft dry van", 630, 99, 108, 98, 106, 45000, 36L, 516L, 2L,
                    "Swing doors. Tandem position slides; the rear support is a typical setting."),
            us("dry_van_48", "48 ft dry van", 570, 99, 108, 98, 106, 45000, 36L, 468L, 2L, ""),
            us("pup_28", "28 ft pup trailer", 328, 99, 106, 94, 104, 22500, 36L, 282L, 1L,
                    "Roll-up door opening is lower and narrower than the inside."),
            us("reefer_53", "53 ft refrigerated trailer", 624, 97, 103, 96, 100, 43500, 36L, 516L, 2L,
                    "Insulation and the air chute reduce inside width and height."),
            us("straight_truck_26", "Straight truck (26 ft)", 312, 96, 96, 90, 88, 10000, null, null, 2L,
                    "Roll-up door."),
            us("box_truck_16", "Box truck (16 ft)", 192, 92, 84, 87, 78, 6000, null, null, 2L, ""),
            metric("cargo_van", "Cargo van", 420, 175, 190, 155, 180, 1200, null, null, 2L, ""),
            metric("container_20", "20 ft shipping container", 589.8, 235.2, 239.3, 234.0, 228.0, 28200, null, null,
                    null, ""),
            metric("container_40", "40 ft shipping container", 1203.2, 235.2, 239.3, 234.0, 228.0, 26700, null, null,
                    null, ""),
            metric("container_40hc", "40 ft high-cube container", 1203.2, 235.2, 269.8, 234.0, 258.5, 26500, null,
                    null, null, ""),
            metric("eu_semi_136", "13.6 m European semi-trailer", 1360, 245, 270, 245, 265, 24000, 160.0, 930.0, 3L,
                    "")));

    public static final List<String> PRESET_KEYS = keys(TRAILER_PRESETS);

    public static final Map<String, Map<String, Object>> PRESETS_BY_KEY = byKey(TRAILER_PRESETS);

    private static Map<String, Object> freight(String key, String label, String rotation, boolean stackable,
                                               String description) {
        return row("key", key, "label", label, "defaults", row("rotation", rotation, "stackable", stackable),
                "description", description);
    }

    public static final List<Map<String, Object>> FREIGHT_TYPES = table(List.of(
            freight("carton", "Carton", "any", true, "Standard carton. May be turned any way unless restricted."),
            freight("pallet", "Pallet", "upright", true, "Palletised goods. Kept upright; may be turned on the floor."),
            freight("crate", "Crate", "upright", true, "Rigid crate. Kept upright."),
            freight("long", "Long item", "any", true,
                    "Pipes, lumber, profiles. Laid lengthwise along the trailer, never stood on end."),
            freight("appliance", "Appliance", "upright", false, "Kept upright. Not stacked unless you allow it."),
            freight("furniture", "Furniture", "upright", false, "Kept upright. Not stacked unless you allow it."),
            freight("irregular", "Irregular (bounding box)", "upright", false,
                    "Planned by the outer box you enter. Nothing is ever placed on top.")));

    public static final List<Map<String, Object>> ROTATIONS = table(List.of(
            row("key", "any", "label", "Any side up"),
            row("key", "upright", "label", "This side up"),
            row("key", "fixed", "label", "Do not turn")));

    private static Map<String, Object> mode(String key, String label, String description) {
        return row("key", key, "label", label, "description", description);
    }

    public static final List<Map<String, Object>> MODES = table(List.of(
            mode("balanced", "Balanced overall",
                    "Weighs freight loaded, priority, compactness, weight balance, stability and unloading order."),
            mode("max_volume", "Maximum volume",
                    "Loads the most volume; among equal plans, the shortest load."),
            mode("max_items", "Maximum item count",
                    "Loads the most units, starting with the smallest freight."),
            mode("max_priority", "Maximum priority",
                    "Finishes each priority level before starting the next and keeps payload for it."),
            mode("min_length", "Minimum trailer length",
                    "Loads everything in the fewest floor metres by standing freight tall and tight."),
            mode("weight_balance", "Balanced weight",
                    "Evens out left and right and moves the centre of gravity toward its target."),
            mode("delivery_stop", "Delivery stop order",
                    "Loads the last stop first and never boxes in freight that comes off earlier."),
            mode("max_orders", "Most complete orders",
                    "Gets as many whole orders on the trailer as it can, before filling up with parts of others."),
            mode("fast_loading", "Fastest loading (estimate)",
                    "Among plans that load the same freight, the one estimated to take the least time to load.")));

    private static List<String> keys(List<Map<String, Object>> rows) {
        List<String> out = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            out.add((String) r.get("key"));
        }
        return Collections.unmodifiableList(out);
    }

    private static Map<String, Map<String, Object>> byKey(List<Map<String, Object>> rows) {
        Map<String, Map<String, Object>> out = new LinkedHashMap<>();
        for (Map<String, Object> r : rows) {
            out.put((String) r.get("key"), r);
        }
        return Collections.unmodifiableMap(out);
    }
}
