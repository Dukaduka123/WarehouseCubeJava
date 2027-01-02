import Foundation
import XCTest
@testable import WarehouseCubeKit

/** The state and its actions against a scripted backend: which calls are made, in which order, and what follows. */
final class StoreTest: UiTestCase {
    private var loop = TestLoop()
    private var backend = FakeBackend()
    private lazy var host = FakeHost(loop)
    private lazy var store = Store(backend, loop, host)

    override func setUp() {
        super.setUp()
        loop = TestLoop()
        backend = FakeBackend()
        host = FakeHost(loop)
        backend.on("bootstrap") { _ in
            FakeBackend.ok("app_version", "1.1.1", "desktop", true, "custom_trucks", Docs.listOf(), "recent", Docs.listOf(),
                           "default_settings", Docs.of("mode", "quick"), "prefs", Docs.of())
        }
        backend.on("check_lines") { _ in FakeBackend.ok("problems", Docs.listOf()) }
        backend.on("check_truck") { _ in FakeBackend.ok("problems", Docs.listOf(), "usable_volume_m3", 100.5) }
        backend.on("input_hash") { _ in FakeBackend.ok("hash", "h1") }
        store = Store(backend, loop, host)
    }

    override func tearDown() {
        Capture.registerCapture(nil)
        super.tearDown()
    }

    /** Java: `init`. */
    private func ready() {
        store.start()
        loop.run()
        backend.forget()
        store.toasts().clearHistory()
    }

    private func s() -> AppState {
        return store.get()
    }

    private func toasts() -> JList<Toasts.Toast> {
        return store.toasts().history()
    }

    private func lastToast() -> Toasts.Toast? {
        return toasts().a.last
    }

    private func titles() -> JList<String> {
        let out = JList<String>()
        for t in toasts() {
            out.add(t.title)
        }
        return out
    }

    private func ids(_ list: JList<PyDict>) -> JList<String> {
        let out = JList<String>()
        for d in list {
            out.add(Docs.str(d, "id", ""))
        }
        return out
    }

    private func methodsWithout(_ method: String) -> JList<String> {
        return Docs.filter(backend.methods()) { m in m != method }
    }

    private static func template() -> PyDict {
        return Docs.of("length_cm", 1600.2, "width_cm", 251.46, "height_cm", 274.32)
    }

    private static func line(_ id: String) -> PyDict {
        return Project.newLine(Docs.of("id", id, "sku", "SKU-" + id, "length_cm", 60, "width_cm", 40, "height_cm", 40))
    }

    private static func placement(_ step: Int, _ unit: Int, _ locked: Bool, _ on: Int...) -> PyDict {
        let below = PyList()
        for o in on {
            below.add(o)
        }
        return Docs.of("step", step, "line", 0, "unit", unit, "x", 0, "y", 0, "z", 0, "l", 60, "w", 40, "h", 40,
                       "on", below, "locked", locked)
    }

    private static func plan(_ id: String, _ hash: String, _ valid: Bool, _ placements: PyDict...) -> PyDict {
        let units = PyList()
        for p in placements {
            units.add(p)
        }
        return Docs.of("id", id, "truck_id", "t1", "truck", Docs.of("id", "t1"), "load_number", 1, "lines", Docs.listOf(),
                       "settings", Docs.of("mode", "quick"), "input_hash", hash, "valid", valid, "edited", false,
                       "placements", units)
    }

    /** A project with one truck, one line and the given plans, as if just opened. */
    private func openWith(_ plans: PyDict...) {
        let list = PyList()
        for p in plans {
            list.add(p)
        }
        let project: PyDict = Docs.of("name", "Dock 4", "trucks", Docs.listOf(Docs.of("id", "t1", "name", "Van")),
                                      "lines", Docs.listOf(StoreTest.line("f1")), "plans", list)
        backend.next("project_open", FakeBackend.ok("project", project, "path", "C:/loads/dock4.warehousecube"))
        store.openProject("C:/loads/dock4.warehousecube")
        loop.advance(300)
        backend.forget()
        store.toasts().clearHistory()
    }

    // ------------------------------------------------------------------ start, preferences

    func testStartsWithBootstrapAndTakesThePreferences() throws {
        backend.on("bootstrap") { _ in FakeBackend.ok("app_version", "1.1.1", "desktop", true,
                "default_settings", Docs.of("mode", "quick"),
                "prefs", Docs.of("units", Docs.of("length", "cm", "weight", "kg"), "theme", "dark",
                        "viewer", Docs.of("labels", true, "walls", Docs.of("roof", true)), "panels", Docs.of("left", false))) }
        store.start()
        assertNull(s().boot)
        loop.run()
        assertEquals(names("bootstrap", "set_dirty"), backend.methods())
        assertEquals("{}", backend.calls.get(0).json)
        assertEquals("{\"dirty\":false}", backend.calls.get(1).json)
        assertNotNull(s().boot)
        assertTrue(s().desktop)
        try assertEquals("cm", Store.lengthUnit(s()))
        try assertEquals("kg", Store.weightUnit(s()))
        assertEquals("dark", s().theme)
        assertEquals("dark", s().resolvedTheme)
        assertEquals(true, host.themes.get(host.themes.size() - 1))
        assertEquals(true, s().viewer.get("labels"))
        assertEquals("perspective", s().viewer.get("projection"))
        try assertEquals(true, Docs.map(s().viewer, "walls")?.get("roof"))
        try assertEquals(true, Docs.map(s().viewer, "walls")?.get("left"))
        assertFalse(s().leftOpen)
        assertTrue(s().rightOpen)
        try assertEquals("quick", Docs.map(s().project, "settings")?.get("mode"))
        assertFalse(s().dirty)
        // a second start does nothing
        store.start()
        loop.run()
        assertEquals(2, backend.calls.size())
    }

    func testSaysWhyItCouldNotStartAndCanTryAgain() throws {
        backend.next("bootstrap", FakeBackend.refuse("The data folder cannot be read."))
        store.start()
        loop.run()
        assertEquals("The data folder cannot be read.", s().bootError)
        assertNull(s().boot)
        store.clearBootError()
        store.start()
        loop.run()
        assertNull(s().bootError)
        assertNotNull(s().boot)
    }

    func testOpensTheProjectGivenAtStartUp() throws {
        backend.on("bootstrap") { _ in FakeBackend.ok("desktop", true, "prefs", Docs.of(), "startup_project", "C:/x.warehousecube") }
        backend.on("project_open") { _ in FakeBackend.ok("project", Docs.of("name", "X"), "path", "C:/x.warehousecube") }
        store.start()
        loop.run()
        assertEquals(names("bootstrap", "set_dirty", "project_open"), backend.methods())
        assertEquals("{\"path\":\"C:/x.warehousecube\"}", backend.last("project_open")?.json)
        assertEquals("X", s().project.get("name"))
        assertEquals("C:/x.warehousecube", s().path)
        assertEquals("Opened \"X\"", lastToast()?.title)
    }

    func testRemembersPreferencesAShortWhileAfterTheLastChange() throws {
        ready()
        store.setUnits("cm", "kg")
        store.setTheme("dark")
        store.setWall("roof", true)
        store.setViewer(Docs.of("labels", true))
        store.setPanels(false, nil)
        assertTrue(s().dirty)
        loop.advance(399)
        assertEquals(names("set_dirty"), backend.methods())
        loop.advance(1)
        assertEquals(names("set_dirty", "set_prefs"), backend.methods())
        assertEquals("{\"prefs\":{\"units\":{\"length\":\"cm\",\"weight\":\"kg\"},\"theme\":\"dark\",\"viewer\":{\"projection\":\"perspective\","
                + "\"colorBy\":\"sku\",\"labels\":true,\"measurements\":true,\"outlines\":true,\"freeSpace\":true,\"seeThrough\":true,"
                + "\"ghostRemaining\":false,\"walls\":{\"left\":true,\"right\":true,\"front\":true,\"doors\":true,\"roof\":true,\"floor\":true}},"
                + "\"panels\":{\"left\":false,\"right\":true}}}", backend.last("set_prefs")?.json)
        // the same units again change nothing
        backend.forget()
        store.setUnits("cm", "kg")
        loop.advance(1000)
        assertEquals(names(), backend.methods())
    }

