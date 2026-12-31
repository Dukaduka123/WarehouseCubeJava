import Foundation

/**
 * What the Pallets and the Consolidation screens decide and say beside `PalletsModel` and
 * `ConsolidationModel`: the actions their buttons send, when a button is disabled, the
 * questions and the words. Taken out of the Java classes that draw; each function names its
 * place there.
 */
public enum PalletsLogic {

    /** The operational note every pallet screen carries. Java: `SafetyNote.TEXT`. */
    public static let SAFETY_NOTE = "Planning aid. It does not replace approved cargo securement procedures, equipment operating requirements"
            + " or warehouse safety policies. A plan that fits is not thereby safe."

    /** A question before something is recorded: title, words (may be null), button, and whether the button is a destructive one. */
    public final class Question {
        public let title: String
        public let description: String?
        public let confirm: String
        public let destructive: Bool

        public init(_ title: String, _ description: String?, _ confirm: String, _ destructive: Bool) {
            self.title = title
            self.description = description
            self.confirm = confirm
            self.destructive = destructive
        }
    }

    /** A pill: its tone and its words. */
    public final class PillText {
        public let tone: Tone
        public let text: String

        public init(_ tone: Tone, _ text: String) {
            self.tone = tone
            self.text = text
        }
    }

    /** A choice of a select: value and words. */
    public final class Option {
        public let value: String
        public let label: String

        public init(_ value: String, _ label: String) {
            self.value = value
            self.label = label
        }
    }

    /** What stands where there is nothing to show: a title and the paragraphs under it. */
    public final class EmptyText {
        public let title: String
        public let words: JList<String>

        public init(_ title: String, _ words: JList<String>) {
            self.title = title
            self.words = words
        }
    }

    // ------------------------------------------------------------------ the list of pallets

    /** Java: `PalletsScreen.create`. An empty label lets the backend generate one. */
    public static func createAction(_ typed: String?) throws -> PyDict {
        let label: String = try Js.trim(typed)
        if label.isEmpty {
            return try Docs.of("type", "pallet_create")
        }
        return try Docs.of("type", "pallet_create", "label", label)
    }

    /** Java: `PalletsScreen.create`. The pallet to open after one was made: the last of the project. */
    public static func createdLabel(_ pallets: PyList) throws -> String? {
        if pallets.isEmpty() {
            return nil
        }
        return try Docs.str(Py.map(pallets.get(pallets.size() - 1)), "label")
    }

    /** Java: `PalletsScreen.mark` and `PalletDetail.status`. The status is `packed` or `in_packing`. */
    public static func statusAction(_ labels: JList<String>, _ status: String) throws -> PyDict {
        return try Docs.of("type", "pallet_status", "labels", Docs.objects(labels), "status", status)
    }

    /** Java: `PalletsScreen.side`. What the label print is asked for: the picked pallets, or all when none is picked. */
    public static func labelsRequest(_ chosen: JList<String>) throws -> PyDict {
        if chosen.isEmpty() {
            return try Docs.of()
        }
        return try Docs.of("labels", Docs.objects(chosen))
    }

    /** Java: `PalletsScreen.side`. */
    public static func simulateAction(_ seed: String?) throws -> PyDict {
        return try Docs.of("type", "simulate", "seed", PalletsModel.seed(seed))
    }

    /** Java: `PalletsScreen.side`. */
    public static func simulateClearAction() throws -> PyDict {
        return try Docs.of("type", "simulate_clear")
    }

    /** Java: `PalletsScreen.toggle` and `ConsolidationScreen.toggle`. A new set, with the label picked or no longer picked. */
    public static func toggle(_ picked: JSet<String>, _ label: String) -> JSet<String> {
        let next: JSet<String> = picked.copy()
        if !next.remove(label) {
            next.add(label)
        }
        return next
    }

    /** Java: `PalletsScreen.draw`. */
    public static func markDisabled(_ chosen: JList<String>, _ busy: Bool) -> Bool {
        return chosen.isEmpty() || busy
    }

    /** Java: `PalletsScreen.draw`. No pallet has a box on it. */
    public static func printLabelsDisabled(_ views: PyList) throws -> Bool {
        for v in try Py.maps(views) {
            if try Vals.num(v, "boxes") != 0 {
                return false
            }
        }
        return true
    }

    /** Java: `PalletsScreen.draw`. */
    public static func exportDisabled(_ views: PyList) -> Bool {
        return views.isEmpty()
    }

    /** Java: `PalletsScreen.draw`. */
    public static func simulateDisabled(_ wh: PyDict?, _ busy: Bool) throws -> Bool {
        return try busy || PalletsModel.freeBoxes(wh) <= 0
    }

