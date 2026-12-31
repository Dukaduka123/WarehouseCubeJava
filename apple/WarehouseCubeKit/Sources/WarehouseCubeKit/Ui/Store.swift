import Foundation

/**
 * The state of the application: the project (shaped like the contract's Project), what the
 * backend said about it, the running job, and what the screen is showing — and every action
 * that changes it.
 *
 * Everything here is used on the interface thread only. State is read with `get()`
 * or observed with `select`; it changes only through the actions of this class.
 * Backend calls go through `api()`.
 */
// PORT: a document of a wrong shape makes an action throw in Java, up to the window's handler, which
// writes it to the error output. Here an action that gives nothing back does that itself (see
// `attempt`), and one that gives a promise fails with it (see `promised`). `addTruck` throws.
public final class Store {

    /** One section of the window. */
    public final class Section {
        public let key: String
        public let label: String
        public let hint: String

        public init(_ key: String, _ label: String, _ hint: String) {
            self.key = key
            self.label = label
            self.hint = hint
        }
    }

    /** The sections of the window. "truck" is the workspace the application always had. */
    public static let SECTIONS: JList<Section> = JList<Section>.of(
            Section("truck", "Truck", "The truck, the freight list and box-by-box plans"),
            Section("freight", "Freight", "What is packed and what is still in packing"),
            Section("pallets", "Pallets", "Pallet labels, their contents and their arrangement"),
            Section("consolidation", "Consolidation", "Combine partial pallets"),
            Section("planner", "Load Planner", "Plan the trailer from pallets"),
            Section("loading", "Loading Mode", "Load pallet by pallet and confirm each one"),
            Section("results", "Results", "Pallet and trailer figures"))

    /** The options of the 3D view as they are before the user changes any. Not to be written to. */
    public static let DEFAULT_VIEWER: PyDict = Docs.of(
            "projection", "perspective", "colorBy", "sku", "labels", false, "measurements", true, "outlines", true,
            "freeSpace", true, "seeThrough", true, "ghostRemaining", false,
            "walls", Docs.of("left", true, "right", true, "front", true, "doors", true, "roof", false, "floor", true))

    /** Somebody who is told of changes; compared by identity when it is taken away. */
    private final class Listener<F> {
        let call: F

        init(_ call: F) {
            self.call = call
        }
    }

    private let home: Loop
    private let door: UiApi
    private let window: Host
    private let messages = Toasts()
    private var subscribers: [Listener<(AppState, AppState) throws -> Void>] = []
    private var state: AppState

    public init(_ backend: Backend, _ loop: Loop, _ host: Host) {
        home = loop
        door = UiApi(backend, loop)
        window = host
        let s = AppState()
        // PORT: `try!`: without an answer of the backend nothing is read that could be of a wrong kind
        s.project = try! Project.newProject(nil, Docs.of("length", "in", "weight", "lb"))
        s.viewer = Store.DEFAULT_VIEWER
        state = s
    }

    public func api() -> UiApi {
        return door
    }

    public func loop() -> Loop {
        return home
    }

    public func toasts() -> Toasts {
        return messages
    }

    public func host() -> Host {
        return window
    }

    // ------------------------------------------------------------------ reading and observing

    /** The state as it is now. */
    public func get() -> AppState {
        return state
    }

    /**
     * Be told after every change, with the state as it is now and as it was before. The
     * listener is called for every change, whatever changed. Returns what removes it again.
     */
    // PORT: what a listener throws is reported and ends there; the other listeners are still told.
    @discardableResult
    public func subscribe(_ listener: @escaping (AppState, AppState) throws -> Void) -> () -> Void {
        let entry = Listener<(AppState, AppState) throws -> Void>(listener)
        subscribers.append(entry)
        return { [weak self] in
            self?.subscribers.removeAll { $0 === entry }
        }
    }

    /**
     * One part of the state as an observable value: `store.select { s in s.dirty }`,
     * `store.select { s in s.project.get("name") }`. Its listeners are called only when
     * the selected value changes (text, numbers and flags by value, everything else by identity),
     * after the whole change was made, so everything read in a listener fits together.
     * A value with no listeners costs nothing and holds on to nothing.
     */
    public func select<T>(_ selector: @escaping (AppState) throws -> T) -> Selected<T> {
        return Selected<T>(self, selector)
    }

    func set(_ patch: (AppState) throws -> Void) rethrows {
        let before: AppState = state
        let next: AppState = before.copy()
        try patch(next)
        state = next
        let told: [Listener<(AppState, AppState) throws -> Void>] = subscribers
        for l in told {
            attempt {
                try l.call(next, before)
            }
        }
    }

    // PORT: JavaFX's `ObservableValue`: `get()` for `getValue()`, `listen` for `addListener`.
    /** One part of the state: see `Store.select`. */
    public final class Selected<T> {
        private let store: Store
        private let selector: (AppState) throws -> T
        private var changes: [Listener<(T, T) throws -> Void>] = []
        private var unsubscribe: (() -> Void)? = nil

        init(_ store: Store, _ selector: @escaping (AppState) throws -> T) {
            self.store = store
            self.selector = selector
        }

        public func get() throws -> T {
            return try selector(store.get())
        }

        /** Be told of every change, with the value before and the value now. Returns what removes the listener again. */
        @discardableResult
        public func listen(_ listener: @escaping (T, T) throws -> Void) -> () -> Void {
            let entry = Listener<(T, T) throws -> Void>(listener)
            changes.append(entry)
            if unsubscribe == nil {
                unsubscribe = store.subscribe { now, before in
                    try self.changed(now, before)
                }
            }
            return {
                self.changes.removeAll { $0 === entry }
                if self.changes.isEmpty, let end = self.unsubscribe {
                    self.unsubscribe = nil
                    end()
                }
            }
        }

        private func changed(_ now: AppState, _ before: AppState) throws {
            let a: T = try selector(before)
            let b: T = try selector(now)
            if Docs.same(a as Any?, b as Any?) {
                return
            }
            let told: [Listener<(T, T) throws -> Void>] = changes
            for l in told {
                store.attempt {
                    try l.call(a, b)
                }
            }
        }
    }

    /** Runs something; what it throws is written to the error output. */
    private func attempt(_ f: () throws -> Void) {
        do {
            try f()
        } catch {
            uiReport(error)
        }
    }

    /** Starts something that finishes later; what it throws at once is the failure of the promise. */
    private func promised<T>(_ f: () throws -> Promise<T>) -> Promise<T> {
        do {
            return try f()
        } catch {
            return Promise<T>.rejected(home, error)
        }
    }

    private func done<T>(_ value: T) -> Promise<T> {
        return Promise<T>.resolved(home, value)
    }

    private func done() -> Promise<Void> {
        return Promise<Void>.resolved(home, ())
    }

    private static func errorText(_ e: Error) -> String {
        return UiApi.errorText(e)
    }

    private func sayError(_ e: Error) {
        messages.error(Store.errorText(e))
    }

    // ------------------------------------------------------------------ selectors

    /** The selected truck: the one the project names, else the first, else null. */
    public static func activeTruck(_ s: AppState) throws -> PyDict? {
        let trucks: JList<PyDict> = try Docs.maps(s.project, "trucks")
        if let t = Docs.byKey(trucks, "id", s.project.get("active_truck_id")) {
            return t
        }
        return trucks.isEmpty() ? nil : trucks.get(0)
    }

    /** The plan on screen: the selected one, else the first, else null. */
    public static func activePlan(_ s: AppState) throws -> PyDict? {
        let plans: JList<PyDict> = try Docs.maps(s.project, "plans")
        if let p = Docs.byKey(plans, "id", s.activePlanId) {
            return p
        }
        return plans.isEmpty() ? nil : plans.get(0)
    }

    /** The display units of the project: `{length, weight}`. */
    public static func units(_ s: AppState) throws -> PyDict {
        return try jNeed(Docs.map(s.project, "units"))
    }

    /** The length unit on screen ("in", "ft", "cm", "m", "mm"). */
    public static func lengthUnit(_ s: AppState) throws -> String {
        return try jNeed(Docs.str(units(s), "length"))
    }

    /** The weight unit on screen ("lb", "kg"). */
    public static func weightUnit(_ s: AppState) throws -> String {
        return try jNeed(Docs.str(units(s), "weight"))
    }

    public static func isRunning(_ s: AppState) -> Bool {
        return s.job != nil
    }

    /** The step of the selected unit in a plan, or null. */
    public static func selectedStep(_ plan: PyDict?, _ selected: String?) throws -> Int? {
        guard let shown = plan, let key = selected, !key.isEmpty else {
            return nil
        }
        for p in try Docs.maps(shown, "placements") {
            if Project.unitKey(p) == key {
                guard let step = Docs.num(p, "step") else {
                    return nil
                }
                return jLong(step)
            }
        }
        return nil
    }

    // ------------------------------------------------------------------ theme