    func testFollowsTheSystemThemeUntilOneIsChosen() throws {
        ready()
        assertEquals("light", s().resolvedTheme)
        host.dark = true
        store.systemThemeChanged()
        assertEquals("dark", s().resolvedTheme)
        store.setTheme("light")
        assertEquals("light", s().resolvedTheme)
        assertEquals("light", store.resolveTheme("light"))
        assertEquals("dark", store.resolveTheme("system"))
    }

    // ------------------------------------------------------------------ changes and the checks that follow

    func testTellsTheBackendWhenTheProjectBecomesDirtyAndChecksAfterAPause() throws {
        ready()
        let truck: PyDict = try store.addTruck(StoreTest.template(), "53 ft dry van", "dry_van_53")
        assertEquals("53 ft dry van", truck.get("name"))
        assertEquals(truck.get("id"), s().project.get("active_truck_id"))
        assertTrue(s().dirty)
        loop.run()
        assertEquals(names("set_dirty"), backend.methods())
        assertEquals("{\"dirty\":true}", backend.calls.get(0).json)
        store.addLine(StoreTest.line("f1"))
        loop.advance(249)
        assertEquals(names("set_dirty"), backend.methods())
        loop.advance(1)
        // one round for both changes: freight first, then the truck; no hash without plans
        assertEquals(names("set_dirty", "check_lines", "check_truck"), backend.methods())
        try assertEquals(truck.get("id"), Docs.map(backend.last("check_truck")?.params, "truck")?.get("id"))
        assertEquals(100.5, s().usableVolumeM3)
        assertFalse(s().outdated)
    }

    func testMarksPlansOutdatedUntilTheBackendSaysTheInputsHashTheSame() throws {
        ready()
        openWith(StoreTest.plan("p1", "h1", true))
        assertFalse(s().outdated)
        store.setSettings(Docs.of("mode", "balanced"))
        assertTrue(s().outdated)
        loop.advance(250)
        assertEquals(names("set_dirty", "input_hash"), backend.methods())
        let sent: PyDict = try jNeed(backend.last("input_hash")?.params)
        assertEquals(names("trucks", "lines", "settings"), JList<String>(sent.keySet()))
        assertFalse(s().outdated)
        backend.on("input_hash") { _ in FakeBackend.ok("hash", "h2") }
        store.updateLine("f1", Docs.of("quantity", 3), false)
        loop.advance(250)
        assertTrue(s().outdated)
        try assertEquals(3, Docs.maps(s().project, "lines").get(0).get("quantity"))
    }

    func testLeavesAdjustmentWhenTheInputsChange() throws {
        ready()
        openWith(StoreTest.plan("p1", "h1", true, StoreTest.placement(1, 1, false)))
        store.setMode("adjust")
        assertNotNull(s().adjust)
        store.setName("Other name")
        assertEquals("adjust", s().mode)
        store.removeLines(JSet<String>.of("f1"))
        assertEquals("view", s().mode)
        assertNull(s().adjust)
    }

    func testKeepsTheTruckListInOrder() throws {
        ready()
        let a: String = try Docs.str(store.addTruck(StoreTest.template(), "Van"), "id", "")
        let b: String = try Docs.str(store.addTruck(StoreTest.template(), "Van"), "id", "")
        try assertEquals("Van 2", Docs.maps(s().project, "trucks").get(1).get("name"))
        store.duplicateTruck(a)
        let trucks: JList<PyDict> = try Docs.maps(s().project, "trucks")
        assertEquals("Van 3", trucks.get(2).get("name"))
        let c: String = Docs.str(trucks.get(2), "id", "")
        assertEquals(c, s().project.get("active_truck_id"))
        store.moveTruck(c, -1)
        store.moveTruck(c, -1)
        store.moveTruck(c, -1)
        try assertEquals(names(c, a, b), ids(Docs.maps(s().project, "trucks")))
        store.setSettings(Docs.of("auto_truck_id", c))
        store.removeTruck(c)
        assertEquals(a, s().project.get("active_truck_id"))
        try assertNull(Docs.map(s().project, "settings")?.get("auto_truck_id"))
        store.setActiveTruck(b)
        let before: PyDict = s().project
        store.setActiveTruck(b)
        assertSame(before, s().project)
        try store.updateTruck(Docs.with(Docs.maps(s().project, "trucks").get(0), "note", "checked"))
        try assertEquals("checked", Docs.maps(s().project, "trucks").get(0).get("note"))
    }

    func testSavesAndDeletesTruckConfigurations() throws {
        ready()
        backend.next("save_custom_truck", FakeBackend.ok("custom_trucks", Docs.listOf(Docs.of("key", "c1", "label", "Reefer"))))
        store.saveCustomTruck(Docs.of("id", "t1"), "Reefer", nil)
        loop.run()
        assertEquals("{\"label\":\"Reefer\",\"truck\":{\"id\":\"t1\"},\"key\":null}", backend.last("save_custom_truck")?.json)
        assertEquals(1, s().customTrucks.size())
        assertEquals("\"Reefer\" saved for future use.", lastToast()?.title)
        backend.next("delete_custom_truck", FakeBackend.refuse("Not found."))
        store.deleteCustomTruck("c1")
        loop.run()
        assertEquals("error", lastToast()?.kind)
        assertEquals("Not found.", lastToast()?.title)
    }

    // ------------------------------------------------------------------ what the screen shows

    func testStepsThroughTheLoadingSequenceInsideItsBounds() throws {
        ready()
        openWith(StoreTest.plan("p1", "h1", true, StoreTest.placement(1, 1, false), StoreTest.placement(2, 2, false), StoreTest.placement(3, 3, false)), StoreTest.plan("p2", "h1", true))
        assertEquals("p1", s().activePlanId)
        store.select("0#2")
        try assertEquals(2, Store.selectedStep(Store.activePlan(s()), s().selected))
        store.setMode("instructions")
        assertEquals(1, s().upTo)
        assertNull(s().selected)
        store.setUpTo(99)
        assertEquals(3, s().upTo)
        store.setUpTo(-5)
        assertEquals(1, s().upTo)
        store.setUpTo(3)
        store.setPlaying(true)
        assertEquals(1, s().upTo)
        assertTrue(s().playing)
        store.setSpeed(2)
        assertEquals(2.0, s().speed)
        store.selectPlan("p2")
        assertEquals("p2", s().activePlanId)
        assertEquals(1, s().upTo)
        assertFalse(s().playing)
        store.setUpTo(5)
        assertEquals(0, s().upTo)
        store.setMode("view")
        assertNull(s().upTo)
        store.setUpTo(nil)
        assertNull(s().upTo)
    }

    func testOpensDialogsWithWhatTheyWorkOn() throws {
        ready()
        store.openDialog("editTruck", "t9")
        assertEquals("editTruck", s().dialog)
        assertEquals("t9", s().editTruckId)
        store.openDialog(nil)
        assertNull(s().dialog)
        assertEquals("t9", s().editTruckId)
    }