    /** Java: `PalletsScreen.draw`. Simulated pallets can be removed when there are some. */
    public static func hasSimulated(_ views: PyList) throws -> Bool {
        for v in try Py.maps(views) {
            if Vals.truthy(v, "simulated") {
                return true
            }
        }
        return false
    }

    /** Java: `PalletsScreen.draw`. The choices of the filter; "all" with the number of pallets. */
    public static func filterOptions(_ pallets: Int) throws -> JList<Option> {
        let out = JList<Option>()
        for f in PalletsModel.FILTERS.entrySet() {
            let words: String = try f.key == "all" ? PalletsModel.allLabel(pallets) : f.value
            out.add(Option(f.key, words))
        }
        return out
    }

    public static let SIMULATE_WORDS = "For trying the planner without real pallet data: puts the boxes that are on no pallet on random, partly filled pallets "
            + "labelled SIM-. Recorded pallets are never changed."

    /** Java: `PalletsScreen.empty`. */
    public static func emptyText(_ noFreight: Bool, _ noPallets: Bool) -> EmptyText {
        if noFreight {
            return EmptyText("No freight yet",
                    JList<String>.of("Import a manifest first. A manifest with a pallet label column creates the pallets too."))
        }
        if noPallets {
            return EmptyText("No pallets yet",
                    JList<String>.of("Pallets come with an imported manifest (a pallet label column), or make one here and put packed boxes on it.", IDENTITY))
        }
        return EmptyText("Choose a pallet", JList<String>.of("Pick a pallet on the left, or scan its label.", IDENTITY))
    }

    public static let IDENTITY = "A pallet is identified by its own label. A SKU never identifies a box or a pallet."

    /** Java: `PalletsScreen.PalletCell.updateItem`. The pills beside the name of a row. */
    public static func rowMarks(_ v: PyDict) -> JList<PillText> {
        let out = JList<PillText>()
        if Vals.truthy(v, "simulated") {
            out.add(PillText(Tone.WARNING, "SIMULATED"))
        }
        if Vals.truthy(v, "exception") {
            out.add(PillText(Tone.DANGER, "Exception"))
        }
        return out
    }

    /** Java: `PalletsScreen.PalletCell.updateItem` and `PalletDetail.header`. The statuses of a pallet; an emptied one is only "Empty". */
    public static func statusPills(_ v: PyDict) throws -> JList<PillText> {
        let out = JList<PillText>()
        if Vals.has(v, "state", "empty") {
            out.add(PillText(Tone.NEUTRAL, "Empty"))
            return out
        }
        let packing: String? = try Docs.str(v, "packing_status")
        let loading: String? = try Docs.str(v, "loading_status")
        out.add(PillText(try PackingPill.tone(packing), try PackingPill.text(packing)))
        out.add(PillText(try LoadingPill.tone(loading), try LoadingPill.text(loading)))
        return out
    }

    // ------------------------------------------------------------------ one pallet: its head

    /** Java: `PalletDetail.header`. All pills of the head: the statuses, a simulated pallet, one SKU or several. */
    public static func headPills(_ view: PyDict) throws -> JList<PillText> {
        let out: JList<PillText> = try statusPills(view)
        if Vals.truthy(view, "simulated") {
            out.add(PillText(Tone.WARNING, "SIMULATED — not real picking"))
        }
        let boxes: Double = try Vals.num(view, "boxes")
        if Vals.truthy(view, "mixed") {
            out.add(PillText(Tone.NEUTRAL, "Mixed SKU"))
        } else if boxes > 0 {
            out.add(PillText(Tone.NEUTRAL, "Single SKU"))
        }
        return out
    }

    /** Java: `PalletDetail.draw`. A loaded pallet is locked: nothing about it can be changed until it is unloaded. */
    public static func locked(_ view: PyDict) -> Bool {
        return Vals.truthy(view, "loaded")
    }

    /** Java: `PalletDetail.header`. The status the button of the head sets (`packed`, `in_packing`); null when there is no such button. */
    public static func nextStatus(_ view: PyDict) throws -> String? {
        let boxes: Double = try Vals.num(view, "boxes")
        if !(boxes > 0) || locked(view) {
            return nil
        }
        return Vals.has(view, "packing_status", "in_packing") ? "packed" : "in_packing"
    }

    /** Java: `PalletDetail.header`. The words of that button. */
    public static func nextStatusText(_ next: String) -> String {
        return next == "packed" ? "Mark Packed (complete)" : "Reopen (In Packing)"
    }

