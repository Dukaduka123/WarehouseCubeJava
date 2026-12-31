import Foundation

/**
 * What the left panel of the Truck section and the truck dialogs say and decide, apart from
 * how it is drawn: the texts, which step is done, the patches a control makes to the
 * settings, the checks of the truck form.
 */
public enum TruckModel {

    /** The warning that goes with a truck made from a preset until its dimensions are confirmed. */
    public static let UNVERIFIED_TEXT: String = "Typical preset dimensions — verify against your equipment"

    private static func text(_ v: Any?) -> Bool {
        guard let s = jValue(v) as? String else {
            return false
        }
        return !s.isEmpty
    }

    private static func settings(_ s: AppState) throws -> PyDict? {
        return try Docs.map(s.project, "settings")
    }

    // ------------------------------------------------------------------ step 1: truck

    /** Step 1 is done when there is a truck and the selected one has no problem. */
    public static func truckStepDone(_ s: AppState) throws -> Bool {
        let trucks: PyList = try Docs.list(s.project, "trucks")
        return !trucks.isEmpty() && s.truckProblems.isEmpty()
    }

    public static func multi(_ s: AppState) throws -> Bool {
        let planning: String? = Docs.str(try settings(s), "planning")
        return planning == "multi"
    }

    /** What clicking a truck in the list does, in words. */
    public static func rowTitle(_ multi: Bool) -> String {
        return multi ? "Show this truck" : "Use this truck"
    }

    /** The notice under a truck whose dimensions nobody confirmed. */
    public static func unverifiedNotice(_ truck: PyDict) -> String {
        return text(truck.get("preset")) ? UNVERIFIED_TEXT : "Dimensions not verified — measure your equipment and confirm"
    }

    public static func dimsText(_ truck: PyDict, _ lengthUnit: String) throws -> String {
        let l: Double? = Docs.num(truck, "length_cm")
        let w: Double? = Docs.num(truck, "width_cm")
        let h: Double? = Docs.num(truck, "height_cm")
        return try Units.formatDims(l, w, h, lengthUnit)
    }

    public static func payloadText(_ truck: PyDict, _ weightUnit: String) throws -> String {
        let payload: Double? = Docs.num(truck, "max_payload_kg")
        if payload == nil {
            return "not limited"
        }
        return try Units.formatWeight(payload, weightUnit)
    }

    /** The door opening; the inside size where no door size is set. */
    public static func doorText(_ truck: PyDict, _ lengthUnit: String) throws -> String {
        let doorWidth: Double? = Docs.num(truck, "door_width_cm")
        let doorHeight: Double? = Docs.num(truck, "door_height_cm")
        let width: Double? = Docs.num(truck, "width_cm")
        let height: Double? = Docs.num(truck, "height_cm")
        let w: String = try Units.formatLength(doorWidth ?? width, lengthUnit, false, nil)
        let h: String = try Units.formatLength(doorHeight ?? height, lengthUnit)
        return w + " × " + h
    }

    /** "2 structures", or null when nothing is built into the truck. */
    public static func builtInText(_ truck: PyDict) throws -> String? {
        let structures: PyList = try Docs.list(truck, "structures")
        let n: Int = structures.size()
        if n <= 0 {
            return nil
        }
        return Format.plural(Double(n), "structure")
    }

    /**
     * The name a truck gets when the rename field is committed, or null when nothing changes:
     * an empty name, the same name, and a name another truck has are ignored.
     */
    public static func renameTo(_ typed: String?, _ truck: PyDict, _ trucks: JList<PyDict>) -> String? {
        let name: String = Js.trim(typed ?? "")
        let now: String? = Docs.str(truck, "name")
        if name.isEmpty || name == now {
            return nil
        }
        if taken(name, truck, trucks) {
            return nil
        }
        return name
    }

    // PORT: helper. Does another truck of the list have this name? (The same loop in `renameTo` and `nameProblem` of the Java.)
    private static func taken(_ name: String, _ truck: PyDict, _ trucks: JList<PyDict>) -> Bool {
        for t in trucks {
            let itself: Bool = Docs.same(t.get("id"), truck.get("id"))
            let other: String? = Docs.str(t, "name")
            if !itself && name == other {
                return true
            }
        }
        return false
    }

    // ------------------------------------------------------------------ step 2: freight