    func testObservesOnePartOfTheStateAndOnlyItsChanges() throws {
        ready()
        let dirty: Store.Selected<Bool> = store.select { x in x.dirty }
        let name: Store.Selected<Any?> = store.select { x in x.project.get("name") }
        let seen = JList<String>()
        dirty.listen { a, b in
            let words: String = "dirty " + jStr(a) + "->" + jStr(b)
            seen.add(words + " name=" + jStr(self.s().project.get("name")))
        }
        let offName = name.listen { _, b in
            seen.add("name " + jStr(b))
        }
        assertEquals("Untitled load", try name.get())
        store.setName("Dock 4")
        store.setName("Dock 4")
        store.select("1#1")
        assertEquals(names("dirty false->true name=Dock 4", "name Dock 4"), seen)
        offName()
        store.setName("Dock 5")
        assertEquals(2, seen.size())
        let all = JList<String>()
        let off = store.subscribe { now, before in
            all.add(jStr(before.project.get("name")) + ">" + jStr(now.project.get("name")))
        }
        store.setName("Dock 6")
        off()
        store.setName("Dock 7")
        assertEquals(names("Dock 5>Dock 6"), all)
    }

    // ------------------------------------------------------------------ optimization

    func testSaysWhatBlocksAnOptimization() throws {
        ready()
        try assertEquals("Add a truck first (step 1).", Store.optimizeBlocker(s()))
        store.optimize()
        loop.run()
        assertEquals(names(), backend.methods())
        try store.addTruck(StoreTest.template(), "Van")
        try assertEquals("Import or enter freight first (step 2).", Store.optimizeBlocker(s()))
        backend.on("check_truck") { _ in FakeBackend.ok("problems", Docs.listOf(Docs.of("field", "length_cm", "message", "Too short")), "usable_volume_m3", nil) }
        backend.on("check_lines") { _ in FakeBackend.ok("problems", Docs.listOf(
                Docs.of("line_id", "f1", "severity", "error", "message", "a"), Docs.of("line_id", "f1", "severity", "error", "message", "b"),
                Docs.of("line_id", "f2", "severity", "warning", "message", "c"))) }
        store.setLines(docs(StoreTest.line("f1"), StoreTest.line("f2")))
        loop.advance(250)
        try assertEquals("The truck has a problem: fix it in step 1.", Store.optimizeBlocker(s()))
        backend.on("check_truck") { _ in FakeBackend.ok("problems", Docs.listOf(), "usable_volume_m3", 90) }
        try store.setActiveTruck(Docs.str(store.addTruck(StoreTest.template(), "Van"), "id", ""))
        loop.advance(250)
        try assertEquals("1 freight record has an error: fix or remove it in the freight table.", Store.optimizeBlocker(s()))
        backend.on("check_lines") { _ in FakeBackend.ok("problems", Docs.listOf(
                Docs.of("line_id", "f1", "severity", "error", "message", "a"), Docs.of("line_id", "f2", "severity", "error", "message", "b"))) }
        store.addLine(StoreTest.line("f3"))
        loop.advance(250)
        try assertEquals("2 freight records have an error: fix or remove them in the freight table.", Store.optimizeBlocker(s()))
        backend.on("check_lines") { _ in FakeBackend.ok("problems", Docs.listOf()) }
        store.setSettings(Docs.of("planning", "multi", "auto_allocate", true))
        store.addLine(StoreTest.line("f4"))
        loop.advance(250)
        try assertEquals("Choose which truck type to add automatically.", Store.optimizeBlocker(s()))
        store.setSettings(Docs.of("auto_truck_id", s().project.get("active_truck_id")))
        try assertNull(Store.optimizeBlocker(s()))
        try assertEquals(2, Store.trucksToPlan(s().project).size())
    }

    private func readyToOptimize() throws {
        ready()
        try store.addTruck(StoreTest.template(), "Van")
        store.addLine(StoreTest.line("f1"))
        loop.advance(250)
        backend.forget()
    }

    func testStartsAnOptimizationAndPollsUntilItIsDone() throws {
        try readyToOptimize()
        backend.on("optimize_start") { _ in FakeBackend.ok("job_id", "j1") }
        backend.next("job_status", FakeBackend.ok("state", "running", "progress", 0.4, "stage", "Packing"))
        backend.next("job_status", FakeBackend.ok("state", "done", "progress", 1, "result",
                Docs.of("plans", Docs.listOf(StoreTest.plan("p1", "h1", true), StoreTest.plan("p2", "h1", true)), "remaining", Docs.listOf(Docs.of("line_id", "f1", "count", 2)),
                        "cancelled", false, "message", "2 trucks planned.")))
        store.optimize()
        assertEquals("", s().job?.id)
        assertTrue(Store.isRunning(s()))
        store.optimize()                                    // a second click while it starts does nothing
        loop.run()
        assertEquals(names("optimize_start"), backend.methods())
        assertEquals(names("trucks", "lines", "settings", "keep"), JList<String>(backend.calls.get(0).params.keySet()))
        assertTrue(backend.calls.get(0).json.hasSuffix(",\"keep\":null}"))
        assertEquals("j1", s().job?.id)
        loop.advance(199)
        assertEquals(1, backend.calls.size())
        loop.advance(1)
        assertEquals(names("optimize_start", "job_status"), backend.methods())
        assertEquals("{\"job_id\":\"j1\"}", backend.last("job_status")?.json)
        assertEquals("Packing", s().job?.status?.get("stage"))
        loop.advance(349)
        assertEquals(2, backend.calls.size())
        loop.advance(1)
        assertNull(s().job)
        assertEquals("2 trucks planned.", s().jobMessage)
        assertNull(s().jobError)
        try assertEquals(2, Docs.list(s().project, "plans").size())
        try assertEquals(1, Docs.list(s().project, "remaining").size())
        assertEquals("p1", s().activePlanId)
        assertFalse(s().outdated)
        loop.advance(250)
        assertEquals("input_hash", backend.calls.get(backend.calls.size() - 1).method)
        assertFalse(s().outdated)
        loop.advance(5000)
        assertEquals(2, backend.of("job_status").size())
    }

    func testShowsWhyAnOptimizationFailed() throws {
        try readyToOptimize()
        backend.next("optimize_start", FakeBackend.refuse("Too many units."))
        store.optimize()
        loop.run()
        assertNull(s().job)
        assertEquals("Too many units.", s().jobError)

        backend.on("optimize_start") { _ in FakeBackend.ok("job_id", "j2") }
        backend.next("job_status", FakeBackend.ok("state", "error", "error", ""))
        store.optimize()
        loop.advance(200)
        assertEquals("The optimization failed.", s().jobError)

        backend.next("job_status", FakeBackend.ok("state", "done", "result", Docs.of("plans", Docs.listOf(), "message", "")))
        store.optimize()
        loop.advance(200)
        assertEquals("No plan could be made.", s().jobError)

        backend.next("job_status", "not json")
        store.optimize()
        loop.advance(200)
        assertNull(s().job)
        assertTrue((s().jobError ?? "").hasPrefix("The application did not answer (job_status): "))
    }

