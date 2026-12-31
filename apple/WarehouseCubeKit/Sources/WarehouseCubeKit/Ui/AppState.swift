import Foundation

/**
 * Everything the window shows, at one moment: the project, what the backend said about it,
 * the running job, and what the screen is showing. A state is never changed; the
 * `Store` replaces it with the next one.
 *
 * Documents (project, trucks, plans, …) are maps and lists as the contract describes
 * them. They are shared, never copied: do not write to them.
 */
public final class AppState {
    /** The section of the window that is open: one of the keys of `Store.SECTIONS`. */
    public internal(set) var section: String = "truck"

    /**
     * What the backend worked out about packing, pallets and the pallet plan (views, totals,
     * orders, review, results). Null until asked.
     */
    public internal(set) var wh: PyDict? = nil

    /** A pallet action is on its way to the backend, or waiting for its turn. */
    public internal(set) var whBusy: Bool = false

    /** The running pallet calculation, or null. */
    public internal(set) var whJob: WhJob? = nil

    public internal(set) var whError: String? = nil

    /** The pallet shown in the Pallets section. */
    public internal(set) var palletLabel: String? = nil

    /** The consolidation plan shown in the Consolidation section. */
    public internal(set) var consolidationId: String? = nil

    /** The answer to `bootstrap`: presets, options, limits, preferences. Null until the application has started. */
    public internal(set) var boot: PyDict? = nil

    /** Why the application could not start, or null. */
    public internal(set) var bootError: String? = nil

    /** The backend opens the file dialogs itself (true in the installed application). */
    public internal(set) var desktop: Bool = false

    /** The truck configurations the user saved for future use. */
    public internal(set) var customTrucks: JList<PyDict> = JList<PyDict>()

    /** The recently saved projects. */
    public internal(set) var recent: JList<PyDict> = JList<PyDict>()

    public internal(set) var project: PyDict = PyDict()

    /** The file the project was opened from or saved to, or null. */
    public internal(set) var path: String? = nil

    /** The project has changes that are not saved. */
    public internal(set) var dirty: Bool = false

    /** The chosen theme: `system`, `light` or `dark`. */
    public internal(set) var theme: String = "system"

    /** The theme that is on screen right now: `light` or `dark`. */
    public internal(set) var resolvedTheme: String = "light"

    /** The options of the 3D view: see `Store.DEFAULT_VIEWER`. */
    public internal(set) var viewer: PyDict = PyDict()

    public internal(set) var leftOpen: Bool = true

    public internal(set) var rightOpen: Bool = true

    /** What `check_lines` said about the freight list. */
    public internal(set) var lineProblems: JList<PyDict> = JList<PyDict>()

    /** What `check_truck` said about the selected truck. */
    public internal(set) var truckProblems: JList<PyDict> = JList<PyDict>()

    public internal(set) var usableVolumeM3: Double? = nil

    /** The plans on screen were made for other trucks, freight or settings than the current ones. */
    public internal(set) var outdated: Bool = false

    /** The running optimization, or null. */
    public internal(set) var job: Job? = nil

    public internal(set) var jobError: String? = nil

    public internal(set) var jobMessage: String? = nil

    public internal(set) var activePlanId: String? = nil

    /** The selected unit, as "<line index>#<unit>" of the active plan (stable when steps are renumbered). */
    public internal(set) var selected: String? = nil

    /** `view`, `instructions` or `adjust`. */
    public internal(set) var mode: String = "view"

    /** Loading sequence: steps 1..upTo are shown. null = everything. */
    public internal(set) var upTo: Int? = nil

    public internal(set) var playing: Bool = false

    public internal(set) var speed: Double = 1

    /** The undo history of manual adjustment, or null outside it. */
    public internal(set) var adjust: History<PyDict>? = nil

    public internal(set) var adjustBusy: Bool = false

    public internal(set) var adjustError: String? = nil

    /** The open dialog: `addTruck`, `editTruck`, `import`, `freight` or null. */
    public internal(set) var dialog: String? = nil

    public internal(set) var editTruckId: String? = nil

    /** The file the import dialog is working on. */
    public internal(set) var importFile: FileRef? = nil

    /** The question the confirmation dialog is asking, or null. */
    public internal(set) var confirm: ConfirmRequest? = nil

    /** What the top bar says is going on ("Saving…"), or null. */
    public internal(set) var busy: String? = nil

    init() {
    }

    func copy() -> AppState {
        let c = AppState()
        c.section = section
        c.wh = wh
        c.whBusy = whBusy
        c.whJob = whJob
        c.whError = whError
        c.palletLabel = palletLabel
        c.consolidationId = consolidationId
        c.boot = boot
        c.bootError = bootError
        c.desktop = desktop
        c.customTrucks = customTrucks
        c.recent = recent
        c.project = project
        c.path = path
        c.dirty = dirty
        c.theme = theme
        c.resolvedTheme = resolvedTheme
        c.viewer = viewer
        c.leftOpen = leftOpen
        c.rightOpen = rightOpen
        c.lineProblems = lineProblems
        c.truckProblems = truckProblems
        c.usableVolumeM3 = usableVolumeM3
        c.outdated = outdated
        c.job = job
        c.jobError = jobError
        c.jobMessage = jobMessage
        c.activePlanId = activePlanId
        c.selected = selected
        c.mode = mode
        c.upTo = upTo
        c.playing = playing
        c.speed = speed
        c.adjust = adjust
        c.adjustBusy = adjustBusy
        c.adjustError = adjustError
        c.dialog = dialog
        c.editTruckId = editTruckId
        c.importFile = importFile
        c.confirm = confirm
        c.busy = busy
        return c
    }
}
