import Foundation

/**
 * What the drawing classes of the Truck section decide and say beside `TruckModel` and
 * `ResultsModel`: which controls there are, when they can be used, their words, and what they
 * change. Each function names the Java method it comes from.
 */
public enum TruckLogic {

    /** A figure with its name, and what may go with it: a note and a mood. */
    public final class Fact {
        public let name: String
        public let value: String
        public let note: String?
        public let tone: Tone?

        public init(_ name: String, _ value: String, _ note: String?, _ tone: Tone?) {
            self.name = name
            self.value = value
            self.note = note
            self.tone = tone
        }
    }

    // ------------------------------------------------------------------ LeftPanel

    /** What a screen reader says of the number of a step. (Java: `LeftPanel.step`.) */
    public static func stepText(_ n: Int, _ done: Bool) -> String {
        return done ? "Step " + jStr(n) + ", done" : "Step " + jStr(n)
    }

    /** The place of a truck in the loading order, shown when several trucks are planned. (Java: `LeftPanel.truckRow`.) */
    public static func positionText(_ index: Int) -> String {
        return "#" + jStr(index + 1)
    }

    /** The name of the menu button of a truck. (Java: `LeftPanel.truckRow`.) */
    public static func truckMenuLabel(_ truck: PyDict) -> String {
        return "Actions for " + Docs.str(truck, "name", "")
    }

    /** "Load earlier" and "Load later" are in the menu only when there are several trucks. (Java: `LeftPanel.truckRow`.) */
    public static func showsMoves(_ total: Int) -> Bool {
        return total > 1
    }

    public static func canLoadEarlier(_ index: Int) -> Bool {
        return index != 0
    }

    public static func canLoadLater(_ index: Int, _ total: Int) -> Bool {
        return index != total - 1
    }

    /** The truck with the name typed, to hand to `Store.updateTruck`; null when nothing changes. (Java: `LeftPanel.rename`.) */
    public static func renamed(_ typed: String?, _ truck: PyDict, _ trucks: JList<PyDict>) -> PyDict? {
        guard let name = TruckModel.renameTo(typed, truck, trucks) else {
            return nil
        }
        return Docs.with(truck, "name", name)
    }

    /** The figures of the selected truck. (Java: `LeftPanel.truckSummary`.) */
    public static func truckFacts(_ truck: PyDict, _ usableVolumeM3: Double?, _ lengthUnit: String, _ weightUnit: String) throws -> JList<Fact> {
        let out = JList<Fact>()
        out.add(Fact("Inside L × W × H", try TruckModel.dimsText(truck, lengthUnit), nil, nil))
        out.add(Fact("Payload", try TruckModel.payloadText(truck, weightUnit), nil, nil))
        out.add(Fact("Door W × H", try TruckModel.doorText(truck, lengthUnit), nil, nil))
        if usableVolumeM3 != nil {
            out.add(Fact("Usable volume", Units.formatVolume(usableVolumeM3, lengthUnit), nil, nil))
        }
        if let builtIn = try TruckModel.builtInText(truck) {
            out.add(Fact("Built in", builtIn, nil, nil))
        }
        return out
    }

    /** Is `TruckModel.unverifiedNotice` shown? (Java: `LeftPanel.truckSummary`.) */
    public static func showsUnverifiedNotice(_ truck: PyDict) -> Bool {
        return !Docs.bool(truck, "verified")
    }

    public static let TRUCK_PROBLEMS_TITLE: String = "This truck cannot be used yet"

    /** The messages of the problems of a truck. (Java: `LeftPanel.truckProblems`, `TruckEditor.refresh`.) */
    public static func messages(_ problems: JList<PyDict>) -> JList<String> {
        let out = JList<String>()
        for p in problems {
            out.add(Docs.str(p, "message", ""))
        }
        return out
    }

