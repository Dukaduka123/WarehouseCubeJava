import Foundation
import XCTest
@testable import WarehouseCubeKit

final class PalletSceneTest: XCTestCase {
    private static func box(_ line: String, _ x: Double, _ y: Double, _ z: Double, _ l: Double, _ w: Double, _ h: Double) -> PyDict {
        return Py.dict("line_id", line, "x", x, "y", y, "z", z, "l", l, "w", w, "h", h)
    }

    private static func space() -> PyDict {
        return Py.dict("length", 120.0, "width", 100.0, "deck", Py.dict("x", 0.0, "y", 0.0, "length", 120.0, "width", 100.0, "height", 15.0))
    }

    private static let LINES: PyList = Py.listOf(Py.dict("id", "a"), Py.dict("id", "b"))

    func testAPalletIsATruckWithADeckAndItsBoxesInBuildOrder() throws {
        let boxes: PyList = Py.listOf(PalletSceneTest.box("a", 0, 0, 15, 60, 40, 30), PalletSceneTest.box("b", 60, 0, 15, 60, 40, 30), PalletSceneTest.box("gone", 0, 40, 15, 60, 40, 30),
                PalletSceneTest.box("a", 0, 0, 45, 60, 40, 30))
        let pallet: PalletScene.Pallet = try PalletScene.pallet(boxes, PalletSceneTest.space(), PalletSceneTest.LINES)
        try WhT.whole(3, pallet.placements.size(), "a box of a line that is not in the project is left out")
        let steps: PyList = PyList(pallet.placements.a.map { (p: Any?) -> Any? in (p as? PyDict)?.get("step") })
        assertEquals(Py.listOf(1, 2, 4), steps)
        try WhT.texts(["0#1", "1#1", "0#2"], WhT.each(pallet.placements, "unit_id"))
        let truck: PyDict = try pallet.truck
        try assertEquals(120.0, truck.get("length_cm"))
        try assertEquals(100.0, truck.get("width_cm"))
        try assertEquals(75.0, truck.get("height_cm"), "as high as the highest box")
        let deck: PyDict = try Docs.maps(truck, "structures").get(0)
        try assertEquals("raised_floor", deck.get("kind"))
        try assertEquals(15.0, deck.get("height_cm"))
        try assertEquals(true, deck.get("is_floor"))
    }

    func testAnEmptyPalletHasSomeHeightAboveItsDeck() throws {
        let pallet: PalletScene.Pallet = try PalletScene.pallet(Py.listOf(), PalletSceneTest.space(), PalletSceneTest.LINES)
        try WhT.yes(pallet.placements.isEmpty())
        try assertEquals(35.0, pallet.truck.get("height_cm"))
    }

    func testAPlacementThatCarriesOnlyItsPlace() throws {
        let p: PyDict = try PalletScene.blankPlacement(3, 1, 2, PalletSceneTest.box("b", 1, 2, 3, 4, 5, 6))
        try assertEquals(3, p.get("step"))
        try assertEquals("1#2", p.get("unit_id"))
        try assertEquals(4.0, p.get("l"))
        try assertEquals("none", p.get("turn"))
        try assertEquals(Py.listOf(), p.get("flags"))
        try WhT.whole(3, PalletScene.step(p))
        try WhT.null(PalletScene.step(Py.dict("step", nil)))
        try WhT.null(PalletScene.step(nil))
    }

    private static func placement(_ step: Int, _ x: Double, _ y: Double, _ z: Double, _ l: Double, _ w: Double, _ h: Double) -> PyDict {
        return Py.dict("step", step, "x", x, "y", y, "z", z, "l", l, "w", w, "h", h, "flags", Py.listOf())
    }

    private static func unit(_ label: String, _ step: Int, _ kind: String, _ source: String) -> PyDict {
        return Py.dict("label", label, "step", step, "kind", kind, "placed", true, "dims_source", source)
    }

    func testAPalletInTheTrailerIsItsDeckAndItsBoxes() throws {
        let record: PyDict = Py.dict("units", Py.listOf(PalletSceneTest.unit("PLT-001", 1, "ready", "estimate")),
                "plan", Py.dict("placements", Py.listOf(PalletSceneTest.placement(1, 200, 10, 0, 120, 100, 75))))
        let pallets: PyList = Py.listOf(Py.dict("label", "plt-001", "estimate",
                Py.dict("boxes", Py.listOf(PalletSceneTest.box("a", 0, 0, 15, 60, 40, 30), PalletSceneTest.box("a", 60, 0, 15, 60, 40, 30)))))
        let scene: PalletScene.Trailer = try PalletScene.trailer(record, pallets, 15)
        try WhT.whole(3, scene.parts.size())
        let deck: PyDict = try WhT.at(scene.parts, 0)
        try assertEquals(Py.listOf("deck"), deck.get("flags"))
        try assertEquals(15.0, deck.get("h"))
        try assertEquals(120.0, deck.get("l"))
        let second: PyDict = try WhT.at(scene.parts, 2)
        try assertEquals(260.0, second.get("x"))
        try assertEquals(10.0, second.get("y"))
        try assertEquals(15.0, second.get("z"))
        try assertEquals(1, second.get("step"), "every part belongs to the step of its pallet")
        try assertEquals(Py.listOf(), second.get("flags"))
        try WhT.whole(1, scene.outline.size())
        try WhT.text("PLT-001", scene.byStep.get(1)?.get("label") as? String)
    }