    /** The theme a choice comes to: "system" follows the system. */
    public func resolveTheme(_ theme: String) -> String {
        if theme != "system" {
            return theme
        }
        return window.prefersDark() ? "dark" : "light"
    }

    private func applyTheme() {
        let resolved: String = resolveTheme(state.theme)
        if resolved != state.resolvedTheme {
            set { s in s.resolvedTheme = resolved }
        }
        window.applyTheme(resolved == "dark")
    }

    /** The system changed between light and dark windows: follow it when the theme says so. */
    public func systemThemeChanged() {
        applyTheme()
    }

    // ------------------------------------------------------------------ preferences
    private var prefsTimer: LoopCancel? = nil

    private func savePrefs() {
        prefsTimer?.cancel()
        prefsTimer = home.later(400) {
            let s: AppState = self.state
            if s.boot == nil {
                return
            }
            let panels: PyDict = Docs.of("left", s.leftOpen, "right", s.rightOpen)
            let prefs: PyDict = Docs.of("units", s.project.get("units"), "theme", s.theme, "viewer", s.viewer, "panels", panels)
            Store.ignore(self.door.setPrefs(prefs))
        }
    }

    /** Nobody waits for the answer, and nobody is told of a failure. */
    private static func ignore<T>(_ p: Promise<T>) {
        p.thenRun { _ in }.rescue { _ in }
    }

    /** `theme`: "system", "light" or "dark". */
    public func setTheme(_ theme: String) {
        set { s in s.theme = theme }
        applyTheme()
        savePrefs()
    }

    /** Change options of the 3D view: the keys of `DEFAULT_VIEWER`. */
    public func setViewer(_ patch: PyDict) {
        set { s in s.viewer = Docs.merge(s.viewer, patch) }
        savePrefs()
    }

    /** Show or hide one wall of the trailer: left, right, front, doors, roof or floor. */
    public func setWall(_ wall: String, _ on: Bool) {
        attempt {
            let walls: PyDict = Docs.with(try Docs.map(state.viewer, "walls"), wall, on)
            set { s in s.viewer = Docs.with(s.viewer, "walls", walls) }
            savePrefs()
        }
    }

    /** Open or close the side panels of the Truck section. Null leaves a panel as it is. */
    public func setPanels(_ leftOpen: Bool?, _ rightOpen: Bool?) {
        set { s in
            if let left = leftOpen {
                s.leftOpen = left
            }
            if let right = rightOpen {
                s.rightOpen = right
            }
        }
        savePrefs()
    }

    /** Display units belong to the project and are remembered as the preference for new ones. */
    public func setUnits(_ length: String, _ weight: String) {
        attempt {
            let s: AppState = state
            let now: PyDict? = try Docs.map(s.project, "units")
            if length == Docs.str(now, "length") && weight == Docs.str(now, "weight") {
                return
            }
            set { n in
                n.project = Docs.with(s.project, "units", Docs.of("length", length, "weight", weight))
                n.dirty = true
            }
            savePrefs()
        }
    }

    // ------------------------------------------------------------------ start
    private var initRunning: Bool = false

    private static func prefUnits(_ boot: PyDict) throws -> PyDict {
        let units: PyDict? = try Docs.map(Docs.map(boot, "prefs"), "units")
        return Docs.of("length", Docs.str(units, "length", "in"), "weight", Docs.str(units, "weight", "lb"))
    }

    // PORT: Java's `init()`, a word Swift keeps for making objects.
    /** Start: ask the backend for its bootstrap, take the preferences, open the project given at start-up. */
    @discardableResult
    public func start() -> Promise<Void> {
        if initRunning || state.boot != nil {
            return done()
        }
        initRunning = true
        applyTheme()
        return door.bootstrap().thenRun { boot in
            try self.started(boot)
        }.rescue { e in
            self.set { s in s.bootError = Store.errorText(e) }
        }.finallyDo {
            self.initRunning = false
        }
    }

    private func started(_ boot: PyDict) throws {
        let prefs: PyDict? = try Docs.map(boot, "prefs")
        let viewer: PyDict? = try Docs.map(prefs, "viewer")
        let panels: PyDict? = try Docs.map(prefs, "panels")
        let walls: PyDict = Docs.merge(try Docs.map(Store.DEFAULT_VIEWER, "walls"), try Docs.map(viewer, "walls"))
        let customTrucks: JList<PyDict> = try Docs.maps(boot, "custom_trucks")
        let recent: JList<PyDict> = try Docs.maps(boot, "recent")
        let project: PyDict = try Project.newProject(boot, Store.prefUnits(boot))
        set { s in
            s.boot = boot
            s.bootError = nil
            s.desktop = Docs.bool(boot, "desktop")
            s.customTrucks = customTrucks
            s.recent = recent
            s.theme = Docs.str(prefs, "theme", "system")
            s.viewer = Docs.with(Docs.merge(Store.DEFAULT_VIEWER, viewer), "walls", walls)
            s.leftOpen = Docs.bool(panels, "left", true)
            s.rightOpen = Docs.bool(panels, "right", true)
            s.project = project
            s.path = nil
            s.dirty = false
        }
        applyTheme()
        watchDirty()
        watchWarehouse()
        if let startup = Docs.str(boot, "startup_project"), !startup.isEmpty {
            openProject(startup)
        }
    }

    /** Forget why the start failed, before trying again with `start()`. */
    public func clearBootError() {
        set { s in s.bootError = nil }
    }

    // ------------------------------------------------------------------ confirmation

    /**
     * Ask the user to confirm something in the one confirmation dialog. Settles with true when
     * the user confirmed, false when they cancelled or closed the dialog.
     *
     * description: more words under the title, or null
     * confirm: the text of the confirming button, or null for "Confirm"
     */
    public func ask(_ title: String, _ description: String?, _ confirm: String?, _ destructive: Bool) -> Promise<Bool> {
        let answer = Promise<Bool>(home)
        set { s in s.confirm = ConfirmRequest(title, description, confirm, destructive, answer) }
        return answer
    }

    public func ask(_ title: String, _ description: String?, _ confirm: String?) -> Promise<Bool> {
        return ask(title, description, confirm, false)
    }

    /** The user's answer to the question on screen. */
    public func answer(_ ok: Bool) {
        let c: ConfirmRequest? = state.confirm
        set { s in s.confirm = nil }
        c?.resolve.resolve(ok)
    }

    // ------------------------------------------------------------------ checks that follow every change
    private var checkTimer: LoopCancel? = nil
    private var checkRun: Int = 0
    private var pendingLines: Bool = false
    private var pendingTruck: Bool = false
    private var pendingHash: Bool = false

    /** The trucks an optimization is started with: the selected one, or all of them in the order listed. */
    public static func trucksToPlan(_ project: PyDict) throws -> JList<PyDict> {
        let trucks: JList<PyDict> = try Docs.maps(project, "trucks")
        if Docs.str(try Docs.map(project, "settings"), "planning") == "multi" {
            return trucks
        }
        let out = JList<PyDict>()
        if let truck = Docs.byKey(trucks, "id", project.get("active_truck_id")) {
            out.add(truck)
        } else if !trucks.isEmpty() {
            out.add(trucks.get(0))
        }
        return out
    }

    /** The hash of what an optimization would be started with now. Every plan of one run carries that hash. */
    private func currentHash(_ project: PyDict) throws -> Promise<String?> {
        let trucks: JList<PyDict> = try Store.trucksToPlan(project)
        if trucks.isEmpty() {
            return Promise<String?>.resolved(home, nil)
        }
        let lines: JList<PyDict> = try Docs.maps(project, "lines")
        let settings: PyDict? = try Docs.map(project, "settings")
        return door.inputHash(trucks, lines, settings).then { (r: PyDict) -> String? in
            Docs.str(r, "hash")
        }
    }

    private func runChecks(_ lines: Bool, _ truckToo: Bool, _ hash: Bool) throws {
        checkRun += 1
        let mine: Int = checkRun
        let s: AppState = state
        let project: PyDict = s.project
        let truck: PyDict? = try Store.activeTruck(s)
        if lines {
            let list: JList<PyDict> = try Docs.maps(project, "lines")
            let asked: Promise<PyDict> = list.isEmpty() ? done(Docs.of("problems", PyList())) : door.checkLines(list)
            asked.thenRun { r in
                if mine == self.checkRun {
                    let problems: JList<PyDict> = try Docs.maps(r, "problems")
                    self.set { n in n.lineProblems = problems }
                }
            }.rescue { _ in }
        }
        if truckToo {
            var asked: Promise<PyDict> = done(Docs.of("problems", PyList(), "usable_volume_m3", nil))
            if let t = truck {
                asked = door.checkTruck(t)
            }
            asked.thenRun { r in
                if mine == self.checkRun {
                    let problems: JList<PyDict> = try Docs.maps(r, "problems")
                    let usable: Double? = Docs.num(r, "usable_volume_m3")
                    self.set { n in
                        n.truckProblems = problems
                        n.usableVolumeM3 = usable
                    }
                }
            }.rescue { _ in }
        }
        let stored: Any? = project.get("plans")
        let plans: JList<PyDict> = try Docs.maps(stored)
        if hash && !plans.isEmpty() {
            // when the backend cannot say, what the change itself implied is kept
            try currentHash(project).thenRun { h in
                let current = JMap<String, String?>()
                for plan in plans {
                    if let id = Docs.str(plan, "id") {
                        current.put(id, h)
                    }
                }
                if mine == self.checkRun && Docs.same(self.state.project.get("plans"), stored) {
                    let outdated: Bool = Project.plansOutdated(plans, current)
                    self.set { n in n.outdated = outdated }
                }
            }.rescue { _ in }
        }
    }

