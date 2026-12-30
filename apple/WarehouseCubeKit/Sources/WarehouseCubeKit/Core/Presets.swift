import Foundation

/**
 * Reference data: trailer presets, freight types, optimization modes.
 *
 * Trailer presets are typical inside dimensions. Real equipment differs by manufacturer,
 * model year and options (liners, logistics posts, reefer units), so every value can be
 * edited after a preset is chosen.
 *
 * The tables cannot be changed; take a copy (`Py.deepCopy`) before editing an entry.
 */
// PORT: Java makes the tables unmodifiable. Here nothing stops a change: nobody may make one.
public enum Presets {

    public static let IN: Double = 2.54
    public static let LB: Double = 0.45359237

    private static func row(_ kv: Any?...) -> PyDict {
        let m = PyDict()
        var k = 0
        while k < kv.count {
            m.put(jValue(kv[k]) as! String, kv[k + 1])
            k += 2
        }
        return m
    }

    private static func table(_ rows: PyList) -> PyList {
        return PyList(rows)
    }

    /** A preset entered in inches and pounds. */
    private static func us(_ key: String, _ label: String, _ lengthIn: Int, _ widthIn: Int, _ heightIn: Int,
                           _ doorWIn: Int, _ doorHIn: Int, _ payloadLb: Int, _ kingpinIn: Int?, _ axleIn: Int?,
                           _ axles: Int?, _ note: String) -> PyDict {
        let lengthCm: Double = Double(lengthIn) * IN
        let widthCm: Double = Double(widthIn) * IN
        let heightCm: Double = Double(heightIn) * IN
        let doorWidthCm: Double = Double(doorWIn) * IN
        let doorHeightCm: Double = Double(doorHIn) * IN
        let payloadKg: Double = Double(payloadLb) * LB
        var frontSupport: Any? = nil
        if kingpinIn != nil {
            frontSupport = Double(kingpinIn!) * IN
        }
        var rearSupport: Any? = nil
        if axleIn != nil {
            rearSupport = Double(axleIn!) * IN
        }
        var axleCount: Any? = nil
        if axles != nil {
            axleCount = axles!
        }
        return row(
                "key", key, "label", label, "native_units", "imperial",
                "length_cm", lengthCm, "width_cm", widthCm, "height_cm", heightCm,
                "door_width_cm", doorWidthCm, "door_height_cm", doorHeightCm,
                "max_payload_kg", payloadKg,
                "front_support_cm", frontSupport,
                "rear_support_cm", rearSupport,
                "axle_count", axleCount, "note", note)
    }

    /** A preset entered in centimetres and kilograms. */
    private static func metric(_ key: String, _ label: String, _ length: Double, _ width: Double, _ height: Double,
                               _ doorW: Double, _ doorH: Double, _ payloadKg: Double, _ kingpin: Double?,
                               _ axle: Double?, _ axles: Int?, _ note: String) -> PyDict {
        var frontSupport: Any? = nil
        if kingpin != nil {
            frontSupport = kingpin!
        }
        var rearSupport: Any? = nil
        if axle != nil {
            rearSupport = axle!
        }
        var axleCount: Any? = nil
        if axles != nil {
            axleCount = axles!
        }
        return row(
                "key", key, "label", label, "native_units", "metric",
                "length_cm", length, "width_cm", width, "height_cm", height,
                "door_width_cm", doorW, "door_height_cm", doorH,
                "max_payload_kg", payloadKg,
                "front_support_cm", frontSupport, "rear_support_cm", rearSupport, "axle_count", axleCount, "note", note)
    }

    public static let TRAILER_PRESETS: PyList = {
        let rows = PyList()
        rows.add(us("dry_van_53", "53 ft dry van", 630, 99, 108, 98, 106, 45000, 36, 516, 2,
                "Swing doors. Tandem position slides; the rear support is a typical setting."))
        rows.add(us("dry_van_48", "48 ft dry van", 570, 99, 108, 98, 106, 45000, 36, 468, 2, ""))
        rows.add(us("pup_28", "28 ft pup trailer", 328, 99, 106, 94, 104, 22500, 36, 282, 1,
                "Roll-up door opening is lower and narrower than the inside."))
        rows.add(us("reefer_53", "53 ft refrigerated trailer", 624, 97, 103, 96, 100, 43500, 36, 516, 2,
                "Insulation and the air chute reduce inside width and height."))
        rows.add(us("straight_truck_26", "Straight truck (26 ft)", 312, 96, 96, 90, 88, 10000, nil, nil, 2,
                "Roll-up door."))
        rows.add(us("box_truck_16", "Box truck (16 ft)", 192, 92, 84, 87, 78, 6000, nil, nil, 2, ""))
        rows.add(metric("cargo_van", "Cargo van", 420.0, 175.0, 190.0, 155.0, 180.0, 1200.0, nil, nil, 2, ""))
        rows.add(metric("container_20", "20 ft shipping container", 589.8, 235.2, 239.3, 234.0, 228.0, 28200.0, nil, nil,
                nil, ""))
        rows.add(metric("container_40", "40 ft shipping container", 1203.2, 235.2, 239.3, 234.0, 228.0, 26700.0, nil, nil,
                nil, ""))
        rows.add(metric("container_40hc", "40 ft high-cube container", 1203.2, 235.2, 269.8, 234.0, 258.5, 26500.0, nil,
                nil, nil, ""))
        rows.add(metric("eu_semi_136", "13.6 m European semi-trailer", 1360.0, 245.0, 270.0, 245.0, 265.0, 24000.0, 160.0, 930.0, 3,
                ""))
        return table(rows)
    }()