    /** Java: `PalletDetail.header`. Is there a button that optimizes the pallet: it has boxes and is not loaded. */
    public static func canOptimize(_ view: PyDict) throws -> Bool {
        return try Vals.num(view, "boxes") > 0 && !locked(view)
    }

    /** Java: `PalletDetail.header`. */
    public static func optimizeAction(_ label: String) throws -> PyDict {
        return try Docs.of("type", "optimize_pallet", "label", label)
    }

    /** Java: `PalletDetail.header`. */
    public static func printLabelDisabled(_ view: PyDict) throws -> Bool {
        return try Vals.num(view, "boxes") == 0
    }

    /** Java: `PalletDetail` (Enter in the name field). The action that renames; null when nothing is typed or it is the same name. */
    public static func renameAction(_ from: String, _ typed: String?) throws -> PyDict? {
        let to: String = try Js.trim(typed)
        if to.isEmpty || to == from {
            return nil
        }
        return try patchAction(from, Docs.of("label", to))
    }

    /** Java: `PalletDetail.patch`. */
    public static func patchAction(_ label: String, _ patch: PyDict) throws -> PyDict {
        return try Docs.of("type", "pallet_update", "label", label, "patch", patch)
    }

    /** Java: `PalletDetail.header`. */
    public static func unloadQuestion(_ label: String) -> Question {
        return Question("Was " + label + " taken off the trailer?",
                "Confirm only when the pallet was physically unloaded. It becomes available again for changes and for consolidation.",
                "Yes, it was unloaded", false)
    }

    /** Java: `PalletDetail.header` and `LoadingScreen`. */
    public static func unloadAction(_ label: String) throws -> PyDict {
        return try Docs.of("type", "pallet_unload", "label", label)
    }

    /** Java: `PalletDetail.header`. */
    public static func deleteQuestion(_ view: PyDict) throws -> Question {
        let label: String = try Docs.str(view, "label", "")
        return Question("Delete pallet " + label + "?", try PalletsModel.deleteWords(view), "Delete", true)
    }

    /** Java: `PalletDetail.header`. */
    public static func deleteAction(_ label: String) throws -> PyDict {
        return try Docs.of("type", "pallet_delete", "label", label)
    }

    // ------------------------------------------------------------------ one pallet: its arrangement

    /** Java: `PalletDetail.draw`. What is on screen: the proposal when it was asked for and is there, else the arrangement of now. */
    public static func showing(_ pallet: PyDict?, _ show: String) throws -> PyDict? {
        if show == "proposed", let proposal = try Docs.map(pallet, "proposal") {
            return proposal
        }
        return try PalletsModel.currentArrangement(pallet)
    }

    /** Java: `PalletDetail.draw`. */
    public static func showingProposal(_ pallet: PyDict?, _ show: String) throws -> Bool {
        return try show == "proposed" && Docs.map(pallet, "proposal") != nil
    }

    /** Java: `PalletDetail.draw`. How many boxes are shown: the build step chosen, or all. */
    public static func shownStep(_ buildStep: Int?, _ showing: PyDict?) throws -> Int {
        return try buildStep ?? Docs.list(showing, "boxes").size()
    }

    /** Java: `PalletDetail.draw`. "3 of 24" */
    public static func stepText(_ at: Int, _ showing: PyDict?) throws -> String {
        let total: Int = try Docs.list(showing, "boxes").size()
        return String(at) + " of " + String(total)
    }

    /** Java: `PalletDetail.draw`. What stands where no arrangement can be drawn. */
    public static func noArrangement(_ view: PyDict) throws -> EmptyText {
        let boxes: Double = try Vals.num(view, "boxes")
        let words = JList<String>()
        if let why = try PalletsModel.noArrangementWords(view) {
            words.add(why)
        }
        return EmptyText(boxes == 0 ? "An empty pallet" : "No arrangement to show", words)
    }

    // ------------------------------------------------------------------ one pallet: notices

    /** Java: `PalletDetail.reasons`. The reasons of an exception the backend knows: key, words. */
    public static func reasons(_ boot: PyDict?) throws -> PyDict {
        if let reasons = try Docs.map(boot, "exception_reasons") {
            return reasons
        }
        return try Docs.of("other", "Other")
    }

    /** Java: `PalletDetail.draw`. */
    public static func reasonOptions(_ boot: PyDict?) throws -> JList<Option> {
        let out = JList<Option>()
        for e in try reasons(boot).entrySet() {
            out.add(Option(e.key, try Vals.text(e.value)))
        }
        return out
    }

    /** The reason chosen to begin with. Java: `PalletDetail.draw`. */
    public static let FIRST_REASON = "damaged"