    func testAPalletTurnedAQuarterHasItsBoxesTurnedWithIt() throws {
        let turned: PyDict = PalletSceneTest.unit("PLT-001", 1, "ready", "estimate")
        turned.put("rotated", true)
        // the outline is 100 along the trailer and 120 across: the pallet's length lies across
        let record: PyDict = Py.dict("units", Py.listOf(turned), "plan", Py.dict("placements", Py.listOf(PalletSceneTest.placement(1, 0, 0, 0, 100, 120, 75))))
        let pallets: PyList = Py.listOf(Py.dict("label", "PLT-001", "estimate", Py.dict("boxes", Py.listOf(PalletSceneTest.box("a", 0, 0, 15, 60, 40, 30)))))
        let scene: PalletScene.Trailer = try PalletScene.trailer(record, pallets, 15)
        try WhT.whole(2, scene.parts.size())
        let b: PyDict = try WhT.at(scene.parts, 1)
        try assertEquals(0.0, b.get("x"))
        try assertEquals(60.0, b.get("y"), "the box at the front of the pallet stands at the far side across")
        try assertEquals(40.0, b.get("l"))
        try assertEquals(60.0, b.get("w"))
    }

    func testWithoutAUsableArrangementAPalletIsOneBlockOnItsDeck() throws {
        let measured: PyDict = PalletSceneTest.unit("PLT-001", 1, "ready", "measured")
        let outside: PyDict = PalletSceneTest.unit("PLT-002", 2, "ready", "estimate")
        let record: PyDict = Py.dict("units", Py.listOf(measured, outside),
                "plan", Py.dict("placements", Py.listOf(PalletSceneTest.placement(1, 0, 0, 0, 120, 100, 75), PalletSceneTest.placement(2, 130, 0, 0, 120, 100, 40))))
        let pallets: PyList = Py.listOf(Py.dict("label", "PLT-001", "estimate", Py.dict("boxes", Py.listOf(PalletSceneTest.box("a", 0, 0, 15, 60, 40, 30)))),
                Py.dict("label", "PLT-002", "estimate", Py.dict("boxes", Py.listOf(PalletSceneTest.box("a", 0, 0, 15, 60, 40, 60)))))
        let scene: PalletScene.Trailer = try PalletScene.trailer(record, pallets, 15)
        try WhT.whole(4, scene.parts.size())
        let block: PyDict = try WhT.at(scene.parts, 1)
        try assertEquals(15.0, block.get("z"))
        try assertEquals(60.0, block.get("h"), "a measured size says nothing about the arrangement")
        let tooHigh: PyDict = try WhT.at(scene.parts, 3)
        try assertEquals(25.0, tooHigh.get("h"), "boxes that reach out of the outline are not drawn: one block instead")
    }

    func testALowUnitHasADeckOfHalfItsHeightAndLooseFreightIsOnePiece() throws {
        let low: PyDict = PalletSceneTest.unit("PLT-001", 1, "ready", "measured")
        let loose: PyDict = PalletSceneTest.unit("LOOSE-1", 2, "loose", "estimate")
        loose.put("loose", true)
        let record: PyDict = Py.dict("units", Py.listOf(low, loose),
                "plan", Py.dict("placements", Py.listOf(PalletSceneTest.placement(1, 0, 0, 0, 120, 100, 20), PalletSceneTest.placement(2, 130, 0, 0, 80, 60, 50), PalletSceneTest.placement(3, 300, 0, 0, 10, 10, 10))))
        let scene: PalletScene.Trailer = try PalletScene.trailer(record, Py.listOf(), 15)
        try assertEquals(10.0, WhT.at(scene.parts, 0).get("h"))
        try assertEquals(10.0, WhT.at(scene.parts, 1).get("h"))
        try assertEquals(50.0, WhT.at(scene.parts, 2).get("h"))
        try assertEquals(Py.listOf(), WhT.at(scene.parts, 2).get("flags"))
        try WhT.whole(4, scene.parts.size(), "a placement without a unit is drawn as it is")
    }