    func testCancelsAnOptimizationAndShowsTheBestPlanSoFar() throws {
        try readyToOptimize()
        backend.on("optimize_start") { _ in FakeBackend.ok("job_id", "j1") }
        backend.on("job_status") { _ in FakeBackend.ok("state", "running") }
        store.optimize()
        store.cancelJob()                                   // no id yet: nothing to cancel
        loop.advance(200)
        assertEquals(names("optimize_start", "job_status"), backend.methods())
        backend.next("job_cancel", FakeBackend.ok("state", "cancelled", "result", Docs.of("plans", Docs.listOf(StoreTest.plan("p1", "h1", true)), "cancelled", true, "message", "")))
        store.cancelJob()
        assertTrue(s().job?.cancelling)
        store.cancelJob()
        loop.run()
        assertEquals(1, backend.of("job_cancel").size())
        assertEquals("{\"job_id\":\"j1\"}", backend.last("job_cancel")?.json)
        assertNull(s().job)
        assertEquals("p1", s().activePlanId)
        assertEquals("info", lastToast()?.kind)
        assertEquals("Optimization cancelled. Showing the best plan found before it stopped.", lastToast()?.title)
        let polls: Int = backend.of("job_status").size()
        loop.advance(2000)
        assertEquals(polls, backend.of("job_status").size())
    }

    func testSaysSoWhenACancelledOptimizationFoundNothing() throws {
        try readyToOptimize()
        backend.on("optimize_start") { _ in FakeBackend.ok("job_id", "j1") }
        backend.on("job_status") { _ in FakeBackend.ok("state", "running") }
        store.optimize()
        loop.advance(200)
        backend.next("job_cancel", FakeBackend.refuse("The job is gone."))
        store.cancelJob()
        loop.run()
        assertEquals("The job is gone.", lastToast()?.title)
        assertFalse(s().job?.cancelling)
        backend.next("job_cancel", FakeBackend.ok("state", "running"))
        store.cancelJob()
        loop.run()
        assertTrue(s().job?.cancelling)
        backend.on("job_status") { _ in FakeBackend.ok("state", "cancelled", "result", nil) }
        loop.advance(350)
        assertNull(s().job)
        assertNull(s().jobError)
        assertEquals("Optimization cancelled. No plan was found before it stopped.", lastToast()?.title)
    }

    // ------------------------------------------------------------------ manual adjustment

    func testChecksEveryAdjustmentWithTheBackendAndKeepsAHistory() throws {
        ready()
        openWith(StoreTest.plan("p1", "h1", true, StoreTest.placement(1, 1, false), StoreTest.placement(2, 2, false)))
        assertFalse(resolved(store.adjustPlacements({ list in list })))   // not adjusting
        store.setMode("adjust")
        backend.on("plan_check") { p in try FakeBackend.ok("plan", Docs.with(Docs.map(p, "plan"), "id", "p1b")) }
        let first = store.adjustPlacements { list in Docs.mapEach(list) { x in Docs.with(x, "x", 10) } }
        assertTrue(s().adjustBusy)
        assertFalse(resolved(store.adjustPlacements({ list in list })))   // one at a time
        loop.run()
        assertTrue(first.value())
        assertFalse(s().adjustBusy)
        let sent: PyDict = try jNeed(Docs.map(backend.last("plan_check")?.params, "plan"))
        assertEquals(true, sent.get("edited"))
        try assertEquals(10, Docs.maps(sent, "placements").get(0).get("x"))
        assertEquals("p1b", s().activePlanId)
        try assertEquals("p1b", Docs.maps(s().project, "plans").get(0).get("id"))
        assertEquals(1, s().adjust?.past.size())
        assertTrue(s().dirty)
        assertFalse(resolved(store.adjustPlacements({ _ in nil })))
        store.adjustUndo()
        assertEquals("p1", s().activePlanId)
        try assertEquals(0, Docs.maps(Docs.maps(s().project, "plans").get(0), "placements").get(0).get("x"))
        store.adjustUndo()
        assertEquals("p1", s().activePlanId)
        store.adjustRedo()
        assertEquals("p1b", s().activePlanId)
        backend.next("plan_check", FakeBackend.refuse("It would stick out of the doors."))
        let bad = store.adjustPlacements({ list in list })
        loop.run()
        assertFalse(bad.value())
        assertEquals("It would stick out of the doors.", s().adjustError)
        assertFalse(s().adjustBusy)
    }

    private func resolved(_ p: Promise<Bool>) -> Bool? {
        loop.run()
        return p.value()
    }

    func testReoptimizesTheRestAroundLockedUnitsAfterLockingWhatCarriesThem() throws {
        ready()
        openWith(StoreTest.plan("p1", "h1", true, StoreTest.placement(1, 1, false), StoreTest.placement(2, 2, true, 1), StoreTest.placement(3, 3, false)))
        store.setMode("adjust")
        backend.on("plan_check") { p in try FakeBackend.ok("plan", Docs.map(p, "plan")) }
        backend.on("optimize_start") { _ in FakeBackend.ok("job_id", "j7") }
        store.reoptimizeRest()
        loop.run()
        assertEquals("Lock what the locked units stand on?", s().confirm?.title)
        assertEquals("1 unit that is not locked carries a locked unit. To keep the locked units where they are, it has to stay too and will be locked.",
                s().confirm?.description)
        assertEquals("Lock it and continue", s().confirm?.confirm)
        assertEquals(names(), backend.methods())
        store.answer(true)
        loop.run()
        assertEquals(names("plan_check", "set_dirty", "optimize_start"), backend.methods())
        let start: PyDict = try jNeed(backend.last("optimize_start")?.params)
        try assertEquals(JList<Int>.of(1, 2), Docs.list(Docs.map(start, "keep"), "steps"))
        try assertEquals("p1", Docs.map(Docs.map(start, "keep"), "plan")?.get("id"))
        try assertEquals(1, Docs.list(start, "trucks").size())
        assertEquals("p1", s().job?.replacePlanId)
        let fresh: PyDict = Docs.with(StoreTest.plan("p9", "h1", true, StoreTest.placement(1, 1, true)), "load_number", 5)
        backend.next("job_status", FakeBackend.ok("state", "done", "result", Docs.of("plans", Docs.listOf(fresh), "remaining", nil, "message", "Done.")))
        loop.advance(200)
        assertNull(s().job)
        assertEquals("adjust", s().mode)
        assertEquals("p9", s().activePlanId)
        try assertEquals(1, Docs.maps(s().project, "plans").get(0).get("load_number"))
        assertEquals(2, s().adjust?.past.size())
        store.adjustUndo()
        assertEquals("p1", s().activePlanId)
    }

    func testDoesNotReoptimizeWhenTheUserDeclinesToLock() throws {
        ready()
        openWith(StoreTest.plan("p1", "h1", true, StoreTest.placement(1, 1, false), StoreTest.placement(2, 2, false), StoreTest.placement(3, 3, true, 1, 2)))
        store.setMode("adjust")
        store.reoptimizeRest()
        loop.run()
        assertEquals("2 units that are not locked carry a locked unit. To keep the locked units where they are, they have to stay too and will be locked.",
                s().confirm?.description)
        assertEquals("Lock them and continue", s().confirm?.confirm)
        store.answer(false)
        loop.run()
        assertNull(s().confirm)
        assertNull(s().job)
        assertEquals(names(), backend.methods())
    }

    // ------------------------------------------------------------------ files

    func testAsksBeforeDiscardingUnsavedChanges() throws {
        ready()
        store.setName("Changed")
        loop.run()
        backend.forget()
        store.newProjectAction()
        loop.run()
        assertEquals("Discard unsaved changes?", s().confirm?.title)
        assertEquals("This project has changes that are not saved. Starting a new project discards them.", s().confirm?.description)
        assertEquals("Discard changes", s().confirm?.confirm)
        assertTrue(s().confirm?.destructive)
        store.answer(false)
        loop.run()
        assertEquals("Changed", s().project.get("name"))
        store.openProject("C:/a.warehousecube")
        loop.run()
        assertEquals("This project has changes that are not saved. Opening another project discards them.", s().confirm?.description)
        store.answer(false)
        loop.run()
        assertEquals(names(), backend.methods())
        store.newProjectAction()
        loop.run()
        store.answer(true)
        loop.run()
        assertEquals("Untitled load", s().project.get("name"))
        assertFalse(s().dirty)
        loop.advance(250)
        assertEquals("set_dirty", backend.methods().get(0))
        assertFalse(backend.methods().contains("check_lines"))       // an empty list is not sent
        assertTrue(backend.methods().contains("set_dirty"))
    }

