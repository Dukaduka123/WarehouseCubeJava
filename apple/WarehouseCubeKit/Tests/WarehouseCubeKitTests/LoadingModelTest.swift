import Foundation
import XCTest
@testable import WarehouseCubeKit

final class LoadingModelTest: XCTestCase {
    private static func unit(_ label: String, _ step: Int, _ kind: String) -> PyDict {
        return Py.dict("label", label, "step", step, "kind", kind, "placed", true, "x", 0.0, "y", 0.0, "l", 120.0, "w", 100.0, "h", 90.0,
                "boxes", 8, "gross_kg", 200.0, "destination", "Columbus, OH", "warnings", Py.listOf(), "forecast", kind == "forecast")
    }

    private static func pallet(_ label: String, _ packing: String, _ loaded: PyDict?) -> PyDict {
        return Py.dict("label", label, "barcode", "BC-" + label, "packing_status", packing, "exception", nil, "loaded", loaded)
    }

    /** Four moves: A (loaded), the banded stack B + C, D (still in packing), E (a forecast position); F has no place. */
    private static func record() -> PyDict {
        let a: PyDict = LoadingModelTest.unit("A", 1, "loaded")
        let b: PyDict = LoadingModelTest.unit("B", 2, "ready")
        b.put("built", true)
        b.put("under", "C")
        b.put("tier", "lower")
        let c: PyDict = LoadingModelTest.unit("C", 3, "ready")
        c.put("built", true)
        c.put("tier", "upper")
        c.put("on", "B")
        c.put("h", 60.0)
        c.put("gross_kg", 100.0)
        c.put("boxes", 4)
        let d: PyDict = LoadingModelTest.unit("D", 4, "ready")
        d.put("destination", "")
        let e: PyDict = LoadingModelTest.unit("E", 5, "forecast")
        let f: PyDict = LoadingModelTest.unit("F", 6, "ready")
        f.put("placed", false)
        return Py.dict("version", 1, "units", Py.listOf(e, c, a, f, d, b), "plan", Py.dict("valid", true))
    }

    private static func pallets() -> PyList {
        return Py.listOf(LoadingModelTest.pallet("A", "packed", Py.dict("seq", 1, "z", 0.0)), LoadingModelTest.pallet("B", "packed", nil), LoadingModelTest.pallet("C", "packed", nil),
                LoadingModelTest.pallet("D", "in_packing", nil), LoadingModelTest.pallet("E", "in_packing", nil), LoadingModelTest.pallet("F", "packed", nil))
    }

    private static func seq() throws -> LoadingModel.Sequence {
        return try LoadingModel.sequence(LoadingModelTest.record(), LoadingModelTest.pallets())
    }

    func testWhatThePalletRecordsSay() throws {
        let state: LoadingModel.State = try LoadingModel.state(LoadingModelTest.pallets(), LoadingModelTest.record())
        try WhT.texts(["a"], JList<String>(state.loaded.keySet()))
        try WhT.text("B", LoadingModel.labelOf(state, " b "))
        try WhT.text("B", LoadingModel.labelOf(state, "bc-b"))
        try WhT.null(LoadingModel.labelOf(state, "nothing"))
        try WhT.yes(state.packed.contains("b") && state.packed.contains("f"))
        try WhT.no(state.packed.contains("d"))
    }

    func testAPalletShownAsItWillBeAfterAConsolidationIsNotPackedYet() throws {
        let record: PyDict = LoadingModelTest.record()
        try Docs.maps(record, "units").get(5).put("consolidation", "c1")
        try WhT.no(LoadingModel.state(LoadingModelTest.pallets(), record).packed.contains("b"))
        let hold: PyDict = LoadingModelTest.pallet("G", "packed", nil)
        hold.put("exception", Py.dict("reason", "hold"))
        try WhT.no(LoadingModel.state(Py.listOf(hold), LoadingModelTest.record()).packed.contains("g"))
    }

    func testABandedStackIsOneMove() throws {
        let seq: LoadingModel.Sequence = try LoadingModelTest.seq()
        try WhT.texts(["A", "B", "D", "E"], WhT.each(seq.steps(), "label"))
        try WhT.texts(["A", "B", "C", "D", "E"], WhT.each(seq.placed(), "label"))
        try WhT.whole(4, seq.total())
        let b: PyDict = try WhT.at(seq.steps(), 1)
        try WhT.text("C", Docs.str(seq.topOf(b), "label"))
        try WhT.null(seq.topOf(WhT.at(seq.steps(), 0)))
        try WhT.whole(2, seq.numberOf(b))
        try WhT.text("B + C", seq.stepTitle(b))
        try WhT.text("banded stack of two, one move · Columbus, OH", seq.stepLine(b))
        try WhT.text("floor · no destination", seq.stepLine(WhT.at(seq.steps(), 2)))
        try WhT.text("B + C are loaded as shown", seq.confirmText())
    }