    /** The figures of the freight. (Java: `LeftPanel.freight`.) */
    public static func freightFacts(_ lines: JList<PyDict>, _ lengthUnit: String, _ weightUnit: String) throws -> JList<Fact> {
        let totals: Project.FreightTotals = Project.freightTotals(lines)
        let out = JList<Fact>()
        out.add(Fact("Records", Format.count(totals.records), nil, nil))
        out.add(Fact("Units", Format.count(totals.units), nil, nil))
        out.add(Fact("Volume", Units.formatVolume(totals.volumeM3, lengthUnit), nil, nil))
        out.add(Fact("Known weight", try TruckModel.knownWeightText(totals, weightUnit), nil, nil))
        if totals.missingWeightRecords > 0 {
            out.add(Fact("Weight unknown", Format.plural(totals.missingWeightRecords, "record"), nil, nil))
        }
        return out
    }

    /** The mood of "3 records need attention": red as soon as one has an error. (Java: `LeftPanel.freight`.) */
    public static func attentionTone(_ errors: Int) -> Tone {
        return errors > 0 ? Tone.DANGER : Tone.WARNING
    }

    // ------------------------------------------------------------------ OptimizeAction

    /** Freight that stands on pallets is loaded as pallets: then the plan by pallet is the main button. (Java: `OptimizeAction.buttons`.) */
    public static func plansByPallet(_ loadedPallets: Int) -> Bool {
        return loadedPallets > 0
    }

    /** Can "Plan the Load by Pallet" be used? (Java: `OptimizeAction.buttons`.) */
    public static func canPlanByPallet(_ trucks: JList<PyDict>) -> Bool {
        return !trucks.isEmpty()
    }

    public static let PLAN_BY_PALLET: String = "Plan the Load by Pallet"

    /** The words of the button that plans box by box; it can be used while `TruckModel.blocker` is null. (Java: `OptimizeAction.buttons`.) */
    public static func optimizeText(_ loadedPallets: Int) -> String {
        return loadedPallets > 0 ? "Plan box by box instead (ignores the pallets)" : "Optimize Load"
    }

    public static let JOB_ERROR_TITLE: String = "The optimization did not finish"

    /** Is the error of the last optimization shown? Not while another one runs. (Java: constructor of `OptimizeAction`.) */
    public static func showsJobError(_ jobError: String?, _ running: Bool) -> Bool {
        guard let e = jobError else {
            return false
        }
        return !e.isEmpty && !running
    }

    /** How far the optimization is, from 0 to 1. (Java: `OptimizeAction.show`.) */
    public static func jobProgress(_ status: PyDict?) -> Double {
        return Docs.num(status, "progress", 0.0)
    }

    /** Can the optimization be stopped: it has begun and is not being stopped already. (Java: `OptimizeAction.show`.) */
    public static func canCancel(_ cancelling: Bool, _ jobId: String) -> Bool {
        return !cancelling && !jobId.isEmpty
    }

    // ------------------------------------------------------------------ OptimizeStep

    public static let TARGET_TIP: String = "A target, not a guarantee: the first loading strategy always runs to the end"
    public static let MULTI_TEXT: String = "The trucks of step 1 are filled in the order listed, each with what the earlier ones left."

    /** The trucks that can be added automatically; "Choose…" goes first while none of them is chosen. (Java: `OptimizeStep.multiOptions`.) */
    public static func autoTruckChoices(_ settings: PyDict?, _ trucks: JList<PyDict>) -> JList<TruckModel.Choice> {
        let out = JList<TruckModel.Choice>()
        if !(TruckModel.autoTruckKnown(settings, trucks)) {
            out.add(TruckModel.Choice("", "Choose…"))
        }
        for t in trucks {
            out.add(TruckModel.Choice(Docs.str(t, "id", ""), Docs.str(t, "name", "")))
        }
        return out
    }

    /** What choosing the truck to add changes; the empty choice is none. (Java: `OptimizeStep.multiOptions`.) */
    public static func autoTruckPatch(_ id: String) -> PyDict {
        let value: Any? = id.isEmpty ? nil : id
        return Docs.of("auto_truck_id", value)
    }

    /** What the field "Max trucks" changes; null when it was emptied: then nothing is stored. (Java: `OptimizeStep.multiOptions`.) */
    public static func maxTrucksPatch(_ v: Double?) -> PyDict? {
        guard let n = v else {
            return nil
        }
        return Docs.of("max_trucks", n)
    }

