import Foundation
import XCTest
@testable import WarehouseCubeKit

/** Playing the loading sequence, and the words of the panel under the 3D view. */
final class CenterLogicTest: XCTestCase {
    private var loop = TestLoop()
    private var backend = FakeBackend()
    private var made: Store? = nil

    override func setUpWithError() throws {
        loop = TestLoop()
        backend = FakeBackend()
        backend.on("bootstrap") { _ in
            FakeBackend.ok("app_version", "1.1.1", "desktop", true, "custom_trucks", Docs.listOf(), "recent", Docs.listOf(),
                           "default_settings", Docs.of("mode", "quick"), "prefs", Docs.of())
        }
        backend.on("check_lines") { _ in FakeBackend.ok("problems", Docs.listOf()) }
        backend.on("check_truck") { _ in FakeBackend.ok("problems", Docs.listOf(), "usable_volume_m3", 100.5) }
        backend.on("input_hash") { _ in FakeBackend.ok("hash", "h1") }
        let store = Store(backend, loop, FakeHost(loop))
        made = store
        _ = store.start()
        loop.run()
        let placements = PyList()
        for step in 1...5 {
            placements.add(Docs.of("step", step, "line", 0, "unit", step, "x", 0, "y", 0, "z", 0, "l", 60, "w", 40, "h", 40, "on", Docs.listOf(),
                                   "locked", false))
        }
        let plan: PyDict = Docs.of("id", "p1", "truck_id", "t1", "truck", Docs.of("id", "t1"), "load_number", 1, "lines", Docs.listOf(),
                                   "settings", Docs.of("mode", "quick"), "input_hash", "h1", "valid", true, "edited", false, "placements", placements)
        let line: PyDict = Project.newLine(Docs.of("id", "f1", "sku", "A", "length_cm", 60, "width_cm", 40, "height_cm", 40))
        let project: PyDict = Docs.of("name", "Dock 4", "trucks", Docs.listOf(Docs.of("id", "t1", "name", "Van")),
                                      "lines", Docs.listOf(line), "plans", Docs.listOf(plan))
        backend.next("project_open", FakeBackend.ok("project", project, "path", "C:/loads/dock4.warehousecube"))
        _ = try store.openProject("C:/loads/dock4.warehousecube")
        loop.advance(300)
    }

    override func tearDown() {
        Capture.registerCapture(nil)
        made = nil
    }

    func testTheTimeBetweenTwoUnitsFollowsTheSpeed() throws {
        XCTAssertEqual(1800, Playback.interval(0.5))
        XCTAssertEqual(900, Playback.interval(1))
        XCTAssertEqual(450, Playback.interval(2))
        XCTAssertEqual(225, Playback.interval(4))
        XCTAssertEqual(90, Playback.interval(10))
        XCTAssertEqual(40, Playback.interval(1000))
    }

    func testPlayingAddsAUnitPerTickAndStopsAtTheLast() throws {
        let store: Store = try jNeed(made)
        XCTAssertEqual(5, try Playback.units(store.get()))
        let playback = Playback(store)
        _ = try store.subscribe { _, _ in try playback.sync() }
        try playback.start()
        try store.setPlaying(true)
        XCTAssertEqual(1, try store.get().upTo, "playing from the end starts over")
        loop.advance(899)
        XCTAssertEqual(1, try store.get().upTo)
        loop.advance(1)
        XCTAssertEqual(2, try store.get().upTo)
        loop.advance(900)
        XCTAssertEqual(3, try store.get().upTo)
        loop.advance(1800)
        XCTAssertEqual(5, try store.get().upTo)
        XCTAssertTrue(try store.get().playing)
        loop.advance(900)
        XCTAssertFalse(try store.get().playing, "one tick after the last unit playing stops")
        loop.advance(5000)
        XCTAssertEqual(5, try store.get().upTo)
    }

    func testPausingAndTheSpeedTakeEffectAtOnce() throws {
        let store: Store = try jNeed(made)
        let playback = Playback(store)
        _ = try store.subscribe { _, _ in try playback.sync() }
        try playback.start()
        try store.setPlaying(true)
        loop.advance(900)
        XCTAssertEqual(2, try store.get().upTo)
        try store.setPlaying(false)
        loop.advance(5000)
        XCTAssertEqual(2, try store.get().upTo)
        try store.setPlaying(true)
        try store.setSpeed(10)
        loop.advance(89)
        XCTAssertEqual(2, try store.get().upTo)
        loop.advance(1)
        XCTAssertEqual(3, try store.get().upTo)
        playback.stop()
        loop.advance(5000)
        XCTAssertEqual(3, try store.get().upTo, "a stopped player leaves the state alone")
    }

