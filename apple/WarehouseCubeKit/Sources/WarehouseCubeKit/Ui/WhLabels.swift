import Foundation

/** Words and colours shared by the pallet sections. No controls in here. (Java: `ui.wh.Labels`.) */
public enum WhLabels {

    /** Packing status of a line, an order or a pallet, in words. Keys: `in_packing`, `packed`. */
    public static let PACKING_LABEL: JMap<String, String> = ordered("in_packing", "In Packing", "packed", "Packed")

    /** Loading status of a pallet, in words. Keys: `not_ready`, `ready`, `assigned`, `loaded`, `exception`. */
    public static let LOADING_LABEL: JMap<String, String> = ordered(
            "not_ready", "Not Ready", "ready", "Ready to Load", "assigned", "Assigned", "loaded", "Loaded", "exception", "Exception")

    /** The mood a loading status is shown in. */
    public static let LOADING_TONE: JMap<String, Tone> = tones()

    private static func tones() -> JMap<String, Tone> {
        let m = JMap<String, Tone>()
        m.put("not_ready", Tone.NEUTRAL)
        m.put("ready", Tone.INFO)
        m.put("assigned", Tone.INFO)
        m.put("loaded", Tone.SUCCESS)
        m.put("exception", Tone.DANGER)
        return m
    }

    /**
     * What a unit of a plan is shown as: its kind (`loaded`, `ready`,
     * `in_packing`, `forecast`), or what it is when it is not an ordinary pallet
     * (`loose`, `consolidated`). `now` (may be null) is the kind the unit has
     * at this moment, when that differs from the kind the plan recorded.
     */
    public static func showKind(_ unit: PyDict, _ now: String?) throws -> String? {
        let kind: String? = try now ?? Docs.str(unit, "kind")
        if kind == "loaded" {
            return "loaded"
        }
        if Vals.truthy(unit.get("loose")) {
            return "loose"
        }
        if Vals.truthy(unit.get("consolidation")) {
            return "consolidated"
        }
        return kind
    }

    public static func showKind(_ unit: PyDict) throws -> String? {
        return try showKind(unit, nil)
    }

    /** Colours of pallets in the trailer. Each is named in the legend: colour is not the only cue. */
    public static let KIND_COLOR: JMap<String, String> = ordered(
            "loaded", "#2f9e6b", "ready", "#2f6fd6", "in_packing", "#e0932a", "forecast", "#8d97a6", "loose", "#8b5fbf", "consolidated", "#1c9aa0")

    public static let KIND_LABEL: JMap<String, String> = ordered(
            "loaded", "Loaded (confirmed)", "ready", "Packed, ready to load", "in_packing", "In packing (forecast)",
            "forecast", "Future pallet (forecast)", "loose", "Loose freight, on no pallet",
            "consolidated", "Consolidated pallet (confirm the transfers before loading)")

    /** Drawn see-through: freight that is not there yet in the form the plan shows. */
    public static let KIND_GLASS: JMap<String, Bool> = glass()

    private static func glass() -> JMap<String, Bool> {
        let m = JMap<String, Bool>()
        m.put("loaded", false)
        m.put("ready", false)
        m.put("in_packing", true)
        m.put("forecast", true)
        m.put("loose", false)
        m.put("consolidated", false)
        return m
    }

    // PORT: helper. Java's `KIND_LABEL.get(kind)` for a kind that may be null.
    static func kindLabel(_ kind: String?) -> String? {
        guard let k = kind else {
            return nil
        }
        return KIND_LABEL.get(k)
    }

    // PORT: helper. Java's `KIND_COLOR.get(kind)` for a kind that may be null.
    static func kindColor(_ kind: String?) -> String? {
        guard let k = kind else {
            return nil
        }
        return KIND_COLOR.get(k)
    }

    public static let DECK_COLOR = "#b08a5a"
    public static let UNVERIFIED = "#c2410c"

    /**
     * Colour and legend text of an airbag in the trailer: a bright colour no kind of pallet has, far from the blues, the
     * purple, the oranges and the tan of the freight in both themes; drawn solid, so that it is seen between the freight.
     */
    public static let AIRBAG_COLOR = "#b8f02a"
    public static let AIRBAG_LABEL = "Airbag"

    /** Where a pallet goes, in the loader's words and units. `lengthUnit` is the unit lengths are shown in. */
    public static func positionText(_ unit: PyDict, _ lengthUnit: String) throws -> String {
        let x: Double? = try Docs.num(unit, "x")
        let y: Double? = try Docs.num(unit, "y")
        if !Vals.truthy(unit.get("placed")) || x == nil || y == nil {
            return "No position"
        }
        let front: String = try Units.formatLength(x, lengthUnit)
        let left: String = try Units.formatLength(y, lengthUnit)
        let place: String = front + " from the front wall, " + left + " from the left wall"
        let on: Any? = unit.get("on")
        return Vals.truthy(on) ? "ON TOP OF " + jStr(on) + " (" + place + ")" : "On the floor, " + place
    }

    /** A gross weight for reading; a weight that is not known is said to be so. */
    public static func grossText(_ kg: Double?, _ weightUnit: String) throws -> String {
        return try kg == nil ? "not known" : Units.formatWeight(kg, weightUnit)
    }

    private static func ordered(_ kv: String...) -> JMap<String, String> {
        let m = JMap<String, String>()
        var i = 0
        while i + 1 < kv.count {
            m.put(kv[i], kv[i + 1])
            i += 2
        }
        return m
    }
}