    /** The objectives on offer. (Java: `OptimizeStep.advancedSettings`.) */
    public static func objectiveChoices(_ boot: PyDict?) throws -> JList<TruckModel.Choice> {
        let out = JList<TruckModel.Choice>()
        for o in try Docs.maps(boot, "objectives") {
            out.add(TruckModel.Choice(Docs.str(o, "key", ""), Docs.str(o, "label", "")))
        }
        return out
    }

    /** The words under the chosen objective, or null. (Java: `OptimizeStep.advancedSettings`.) */
    public static func objectiveHint(_ boot: PyDict?, _ settings: PyDict?) throws -> String? {
        var hint: String? = nil
        for o in try Docs.maps(boot, "objectives") {
            if Docs.same(o.get("key"), settings?.get("objective")) {
                hint = Docs.str(o, "description")
            }
        }
        return hint
    }

    /** The slider of the support goes from 50 to 100 percent in steps of 5. (Java: `OptimizeStep.advancedSettings`.) */
    public static let SUPPORT_MIN: Double = 50
    public static let SUPPORT_MAX: Double = 100
    public static let SUPPORT_STEP: Double = 5

    public static func minSupportPatch(_ percent: Double) -> PyDict {
        return Docs.of("min_support", percent / 100)
    }

    /** The text in place of the stacking rules when the freight has no categories and there is no rule; null otherwise. (Java: `OptimizeStep.stackRules`.) */
    public static func noRulesText(_ rules: JList<PyDict>, _ categories: JList<String>) -> String? {
        if categories.isEmpty() && rules.isEmpty() {
            return "The freight has no categories. Fill the Category column to use these rules."
        }
        return nil
    }

    /** The two choices of a rule, and which of them it has. (Java: `OptimizeStep.ruleCard`.) */
    public static let RULE_CHOICES: JList<TruckModel.Choice> = JList<TruckModel.Choice>.of(
        TruckModel.Choice("no", "must not stand on"),
        TruckModel.Choice("yes", "may stand on"))

    public static func ruleChoice(_ rule: PyDict) -> String {
        return Docs.bool(rule, "allowed") ? "yes" : "no"
    }

    // ------------------------------------------------------------------ the number fields (UnitField)

    /** What the number of a field is, and what it is stored in. (Java: `UnitField.Quantity`.) */
    public enum Quantity {
        /** Stored in centimetres. */
        case LENGTH
        /** Stored in kilograms. */
        case WEIGHT
        /** Stored in kilograms per square metre. */
        case FLOOR
        /** A number without a unit. */
        case PLAIN
    }

    /** One number field of a form: what it edits and what it accepts. (Java: the calls of `UnitField` in the forms.) */
    public final class NumberField {
        public let key: String
        public let label: String
        public let quantity: Quantity
        /** An empty field is an error and is not reported. */
        public let required: Bool
        /** The smallest number allowed, in the unit shown. */
        public let min: Double?
        /** Only whole numbers. */
        public let integer: Bool
        public let placeholder: String?
        /** The field is empty while the stored value is zero. */
        public let zeroIsEmpty: Bool
        /** Emptying the field stores zero instead of nothing. */
        public let emptyIsZero: Bool

        public init(_ key: String, _ label: String, _ quantity: Quantity, _ required: Bool, _ min: Double?, _ integer: Bool,
                    _ placeholder: String?, _ zeroIsEmpty: Bool, _ emptyIsZero: Bool) {
            self.key = key
            self.label = label
            self.quantity = quantity
            self.required = required
            self.min = min
            self.integer = integer
            self.placeholder = placeholder
            self.zeroIsEmpty = zeroIsEmpty
            self.emptyIsZero = emptyIsZero
        }
    }

    /** The unit written in a field. (Java: `UnitField.unitNow`.) */
    public static func unitText(_ quantity: Quantity, _ lengthUnit: String, _ weightUnit: String) -> String {
        switch quantity {
        case .LENGTH:
            return lengthUnit
        case .WEIGHT:
            return weightUnit
        case .FLOOR:
            return Units.floorLoadUnit(weightUnit)
        case .PLAIN:
            return ""
        }
    }

