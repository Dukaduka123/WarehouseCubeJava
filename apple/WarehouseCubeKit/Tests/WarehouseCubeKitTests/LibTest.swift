import Foundation
import XCTest
@testable import WarehouseCubeKit

/** The helpers of the interface. The nested classes of the Java test are the parts between the lines. */
final class LibTest: UiTestCase {
    static func line(_ patch: Any?...) -> PyDict {
        let l: PyDict = Project.newLine()
        l.put("length_cm", 60)
        l.put("width_cm", 40)
        l.put("height_cm", 40)
        l.putAll(Docs.dictOf(patch))
        return l
    }

    static func box(_ patch: Any?...) -> PyDict {
        let p: PyDict = Docs.of(
                "step", 1, "line", 0, "unit", 1, "unit_id", "f#1", "x", 0, "y", 0, "z", 0, "l", 60, "w", 40, "h", 40, "turn", "none",
                "support", 1, "on", PyList(), "access", "clear", "reach", 0, "load_above_kg", 0, "flags", PyList(), "locked", false,
                "instruction", "cm text", "instruction_in", "inch text", "instruction_parts", PyDict(), "notes", PyList())
        p.putAll(Docs.dictOf(patch))
        return p
    }

    static func total(_ legend: JList<Colors.LegendEntry>) -> Int {
        var n: Int = 0
        for e in legend {
            n += e.count
        }
        return n
    }

    private static func labels(_ legend: JList<Colors.LegendEntry>) -> JList<String> {
        let out = JList<String>()
        for e in legend {
            out.add(e.label)
        }
        return out
    }

    private static func lastOf(_ s: Colors.ColorScheme) -> Colors.LegendEntry {
        return s.legend().get(s.legend().size() - 1)
    }

    // ------------------------------------------------------------------ units

    func testConvertsExactlyByDefinition() throws {
        assertEquals(2.54, try Units.toCm(1, "in"))
        assertEquals(30.48, try Units.toCm(1, "ft"))
        assertEquals(0.45359237, try Units.toKg(1, "lb"))
        assertNear(630, try Units.fromCm(1600.2, "in"), 5e-10)
    }

    func testShowsATypedValueBackDigitForDigit() throws {
        assertEquals("48", try Units.lengthInput(Units.toCm(48, "in"), "in"))
        assertEquals("47.5", try Units.lengthInput(Units.toCm(47.5, "in"), "in"))
        assertEquals("53", try Units.lengthInput(Units.toCm(53, "ft"), "ft"))
        assertEquals("45000", try Units.weightInput(Units.toKg(45000, "lb"), "lb"))
        assertEquals("23.622", try Units.lengthInput(60.0, "in"))
        assertEquals("", try Units.lengthInput(nil, "in"))
    }

    func testReadsWhatPeopleType() throws {
        assertEquals(48.0, Units.parseNumber(" 48 "))
        assertEquals(1.5, Units.parseNumber("1,5"))
        assertEquals(1234.5, Units.parseNumber("1,234.5"))
        assertNull(Units.parseNumber("abc"))
        assertNull(Units.parseNumber(""))
    }

    func testFormatsForReadingAndNeverInventsAMissingValue() throws {
        assertEquals("630 in", try Units.formatLength(1600.2, "in"))
        assertEquals("52.5 ft", try Units.formatLength(1600.2, "ft"))
        assertEquals("45,000 lb", try Units.formatWeight(20411.65665, "lb"))
        assertEquals("–", try Units.formatWeight(nil, "lb"))
        assertEquals("60 × 40 × 40 cm", try Units.formatDims(60.0, 40.0, 40.0, "cm"))
        assertEquals("size not known", try Units.formatDims(60.0, nil, 40.0, "cm"))
        assertEquals("35.3 ft³", Units.formatVolume(1.0, "in"))
        assertEquals("110 m³", Units.formatVolume(110.4, "cm"))
    }

    func testFormatsRatiosAndDurations() throws {
        assertEquals("81.2%", Format.percent(0.8123, 1))
        assertEquals("–", Format.percent(nil))
        assertEquals("4.2 s", Format.seconds(4.2))
        assertEquals("1 min 12 s", Format.seconds(72.0))
    }