    /** Java: `PalletDetail.draw`. "Exception: Damaged"; null when the pallet has none. */
    public static func exceptionTitle(_ view: PyDict, _ boot: PyDict?) throws -> String? {
        guard let exception = try Docs.map(view, "exception") else {
            return nil
        }
        let key: String = try Vals.str(exception, "reason")
        let words: String? = try Docs.str(reasons(boot), key)
        return "Exception: " + (words ?? key)
    }

    /** Java: `PalletDetail.draw`. */
    public static func clearExceptionAction(_ label: String) throws -> PyDict {
        return try Docs.of("type", "pallet_exception", "label", label, "clear", true)
    }

    /** Java: `PalletDetail.draw`. */
    public static func exceptionAction(_ label: String, _ reason: String) throws -> PyDict {
        return try Docs.of("type", "pallet_exception", "label", label, "reason", reason)
    }

    /** Java: `PalletDetail.draw`. Can an exception be reported: not on a loaded or emptied pallet, nor when it has one. */
    public static func reportable(_ view: PyDict) throws -> Bool {
        return try !locked(view) && Docs.map(view, "exception") == nil && !Vals.has(view, "state", "empty")
    }

    /** Java: `PalletDetail.draw`. Null when the pallet is not too high. */
    public static func overHeightText(_ view: PyDict, _ lengthUnit: String) throws -> String? {
        if !Vals.truthy(view, "over_height") {
            return nil
        }
        let base: PyDict? = try Docs.map(view, "base")
        let most: String = try Units.formatLength(Docs.num(base, "max_height_cm"), lengthUnit)
        return "Higher than the maximum pallet height (" + most + ")."
    }

    /** Java: `PalletDetail.overWeight`. Null when the pallet is not too heavy. */
    public static func overWeightText(_ view: PyDict) -> String? {
        return Vals.truthy(view, "over_weight") ? "Heavier than the pallet's maximum gross weight." : nil
    }

    /** Java: `PalletDetail.draw`. Null when no more boxes are expected. */
    public static func moreExpectedText(_ view: PyDict) throws -> String? {
        let more: Double = try Vals.num(view, "more_expected")
        if !(more > 0) {
            return nil
        }
        let boxes: String = try Format.plural(more, "more box", "more boxes")
        return "Still in packing: " + boxes + " of its orders are not packed yet."
    }

    // ------------------------------------------------------------------ one pallet: the facts

    /** One line of the facts: what it is, its value, words after it (may be null), and whether the value is set off as a warning. */
    public final class Fact {
        public let key: String
        public let value: String
        public let note: String?
        public let warning: Bool

        public init(_ key: String, _ value: String, _ note: String?, _ warning: Bool) {
            self.key = key
            self.value = value
            self.note = note
            self.warning = warning
        }
    }

    /**
     * Java: `PalletDetail.facts`. The rows in their order. "Outline" has its source as the note (in
     * the warning colour when it is an estimate: `outlineEstimated`), "Carries on top" the reason;
     * its pill is `PalletsModel.capacityPill`. "Stack" is there for a banded pallet only.
     */
    public static func facts(_ view: PyDict, _ pallet: PyDict?, _ carries: String?, _ lengthUnit: String, _ weightUnit: String) throws -> JList<Fact> {
        let out = JList<Fact>()
        let source: String = try Vals.str(view, "dims_source")
        let dims: String = try Units.formatDims(Docs.num(view, "length_cm"), Docs.num(view, "width_cm"), Docs.num(view, "height_cm"), lengthUnit)
        out.add(Fact("Outline", dims, "(" + (PalletsModel.DIMS_SOURCE.get(source) ?? "null") + ")", false))
        out.add(Fact("Boxes", try PalletsModel.boxesFact(view), nil, false))
        out.add(Fact("Box weight", try PalletsModel.boxWeightFact(view, weightUnit), nil, false))
        let tare: Double? = try Docs.num(view, "tare_kg")
        let tareText: String = try tare == nil ? "not entered" : Units.formatWeight(tare, weightUnit)
        out.add(Fact("Pallet (tare)", tareText, nil, tare == nil))
        let gross: Double? = try Docs.num(view, "gross_kg")
        let weighed: Bool = Vals.truthy(try Docs.map(pallet, "measured"), "gross_kg")
        out.add(Fact("Gross weight", try WhLabels.grossText(gross, weightUnit), weighed ? "(weighed)" : nil, gross == nil))
        let capacity: PyDict? = try Docs.map(view, "capacity")
        out.add(Fact("Carries on top", try PalletsModel.capacityText(capacity, weightUnit), try Vals.str(capacity, "reason"), false))
        if let stack = try stackText(view, carries) {
            out.add(Fact("Stack", stack, nil, false))
        }
        out.add(Fact("Destination", try PalletsModel.destinationFact(view), nil, false))
        out.add(Fact("Orders", try PalletsModel.ordersFact(view), nil, false))
        out.add(Fact("Source", try PalletsModel.sourceFact(view), nil, false))
        let origin: JList<String> = try Vals.texts(view, "origin")
        if !origin.isEmpty() {
            out.add(Fact("Boxes came from", jJoin(", ", origin), nil, false))
        }
        if let loaded = try Docs.map(view, "loaded") {
            out.add(Fact("On the trailer", try PalletsModel.loadedFact(loaded, lengthUnit), nil, false))
        }
        return out
    }

