import Foundation
import XCTest
@testable import WarehouseCubeKit

/** The texts and decisions of the left panel and the truck dialogs, without a window. */
final class TruckModelTest: XCTestCase {
    private typealias Choice = TruckModel.Choice

    private let none = JList<PyDict>()

    private struct Started {
        let loop: TestLoop
        let backend: FakeBackend
        let store: Store
    }

    private func start() throws -> Started {
        let loop = TestLoop()
        let backend = FakeBackend()
        let settings: PyDict = Docs.of("mode", "balanced", "planning", "single", "min_support", 0.8, "stack_rules", PyList())
        let quick: PyDict = Docs.of("key", "quick", "label", "Quick", "time_limit_s", 2, "description", "Fast.")
        let balanced: PyDict = Docs.of("key", "balanced", "label", "Balanced", "time_limit_s", 10, "description", "Thorough.")
        _ = backend.on("bootstrap", { _ in
            FakeBackend.ok("app_version", "1.1.1", "desktop", true, "custom_trucks", PyList(), "recent", PyList(),
                    "default_settings", settings, "modes", Docs.listOf(quick, balanced), "prefs", Docs.of())
        })
        _ = backend.on("check_lines", { _ in FakeBackend.ok("problems", PyList()) })
        _ = backend.on("check_truck", { _ in FakeBackend.ok("problems", PyList(), "usable_volume_m3", 100.5) })
        _ = backend.on("input_hash", { _ in FakeBackend.ok("hash", "h1") })
        let store = Store(backend, loop, FakeHost(loop))
        _ = store.start()
        loop.run()
        return Started(loop: loop, backend: backend, store: store)
    }

    private func van() -> PyDict {
        return Docs.of("preset", "dry_van_53", "verified", false, "length_cm", 1600.2, "width_cm", 251.46, "height_cm", 274.32,
                "max_payload_kg", 20411.65665, "door_width_cm", nil, "door_height_cm", 269.24, "structures", PyList())
    }

    private func line(_ id: String, _ category: String, _ weight: Int?) -> PyDict {
        return Project.newLine(Docs.of("id", id, "length_cm", 100, "width_cm", 50, "height_cm", 40, "quantity", 3, "category", category,
                "weight_kg", weight))
    }

    private func assertChoices(_ expected: JList<Choice>, _ actual: JList<Choice>, file: StaticString = #filePath, line: UInt = #line) {
        XCTAssertEqual(expected.size(), actual.size(), file: file, line: line)
        if expected.size() == actual.size() {
            for i in 0..<expected.size() {
                XCTAssertTrue(expected.get(i).equals(actual.get(i)), actual.get(i).value + " " + actual.get(i).label, file: file, line: line)
            }
        }
    }

    // ------------------------------------------------------------------ step 1

    func testTheTruckSummarySpeaksTheUnitsOnScreen() throws {
        let truck: PyDict = van()
        assertEquals("630 × 99 × 108 in", try TruckModel.dimsText(truck, "in"))
        assertEquals("1,600.2 × 251.5 × 274.3 cm", try TruckModel.dimsText(truck, "cm"))
        assertEquals("52.5 × 8.25 × 9 ft", try TruckModel.dimsText(truck, "ft"))
        assertEquals("45,000 lb", try TruckModel.payloadText(truck, "lb"))
        assertEquals("not limited", try TruckModel.payloadText(Docs.with(truck, "max_payload_kg", nil), "lb"))
        // no door width: the inside width stands in; the height is the door's own
        assertEquals("99 × 106 in", try TruckModel.doorText(truck, "in"))
        XCTAssertNil(try TruckModel.builtInText(truck))
        assertEquals("1 structure", try TruckModel.builtInText(Docs.with(truck, "structures", Docs.listOf(Docs.of("kind", "beam")))))
        assertEquals("2 structures", try TruckModel.builtInText(Docs.with(truck, "structures", Docs.listOf(Docs.of(), Docs.of()))))
    }

    func testTheUnverifiedNoticeDependsOnWhereTheTruckCameFrom() throws {
        assertEquals("Typical preset dimensions — verify against your equipment", TruckModel.unverifiedNotice(van()))
        assertEquals("Dimensions not verified — measure your equipment and confirm", TruckModel.unverifiedNotice(Docs.with(van(), "preset", nil)))
        assertEquals("Dimensions not verified — measure your equipment and confirm", TruckModel.unverifiedNotice(Docs.with(van(), "preset", "")))
        assertEquals("Show this truck", TruckModel.rowTitle(true))
        assertEquals("Use this truck", TruckModel.rowTitle(false))
    }

