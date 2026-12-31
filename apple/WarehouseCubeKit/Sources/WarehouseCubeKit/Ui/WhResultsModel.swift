import Foundation

/** The figures and the words of the pallet results, apart from their controls. */
public enum WhResultsModel {

    /** A figure card: label, value, note, tone of the value, test identifier. */
    public final class Figure: Equatable {
        public let label: String
        public let value: String
        public let note: String?
        public let tone: Tone?
        public let tid: String?

        public init(_ label: String, _ value: String, _ note: String?, _ tone: Tone?, _ tid: String?) {
            self.label = label
            self.value = value
            self.note = note
            self.tone = tone
            self.tid = tid
        }

        public static func == (_ a: Figure, _ b: Figure) -> Bool {
            return a.label == b.label && a.value == b.value && a.note == b.note && a.tone == b.tone && a.tid == b.tid
        }
    }

    /** A line of the table of actual, loadable and forecast figures. */
    public final class Three: Equatable {
        public let label: String
        public let note: String?
        public let actual: String
        public let loadableNow: String
        public let forecastFinal: String

        public init(_ label: String, _ note: String?, _ actual: String, _ loadableNow: String, _ forecastFinal: String) {
            self.label = label
            self.note = note
            self.actual = actual
            self.loadableNow = loadableNow
            self.forecastFinal = forecastFinal
        }

        public static func == (_ a: Three, _ b: Three) -> Bool {
            return a.label == b.label && a.note == b.note && a.actual == b.actual && a.loadableNow == b.loadableNow
                    && a.forecastFinal == b.forecastFinal
        }
    }

    private static func three(_ label: String, _ value: PyDict?, _ format: (Double?) throws -> String, _ note: String?) throws -> Three {
        let actual: String = try format(Docs.num(value, "actual"))
        let loadable: String = try format(Docs.num(value, "loadable_now"))
        let forecast: String = try format(Docs.num(value, "forecast_final"))
        return Three(label, note, actual, loadable, forecast)
    }

    // PORT: helper. `Format.count(Docs.num(doc, key))`, which nearly every line below has.
    private static func count(_ doc: PyDict?, _ key: String) throws -> String {
        return try Format.count(Docs.num(doc, key))
    }

    /** The sentence that every box is accounted for. */
    public static func accounted(_ t: PyDict?) throws -> String {
        let boxes: String = try count(t, "boxes")
        let onPallets: String = try count(t, "on_pallets")
        let packed: String = try count(t, "packed_not_on_pallet")
        let inPacking: String = try count(t, "in_packing")
        let first: String = "Every box is accounted for: " + boxes + " on the manifest = " + onPallets
        return first + " on pallets + " + packed + " packed on no pallet + " + inPacking + " still in packing."
    }

    public static func packing(_ t: PyDict) throws -> JList<Figure> {
        let out = JList<Figure>()
        out.add(Figure("Boxes", try count(t, "boxes"), nil, nil, "res-boxes"))
        var share: String? = nil
        if Vals.truthy(t, "boxes") {
            let part: Double = try Vals.num(t, "packed") / Vals.num(t, "boxes")
            share = try Format.percent(part)
        }
        out.add(Figure("Packed", try count(t, "packed"), share, Tone.SUCCESS, nil))
        out.add(Figure("In Packing", try count(t, "in_packing"), nil, Vals.truthy(t, "in_packing") ? Tone.WARNING : nil, nil))
        let packed: String = try Vals.text(t.get("pallets_packed"))
        let inPacking: String = try Vals.text(t.get("pallets_in_packing"))
        out.add(Figure("Pallets", try count(t, "pallets"), packed + " packed · " + inPacking + " in packing", nil, "res-pallets"))
        out.add(Figure("Pallets loaded", try count(t, "pallets_loaded"), "confirmed by the loader",
                Vals.truthy(t, "pallets_loaded") ? Tone.SUCCESS : nil, "res-loaded"))
        out.add(Figure("Exceptions", try count(t, "pallets_exception"), nil, Vals.truthy(t, "pallets_exception") ? Tone.DANGER : nil, nil))
        return out
    }

    /** The warning about simulated pallets; null when there are none. */
    public static func simulated(_ t: PyDict) throws -> String? {
        if try Vals.num(t, "simulated_pallets") > 0 {
            let n: String = try Vals.text(t.get("simulated_pallets"))
            return n + " of the pallets are SIMULATED picking, not recorded pallets. "
                    + "Figures that include them describe a simulation."
        }
        return nil
    }

    public static func consolidation(_ c: PyDict) throws -> JList<Figure> {
        let out = JList<Figure>()
        let plans: String = try Vals.text(c.get("confirmed_plans"))
        let moved: String = try count(c, "boxes_transferred")
        out.add(Figure("Pallets eliminated (confirmed)", try count(c, "confirmed_eliminated"),
                plans + " consolidation(s) carried out · " + moved + " boxes moved",
                Vals.truthy(c, "confirmed_eliminated") ? Tone.SUCCESS : nil, nil))
        let open: String = try Vals.text(c.get("proposed_plans"))
        out.add(Figure("Pallets that would be eliminated (proposed)", try count(c, "proposed_eliminated"),
                open + " open plan(s) · not carried out", nil, nil))
        var note: String? = nil
        if Vals.truthy(c, "boxes_to_transfer") {
            note = try "about " + Vals.text(c.get("handling_minutes_estimate")) + " min by hand (assumption)"
        }
        out.add(Figure("Boxes still to transfer", try count(c, "boxes_to_transfer"), note, nil, nil))
        return out
    }