    /** Java: `PalletDetail.facts`. */
    public static func outlineEstimated(_ view: PyDict) -> Bool {
        return Vals.has(view, "dims_source", "estimate")
    }

    /** Java: `PalletDetail.facts`. How a pallet is banded to another; null when it is not. `carries` is `PalletsModel.carries`. */
    public static func stackText(_ view: PyDict, _ carries: String?) throws -> String? {
        let stackedOn: String = try Vals.str(view, "stacked_on")
        if !stackedOn.isEmpty {
            return "Stands on " + stackedOn + ", banded to it"
        }
        guard let upper = carries else {
            return nil
        }
        return "Carries " + upper + ", banded to it"
    }

    /** Java: `PalletDetail.facts`. */
    public static let UNSTACK_QUESTION = Question("Was the stack taken apart?",
            "The two pallets are recorded as standing by themselves again. Confirm only when they were physically separated.",
            "Yes, unstack", false)

    /** Java: `PalletDetail.facts`. */
    public static func unstackAction(_ label: String) throws -> PyDict {
        return try Docs.of("type", "pallet_unstack", "label", label)
    }

    // ------------------------------------------------------------------ one pallet: the proposal

    public static let PROPOSAL_PILL = "Proposed arrangement — not applied"
    public static let STALE_PILL = "The pallet changed since: optimize again"
    public static let PROPOSAL_FAILED = "This arrangement did not pass the checks"
    public static let PROPOSAL_NOTE = "A heuristic result, not a proven optimum. Nothing is recorded as rearranged until you confirm that the "
            + "pallet was physically rebuilt this way."

    /** Java: `PalletDetail.proposal`. The problems of an arrangement that failed its checks; null when it passed or was not checked. */
    public static func failedProblems(_ checked: PyDict) throws -> String? {
        guard let validation = try Docs.map(checked, "validation"), !Vals.truthy(validation, "ok") else {
            return nil
        }
        return jJoin(" ", try Vals.texts(validation, "problems"))
    }

    /** Java: `PalletDetail.proposal`. */
    public static func arrangementQuestion(_ label: String) -> Question {
        return Question("Was " + label + " rebuilt as proposed?",
                "Confirm only when the boxes physically stand as the build steps say. The pallet's size is then taken from this arrangement.",
                "Yes, it was rebuilt", false)
    }

    /** Java: `PalletDetail.proposal`. The decision is `confirm` or `reject`. */
    public static func arrangementAction(_ label: String, _ decision: String) throws -> PyDict {
        return try Docs.of("type", "arrangement", "label", label, "decision", decision)
    }

    // ------------------------------------------------------------------ one pallet: measured size, weight and stacking

    /** Java: `PalletDetail.draw`. Can the pallet be measured: it is not loaded and not emptied. */
    public static func measurable(_ view: PyDict) -> Bool {
        return !locked(view) && !Vals.has(view, "state", "empty")
    }

    /** Java: `PalletDetail.measured`. What was measured; every value null when nothing was. */
    public static func measured(_ pallet: PyDict?) throws -> PyDict {
        if let measured = try Docs.map(pallet, "measured") {
            return measured
        }
        return try Docs.of("length_cm", nil, "width_cm", nil, "height_cm", nil, "gross_kg", nil)
    }

    /** Java: `PalletDetail.patchMeasured`. The key is `length_cm`, `width_cm`, `height_cm` or `gross_kg`. */
    public static func measuredPatch(_ pallet: PyDict?, _ key: String, _ value: Double?) throws -> PyDict {
        return try Docs.of("measured", Docs.with(measured(pallet), key, value))
    }

    /** Java: `PalletDetail` (its field "Can carry on top"). */
    public static func maxTopLoadPatch(_ kg: Double?) throws -> PyDict {
        return try Docs.of("max_top_load_kg", kg)
    }