    func testKeepsOptionsAndSmallHelpers() throws {
        let typed: Double? = Units.parseNumber("1.234,5")
        assertEquals("1.5", typed.map { v in Units.tidy(v - 1233) })
        assertEquals("48", Units.tidy(47.99999999999999))
        assertEquals("122.2375", Units.tidy(122.2375))
        assertEquals("630", try Units.formatLength(1600.2, "in", false, nil))
        assertEquals("205 lb/ft²", Units.formatFloorLoad(1000.0, "lb"))
        assertEquals("imperial", Units.unitSystem("ft"))
        assertEquals("3 records", Format.plural(3, "record"))
        assertEquals("1 box", Format.plural(1, "box", "boxes"))
        assertEquals("12,345", Format.count(12345.4))
        assertEquals("", Format.dateTime("nonsense"))
        assertFalse(Format.dateTime("2026-01-31T12:00:00+00:00").isEmpty)
    }

    /** Not in the Java: its parsers of dates are written by hand here. */
    func testReadsMomentsInEveryForm() throws {
        let utc: String = Format.dateTime("2026-01-31T12:00:00Z")
        assertEquals(utc, Format.dateTime("2026-01-31T13:00+01:00"))
        assertEquals(utc, Format.dateTime("2026-01-31T06:30:00.250-05:30"))
        assertFalse(Format.dateTime("2026-01-31").isEmpty)
        assertFalse(Format.dateTime("2026-01-31T12:00:00").isEmpty)
        assertEquals("", Format.dateTime("2026-02-31T12:00:00Z"))
        assertEquals("", Format.dateTime("2026-01-31T12:00:00+99:00"))
        assertEquals("", Format.dateTime("2026-01-31T12:00:00+0100"))
        assertEquals("", Format.dateTime(nil))
    }

    // ------------------------------------------------------------------ colour schemes

    private func many() -> JList<PyDict> {
        let out = JList<PyDict>()
        for i in 0..<40 {
            let weight: Int? = i < 30 ? i + 1 : nil
            out.add(LibTest.line("sku", "SKU-" + String(i), "category", i % 2 == 1 ? "food" : "chemicals", "weight_kg", weight))
        }
        return out
    }

    private func placed() -> JList<PyDict> {
        let out = JList<PyDict>()
        for i in 0..<40 {
            out.add(LibTest.box("step", i + 1, "line", i, "l", 10 + i, "w", 10, "h", 10))
        }
        return out
    }

    func testGivesTheBiggestSkusAHueAndTheRestOther() throws {
        let placed: JList<PyDict> = self.placed()
        let s: Colors.ColorScheme = try Colors.colorScheme(many(), placed, "sku", "light")
        assertEquals(Colors.MAX_CLASS_COLORS + 1, s.legend().size())
        assertEquals("Other (" + String(40 - Colors.MAX_CLASS_COLORS) + " SKUs)", LibTest.lastOf(s).label)
        assertEquals(40, LibTest.total(s.legend()))
        // the largest box (last line) has its own colour, the smallest shares "Other"
        assertEquals("sku:SKU-39", s.keyOf(placed.get(39)))
        assertEquals("sku:~other", s.keyOf(placed.get(0)))
        let colors = JSet<String>()
        for e in s.legend() {
            colors.add(e.color)
        }
        assertEquals(s.legend().size(), colors.size())
    }

    func testDoesNotDependOnWhatIsVisible() throws {
        let placed: JList<PyDict> = self.placed()
        let all: Colors.ColorScheme = try Colors.colorScheme(many(), placed, "sku", "dark")
        let again: Colors.ColorScheme = try Colors.colorScheme(many(), placed, "sku", "dark")
        assertEquals(again.colorOf(placed.get(39)), all.colorOf(placed.get(39)))
    }

    func testColoursByCategoryAndNamesFreightWithoutOne() throws {
        let lines: JList<PyDict> = docs(LibTest.line("category", "food"), LibTest.line("category", ""))
        let boxes: JList<PyDict> = docs(LibTest.box("line", 0), LibTest.box("step", 2, "line", 1, "unit", 1))
        let s: Colors.ColorScheme = try Colors.colorScheme(lines, boxes, "category", "light")
        assertEquals(names("food", "No category"), LibTest.labels(s.legend()))
    }

    func testColoursByDestinationFallingBackToTheStopNumber() throws {
        let lines: JList<PyDict> = docs(LibTest.line("destination", "Dallas"), LibTest.line("delivery_stop", 2))
        let boxes: JList<PyDict> = docs(LibTest.box("line", 0), LibTest.box("step", 2, "line", 1))
        let s: Colors.ColorScheme = try Colors.colorScheme(lines, boxes, "destination", "light")
        let labels: JList<String> = LibTest.labels(s.legend())
        labels.sort { a, b in jCompare(a, b) }
        assertEquals(names("Dallas", "Stop 2"), labels)
    }

