import Foundation

/**
 * What the middle of the window says and decides (truck tabs, the 3D view, and under it the
 * loading sequence, the loading instructions or the manual adjustment tools), without the
 * drawing. (Java: CenterPanel; the manual adjustment tools are `AdjustModel`.)
 */
public enum CenterLogic {
    /** The speeds the loading sequence can be played at. */
    public static let SPEEDS: JList<Double> = JList<Double>.of(0.5, 1, 2, 4, 10)

    /** A distance one press of a move button moves a unit by. */
    public final class MoveStep {
        public let cm: Double
        public let label: String

        public init(_ cm: Double, _ label: String) {
            self.cm = cm
            self.label = label
        }
    }

    public static let IMPERIAL_STEPS: JList<MoveStep> = JList<MoveStep>.of(
        MoveStep(2.54, "1 in"), MoveStep(5.08, "2 in"), MoveStep(15.24, "6 in"), MoveStep(30.48, "12 in"))
    public static let METRIC_STEPS: JList<MoveStep> = JList<MoveStep>.of(
        MoveStep(1, "1 cm"), MoveStep(5, "5 cm"), MoveStep(10, "10 cm"), MoveStep(25, "25 cm"))

    // PORT: Java's `List.of()` is one object; the 3D view compares its lists by identity, so "no records" is one object here too. Never add to it.
    private static let NONE = JList<PyDict>()

    // the words of the panel that never change

    public static let OUTDATED_TITLE: String = "Freight or truck changed — re-optimize."
    public static let OUTDATED_TEXT: String = "The plan below was made for the earlier data and is outdated."
    public static let OUTDATED_BUTTON: String = "Optimize again"
    public static let OUTDATED_STAMP: String = "OUTDATED PLAN"
    public static let INVALID_TITLE: String = "INVALID plan."
    public static let INVALID_BANNER: String = "It did not pass the checks and must not be used for loading. See the reasons under Results."
    public static let VIEWING_ONLY: String = "Viewing instructions only · nothing is recorded as loaded"
    public static let NOTHING_TO_STEP: String = "This plan has no loaded units, so there is nothing to step through."

    public static func moveSteps(_ lengthUnit: String?) -> JList<MoveStep> {
        return lengthUnit == "in" || lengthUnit == "ft" ? IMPERIAL_STEPS : METRIC_STEPS
    }

    /** The words beside the loading sequence slider. */
    public static func sequenceText(_ at: Int, _ n: Int) throws -> String {
        let all: String = try Format.count(n)
        if at >= n {
            return "All " + all + " units loaded"
        }
        return "Loaded " + (try Format.count(at)) + " of " + all
    }

    /** The step the loading instructions show. */
    public static func instructionStep(_ upTo: Int?, _ n: Int) -> Int {
        return Swift.max(1, Swift.min(n, upTo ?? 1))
    }

    /** One way a unit may stand, as the orientation list names it. */
    public static func orientationText(_ o: PyDict, _ lengthUnit: String) throws -> String {
        let sizes = JList<String>()
        for key in ["l", "w", "h"] {
            let shown: Double = try Units.fromCm(Docs.num(o, key, 0), lengthUnit)
            let rounded: Double = try jParseDouble(jFixed(shown, 1))
            sizes.add(try Js.str(rounded))
        }
        return jJoin(" × ", sizes) + " " + lengthUnit + " · " + (try turnText(o))
    }

    private static func turnText(_ doc: PyDict) throws -> String {
        let turn: String = try Docs.str(doc, "turn", "")
        return Format.TURN_LABEL.getOrDefault(turn, turn)
    }

    /** The words of the tooltip of "Re-optimize the rest". */
    public static func reoptimizeTip(_ locked: Int) throws -> String {
        if locked == 0 {
            return "Lock the units that must stay where they are first"
        }
        let noun: String = locked == 1 ? "unit" : "units"
        return "Keeps the " + (try Format.count(locked)) + " locked " + noun + " in place and plans everything else again"
    }

    /** The status pill of manual adjustment for a plan that broke rules. */
    public static func invalidText(_ violations: Int) throws -> String {
        return "INVALID · " + (try Format.count(violations)) + " " + (violations == 1 ? "violation" : "violations")
    }