    /** Java: `PalletDetail` (its select "Stacking"). "no": nothing on top; "auto": by its contents. */
    public static func stackablePatch(_ choice: String?) throws -> PyDict {
        var value: Any? = nil
        if choice == "no" {
            value = false
        }
        return try Docs.of("stackable", value)
    }

    /** Java: `PalletDetail.draw`. */
    public static func stackingChoice(_ pallet: PyDict?) -> String {
        return Vals.isFalse(pallet, "stackable") ? "no" : "auto"
    }

    /** Java: `PalletDetail` (its box "May stand on another pallet"). */
    public static func mayTopPatch(_ on: Bool) throws -> PyDict {
        return try Docs.of("may_top", on)
    }

    // ------------------------------------------------------------------ one pallet: its contents

    /** Java: `PalletDetail.contents`. */
    public static func boxWeightCell(_ c: PyDict, _ weightUnit: String) throws -> String {
        return try WhLabels.grossText(Docs.num(c, "weight_kg"), weightUnit)
    }

    /** Java: `PalletDetail.contents`. Where boxes can be moved to: off the pallet, or to another one. */
    public static func moveOptions(_ others: JList<String>) -> JList<Option> {
        let out = JList<Option>()
        out.add(Option("", "Off the pallet"))
        for o in others {
            out.add(Option(o, "to " + o))
        }
        return out
    }

    /** Java: `PalletDetail.moveEditor`. Null while the typed number of boxes is none. */
    public static func moveAction(_ from: String, _ to: String?, _ lineId: String, _ typed: String?) throws -> PyDict? {
        guard let count = try Vals.boxCount(typed) else {
            return nil
        }
        return try PalletsModel.moveAction(from, to, lineId, count)
    }

    /** Java: `PalletDetail.draw`. The freight that can be added, behind the invitation to choose. */
    public static func addOptions(_ free: JList<PalletsModel.Free>) throws -> JList<Option> {
        let out = JList<Option>()
        out.add(Option("", "Add boxes of…"))
        for f in free {
            out.add(Option(try Docs.str(f.line, "id", ""), try PalletsModel.freeLabel(f)))
        }
        return out
    }

    /** Java: `PalletDetail.chosenFree`. */
    public static func chosenFree(_ free: JList<PalletsModel.Free>, _ id: String?) throws -> PalletsModel.Free? {
        guard let wanted = id else {
            return nil
        }
        for f in free {
            if try Docs.str(f.line, "id", "") == wanted {
                return f
            }
        }
        return nil
    }

    /** Java: `PalletDetail.syncAdd`. */
    public static func addDisabled(_ free: JList<PalletsModel.Free>, _ id: String?, _ typed: String) throws -> Bool {
        return try chosenFree(free, id) == nil || typed.isEmpty
    }

    /** Java: `PalletDetail.addBoxes`. Null while no freight is chosen or the typed number of boxes is none. */
    public static func addAction(_ label: String, _ free: JList<PalletsModel.Free>, _ id: String?, _ typed: String?) throws -> PyDict? {
        guard let chosen = try chosenFree(free, id), let count = try Vals.boxCount(typed) else {
            return nil
        }
        return try PalletsModel.assignAction(label, Docs.str(chosen.line, "id", ""), count)
    }

    public static let NOTHING_FREE = "Every box of the manifest is on a pallet."
    public static let NO_CONTENTS = "No boxes on this pallet."

    // ------------------------------------------------------------------ consolidation: what and how

    public static let AT_LEAST_TWO = "Choose at least two pallets. Loaded pallets and pallets with an exception cannot be chosen."
    public static let NO_BOXES = "No pallet holds boxes."

    /** Java: `ConsolidationScreen.set` and `PlannerScreen`. The patch of the pallet settings: `strategy`, `allow_mixed_destinations`, ... */
    public static func settingsAction(_ patch: PyDict) throws -> PyDict {
        return try Docs.of("type", "settings", "patch", patch)
    }

    /** Java: `ConsolidationScreen.draw`. */
    public static func destinationOptions(_ destinations: JList<String>) -> JList<Option> {
        let out = JList<Option>()
        out.add(Option("", "All destinations"))
        for d in destinations {
            out.add(Option(d, d))
        }
        return out
    }

    /** Java: `ConsolidationScreen.draw`. */
    public static func strategyOptions(_ strategies: PyList) throws -> JList<Option> {
        let out = JList<Option>()
        for s in try Py.maps(strategies) {
            out.add(Option(try Vals.str(s, "key"), try Vals.str(s, "label")))
        }
        return out
    }

    /** Java: `ConsolidationScreen.draw`. The words under the chosen strategy; empty when there are none. */
    public static func strategyWords(_ strategies: PyList, _ settings: PyDict?) throws -> String {
        let strategy: PyDict? = try Docs.byKey(Docs.maps(strategies), "key", settings?.get("strategy"))
        return try Vals.str(strategy, "description")
    }