    public static func planPill(_ plan: PyDict) throws -> String {
        return try Vals.truthy(plan, "valid") ? "Approved plan, version " + Vals.text(plan.get("version")) : "FAILED validation"
    }

    public static func planMode(_ plan: PyDict) -> String {
        if Vals.has(plan, "mode", "by_truck") {
            return "Plan by Truck"
        }
        return "Plan by Packed Status" + (Vals.truthy(plan, "reserve") ? " with reserved space" : "")
    }

    public static func table(_ m: PyDict, _ lengthUnit: String) throws -> JList<Three> {
        let counted: (Double?) throws -> String = { n in try Format.count(n) }
        let volume: (Double?) throws -> String = { n in try Units.formatVolume(n, lengthUnit) }
        let share: (Double?) throws -> String = { n in try Format.percent(n, 1) }
        let out = JList<Three>()
        out.add(try three("Boxes", Docs.map(m, "boxes"), counted, nil))
        out.add(try three("Product volume", Docs.map(m, "product_volume_m3"), volume, "boxes only, each counted once"))
        out.add(try three("Product cube utilization", Docs.map(m, "product_cube"), share, "product volume ÷ usable trailer volume"))
        out.add(try three("Pallet outline cube utilization", Docs.map(m, "envelope_cube"), share,
                "pallet outlines ÷ usable trailer volume: includes the pallets themselves and the air inside their outlines"))
        return out
    }

    public static func trailer(_ m: PyDict, _ lengthUnit: String, _ weightUnit: String) throws -> JList<Figure> {
        let out = JList<Figure>()
        let placed: String = try Vals.text(m.get("placed_pallets")) + " of " + Vals.text(m.get("planned_pallets"))
        out.add(Figure("Pallets with a position", placed, nil, Vals.truthy(m, "unplaced_pallets") ? Tone.WARNING : nil, nil))
        out.add(Figure("Confirmed loaded", try count(m, "confirmed_loaded_now"),
                try count(m, "remaining_to_load_now") + " ready pallets still to load", Tone.SUCCESS, "res-confirmed"))
        out.add(Figure("Reserved positions", try count(m, "reserved_positions"), "forecast, not to be loaded yet", nil, nil))

        let unverified: Bool = Vals.truthy(m, "unverified_stacks")
        var stackNote: String = "all verified"
        if unverified {
            stackNote = try Vals.text(m.get("unverified_stacks")) + " UNVERIFIED"
        } else if Vals.truthy(m, "forecast_stacks") {
            stackNote = try Vals.text(m.get("forecast_stacks")) + " forecast"
        }
        out.add(Figure("Double stacks", try count(m, "stacks"), stackNote, unverified ? Tone.DANGER : nil, nil))
        out.add(Figure("Floor positions", try count(m, "floor_positions"),
                try Format.percent(Docs.num(m, "floor_utilization")) + " of the floor", nil, nil))
        out.add(Figure("Length left at the doors", try Units.formatLength(Docs.num(m, "remaining_length_cm"), lengthUnit),
                try Units.formatVolume(Docs.num(m, "remaining_volume_m3"), lengthUnit) + " free", nil, nil))

        if Vals.has(m, "weight_status", "known") {
            let payload: Double? = try Docs.num(m, "payload_utilization")
            let note: String = try payload != nil ? Format.percent(payload) + " of the payload" : "no payload limit entered"
            out.add(Figure("Weight", try Units.formatWeight(Docs.num(m, "loaded_weight_kg"), weightUnit), note, nil, nil))
        } else {
            out.add(Figure("Weight", "not verified", "some gross weights are not known", Tone.WARNING, nil))
        }
        out.add(Figure("Front / rear", try PlannerModel.balance(Docs.map(m, "front_rear"), "front_pct", "rear_pct"), nil, nil, nil))
        out.add(Figure("Left / right", try PlannerModel.balance(Docs.map(m, "left_right"), "left_pct", "right_pct"), nil, nil, nil))
        return out
    }

    public static func hasLeftOut(_ plan: PyDict) throws -> Bool {
        let unplaced: Bool = try !Docs.list(plan, "unplaced").isEmpty()
        let excluded: Bool = try !Docs.list(plan, "excluded").isEmpty()
        return unplaced || excluded
    }

    /** The pallets without a position: the label, then the words after it. */
    public static func leftOut(_ plan: PyDict) throws -> JList<JList<String>> {
        let out = JList<JList<String>>()
        for u in try Vals.rows(plan, "unplaced") {
            let reason: Any? = u.get("reason_text")
            let words: String = try reason == nil ? "no room" : Vals.text(reason)
            out.add(JList<String>.of(try Vals.str(u, "label"), ": " + words))
        }
        for u in try Vals.rows(plan, "excluded") {
            let reason: String = try Vals.str(u, "reason")
            out.add(JList<String>.of(try Vals.str(u, "label"), " (not planned): " + reason))
        }
        return out
    }

    /** "This project also has 2 box-by-box plans: their results are in the " — the link follows. */
    public static func boxPlans(_ n: Int) -> String {
        return "This project also has " + String(n) + " box-by-box plan" + (n == 1 ? "" : "s") + ": their results are in the "
    }
}