    /** A stored value as a field shows it. (Java: `UnitField.show`.) */
    public static func numberText(_ v: Double?, _ quantity: Quantity, _ lengthUnit: String, _ weightUnit: String) throws -> String {
        guard let n = v else {
            return ""
        }
        switch quantity {
        case .LENGTH:
            return try Units.lengthInput(n, lengthUnit)
        case .WEIGHT:
            return try Units.weightInput(n, weightUnit)
        case .FLOOR:
            return Units.tidy(Units.fromKgM2(n, weightUnit), 1)
        case .PLAIN:
            return Units.tidy(n)
        }
    }

    /** A typed number as it is stored. (Java: `UnitField.stored`.) */
    public static func storedNumber(_ n: Double, _ quantity: Quantity, _ lengthUnit: String, _ weightUnit: String) throws -> Double {
        switch quantity {
        case .LENGTH:
            return try Units.toCm(n, lengthUnit)
        case .WEIGHT:
            return try Units.toKg(n, weightUnit)
        case .FLOOR:
            return Units.toKgM2(n, weightUnit)
        case .PLAIN:
            return n
        }
    }

    /** What typing into a number field does: what is wrong with the text (or null), and whether a new value (null: emptied) is stored. */
    public final class Typed {
        public let problem: String?
        public let changed: Bool
        public let value: Double?

        public init(_ problem: String?, _ changed: Bool, _ value: Double?) {
            self.problem = problem
            self.changed = changed
            self.value = value
        }
    }

    /**
     * What a text typed into a number field means. `value` is the stored value the field shows:
     * a text that reads the same as it changes nothing, so that opening a form and saving it
     * never rewrites numbers through a conversion. (Java: `UnitField.commit`.)
     */
    public static func typed(_ field: NumberField, _ raw: String?, _ value: Double?, _ lengthUnit: String, _ weightUnit: String) throws -> Typed {
        let trimmed: String = Js.trim(raw ?? "")
        if trimmed.isEmpty {
            return field.required ? Typed("Required", false, nil) : Typed(nil, true, nil)
        }
        guard let n = Units.parseNumber(raw) else {
            return Typed("Not a number", false, nil)
        }
        if field.integer && n != jRint(n) {
            return Typed("Whole number", false, nil)
        }
        if let least = field.min, n < least {
            return Typed(least == 0 ? "Cannot be negative" : "At least " + Js.str(least), false, nil)
        }
        if field.quantity != Quantity.PLAIN && field.required && n <= 0 {
            return Typed("Must be greater than 0", false, nil)
        }
        let shown: String = try numberText(value, field.quantity, lengthUnit, weightUnit)
        if trimmed == shown {
            return Typed(nil, false, nil)
        }
        return Typed(nil, true, try storedNumber(n, field.quantity, lengthUnit, weightUnit))
    }

    /** The value of a document a field shows. (Java: `TruckEditor.refresh`, `StructuresEditor.Row.sync`.) */
    public static func fieldValue(_ field: NumberField, _ doc: PyDict?) -> Double? {
        return field.zeroIsEmpty ? TruckModel.sizeOrNull(doc, field.key) : Docs.num(doc, field.key)
    }

    /** What a field changes in its document. (Java: the `onChange` of the fields of `TruckEditor` and `StructuresEditor`.) */
    public static func fieldPatch(_ field: NumberField, _ v: Double?) -> PyDict {
        if field.emptyIsZero {
            let value: Any = TruckModel.orZero(v)
            return Docs.of(field.key, value)
        }
        return Docs.of(field.key, v)
    }

    /** A size that must be given: the field is empty while it is zero, and emptying it stores zero. (Java: `TruckEditor.size`.) */
    private static func size(_ key: String, _ label: String) -> NumberField {
        return NumberField(key, label, Quantity.LENGTH, true, nil, false, nil, true, true)
    }

    /** A value that may be left open: emptying the field stores nothing. (Java: `TruckEditor.open`.) */
    private static func open(_ key: String, _ label: String, _ quantity: Quantity, _ min: Double?, _ integer: Bool, _ placeholder: String) -> NumberField {
        return NumberField(key, label, quantity, false, min, integer, placeholder, false, false)
    }

    /** A clearance or a place: emptying the field stores zero. (Java: `TruckEditor.clearance`.) */
    private static func clearance(_ key: String, _ label: String) -> NumberField {
        return NumberField(key, label, Quantity.LENGTH, false, 0.0, false, nil, false, true)
    }