    /** Not in the Java: classes of one volume come in the order of its collator, which is written by hand here. */
    func testClassesOfOneVolumeComeInTheOrderOfTheAlphabet() throws {
        let lines = JList<PyDict>()
        let boxes = JList<PyDict>()
        for name in names("b", "É", "e", "A-2", "a1", "a", "A") {
            lines.add(LibTest.line("category", name))
            boxes.add(LibTest.box("step", boxes.size() + 1, "line", boxes.size()))
        }
        let s: Colors.ColorScheme = try Colors.colorScheme(lines, boxes, "category", "light")
        assertEquals(names("a", "A", "a1", "A-2", "b", "e", "É"), LibTest.labels(s.legend()))
    }

    func testBandsWeightAndKeepsUnknownWeightApart() throws {
        let placed: JList<PyDict> = self.placed()
        let s: Colors.ColorScheme = try Colors.colorScheme(many(), placed, "weight", "light") { kg in Js.toFixed(kg, 0) + " kg" }
        var unknown: Colors.LegendEntry? = nil
        for e in s.legend() {
            if e.key == "w:unknown" {
                unknown = e
            }
        }
        assertEquals(10, unknown?.count)
        assertEquals("Weight unknown", unknown?.label)
        assertEquals(40, LibTest.total(s.legend()))
        XCTAssertNotEqual(s.colorOf(placed.get(0)), s.colorOf(placed.get(29)))
        assertEquals("w:unknown", s.keyOf(placed.get(35)))
    }

    func testSaysSoWhenNoWeightIsKnownAtAll() throws {
        let s: Colors.ColorScheme = try Colors.colorScheme(docs(LibTest.line()), docs(LibTest.box()), "weight", "light")
        assertEquals(1, s.legend().size())
        let e: Colors.LegendEntry = LibTest.lastOf(s)
        assertEquals("w:unknown", e.key)
        assertEquals("Weight unknown", e.label)
        assertFalse(e.color.isEmpty)
        assertEquals(1, e.count)
    }

    func testBandsTheLoadingSequenceInStepRangesThatCoverEveryStepOnce() throws {
        let placed: JList<PyDict> = self.placed()
        let s: Colors.ColorScheme = try Colors.colorScheme(many(), placed, "sequence", "light")
        assertEquals("Steps 1–7", s.legend().get(0).label)
        assertEquals(40, LibTest.total(s.legend()))
        assertEquals("seq:0", s.keyOf(placed.get(0)))
        assertEquals(LibTest.lastOf(s).key, s.keyOf(placed.get(39)))
    }

    func testMakesEqualBands() throws {
        let two: JList<JList<Double>> = Colors.bands(0, 10, 2)
        assertEquals(2, two.size())
        assertEquals(JList<Double>.of(0, 5), two.get(0))
        assertEquals(JList<Double>.of(5, 10), two.get(1))
        let one: JList<JList<Double>> = Colors.bands(3, 3, 5)
        assertEquals(1, one.size())
        assertEquals(JList<Double>.of(3, 3), one.get(0))
    }

    func testColoursByFreightType() throws {
        let lines: JList<PyDict> = docs(LibTest.line("freight_type", "pallet"), LibTest.line())
        let boxes: JList<PyDict> = docs(LibTest.box("line", 0), LibTest.box("step", 2, "line", 1), LibTest.box("step", 3, "line", 1, "unit", 2))
        let s: Colors.ColorScheme = try Colors.colorScheme(lines, boxes, "type", "dark")
        let expected: JList<Colors.LegendEntry> = JList<Colors.LegendEntry>.of(
                Colors.LegendEntry("type:carton", "Carton", "#7d8798", 2), Colors.LegendEntry("type:pallet", "Pallet", "#338ced", 1))
        assertEquals(expected, s.legend())
        assertEquals("type:pallet", s.keyOf(LibTest.box("line", 0)))
        assertNull(s.note())
    }

    // ------------------------------------------------------------------ outdated detection

    private func plans() -> JList<PyDict> {
        return docs(Docs.of("id", "p1", "input_hash", "aaa"), Docs.of("id", "p2", "input_hash", "aaa"))
    }