    /** A unit of the 3D view was clicked (its step), or nothing (nil). (Java: CenterPanel.select) */
    public static func select(_ store: Store, _ step: Int?) throws {
        let plan: PyDict? = try Store.activePlan(store.get())
        var key: String? = nil
        if let wanted = step, let p = plan {
            for placement in try Docs.maps(p, "placements") {
                if try Docs.num(placement, "step", Double.nan) == Double(wanted) {
                    key = try Project.unitKey(placement)
                    break
                }
            }
        }
        try store.select(key)
    }

    /** Can this truck be drawn? (Java: CenterPanel.sized) */
    public static func sized(_ truck: PyDict?) throws -> Bool {
        guard let t = truck else {
            return false
        }
        let length: Double = try Docs.num(t, "length_cm", 0)
        let width: Double = try Docs.num(t, "width_cm", 0)
        let height: Double = try Docs.num(t, "height_cm", 0)
        return length > 0 && width > 0 && height > 0
    }

    /** The freight line a placement speaks about, or nil. */
    static func lineOf(_ p: PyDict?, _ lines: JList<PyDict>) throws -> PyDict? {
        guard let placement = p else {
            return nil
        }
        let index: Int = try Docs.integer(placement, "line", -1)
        return index >= 0 && index < lines.size() ? lines.get(index) : nil
    }

    // ------------------------------------------------------------------ the panel as a whole

    /** A way of using the lower panel: the key for `store.setMode` and the words on its button. */
    public final class Mode {
        public let key: String
        public let label: String

        init(_ key: String, _ label: String) {
            self.key = key
            self.label = label
        }
    }

    public static let MODES: JList<Mode> = JList<Mode>.of(
        Mode("view", "View"), Mode("instructions", "Loading instructions"), Mode("adjust", "Adjust manually"))

    /** What the panel shows for a state. */
    public final class Panel {
        /** The plan on screen, or nil: then there is no lower panel. */
        public let plan: PyDict?
        /** The truck that is drawn: the plan's own, else the selected one. */
        public let truck: PyDict?
        public let placements: JList<PyDict>
        /** `view`, `instructions` or `adjust`. */
        public let mode: String
        /** An optimization is running: the buttons of the modes are disabled. */
        public let running: Bool
        /** The plan was made for earlier data: banner and stamp are shown, the view is drawn at 0.6 and paler. */
        public let outdated: Bool
        /** The banner's "Optimize again" can be pressed. */
        public let canOptimize: Bool
        /** The plan did not pass the checks: banner. */
        public let invalid: Bool
        /** There is a truck to draw; else the empty canvas is shown. */
        public let drawn: Bool
        /** The three steps to a first plan are shown over the view. */
        public let hinted: Bool
        /** "Van · 671 units loaded"; in the mode "instructions" `VIEWING_ONLY` is shown in its place. */
        public let loadedText: String

        init(_ plan: PyDict?, _ truck: PyDict?, _ placements: JList<PyDict>, _ mode: String, _ running: Bool, _ outdated: Bool,
             _ canOptimize: Bool, _ invalid: Bool, _ drawn: Bool, _ hinted: Bool, _ loadedText: String) {
            self.plan = plan
            self.truck = truck
            self.placements = placements
            self.mode = mode
            self.running = running
            self.outdated = outdated
            self.canOptimize = canOptimize
            self.invalid = invalid
            self.drawn = drawn
            self.hinted = hinted
            self.loadedText = loadedText
        }
    }

    /** (Java: CenterPanel.renderAll) */
    public static func panel(_ s: AppState) throws -> Panel {
        let plan: PyDict? = try Store.activePlan(s)
        let running: Bool = s.job != nil
        let blocker: String? = try Store.optimizeBlocker(s)
        var placements: JList<PyDict> = NONE
        var truck: PyDict? = nil
        var invalid: Bool = false
        var loaded: String = ""
        if let p = plan {
            placements = try Docs.maps(p, "placements")
            truck = try Docs.map(p, "truck")
            invalid = try !Docs.bool(p, "valid")
            let name: String = try Docs.str(truck, "name", "")
            loaded = name + " · " + (try Format.count(placements.size())) + " units loaded"
        } else {
            truck = try Store.activeTruck(s)
        }
        let drawn: Bool = try sized(truck)
        return Panel(plan, truck, placements, s.mode, running, plan != nil && s.outdated, blocker == nil && !running, invalid,
                     drawn, !drawn || plan == nil, loaded)
    }