    private func scheduleChecks(_ lines: Bool, _ truck: Bool, _ hash: Bool) {
        pendingLines = pendingLines || lines
        pendingTruck = pendingTruck || truck
        pendingHash = pendingHash || hash
        checkTimer?.cancel()
        checkTimer = home.later(250) {
            let l: Bool = self.pendingLines
            let t: Bool = self.pendingTruck
            let h: Bool = self.pendingHash
            self.pendingLines = false
            self.pendingTruck = false
            self.pendingHash = false
            try self.runChecks(l, t, h)
        }
    }

    /**
     * Change the project. The flags say the change touches what plans are made from (trucks,
     * freight, settings): existing plans are then outdated until the backend says the hash
     * is the same after all.
     */
    private func change(_ lines: Bool, _ truck: Bool, _ settings: Bool, _ make: (PyDict) throws -> PyDict) throws {
        let s: AppState = state
        let project: PyDict = try make(s.project)
        if project === s.project {
            return
        }
        let touches: Bool = lines || truck || settings
        let hasPlans: Bool = try !Docs.list(project, "plans").isEmpty()
        set { n in
            n.project = project
            n.dirty = true
            n.outdated = touches && hasPlans ? true : s.outdated
            if touches && s.mode == "adjust" {
                n.mode = "view"
                n.adjust = nil
            }
        }
        if touches {
            scheduleChecks(lines, truck, true)
        }
    }

    /** `change` for the actions that do not throw. */
    private func mutate(_ lines: Bool, _ truck: Bool, _ settings: Bool, _ make: (PyDict) throws -> PyDict) {
        attempt {
            try change(lines, truck, settings, make)
        }
    }

    // ------------------------------------------------------------------ trucks

    /**
     * Add a truck made from a template (a preset's or saved configuration's truck, another truck,
     * or null for an empty one) and select it. The name is made unique.
     */
    @discardableResult
    public func addTruck(_ template: PyDict?, _ name: String?, _ presetKey: String?) throws -> PyDict {
        let taken = JList<String>()
        for t in try Docs.maps(state.project, "trucks") {
            if let n = Docs.str(t, "name") {
                taken.add(n)
            }
        }
        let truck: PyDict = try Project.truckFrom(template, name, taken, presetKey)
        try change(false, true, false) { p in
            let trucks: JList<PyDict> = Docs.append(try Docs.maps(p, "trucks"), truck)
            return Docs.with(p, "trucks", trucks, "active_truck_id", truck.get("id"))
        }
        return truck
    }

    @discardableResult
    public func addTruck(_ template: PyDict?, _ name: String?) throws -> PyDict {
        return try addTruck(template, name, nil)
    }

    /** Put a changed truck in the place of the one with the same id. */
    public func updateTruck(_ truck: PyDict) {
        mutate(false, true, false) { p in
            Docs.with(p, "trucks", Docs.replaceByKey(try Docs.maps(p, "trucks"), "id", truck.get("id"), truck))
        }
    }

    public func duplicateTruck(_ id: String) {
        attempt {
            if let src = Docs.byKey(try Docs.maps(state.project, "trucks"), "id", id) {
                try addTruck(src, Docs.str(src, "name"), Docs.str(src, "preset"))
            }
        }
    }

    private static func isText(_ v: Any?, _ text: String) -> Bool {
        return (v as? String) == text
    }

    public func removeTruck(_ id: String) {
        mutate(false, true, false) { p in
            let trucks: JList<PyDict> = Docs.filter(try Docs.maps(p, "trucks")) { t in !Store.isText(t.get("id"), id) }
            var settings: PyDict = try jNeed(Docs.map(p, "settings"))
            var active: Any? = p.get("active_truck_id")
            if Store.isText(active, id) {
                active = trucks.isEmpty() ? nil : trucks.get(0).get("id")
            }
            if Store.isText(settings.get("auto_truck_id"), id) {
                settings = Docs.with(settings, "auto_truck_id", nil)
            }
            return Docs.with(p, "trucks", trucks, "active_truck_id", active, "settings", settings)
        }
    }

    public func setActiveTruck(_ id: String) {
        mutate(false, true, false) { p in
            Store.isText(p.get("active_truck_id"), id) ? p : Docs.with(p, "active_truck_id", id)
        }
    }

    /** Move a truck one place up (`by` = -1) or down (+1) in the list. */
    public func moveTruck(_ id: String, _ by: Int) {
        mutate(false, true, false) { p in
            let list: JList<PyDict> = try Docs.maps(p, "trucks")
            var i: Int = -1
            for k in 0..<list.size() {
                if Store.isText(list.get(k).get("id"), id) {
                    i = k
                    break
                }
            }
            let j: Int = i + by
            if i < 0 || j < 0 || j >= list.size() {
                return p
            }
            let trucks: JList<PyDict> = list.copy()
            trucks.swap(i, j)
            return Docs.with(p, "trucks", trucks)
        }
    }

    /** Save a truck for future use under a label. `key`: the saved configuration to replace, or null for a new one. */
    @discardableResult
    public func saveCustomTruck(_ truck: PyDict, _ label: String, _ key: String?) -> Promise<Void> {
        return door.saveCustomTruck(label, truck, key).thenRun { r in
            let custom: JList<PyDict> = try Docs.maps(r, "custom_trucks")
            self.set { s in s.customTrucks = custom }
            self.messages.success("\"" + label + "\" saved for future use.")
        }.rescue { e in
            self.sayError(e)
        }
    }

    @discardableResult
    public func deleteCustomTruck(_ key: String?) -> Promise<Void> {
        return door.deleteCustomTruck(key).thenRun { r in
            let custom: JList<PyDict> = try Docs.maps(r, "custom_trucks")
            self.set { s in s.customTrucks = custom }
        }.rescue { e in
            self.sayError(e)
        }
    }

    // ------------------------------------------------------------------ freight

    /** Replace the freight list. What is known about the imported file stays as it is. */
    public func setLines(_ lines: JList<PyDict>) {
        mutate(true, false, false) { p in
            Docs.with(p, "lines", lines, "import_info", p.get("import_info"))
        }
    }

    /** Replace the freight list and what is known about the file it came from (null: nothing). */
    public func setLines(_ lines: JList<PyDict>, _ importInfo: PyDict?) {
        mutate(true, false, false) { p in
            Docs.with(p, "lines", lines, "import_info", importInfo)
        }
    }

    /** Change fields of one freight record. */
    public func updateLine(_ id: String, _ patch: PyDict) {
        mutate(true, false, false) { p in
            let lines: JList<PyDict> = Docs.mapEach(try Docs.maps(p, "lines")) { l in
                Store.isText(l.get("id"), id) ? Docs.merge(l, patch) : l
            }
            return Docs.with(p, "lines", lines)
        }
    }

    public func addLine(_ line: PyDict) {
        mutate(true, false, false) { p in
            Docs.with(p, "lines", Docs.append(try Docs.maps(p, "lines"), line))
        }
    }

    public func removeLines(_ ids: JSet<String>) {
        mutate(true, false, false) { p in
            let lines: JList<PyDict> = Docs.filter(try Docs.maps(p, "lines")) { l in
                guard let id = Docs.str(l, "id") else {
                    return true
                }
                return !ids.contains(id)
            }
            return Docs.with(p, "lines", lines)
        }
    }

    // ------------------------------------------------------------------ settings and name

    /** Change optimization settings. */
    public func setSettings(_ patch: PyDict) {
        mutate(false, false, true) { p in
            Docs.with(p, "settings", Docs.merge(try Docs.map(p, "settings"), patch))
        }
    }

    public func setName(_ name: String) {
        mutate(false, false, false) { p in
            Store.isText(p.get("name"), name) ? p : Docs.with(p, "name", name)
        }
    }

    // ------------------------------------------------------------------ what the screen shows

    public func selectPlan(_ id: String) {
        let now: AppState = state
        if id == now.activePlanId {
            return
        }
        set { s in
            s.activePlanId = id
            s.selected = nil
            s.upTo = now.mode == "instructions" ? 1 : nil
            s.playing = false
            s.adjust = nil
            s.adjustError = nil
            s.mode = now.mode == "adjust" ? "view" : now.mode
        }
    }

