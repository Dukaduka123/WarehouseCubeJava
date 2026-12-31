import Foundation

/**
 * What Loading Mode decides and says beside `LoadingModel`: the actions its buttons send, when a
 * button is disabled, the questions and the words. Taken out of the Java class that draws
 * (`LoadingScreen`); each function names its place there.
 */
public enum LoadingLogic {

    /** Java: `LoadingScreen.empty`. */
    public static let NO_PLAN = PalletsLogic.EmptyText("No approved loading plan",
            JList<String>.of("Loading Mode follows an approved pallet plan. Make one in the Load Planner and approve it."))

    // ------------------------------------------------------------------ the sequence

    /** Java: `LoadingScreen.draw`. */
    public static func sequenceTitle(_ record: PyDict) throws -> String {
        return try "Loading sequence · version " + Vals.text(record.get("version"))
    }

    /** Java: `LoadingScreen.draw`. "1 of 3 moves confirmed loaded" */
    public static func progressText(_ seq: LoadingModel.Sequence) throws -> String {
        return try String(seq.done()) + seq.progressTail()
    }

    /** Java: `LoadingScreen.stepRow`. The pills of a move that is not loaded, and whether its stack is verified. */
    public static func stepPills(_ seq: LoadingModel.Sequence, _ u: PyDict) throws -> JList<PalletsLogic.PillText> {
        let out = JList<PalletsLogic.PillText>()
        if try !seq.isLoaded(u) {
            if try seq.waiting(u) {
                out.add(PalletsLogic.PillText(Tone.WARNING, "Not ready"))
            } else if u === seq.next() {
                out.add(PalletsLogic.PillText(Tone.INFO, "Next"))
            }
        }
        if Vals.has(u, "stack", "unverified") {
            out.add(PalletsLogic.PillText(Tone.DANGER, "UNVERIFIED stack"))
        }
        return out
    }

    /** Java: `LoadingScreen.stepRow`. Is this the row of the move the panel is about. */
    public static func isCurrent(_ u: PyDict, _ current: PyDict?) throws -> Bool {
        guard let c = current else {
            return false
        }
        return try Vals.str(c, "label") == Vals.str(u, "label")
    }

    // ------------------------------------------------------------------ the notices

    public static let INVALID_TITLE = "This plan failed validation"
    public static let INVALID_TEXT = "Do not load from it. Replan in the Load Planner."
    public static let REVIEW_TITLE = "The plan needs review before loading goes on"

    /** Java: `LoadingScreen.draw`. Did the plan fail its checks. */
    public static func invalid(_ record: PyDict) throws -> Bool {
        return try !Vals.truthy(Docs.map(record, "plan"), "valid")
    }

    /** Java: `LoadingScreen.draw`. The words of the review notice; null when the plan needs none. */
    public static func reviewText(_ wh: PyDict?) throws -> String? {
        let review: PyDict? = try Docs.map(wh, "review")
        return try Vals.truthy(review, "needs_review") ? LoadingModel.reviewText(review) : nil
    }

    // ------------------------------------------------------------------ the trailer and its stepper

    /** Java: `LoadingScreen.draw`. The step drawn as the one being loaded: the move looked at, unless it is loaded; null for none. */
    public static func currentStep(_ seq: LoadingModel.Sequence, _ at: Int?) throws -> Double? {
        guard let viewed = seq.viewed(at) else {
            return nil
        }
        return try seq.isLoaded(viewed) ? nil : Docs.num(viewed, "step")
    }

    /** Java: `LoadingScreen.draw`. The label of the pallet set off in the trailer: that of the move looked at; null when the view follows the loading. */
    public static func selectedLabel(_ seq: LoadingModel.Sequence, _ at: Int?) throws -> String? {
        guard let viewed = seq.viewed(at) else {
            return nil
        }
        return try Vals.str(viewed, "label")
    }