    // ------------------------------------------------------------------ the number fields of step 3

    /** The number fields of step 3 of the left panel. (Java: `OptimizeStep.multiOptions`, `OptimizeStep.advancedSettings`.) */
    public static let MAX_TRUCKS: NumberField =
        NumberField("max_trucks", "Max trucks", Quantity.PLAIN, true, 1.0, true, nil, false, false)
    /** Its placeholder is `TruckModel.timeLimitPlaceholder`. */
    public static let TIME_LIMIT: NumberField =
        NumberField("time_limit_s", "Time limit per truck (seconds)", Quantity.PLAIN, false, 1.0, false, nil, false, false)
    public static let REACH_LIMIT: NumberField =
        open("reach_limit_cm", "Reach limit over freight", Quantity.LENGTH, 0.0, false, "not limited")
    public static let WEIGHT_GUARD: NumberField =
        open("weight_guard_ratio", "Weight guard (times heavier than what is below)", Quantity.PLAIN, 1.0, false, "off")

    // ------------------------------------------------------------------ TruckEditor

    /** The fields of the section "Loading space". (Java: `TruckEditor.build`.) */
    public static let SPACE_FIELDS: JList<NumberField> = JList<NumberField>.of(
        size("length_cm", "Inside length"),
        size("width_cm", "Inside width"),
        size("height_cm", "Inside height"),
        open("max_payload_kg", "Maximum payload", Quantity.WEIGHT, 0.0, false, "not limited"),
        open("door_width_cm", "Door opening width", Quantity.LENGTH, 0.0, false, "as the inside"),
        open("door_height_cm", "Door opening height", Quantity.LENGTH, 0.0, false, "as the inside"),
        clearance("clearance_top_cm", "Keep free under the roof"),
        clearance("clearance_rear_cm", "Keep free at the doors"))

    /** The fields of the section "Axles and supports". (Java: `TruckEditor.build`.) */
    public static let AXLE_FIELDS: JList<NumberField> = JList<NumberField>.of(
        open("front_support_cm", "Front support (kingpin / front axle) from front wall", Quantity.LENGTH, nil, false, "not set"),
        open("rear_support_cm", "Rear axle group from front wall", Quantity.LENGTH, nil, false, "not set"),
        open("axle_count", "Number of axles", Quantity.PLAIN, 0.0, true, "not set"),
        open("max_front_kg", "Maximum weight on the front support", Quantity.WEIGHT, 0.0, false, "not limited"),
        open("max_rear_kg", "Maximum weight on the rear axles", Quantity.WEIGHT, 0.0, false, "not limited"),
        open("floor_limit_kg_m2", "Floor load limit", Quantity.FLOOR, 0.0, false, "not limited"))

    /** The backend is asked about the draft once it has been left alone for this long; only the latest answer counts. (Java: `TruckEditor.check`.) */
    public static let CHECK_DELAY_MS: Int = 300

    /** Is a truck made that does not exist yet? (Java: constructor of `TruckEditor`.) */
    public static func isNewTruck(_ id: String?) -> Bool {
        return id == "new"
    }

    /** The draft the editor begins with: the truck itself, or a new "Custom truck". (Java: constructor of `TruckEditor`.) */
    public static func firstDraft(_ id: String?, _ trucks: JList<PyDict>) throws -> PyDict {
        if let original = Docs.byKey(trucks, "id", id) {
            return original
        }
        return try Project.truckFrom(nil, "Custom truck", TruckModel.names(trucks), nil)
    }

    /** The problems when the check itself failed. (Java: `TruckEditor.check`.) */
    public static func failedCheck(_ message: String) -> JList<PyDict> {
        return JList<PyDict>.of(Docs.of("field", nil, "message", message))
    }

    /** Is the warning about the dimensions of a preset shown? (Java: `TruckEditor.refresh`.) */
    public static func showsPresetWarning(_ draft: PyDict) -> Bool {
        guard let preset = jValue(draft.get("preset")) as? String else {
            return false
        }
        return !Docs.bool(draft, "verified") && !preset.isEmpty
    }