    func testARenameIsIgnoredWhenEmptyUnchangedOrTaken() throws {
        let a: PyDict = Docs.of("id", "t1", "name", "Van")
        let b: PyDict = Docs.of("id", "t2", "name", "Box")
        let trucks = JList<PyDict>.of(a, b)
        assertEquals("Trailer 7", TruckModel.renameTo("  Trailer 7 ", a, trucks))
        XCTAssertNil(TruckModel.renameTo("   ", a, trucks))
        XCTAssertNil(TruckModel.renameTo("Van", a, trucks))
        XCTAssertNil(TruckModel.renameTo(" Box ", a, trucks))
        XCTAssertNil(TruckModel.renameTo(nil, a, trucks))
    }

    func testTheStepsAreDoneWhenTheirPartIsInOrder() throws {
        let t: Started = try start()
        XCTAssertFalse(try TruckModel.truckStepDone(t.store.get()))
        XCTAssertFalse(try TruckModel.freightStepDone(t.store.get()))
        XCTAssertFalse(try TruckModel.optimizeStepDone(t.store.get()))
        _ = try t.store.addTruck(van(), "53 ft dry van", "dry_van_53")
        t.store.setLines(JList<PyDict>.of(line("f1", "", 10)))
        t.loop.advance(1000)
        XCTAssertTrue(try TruckModel.truckStepDone(t.store.get()))
        XCTAssertTrue(try TruckModel.freightStepDone(t.store.get()))
        XCTAssertFalse(try TruckModel.optimizeStepDone(t.store.get()))
    }

    func testATruckWithAProblemLeavesStepOneOpen() throws {
        let t: Started = try start()
        let problem: PyDict = Docs.of("field", "length_cm", "message", "Too short")
        _ = t.backend.on("check_truck", { _ in FakeBackend.ok("problems", Docs.listOf(problem), "usable_volume_m3", nil) })
        _ = try t.store.addTruck(van(), "53 ft dry van", "dry_van_53")
        t.loop.advance(1000)
        XCTAssertFalse(try TruckModel.truckStepDone(t.store.get()))
    }

    // ------------------------------------------------------------------ step 2

    func testRecordsThatNeedAttentionAreCountedOnceEach() throws {
        let problems = JList<PyDict>.of(
                Docs.of("line_id", "f1", "severity", "warning"), Docs.of("line_id", "f1", "severity", "error"),
                Docs.of("line_id", "f2", "severity", "warning"), Docs.of("line_id", "f3", "severity", "error"))
        XCTAssertEqual(3, try TruckModel.attention(problems))
        XCTAssertEqual(2, try TruckModel.errors(problems))
        assertEquals("3 records need attention", TruckModel.attentionText(3))
        assertEquals("1 record needs attention", TruckModel.attentionText(1))
        assertEquals("2 records with an error cannot be planned.", TruckModel.errorsText(2))
        assertEquals("1 record with an error cannot be planned.", TruckModel.errorsText(1))
        XCTAssertEqual(0, try TruckModel.attention(none))
    }

    func testTheFreightBlockNamesItsButtonsByWhetherThereIsFreight() throws {
        assertEquals("Import Excel", TruckModel.importLabel(false))
        assertEquals("Import another Excel file", TruckModel.importLabel(true))
        assertEquals("Enter freight by hand", TruckModel.viewFreightLabel(false))
        assertEquals("View / edit freight", TruckModel.viewFreightLabel(true))
        assertEquals("example-freight.xlsx · Freight", TruckModel.importInfoText(Docs.of("filename", "example-freight.xlsx", "sheet", "Freight")))
        assertEquals("freight.csv", TruckModel.importInfoText(Docs.of("filename", "freight.csv", "sheet", nil)))
        assertEquals("freight.csv", TruckModel.importInfoText(Docs.of("filename", "freight.csv", "sheet", "")))
        XCTAssertNil(TruckModel.importInfoText(Docs.of("filename", "")))
        XCTAssertNil(TruckModel.importInfoText(nil))
    }