    /** Select a unit by its key (see `Project.unitKey`), or nothing with null. */
    public func select(_ key: String?) {
        set { s in s.selected = key }
    }

    /** How many units the plan has; none without a plan. */
    private static func steps(_ plan: PyDict?) throws -> Int {
        return try Docs.list(plan, "placements").size()
    }

    /** `mode`: "view", "instructions" or "adjust". */
    public func setMode(_ mode: String) {
        attempt {
            let s: AppState = state
            if s.mode == mode {
                return
            }
            let plan: PyDict? = try Store.activePlan(s)
            let n: Int = try Store.steps(plan)
            if mode == "instructions" {
                set { x in
                    x.mode = mode
                    x.upTo = n > 0 ? Swift.min(s.upTo ?? 1, n) : nil
                    x.playing = false
                    x.adjust = nil
                    x.selected = nil
                }
            } else if mode == "adjust" {
                var history: History<PyDict>? = nil
                if let p = plan {
                    history = History<PyDict>.startHistory(p)
                }
                set { x in
                    x.mode = mode
                    x.upTo = nil
                    x.playing = false
                    x.adjust = history
                    x.adjustError = nil
                }
            } else {
                set { x in
                    x.mode = mode
                    x.upTo = nil
                    x.playing = false
                    x.adjust = nil
                }
            }
        }
    }

    /** Show the loading sequence up to a step (kept inside 1..number of steps), or everything with null. */
    public func setUpTo(_ step: Int?) {
        attempt {
            let n: Int = try Store.steps(Store.activePlan(state))
            var value: Int? = nil
            if let wanted = step {
                value = Swift.max(n > 0 ? 1 : 0, Swift.min(n, wanted))
            }
            set { s in s.upTo = value }
        }
    }

    public func setPlaying(_ playing: Bool) {
        attempt {
            let s: AppState = state
            let n: Int = try Store.steps(Store.activePlan(s))
            let atEnd: Bool = s.upTo == nil || (s.upTo ?? 0) >= n
            set { x in
                if playing && n > 0 && atEnd {
                    x.upTo = 1
                }
                x.playing = playing
            }
        }
    }

    public func setSpeed(_ speed: Double) {
        set { s in s.speed = speed }
    }

    /** Open a dialog ("addTruck", "editTruck", "import", "freight") or close the open one with null. */
    public func openDialog(_ dialog: String?) {
        set { s in s.dialog = dialog }
    }

    /** Open the truck editor for a truck. */
    public func openDialog(_ dialog: String?, _ editTruckId: String?) {
        set { s in
            s.dialog = dialog
            s.editTruckId = editTruckId
        }
    }

    /** Open the import dialog for a file. */
    public func openDialog(_ dialog: String?, _ importFile: FileRef?) {
        set { s in
            s.dialog = dialog
            s.importFile = importFile
        }
    }

    // ------------------------------------------------------------------ optimization

    private func adoptPlans(_ plans: JList<PyDict>, _ remaining: PyList) {
        let s: AppState = state
        set { n in
            n.project = Docs.with(s.project, "plans", plans, "remaining", remaining)
            n.dirty = true
            n.outdated = false
            n.activePlanId = plans.isEmpty() ? nil : Docs.str(plans.get(0), "id")
            n.selected = nil
            n.upTo = nil
            n.playing = false
            n.mode = "view"
            n.adjust = nil
            n.adjustError = nil
        }
        scheduleChecks(false, false, true)
    }

    private static func orText(_ text: String?, _ otherwise: String) -> String {
        guard let t = text, !t.isEmpty else {
            return otherwise
        }
        return t
    }

    private func finishJob(_ job: Job, _ status: PyDict) throws {
        let result: PyDict? = try Docs.map(status, "result")
        if Store.isText(status.get("state"), "error") {
            let error: String = Store.orText(Docs.str(status, "error"), "The optimization failed.")
            set { s in
                s.job = nil
                s.jobError = error
            }
            return
        }
        let plans: JList<PyDict> = try Docs.maps(result, "plans")
        let cancelled: Bool = Store.isText(status.get("state"), "cancelled") || Py.truthy(result?.get("cancelled"))
        let message: String? = Docs.str(result, "message")
        if plans.isEmpty() {
            set { s in
                s.job = nil
                s.jobMessage = nil
                s.jobError = cancelled ? nil : Store.orText(message, "No plan could be made.")
            }
            if cancelled {
                messages.info(Store.orText(message, "Optimization cancelled. No plan was found before it stopped."))
            }
            return
        }
        set { s in
            s.job = nil
            s.jobError = nil
            s.jobMessage = message
        }
        if let replaced = job.replacePlanId {
            let s: AppState = state
            let current: JList<PyDict> = try Docs.maps(s.project, "plans")
            let old: PyDict? = Docs.byKey(current, "id", replaced)
            let loadNumber: Any? = old?.get("load_number") ?? plans.get(0).get("load_number")
            let fresh: PyDict = Docs.with(plans.get(0), "load_number", loadNumber)
            let next: JList<PyDict> = Docs.replaceByKey(current, "id", replaced, fresh)
            let remaining: Any? = result?.get("remaining") ?? s.project.get("remaining")
            // one more step of the history, so Undo brings back the arrangement from before
            var history: History<PyDict> = History<PyDict>.startHistory(fresh)
            if let h = s.adjust, Store.isText(h.present.get("id"), replaced) {
                history = History<PyDict>.commit(h, fresh)
            }
            set { n in
                n.project = Docs.with(s.project, "plans", next, "remaining", remaining)
                n.dirty = true
                n.activePlanId = Docs.str(fresh, "id")
                n.selected = nil
                n.mode = "adjust"
                n.adjustError = nil
                n.upTo = nil
                n.adjust = history
            }
            scheduleChecks(false, false, true)
        } else {
            adoptPlans(plans, try Docs.list(result, "remaining"))
        }
        if cancelled {
            messages.info(Store.orText(message, "Optimization cancelled. Showing the best plan found before it stopped."))
        }
    }

    private func poll(_ jobId: String) {
        home.later(200) {
            self.tickJob(jobId)
        }
    }

    private func tickJob(_ jobId: String) {
        guard let job = state.job, job.id == jobId else {
            return
        }
        door.jobStatus(jobId).thenRun { status in
            guard let now = self.state.job, now.id == jobId else {
                return
            }
            if Store.isText(status.get("state"), "running") {
                self.set { s in s.job = now.withStatus(status) }
                self.home.later(350) {
                    self.tickJob(jobId)
                }
            } else {
                try self.finishJob(now, status)
            }
        }.rescue { e in
            self.set { s in
                s.job = nil
                s.jobError = Store.errorText(e)
            }
        }
    }

    /** Why the Optimize button cannot be used right now, or null. */
    public static func optimizeBlocker(_ s: AppState) throws -> String? {
        if s.whJob != nil {
            return "Wait for the pallet planning to finish, or cancel it."
        }
        let trucks: JList<PyDict> = try Docs.maps(s.project, "trucks")
        if trucks.isEmpty() {
            return "Add a truck first (step 1)."
        }
        if try Docs.list(s.project, "lines").isEmpty() {
            return "Import or enter freight first (step 2)."
        }
        if !s.truckProblems.isEmpty() {
            return "The truck has a problem: fix it in step 1."
        }
        let bad = JSet<String>()
        for p in s.lineProblems {
            if isText(p.get("severity"), "error") {
                bad.add(Js.stringify(p.get("line_id")))
            }
        }
        let errors: Int = bad.size()
        if errors > 0 {
            let has: String = errors == 1 ? "record has" : "records have"
            let them: String = errors == 1 ? "it" : "them"
            return String(errors) + " freight " + has + " an error: fix or remove " + them + " in the freight table."
        }
        let settings: PyDict = try jNeed(Docs.map(s.project, "settings"))
        if isText(settings.get("planning"), "multi") && Py.truthy(settings.get("auto_allocate"))
                && Docs.byKey(trucks, "id", settings.get("auto_truck_id")) == nil {
            return "Choose which truck type to add automatically."
        }
        return nil
    }

    /** Start an optimization of the project as it is, unless one is running or something blocks it. */
    @discardableResult
    public func optimize() -> Promise<Void> {
        return promised {
            let s: AppState = state
            if try s.job != nil || Store.optimizeBlocker(s) != nil {
                return done()
            }
            let project: PyDict = s.project
            let trucks: JList<PyDict> = try Store.trucksToPlan(project)
            let lines: JList<PyDict> = try Docs.maps(project, "lines")
            let settings: PyDict? = try Docs.map(project, "settings")
            return startJob(trucks, lines, settings, nil, nil).rescue { e in
                self.jobFailed(e)
            }
        }
    }