    /** The usable volume beside the buttons; null while it is not known or the truck has problems. (Java: `TruckEditor.refresh`.) */
    public static func editorVolumeText(_ volumeM3: Double?, _ problems: JList<PyDict>, _ lengthUnit: String) -> String? {
        guard let v = volumeM3, problems.isEmpty() else {
            return nil
        }
        return TruckModel.usableVolumeText(v, lengthUnit)
    }

    /** The words of the button that saves the truck. (Java: `TruckEditor.build`.) */
    public static func saveText(_ isNew: Bool) -> String {
        return isNew ? "Add truck" : "Save changes"
    }

    // ------------------------------------------------------------------ StructuresEditor

    public static let NO_STRUCTURES: String =
        "Nothing is built into the body. Add wheel wells, a refrigeration unit or an area to keep clear if this truck has them."

    /** Where a structure is and how large it is. (Java: constructor of `StructuresEditor.Row`.) */
    public static let STRUCTURE_FIELDS: JList<NumberField> = JList<NumberField>.of(
        clearance("x_cm", "From front wall"),
        clearance("y_cm", "From left wall"),
        clearance("z_cm", "Above floor"),
        size("length_cm", "Length"),
        size("width_cm", "Width"),
        size("height_cm", "Height"))

    public static let STRUCTURE_LOAD: NumberField =
        open("max_load_kg", "It carries at most", Quantity.WEIGHT, 0.0, false, "not limited")

    /** An area to keep clear carries nothing: it has no controls for the load. (Java: constructor of `StructuresEditor.Row`.) */
    public static func showsLoadControls(_ structure: PyDict) -> Bool {
        return Docs.str(structure, "kind") != "keep_clear"
    }

    /** The load limit and "It is part of the floor" are there only when freight may stand on the structure. (Java: constructor of `StructuresEditor.Row`.) */
    public static func showsLoadLimit(_ structure: PyDict) -> Bool {
        return showsLoadControls(structure) && Docs.bool(structure, "bears_load")
    }

    // ------------------------------------------------------------------ ResultsPanel

    /** Are there several plans? (Java: `ResultsPanel.several`.) */
    public static func several(_ project: PyDict?) throws -> Bool {
        return try Docs.list(project, "plans").size() > 1
    }

    /** The summary of a plan; an empty one when there is none. (Java: `ResultsPanel.summaryOf`.) */
    public static func summaryOf(_ plan: PyDict?) throws -> PyDict {
        return try Docs.map(plan, "summary") ?? PyDict()
    }

    public static let OUTDATED_TITLE: String = "Freight or truck changed — re-optimize"
    public static let OUTDATED_TEXT: String = "These figures describe the earlier data, not what is on the left now."
    public static let INVALID_TEXT: String = "This plan did not pass the checks. Do not load from it."

    /** Is the message of the last optimization shown? Not once the plan is outdated. (Java: `ResultsPanel.notices`.) */
    public static func showsJobMessage(_ jobMessage: String?, _ outdated: Bool) -> Bool {
        guard let m = jobMessage else {
            return false
        }
        return !m.isEmpty && !outdated
    }

    /** The volumes beside the cube utilization, in two lines. (Java: `ResultsPanel.summary`.) */
    public static func volumesText(_ summary: PyDict?, _ lengthUnit: String) -> String {
        let loaded: String = Units.formatVolume(Docs.num(summary, "loaded_volume_m3"), lengthUnit)
        let usable: String = Units.formatVolume(Docs.num(summary, "usable_volume_m3"), lengthUnit)
        return loaded + "\nof " + usable + " usable"
    }

    /** The section "Load". (Java: `ResultsPanel.summary`.) */
    public static func loadFacts(_ summary: PyDict?, _ lengthUnit: String, _ weightUnit: String) throws -> JList<Fact> {
        let out = JList<Fact>()
        let loaded: String = Format.count(Docs.num(summary, "loaded_units"))
        let total: String = Format.count(Docs.num(summary, "total_units"))
        out.add(Fact("Units loaded", loaded + " of " + total, nil, nil))
        let notLoaded: Double = Docs.num(summary, "unplaced_units", Double.nan)
        out.add(Fact("Units not loaded", Format.count(notLoaded), nil, notLoaded > 0 ? Tone.WARNING : nil))
        out.add(Fact("Loaded volume", Units.formatVolume(Docs.num(summary, "loaded_volume_m3"), lengthUnit), nil, nil))
        let part: Bool = ResultsModel.knownPartOnly(summary)
        out.add(Fact("Loaded weight", try ResultsModel.loadedWeightText(summary, weightUnit), part ? "(known part only)" : nil, nil))
        return out
    }