    /** Java: `ConsolidationScreen.draw`. */
    public static func consolidateDisabled(_ chosen: Int, _ jobRunning: Bool, _ busy: Bool) -> Bool {
        return chosen < 2 || jobRunning || busy
    }

    /** Java: `ConsolidationScreen.draw`. The plans to choose from, the newest first. */
    public static func planOptions(_ plans: PyList) throws -> JList<Option> {
        let out = JList<Option>()
        let all: JList<PyDict> = try Py.maps(plans)
        var i: Int = all.size() - 1
        while i >= 0 {
            let p: PyDict = all.get(i)
            out.add(Option(try Vals.str(p, "id"), try ConsolidationModel.planOption(p)))
            i -= 1
        }
        return out
    }

    /** Java: `ConsolidationScreen.draw`. */
    public static let NO_PLAN = EmptyText("No consolidation plan yet", JList<String>.of(
            "Choose the partial pallets on the left and a strategy. The result is a proposal: how many pallets remain, which boxes to "
                    + "move where, and how each new pallet is built.",
            "To rearrange the boxes of a single pallet, use Optimize Pallet in the Pallets section."))

    // ------------------------------------------------------------------ consolidation: one plan

    /** Java: `ConsolidationScreen.decide`. The decision is `approve` or `reject`. */
    public static func decideAction(_ plan: PyDict, _ decision: String) throws -> PyDict {
        return try Docs.of("type", "consolidation_decide", "id", plan.get("id"), "decision", decision)
    }

    /** Java: `ConsolidationScreen.plan`. */
    public static func deletePlanAction(_ plan: PyDict) throws -> PyDict {
        return try Docs.of("type", "consolidation_delete", "id", plan.get("id"))
    }

    /** Java: `ConsolidationScreen.transferRow`. The index is the place of the transfer in the plan, from 0. */
    public static func transferDoneAction(_ plan: PyDict, _ index: Int, _ done: Bool) throws -> PyDict {
        return try Docs.of("type", "transfer_done", "id", plan.get("id"), "index", index, "done", done)
    }

    /** Java: `ConsolidationScreen.plan`. */
    public static func allTransfersDoneAction(_ plan: PyDict) throws -> PyDict {
        return try Docs.of("type", "transfer_done", "id", plan.get("id"), "all", true)
    }

    /** Java: `ConsolidationScreen.plan`. */
    public static func confirmPlanAction(_ plan: PyDict) throws -> PyDict {
        return try Docs.of("type", "consolidation_confirm", "id", plan.get("id"))
    }

    /** Java: `ConsolidationScreen.plan`. Which buttons a plan has, by its status. */
    public static func canApprove(_ plan: PyDict) -> Bool {
        return Vals.has(plan, "status", "proposed")
    }

    public static func canReject(_ plan: PyDict) -> Bool {
        return Vals.has(plan, "status", "proposed") || Vals.has(plan, "status", "approved")
    }

    /** An approved plan cannot be removed: it is being carried out. */
    public static func canDeletePlan(_ plan: PyDict) -> Bool {
        return !Vals.has(plan, "status", "approved")
    }

    /** Can the transfers be ticked, and then be confirmed: only those of an approved plan. */
    public static func canTick(_ plan: PyDict) -> Bool {
        return Vals.has(plan, "status", "approved")
    }

    public static func canPrintTransfers(_ plan: PyDict) throws -> Bool {
        return try !Docs.list(plan, "transfers").isEmpty()
    }

    public static func canPrintResultLabels(_ plan: PyDict) -> Bool {
        return Vals.has(plan, "status", "confirmed")
    }

    /** Java: `ConsolidationScreen.plan`. What the print of the transfer list is asked for. */
    public static func transfersRequest(_ plan: PyDict) throws -> PyDict {
        return try Docs.of("id", plan.get("id"))
    }

    /** Java: `ConsolidationScreen.plan`. What the print of the labels of the resulting pallets is asked for. */
    public static func resultLabelsRequest(_ plan: PyDict) throws -> PyDict {
        let labels = PyList()
        for r in try Vals.rows(plan, "result") {
            labels.add(r.get("label"))
        }
        return try Docs.of("labels", labels)
    }

    /** Java: `ConsolidationScreen.plan`. */
    public static func tickAllDisabled(_ plan: PyDict, _ busy: Bool) throws -> Bool {
        return try busy || ConsolidationModel.allDone(plan)
    }