    func testOpensAProjectFillsInWhatIsMissingAndShowsTheNotices() throws {
        ready()
        backend.next("project_open", FakeBackend.ok("project", Docs.of("name", "Dock 4", "trucks", Docs.listOf(Docs.of("id", "t1")), "plans", Docs.listOf(StoreTest.plan("p1", "h1", true))),
                "path", "C:/d.warehousecube", "recent", Docs.listOf(Docs.of("path", "C:/d.warehousecube")), "notices", Docs.listOf("Made with an older version.")))
        store.setSection("truck")
        let opening = store.openProject(nil)            // the backend has the file dialog
        loop.runWork()
        assertTrue(opening.isSettled())
        assertEquals("{\"path\":null}", backend.last("project_open")?.json)
        assertEquals("C:/d.warehousecube", s().path)
        assertEquals("t1", s().project.get("active_truck_id"))
        assertEquals("p1", s().activePlanId)
        assertEquals(1, s().recent.size())
        assertNull(s().busy)
        assertEquals(names("Opened \"Dock 4\"", "Made with an older version."), titles())
        assertEquals("info", lastToast()?.kind)
        loop.advance(250)
        assertEquals(names("project_open", "check_truck", "input_hash"), backend.methods())
        backend.next("project_open", FakeBackend.ok("cancelled", true))
        store.openProject(nil)
        loop.run()
        assertEquals("Dock 4", s().project.get("name"))
        backend.next("project_open", FakeBackend.refuse("This is not a project file."))
        store.openProject("C:/bad.txt")
        loop.run()
        assertEquals("This is not a project file.", lastToast()?.title)
        assertNull(s().busy)
    }

    func testShowsBusyWhileTheBackendWorks() throws {
        ready()
        loop.hold = true
        store.openProject("C:/d.warehousecube")
        loop.run()
        assertEquals("Opening…", s().busy)
        loop.runWork()
        assertNull(s().busy)
    }

    func testOpensAChosenFileWhenTheBackendHasNoFileDialog() throws {
        backend.on("bootstrap") { _ in FakeBackend.ok("desktop", false, "prefs", Docs.of()) }
        ready()
        host.file = nil
        store.openProject(nil)
        loop.run()
        assertEquals(names(".warehousecube,application/json"), host.accepts)
        assertEquals(names(), backend.methods())
        host.file = FileRef.of("dock.warehousecube", jUtf8("{\"name\":\"D\"}"))
        backend.on("project_open_bytes") { _ in FakeBackend.ok("project", Docs.of("name", "D")) }
        store.openProject(nil)
        loop.run()
        assertEquals("{\"filename\":\"dock.warehousecube\",\"data_b64\":\"eyJuYW1lIjoiRCJ9\"}", backend.last("project_open_bytes")?.json)
        assertEquals("D", s().project.get("name"))
        assertNull(s().path)
    }

    func testTakesDroppedFilesByTheirEnding() throws {
        ready()
        backend.on("project_open_bytes") { _ in FakeBackend.ok("project", Docs.of("name", "D")) }
        store.takeFile(FileRef.of("Load.WarehouseCube", [1]))
        loop.run()
        assertEquals(names("project_open_bytes"), backend.methods())
        let sheet: FileRef = FileRef.of("freight.XLSX", [1])
        store.takeFile(sheet)
        assertEquals("import", s().dialog)
        assertSame(sheet, s().importFile)
        store.takeFile(FileRef.of("notes.txt", [1]))
        assertEquals("\"notes.txt\" is not a file this application reads.", lastToast()?.title)
        assertEquals("Freight: .xlsx, .xls or .csv. Project: .warehousecube.", lastToast()?.description)
        host.file = FileRef.of("more.csv", [1])
        store.openDialog(nil)
        store.chooseImportFile()
        loop.run()
        assertEquals(".xlsx,.xls,.csv,.warehousecube", host.accepts.get(host.accepts.size() - 1))
        assertEquals("import", s().dialog)
        assertSame(host.file, s().importFile)
    }

    func testSavesTheProjectAndRemembersWhere() throws {
        ready()
        store.setName("Dock 4")
        loop.run()
        backend.forget()
        backend.next("project_save", FakeBackend.ok("saved", "C:/dock4.warehousecube", "recent", Docs.listOf(Docs.of("path", "C:/dock4.warehousecube"))))
        let saved = store.saveProject(false)
        loop.run()
        assertTrue(saved.value())
        let sent: PyDict = backend.calls.get(0).params
        assertEquals("project_save", backend.calls.get(0).method)
        assertEquals(names("project", "path"), JList<String>(sent.keySet()))
        assertNull(sent.get("path"))
        try assertEquals("Dock 4", Docs.map(sent, "project")?.get("name"))
        assertEquals("C:/dock4.warehousecube", s().path)
        assertFalse(s().dirty)
        assertEquals(1, s().recent.size())
        assertEquals("Project saved", lastToast()?.title)
        assertEquals("C:/dock4.warehousecube", lastToast()?.description)
        assertEquals(names("project_save", "set_dirty"), backend.methods())
        store.saveProject()
        loop.run()
        assertEquals("C:/dock4.warehousecube", backend.last("project_save")?.params.get("path"))
        store.saveProject(true)
        loop.run()
        assertNull(backend.last("project_save")?.params.get("path"))
        backend.next("project_save", FakeBackend.ok("cancelled", true))
        let cancelled = store.saveProject(true)
        loop.run()
        assertFalse(cancelled.value())
        backend.next("project_save", FakeBackend.refuse("The disk is full."))
        let failed = store.saveProject(true)
        loop.run()
        assertFalse(failed.value())
        assertEquals("The disk is full.", lastToast()?.title)
        assertNull(s().busy)
    }

    func testStaysDirtyWhenTheProjectChangedWhileItWasBeingSaved() throws {
        ready()
        store.setName("Dock 4")
        loop.run()
        loop.hold = true
        store.saveProject(false)
        loop.run()
        assertEquals("Saving…", s().busy)
        store.setName("Dock 5")
        loop.runWork()
        loop.hold = false
        loop.run()
        assertTrue(s().dirty)
    }

    func testAsksBeforeSavingOrExportingAnInvalidPlan() throws {
        ready()
        openWith(StoreTest.plan("p1", "h1", false), StoreTest.plan("p2", "h1", false))
        store.saveProject(false)
        loop.run()
        assertEquals("This plan is INVALID", s().confirm?.title)
        assertEquals("2 plans in this project did not pass the checks and must not be used for loading. Save anyway? It stays marked as invalid.",
                s().confirm?.description)
        assertEquals("Save anyway", s().confirm?.confirm)
        store.answer(false)
        loop.run()
        assertEquals(names(), backend.methods())
        store.setSettings(Docs.of("mode", "balanced"))
        backend.on("input_hash") { _ in FakeBackend.ok("hash", "other") }
        loop.advance(250)
        backend.forget()
        store.exportPlans("csv")
        loop.run()
        assertEquals("The plan is outdated", s().confirm?.title)
        assertEquals("Export anyway", s().confirm?.confirm)
        store.answer(true)
        loop.run()
        assertEquals("This plan is INVALID", s().confirm?.title)
        assertEquals("Export anyway", s().confirm?.confirm)
        store.answer(true)
        backend.next("export_csv", FakeBackend.ok("saved", "C:/out/assign.csv"))
        loop.run()
        assertEquals(names("export_csv"), backend.methods())
        assertEquals(names("project", "plan_ids", "units"), JList<String>(backend.calls.get(0).params.keySet()))
        assertNull(backend.calls.get(0).params.get("plan_ids"))
        assertEquals("CSV assignment saved", lastToast()?.title)
        assertEquals("C:/out/assign.csv", lastToast()?.description)
    }