    /** The section "Remaining capacity". (Java: `ResultsPanel.summary`.) */
    public static func remainingFacts(_ summary: PyDict?, _ lengthUnit: String, _ weightUnit: String) throws -> JList<Fact> {
        let out = JList<Fact>()
        out.add(Fact("Volume", Units.formatVolume(Docs.num(summary, "remaining_volume_m3"), lengthUnit), nil, nil))
        out.add(Fact("Payload", try ResultsModel.remainingPayloadText(summary, weightUnit), nil, nil))
        out.add(Fact("Length at the doors", try Units.formatLength(Docs.num(summary, "remaining_length_cm"), lengthUnit), nil, nil))
        out.add(Fact("Load length", try Units.formatLength(Docs.num(summary, "load_length_cm"), lengthUnit), nil, nil))
        return out
    }

    /** Two shares of a whole, in percent. */
    public final class Split {
        public let label: String
        public let aLabel: String
        public let bLabel: String
        public let a: Double
        public let b: Double

        public init(_ label: String, _ aLabel: String, _ bLabel: String, _ a: Double, _ b: Double) {
            self.label = label
            self.aLabel = aLabel
            self.bLabel = bLabel
            self.a = a
            self.b = b
        }
    }

    /** The bars of the section "Weight distribution"; without any there is no such section. (Java: `ResultsPanel.summary`.) */
    public static func weightSplits(_ summary: PyDict?) throws -> JList<Split> {
        let out = JList<Split>()
        if let frontRear = try Docs.map(summary, "front_rear") {
            let front: Double = Docs.num(frontRear, "front_pct", Double.nan)
            let rear: Double = Docs.num(frontRear, "rear_pct", Double.nan)
            out.add(Split("Front / rear", "Front", "Rear", front, rear))
        }
        if let leftRight = try Docs.map(summary, "left_right") {
            let left: Double = Docs.num(leftRight, "left_pct", Double.nan)
            let right: Double = Docs.num(leftRight, "right_pct", Double.nan)
            out.add(Split("Left / right", "Left", "Right", left, right))
        }
        return out
    }

    /** The estimated weights on the supports, under the bars. (Java: `ResultsPanel.summary`.) */
    public static func axleFacts(_ summary: PyDict?, _ weightUnit: String) throws -> JList<Fact> {
        let out = JList<Fact>()
        guard let axles = try Docs.map(summary, "axle_estimate") else {
            return out
        }
        let front: String = try ResultsModel.axleText(Docs.num(axles, "front_kg"), Docs.num(axles, "front_limit_kg"), weightUnit)
        let rear: String = try ResultsModel.axleText(Docs.num(axles, "rear_kg"), Docs.num(axles, "rear_limit_kg"), weightUnit)
        out.add(Fact("On the front support (estimate)", front, nil, nil))
        out.add(Fact("On the rear axles (estimate)", rear, nil, nil))
        return out
    }

    /** The section "How it was found", under the statement of the result. (Java: `ResultsPanel.summary`.) */
    public static func runFacts(_ summary: PyDict?) -> JList<Fact> {
        let out = JList<Fact>()
        out.add(Fact("Runtime", Format.seconds(Docs.num(summary, "runtime_s")), nil, nil))
        out.add(Fact("Strategy", ResultsModel.strategyText(summary), nil, nil))
        out.add(Fact("Strategies tried", ResultsModel.strategiesTried(summary), nil, nil))
        return out
    }

    /** The notes of a plan, as texts. (Java: `ResultsPanel.summary`.) */
    public static func planNotes(_ plan: PyDict?) throws -> JList<String> {
        let out = JList<String>()
        for n in try Docs.list(plan, "notes") {
            out.add(jStr(jValue(n)))
        }
        return out
    }