    func testTheWordsOfThePanel() throws {
        XCTAssertEqual("All 671 units loaded", try CenterLogic.sequenceText(671, 671))
        XCTAssertEqual("Loaded 12 of 1,671", try CenterLogic.sequenceText(12, 1671))
        XCTAssertEqual(1, CenterLogic.instructionStep(nil, 10))
        XCTAssertEqual(10, CenterLogic.instructionStep(99, 10))
        XCTAssertEqual(4, CenterLogic.instructionStep(4, 10))
        XCTAssertEqual("INVALID · 1 violation", try CenterLogic.invalidText(1))
        XCTAssertEqual("INVALID · 12 violations", try CenterLogic.invalidText(12))
        XCTAssertEqual("Lock the units that must stay where they are first", try CenterLogic.reoptimizeTip(0))
        XCTAssertEqual("Keeps the 1 locked unit in place and plans everything else again", try CenterLogic.reoptimizeTip(1))
        XCTAssertEqual("Keeps the 3 locked units in place and plans everything else again", try CenterLogic.reoptimizeTip(3))
    }

    func testTheMoveStepsFollowTheUnitAndOrientationsAreNamedInIt() throws {
        let store: Store = try jNeed(made)
        XCTAssertTrue(CenterLogic.IMPERIAL_STEPS === CenterLogic.moveSteps("in"))
        XCTAssertTrue(CenterLogic.IMPERIAL_STEPS === CenterLogic.moveSteps("ft"))
        XCTAssertTrue(CenterLogic.METRIC_STEPS === CenterLogic.moveSteps("cm"))
        XCTAssertTrue(CenterLogic.METRIC_STEPS === CenterLogic.moveSteps("mm"))
        XCTAssertEqual(15.24, CenterLogic.IMPERIAL_STEPS.get(2).cm)
        XCTAssertEqual("6 in", CenterLogic.IMPERIAL_STEPS.get(2).label)
        XCTAssertEqual("10 cm", CenterLogic.METRIC_STEPS.get(2).label)
        let o: PyDict = Docs.of("l", 30.48, "w", 40.64, "h", 30.48, "turn", "quarter")
        let text: String = try CenterLogic.orientationText(o, "in")
        XCTAssertTrue(text.hasPrefix("12 × 16 × 12 in · "), text)
        let sideways: PyDict = Docs.with(o, "turn", "sideways")
        XCTAssertEqual("30.5 × 40.6 × 30.5 cm · sideways", try CenterLogic.orientationText(sideways, "cm"))
        XCTAssertNil(try store.get().upTo)
    }

    // ------------------------------------------------------------------ not in the Java: the logic taken out of the panel

    func testACoordinateIsTakenOnlyWhenItChanged() throws {
        let field = CoordField()
        try field.show(25.4, "in", false)
        XCTAssertEqual("10", field.text)
        XCTAssertNil(try field.commit())
        field.text = "abc"
        XCTAssertNil(try field.commit())
        XCTAssertEqual("10", field.text)
        field.text = "12"
        XCTAssertEqual(try jNeed(field.commit()), 30.48, accuracy: 1e-9)
        try field.show(25.4, "in", true)
        XCTAssertEqual("12", field.text, "what is being typed stays")
        try field.show(25.4, "in", false)
        XCTAssertEqual("10", field.text)
    }

    func testSaysWhichRulesAreBroken() throws {
        let broken = JList<PyDict>()
        for i in 0..<52 {
            broken.add(i == 0 ? Docs.of("message", "No doors") : Docs.of("step", i, "message", "Overlaps"))
        }
        let texts: JList<String> = try AdjustModel.violationTexts(broken)
        XCTAssertEqual(51, texts.size())
        XCTAssertEqual("No doors", texts[0])
        XCTAssertEqual("Step 1: Overlaps", texts[1])
        XCTAssertEqual("and 2 more", texts[50])
    }

    func testThePanelOfAPlanWhoseTruckHasNoSize() throws {
        let store: Store = try jNeed(made)
        let panel: CenterLogic.Panel = try CenterLogic.panel(store.get())
        XCTAssertFalse(panel.drawn)
        XCTAssertTrue(panel.hinted)
        XCTAssertFalse(panel.invalid)
        XCTAssertEqual(" · 5 units loaded", panel.loadedText)
        XCTAssertTrue(try CenterLogic.tabs(store.get()).isEmpty())
        XCTAssertEqual("Plan a load in three steps", try CenterLogic.hint(store.get(), panel).title)
        let plan: PyDict = try jNeed(panel.plan)
        XCTAssertNil(try CenterLogic.instructions(store.get(), plan, panel.placements), "the plan has no freight lines")
        try CenterLogic.select(store, 3)
        XCTAssertEqual("0#3", try store.get().selected)
        try CenterLogic.slide(store, 5, 5)
        XCTAssertNil(try store.get().upTo)
        try CenterLogic.slide(store, 2, 5)
        XCTAssertEqual(2, try store.get().upTo)
    }
}