    /** Java: `LoadingScreen.main`. The step the buttons "back" (-1) and "on" (1) lead to. */
    public static func stepBy(_ seq: LoadingModel.Sequence, _ at: Int?, _ by: Int) throws -> Int {
        return try seq.shown(at) + by
    }

    /** Java: `LoadingScreen.draw`. */
    public static func backDisabled(_ seq: LoadingModel.Sequence, _ at: Int?) throws -> Bool {
        return try seq.shown(at) <= 0
    }

    /** Java: `LoadingScreen.draw`. */
    public static func onDisabled(_ seq: LoadingModel.Sequence, _ at: Int?) throws -> Bool {
        return try seq.shown(at) >= seq.total()
    }

    // ------------------------------------------------------------------ the pallet

    /** Java: `LoadingScreen.draw`. The pallet that goes in with this one; null when it goes in alone. */
    public static func ridingText(_ seq: LoadingModel.Sequence, _ current: PyDict) throws -> String? {
        guard let riding = try seq.topOf(current) else {
            return nil
        }
        return try "with " + Vals.str(riding, "label") + " banded on top: one stack, one move"
    }

    /** Java: `LoadingScreen.draw`. The pallet that comes on top of this one in a later move; null when none does. */
    public static func laterText(_ seq: LoadingModel.Sequence, _ current: PyDict) throws -> String? {
        if !Vals.truthy(current, "under") {
            return nil
        }
        if try seq.topOf(current) != nil {
            return nil
        }
        return try "Carries " + Vals.text(current.get("under")) + " on top later."
    }

    public static let COMPLETE_TITLE = "Every planned pallet is confirmed loaded"
    public static let COMPLETE_TEXT = "Check the securement of the load before the doors are closed."

    // ------------------------------------------------------------------ confirming

    public static let CONFIRM_NOTE = "Confirm only when the pallet physically stands at the position shown. "
            + "Nothing is marked as loaded automatically."
    public static let NOT_READY_TEXT = "The next position is for freight that is still in packing or not built yet. Do not "
            + "load anything into it. Wait for it, or switch to Plan by Packed Status and replan with what is ready."

    /** Java: `LoadingScreen.draw`. The title of the notice that the next move cannot be loaded yet; null when it can, and when all are loaded. */
    public static func notReadyTitle(_ seq: LoadingModel.Sequence) throws -> String? {
        guard let next = seq.next() else {
            return nil
        }
        return try seq.nextReady() ? nil : Vals.str(next, "label") + " is not ready"
    }

    /** Java: `LoadingScreen.confirm` and `LoadingScreen.onScan`. */
    public static func confirmAction(_ label: String) throws -> PyDict {
        return try Docs.of("type", "confirm_load", "label", label)
    }

    /** Java: `LoadingScreen.draw`. */
    public static func confirmDisabled(_ seq: LoadingModel.Sequence, _ busy: Bool) throws -> Bool {
        return try busy || !seq.nextReady()
    }

    /** Java: `LoadingScreen.syncScan`. */
    public static func scanDisabled(_ typed: String?, _ busy: Bool) throws -> Bool {
        return try busy || Js.trim(typed).isEmpty
    }

    /**
     * Java: `LoadingScreen.onScan`. What follows a scan: the action that is always sent (the backend
     * says why it refuses a wrong pallet), whether the view first goes to the scanned pallet, and
     * whether the field is emptied and the view follows the loading again once the action was done.
     */
    public final class ScanStep {
        public let action: PyDict
        /** The label the view goes to (`Sequence.pick`); null when it stays. */
        public let show: String?
        public let confirms: Bool

        public init(_ action: PyDict, _ show: String?, _ confirms: Bool) {
            self.action = action
            self.show = show
            self.confirms = confirms
        }
    }

    public static func onScan(_ seq: LoadingModel.Sequence, _ typed: String) throws -> ScanStep {
        let found: LoadingModel.Scan = try LoadingModel.scan(seq, typed)
        let action: PyDict = try confirmAction(found.label)
        switch found.kind {
        case .UNKNOWN:
            return ScanStep(action, nil, false)          // the backend says why
        case .OUT_OF_ORDER:
            return ScanStep(action, found.label, false)
        case .CONFIRM:
            return ScanStep(action, nil, true)
        }
    }