    /**
     * Tells the 3D view what to show for a state; call its `refresh` afterwards. Nothing is told when there is
     * no truck to draw. (Java: CenterPanel.renderAll)
     */
    public static func feed(_ viewer: ViewerModel, _ s: AppState, _ panel: Panel) throws {
        if !panel.drawn {
            return
        }
        let n: Int = panel.placements.size()
        var current: Double? = nil
        if panel.mode == "instructions" && panel.plan != nil && n > 0 {
            current = Double(instructionStep(s.upTo, n))
        }
        let selected: Int? = try Store.selectedStep(panel.plan, s.selected)
        var loadLength: Double? = nil
        var lines: JList<PyDict> = NONE
        if let plan = panel.plan {
            lines = try Docs.maps(plan, "lines")
            if !s.outdated {
                loadLength = try Docs.num(Docs.map(plan, "summary"), "load_length_cm")
            }
        }
        viewer.truck = panel.truck
        viewer.lines = lines
        viewer.placements = panel.placements
        viewer.upTo = Double(s.upTo ?? n)
        viewer.current = current
        viewer.selected = selected.map { Double($0) }
        viewer.loadLength = loadLength
        viewer.inspectorOn = panel.mode == "view"
        viewer.legendOn = panel.mode == "view"
    }

    // ------------------------------------------------------------------ truck tabs

    /** The tab of one plan. */
    public final class Tab {
        /** For `store.selectPlan`. */
        public let id: String
        /** "Truck 2". */
        public let label: String
        /** How full it is: "83%". */
        public let share: String
        /** The plan did not pass the checks: the tab carries a warning sign ("Invalid plan"). */
        public let invalid: Bool
        /** The name of the truck. */
        public let tip: String
        public let selected: Bool

        init(_ id: String, _ label: String, _ share: String, _ invalid: Bool, _ tip: String, _ selected: Bool) {
            self.id = id
            self.label = label
            self.share = share
            self.invalid = invalid
            self.tip = tip
            self.selected = selected
        }
    }

    /** The tabs; none unless there are two plans or more. (Java: CenterPanel.renderTabs) */
    public static func tabs(_ s: AppState) throws -> JList<Tab> {
        let out = JList<Tab>()
        let plans: JList<PyDict> = try Docs.maps(s.project, "plans")
        if plans.size() < 2 {
            return out
        }
        let active: PyDict? = try Store.activePlan(s)
        let activeId: String? = try Docs.str(active, "id")
        for p in plans {
            let id: String? = try Docs.str(p, "id")
            let number: String = try uiNumber(p.get("load_number"))
            let share: String = try Format.percent(Docs.num(Docs.map(p, "summary"), "cube_utilization"))
            let invalid: Bool = try !Docs.bool(p, "valid")
            let name: String = try Docs.str(Docs.map(p, "truck"), "name", "")
            out.add(Tab(id ?? "", "Truck " + number, share, invalid, name, id == activeId))
        }
        return out
    }

    // ------------------------------------------------------------------ the three steps to a first plan

    /** One of the three steps to a first plan; done ones are struck out. */
    public final class HintStep {
        public let number: Int
        public let text: String
        public let done: Bool

        init(_ number: Int, _ text: String, _ done: Bool) {
            self.number = number
            self.text = text
            self.done = done
        }
    }

    /** What stands over the view while there is no plan. */
    public final class Hint {
        public let title: String
        public let steps: JList<HintStep>
        /** The button "Optimize Load" is shown. */
        public let go: Bool

        init(_ title: String, _ steps: JList<HintStep>, _ go: Bool) {
            self.title = title
            self.steps = steps
            self.go = go
        }
    }