    func testExportsWithPicturesOfEveryPlanAndPutsTheScreenBack() throws {
        ready()
        openWith(StoreTest.plan("p1", "h1", true, StoreTest.placement(1, 1, false)), StoreTest.plan("p2", "h1", true))
        store.selectPlan("p2")
        store.select("0#1")
        let shown = JList<String>()
        Capture.registerCapture {
            let id: String = self.s().activePlanId ?? "null"
            shown.add(id + ":" + (self.s().selected ?? "null"))
            return "data:image/png;base64," + id
        }
        backend.next("export_pdf", FakeBackend.ok("saved", "C:/out/report.pdf", "download", "/api/file/report.pdf"))
        store.exportPlans("pdf")
        loop.run()
        assertEquals("Exporting…", s().busy)
        loop.advance(100)
        assertEquals(names("p1:null", "p2:null"), shown)
        let sent: PyDict = try jNeed(backend.last("export_pdf")?.params)
        assertEquals(names("project", "plan_ids", "units", "images"), JList<String>(sent.keySet()))
        assertEquals("{\"p1\":\"data:image/png;base64,p1\",\"p2\":\"data:image/png;base64,p2\"}", Js.stringify(sent.get("images")))
        assertEquals("p2", s().activePlanId)
        assertEquals("0#1", s().selected)
        assertNull(s().busy)
        assertEquals("PDF report saved", lastToast()?.title)
        assertEquals(names(), host.downloads)                // the backend saved it itself

        backend.next("export_xlsx", FakeBackend.ok("cancelled", true))
        let before: Int = toasts().size()
        store.exportPlans("xlsx")
        loop.run()
        assertEquals(before, toasts().size())

        backend.next("export_png", FakeBackend.ok("saved", "C:/out/x.png"))
        store.exportPlans("png")
        loop.advance(100)
        assertEquals("{\"image\":\"data:image/png;base64,p2\",\"suggested_name\":\"Dock 4-truck-1\"}", backend.last("export_png")?.json)
        assertEquals("Image saved", lastToast()?.title)

        Capture.registerCapture(nil)
        store.exportPlans("png")
        loop.advance(100)
        assertEquals("The 3D view is not available, so there is no picture to save.", lastToast()?.title)
        assertNull(s().busy)
    }

    func testHandsOverDownloadsWhenTheBackendHasNoFileDialog() throws {
        backend.on("bootstrap") { _ in FakeBackend.ok("desktop", false, "prefs", Docs.of()) }
        ready()
        backend.next("template", FakeBackend.ok("saved", "template.xlsx", "download", "/api/file/template.xlsx"))
        store.downloadTemplate("xlsx")
        loop.run()
        assertEquals("{\"units\":\"imperial\",\"format\":\"xlsx\"}", backend.last("template")?.json)
        assertEquals(names("/api/file/template.xlsx"), host.downloads)
        assertEquals("Template saved", lastToast()?.title)
        store.setUnits("mm", "kg")
        store.downloadTemplate("csv")
        loop.run()
        assertEquals("{\"units\":\"metric\",\"format\":\"csv\"}", backend.last("template")?.json)
    }

    func testPrintsWhatTheBackendWrites() throws {
        ready()
        openWith(StoreTest.plan("p1", "h1", true), StoreTest.plan("p2", "h1", true))
        backend.on("print_html") { _ in FakeBackend.ok("html", "<html>steps</html>") }
        store.printInstructions(true)
        loop.advance(100)
        try assertEquals(names("p1", "p2"), Docs.list(backend.last("print_html")?.params, "plan_ids"))
        assertEquals(names("project", "plan_ids", "units", "images"), JList<String>(backend.last("print_html")?.params.keySet() ?? []))
        assertEquals(names("<html>steps</html>"), host.printed)
        store.printInstructions(false)
        loop.advance(100)
        try assertEquals(names("p1"), Docs.list(backend.last("print_html")?.params, "plan_ids"))
        backend.on("print_pallets") { _ in FakeBackend.ok("html", "<html>labels</html>") }
        store.printPallets("labels", Docs.of("labels", Docs.listOf("PLT-001")))
        loop.run()
        let sent: PyDict = try jNeed(backend.last("print_pallets")?.params)
        assertEquals(names("project", "what", "units", "labels"), JList<String>(sent.keySet()))
        try assertFalse(Docs.map(sent, "project")?.containsKey("plans"))
        try assertFalse(Docs.map(sent, "project")?.containsKey("remaining"))
        assertEquals(3, host.printed.size())
        host.printFailure = IllegalStateException("no printer")
        store.printPallets("loading")
        loop.run()
        assertEquals("Printing could not start: no printer", lastToast()?.title)
        backend.next("export_pallets_xlsx", FakeBackend.ok("saved", "C:/out/pallets.xlsx"))
        store.exportPallets()
        loop.run()
        assertEquals("Pallet workbook saved", lastToast()?.title)
    }

    func testRemovesAProjectFromTheRecentList() throws {
        ready()
        backend.next("recent_remove", FakeBackend.ok("recent", Docs.listOf()))
        store.removeRecent("C:/a.warehousecube")
        loop.run()
        assertEquals("{\"path\":\"C:/a.warehousecube\"}", backend.last("recent_remove")?.json)
        assertEquals(0, s().recent.size())
    }

    // ------------------------------------------------------------------ confirmation

    func testAsksOneQuestionAndGivesTheAnswer() throws {
        ready()
        let yes = store.ask("Delete the pallet?", nil, nil, true)
        assertEquals("Delete the pallet?", s().confirm?.title)
        assertNull(s().confirm?.confirm)
        store.answer(true)
        assertNull(s().confirm)
        loop.run()
        assertTrue(yes.value())
        let no = store.ask("Again?", "Really", "Yes")
        store.answer(false)
        loop.run()
        assertFalse(no.value())
        store.answer(true)                                  // nothing is being asked
    }

    // ------------------------------------------------------------------ pallets

    private static func whAnswer(_ lines: Any?, _ pallets: Any?, _ message: String?) -> PyDict {
        let project: PyDict = Docs.of("lines", lines, "pallets", pallets, "pallet_settings", Docs.of("length_cm", 121.92),
                "consolidations", Docs.listOf(), "load", Docs.of("mode", "by_truck"))
        let a: PyDict = FakeBackend.ok("project", project, "views", Docs.listOf(), "totals", Docs.of("boxes", 4),
                "orders", Docs.listOf(), "review", Docs.of("needs_review", false), "results", Docs.of())
        if let words = message {
            a.put("message", words)
        }
        return a
    }