    // ------------------------------------------------------------------ somewhere else

    /** What is entered about the actual position of a pallet. Java: the fields `elsewhere...` of `LoadingScreen`. */
    public final class Elsewhere {
        public var x: Double?
        public var y: Double?
        public var rotated: Bool
        /** The label of the pallet it stands on; empty for the floor. */
        public var on: String

        public init(_ x: Double?, _ y: Double?, _ rotated: Bool, _ on: String) {
            self.x = x
            self.y = y
            self.rotated = rotated
            self.on = on
        }
    }

    /** Java: `LoadingScreen.main`. The editor opens with the planned position. */
    public static func elsewhereStart(_ current: PyDict?) throws -> Elsewhere {
        let x: Double = try Docs.num(current, "x", 0.0)
        let y: Double = try Docs.num(current, "y", 0.0)
        return Elsewhere(x, y, Vals.truthy(current, "rotated"), "")
    }

    /** Java: `LoadingScreen.syncElsewhere`. */
    public static func elsewhereDisabled(_ e: Elsewhere, _ busy: Bool) -> Bool {
        return busy || e.x == nil || e.y == nil
    }

    /** Java: `LoadingScreen.recordElsewhere`. */
    public static func elsewhereAction(_ label: String, _ e: Elsewhere) throws -> PyDict {
        return try LoadingModel.actualAction(label, e.x, e.y, e.rotated, e.on)
    }

    /** Java: `LoadingScreen.recordElsewhere`. */
    public static func elsewhereQuestion(_ label: String) -> PalletsLogic.Question {
        return PalletsLogic.Question("Record " + label + " where it actually stands?",
                "The position you entered is stored as the pallet's real place on the trailer. "
                        + "The rest of the plan must then be reviewed and replanned around it.", "Record the actual position", false)
    }

    /** Java: `LoadingScreen.draw`. */
    public static func elsewhereText(_ current: PyDict?) throws -> String {
        return try "Record " + Vals.str(current, "label") + " there"
    }

    /** Java: `LoadingScreen.draw`. What the pallet can stand on: the floor, or a loaded pallet that stands on the floor. */
    public static func standsOnOptions(_ seq: LoadingModel.Sequence) throws -> JList<PalletsLogic.Option> {
        let out = JList<PalletsLogic.Option>()
        out.add(PalletsLogic.Option("", "On the floor"))
        for label in try seq.floorLoaded() {
            out.add(PalletsLogic.Option(label, "On top of " + label))
        }
        return out
    }

    /** Java: `LoadingScreen.main`. */
    public static func exceptionQuestion(_ label: String) -> PalletsLogic.Question {
        return PalletsLogic.Question("Report an exception for " + label + "?",
                "The pallet is put on hold and left out of the plan, which then needs review.", "Put on hold", true)
    }

    /** Java: `LoadingScreen.main`. */
    public static func exceptionAction(_ label: String) throws -> PyDict {
        return try Docs.of("type", "pallet_exception", "label", label, "reason", "hold", "note", "Reported in Loading Mode")
    }

    // ------------------------------------------------------------------ a mistake

    /** Java: `LoadingScreen.draw`. The words of the button that takes back the last loading; null when nothing is loaded. */
    public static func undoText(_ pallets: PyList) throws -> String? {
        guard let last = try LoadingModel.lastLoaded(pallets) else {
            return nil
        }
        return try "Record that " + Vals.str(last, "label") + " was unloaded"
    }

    /** Java: `LoadingScreen.main`. The action after it is `PalletsLogic.unloadAction`. */
    public static func unloadQuestion(_ label: String) -> PalletsLogic.Question {
        return PalletsLogic.Question("Was " + label + " taken off the trailer?",
                "Its loaded record is removed. Confirm only when it was physically unloaded.", "Yes, it was unloaded", false)
    }
}