    /** Java: `ConsolidationScreen.plan`. */
    public static func confirmPlanDisabled(_ plan: PyDict, _ busy: Bool) throws -> Bool {
        return try busy || !ConsolidationModel.allDone(plan)
    }

    /** Java: `ConsolidationScreen.plan`. */
    public static func confirmPlanText(_ stacking: Bool) -> String {
        return stacking ? "Confirm stacks built" : "Confirm transfers carried out"
    }

    /** Java: `ConsolidationScreen.plan`. */
    public static func transfersTitle(_ stacking: Bool) -> String {
        return stacking ? "Stacks to build" : "Transfers"
    }

    /** Java: `ConsolidationScreen.plan`. Shown under a proposed plan. */
    public static let MODIFY_NOTE = "To modify it, change the pallets, the strategy or the target on the left and consolidate again: the new proposal "
            + "replaces this one."

    /** Java: `ConsolidationScreen.plan`. How the truck loads before and after, two sentences; empty when neither was worked out. */
    public static func trailerLines(_ plan: PyDict, _ lengthUnit: String) throws -> JList<String> {
        let out = JList<String>()
        let m: PyDict? = try Docs.map(plan, "metrics")
        let before: PyDict? = try Docs.map(m, "trailer_before")
        let after: PyDict? = try Docs.map(m, "trailer_after")
        if before == nil && after == nil {
            return out
        }
        out.add(try "As the pallets are: " + ConsolidationModel.fitText(before, lengthUnit) + ".")
        out.add(try "After this consolidation: " + ConsolidationModel.fitText(after, lengthUnit) + ".")
        return out
    }

    /** Java: `ConsolidationScreen.plan`. A plan without a passed check counts as failed; its problems are `ConsolidationModel.problems`. */
    public static func planFailed(_ plan: PyDict) throws -> Bool {
        return try !Vals.truthy(Docs.map(plan, "validation"), "ok")
    }

    /** Java: `ConsolidationScreen.plan`. Null when no pallet is emptied. */
    public static func emptiedText(_ plan: PyDict) throws -> String? {
        let eliminated: JList<String> = try Vals.texts(plan, "eliminated")
        if eliminated.isEmpty() {
            return nil
        }
        return "Pallets emptied: " + jJoin(", ", eliminated) + ". Their labels are kept in the records, as empty, so every box can be traced."
    }

    /** Java: `ConsolidationScreen.transferRow`. One step in words (without `ConsolidationModel.stackWords`, which is grey). */
    public static func transferText(_ t: PyDict) throws -> String {
        let from: String = try Vals.str(t, "from")
        let to: String = try Vals.str(t, "to")
        if isStack(t) {
            return "Set " + from + " on top of " + to + " and band them together"
        }
        let count: Double = try Vals.num(t, "count")
        let boxes: String = try Vals.text(t.get("count")) + (count == 1 ? " box of " : " boxes of ")
        let name: String = try ConsolidationModel.nameOf(t)
        return "Transfer " + boxes + name + " from " + from + " to " + to
    }

    public static func isStack(_ t: PyDict) -> Bool {
        return Vals.has(t, "kind", "stack")
    }

    /** Java: `ConsolidationScreen.transferRow`. Is a stack marked UNVERIFIED. */
    public static func transferUnverified(_ t: PyDict) -> Bool {
        return isStack(t) && !Vals.has(t, "status", "verified")
    }

    /** Java: `ConsolidationScreen.plan`. */
    public static func resultName(_ r: PyDict) throws -> String {
        return try Vals.str(r, "label") + (Vals.truthy(r, "new") ? " (new)" : "")
    }

    /** Java: `ConsolidationScreen.resultPallet`. */
    public static func resultPills(_ r: PyDict) -> JList<PillText> {
        let out = JList<PillText>()
        if Vals.truthy(r, "new") {
            out.add(PillText(Tone.INFO, "New label"))
        }
        if Vals.truthy(r, "unchanged") {
            out.add(PillText(Tone.NEUTRAL, "Not touched"))
        }
        return out
    }

    /** Java: `ConsolidationScreen.resultPallet`. Shown instead of a picture. */
    public static let STAYS = "Stays as it is: no new arrangement."

    /** Java: `ConsolidationScreen.plan`. The approaches are listed when there was more than one. */
    public static func candidates(_ plan: PyDict) throws -> PyList {
        let all: PyList = try Docs.list(plan, "candidates")
        return all.size() > 1 ? all : PyList()
    }

    /** Java: `ConsolidationScreen.plan`. */
    public static func candidateName(_ c: PyDict) throws -> String {
        return try Vals.str(c, "name") + (Vals.truthy(c, "chosen") ? " ← chosen" : "")
    }
}
