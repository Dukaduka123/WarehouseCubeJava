import Foundation
import XCTest
@testable import WarehouseCubeKit

/** The words of the Load Planner about airbags, and the airbags as the trailer view draws them. */
final class PlannerAirbagsTest: XCTestCase {
    private static func bag(_ id: String, _ across: String, _ a: Any?, _ b: Any?) -> PyDict {
        return Py.dict("id", id, "void", "V1", "of", 1, "x", 0.0, "y", 101.6, "z", 0.0, "length", 121.92, "width", 25.4, "height", 152.4, "gap_cm", 25.4,
                "across", across, "between", Py.listOf(a, b), "volume_m3", 0.4719)
    }

    /** A document with these bags and one void for each number given: how many bags stand side by side in it. */
    private static func airbags(_ bags: PyList, _ sideBySide: Int...) -> PyDict {
        let voids: PyList = PyList()
        for n in sideBySide {
            voids.add(Py.dict("id", "V" + jStr(voids.size() + 1), "side_by_side", n, "bags", n))
        }
        return Py.dict("bags", bags, "count", bags.size(), "volume_m3", 0.4719 * Double(bags.size()), "voids", voids,
                "options", Py.dict("min_gap_cm", 10.16, "max_gap_cm", 45.72))
    }

    func testThereIsSomethingToSayWhenThereAreBags() throws {
        try WhT.no(PlannerModel.hasAirbags(nil))
        try WhT.no(PlannerModel.hasAirbags(PlannerAirbagsTest.airbags(Py.listOf())))
        try WhT.yes(PlannerModel.hasAirbags(PlannerAirbagsTest.airbags(Py.listOf(PlannerAirbagsTest.bag("A1", "width", "PLT-001", "PLT-002")), 1)))
    }

    func testTheTileSaysHowManyAndHowMuchSpace() throws {
        let doc: PyDict = PlannerAirbagsTest.airbags(Py.listOf(PlannerAirbagsTest.bag("A1", "width", "PLT-001", "PLT-002"), PlannerAirbagsTest.bag("A2", "width", "PLT-002", "right wall")), 1, 1)
        let imperial: PlannerModel.Figure = try PlannerModel.airbagFigure(doc, "in")
        try WhT.text("Airbags", imperial.label)
        try WhT.text("2 · 33.3 ft³", imperial.value)
        try WhT.text("space the airbags take up in total · 2 gaps of 4 in or more, up to 18 in per airbag", imperial.note)
        try WhT.text("plan-airbags", imperial.tid)
        try WhT.null(imperial.tone)
        let metric: PlannerModel.Figure = try PlannerModel.airbagFigure(doc, "cm")
        try WhT.text("2 · 0.94 m³", metric.value)
        try WhT.text("space the airbags take up in total · 2 gaps of 10.2 cm or more, up to 45.7 cm per airbag", metric.note)
    }

    /** Two pallets beside each other in a trailer, with this much room between them and the right wall (cm). */
    private static func record(_ room: Double) -> PyDict {
        func unit(_ label: String, _ y: Double) -> PyDict {
            return Py.dict("label", label, "placed", true, "x", 0.0, "y", y, "z", 0.0, "l", 101.6, "w", 121.92, "h", 120.0)
        }
        return Py.dict("id", "lp-1", "units", Py.listOf(unit("A", 0.0), unit("B", 121.92)),
                "plan", Py.dict("truck", Py.dict("length_cm", 600.0, "width_cm", 243.84 + room, "height_cm", 250.0)))
    }