    private func current(_ first: String?, _ second: String?) -> JMap<String, String?> {
        let m = JMap<String, String?>()
        m.put("p1", first)
        m.put("p2", second)
        return m
    }

    func testIsCurrentWhenEveryPlanCarriesTheHashOfTheInputsAsTheyAreNow() throws {
        assertFalse(Project.plansOutdated(plans(), current("aaa", "aaa")))
    }

    func testIsOutdatedWhenTheInputsHashDifferently() throws {
        assertTrue(Project.plansOutdated(plans(), current("bbb", "bbb")))
        assertTrue(Project.plansOutdated(plans(), current("aaa", "bbb")))
    }

    func testIsOutdatedWhenThereIsNothingLeftToPlanWith() throws {
        assertTrue(Project.plansOutdated(plans(), current(nil, nil)))
    }

    func testHasNothingToSayWithoutPlansOrBeforeTheBackendAnswered() throws {
        assertFalse(Project.plansOutdated(docs(), JMap<String, String?>()))
        assertFalse(Project.plansOutdated(plans(), JMap<String, String?>()))
    }

    // ------------------------------------------------------------------ undo and redo

    func testWalksBackAndForth() throws {
        typealias H = History<String>
        var h: H = H.startHistory("a")
        h = H.commit(h, "b")
        h = H.commit(h, "c")
        assertEquals("c", h.present)
        h = H.undo(h)
        assertEquals("b", h.present)
        h = H.undo(h)
        assertEquals("a", h.present)
        assertSame(h, H.undo(h))
        assertFalse(H.canUndo(h))
        assertTrue(H.canRedo(h))
        h = H.redo(H.redo(h))
        assertEquals("c", h.present)
        assertSame(h, H.redo(h))
        assertFalse(H.canUndo(nil))
        assertFalse(H.canRedo(nil))
    }

    func testDropsTheRedoBranchOnANewChange() throws {
        typealias H = History<Int>
        var h: H = H.commit(H.commit(H.startHistory(1), 2), 3)
        h = H.commit(H.undo(h), 9)
        assertEquals(9, h.present)
        assertEquals(0, h.future.size())
        assertEquals(2, H.undo(h).present)
    }

    func testKeepsABoundedPast() throws {
        typealias H = History<Int>
        var h: H = H.startHistory(0)
        for i in 1...(H.MAX_HISTORY + 50) {
            h = H.commit(h, i)
        }
        assertEquals(H.MAX_HISTORY, h.past.size())
        assertEquals(H.MAX_HISTORY + 50, h.present)
    }

    // ------------------------------------------------------------------ coordinate mapping

    // engine x (front wall -> doors), y (left wall), z (up)  ->  scene x, z up as y, y as -z
    private func toWorld(_ x: Double, _ y: Double, _ z: Double) -> JList<Double> {
        let rx: Double = Coords.ENGINE_ROTATION.get(0)
        let c: Double = cos(rx)
        let s: Double = sin(rx)
        let up: Double = (y * c - z * s) * Coords.CM
        let out: Double = (y * s + z * c) * Coords.CM
        return JList<Double>.of(x * Coords.CM, up, out)
    }

    func testTakesTheEngineFrameToTheYUpSceneInMetres() throws {
        assertNear(JList<Double>.of(16, 2.7, -2.5), toWorld(1600, 250, 270), 0.005)
        assertNear(JList<Double>.of(16, 2.7, -2.5), Coords.engineToWorld(1600, 250, 270), 1e-12)
        assertNear(JList<Double>.of(1600, 250, 270), Coords.worldToEngine(16, 2.7, -2.5), 1e-9)
        assertEquals(0.0, Coords.engineToWorld(1, 0, 1).get(2))
        assertEquals(JList<Double>.of(30, 20, 20), Coords.boxCenter(Coords.Box(0, 0, 0, 60, 40, 40)))
    }

    func testLooksAtTheMiddleOfTheTruckFromEveryNamedViewAndFitsIt() throws {
        for view in names("iso", "top", "left", "right", "rear", "front") {
            let c: Coords.Camera = try Coords.cameraFor(view, 1600, 250, 270, 1.6, 32)
            assertEquals(JList<Double>.of(8, 1.35, -1.25), c.target)
            var square: Double = 0
            for i in 0..<3 {
                let d: Double = c.position.get(i) - c.target.get(i)
                square += d * d
            }
            assertTrue(square.squareRoot() > 8)
        }
        assertTrue(try Coords.cameraFor("top", 1600, 250, 270).position.get(1) > 10)
        assertTrue(try Coords.cameraFor("rear", 1600, 250, 270).position.get(0) > 16)
        assertTrue(try Coords.cameraFor("front", 1600, 250, 270).position.get(0) < 0)
        assertTrue(try Coords.cameraFor("left", 1600, 250, 270).position.get(2) > 0)
    }