    func testTheKnownWeightIsUnknownOnlyWhenNoRecordHasOne() throws {
        let nothing: Project.FreightTotals = Project.freightTotals(JList<PyDict>.of(line("a", "", nil), line("b", "", nil)))
        assertEquals("unknown", try TruckModel.knownWeightText(nothing, "lb"))
        let some: Project.FreightTotals = Project.freightTotals(JList<PyDict>.of(line("a", "", 10), line("b", "", nil)))
        assertEquals("66 lb", try TruckModel.knownWeightText(some, "lb"))
        assertEquals("30 kg", try TruckModel.knownWeightText(some, "kg"))
    }

    // ------------------------------------------------------------------ step 3

    func testTheModeGivesTheTargetAndThePlaceholderOfTheTimeLimit() throws {
        let t: Started = try start()
        let found: PyDict? = try TruckModel.mode(t.store.get())
        let mode: PyDict = try XCTUnwrap(found)
        assertEquals("balanced", mode.get("key"))
        assertEquals("target 10 s", try TruckModel.targetText(mode))
        assertEquals("10 (Balanced)", try TruckModel.timeLimitPlaceholder(mode))
        assertEquals("mode default", try TruckModel.timeLimitPlaceholder(nil))
        assertEquals("target 2.5 s", try TruckModel.targetText(Docs.of("time_limit_s", 2.5)))
    }

    func testTheSupportSliderShowsWholePercent() throws {
        assertEquals("Minimum support under each unit: 80%", TruckModel.minSupportLabel(Docs.of("min_support", 0.8)))
        XCTAssertEqual(80.0, TruckModel.minSupportPercent(Docs.of("min_support", 0.8)))
        XCTAssertEqual(55.0, TruckModel.minSupportPercent(Docs.of("min_support", 0.55)))
        assertEquals("Minimum support under each unit: 100%", TruckModel.minSupportLabel(Docs.of("min_support", 1)))
    }

    func testSeveralTrucksPresetTheTruckTypeToAddToTheFirstTruck() throws {
        let trucks = JList<PyDict>.of(Docs.of("id", "t1"), Docs.of("id", "t2"))
        assertEquals(Docs.of("planning", "multi", "auto_truck_id", "t1"), TruckModel.planningMultiPatch(Docs.of("auto_truck_id", nil), trucks))
        assertEquals(Docs.of("planning", "multi", "auto_truck_id", "t2"), TruckModel.planningMultiPatch(Docs.of("auto_truck_id", "t2"), trucks))
        assertEquals(Docs.of("planning", "multi", "auto_truck_id", nil), TruckModel.planningMultiPatch(Docs.of(), none))
        assertEquals(Docs.of("auto_allocate", true, "auto_truck_id", "t1"), TruckModel.autoAllocatePatch(true, Docs.of(), trucks))
        assertEquals(Docs.of("auto_allocate", false, "auto_truck_id", "gone"),
                TruckModel.autoAllocatePatch(false, Docs.of("auto_truck_id", "gone"), trucks))
        XCTAssertTrue(TruckModel.autoTruckKnown(Docs.of("auto_truck_id", "t2"), trucks))
        XCTAssertFalse(TruckModel.autoTruckKnown(Docs.of("auto_truck_id", "gone"), trucks))
        XCTAssertFalse(TruckModel.autoTruckKnown(Docs.of("auto_truck_id", nil), trucks))
    }

    func testCategoriesAreTrimmedDistinctAndSorted() throws {
        let lines = JList<PyDict>.of(line("a", " tools ", 1), line("b", "Paint", 1), line("c", "tools", 1), line("d", "", 1), line("e", "  ", 1))
        assertEquals(JList<String>.of("Paint", "tools"), TruckModel.categories(lines))
        XCTAssertTrue(TruckModel.categories(none).isEmpty())
    }

    func testACategorySelectOffersAnyAStoredOneThatIsGoneAndThoseOfTheFreight() throws {
        let categories = JList<String>.of("Paint", "tools")
        assertChoices(JList<Choice>.of(Choice("*", "Any category"), Choice("Paint", "Paint"), Choice("tools", "tools")),
                TruckModel.categoryChoices("*", categories))
        assertChoices(JList<Choice>.of(Choice("*", "Any category"), Choice("glass", "glass"), Choice("Paint", "Paint"), Choice("tools", "tools")),
                TruckModel.categoryChoices("glass", categories))
        XCTAssertEqual(3, TruckModel.categoryChoices("tools", categories).size())
        XCTAssertEqual(1, TruckModel.categoryChoices("", JList<String>()).size())
    }