    /** (Java: CenterPanel.Hint.render) */
    public static func hint(_ s: AppState, _ panel: Panel) throws -> Hint {
        let hasTruck: Bool = panel.drawn
        let hasLines: Bool = try !Docs.list(s.project, "lines").isEmpty()
        let steps: JList<HintStep> = JList<HintStep>.of(
            HintStep(1, "Add a truck", hasTruck),
            HintStep(2, "Import your Excel freight list", hasLines),
            HintStep(3, Touch.CLICK + " Optimize Load", false))
        let title: String = hasTruck ? "This is your empty truck, drawn to scale." : "Plan a load in three steps"
        return Hint(title, steps, hasTruck && hasLines && panel.canOptimize)
    }

    // ------------------------------------------------------------------ the loading sequence

    /** First, previous, play or pause, next, last, and the speed. */
    public final class Transport {
        /** The number of steps, and the one that is shown. */
        public let n: Int
        public let at: Int
        /** "First step" and "Previous step" can be pressed. */
        public let canGoBack: Bool
        /** "Next step" and "Last step" can be pressed. */
        public let canGoOn: Bool
        public let playing: Bool
        /** "Pause", or "Play the loading sequence". */
        public let playLabel: String
        public let speed: Double

        init(_ n: Int, _ at: Int, _ playing: Bool, _ speed: Double) {
            self.n = n
            self.at = at
            canGoBack = at > 1
            canGoOn = at < n
            self.playing = playing
            playLabel = playing ? "Pause" : "Play the loading sequence"
            self.speed = speed
        }
    }

    /** (Java: CenterPanel.Transport.render) */
    public static func transport(_ s: AppState, _ n: Int) -> Transport {
        return Transport(n, s.upTo ?? n, s.playing, s.speed)
    }

    /** The words of a speed: "0.5×". */
    public static func speedText(_ speed: Double) throws -> String {
        return try Js.str(speed) + "×"
    }

    /** Go to a step: 1 for the first, `at` - 1, `at` + 1, `n` for the last. Playing stops. (Java: CenterPanel.Transport.go) */
    public static func go(_ store: Store, _ step: Int) throws {
        try store.setPlaying(false)
        try store.setUpTo(step)
    }

    /**
     * The slider of the loading sequence (from min(1, n) to max(1, n)) was moved; at the last step everything is shown,
     * whatever is added later. (Java: CenterPanel.SequenceBar)
     */
    public static func slide(_ store: Store, _ value: Double, _ n: Int) throws {
        let step: Int = jRound(value)
        try store.setPlaying(false)
        try store.setUpTo(step >= n ? nil : step)
    }

    // ------------------------------------------------------------------ the loading instructions

    /** The instructions for one step. The slider under them calls `go`. */
    public final class Instructions {
        /** "Step 3 of 671". */
        public let stepText: String
        public let step: Int
        public let count: Int
        public let product: String
        /** "unit 1 of 12". */
        public let unit: String
        public let text: String
        /** Warnings and handling notes. */
        public let notes: JList<String>
        /** Said last and in the colour of danger; nil when the way is not blocked. */
        public let blocked: String?
        public let sku: String
        public let weight: String
        /** "Size as placed (L × W × H)". */
        public let dims: String
        public let orientation: String

        init(_ stepText: String, _ step: Int, _ count: Int, _ product: String, _ unit: String, _ text: String, _ notes: JList<String>,
             _ blocked: String?, _ sku: String, _ weight: String, _ dims: String, _ orientation: String) {
            self.stepText = stepText
            self.step = step
            self.count = count
            self.product = product
            self.unit = unit
            self.text = text
            self.notes = notes
            self.blocked = blocked
            self.sku = sku
            self.weight = weight
            self.dims = dims
            self.orientation = orientation
        }
    }