    private static func lineIds(_ problems: JList<PyDict>, _ errorsOnly: Bool) throws -> PyList {
        let ids = PyList()
        for p in problems {
            if !errorsOnly || jEquals("error", p.get("severity")) {
                var id: Any? = jValue(p.get("line_id"))
                if Py.isNumber(id) {
                    id = try Py.f(id)
                }
                if !ids.contains(id) {
                    ids.add(id)
                }
            }
        }
        return ids
    }

    /** How many freight records have something to look at. */
    public static func attention(_ problems: JList<PyDict>) throws -> Int {
        return try lineIds(problems, false).size()
    }

    /** How many freight records have an error and cannot be planned. */
    public static func errors(_ problems: JList<PyDict>) throws -> Int {
        return try lineIds(problems, true).size()
    }

    /** Step 2 is done when there is freight and no record has an error. */
    public static func freightStepDone(_ s: AppState) throws -> Bool {
        let lines: PyList = try Docs.list(s.project, "lines")
        if lines.isEmpty() {
            return false
        }
        return try errors(s.lineProblems) == 0
    }

    public static func attentionText(_ attention: Int) -> String {
        let counted: String = Format.plural(Double(attention), "record")
        return counted + " need" + (attention == 1 ? "s" : "") + " attention"
    }

    public static func errorsText(_ errors: Int) -> String {
        let counted: String = Format.plural(Double(errors), "record")
        return counted + " with an error cannot be planned."
    }

    public static func importLabel(_ hasLines: Bool) -> String {
        return hasLines ? "Import another Excel file" : "Import Excel"
    }

    public static func viewFreightLabel(_ hasLines: Bool) -> String {
        return hasLines ? "View / edit freight" : "Enter freight by hand"
    }

    /** The file the freight came from, with its sheet; null when it is not known. */
    public static func importInfoText(_ info: PyDict?) -> String? {
        guard let i = info, text(i.get("filename")) else {
            return nil
        }
        let filename: String = Docs.str(i, "filename", "")
        if !text(i.get("sheet")) {
            return filename
        }
        let sheet: String = Docs.str(i, "sheet", "")
        return filename + " · " + sheet
    }

    public static func knownWeightText(_ totals: Project.FreightTotals, _ weightUnit: String) throws -> String {
        if totals.missingWeightRecords == totals.records {
            return "unknown"
        }
        return try Units.formatWeight(totals.knownWeightKg, weightUnit)
    }

    // ------------------------------------------------------------------ step 3: optimize

    /** Step 3 is done when plans exist and are those of the current trucks, freight and settings. */
    public static func optimizeStepDone(_ s: AppState) throws -> Bool {
        let plans: PyList = try Docs.list(s.project, "plans")
        return !plans.isEmpty() && !s.outdated
    }

    /** The search mode the settings name, as the backend describes it, or null. */
    public static func mode(_ s: AppState) throws -> PyDict? {
        let chosen: Any? = try settings(s)?.get("mode")
        return Docs.byKey(try Docs.maps(s.boot, "modes"), "key", chosen)
    }

    public static func targetText(_ mode: PyDict) throws -> String {
        let n: String = try number(mode.get("time_limit_s"))
        return "target " + n + " s"
    }

    /** The words of the empty time limit field: the limit of the chosen mode. */
    public static func timeLimitPlaceholder(_ mode: PyDict?) throws -> String {
        guard let m = mode else {
            return "mode default"
        }
        let n: String = try number(m.get("time_limit_s"))
        let label: String = Docs.str(m, "label") ?? "null"
        return n + " (" + label + ")"
    }

    private static func number(_ v: Any?) throws -> String {
        if Py.isNumber(v) {
            return Js.str(try Py.f(v))
        }
        return jStr(jValue(v))
    }

    public static func minSupportLabel(_ settings: PyDict?) -> String {
        let support: Double? = Docs.num(settings, "min_support")
        let percent: String = Format.percent(support)
        return "Minimum support under each unit: " + percent
    }

    /** The position of the support slider: whole percent. */
    public static func minSupportPercent(_ settings: PyDict?) -> Double {
        let support: Double = Docs.num(settings, "min_support", Double.nan)
        return Js.round(support * 100)
    }

    /** The truck type added automatically stays the chosen one, else becomes the first truck. */
    private static func autoTruck(_ settings: PyDict?, _ trucks: JList<PyDict>) -> Any? {
        if let chosen = jValue(settings?.get("auto_truck_id")) {
            return chosen
        }
        if trucks.isEmpty() {
            return nil
        }
        return jValue(trucks.get(0).get("id"))
    }