    func testAPlanWithoutAirbagsSaysSo() throws {
        let narrow: PyDict = PlannerAirbagsTest.record(7.62)
        let none: PyDict = try Airbags.of(narrow, nil, Docs.of("min_gap_cm", 10.16, "max_gap_cm", 45.72))
        try WhT.no(PlannerModel.hasAirbags(none))
        let widest: Double? = try PlannerLogic.airbagWidest(narrow, 10.16)
        XCTAssertEqual(7.62, try XCTUnwrap(widest), accuracy: 0.01)
        let text = try XCTUnwrap(try PlannerLogic.airbagsNone(narrow, narrow, none, widest, "in"))
        try WhT.text("No airbags in this plan", text.title)
        try WhT.text("No gap inside the load has room for an airbag from 4 in on.", text.words.get(0))
        try WhT.text("The widest gap is 3 in. To fill it, lower “Airbag from gap” in the settings.", text.words.get(1))
        XCTAssertNil(try PlannerLogic.airbagWidest(PlannerAirbagsTest.record(0), 10.16), "a full floor")
        XCTAssertNil(try PlannerLogic.airbagsNone(narrow, nil, nil, nil, "in"), "not worked out yet")

        let wide: PyDict = PlannerAirbagsTest.record(30)
        let some: PyDict = try Airbags.of(wide, nil, Docs.of("min_gap_cm", 10.16, "max_gap_cm", 45.72))
        try WhT.yes(PlannerModel.hasAirbags(some))
        XCTAssertNil(try PlannerLogic.airbagsNone(wide, wide, some, nil, "in"))
    }

    func testSmallVolumesKeepTheirDecimals() throws {
        try WhT.text("16.7 ft³", PlannerModel.airbagVolume(0.4719, "in"))
        try WhT.text("3.53 ft³", PlannerModel.airbagVolume(0.1, "in"))
        try WhT.text("0.47 m³", PlannerModel.airbagVolume(0.4719, "m"))
        try WhT.text("1,766 ft³", PlannerModel.airbagVolume(50.0, "ft"))
        try WhT.text("–", PlannerModel.airbagVolume(nil, "in"))
    }

    func testGapsThatTakeMoreThanThreeBagsSideBySide() throws {
        try WhT.null(PlannerModel.airbagLarge(PlannerAirbagsTest.airbags(Py.listOf())))
        try WhT.null(PlannerModel.airbagLarge(PlannerAirbagsTest.airbags(Py.listOf(), 1, 3, 2)))
        try WhT.text("1 large gap needs more than three airbags: consider blocking or bracing as well.", PlannerModel.airbagLarge(PlannerAirbagsTest.airbags(Py.listOf(), 1, 4, 3)))
        try WhT.text("2 large gaps need more than three airbags each: consider blocking or bracing as well.",
                PlannerModel.airbagLarge(PlannerAirbagsTest.airbags(Py.listOf(), 5, 1, 4)))
        try WhT.text("A gap in the plan at least this wide gets airbags; each airbag fills up to the second value.", PlannerModel.AIRBAG_HELP)
    }

    func testOneBagInWords() throws {
        let between: PyDict = PlannerAirbagsTest.bag("A1", "width", "PLT-001", "PLT-002")
        try WhT.text("Between PLT-001 and PLT-002", PlannerModel.airbagWhere(between))
        try WhT.text("Gap 10 in across the width · 48 × 10 × 60 in · 16.7 ft³", PlannerModel.airbagLine(between, "in"))
        let shared: PyDict = try Docs.with(between, "of", 3, "gap_cm", 76.2)
        try WhT.text("Gap 30 in across the width, 3 airbags side by side · 48 × 10 × 60 in · 16.7 ft³", PlannerModel.airbagLine(shared, "in"))
        try WhT.text("Between the left wall and PLT-001", PlannerModel.airbagWhere(PlannerAirbagsTest.bag("A2", "width", "left wall", "PLT-001")))
        try WhT.text("Between PLT-009 and the right wall", PlannerModel.airbagWhere(PlannerAirbagsTest.bag("A3", "width", "PLT-009", "right wall")))
        let rows: PyDict = PlannerAirbagsTest.bag("A4", "length", "front wall", "PLT-001 + PLT-002")
        try WhT.text("Between the front wall and PLT-001 + PLT-002", PlannerModel.airbagWhere(rows))
        try WhT.yes(PlannerModel.airbagLine(rows, "cm").hasPrefix("Gap 25.4 cm along the length · "), PlannerModel.airbagLine(rows, "cm"))
    }

    func testTheRangeOfTheTwoFields() throws {
        try WhT.yes(PlannerModel.airbagRange(10.0, 45.0))
        try WhT.yes(PlannerModel.airbagRange(20.0, 20.0))
        try WhT.no(PlannerModel.airbagRange(30.0, 20.0))
        try WhT.no(PlannerModel.airbagRange(0.0, 20.0))
        try WhT.no(PlannerModel.airbagRange(nil, 20.0))
        try WhT.no(PlannerModel.airbagRange(10.0, nil))
        // until the user types others: round figures in the unit of the project
        try WhT.number(10.16, PlannerModel.airbagMinGap("in"), 1e-9)
        try WhT.number(45.72, PlannerModel.airbagMaxGap("ft"), 1e-9)
        try WhT.number(10.0, PlannerModel.airbagMinGap("cm"))
        try WhT.number(45.0, PlannerModel.airbagMaxGap("mm"))
    }