    /** The instructions of the step on screen; nil: `NOTHING_TO_STEP` is said. (Java: CenterPanel.InstructionsBar.render) */
    public static func instructions(_ s: AppState, _ plan: PyDict, _ placements: JList<PyDict>) throws -> Instructions? {
        let n: Int = placements.size()
        let step: Int = instructionStep(s.upTo, n)
        if step - 1 >= n {
            return nil
        }
        let p: PyDict = placements.get(step - 1)
        let lines: JList<PyDict> = try Docs.maps(plan, "lines")
        guard let line = try lineOf(p, lines) else {
            return nil
        }
        let lengthUnit: String? = try Store.lengthUnit(s)
        let weightUnit: String? = try Store.weightUnit(s)
        let stepText: String = "Step " + (try Format.count(step)) + " of " + (try Format.count(n))
        let name: String = try Docs.str(line, "name", "")
        let sku: String = try Docs.str(line, "sku", "")
        let product: String = !name.isEmpty ? name : !sku.isEmpty ? sku : "Freight"
        let unit: String = "unit " + (try uiNumber(p.get("unit"))) + " of " + (try uiNumber(line.get("quantity")))
        let byStep: (Int) throws -> PyDict? = { (q: Int) throws -> PyDict? in
            return q >= 1 && q <= n ? placements.get(q - 1) : nil
        }
        let text: String = try UiInstructions.instructionText(p, lines, Docs.map(plan, "truck"), byStep, lengthUnit)

        let notes = JList<String>()
        for note in try Docs.list(p, "notes") {
            notes.add(jStr(jValue(note)))
        }
        let handling: String = try Docs.str(line, "handling", "")
        if !handling.isEmpty && !notes.contains(handling) {
            notes.add(handling)
        }
        let access: String? = try Docs.str(p, "access")
        let blocked: String? = access == "blocked" ? "Earlier freight is in the way of this spot." : nil
        let kg: Double? = try Docs.num(line, "weight_kg")
        let weight: String = try kg == nil ? "unknown" : Units.formatWeight(kg, weightUnit)
        let dims: String = try Units.formatDims(Docs.num(p, "l"), Docs.num(p, "w"), Docs.num(p, "h"), lengthUnit)
        return Instructions(stepText, step, n, product, unit, text, notes, blocked, sku.isEmpty ? "–" : sku, weight, dims, try turnText(p))
    }
}

// ---------------------------------------------------------------------------------- manual adjustment

/** A distance to type, in the unit on screen; what was typed is taken when the field is left or Enter is pressed. (Java: CenterPanel.CoordInput) */
public final class CoordField {
    /** What stands in the field: written by the field itself while it is edited. */
    public var text: String = ""
    private var stored: String = ""
    public private(set) var lengthUnit: String = "cm"

    public init() {
    }

    /** The distance typed, in centimetres; nil when it is no number or nothing was changed: then the field shows the stored one again. */
    public func commit() throws -> Double? {
        let typed: Double? = try Units.parseNumber(text)
        guard let n = typed, text.jTrim() != stored else {
            text = stored
            return nil
        }
        return try Units.toCm(n, lengthUnit)
    }

    /** Show a distance. While the field is being edited, what was typed stays unless the distance itself changed. */
    public func show(_ cm: Double?, _ unit: String, _ focused: Bool) throws {
        lengthUnit = unit
        let now: String = try Units.lengthInput(cm, unit)
        if now != stored {
            stored = now
            text = now
        } else if !focused {
            text = now
        }
    }
}

/**
 * The tools of manual adjustment: the selected unit is moved by steps or to typed coordinates,
 * turned, locked or taken out; after every change the backend checks the whole plan. A unit is not
 * dragged and does not snap; the only limit here is that a move does not go below 0, all other
 * rules are the backend's (`violations`). (Java: CenterPanel.AdjustBar)
 */
public final class AdjustModel {

    /** One of the six buttons that move the unit. */
    public final class Move {
        public let label: String
        public let tip: String
        /** The coordinate it changes (x: from the front wall, y: from the left wall, z: above the floor), and which way. */
        public let axis: String
        public let direction: Int
        /** Its place in a pad of three by three. */
        public let column: Int
        public let row: Int

        init(_ label: String, _ tip: String, _ axis: String, _ direction: Int, _ column: Int, _ row: Int) {
            self.label = label
            self.tip = tip
            self.axis = axis
            self.direction = direction
            self.column = column
            self.row = row
        }
    }