    // ------------------------------------------------------------------ project helpers

    func testSumsFreightAndCountsAMissingWeightAsMissingNotAsZero() throws {
        let lines: JList<PyDict> = docs(LibTest.line("quantity", 10, "weight_kg", 12), LibTest.line("quantity", 5, "weight_kg", nil))
        let t: Project.FreightTotals = Project.freightTotals(lines)
        assertEquals(2, t.records)
        assertEquals(15.0, t.units)
        assertEquals(120.0, t.knownWeightKg)
        assertEquals(1, t.missingWeightRecords)
        assertEquals(5.0, t.missingWeightUnits)
        assertNear(15 * 0.096, t.volumeM3, 0.005)
    }

    func testNamesTrucksUniquely() throws {
        assertEquals("53 ft dry van", Project.uniqueName("53 ft dry van", names()))
        assertEquals("53 ft dry van 2", Project.uniqueName("53 ft dry van", names("53 ft dry van")))
        assertEquals("Van 3", Project.uniqueName("Van 2", names("Van", "Van 2")))
        assertEquals("Truck", Project.uniqueName("  ", names()))
    }

    func testMakesATruckFromAPresetWithoutSharingItsStructures() throws {
        let structure: PyDict = Docs.of("name", "w", "kind", "wheel_well", "x_cm", 0, "y_cm", 0, "z_cm", 0,
                "length_cm", 1, "width_cm", 1, "height_cm", 1, "bears_load", false, "max_load_kg", nil, "is_floor", false)
        let structures: PyList = Docs.listOf(structure)
        let preset: PyDict = Docs.of("length_cm", 1600, "width_cm", 250, "height_cm", 270, "structures", structures)
        let t: PyDict = try Project.truckFrom(preset, "Van", names("Van"), "dry_van_53")
        assertEquals("Van 2", t.get("name"))
        assertEquals("dry_van_53", t.get("preset"))
        assertEquals(false, t.get("verified"))
        assertNotSame(structures, t.get("structures"))
        assertNotSame(structure, try Docs.list(t, "structures").get(0))
        assertEquals(structure, try Docs.list(t, "structures").get(0))
        assertTrue(Docs.str(t, "id", "").jMatches("^t-[0-9a-f]{12}$"))
        assertEquals(1600, t.get("length_cm"))
        assertSame(structures, preset.get("structures"))
        let bare: PyDict = try Project.truckFrom(nil, "", names(), nil)
        assertEquals("Truck", bare.get("name"))
        assertNull(bare.get("preset"))
        let keys: JList<String> = names("preset", "verified", "length_cm", "width_cm", "height_cm", "max_payload_kg", "door_width_cm", "door_height_cm",
                "clearance_top_cm", "clearance_rear_cm", "front_support_cm", "rear_support_cm", "max_front_kg", "max_rear_kg", "axle_count",
                "floor_limit_kg_m2", "structures", "note", "id", "name")
        assertEquals(keys, JList<String>(bare.keySet()))
    }

    func testFindsTheTiersOfALoad() throws {
        let load: JList<PyDict> = docs(Docs.of("z", 0), Docs.of("z", 40), Docs.of("z", 40.00001), Docs.of("z", 0), Docs.of("z", 80))
        assertEquals(JList<Double>.of(0, 40, 80), Project.tiers(load))
    }

    private func p(_ step: Int, _ on: PyList, _ locked: Bool) -> PyDict {
        return Docs.of("step", step, "on", on, "locked", locked)
    }

    func testFindsTheUnlockedUnitsThatLockedUnitsStandOnThroughOtherUnits() throws {
        let none = PyList()
        let a: JList<PyDict> = docs(p(1, none, false), p(2, Docs.listOf(1), false), p(3, Docs.listOf(2), true), p(4, none, false))
        assertEquals(JList<Int>.of(1, 2), try Project.unlockedSupports(a))
        let b: JList<PyDict> = docs(p(1, none, true), p(2, Docs.listOf(1), true), p(3, Docs.listOf(2), false))
        assertEquals(JList<Int>(), try Project.unlockedSupports(b))
        let c: JList<PyDict> = docs(p(1, none, false), p(2, Docs.listOf(1), true), p(3, Docs.listOf(2), true))
        assertEquals(JList<Int>.of(1), try Project.unlockedSupports(c))
    }