    /** Asks for an optimization and follows it; `replacePlanId`: the plan whose place the result takes, or null. */
    private func startJob(_ trucks: JList<PyDict>, _ lines: JList<PyDict>, _ settings: PyDict?, _ keep: PyDict?,
                          _ replacePlanId: String?) -> Promise<Void> {
        set { n in
            n.jobError = nil
            n.jobMessage = nil
            n.job = Job("", nil, replacePlanId, false)
        }
        return door.optimizeStart(trucks, lines, settings, keep).thenRun { r in
            let jobId: String = try jNeed(Docs.str(r, "job_id"))
            self.set { n in n.job = Job(jobId, nil, replacePlanId, false) }
            self.poll(jobId)
        }
    }

    private func jobFailed(_ e: Error) {
        set { n in
            n.job = nil
            n.jobError = Store.errorText(e)
        }
    }

    /** Ask the running optimization to stop. The best plan found so far is shown. */
    @discardableResult
    public func cancelJob() -> Promise<Void> {
        guard let job = state.job, !job.id.isEmpty, !job.cancelling else {
            return done()
        }
        set { s in s.job = job.withCancelling(true) }
        return door.jobCancel(job.id).thenRun { status in
            if let now = self.state.job, now.id == job.id, !Store.isText(status.get("state"), "running") {
                try self.finishJob(now, status)
            }
        }.rescue { e in
            self.sayError(e)
            if let now = self.state.job, now.id == job.id {
                self.set { s in s.job = now.withCancelling(false) }
            }
        }
    }

    // ------------------------------------------------------------------ manual adjustment

    private func showAdjusted(_ h: History<PyDict>) throws {
        let s: AppState = state
        let plan: PyDict = h.present
        // the plan on screen is the one being adjusted, whatever id the backend gave its versions
        let shown: Any? = try Store.activePlan(s)?.get("id")
        let plans: JList<PyDict> = Docs.mapEach(try Docs.maps(s.project, "plans")) { p in
            shown != nil && Docs.same(p.get("id"), shown) ? plan : p
        }
        set { n in
            n.adjust = h
            n.project = Docs.with(s.project, "plans", plans)
            n.activePlanId = Docs.str(plan, "id")
            n.dirty = true
        }
    }

    /**
     * Send a changed arrangement to the backend's check and show what it says. `change`
     * gets the placements of the plan being adjusted and returns the changed list, or null for
     * no change. Settles with whether the change was made.
     */
    @discardableResult
    public func adjustPlacements(_ change: (JList<PyDict>) throws -> JList<PyDict>?) -> Promise<Bool> {
        return promised {
            let s: AppState = state
            guard let h = s.adjust, !s.adjustBusy else {
                return done(false)
            }
            guard let next = try change(Docs.maps(h.present, "placements")) else {
                return done(false)
            }
            set { n in
                n.adjustBusy = true
                n.adjustError = nil
            }
            let changed: PyDict = Docs.with(h.present, "placements", next, "edited", true)
            return door.planCheck(changed).then { (r: PyDict) throws -> Bool in
                guard let now = self.state.adjust, now === h else {
                    return false
                }
                let plan: PyDict = try jNeed(Docs.map(r, "plan"))
                try self.showAdjusted(History<PyDict>.commit(h, plan))
                return true
            }.rescue { e in
                self.set { n in n.adjustError = Store.errorText(e) }
                return false
            }.finallyDo {
                self.set { n in n.adjustBusy = false }
            }
        }
    }

    public func adjustUndo() {
        if let h = state.adjust, !h.past.isEmpty(), !state.adjustBusy {
            attempt {
                try showAdjusted(History<PyDict>.undo(h))
            }
        }
    }

    public func adjustRedo() {
        if let h = state.adjust, !h.future.isEmpty(), !state.adjustBusy {
            attempt {
                try showAdjusted(History<PyDict>.redo(h))
            }
        }
    }

    /** Keep every locked unit where it is and plan the rest of that truck's freight again. */
    @discardableResult
    public func reoptimizeRest() -> Promise<Void> {
        return promised {
            let s: AppState = state
            guard let first = try s.adjust?.present ?? Store.activePlan(s), s.job == nil, !s.adjustBusy else {
                return done()
            }
            // a locked unit that stands on freight stays only if that freight stays too
            let under: JList<Int> = try Project.unlockedSupports(Docs.maps(first, "placements"))
            if under.isEmpty() {
                return done(first).thenAsync { (plan: PyDict) throws -> Promise<Void> in
                    try self.planRest(plan)
                }
            }
            let one: Bool = under.size() == 1
            var text: String = one ? "1 unit that is not locked carries" : String(under.size()) + " units that are not locked carry"
            text += " a locked unit. To keep the locked units where they are, "
            text += one ? "it has" : "they have"
            text += " to stay too and will be locked."
            let asked: Promise<Bool> = ask("Lock what the locked units stand on?", text, one ? "Lock it and continue" : "Lock them and continue")
            let ready: Promise<PyDict?> = asked.thenAsync { (ok: Bool) throws -> Promise<PyDict?> in
                if !ok {
                    return Promise<PyDict?>.resolved(self.home, nil)
                }
                return self.lock(JSet<Int>(under)).then { (changed: Bool) throws -> PyDict? in
                    if !changed {
                        return nil
                    }
                    return self.state.adjust?.present ?? first
                }
            }
            return ready.thenAsync { (plan: PyDict?) throws -> Promise<Void> in
                guard let p = plan else {
                    return self.done()
                }
                return try self.planRest(p)
            }
        }
    }

    /** Lock the units of these steps. */
    private func lock(_ steps: JSet<Int>) -> Promise<Bool> {
        return adjustPlacements { list in
            Docs.mapEach(list) { p in
                if let step = Docs.num(p, "step"), steps.contains(jLong(step)) {
                    return Docs.with(p, "locked", true)
                }
                return p
            }
        }
    }

    // PORT: a plan without a truck is an error; Java sends the backend a list with null in it.
    /** Plan the freight of a plan again around its locked units. */
    private func planRest(_ plan: PyDict) throws -> Promise<Void> {
        let steps = PyList()
        for p in try Docs.maps(plan, "placements") {
            if Py.truthy(p.get("locked")) {
                steps.add(p.get("step"))
            }
        }
        let trucks: JList<PyDict> = JList<PyDict>.of(try jNeed(Docs.map(plan, "truck")))
        let lines: JList<PyDict> = try Docs.maps(plan, "lines")
        let settings: PyDict? = try Docs.map(plan, "settings")
        let keep: PyDict = Docs.of("plan", plan, "steps", steps)
        return startJob(trucks, lines, settings, keep, Docs.str(plan, "id")).rescue { e in
            self.jobFailed(e)
            self.sayError(e)
        }
    }

    // ------------------------------------------------------------------ files

    /** Tell the user where a file went. Returns false when the user cancelled the save. */
    @discardableResult
    public func announce(_ result: PyDict, _ what: String) -> Bool {
        if Py.truthy(result.get("cancelled")) {
            return false
        }
        if let download = Docs.str(result, "download"), !download.isEmpty, !state.desktop {
            window.download(download)
        }
        messages.success(what + " saved", Docs.str(result, "saved"))
        return true
    }

    private func confirmDiscard(_ action: String) -> Promise<Bool> {
        if !state.dirty {
            return done(true)
        }
        return ask("Discard unsaved changes?", "This project has changes that are not saved. " + action + " discards them.",
                   "Discard changes", true)
    }

    private var replaced: [Listener<() throws -> Void>] = []

    /**
     * Be told when the project in the window is replaced by another one (a new project, a
     * project that was opened), before the new one is on screen. Returns what removes the listener.
     */
    @discardableResult
    public func onProjectReplaced(_ listener: @escaping () throws -> Void) -> () -> Void {
        let entry = Listener<() throws -> Void>(listener)
        replaced.append(entry)
        return { [weak self] in
            self?.replaced.removeAll { $0 === entry }
        }
    }

    private func resetView(_ extra: (AppState) -> Void) {
        let told: [Listener<() throws -> Void>] = replaced
        for r in told {
            attempt(r.call)
        }
        set { s in
            s.lineProblems = JList<PyDict>()
            s.truckProblems = JList<PyDict>()
            s.usableVolumeM3 = nil
            s.outdated = false
            s.job = nil
            s.jobError = nil
            s.jobMessage = nil
            s.selected = nil
            s.mode = "view"
            s.upTo = nil
            s.playing = false
            s.adjust = nil
            s.adjustError = nil
            s.dialog = nil
            s.wh = nil
            s.whJob = nil
            s.whError = nil
            s.palletLabel = nil
            s.consolidationId = nil
            extra(s)
        }
        scheduleChecks(true, true, true)
    }

    /** While an optimization runs the project cannot be replaced: says so and gives true. */
    private func refusedWhileRunning() -> Bool {
        if state.job == nil {
            return false
        }
        messages.error("Cancel the running optimization first.")
        return true
    }