    /** What choosing "Several trucks" changes in the settings. */
    public static func planningMultiPatch(_ settings: PyDict?, _ trucks: JList<PyDict>) -> PyDict {
        let id: Any? = autoTruck(settings, trucks)
        return Docs.of("planning", "multi", "auto_truck_id", id)
    }

    /** What the switch for adding trucks automatically changes in the settings. */
    public static func autoAllocatePatch(_ on: Bool, _ settings: PyDict?, _ trucks: JList<PyDict>) -> PyDict {
        let id: Any? = autoTruck(settings, trucks)
        return Docs.of("auto_allocate", on, "auto_truck_id", id)
    }

    /** Is the truck type to add one of the trucks of the project? */
    public static func autoTruckKnown(_ settings: PyDict?, _ trucks: JList<PyDict>) -> Bool {
        let id: Any? = settings?.get("auto_truck_id")
        for t in trucks {
            if Docs.same(t.get("id"), id) {
                return true
            }
        }
        return false
    }

    /** The categories the freight uses, each once, sorted. */
    public static func categories(_ lines: JList<PyDict>) -> JList<String> {
        let seen = JTreeSet<String>({ (a: String, b: String) -> Int in jCompare(a, b) })
        for l in lines {
            let c: String = Js.trim(Docs.str(l, "category", ""))
            if !c.isEmpty {
                seen.add(c)
            }
        }
        return JList<String>(seen.items())
    }

    /** One choice of a category select: the stored value and the words shown. */
    public final class Choice {
        public let value: String
        public let label: String

        public init(_ value: String, _ label: String) {
            self.value = value
            self.label = label
        }

        public func equals(_ other: Choice?) -> Bool {
            guard let o = other else {
                return false
            }
            return value == o.value && label == o.label
        }
    }

    /** "Any category", a stored category the freight no longer has, then the categories of the freight. */
    public static func categoryChoices(_ value: String?, _ categories: JList<String>) -> JList<Choice> {
        let out = JList<Choice>()
        out.add(Choice("*", "Any category"))
        if let v = value, !v.isEmpty, v != "*", !categories.contains(v) {
            out.add(Choice(v, v))
        }
        for c in categories {
            out.add(Choice(c, c))
        }
        return out
    }

    /** A new rule: the second category must not stand on the first. */
    public static func newRule(_ categories: JList<String>) -> PyDict {
        let lower: String = categories.size() > 0 ? categories.get(0) : "*"
        let upper: String = categories.size() > 1 ? categories.get(1) : "*"
        return Docs.of("lower", lower, "upper", upper, "allowed", false)
    }

    public static func withRule(_ rules: JList<PyDict>, _ index: Int, _ key: String, _ value: Any?) -> JList<PyDict> {
        let out = JList<PyDict>()
        for k in 0..<rules.size() {
            if k == index {
                let changed: PyDict = Docs.with(rules.get(k), key, value)
                out.add(changed)
            } else {
                out.add(rules.get(k))
            }
        }
        return out
    }

    public static func withoutRule(_ rules: JList<PyDict>, _ index: Int) -> JList<PyDict> {
        let out = JList<PyDict>(rules)
        if index >= 0 && index < out.size() {
            out.removeAt(index)
        }
        return out
    }

    // ------------------------------------------------------------------ the optimize action

    /** The pallets of the project that have something on them. */
    public static func loadedPallets(_ s: AppState) throws -> Int {
        var n: Int = 0
        for p in try Docs.maps(s.project, "pallets") {
            let contents: PyList = try Docs.list(p, "contents")
            if !contents.isEmpty() {
                n += 1
            }
        }
        return n
    }

    public static func palletHint(_ pallets: Int) -> String {
        let counted: String = Format.plural(Double(pallets), "pallet")
        return counted + " in this project. The plan uses them, approved consolidations and freight that is on no pallet."
    }

    public static func jobTitle(_ cancelling: Bool) -> String {
        return cancelling ? "Stopping…" : "Optimizing…"
    }

    public static func jobStage(_ status: PyDict?) -> String {
        let stage: String = Docs.str(status, "stage", "")
        return stage.isEmpty ? "Starting…" : stage
    }

    public static func jobPercent(_ status: PyDict?) -> String {
        let progress: Double = Docs.num(status, "progress", 0.0)
        return Format.percent(progress)
    }