    func testANewRuleSaysTheSecondCategoryMustNotStandOnTheFirst() throws {
        assertEquals(Docs.of("lower", "Paint", "upper", "tools", "allowed", false), TruckModel.newRule(JList<String>.of("Paint", "tools", "wood")))
        assertEquals(Docs.of("lower", "Paint", "upper", "*", "allowed", false), TruckModel.newRule(JList<String>.of("Paint")))
        assertEquals(Docs.of("lower", "*", "upper", "*", "allowed", false), TruckModel.newRule(JList<String>()))
    }

    func testRulesAreChangedAndRemovedByPosition() throws {
        let first: PyDict = Docs.of("lower", "a", "upper", "b", "allowed", false)
        let second: PyDict = Docs.of("lower", "c", "upper", "d", "allowed", false)
        let rules = JList<PyDict>.of(first, second)
        let changed: JList<PyDict> = TruckModel.withRule(rules, 1, "allowed", true)
        XCTAssertTrue(first === changed.get(0))
        assertEquals(Docs.of("lower", "c", "upper", "d", "allowed", true), changed.get(1))
        assertEquals(false, second.get("allowed"))
        assertEquals(JList<PyDict>.of(second), TruckModel.withoutRule(rules, 0))
        assertEquals(rules, TruckModel.withoutRule(rules, 5))
    }

    // ------------------------------------------------------------------ the action

    func testOnlyPalletsWithContentsCountForPlanningByPallet() throws {
        let t: Started = try start()
        XCTAssertEqual(0, try TruckModel.loadedPallets(t.store.get()))
        assertEquals("1 pallet in this project. The plan uses them, approved consolidations and freight that is on no pallet.", TruckModel.palletHint(1))
        assertEquals("12 pallets in this project. The plan uses them, approved consolidations and freight that is on no pallet.",
                TruckModel.palletHint(12))
    }

    func testTheRunningJobIsDescribedFromItsStatus() throws {
        assertEquals("Optimizing…", TruckModel.jobTitle(false))
        assertEquals("Stopping…", TruckModel.jobTitle(true))
        assertEquals("Starting…", TruckModel.jobStage(nil))
        assertEquals("Starting…", TruckModel.jobStage(Docs.of("stage", "")))
        assertEquals("Strategy 3 of 16", TruckModel.jobStage(Docs.of("stage", "Strategy 3 of 16")))
        assertEquals("0%", TruckModel.jobPercent(nil))
        assertEquals("43%", TruckModel.jobPercent(Docs.of("progress", 0.425)))
        XCTAssertNil(try TruckModel.jobBest(nil))
        XCTAssertNil(try TruckModel.jobBest(Docs.of("best", nil)))
        let one: PyDict = Docs.of("cube_utilization", 0.5921, "loaded_units", 671, "total_units", 1774, "truck", 1)
        assertEquals(JList<String>.of("Best so far: ", "59.2%", " cube, 671 of 1,774 units"), try TruckModel.jobBest(Docs.of("best", one)))
        let three: PyDict = Docs.of("cube_utilization", 0.12, "loaded_units", 5, "total_units", 9, "truck", 3)
        assertEquals(JList<String>.of("Best so far: ", "12.0%", " cube, 5 of 9 units (truck 3)"), try TruckModel.jobBest(Docs.of("best", three)))
    }

    func testTheBlockersComeInTheirOrder() throws {
        let t: Started = try start()
        assertEquals("Add a truck first (step 1).", try TruckModel.blocker(t.store.get()))
        _ = try t.store.addTruck(van(), "Van", nil)
        t.loop.advance(1000)
        assertEquals("Import or enter freight first (step 2).", try TruckModel.blocker(t.store.get()))
        t.store.setLines(JList<PyDict>.of(line("f1", "", 1)))
        t.loop.advance(1000)
        XCTAssertNil(try TruckModel.blocker(t.store.get()))
        t.store.setSettings(Docs.of("planning", "multi", "auto_allocate", true, "auto_truck_id", nil))
        assertEquals("Choose which truck type to add automatically.", try TruckModel.blocker(t.store.get()))
    }

    // ------------------------------------------------------------------ dialogs