    /** Start a new, empty project (after asking about unsaved changes). */
    @discardableResult
    public func newProjectAction() -> Promise<Void> {
        if refusedWhileRunning() {
            return done()
        }
        return confirmDiscard("Starting a new project").thenRun { ok in
            if !ok {
                return
            }
            let s: AppState = self.state
            let project: PyDict = try Project.newProject(s.boot, Store.units(s))
            self.resetView { n in
                n.project = project
                n.path = nil
                n.dirty = false
                n.activePlanId = nil
            }
        }
    }

    private func adoptOpened(_ r: PyDict) throws {
        guard let opened = try Docs.map(r, "project"), !Py.truthy(r.get("cancelled")) else {
            return
        }
        let s: AppState = state
        let project: PyDict = try Project.normalizeProject(opened, s.boot, Store.units(s))
        let plans: JList<PyDict> = try Docs.maps(project, "plans")
        let recent: JList<PyDict> = try r.get("recent") != nil ? Docs.maps(r, "recent") : s.recent
        resetView { n in
            n.project = project
            n.path = Docs.str(r, "path")
            n.dirty = false
            n.activePlanId = plans.isEmpty() ? nil : Docs.str(plans.get(0), "id")
            n.recent = recent
        }
        messages.success("Opened \"" + Docs.str(project, "name", "null") + "\"")
        for n in try Docs.list(r, "notices") {
            messages.info(jStr(n))
        }
    }

    /**
     * Open a project: by path (recent list), through the backend's file dialog (path null, when
     * the backend has one), or from a file the user chooses in the window.
     */
    @discardableResult
    public func openProject(_ path: String?) -> Promise<Void> {
        if refusedWhileRunning() {
            return done()
        }
        return confirmDiscard("Opening another project").thenAsync { (ok: Bool) throws -> Promise<Void> in
            if !ok {
                return self.done()
            }
            if path == nil && !self.state.desktop {
                return self.pickFile(".warehousecube,application/json").thenAsync { (file: FileRef?) throws -> Promise<Void> in
                    guard let f = file else {
                        return self.done()
                    }
                    return self.openProjectFile(f, true)
                }
            }
            self.set { s in s.busy = "Opening…" }
            return self.opening(self.door.projectOpen(path))
        }
    }

    /** What follows once the backend was asked for a project. */
    private func opening(_ asked: Promise<PyDict>) -> Promise<Void> {
        return untilDone(asked.thenRun { r in
            try self.adoptOpened(r)
        })
    }

    /** Says a failure, and takes away what the top bar says is going on. */
    private func untilDone(_ work: Promise<Void>) -> Promise<Void> {
        return work.rescue { e in
            self.sayError(e)
        }.finallyDo {
            self.set { s in s.busy = nil }
        }
    }

    @discardableResult
    public func openProjectFile(_ file: FileRef) -> Promise<Void> {
        return openProjectFile(file, false)
    }

    /** Open a project from a file's content. `confirmed`: the user was already asked about unsaved changes. */
    @discardableResult
    public func openProjectFile(_ file: FileRef, _ confirmed: Bool) -> Promise<Void> {
        if refusedWhileRunning() {
            return done()
        }
        let go: Promise<Bool> = confirmed ? done(true) : confirmDiscard("Opening another project")
        return go.thenAsync { (ok: Bool) throws -> Promise<Void> in
            if !ok {
                return self.done()
            }
            self.set { s in s.busy = "Opening…" }
            return self.opening(self.door.fileToBase64(file).thenAsync { (data: String) throws -> Promise<PyDict> in
                self.door.projectOpenBytes(file.name, data)
            })
        }
    }

    /** Let the user choose one file: see `Host.pickFile`. */
    public func pickFile(_ accept: String) -> Promise<FileRef?> {
        return window.pickFile(accept)
    }

    private func confirmInvalid(_ what: String) throws -> Promise<Bool> {
        var bad: Int = 0
        for p in try Docs.maps(state.project, "plans") {
            if !Py.truthy(p.get("valid")) {
                bad += 1
            }
        }
        if bad == 0 {
            return done(true)
        }
        let which: String = bad == 1 ? "A plan" : String(bad) + " plans"
        let text: String = which + " in this project did not pass the checks and must not be used for loading. "
        return ask("This plan is INVALID", text + what + " anyway? It stays marked as invalid.", what + " anyway", true)
    }

    @discardableResult
    public func saveProject() -> Promise<Bool> {
        return saveProject(false)
    }

    /** Save the project to its file, or to a file the user chooses (`saveAs`, or no file yet). Settles with whether it was saved. */
    @discardableResult
    public func saveProject(_ saveAs: Bool) -> Promise<Bool> {
        return promised {
            let s: AppState = state
            return try confirmInvalid("Save").thenAsync { (ok: Bool) throws -> Promise<Bool> in
                if !ok {
                    return self.done(false)
                }
                self.set { n in n.busy = "Saving…" }
                return self.door.projectSave(s.project, saveAs ? nil : s.path).then { (r: PyDict) throws -> Bool in
                    try self.saved(s, r)
                }.rescue { e in
                    self.sayError(e)
                    return false
                }.finallyDo {
                    self.set { n in n.busy = nil }
                }
            }
        }
    }

    /** The backend's answer to saving the project of `s`. Gives whether it was saved. */
    private func saved(_ s: AppState, _ r: PyDict) throws -> Bool {
        if Py.truthy(r.get("cancelled")) {
            return false
        }
        if let download = Docs.str(r, "download"), !download.isEmpty, !s.desktop {
            window.download(download)
        }
        let saved: String? = Docs.str(r, "saved")
        let now: AppState = state
        let recent: JList<PyDict> = try r.get("recent") != nil ? Docs.maps(r, "recent") : now.recent
        set { n in
            n.path = saved ?? s.path
            n.dirty = now.project !== s.project
            n.recent = recent
        }
        messages.success("Project saved", saved)
        return true
    }

    /** Take a project off the recent list. */
    @discardableResult
    public func removeRecent(_ path: String?) -> Promise<Void> {
        return door.recentRemove(path).thenRun { r in
            let recent: JList<PyDict> = try Docs.maps(r, "recent")
            self.set { s in s.recent = recent }
        }.rescue { e in
            self.sayError(e)
        }
    }

    // ------------------------------------------------------------------ exports

    /** The identifiers of all plans of a project. */
    private static func planIds(_ project: PyDict) throws -> JList<String> {
        let ids = JList<String>()
        for p in try Docs.maps(project, "plans") {
            ids.add(try jNeed(Docs.str(p, "id")))
        }
        return ids
    }

    /** A picture of every plan's trailer, taken from the 3D view with the whole load shown. */
    private func pictures(_ planIds: JList<String>) -> Promise<PyDict> {
        let before: AppState = state
        let images = PyDict()
        var chain: Promise<Void> = done()
        for id in planIds {
            chain = chain.thenAsync { (_: Void) throws -> Promise<Void> in
                let adjusting: Bool = self.state.mode == "adjust" && id == before.activePlanId
                self.set { s in
                    s.activePlanId = id
                    s.selected = nil
                    s.upTo = nil
                    s.playing = false
                    s.mode = adjusting ? "adjust" : "view"
                }
                return Capture.nextFrames(self.home, 3).thenRun { _ in
                    if let image = Capture.capture(), !image.isEmpty {
                        images.put(id, image)
                    }
                }
            }
        }
        return chain.then { (_: Void) throws -> PyDict in
            self.set { s in
                s.activePlanId = before.activePlanId
                s.selected = before.selected
                s.upTo = before.upTo
                s.mode = before.mode
                s.adjust = before.adjust
            }
            return images
        }
    }

    /** Export the plans: `kind` is "pdf", "xlsx", "csv" or "png" (a picture of the plan on screen). */
    @discardableResult
    public func exportPlans(_ kind: String) -> Promise<Void> {
        return promised {
            let s: AppState = state
            guard let plan = try Store.activePlan(s) else {
                return done()
            }
            let old: String = "Freight, truck or settings changed after this plan was made. "
                + "The export would describe the old plan. Export anyway?"
            let go: Promise<Bool> = s.outdated ? ask("The plan is outdated", old, "Export anyway") : done(true)
            return go.thenAsync { (ok: Bool) throws -> Promise<Bool> in
                try ok ? self.confirmInvalid("Export") : self.done(false)
            }.thenAsync { (ok: Bool) throws -> Promise<Void> in
                if !ok {
                    return self.done()
                }
                self.set { n in n.busy = "Exporting…" }
                return self.untilDone(self.promised {
                    try self.exporting(kind, plan)
                })
            }
        }
    }