    func testAsksForThePalletFiguresWhenAPalletSectionOpensAndAgainAfterEdits() throws {
        ready()
        backend.on("wh_state") { p in try StoreTest.whAnswer(Docs.list(Docs.map(p, "project"), "lines"), Docs.listOf(), nil) }
        store.setSection("pallets")
        store.setSection("pallets")
        loop.run()
        assertEquals(names("wh_state"), backend.methods())
        try assertFalse(Docs.map(backend.calls.get(0).params, "project")?.containsKey("plans"))
        try assertEquals(4, Docs.map(s().wh, "totals")?.get("boxes"))
        assertFalse(s().dirty)
        store.addLine(StoreTest.line("f1"))
        loop.advance(199)
        assertEquals(1, backend.of("wh_state").size())
        loop.advance(1)
        assertEquals(2, backend.of("wh_state").size())
        // an answer for a project that was edited meanwhile is not shown: the question is asked again
        loop.hold = true
        store.whRefresh()
        loop.run()
        store.addLine(StoreTest.line("f2"))
        let shown: PyDict = try jNeed(s().wh)
        loop.runWork()
        loop.hold = false
        loop.run()
        assertSame(shown, s().wh)
        loop.advance(250)
        assertNotSame(shown, s().wh)
        backend.on("wh_state") { _ in FakeBackend.refuse("The pallets cannot be read.") }
        store.whRefresh()
        loop.run()
        assertEquals("The pallets cannot be read.", s().whError)
        store.setSection("truck")
        store.addLine(StoreTest.line("f3"))
        let asked: Int = backend.of("wh_state").size()
        loop.advance(1000)
        assertEquals(asked, backend.of("wh_state").size())
    }

    func testCarriesOutPalletActionsOneAtATimeEachFromWhatTheOneBeforeLeft() throws {
        ready()
        store.setLines(docs(StoreTest.line("f1")))
        loop.advance(300)
        backend.forget()
        backend.on("wh_apply") { p in
            let project: PyDict = try jNeed(Docs.map(p, "project"))
            let pallets: PyList = try Docs.list(project, "pallets").copy()
            try pallets.add(Docs.of("label", Docs.map(p, "action")?.get("label")))
            return try StoreTest.whAnswer(Docs.list(project, "lines"), pallets, "Pallet " + jStr(Docs.map(p, "action")?.get("label")) + " added.")
        }
        loop.hold = true
        let first = store.whAct(Docs.of("type", "pallet_add", "label", "A"))
        let second = store.whAct(Docs.of("type", "pallet_add", "label", "B"), true)
        assertTrue(s().whBusy)
        loop.run()
        assertEquals(1, loop.waitingWork())                 // the second waits for the first
        loop.runWork()
        assertTrue(first.isSettled())
        assertTrue(first.value())
        assertFalse(second.isSettled())
        assertTrue(s().whBusy)
        loop.runWork()
        assertTrue(second.value())
        assertFalse(s().whBusy)
        assertEquals(names("wh_apply", "wh_apply"), backend.methods())
        assertEquals("{\"type\":\"pallet_add\",\"label\":\"A\"}", Js.stringify(backend.calls.get(0).params.get("action")))
        try assertEquals(0, Docs.list(Docs.map(backend.calls.get(0).params, "project"), "pallets").size())
        try assertEquals(1, Docs.list(Docs.map(backend.calls.get(1).params, "project"), "pallets").size())
        try assertEquals(2, Docs.list(s().project, "pallets").size())
        assertEquals(names("Pallet A added."), titles())
        assertTrue(s().dirty)
        loop.hold = false
        loop.advance(1000)
        assertEquals(0, backend.of("wh_state").size())      // the answer already covers the project on screen
    }

    func testKeepsUnchangedFreightRecordsAndChecksTheChangedOnes() throws {
        ready()
        let f1: PyDict = StoreTest.line("f1")
        let f2: PyDict = StoreTest.line("f2")
        openWith(StoreTest.plan("p1", "h1", true))
        store.setLines(docs(f1, f2))
        backend.on("input_hash") { _ in FakeBackend.ok("hash", "h1") }
        loop.advance(300)
        assertFalse(s().outdated)
        backend.forget()
        backend.on("wh_apply") { p in
            let lines: JList<PyDict> = try Docs.maps(Docs.map(p, "project"), "lines")
            return StoreTest.whAnswer(Docs.listOf(lines.get(0), Docs.with(lines.get(1), "qty_packed", 1)), Docs.listOf(), nil)
        }
        store.whAct(Docs.of("type", "pack", "line_id", "f2"))
        loop.run()
        let now: JList<PyDict> = try Docs.maps(s().project, "lines")
        assertSame(f1, now.get(0))
        assertNotSame(f2, now.get(1))
        assertEquals(1, now.get(1).get("qty_packed"))
        assertTrue(s().outdated)
        loop.advance(250)
        assertEquals(names("wh_apply", "check_lines", "input_hash"), backend.methods())
        assertFalse(s().outdated)
    }

    func testANewBoxGoesIntoTheListAndOnThePalletAndOutAgainWhenRefused() throws {
        ready()
        backend.on("wh_apply") { p in
            try StoreTest.whAnswer(Docs.list(Docs.map(p, "project"), "lines"), Docs.listOf(Docs.of("label", "A")), nil)
        }
        let put = store.addNewBoxes("A", Docs.with(StoreTest.line("f1"), "quantity", 3), false)
        loop.run()
        assertTrue(put.value())
        try assertEquals(1, Docs.list(s().project, "lines").size())
        assertEquals("{\"type\":\"pallet_assign\",\"label\":\"A\",\"line_id\":\"f1\",\"count\":3}",
                     Js.stringify(backend.of("wh_apply").get(0).params.get("action")))

        backend.next("wh_apply", FakeBackend.refuse("Pallet A is loaded."))
        let refused = store.addNewBoxes("A", StoreTest.line("f2"), false)
        loop.run()
        assertFalse(refused.value())
        try assertEquals(names("f1"), ids(Docs.maps(s().project, "lines")))
        assertEquals(names("Pallet A is loaded."), titles())
    }

    func testShowsARefusalAndGoesOnWithTheNextAction() throws {
        ready()
        backend.next("wh_apply", FakeBackend.refuse("That label is taken."))
        backend.next("wh_apply", StoreTest.whAnswer(Docs.listOf(), Docs.listOf(Docs.of("label", "B")), nil))
        let first = store.whAct(Docs.of("type", "pallet_add", "label", "A"))
        let second = store.whAct(Docs.of("type", "pallet_add", "label", "B"))
        loop.run()
        assertFalse(first.value())
        assertTrue(second.value())
        assertEquals(names("That label is taken."), titles())
        assertFalse(s().whBusy)
    }

    func testTellsTheCallerOfAnActionWhatWasSaidInsteadOfShowingARefusal() throws {
        ready()
        backend.next("wh_apply", FakeBackend.refuse("PLT-005 is step 5 of the plan, and the next step is 1."))
        backend.next("wh_apply", StoreTest.whAnswer(Docs.listOf(), Docs.listOf(Docs.of("label", "B")), "B is confirmed as loaded (step 1)."))
        let refused = store.whActTold(Docs.of("type", "confirm_load", "label", "PLT-005"))
        let done = store.whActTold(Docs.of("type", "confirm_load", "label", "B"))
        loop.run()
        assertEquals(Store.WhOutcome(false, "PLT-005 is step 5 of the plan, and the next step is 1."), refused.value())
        assertEquals(Store.WhOutcome(true, "B is confirmed as loaded (step 1)."), done.value())
        assertEquals(names("B is confirmed as loaded (step 1)."), titles(), "the refusal is the caller's to show; what was done is shown as always")
        try assertEquals(1, Docs.list(s().project, "pallets").size())
        assertEquals(2, backend.of("wh_apply").size())
        assertFalse(s().whBusy)
    }

    func testTellsWhenTheProjectInTheWindowIsAnotherOne() throws {
        ready()
        var told: Int = 0
        let off = store.onProjectReplaced { told += 1 }
        store.setName("Renamed")
        assertEquals(0, told, "a change of the project is not another project")
        store.newProjectAction()
        loop.run()
        store.answer(true)
        loop.run()
        assertEquals(1, told)
        off()
        store.newProjectAction()
        loop.run()
        assertEquals(1, told, "no longer listening")
    }