    func testKeysAUnitByLineAndNumber() throws {
        assertEquals("3#7", Project.unitKey(Docs.of("line", 3, "unit", 7)))
        assertEquals("3#7", Project.unitKey(Docs.of("line", 3.0, "unit", 7.0)))
        assertEquals("3#7", Project.unitKey(3, 7))
    }

    func testKeepsUnknownKeysOfAnOpenedProjectAndFillsInWhatIsMissing() throws {
        let opened: PyDict = Docs.of("name", "X", "trucks", Docs.listOf(Docs.of("id", "t1")), "extra", 1)
        let metric: PyDict = Docs.of("length", "cm", "weight", "kg")
        let imperial: PyDict = Docs.of("length", "in", "weight", "lb")
        let p: PyDict = try Project.normalizeProject(opened, nil, metric)
        assertEquals("X", p.get("name"))
        assertEquals("t1", p.get("active_truck_id"))
        assertEquals(PyList(), p.get("lines"))
        assertEquals("balanced", try Docs.map(p, "settings")?.get("mode"))
        assertEquals(1, p.get("extra"))
        assertEquals(metric, p.get("units"))
        assertSame(opened.get("trucks"), p.get("trucks"))
        let empty: PyDict = try Project.newProject(nil, imperial)
        assertEquals(PyList(), empty.get("plans"))
        let fresh: PyDict = try Project.newProject(Docs.of("default_settings", Docs.of("mode", "quick")), imperial)
        assertEquals("quick", try Docs.map(fresh, "settings")?.get("mode"))
        assertEquals(20, try Docs.map(fresh, "settings")?.get("max_trucks"))
        let expected: JList<String> = names(
                "{\"format\":\"warehousecube-project\",\"version\":2,\"name\":\"Untitled load\",\"units\":{\"length\":\"in\",\"weight\":\"lb\"},",
                "\"trucks\":[],\"active_truck_id\":null,\"lines\":[],\"settings\":{\"mode\":\"balanced\",\"time_limit_s\":null,\"objective\":\"max_volume\",",
                "\"min_support\":0.75,\"require_centered_support\":true,\"enforce_access\":true,\"reach_limit_cm\":60,\"weight_guard_ratio\":1.5,",
                "\"keep_orders_together\":false,\"enforce_stop_order\":false,\"stack_rules\":[],\"planning\":\"single\",\"auto_allocate\":false,",
                "\"auto_truck_id\":null,\"max_trucks\":20},\"plans\":[],\"remaining\":[],\"import_info\":null,\"pallets\":[],",
                "\"pallet_settings\":{\"length_cm\":121.92,\"width_cm\":101.6,\"deck_height_cm\":15.24,\"tare_kg\":null,\"max_height_cm\":182.88,",
                "\"max_gross_kg\":null,\"overhang_cm\":0,\"stack_mode\":\"auto\",\"stack_clearance_cm\":5,\"stack_weight_ratio\":1,",
                "\"allow_unverified_stacks\":false,\"stack_same_destination\":true,\"min_top_coverage\":0.8,\"allow_mixed_destinations\":false,",
                "\"keep_orders_separate\":false,\"separation_rules\":[],\"equipment_max_kg\":null,\"equipment_lift_height_cm\":null,",
                "\"strategy\":\"stack_pallets\",\"volume_goal_m3\":null},\"consolidations\":[],",
                "\"load\":{\"mode\":\"by_truck\",\"reserve\":false,\"plan\":null,\"pending\":null,\"versions\":[],\"events\":[]}}")
        assertEquals(jJoin("", expected), Js.stringify(empty))
    }

    func testSortsBySeverityAndComputesOverallUtilizationByVolume() throws {
        let sorted: JList<PyDict> = Project.bySeverity(docs(Docs.of("severity", "info"), Docs.of("severity", "danger"), Docs.of("severity", "warning")))
        let order = JList<String>()
        for w in sorted {
            order.add(Docs.str(w, "severity", ""))
        }
        assertEquals(names("danger", "warning", "info"), order)
        assertEquals(0.5, try Project.overallUtilization(docs(plan(80, 100), plan(20, 100))))
        assertNull(try Project.overallUtilization(docs()))
    }