    private func exporting(_ kind: String, _ plan: PyDict) throws -> Promise<Void> {
        let project: PyDict = state.project
        if kind == "png" {
            let planId: String = try jNeed(Docs.str(plan, "id"))
            return pictures(JList<String>.of(planId)).thenAsync { (images: PyDict) throws -> Promise<PyDict> in
                guard let image = images.get(planId) as? String else {
                    throw IllegalStateException("The 3D view is not available, so there is no picture to save.")
                }
                let name: String = Store.orText(Docs.str(project, "name"), "load")
                var number: String = "undefined"
                if let load = Docs.num(plan, "load_number") {
                    number = Js.str(load)
                }
                return self.door.exportPng(image, name + "-truck-" + number)
            }.thenRun { r in
                self.announce(r, "Image")
            }
        }
        let args: PyDict = Docs.of("project", project, "plan_ids", nil, "units", project.get("units"))
        if kind == "pdf" {
            return pictures(try Store.planIds(project)).thenAsync { (images: PyDict) throws -> Promise<PyDict> in
                self.door.exportPdf(Docs.with(args, "images", images))
            }.thenRun { r in
                self.announce(r, "PDF report")
            }
        }
        if kind == "xlsx" {
            return door.exportXlsx(args).thenRun { r in
                self.announce(r, "Excel report")
            }
        }
        return door.exportCsv(args).thenRun { r in
            self.announce(r, "CSV assignment")
        }
    }

    private func printDocument(_ html: String?) {
        do {
            try window.print(jNeed(html))
        } catch {
            messages.error("Printing could not start: " + Store.errorText(error))
        }
    }

    /** Loading instructions on paper: the backend writes the page, the window prints it. */
    @discardableResult
    public func printInstructions(_ allPlans: Bool) -> Promise<Void> {
        return promised {
            let s: AppState = state
            guard let plan = try Store.activePlan(s) else {
                return done()
            }
            return try confirmInvalid("Print").thenAsync { (ok: Bool) throws -> Promise<Void> in
                if !ok {
                    return self.done()
                }
                self.set { n in n.busy = "Preparing the printout…" }
                return self.untilDone(self.promised {
                    let one: JList<String> = JList<String>.of(try jNeed(Docs.str(plan, "id")))
                    let ids: JList<String> = try allPlans ? Store.planIds(s.project) : one
                    return self.printing(ids, s.project.get("units"))
                })
            }
        }
    }

    private func printing(_ ids: JList<String>, _ units: Any?) -> Promise<Void> {
        return pictures(ids).thenAsync { (images: PyDict) throws -> Promise<PyDict> in
            self.door.printHtml(Docs.of("project", self.state.project, "plan_ids", ids, "units", units, "images", images))
        }.thenRun { r in
            self.printDocument(Docs.str(r, "html"))
        }
    }

    /** Save the empty freight template: `format` is "xlsx" or "csv". */
    @discardableResult
    public func downloadTemplate(_ format: String) -> Promise<Void> {
        return promised {
            let length: String? = Docs.str(try Docs.map(state.project, "units"), "length")
            let system: String = length == "in" || length == "ft" ? "imperial" : "metric"
            return door.template(system, format).thenRun { r in
                self.announce(r, "Template")
            }.rescue { e in
                self.sayError(e)
            }
        }
    }

    /** A file dropped on the window or chosen with the Import button. */
    public func takeFile(_ file: FileRef) {
        let name: String = file.name.jToLowerCase()
        if name.jEndsWith(".warehousecube") {
            openProjectFile(file)
            return
        }
        if name.jEndsWith(".xlsx") || name.jEndsWith(".xls") || name.jEndsWith(".csv") {
            if !refusedWhileRunning() {
                openDialog("import", file)
            }
            return
        }
        messages.error("\"" + file.name + "\" is not a file this application reads.",
                       "Freight: .xlsx, .xls or .csv. Project: .warehousecube.")
    }

    /** A name not used yet: see `Project.uniqueName`. */
    public static func uniqueName(_ wanted: String?, _ taken: JList<String>) -> String {
        return Project.uniqueName(wanted, taken)
    }

    /** Let the user choose a freight file or a project file and take it. */
    @discardableResult
    public func chooseImportFile() -> Promise<Void> {
        return pickFile(".xlsx,.xls,.csv,.warehousecube").thenRun { file in
            if let f = file {
                self.takeFile(f)
            }
        }
    }

    private var dirtyWatched: Bool = false
    private var dirtyTold: Bool = false

    /** The backend is asked before the window closes while there are unsaved changes: keep it told. */
    private func watchDirty() {
        if dirtyWatched {
            return
        }
        dirtyWatched = true
        dirtyTold = state.dirty
        Store.ignore(door.setDirty(dirtyTold))
        subscribe { [weak self] s, _ in
            guard let me = self, s.dirty != me.dirtyTold else {
                return
            }
            me.dirtyTold = s.dirty
            Store.ignore(me.door.setDirty(s.dirty))
        }
    }

    // ------------------------------------------- packing status, pallets, consolidation, pallet loading
    // The rules live in the backend. Every change is one action sent with the project; the answer
    // is the changed part of the project and everything the screen shows about it.

    /** Open a section of the window. Every section but "truck" asks the backend for the pallet figures. */
    public func setSection(_ section: String) {
        if state.section == section {
            return
        }
        set { s in s.section = section }
        if section != "truck" {
            whRefresh()
        }
    }

    public func selectPallet(_ label: String?) {
        set { s in s.palletLabel = label }
    }

    public func selectConsolidation(_ id: String?) {
        set { s in s.consolidationId = id }
    }

    /** The project the warehouse figures on screen were worked out for. */
    private var whFor: PyDict? = nil
    private var whRun: Int = 0
    private var whTimer: LoopCancel? = nil

    private static func sameLine(_ a: PyDict, _ b: PyDict) -> Bool {
        return Js.stringify(a) == Js.stringify(b)
    }

    private func adoptWh(_ answer: PyDict, _ dirty: Bool, _ takeLines: Bool) throws {
        let s: AppState = state
        let patch: PyDict = try jNeed(Docs.map(answer, "project"))
        // the list itself, not a view of it: whether it changed is told by its identity
        var lines: Any? = s.project.get("lines") ?? PyList()
        var linesChanged: Bool = false
        if takeLines {
            let present: JList<PyDict> = try Docs.maps(s.project, "lines")
            // PORT: Java looks up by the id itself, of any kind; here by its JSON
            let old = JMap<String, PyDict>()
            for l in present {
                old.put(Js.stringify(l.get("id")), l)
            }
            // unchanged records keep their identity, so tables and checks do not start over
            let next = JList<PyDict>()
            for l in try Docs.maps(patch, "lines") {
                if let o = old.get(Js.stringify(l.get("id"))), Store.sameLine(o, l) {
                    next.add(o)
                } else {
                    next.add(l)
                }
            }
            linesChanged = next.size() != present.size()
            var i: Int = 0
            while !linesChanged && i < next.size() {
                linesChanged = next.get(i) !== present.get(i)
                i += 1
            }
            if linesChanged {
                lines = next
            }
        }
        let project: PyDict = Docs.with(s.project, "lines", lines, "pallets", patch.get("pallets"),
                "pallet_settings", patch.get("pallet_settings"), "consolidations", patch.get("consolidations"), "load", patch.get("load"))
        let hasPlans: Bool = try !Docs.list(project, "plans").isEmpty()
        whFor = project
        let data: PyDict = Docs.of("views", answer.get("views"), "totals", answer.get("totals"), "orders", answer.get("orders"),
                "review", answer.get("review"), "results", answer.get("results"))
        set { n in
            n.project = project
            n.wh = data
            n.whError = nil
            n.dirty = s.dirty || dirty
            n.outdated = linesChanged && hasPlans ? true : s.outdated
        }
        if linesChanged {
            scheduleChecks(true, false, true)
        }
    }

    /** Ask the backend what it makes of the project as it is now (estimates, statuses, totals). */
    @discardableResult
    public func whRefresh() -> Promise<Void> {
        whRun += 1
        let run: Int = whRun
        let asked: PyDict = state.project
        return door.whState(UiApi.whProject(asked)).thenRun { answer in
            if run != self.whRun {
                return
            }
            if self.state.project !== asked {
                self.scheduleWh()                        // edited meanwhile: ask again
                return
            }
            try self.adoptWh(answer, false, false)
        }.rescue { e in
            if run == self.whRun {
                self.set { s in s.whError = Store.errorText(e) }
            }
        }
    }

    private func scheduleWh() {
        whTimer?.cancel()
        whTimer = home.later(200) {
            if self.state.section != "truck" && !self.state.whBusy {
                self.whRefresh()
            }
        }
    }

    private var whWatched: Bool = false
    /** What the warehouse figures are made from. */
    private static let WH_PARTS: JList<String> =
        JList<String>.of("lines", "pallets", "trucks", "active_truck_id", "pallet_settings", "load", "consolidations", "settings")

    private func watchWarehouse() {
        if whWatched {
            return
        }
        whWatched = true
        subscribe { [weak self] s, before in
            guard let me = self, s.project !== before.project, s.project !== me.whFor else {
                return
            }
            for part in Store.WH_PARTS {
                if !Docs.same(s.project.get(part), before.project.get(part)) {
                    me.whFor = nil
                    if s.section != "truck" {
                        me.scheduleWh()
                    }
                    return
                }
            }
        }
    }