    public static let MOVES: JList<Move> = JList<Move>.of(
        Move("Move toward the front wall", "Toward the front wall", "x", -1, 1, 0),
        Move("Move up", "Up", "z", 1, 2, 0),
        Move("Move toward the left wall", "Toward the left wall", "y", -1, 0, 1),
        Move("Move toward the doors", "Toward the doors", "x", 1, 1, 1),
        Move("Move toward the right wall", "Toward the right wall", "y", 1, 2, 1),
        Move("Move down", "Down", "z", -1, 2, 2))

    public static let VIOLATIONS_TITLE: String = "This arrangement breaks the loading rules"

    /** The selected unit and what can be done with it. */
    public final class Unit {
        /** "SKU #2". */
        public let name: String
        /** "step 12". */
        public let step: String
        public let locked: Bool
        /** Its place cannot be changed now: coordinates, moves and "Remove from plan" are disabled. */
        public let frozen: Bool
        /** "Lock position" or "Unlock". */
        public let lockLabel: String
        public let canLock: Bool
        /** The ways it may stand, for `turn`; empty while they are not known. */
        public let orientations: JList<String>
        /** Which of them it stands in, or -1: then `orientationPrompt` is shown. */
        public let orientation: Int
        public let orientationPrompt: String
        public let canTurn: Bool

        init(_ name: String, _ step: String, _ locked: Bool, _ frozen: Bool, _ canLock: Bool, _ orientations: JList<String>,
             _ orientation: Int, _ canTurn: Bool) {
            self.name = name
            self.step = step
            self.locked = locked
            self.frozen = frozen
            lockLabel = locked ? "Unlock" : "Lock position"
            self.canLock = canLock
            self.orientations = orientations
            self.orientation = orientation
            orientationPrompt = orientations.isEmpty() ? "Orientation" : "Turn it…"
            self.canTurn = canTurn
        }
    }

    /** Everything the tools say. */
    public final class View {
        public let valid: Bool
        /** "Valid", or "INVALID · 2 violations". */
        public let status: String
        /** "Checking…" is shown. */
        public let checking: Bool
        public let canUndo: Bool
        public let canRedo: Bool
        /** "Re-optimize the rest". */
        public let canReoptimize: Bool
        public let reoptimizeTip: String
        /** The selected unit, or nil: then `hint` is shown. */
        public let unit: Unit?
        public let hint: String
        public let canLockAll: Bool
        public let canUnlockAll: Bool
        /** "3 of 671 locked". */
        public let lockedText: String
        public let error: String?
        /** Shown under `VIOLATIONS_TITLE`; empty when no rule is broken. */
        public let violations: JList<String>

        init(_ valid: Bool, _ status: String, _ checking: Bool, _ canUndo: Bool, _ canRedo: Bool, _ canReoptimize: Bool,
             _ reoptimizeTip: String, _ unit: Unit?, _ hint: String, _ canLockAll: Bool, _ canUnlockAll: Bool, _ lockedText: String,
             _ error: String?, _ violations: JList<String>) {
            self.valid = valid
            self.status = status
            self.checking = checking
            self.canUndo = canUndo
            self.canRedo = canRedo
            self.canReoptimize = canReoptimize
            self.reoptimizeTip = reoptimizeTip
            self.unit = unit
            self.hint = hint
            self.canLockAll = canLockAll
            self.canUnlockAll = canUnlockAll
            self.lockedText = lockedText
            self.error = error
            self.violations = violations
        }
    }

    private let store: Store
    public let x = CoordField()
    public let y = CoordField()
    public let z = CoordField()
    /** Called when the ways a unit may stand have arrived: call `render` again. */
    public var onChange: () throws -> Void = {}

    /** The distances of the move buttons, in the unit on screen. */
    public private(set) var steps: JList<CenterLogic.MoveStep> = CenterLogic.METRIC_STEPS
    private var stepCm: Double = Double.nan
    private var box: PyDict? = nil
    private var orientKey: String = ""
    private var orientLoaded: String? = nil
    private var orientations = JList<PyDict>()

    public init(_ store: Store) {
        self.store = store
    }

    // ------------------------------------------------------------------ what it says