    func testWhereTheLoadingStands() throws {
        let seq: LoadingModel.Sequence = try LoadingModelTest.seq()
        try WhT.same(WhT.at(seq.steps(), 1), seq.next())
        try WhT.whole(1, seq.done())
        try WhT.whole(3, seq.realSteps())
        try WhT.text(" of 3 moves confirmed loaded · 1 positions reserved for freight that is not ready", seq.progressTail())
        try WhT.yes(seq.nextReady())
        let states = JList<String>()
        for u in try Py.maps(seq.steps()) {
            states.add(try seq.stepState(u))
        }
        WhT.texts(["loaded", "next", "waiting", "waiting"], states)
        try assertEquals(Py.dict("A", "loaded", "B", "ready", "C", "ready", "D", "in_packing", "E", "forecast", "F", "ready"), seq.kinds())
    }

    func testWhatTheTrailerViewShows() throws {
        let seq: LoadingModel.Sequence = try LoadingModelTest.seq()
        try WhT.whole(1, seq.shown(nil))
        try WhT.number(1.0, seq.shownStep(nil))
        try WhT.whole(0, seq.shown(0))
        try WhT.number(0.0, seq.shownStep(0))
        try WhT.whole(2, seq.shown(2))
        try WhT.number(3.0, seq.shownStep(2))  // a banded stack is drawn whole: up to the step of its upper pallet
        try WhT.whole(4, seq.shown(99))
        try WhT.whole(0, seq.shown(-3))
        try WhT.text("Empty truck", seq.shownText(0))
        try WhT.text("Step 2 of 4", seq.shownText(2))
        try WhT.null(seq.viewed(nil))
        try WhT.null(seq.viewed(0))
        try WhT.same(WhT.at(seq.steps(), 3), seq.viewed(99))
        try WhT.same(seq.next(), seq.current(nil))
        try WhT.same(WhT.at(seq.steps(), 0), seq.current(1))
    }

    func testPickingAPalletLeadsToItsMove() throws {
        let seq: LoadingModel.Sequence = try LoadingModelTest.seq()
        try WhT.null(seq.pick(nil))
        try WhT.whole(1, seq.pick("A"))
        try WhT.whole(2, seq.pick("B"))
        try WhT.whole(2, seq.pick("C"), "the upper pallet of a banded stack leads to the stack's move")
        try WhT.whole(3, seq.pick("D"))
        try WhT.null(seq.pick("F"))
        try WhT.null(seq.pick("nothing"))
    }

    func testThePanelOfAMove() throws {
        let seq: LoadingModel.Sequence = try LoadingModelTest.seq()
        let a: PyDict = try WhT.at(seq.steps(), 0)
        let b: PyDict = try WhT.at(seq.steps(), 1)
        let d: PyDict = try WhT.at(seq.steps(), 2)
        try WhT.text("Loaded · step 1 of 4", seq.panelHead(a))
        try WhT.text("Load now · step 2 of 4", seq.panelHead(b))
        try WhT.text("Selected · step 3 of 4", seq.panelHead(d))
        try WhT.text("Straight in: " + Units.formatDims(120.0, 100.0, 150.0, "cm") + " (length along the trailer × width × height of the stack)",
                seq.dimsLine(b, "cm"))
        try WhT.text("Straight in: " + Units.formatDims(120.0, 100.0, 90.0, "cm") + " (length along the trailer × width × height)", seq.dimsLine(a, "cm"))
        try WhT.text("Gross weight: " + Units.formatWeight(300.0, "kg") + " · 12 boxes · Columbus, OH", seq.grossLine(b, "kg"))
        try WhT.text("Gross weight: " + Units.formatWeight(200.0, "kg") + " · 8 boxes", seq.grossLine(d, "kg"))
        try WhT.text(WhLabels.KIND_LABEL.get("loaded"), seq.kindLine(a))
        try WhT.text(WhLabels.KIND_LABEL.get("in_packing"), seq.kindLine(d))
        d.put("rotated", true)
        try WhT.yes(seq.dimsLine(d, "cm").hasPrefix("Turn it a quarter: "))
        d.put("consolidation", "c1")
        try WhT.text("After consolidation: this pallet is not built yet", seq.kindLine(d))
        d.put("loose", true)
        d.put("contents", Py.listOf(Py.dict("sku", "S-1", "name", "Drum")))
        try WhT.text("Loose freight, not on a pallet: S-1 Drum", seq.kindLine(d))
    }