    func testACardSaysThePayloadOrThatItIsNotSet() throws {
        assertEquals("Payload 45,000 lb", try TruckModel.cardPayloadText(van(), "lb"))
        assertEquals("Payload not set", try TruckModel.cardPayloadText(Docs.with(van(), "max_payload_kg", nil), "lb"))
        assertEquals("Verified dimensions", try TruckModel.savedNote(Docs.of("truck", Docs.of("verified", true))))
        XCTAssertNil(try TruckModel.savedNote(Docs.of("truck", Docs.of("verified", false))))
    }

    func testAPresetIsNeverTakenAsVerified() throws {
        let preset: PyDict = Docs.of("key", "dry_van_53", "truck", Docs.with(van(), "verified", true))
        let template: PyDict = try TruckModel.presetTemplate(preset)
        assertEquals(false, template.get("verified"))
        assertEquals(1600.2, template.get("length_cm"))
        let own: PyDict? = try Docs.map(preset, "truck")
        assertEquals(true, own?.get("verified"))
    }

    func testANewStructureTakesTheDefaultsOfItsKind() throws {
        assertEquals(Docs.of("name", "", "kind", "wheel_well", "x_cm", 0, "y_cm", 0, "z_cm", 0, "length_cm", 0, "width_cm", 0, "height_cm", 0,
                "bears_load", true, "max_load_kg", nil, "is_floor", false), TruckModel.newStructure("wheel_well"))
        assertEquals(true, TruckModel.newStructure("raised_floor").get("is_floor"))
        assertEquals(true, TruckModel.newStructure("shelf").get("bears_load"))
        for kind in ["refrigeration_unit", "beam", "obstruction", "keep_clear", "something_new"] {
            assertEquals(false, TruckModel.newStructure(kind).get("bears_load"), kind)
            assertEquals(false, TruckModel.newStructure(kind).get("is_floor"), kind)
        }
    }

    func testChangingTheKindResetsWhatTheStructureCarries() throws {
        let shelf: PyDict = Docs.with(TruckModel.newStructure("shelf"), "max_load_kg", 200.0, "is_floor", true)
        assertEquals(Docs.of("kind", "beam", "bears_load", false, "is_floor", false, "max_load_kg", nil), TruckModel.kindPatch(shelf, "beam"))
        assertEquals(Docs.of("kind", "raised_floor", "bears_load", true, "is_floor", true, "max_load_kg", 200.0),
                TruckModel.kindPatch(shelf, "raised_floor"))
        assertEquals(Docs.of("kind", "mystery", "bears_load", false, "is_floor", false, "max_load_kg", nil), TruckModel.kindPatch(shelf, "mystery"))
        assertEquals(Docs.of("bears_load", false, "max_load_kg", nil), TruckModel.bearsPatch(shelf, false))
        assertEquals(Docs.of("bears_load", true, "max_load_kg", 200.0), TruckModel.bearsPatch(shelf, true))
    }

    func testStructuresArePatchedAndRemovedByPosition() throws {
        let a: PyDict = TruckModel.newStructure("beam")
        let b: PyDict = TruckModel.newStructure("shelf")
        let list = JList<PyDict>.of(a, b)
        let patched: JList<PyDict> = TruckModel.patchStructure(list, 1, Docs.of("x_cm", 120.0))
        XCTAssertTrue(a === patched.get(0))
        assertEquals(120.0, patched.get(1).get("x_cm"))
        assertEquals(0, b.get("x_cm"))
        assertEquals(JList<PyDict>.of(b), TruckModel.removeStructure(list, 0))
        assertEquals("beam-|shelf+|", TruckModel.structuresShape(list))
        assertEquals("", TruckModel.structuresShape(none))
    }

    func testTheKindsOnOfferComeFromTheBackendOrFromTheInterfaceItself() throws {
        assertChoices(JList<Choice>.of(Choice("beam", "Beam")),
                try TruckModel.structureKinds(Docs.of("structure_kinds", Docs.listOf(Docs.of("key", "beam", "label", "Beam")))))
        let own: JList<Choice> = try TruckModel.structureKinds(Docs.of())
        XCTAssertEqual(7, own.size())
        XCTAssertTrue(Choice("wheel_well", "Wheel well").equals(try own.getChecked(0)))
        XCTAssertTrue(Choice("keep_clear", "Area to keep clear").equals(try own.getChecked(6)))
        XCTAssertEqual(7, try TruckModel.structureKinds(nil).size())
        assertEquals("A box over a wheel, at the floor along a side wall.", TruckModel.kindInfo("wheel_well")?.note)
        XCTAssertNil(TruckModel.kindInfo("mystery"))
    }