    /** The parts of "Best so far: 59.2% cube, 671 of 774 units (truck 2)": before, the figure, after. Null without a best plan. */
    public static func jobBest(_ status: PyDict?) throws -> JList<String>? {
        guard let best = try Docs.map(status, "best") else {
            return nil
        }
        let cube: Double? = Docs.num(best, "cube_utilization")
        let loaded: Double? = Docs.num(best, "loaded_units")
        let total: Double? = Docs.num(best, "total_units")
        let truck: Double? = Docs.num(best, "truck")
        let percent: String = Format.percent(cube, 1)
        let loadedText: String = Format.count(loaded)
        let totalText: String = Format.count(total)
        var after: String = " cube, " + loadedText + " of " + totalText + " units"
        if let t = truck, t > 1 {
            let n: String = Js.str(t)
            after += " (truck " + n + ")"
        }
        return JList<String>.of("Best so far: ", percent, after)
    }

    // ------------------------------------------------------------------ add truck dialog

    public static func cardPayloadText(_ truck: PyDict?, _ weightUnit: String) throws -> String {
        let payload: Double? = Docs.num(truck, "max_payload_kg")
        if payload == nil {
            return "Payload not set"
        }
        let weight: String = try Units.formatWeight(payload, weightUnit)
        return "Payload " + weight
    }

    /** A preset's truck as a template: never verified, whatever the preset says. */
    public static func presetTemplate(_ preset: PyDict?) throws -> PyDict {
        return Docs.with(try Docs.map(preset, "truck"), "verified", false)
    }

    public static func savedNote(_ saved: PyDict?) throws -> String? {
        let verified: Bool = Docs.bool(try Docs.map(saved, "truck"), "verified")
        return verified ? "Verified dimensions" : nil
    }

    // ------------------------------------------------------------------ structures

    /** What is known about a kind of structure, or null for a kind the interface does not know. */
    public static func kindInfo(_ key: String?) -> Structures.Kind? {
        for k in Structures.STRUCTURE_KINDS {
            if k.key == key {
                return k
            }
        }
        return nil
    }

    /** The kinds on offer: the backend's list, else the interface's own. */
    public static func structureKinds(_ boot: PyDict?) throws -> JList<Choice> {
        let out = JList<Choice>()
        if let given = jValue(boot?.get("structure_kinds")) {
            for k in try Py.maps(given) {
                // PORT: a kind without a key or words gives empty texts here, null in Java
                let key: String = Docs.str(k, "key", "")
                let label: String = Docs.str(k, "label", "")
                out.add(Choice(key, label))
            }
        } else {
            for k in Structures.STRUCTURE_KINDS {
                out.add(Choice(k.key, k.label))
            }
        }
        return out
    }

    /** A new structure of a kind in the front left corner on the floor, without a size. */
    public static func newStructure(_ kind: String) -> PyDict {
        let k: Structures.Kind? = kindInfo(kind)
        let bears: Bool = k?.bears ?? false
        let floor: Bool = k?.floor ?? false
        let m = PyDict()
        m.put("name", "")
        m.put("kind", kind)
        for key in JList<String>.of("x_cm", "y_cm", "z_cm", "length_cm", "width_cm", "height_cm") {
            m.put(key, 0)
        }
        m.put("bears_load", bears)
        m.put("max_load_kg", nil)
        m.put("is_floor", floor)
        return m
    }

    /** Changing the kind sets what that kind usually is; a kind that carries nothing has no load limit. */
    public static func kindPatch(_ structure: PyDict, _ kind: String) -> PyDict {
        let k: Structures.Kind? = kindInfo(kind)
        let bears: Bool = k?.bears ?? false
        let floor: Bool = k?.floor ?? false
        let limit: Any? = bears ? jValue(structure.get("max_load_kg")) : nil
        return Docs.of("kind", kind, "bears_load", bears, "is_floor", floor, "max_load_kg", limit)
    }

    /** What the switch "Freight may stand on it" changes: without it there is no load limit. */
    public static func bearsPatch(_ structure: PyDict, _ on: Bool) -> PyDict {
        let limit: Any? = on ? jValue(structure.get("max_load_kg")) : nil
        return Docs.of("bears_load", on, "max_load_kg", limit)
    }

    public static func patchStructure(_ list: JList<PyDict>, _ index: Int, _ patch: PyDict) -> JList<PyDict> {
        let out = JList<PyDict>()
        for k in 0..<list.size() {
            if k == index {
                let changed: PyDict = Docs.merge(list.get(k), patch)
                out.add(changed)
            } else {
                out.add(list.get(k))
            }
        }
        return out
    }