    /** The pill beside the title of the freight that was not loaded. (Java: `ResultsPanel.unplaced`.) */
    public static func unplacedPill(_ total: Double) -> String {
        return total > 0 ? Format.plural(total, "unit") : "Everything is loaded"
    }

    public static func unplacedTone(_ total: Double) -> Tone {
        return total > 0 ? Tone.WARNING : Tone.SUCCESS
    }

    /** One truck in the overview of all trucks. */
    public final class TruckLoad {
        public let planId: String
        public let title: String
        public let truckName: String
        public let valid: Bool
        /** The cube utilization as a share, and in words. */
        public let utilization: Double?
        public let percent: String
        public let units: String
        public let current: Bool

        public init(_ planId: String, _ title: String, _ truckName: String, _ valid: Bool, _ utilization: Double?, _ percent: String,
                    _ units: String, _ current: Bool) {
            self.planId = planId
            self.title = title
            self.truckName = truckName
            self.valid = valid
            self.utilization = utilization
            self.percent = percent
            self.units = units
            self.current = current
        }
    }

    /** The figures over the list of all trucks. (Java: `ResultsPanel.multiOverview`.) */
    public static func fleetFacts(_ plans: JList<PyDict>, _ remaining: JList<PyDict>) throws -> JList<Fact> {
        let left: Double = try ResultsModel.leftBehind(remaining)
        let overall: Double? = try Project.overallUtilization(plans)
        let out = JList<Fact>()
        out.add(Fact("Trailer loads required", Format.count(plans.size()), nil, nil))
        out.add(Fact("Overall cube utilization", Format.percent(overall, 1), nil, nil))
        out.add(Fact("Units not loaded on any truck", Format.count(left), nil, left > 0 ? Tone.WARNING : nil))
        return out
    }

    /** The list of all trucks; empty when there are fewer than two plans: then the section is not there. (Java: `ResultsPanel.multiOverview`.) */
    public static func truckLoads(_ plans: JList<PyDict>, _ activePlan: PyDict?) throws -> JList<TruckLoad> {
        let out = JList<TruckLoad>()
        if plans.size() < 2 {
            return out
        }
        for p in plans {
            let sum: PyDict = try summaryOf(p)
            let number: String = Js.str(Docs.num(p, "load_number", Double.nan))
            let name: String = Docs.str(try Docs.map(p, "truck"), "name", "")
            let cube: Double? = Docs.num(sum, "cube_utilization")
            let units: String = Format.count(Docs.num(sum, "loaded_units")) + " units"
            let current: Bool = Docs.same(p.get("id"), activePlan?.get("id"))
            let valid: Bool = Docs.bool(p, "valid")
            out.add(TruckLoad(Docs.str(p, "id", ""), "Truck " + number, name, valid, cube, Format.percent(cube, 1), units, current))
        }
        return out
    }

    /** Can the plan be adjusted by hand? (Java: `ResultsPanel.adjust`.) */
    public static func canAdjust(_ running: Bool, _ outdated: Bool) -> Bool {
        return !running && !outdated
    }

    /** Can the loading instructions be printed: nothing else is being made, and something is loaded. (Java: `ResultsPanel.exports`.) */
    public static func canPrint(_ plan: PyDict?, _ busy: Bool) throws -> Bool {
        return try !busy && !Docs.list(plan, "placements").isEmpty()
    }

    /** The warning under the exports of a plan that did not pass the checks; null for a valid one. (Java: `ResultsPanel.exports`.) */
    public static func invalidExportNote(_ plan: PyDict?) -> String? {
        if Docs.bool(plan, "valid") {
            return nil
        }
        return "This plan is invalid. Exports ask for confirmation and stay marked as invalid."
    }

    // ------------------------------------------------------------------ UnplacedTable

    public static let UNPLACED_TITLES: JList<String> = JList<String>.of("SKU", "Description", "Qty left", "Size", "Weight", "Why")

    /** The cells of a row of the freight that was not loaded. (Java: `UnplacedTable.texts`.) */
    public static func unplacedTexts(_ row: ResultsModel.UnplacedRow) -> JList<String> {
        let sku: String = ResultsModel.skuText(row)
        return JList<String>.of(sku, row.description, Format.count(row.count), row.dims, row.weight, row.reason ?? "")
    }
}