    func testTheArrangementOfAProposedConsolidationComesFromTheUnitNotThePalletRecord() throws {
        let rebuilt: PyDict = PalletSceneTest.unit("PLT-001", 1, "forecast", "proposed")
        rebuilt.put("consolidation", "c1")
        let record: PyDict = Py.dict("units", Py.listOf(rebuilt), "plan", Py.dict("placements", Py.listOf(PalletSceneTest.placement(1, 0, 0, 0, 120, 100, 75))))
        let pallets: PyList = Py.listOf(Py.dict("label", "PLT-001", "estimate", Py.dict("boxes", Py.listOf(PalletSceneTest.box("a", 0, 0, 15, 60, 40, 30)))))
        try assertEquals(2, PalletScene.trailer(record, pallets, 15).parts.size(), "the pallet as it stands now is not what the plan shows")
        rebuilt.put("arrangement", Py.dict("boxes", Py.listOf(PalletSceneTest.box("a", 0, 0, 15, 60, 40, 30), PalletSceneTest.box("a", 60, 0, 15, 60, 40, 30))))
        try assertEquals(3, PalletScene.trailer(record, pallets, 15).parts.size())
    }

    func testColoursAndLegend() throws {
        let loaded: PyDict = PalletSceneTest.unit("A", 1, "loaded", "measured")
        let ready: PyDict = PalletSceneTest.unit("B", 2, "ready", "measured")
        let upper: PyDict = PalletSceneTest.unit("C", 3, "ready", "measured")
        upper.put("stack", "unverified")
        upper.put("tier", "upper")
        let forecast: PyDict = PalletSceneTest.unit("D", 4, "forecast", "forecast")
        let unplaced: PyDict = PalletSceneTest.unit("E", 5, "in_packing", "estimate")
        unplaced.put("placed", false)
        let record: PyDict = Py.dict("units", Py.listOf(loaded, ready, upper, forecast, unplaced), "plan", Py.dict("placements", Py.listOf(
                PalletSceneTest.placement(1, 0, 0, 0, 120, 100, 60), PalletSceneTest.placement(2, 130, 0, 0, 120, 100, 60), PalletSceneTest.placement(3, 130, 0, 60, 120, 100, 60),
                PalletSceneTest.placement(4, 260, 0, 0, 120, 100, 60))))
        let scene: PalletScene.Trailer = try PalletScene.trailer(record, Py.listOf(), 15)
        let paint: ViewerPaint = try PalletScene.paint(record, nil, scene)
        let names: PyList = PyList(paint.legend.a.map { (e: ViewerPaint.Entry) -> Any? in e.label })
        try WhT.text("Pallet status", paint.title)
        try assertEquals(Py.listOf(WhLabels.KIND_LABEL.get("loaded"), WhLabels.KIND_LABEL.get("ready"), WhLabels.KIND_LABEL.get("forecast"),
                "UNVERIFIED stack (upper pallet)", "Pallet (deck)"), names)
        try WhT.text(WhLabels.DECK_COLOR, paint.colorOf(WhT.at(scene.parts, 0)))
        try WhT.text(WhLabels.KIND_COLOR.get("loaded"), paint.colorOf(WhT.at(scene.parts, 1)))
        try WhT.text(WhLabels.KIND_COLOR.get("ready"), paint.colorOf(WhT.at(scene.parts, 3)))
        try WhT.text(WhLabels.UNVERIFIED, paint.colorOf(WhT.at(scene.parts, 5)))
        try WhT.text(WhLabels.KIND_COLOR.get("forecast"), paint.colorOf(WhT.at(scene.parts, 7)))
        try WhT.yes(paint.glass!(WhT.at(scene.parts, 7)))
        try WhT.no(paint.glass!(WhT.at(scene.parts, 1)))

        // while loading goes on, a pallet has the kind of this moment
        let moment = JMap<String, String>()
        moment.put("B", "loaded")
        moment.put("A", "ready")
        let now: ViewerPaint = try PalletScene.paint(record, moment, scene)
        try WhT.text(WhLabels.KIND_COLOR.get("loaded"), now.colorOf(WhT.at(scene.parts, 3)))
        try WhT.text(WhLabels.KIND_COLOR.get("ready"), now.colorOf(WhT.at(scene.parts, 1)))
        try WhT.whole(3, PalletScene.stepOf(record, "C"))
        try WhT.null(PalletScene.stepOf(record, "nothing"))
        try WhT.null(PalletScene.stepOf(record, nil))
    }

    func testLooseFreightAloneHasNoDeckInTheLegend() throws {
        let loose: PyDict = PalletSceneTest.unit("LOOSE-1", 1, "loose", "estimate")
        loose.put("loose", true)
        let record: PyDict = Py.dict("units", Py.listOf(loose), "plan", Py.dict("placements", Py.listOf(PalletSceneTest.placement(1, 0, 0, 0, 80, 60, 50))))
        let paint: ViewerPaint = try PalletScene.paint(record, nil, PalletScene.trailer(record, Py.listOf(), 15))
        let names: PyList = PyList(paint.legend.a.map { (e: ViewerPaint.Entry) -> Any? in e.label })
        try assertEquals(Py.listOf(WhLabels.KIND_LABEL.get("loose")), names)
    }
}