    /** `focused`: the coordinate that is being edited ("x", "y", "z"), or nil. (Java: CenterPanel.AdjustBar.render) */
    public func render(_ s: AppState, _ focused: String?) throws -> View? {
        let active: PyDict? = try Store.activePlan(s)
        guard let plan = active, s.mode == "adjust" else {
            return nil
        }
        let placements: JList<PyDict> = try Docs.maps(plan, "placements")
        let running: Bool = s.job != nil
        let busy: Bool = s.adjustBusy
        let unitName: String? = try Store.lengthUnit(s)
        let lengthUnit: String = unitName ?? "cm"
        steps = CenterLogic.moveSteps(lengthUnit)

        box = nil
        for p in placements {
            if try Project.unitKey(p) == s.selected {
                box = p
                break
            }
        }
        try askOrientations(plan)

        var locked: Int = 0
        for p in placements {
            if try Docs.bool(p, "locked") {
                locked += 1
            }
        }
        let broken: JList<PyDict> = try Docs.maps(Docs.map(plan, "validation"), "violations")
        let valid: Bool = try Docs.bool(plan, "valid")
        let status: String = try valid ? "Valid" : CenterLogic.invalidText(broken.size())
        let past: Bool = !(s.adjust?.past.isEmpty() ?? true)
        let future: Bool = !(s.adjust?.future.isEmpty() ?? true)
        let count: String = try Format.count(locked)
        let free: Bool = !busy && !running
        let hint: String = Touch.CLICK + " a unit in the 3D view to move, turn, lock or remove it. " + (locked > 0 ? count + " locked." : "")
        let lockedText: String = count + " of " + (try Format.count(placements.size())) + " locked"
        let unit: Unit? = try unitView(plan, lengthUnit, free, focused)
        return View(valid, status, busy, past && !busy, future && !busy, free && locked > 0, try CenterLogic.reoptimizeTip(locked), unit, hint,
                    free && locked != placements.size(), free && locked > 0, lockedText, s.adjustError, try AdjustModel.violationTexts(broken))
    }

    private func unitView(_ plan: PyDict, _ lengthUnit: String, _ free: Bool, _ focused: String?) throws -> Unit? {
        guard let b = box, let line = try CenterLogic.lineOf(b, Docs.maps(plan, "lines")) else {
            return nil
        }
        let locked: Bool = try Docs.bool(b, "locked")
        let frozen: Bool = !free || locked
        let sku: String = try Docs.str(line, "sku", "")
        let name: String = try sku.isEmpty ? Docs.str(line, "name", "") : sku
        try x.show(Docs.num(b, "x"), lengthUnit, focused == "x")
        try y.show(Docs.num(b, "y"), lengthUnit, focused == "y")
        try z.show(Docs.num(b, "z"), lengthUnit, focused == "z")
        let list: JList<PyDict> = known()
        let texts = JList<String>()
        for o in list {
            texts.add(try CenterLogic.orientationText(o, lengthUnit))
        }
        let current: Int = try AdjustModel.standsIn(b, list)
        let number: String = try uiNumber(b.get("unit"))
        let step: String = try uiNumber(b.get("step"))
        return Unit(name + " #" + number, "step " + step, locked, frozen, free, texts, current, !frozen && list.size() >= 2)
    }

    /** Which of the orientations a unit stands in, by its sizes; -1 for none. */
    public static func standsIn(_ box: PyDict, _ list: JList<PyDict>) throws -> Int {
        for i in 0..<list.size() {
            var alike: Bool = true
            for key in ["l", "w", "h"] {
                let a: Double = try Docs.num(list.get(i), key, 0)
                let b: Double = try Docs.num(box, key, 0)
                if !(abs(a - b) < 1e-6) {
                    alike = false
                }
            }
            if alike {
                return i
            }
        }
        return -1
    }

    /** The first fifty broken rules, and how many more there are. */
    public static func violationTexts(_ broken: JList<PyDict>) throws -> JList<String> {
        let out = JList<String>()
        for i in 0..<Swift.min(50, broken.size()) {
            let v: PyDict = broken.get(i)
            let message: String = try Docs.str(v, "message", "")
            if v.get("step") != nil {
                out.add("Step " + (try uiNumber(v.get("step"))) + ": " + message)
            } else {
                out.add(message)
            }
        }
        if broken.size() > 50 {
            out.add("and " + (try Format.count(broken.size() - 50)) + " more")
        }
        return out
    }