    private func plan(_ loaded: Int, _ usable: Int) -> PyDict {
        return Docs.of("summary", Docs.of("loaded_volume_m3", loaded, "usable_volume_m3", usable))
    }

    // ------------------------------------------------------------------ instructions

    private let lines: JList<PyDict> = JList<PyDict>.of(LibTest.line("sku", "BOX-M", "name", "Medium carton"))
    private let truck: PyDict = Docs.of("width_cm", 240)
    private let first: PyDict = LibTest.box()
    private let second: PyDict = LibTest.box("step", 2, "unit", 2, "x", 60.96, "y", 200, "z", 40, "on", Docs.listOf(1))

    private func byStep(_ s: Int) -> PyDict? {
        return s == 1 ? first : s == 2 ? second : nil
    }

    func testUsesTheBackendTextForInchesAndCentimetres() throws {
        assertEquals("inch text", try UiInstructions.instructionText(first, lines, truck, byStep, "in"))
        assertEquals("cm text", try UiInstructions.instructionText(first, lines, truck, byStep, "cm"))
    }

    func testWritesTheSameSentencesFromTheCoordinatesForOtherUnits() throws {
        let expected: JList<String> = names("Load Medium carton (BOX-M, #2).",
                "Place it on top of Medium carton #1, 1.31 ft up, 2 ft from the front wall, against the right wall.",
                "It is 1.97 long x 1.31 wide x 1.31 high (ft).")
        assertEquals(jJoin("\n", expected), try UiInstructions.instructionText(second, lines, truck, byStep, "ft"))
    }

    func testDescribesAPositionOnTheFloorAgainstTheWalls() throws {
        assertEquals("on the floor, against the front wall, against the left wall",
                     try UiInstructions.positionText(first, lines, truck, byStep, "mm"))
    }

    // ------------------------------------------------------------------ structures

    func testMakesAndChecksStructures() throws {
        let s: PyDict = try Structures.newStructure("shelf")
        let json: JList<String> = names(
                "{\"name\":\"\",\"kind\":\"shelf\",\"x_cm\":0,\"y_cm\":0,\"z_cm\":0,\"length_cm\":null,\"width_cm\":null,\"height_cm\":null,",
                "\"bears_load\":true,\"max_load_kg\":null,\"is_floor\":false}")
        assertEquals(jJoin("", json), Js.stringify(s))
        assertEquals("Shelf", Structures.structureName(s))
        assertEquals("Shelf: enter its length, width and height.", Structures.structureProblems(docs(s), 1600.0, 250.0, 270.0))
        let sized: PyDict = Docs.with(s, "length_cm", 100, "width_cm", 50, "height_cm", 20, "max_load_kg", 300, "name", " Rack ")
        assertNull(Structures.structureProblems(docs(sized), 1600.0, 250.0, 270.0))
        let outside: PyDict = Docs.with(sized, "x_cm", 1550)
        assertEquals("Rack reaches outside the trailer.", Structures.structureProblems(docs(outside), 1600.0, 250.0, 270.0))
        let negative: PyDict = Docs.with(sized, "y_cm", -1)
        assertEquals("Rack: its position cannot be negative.", Structures.structureProblems(docs(negative), nil, nil, nil))
        let clear: PyDict = Docs.with(sized, "name", "", "kind", "keep_clear", "x_cm", 50)
        assertEquals("Rack and Area to keep clear reach into each other.", Structures.structureProblems(docs(sized, clear), nil, nil, nil))
        assertNull(Structures.structureProblems(docs(sized, Docs.with(sized, "x_cm", 100)), nil, nil, nil))
        let beam: PyDict = try Structures.withKind(sized, "beam")
        assertEquals(false, beam.get("bears_load"))
        assertNull(beam.get("max_load_kg"))
        assertEquals(300, try Structures.withKind(sized, "raised_floor").get("max_load_kg"))
        assertEquals(true, try Structures.withKind(sized, "raised_floor").get("is_floor"))
        assertNear(0.2, Structures.structureVolumeM3(docs(sized, sized)), 1e-12)
        assertEquals(0.0, Structures.structureVolumeM3(nil))
        assertEquals("Wheel well", Structures.STRUCTURE_LABELS.get("wheel_well"))
    }
}