    func testTheEditorNamesItselfAndItsUnits() throws {
        assertEquals("Custom truck", TruckModel.editorTitle(true, nil))
        assertEquals("Edit 53 ft dry van", TruckModel.editorTitle(false, Docs.of("name", "53 ft dry van")))
        assertEquals("Edit truck", TruckModel.editorTitle(false, nil))
        assertEquals("Inside dimensions of the loading space, in in and lb.", TruckModel.editorDescription("in", "lb"))
        assertEquals("Inside dimensions of the loading space, in cm and kg.", TruckModel.editorDescription("cm", "kg"))
    }

    func testTheNameMustBeGivenAndFree() throws {
        let trucks = JList<PyDict>.of(Docs.of("id", "t1", "name", "Van"), Docs.of("id", "t2", "name", "Box"))
        assertEquals("Give the truck a name", TruckModel.nameProblem(Docs.of("id", "t1", "name", "   "), trucks))
        assertEquals("Another truck already has this name", TruckModel.nameProblem(Docs.of("id", "t1", "name", " Box "), trucks))
        XCTAssertNil(TruckModel.nameProblem(Docs.of("id", "t1", "name", "Van"), trucks))
        XCTAssertNil(TruckModel.nameProblem(Docs.of("id", "t9", "name", "Reefer"), trucks))
        assertEquals("Another truck already has this name", TruckModel.nameProblem(Docs.of("id", "t9", "name", "Van"), trucks))
    }

    func testEachFieldShowsTheFirstProblemTheBackendFoundForIt() throws {
        let problems = JList<PyDict>.of(
                Docs.of("field", "length_cm", "message", "The inside length must be greater than 0."),
                Docs.of("field", nil, "message", "Something general."),
                Docs.of("field", "length_cm", "message", "A second one."),
                Docs.of("field", "door_width_cm", "message", "The door is wider than the truck."))
        let errors: JMap<String, String> = TruckModel.fieldErrors(problems)
        XCTAssertEqual(2, errors.size())
        assertEquals("The inside length must be greater than 0.", errors.get("length_cm"))
        assertEquals("The door is wider than the truck.", errors.get("door_width_cm"))
        XCTAssertTrue(TruckModel.fieldErrors(none).isEmpty())
    }

    func testATruckIsSavedOnlyAfterACleanCheckAndWithAGoodName() throws {
        XCTAssertFalse(TruckModel.canSave(false, none, nil))
        XCTAssertFalse(TruckModel.canSave(true, JList<PyDict>.of(Docs.of("message", "x")), nil))
        XCTAssertFalse(TruckModel.canSave(true, none, "Give the truck a name"))
        XCTAssertTrue(TruckModel.canSave(true, none, nil))
        assertEquals("Reefer", TruckModel.trimmed(Docs.of("id", "t1", "name", "  Reefer ")).get("name"))
    }

    func testTheUsableVolumeIsInCubicFeetWithImperialLengths() throws {
        assertEquals("Usable volume 3,898 ft³", TruckModel.usableVolumeText(110.38, "in"))
        assertEquals("Usable volume 3,898 ft³", TruckModel.usableVolumeText(110.38, "ft"))
        assertEquals("Usable volume 110.4 m³", TruckModel.usableVolumeText(110.38, "cm"))
        assertEquals("Usable volume 110.4 m³", TruckModel.usableVolumeText(110.38, "m"))
        assertEquals("Usable volume 0.0 m³", TruckModel.usableVolumeText(0.0, "mm"))
    }

    func testSizesThatAreNotSetShowAsEmptyAndEmptiedFieldsStoreZero() throws {
        XCTAssertNil(TruckModel.sizeOrNull(Docs.of("length_cm", 0), "length_cm"))
        XCTAssertNil(TruckModel.sizeOrNull(Docs.of("length_cm", 0.0), "length_cm"))
        XCTAssertNil(TruckModel.sizeOrNull(Docs.of(), "length_cm"))
        assertEquals(12.5, TruckModel.sizeOrNull(Docs.of("length_cm", 12.5), "length_cm"))
        assertEquals(0, TruckModel.orZero(nil))
        assertEquals(12.5, TruckModel.orZero(12.5))
    }
}