    func testAStackWithAnUnknownWeightHasNone() throws {
        let record: PyDict = LoadingModelTest.record()
        try Docs.maps(record, "units").get(1).put("gross_kg", nil)
        let seq: LoadingModel.Sequence = try LoadingModel.sequence(record, LoadingModelTest.pallets())
        try WhT.text("Gross weight: not known · 12 boxes · Columbus, OH", seq.grossLine(WhT.at(seq.steps(), 1), "kg"))
    }

    func testAnotherPlaceOnlyForWhatCanBeLoaded() throws {
        let seq: LoadingModel.Sequence = try LoadingModelTest.seq()
        try WhT.no(seq.mayGoElsewhere(nil))
        try WhT.no(seq.mayGoElsewhere(WhT.at(seq.steps(), 0)), "loaded already")
        try WhT.yes(seq.mayGoElsewhere(WhT.at(seq.steps(), 1)))
        try WhT.no(seq.mayGoElsewhere(WhT.at(seq.steps(), 2)), "still in packing")
        try WhT.no(seq.mayGoElsewhere(WhT.at(seq.steps(), 3)), "a forecast position")
        try WhT.texts(["A"], seq.floorLoaded())
        try assertEquals(Py.dict("type", "confirm_load", "label", "B", "actual", Py.dict("x_cm", 762.0, "y_cm", 0.0, "rotated", false, "on", "")),
                LoadingModel.actualAction("B", 762.0, 0.0, false, ""))
    }

    func testScanning() throws {
        let seq: LoadingModel.Sequence = try LoadingModelTest.seq()
        try WhT.record(LoadingModel.Scan(LoadingModel.ScanKind.UNKNOWN, "zzz"), LoadingModel.scan(seq, "zzz"))
        try WhT.record(LoadingModel.Scan(LoadingModel.ScanKind.CONFIRM, "B"), LoadingModel.scan(seq, " b"))
        try WhT.record(LoadingModel.Scan(LoadingModel.ScanKind.OUT_OF_ORDER, "D"), LoadingModel.scan(seq, "bc-d"))
        try WhT.record(LoadingModel.Scan(LoadingModel.ScanKind.OUT_OF_ORDER, "A"), LoadingModel.scan(seq, "A"))
        // a pallet that is no move of its own is asked of the backend, which says why
        try WhT.record(LoadingModel.Scan(LoadingModel.ScanKind.CONFIRM, "F"), LoadingModel.scan(seq, "F"))
    }

    func testTheLastLoadedPallet() throws {
        try WhT.null(LoadingModel.lastLoaded(Py.listOf(LoadingModelTest.pallet("A", "packed", nil))))
        let pallets: PyList = Py.listOf(LoadingModelTest.pallet("A", "packed", Py.dict("seq", 1)), LoadingModelTest.pallet("B", "packed", Py.dict("seq", 3)),
                LoadingModelTest.pallet("C", "packed", Py.dict("seq", 2)), LoadingModelTest.pallet("D", "packed", nil))
        try WhT.text("B", Docs.str(LoadingModel.lastLoaded(pallets), "label"))
    }

    func testEverythingLoaded() throws {
        let record: PyDict = Py.dict("units", Py.listOf(LoadingModelTest.unit("A", 1, "loaded")), "plan", Py.dict("valid", true))
        let seq: LoadingModel.Sequence = try LoadingModel.sequence(record, Py.listOf(LoadingModelTest.pallet("A", "packed", Py.dict("seq", 1, "z", 0.0))))
        try WhT.null(seq.next())
        try WhT.null(seq.current(nil))
        try WhT.no(seq.nextReady())
        try WhT.text(" of 1 moves confirmed loaded", seq.progressTail())
        let none: LoadingModel.Sequence = try LoadingModel.sequence(Py.dict("units", Py.listOf()), Py.listOf())
        try WhT.whole(0, none.shown(nil))
        try WhT.null(none.viewed(1))
    }

    func testSmallWords() throws {
        try WhT.tone(Tone.DANGER, LoadingModel.warningTone("UNVERIFIED stack: weights are not known"))
        try WhT.tone(Tone.WARNING, LoadingModel.warningTone("Overhangs"))
        try WhT.text("a b c", LoadingModel.reviewText(Py.dict("reasons", Py.listOf("a", "b", "c", "d"))))
    }
}