    private func known() -> JList<PyDict> {
        return orientKey == orientLoaded ? orientations : JList<PyDict>()
    }

    /** The ways a unit may stand follow from the line's restrictions only, not from where its units stand: asked once per line. */
    private func askOrientations(_ plan: PyDict) throws {
        guard let b = box else {
            orientKey = ""
            orientLoaded = nil
            return
        }
        let id: String? = try Docs.str(plan, "id")
        let asked: String = (id ?? "null") + "|" + (try uiNumber(b.get("line")))
        orientKey = asked
        if asked == orientLoaded {
            return
        }
        orientLoaded = asked
        orientations = JList<PyDict>()
        let line: Int = try Docs.integer(b, "line", 0)
        let answer: Promise<PyDict> = try store.api().planOrientations(plan, line)
        let taken: Promise<Void> = answer.then { [weak self] (r: PyDict) throws -> Void in
            guard let me = self, asked == me.orientLoaded else {
                return
            }
            me.orientations = try Docs.maps(r, "orientations")
            try me.onChange()
        }
        _ = taken.rescue { [weak self] (_: Error) throws -> Void in
            guard let me = self, asked == me.orientLoaded else {
                return
            }
            me.orientations = JList<PyDict>()
            try me.onChange()
        }
    }

    // ------------------------------------------------------------------ what it does

    /** The distance one press of a move button moves by: the one chosen, else the third of the list. */
    public func step() -> Double {
        for s in steps {
            if s.cm == stepCm {
                return stepCm
            }
        }
        return steps[2].cm
    }

    /** Choose the distance of the move buttons, one of `steps`. */
    public func pickStep(_ cm: Double) {
        stepCm = cm
    }

    /** Change the selected unit (or take it out, with nil from the function) and have the plan checked. */
    private func change(_ fn: @escaping (PyDict) throws -> PyDict?) throws {
        guard let b = box else {
            return
        }
        let key: String = try Project.unitKey(b)
        _ = try store.adjustPlacements { (list: JList<PyDict>) throws -> JList<PyDict> in
            let next = JList<PyDict>()
            for p in list {
                if try Project.unitKey(p) != key {
                    next.add(p)
                } else if let changed = try fn(p) {
                    next.add(changed)
                }
            }
            return next
        }
    }

    /** One press of a move button. */
    public func move(_ m: Move) throws {
        let by: Double = Double(m.direction) * step()
        try change { p in
            let now: Double = try Docs.num(p, m.axis, 0)
            return try Docs.with(p, m.axis, jMax(0, now + by))
        }
    }

    /** A coordinate field ("x", "y" or "z") was left, or Enter was pressed in it. */
    public func commit(_ axis: String) throws {
        let field: CoordField = axis == "x" ? x : axis == "y" ? y : z
        guard let cm = try field.commit() else {
            return
        }
        try change { p in try Docs.with(p, axis, cm) }
    }

    /** Stand the unit in one of its orientations, by its place in the list. */
    public func turn(_ index: Int) throws {
        if index < 0 || index >= orientations.size() {
            return
        }
        let o: PyDict = orientations.get(index)
        try change { p in try Docs.with(p, "l", o.get("l"), "w", o.get("w"), "h", o.get("h"), "turn", o.get("turn")) }
    }

    public func toggleLock() throws {
        try change { p in
            let locked: Bool = try Docs.bool(p, "locked")
            return try Docs.with(p, "locked", !locked)
        }
    }

    /** Take the unit out of the plan. */
    public func remove() throws {
        try change { _ in nil }
        try store.select(nil)
    }

    /** "Lock all" and "Unlock all". */
    public func lockAll(_ on: Bool) throws {
        _ = try store.adjustPlacements { (list: JList<PyDict>) throws -> JList<PyDict> in
            return try Docs.mapEach(list) { p in try Docs.with(p, "locked", on) }
        }
    }
}