    func testTheNoteClaimsNoSafety() throws {
        try WhT.text("Airbag positions are a planning suggestion from the plan's geometry. Follow your approved securement procedure.",
                PlannerModel.AIRBAG_NOTE)
    }

    func testEveryAirbagHasItsNumberOnTop() throws {
        let marks: JList<SceneData.SceneTag> = try PalletScene.airbagMarks(Py.listOf(PlannerAirbagsTest.bag("A1", "width", "PLT-001", "PLT-002"), PlannerAirbagsTest.bag("A2", "width", "PLT-002", "right wall")))
        try assertEquals(Py.listOf("A1", "A2"), PyList(marks.a.map { (m: SceneData.SceneTag) -> Any? in m.text }))
        try WhT.number(60.96, marks.get(0).x, 1e-9)
        try WhT.number(114.3, marks.get(0).y, 1e-9)
        try WhT.number(152.4, marks.get(0).z, 1e-9)
        WhT.whole(2, JSet<String>(marks.a.map { (m: SceneData.SceneTag) -> String in m.key }).size())
    }

    func testAirbagsAreBoxesOfTheirOwnInAColourNoPalletHas() throws {
        let parts: PyList = try PalletScene.airbagParts(Py.listOf(PlannerAirbagsTest.bag("A1", "width", "PLT-001", "PLT-002"), PlannerAirbagsTest.bag("A2", "width", "PLT-002", "right wall")))
        try WhT.whole(2, parts.size())
        let first: PyDict = try WhT.at(parts, 0)
        try assertEquals(0, first.get("step"), "no step of the loading sequence")
        try assertEquals(-1, first.get("line"), "no freight line")
        try assertEquals(Py.listOf(0.0, 101.6, 0.0, 121.92, 25.4, 152.4),
                Py.listOf(first.get("x"), first.get("y"), first.get("z"), first.get("l"), first.get("w"), first.get("h")))
        try WhT.yes(PalletScene.isAirbag(first))
        try WhT.no(PalletScene.isAirbag(PalletScene.blankPlacement(1, 0, 1, first)))
        try WhT.no(WhLabels.KIND_COLOR.values().contains(WhLabels.AIRBAG_COLOR))
        try WhT.no([WhLabels.DECK_COLOR, WhLabels.UNVERIFIED].contains(WhLabels.AIRBAG_COLOR))

        let unit: PyDict = Py.dict("label", "PLT-001", "kind", "ready", "placed", true, "step", 1)
        let placement: PyDict = try PalletScene.blankPlacement(1, 0, 1, Py.dict("x", 0.0, "y", 0.0, "z", 0.0, "l", 121.92, "w", 101.6, "h", 152.4))
        let record: PyDict = Py.dict("units", Py.listOf(unit), "plan", Py.dict("placements", Py.listOf(placement)))
        let scene: PalletScene.Trailer = try PalletScene.trailer(record, Py.listOf(), 15)

        let with: ViewerPaint = try PalletScene.paint(record, nil, scene, true)
        let last: ViewerPaint.Entry = try with.legend.get(with.legend.size() - 1)
        try WhT.text("Airbag", last.label)
        try WhT.text(WhLabels.AIRBAG_COLOR, last.color)
        try WhT.no(last.glass, "at full strength")
        try WhT.text(WhLabels.AIRBAG_COLOR, with.colorOf(first))
        try WhT.no(with.glass!(first), "drawn solid")
        try WhT.text(WhLabels.KIND_COLOR.get("ready"), with.colorOf(WhT.at(scene.parts, scene.parts.size() - 1)))

        let without: ViewerPaint = try PalletScene.paint(record, nil, scene)
        try WhT.yes(!without.legend.a.contains { (e: ViewerPaint.Entry) -> Bool in e.label == "Airbag" }, "no airbags, no legend entry")
        try assertEquals(with.legend.size() - 1, without.legend.size())
    }
}