    public static func removeStructure(_ list: JList<PyDict>, _ index: Int) -> JList<PyDict> {
        return withoutRule(list, index)
    }

    /** What decides which controls the rows of the structures editor have: the kind of each and whether it carries freight. */
    public static func structuresShape(_ list: JList<PyDict>) -> String {
        let sb = StringBuilder()
        for s in list {
            let kind: String = Docs.str(s, "kind") ?? "null"
            let bears: Bool = Docs.bool(s, "bears_load")
            sb.append(kind)
            sb.append(bears ? "+" : "-")
            sb.append("|")
        }
        return sb.toString()
    }

    // ------------------------------------------------------------------ truck editor

    /** A size as a field shows it: nothing for a size that is not set (zero). */
    public static func sizeOrNull(_ doc: PyDict?, _ key: String) -> Double? {
        let size: Double? = Docs.num(doc, key)
        guard let v = size, v != 0, !v.isNaN else {
            return nil
        }
        return v
    }

    /** The value a field of the truck reports, stored: zero where the truck needs a number. */
    public static func orZero(_ v: Double?) -> Any {
        if let d = v {
            return d
        }
        return 0
    }

    public static func editorTitle(_ isNew: Bool, _ original: PyDict?) -> String {
        if isNew {
            return "Custom truck"
        }
        let name: String = Docs.str(original, "name", "truck")
        return "Edit " + name
    }

    public static func editorDescription(_ lengthUnit: String, _ weightUnit: String) -> String {
        return "Inside dimensions of the loading space, in " + lengthUnit + " and " + weightUnit + "."
    }

    /** What is wrong with the name of the truck being edited, or null. */
    public static func nameProblem(_ draft: PyDict, _ trucks: JList<PyDict>) -> String? {
        let name: String = Js.trim(Docs.str(draft, "name", ""))
        if name.isEmpty {
            return "Give the truck a name"
        }
        if taken(name, draft, trucks) {
            return "Another truck already has this name"
        }
        return nil
    }

    /** The first message for each field among the problems the backend found. */
    public static func fieldErrors(_ problems: JList<PyDict>) -> JMap<String, String> {
        let out = JMap<String, String>()
        for p in problems {
            if !text(p.get("field")) {
                continue
            }
            let field: String = Docs.str(p, "field", "")
            if !out.containsKey(field) {
                // PORT: a problem without a message gives an empty text here, null in Java
                let message: String = Docs.str(p, "message", "")
                out.put(field, message)
            }
        }
        return out
    }

    /** A truck can be saved once the backend has checked it and found nothing, and its name is good. */
    public static func canSave(_ checked: Bool, _ problems: JList<PyDict>, _ nameProblem: String?) -> Bool {
        return checked && problems.isEmpty() && nameProblem == nil
    }

    /** The truck as it is saved: the draft with its name trimmed. */
    public static func trimmed(_ draft: PyDict) -> PyDict {
        let name: String = Js.trim(Docs.str(draft, "name", ""))
        return Docs.with(draft, "name", name)
    }

    /** "Usable volume 3,898 ft³" or "Usable volume 110.4 m³". */
    public static func usableVolumeText(_ volumeM3: Double, _ lengthUnit: String) -> String {
        if lengthUnit == "in" || lengthUnit == "ft" {
            let ft3: String = Js.grouped(volumeM3 / 0.028316846592, 0)
            return "Usable volume " + ft3 + " ft³"
        }
        let m3: String = Js.toFixed(volumeM3, 1)
        return "Usable volume " + m3 + " m³"
    }

    /** The names of the trucks of the project. */
    public static func names(_ trucks: JList<PyDict>) -> JList<String> {
        let out = JList<String>()
        for t in trucks {
            // PORT: a truck without a name gives an empty text here, null in Java
            let name: String = Docs.str(t, "name", "")
            out.add(name)
        }
        return out
    }

    /** The problems of an answer of the truck check; none when the answer has none. */
    public static func problemsOf(_ answer: PyDict?) throws -> JList<PyDict> {
        return try Docs.maps(answer, "problems")
    }

    /** The blocker of the Optimize button, see `Store.optimizeBlocker`. */
    public static func blocker(_ s: AppState) throws -> String? {
        return try Store.optimizeBlocker(s)
    }
}