    func testDoesNotAdoptAnAnswerForAProjectThatChangedMeanwhile() throws {
        ready()
        backend.on("wh_apply") { _ in StoreTest.whAnswer(Docs.listOf(), Docs.listOf(Docs.of("label", "A")), "Added.") }
        loop.hold = true
        let act = store.whAct(Docs.of("type", "pallet_add", "label", "A"))
        loop.run()
        store.setName("Renamed meanwhile")
        loop.runWork()
        loop.runWork()
        assertFalse(act.value())
        assertEquals("The project changed while this was being done. Try again.", toasts().get(0).title)
        try assertEquals(0, Docs.list(s().project, "pallets").size())
    }

    func testImportsPalletColumnsThroughTheBackend() throws {
        ready()
        backend.on("wh_import") { p in StoreTest.whAnswer(p.get("lines"), p.get("pallets"), "3 pallets imported.") }
        let info: PyDict = Docs.of("filename", "manifest.xlsx")
        let done = store.importWarehouse(docs(StoreTest.line("f1")), docs(Docs.of("label", "PLT-001")), "replace", info)
        loop.run()
        assertEquals("3 pallets imported.", done.value())
        assertEquals(names("project", "lines", "pallets", "mode"), JList<String>(backend.last("wh_import")?.params.keySet() ?? []))
        assertSame(info, s().project.get("import_info"))
        try assertEquals(1, Docs.list(s().project, "pallets").size())
        assertTrue(s().dirty)
        backend.on("wh_import") { _ in FakeBackend.refuse("The file names a pallet twice.") }
        let failed = store.importWarehouse(docs(), docs(), "update", info)
        loop.run()
        assertEquals("The file names a pallet twice.", failed.error().map { e in UiApi.errorText(e) })
    }

    func testRunsAPalletCalculationPollsItAndTakesTheResult() throws {
        ready()
        backend.on("wh_apply") { _ in StoreTest.whAnswer(Docs.listOf(), Docs.listOf(Docs.of("label", "A")), nil) }
        backend.on("wh_state") { p in
            let answer: PyDict = try StoreTest.whAnswer(Docs.listOf(), Docs.list(Docs.map(p, "project"), "pallets"), nil)
            try jNeed(Docs.map(answer, "project")).put("consolidations", Docs.list(Docs.map(p, "project"), "consolidations"))
            return answer
        }
        backend.on("wh_job_start") { _ in FakeBackend.ok("job_id", "w1") }
        backend.next("job_status", FakeBackend.ok("state", "running", "progress", 0.5))
        backend.next("job_status", FakeBackend.ok("state", "done", "result", Docs.of("kind", "consolidate", "plan_id", "c7", "message", "2 pallets fewer.",
                "project", Docs.of("consolidations", Docs.listOf(Docs.of("id", "c7", "status", "proposed"))))))
        loop.hold = true
        store.whAct(Docs.of("type", "pallet_add", "label", "A"))
        loop.run()
        store.startWhJob("consolidate", Docs.of("strategy", "stack_pallets"))
        assertEquals("", s().whJob?.id)
        store.startWhJob("consolidate")
        try assertEquals("Wait for the pallet planning to finish, or cancel it.", Store.optimizeBlocker(s()))
        loop.run()
        assertEquals(1, loop.waitingWork())
        assertEquals(names(), backend.methods())
        loop.hold = false
        loop.run()
        // the change that was on its way is part of what is planned
        assertEquals(names("wh_apply", "set_dirty", "wh_job_start"), methodsWithout("wh_state"))
        let start: PyDict = try jNeed(backend.last("wh_job_start")?.params)
        assertEquals(names("kind", "project", "request"), JList<String>(start.keySet()))
        try assertEquals(1, Docs.list(Docs.map(start, "project"), "pallets").size())
        try assertEquals("stack_pallets", Docs.map(start, "request")?.get("strategy"))
        assertEquals("w1", s().whJob?.id)
        loop.advance(150)
        assertEquals(0.5, s().whJob?.status?.get("progress"))
        store.whAct(Docs.of("type", "pallet_add", "label", "B"))
        loop.run()
        assertEquals("Wait for the running calculation to finish, or cancel it.", lastToast()?.title)
        loop.advance(299)
        assertNotNull(s().whJob)
        loop.advance(1)
        assertNull(s().whJob)
        assertEquals("c7", s().consolidationId)
        try assertEquals(1, Docs.list(s().project, "consolidations").size())
        assertEquals("Consolidation proposed", lastToast()?.title)
        assertEquals("2 pallets fewer.", lastToast()?.description)
        assertEquals("wh_state", backend.calls.get(backend.calls.size() - 1).method)
    }

    func testCancelsAPalletCalculationWithoutChangingAnything() throws {
        ready()
        backend.on("wh_job_start") { _ in FakeBackend.ok("job_id", "w2") }
        backend.on("job_status") { _ in FakeBackend.ok("state", "running") }
        store.startWhJob("load_plan")
        loop.advance(150)
        store.cancelWhJob()
        store.cancelWhJob()
        assertTrue(s().whJob?.cancelling)
        backend.on("job_status") { _ in FakeBackend.ok("state", "cancelled", "result", nil) }
        loop.advance(300)
        assertEquals(1, backend.of("job_cancel").size())
        assertNull(s().whJob)
        assertEquals("Cancelled. Nothing was changed.", lastToast()?.title)
        assertEquals("info", lastToast()?.kind)

        backend.on("job_status") { _ in FakeBackend.ok("state", "error", "error", "The trailer is too small.") }
        store.startWhJob("load_plan")
        loop.advance(150)
        assertEquals("The trailer is too small.", lastToast()?.title)
        backend.on("job_status") { _ in FakeBackend.ok("state", "done", "result", Docs.of("kind", "load_plan", "message", "Ready.", "project", Docs.of("load", Docs.of("mode", "by_packed")))) }
        store.startWhJob("load_plan")
        loop.advance(150)
        assertEquals("Loading plan ready for review", lastToast()?.title)
        try assertEquals("by_packed", Docs.map(s().project, "load")?.get("mode"))
        backend.next("wh_job_start", FakeBackend.refuse("Nothing to plan."))
        store.startWhJob("load_plan")
        loop.run()
        assertNull(s().whJob)
        assertEquals("Nothing to plan.", lastToast()?.title)
    }

    func testDoesNotStartAPalletCalculationDuringAnOptimization() throws {
        try readyToOptimize()
        backend.on("optimize_start") { _ in FakeBackend.ok("job_id", "j1") }
        backend.on("job_status") { _ in FakeBackend.ok("state", "running") }
        store.optimize()
        loop.run()
        store.startWhJob("load_plan")
        assertNull(s().whJob)
        assertEquals("Cancel the running optimization first.", lastToast()?.title)
        store.newProjectAction()
        store.openProject("x")
        store.openProjectFile(FileRef.of("a.warehousecube", []))
        store.takeFile(FileRef.of("a.csv", []))
        assertEquals(5, toasts().size())
        assertNull(s().dialog)
    }

    func testSelectsPalletsAndConsolidations() throws {
        ready()
        store.selectPallet("PLT-002")
        store.selectConsolidation("c1")
        assertEquals("PLT-002", s().palletLabel)
        assertEquals("c1", s().consolidationId)
        assertEquals(7, Store.SECTIONS.size())
        assertEquals("Load Planner", Store.SECTIONS.get(4).label)
    }
}