    private var whQueue: Promise<Void>? = nil
    private var whWaiting: Int = 0

    /**
     * Carry out one pallet action (`{type: ..., ...}`). Settles with whether it was done;
     * a refusal is shown to the user as it is. Actions are carried out one at a time, in the
     * order asked: each starts from the project the one before left.
     */
    @discardableResult
    public func whAct(_ action: PyDict) -> Promise<Bool> {
        return whAct(action, false)
    }

    /** `quiet`: do not show the backend's message when the action was done. */
    @discardableResult
    public func whAct(_ action: PyDict, _ quiet: Bool) -> Promise<Bool> {
        return whAct(action, quiet, nil)
    }

    /** How a pallet action ended, for a caller that says so itself: done or not, and the backend's message or the reason of the refusal. */
    public final class WhOutcome: Hashable {
        public let done: Bool
        public let message: String?

        public init(_ done: Bool, _ message: String?) {
            self.done = done
            self.message = message
        }

        public static func == (_ a: WhOutcome, _ b: WhOutcome) -> Bool {
            return a.done == b.done && a.message == b.message
        }

        public func hash(into hasher: inout Hasher) {
            hasher.combine(done)
            hasher.combine(message)
        }
    }

    /**
     * Carry out one pallet action for a caller outside the window (the loader's phone). It goes
     * the same way as `whAct`: in the same queue, through the same call, into the
     * same state. The backend's message is shown in the window as always; a refusal is not
     * shown there but handed back, so that the caller can show it where the action was asked for.
     */
    public func whActTold(_ action: PyDict) -> Promise<WhOutcome> {
        var said: String? = nil
        return whAct(action, false) { words in
            said = words
        }.then { (done: Bool) throws -> WhOutcome in
            WhOutcome(done, said)
        }
    }

    /** `told` (may be null): receives the message of the action, or the reason it was not done instead of a toast. */
    private func whAct(_ action: PyDict, _ quiet: Bool, _ told: ((String?) -> Void)?) -> Promise<Bool> {
        whWaiting += 1
        set { s in s.whBusy = true }
        let queue: Promise<Void> = whQueue ?? done()
        let run: Promise<Bool> = queue.thenAsync { (_: Void) throws -> Promise<Bool> in
            self.whActNow(action, quiet, told)
        }.finallyDo {
            self.whWaiting -= 1
            self.set { s in s.whBusy = self.whWaiting > 0 }
            if self.whWaiting == 0 && self.state.project !== self.whFor {
                self.scheduleWh()
            }
        }
        whQueue = run.thenRun { _ in }.rescue { _ in }
        return run
    }

    /** A pallet action was not done: said in the window, or to the caller that asked to be told. */
    private func notDone(_ told: ((String?) -> Void)?, _ why: String) {
        if let tell = told {
            tell(why)
        } else {
            messages.error(why)
        }
    }

    private func whActNow(_ action: PyDict, _ quiet: Bool, _ told: ((String?) -> Void)?) -> Promise<Bool> {
        if state.whJob != nil {
            notDone(told, "Wait for the running calculation to finish, or cancel it.")
            return done(false)
        }
        let asked: PyDict = state.project
        whRun += 1
        return door.whApply(UiApi.whProject(asked), action).then { (answer: PyDict) throws -> Bool in
            if self.state.project !== asked {
                self.notDone(told, "The project changed while this was being done. Try again.")
                return false
            }
            try self.adoptWh(answer, true, true)
            let message: String? = Docs.str(answer, "message")
            if let words = message, !words.isEmpty, !quiet {
                self.messages.success(words)
            }
            told?(message)
            return true
        }.rescue { e in
            self.notDone(told, Store.errorText(e))
            return false
        }
    }

    /**
     * Bring an imported file with packing or pallet columns into the project. `mode` is
     * "replace" or "update". Settles with the backend's message; fails with the backend's refusal.
     */
    public func importWarehouse(_ lines: JList<PyDict>, _ pallets: JList<PyDict>, _ mode: String, _ info: PyDict?) -> Promise<String> {
        let asked: PyDict = state.project
        whRun += 1
        return door.whImport(UiApi.whProject(asked), lines, pallets, mode).then { (answer: PyDict) throws -> String in
            self.set { s in s.project = Docs.with(s.project, "import_info", info) }
            try self.adoptWh(answer, true, true)
            return Docs.str(answer, "message", "Imported.")
        }
    }

    private func finishWhJob(_ job: WhJob, _ status: PyDict) throws {
        let result: PyDict? = try Docs.map(status, "result")
        if Store.isText(status.get("state"), "error") {
            set { s in s.whJob = nil }
            messages.error(Store.orText(Docs.str(status, "error"), "The calculation failed."))
            return
        }
        let cancelled: Bool = Store.isText(status.get("state"), "cancelled") || Py.truthy(result?.get("cancelled"))
        guard let patch = try Docs.map(result, "project"), !cancelled else {
            set { s in s.whJob = nil }
            messages.info(Store.orText(Docs.str(result, "message"), "Cancelled. Nothing was changed."))
            return
        }
        let s: AppState = state
        let project: PyDict = Docs.merge(s.project, patch)
        let consolidate: Bool = job.kind == "consolidate"
        let planId: String? = Docs.str(result, "plan_id")
        set { n in
            n.project = project
            n.dirty = true
            n.whJob = nil
            if consolidate, let id = planId {
                n.consolidationId = id
            }
        }
        if let message = Docs.str(result, "message"), !message.isEmpty {
            messages.success(consolidate ? "Consolidation proposed" : "Loading plan ready for review", message)
        }
        whRefresh()
    }

    private func pollWh(_ jobId: String) {
        home.later(150) {
            self.tickWh(jobId)
        }
    }

    private func tickWh(_ jobId: String) {
        guard let job = state.whJob, job.id == jobId else {
            return
        }
        door.jobStatus(jobId).thenRun { status in
            guard let now = self.state.whJob, now.id == jobId else {
                return
            }
            if Store.isText(status.get("state"), "running") {
                self.set { s in s.whJob = now.withStatus(status) }
                self.home.later(300) {
                    self.tickWh(jobId)
                }
            } else {
                try self.finishWhJob(now, status)
            }
        }.rescue { e in
            self.whJobFailed(e)
        }
    }

    private func whJobFailed(_ e: Error) {
        set { s in s.whJob = nil }
        sayError(e)
    }

    /**
     * Start a calculation that may take a while: a pallet loading plan ("load_plan") or a
     * consolidation ("consolidate"). `request`: what the calculation is asked for, or null.
     */
    @discardableResult
    public func startWhJob(_ kind: String, _ request: PyDict?) -> Promise<Void> {
        if refusedWhileRunning() || state.whJob != nil {
            return done()
        }
        set { n in n.whJob = WhJob("", kind, nil, false) }
        // changes still on their way are part of what is planned
        let queue: Promise<Void> = whQueue ?? done()
        return queue.thenAsync { (_: Void) throws -> Promise<PyDict> in
            self.door.whJobStart(kind, UiApi.whProject(self.state.project), request)
        }.thenRun { r in
            let jobId: String = try jNeed(Docs.str(r, "job_id"))
            self.set { n in n.whJob = WhJob(jobId, kind, nil, false) }
            self.pollWh(jobId)
        }.rescue { e in
            self.whJobFailed(e)
        }
    }

    @discardableResult
    public func startWhJob(_ kind: String) -> Promise<Void> {
        return startWhJob(kind, nil)
    }

    @discardableResult
    public func cancelWhJob() -> Promise<Void> {
        guard let job = state.whJob, !job.id.isEmpty, !job.cancelling else {
            return done()
        }
        set { s in s.whJob = job.withCancelling(true) }
        return door.jobCancel(job.id).thenRun { _ in }.rescue { e in
            self.sayError(e)
        }
    }

    /**
     * Print pallet papers: `what` is "labels", "loading" or "transfers"; `extra`
     * optionally names the labels (a list under "labels") or the consolidation ("id"), or is null.
     */
    @discardableResult
    public func printPallets(_ what: String, _ extra: PyDict?) -> Promise<Void> {
        return promised {
            let s: AppState = state
            let units: PyDict = try Store.units(s)
            set { n in n.busy = "Preparing the printout…" }
            return untilDone(door.printPallets(UiApi.whProject(s.project), what, units, extra).thenRun { r in
                self.printDocument(Docs.str(r, "html"))
            })
        }
    }

    @discardableResult
    public func printPallets(_ what: String) -> Promise<Void> {
        return printPallets(what, nil)
    }

    @discardableResult
    public func exportPallets() -> Promise<Void> {
        return promised {
            let s: AppState = state
            let units: PyDict = try Store.units(s)
            set { n in n.busy = "Writing the workbook…" }
            return untilDone(door.exportPalletsXlsx(UiApi.whProject(s.project), units).thenRun { r in
                self.announce(r, "Pallet workbook")
            })
        }
    }
}