    public static let PRESET_KEYS: JList<String> = keys(TRAILER_PRESETS)

    public static let PRESETS_BY_KEY: JMap<String, PyDict> = byKey(TRAILER_PRESETS)

    private static func freight(_ key: String, _ label: String, _ rotation: String, _ stackable: Bool,
                                _ description: String) -> PyDict {
        let defaults: PyDict = row("rotation", rotation, "stackable", stackable)
        return row("key", key, "label", label, "defaults", defaults,
                "description", description)
    }

    public static let FREIGHT_TYPES: PyList = {
        let rows = PyList()
        rows.add(freight("carton", "Carton", "any", true, "Standard carton. May be turned any way unless restricted."))
        rows.add(freight("pallet", "Pallet", "upright", true, "Palletised goods. Kept upright; may be turned on the floor."))
        rows.add(freight("crate", "Crate", "upright", true, "Rigid crate. Kept upright."))
        rows.add(freight("long", "Long item", "any", true,
                "Pipes, lumber, profiles. Laid lengthwise along the trailer, never stood on end."))
        rows.add(freight("appliance", "Appliance", "upright", false, "Kept upright. Not stacked unless you allow it."))
        rows.add(freight("furniture", "Furniture", "upright", false, "Kept upright. Not stacked unless you allow it."))
        rows.add(freight("irregular", "Irregular (bounding box)", "upright", false,
                "Planned by the outer box you enter. Nothing is ever placed on top."))
        return table(rows)
    }()

    public static let ROTATIONS: PyList = {
        let rows = PyList()
        rows.add(row("key", "any", "label", "Any side up"))
        rows.add(row("key", "upright", "label", "This side up"))
        rows.add(row("key", "fixed", "label", "Do not turn"))
        return table(rows)
    }()

    private static func mode(_ key: String, _ label: String, _ description: String) -> PyDict {
        return row("key", key, "label", label, "description", description)
    }

    public static let MODES: PyList = {
        let rows = PyList()
        rows.add(mode("balanced", "Balanced overall",
                "Weighs freight loaded, priority, compactness, weight balance, stability and unloading order."))
        rows.add(mode("max_volume", "Maximum volume",
                "Loads the most volume; among equal plans, the shortest load."))
        rows.add(mode("max_items", "Maximum item count",
                "Loads the most units, starting with the smallest freight."))
        rows.add(mode("max_priority", "Maximum priority",
                "Finishes each priority level before starting the next and keeps payload for it."))
        rows.add(mode("min_length", "Minimum trailer length",
                "Loads everything in the fewest floor metres by standing freight tall and tight."))
        rows.add(mode("weight_balance", "Balanced weight",
                "Evens out left and right and moves the centre of gravity toward its target."))
        rows.add(mode("delivery_stop", "Delivery stop order",
                "Loads the last stop first and never boxes in freight that comes off earlier."))
        rows.add(mode("max_orders", "Most complete orders",
                "Gets as many whole orders on the trailer as it can, before filling up with parts of others."))
        rows.add(mode("fast_loading", "Fastest loading (estimate)",
                "Among plans that load the same freight, the one estimated to take the least time to load."))
        return table(rows)
    }()

    private static func keys(_ rows: PyList) -> JList<String> {
        let out = JList<String>()
        for r in rows {
            // PORT: the rows are the ones made above, each a document with a text under "key"
            out.add((r as! PyDict).get("key") as! String)
        }
        return out
    }

    private static func byKey(_ rows: PyList) -> JMap<String, PyDict> {
        let out = JMap<String, PyDict>()
        for r in rows {
            // PORT: the rows are the ones made above, each a document with a text under "key"
            let doc = r as! PyDict
            out.put(doc.get("key") as! String, doc)
        }
        return out
    }
}
