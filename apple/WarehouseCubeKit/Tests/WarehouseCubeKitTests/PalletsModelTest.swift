import Foundation
import XCTest
@testable import WarehouseCubeKit

final class PalletsModelTest: XCTestCase {
    private static func view(_ label: String, _ state: String, _ packing: String, _ loading: String, _ exception: Any?, _ sku: String,
                             _ order: String) -> PyDict {
        return Py.dict("label", label, "barcode", "BC" + label, "state", state, "packing_status", packing, "loading_status", loading,
                "exception", exception, "destination", "Columbus, OH", "boxes", 8, "height_cm", 76.2, "mixed", false, "skus", 1,
                "contents", Py.listOf(Py.dict("sku", sku, "order_number", order)))
    }

    private static let VIEWS: PyList = Py.listOf(
            view("PLT-001", "active", "packed", "ready", nil, "A-100", "SO-1"),
            view("PLT-002", "active", "in_packing", "not_ready", nil, "B-200", "SO-1"),
            view("PLT-003", "active", "packed", "loaded", nil, "B-200", "SO-2"),
            view("PLT-004", "active", "packed", "exception", Py.dict("reason", "hold"), "C-300", "SO-2"),
            view("PLT-005", "empty", "packed", "not_ready", nil, "C-300", "SO-2"))

    private static func labels(_ views: PyList) throws -> JList<String> {
        return try WhT.each(views, "label")
    }

    func testTheFilters() throws {
        try WhT.texts(["all", "in_packing", "packed", "loaded", "exception", "empty"], JList<String>(PalletsModel.FILTERS.keySet()))
        try WhT.texts(["PLT-001", "PLT-002", "PLT-003", "PLT-004", "PLT-005"], PalletsModelTest.labels(PalletsModel.shown(PalletsModelTest.VIEWS, "all", "")))
        try WhT.texts(["PLT-002"], PalletsModelTest.labels(PalletsModel.shown(PalletsModelTest.VIEWS, "in_packing", "")))
        try WhT.texts(["PLT-001", "PLT-003", "PLT-004"], PalletsModelTest.labels(PalletsModel.shown(PalletsModelTest.VIEWS, "packed", "")), "an emptied pallet is not packed freight")
        try WhT.texts(["PLT-003"], PalletsModelTest.labels(PalletsModel.shown(PalletsModelTest.VIEWS, "loaded", "")))
        try WhT.texts(["PLT-004"], PalletsModelTest.labels(PalletsModel.shown(PalletsModelTest.VIEWS, "exception", "")))
        try WhT.texts(["PLT-005"], PalletsModelTest.labels(PalletsModel.shown(PalletsModelTest.VIEWS, "empty", "")))
    }

    func testTheSearchLooksAtLabelsBarcodesDestinationsSkusAndOrders() throws {
        try WhT.text("b-200", PalletsModel.needle("  B-200 "))
        try WhT.texts(["PLT-002", "PLT-003"], PalletsModelTest.labels(PalletsModel.shown(PalletsModelTest.VIEWS, "all", "b-200")))
        try WhT.texts(["PLT-003", "PLT-004", "PLT-005"], PalletsModelTest.labels(PalletsModel.shown(PalletsModelTest.VIEWS, "all", "so-2")))
        try WhT.texts(["PLT-004"], PalletsModelTest.labels(PalletsModel.shown(PalletsModelTest.VIEWS, "all", "bcplt-004")))
        try assertEquals(5, PalletsModel.shown(PalletsModelTest.VIEWS, "all", "columbus").size())
        try WhT.yes(PalletsModel.shown(PalletsModelTest.VIEWS, "all", "nothing").isEmpty())
        try WhT.texts(["PLT-003"], PalletsModelTest.labels(PalletsModel.shown(PalletsModelTest.VIEWS, "loaded", "plt")))
    }

    func testAScanNamesOnePalletExactly() throws {
        try WhT.same(WhT.at(PalletsModelTest.VIEWS, 1), PalletsModel.scanHit(PalletsModelTest.VIEWS, "plt-002"))
        try WhT.same(WhT.at(PalletsModelTest.VIEWS, 2), PalletsModel.scanHit(PalletsModelTest.VIEWS, "bcplt-003"))
        try WhT.null(PalletsModel.scanHit(PalletsModelTest.VIEWS, "plt-00"))
    }

    func testTheWordsOfTheList() throws {
        try WhT.text("All pallets (6)", PalletsModel.allLabel(6))
        try WhT.text("8 boxes · A-100 · " + Units.formatLength(76.2, "in") + " high · Columbus, OH", PalletsModel.rowSummary(WhT.at(PalletsModelTest.VIEWS, 0), "in"))
        let mixed: PyDict = Py.dict("boxes", 1, "mixed", true, "skus", 2, "contents", Py.listOf(), "height_cm", nil, "destination", "")
        try WhT.text("1 box · 2 SKUs · height not known", PalletsModel.rowSummary(mixed, "in"))
        let bare: PyDict = Py.dict("boxes", 0, "mixed", false, "contents", Py.listOf(), "height_cm", 0)
        try WhT.text("0 boxes · no SKU · height not known", PalletsModel.rowSummary(bare, "in"))
        let wh: PyDict = Py.dict("totals", Py.dict("pallets", 6, "on_pallets", 66, "boxes", 86))
        try WhT.text("6 pallets · 66 boxes on them", PalletsModel.countText(wh))
        try WhT.number(20, PalletsModel.freeBoxes(wh))
        try WhT.texts(["PLT-001", "PLT-003"], PalletsModel.chosen(PalletsModelTest.VIEWS, JSet<String>.of("PLT-003", "PLT-001", "GONE")))
    }

    func testTheSeedOfASimulation() throws {
        try assertEquals(1, PalletsModel.seed(""))
        try assertEquals(1, PalletsModel.seed("0"))
        try assertEquals(1, PalletsModel.seed("seven"))
        try assertEquals(7, PalletsModel.seed(" 7 "))
    }

    func testWherBoxesCanBeMovedTo() throws {
        let views: PyList = Py.listOf(Py.dict("label", "A"), Py.dict("label", "B", "loaded", Py.dict("seq", 1)),
                Py.dict("label", "C", "state", "empty"), Py.dict("label", "D"))
        try WhT.texts(["D"], PalletsModel.others(views, "A"))
        try WhT.texts(["A"], PalletsModel.others(views, "D"))
    }

    func testTheLinesWithBoxesOnNoPallet() throws {
        let lines: PyList = Py.listOf(Py.dict("id", "l1", "sku", "A-100", "order_number", "SO-1", "quantity", 24),
                Py.dict("id", "l2", "sku", "", "name", "Carton C", "order_number", "", "quantity", 20),
                Py.dict("id", "l3", "sku", "D-400", "order_number", "SO-2", "quantity", 10))
        let pallets: PyList = Py.listOf(Py.dict("contents", Py.listOf(Py.dict("line_id", "l1", "count", 8), Py.dict("line_id", "l3", "count", 4))),
                Py.dict("contents", Py.listOf(Py.dict("line_id", "l1", "count", 16))))
        let free: JList<PalletsModel.Free> = try PalletsModel.freeLines(lines, pallets)
        try WhT.whole(2, free.size())
        try WhT.text("Carton C (20 not on a pallet)", PalletsModel.freeLabel(free.get(0)))
        try WhT.text("D-400 · SO-2 (6 not on a pallet)", PalletsModel.freeLabel(free.get(1)))
    }

    func testTheActionsOnBoxes() throws {
        try assertEquals(Py.dict("type", "pallet_assign", "label", "P", "line_id", "l1", "count", 20), PalletsModel.assignAction("P", "l1", 20))
        try assertEquals(Py.dict("type", "pallet_transfer", "from", "P", "to", "Q", "line_id", "l1", "count", 4), PalletsModel.moveAction("P", "Q", "l1", 4))
        try assertEquals(Py.dict("type", "pallet_unassign", "label", "P", "line_id", "l1", "count", 4), PalletsModel.moveAction("P", "", "l1", 4))
    }

    func testTheArrangementShown() throws {
        let confirmed: PyDict = Py.dict("boxes", Py.listOf(Py.dict("x", 0)), "space", Py.dict("deck", Py.dict("height", 15)))
        let estimate: PyDict = Py.dict("boxes", Py.listOf(Py.dict("x", 0)), "space", Py.dict("deck", Py.dict("height", 15)))
        try WhT.same(confirmed, PalletsModel.currentArrangement(Py.dict("arrangement", confirmed, "estimate", estimate)))
        try WhT.same(estimate, PalletsModel.currentArrangement(Py.dict("arrangement", nil, "estimate", estimate)))
        try WhT.null(PalletsModel.currentArrangement(Py.dict("arrangement", nil, "estimate", Py.dict("boxes", Py.listOf()))))
        try WhT.null(PalletsModel.currentArrangement(Py.dict()))
        try WhT.yes(PalletsModel.drawable(confirmed))
        try WhT.no(PalletsModel.drawable(nil))
        try WhT.no(PalletsModel.drawable(Py.dict("boxes", Py.listOf(), "space", Py.dict("deck", Py.dict()))))
        try WhT.no(PalletsModel.drawable(Py.dict("boxes", Py.listOf(Py.dict()), "space", Py.dict())))
        try WhT.text("Proposed arrangement (not applied)", PalletsModel.arrangementKind(true, Py.dict("arrangement", confirmed)))
        try WhT.text("Confirmed arrangement", PalletsModel.arrangementKind(false, Py.dict("arrangement", confirmed)))
        try WhT.text("Estimated arrangement — nobody recorded how this pallet is built", PalletsModel.arrangementKind(false, Py.dict()))
        try WhT.null(PalletsModel.noArrangementWords(Py.dict("boxes", 0)))
        try WhT.text("By estimate these boxes do not fit on one pallet of this type (about 2 needed). Check the box sizes and the maximum pallet height.",
                PalletsModel.noArrangementWords(Py.dict("boxes", 40, "fits", false, "pallets_needed", 2)))
        try WhT.text("The size of some boxes is not known, so the pallet cannot be drawn.", PalletsModel.noArrangementWords(Py.dict("boxes", 4, "fits", nil)))
    }

    func testTheFacts() throws {
        try WhT.text("18 (2 SKUs)", PalletsModel.boxesFact(Py.dict("boxes", 18, "skus", 2)))
        try WhT.text("8 (1 SKU)", PalletsModel.boxesFact(Py.dict("boxes", 8, "skus", 1)))
        try WhT.text(Units.formatWeight(100.0, "kg"), PalletsModel.boxWeightFact(Py.dict("known_weight_kg", 100.0, "unknown_weight_boxes", 0), "kg"))
        try WhT.text(Units.formatWeight(100.0, "kg") + " + 3 boxes of unknown weight",
                PalletsModel.boxWeightFact(Py.dict("known_weight_kg", 100.0, "unknown_weight_boxes", 3), "kg"))
        try WhT.text("Columbus, OH", PalletsModel.destinationFact(Py.dict("destination", "Columbus, OH")))
        try WhT.text("Mixed: Akron, Columbus", PalletsModel.destinationFact(Py.dict("destination", "", "destinations", Py.listOf("Akron", "Columbus"))))
        try WhT.text("–", PalletsModel.destinationFact(Py.dict("destination", "", "destinations", Py.listOf())))
        try WhT.text("SO-1, SO-2", PalletsModel.ordersFact(Py.dict("orders", Py.listOf("SO-1", "SO-2"))))
        try WhT.text("–", PalletsModel.ordersFact(Py.dict("orders", Py.listOf())))
        try WhT.text("Imported with the manifest", PalletsModel.sourceFact(Py.dict("source", "imported")))
        try WhT.text("Entered by hand", PalletsModel.sourceFact(Py.dict("source", "manual")))
        try WhT.text("something else", PalletsModel.sourceFact(Py.dict("source", "something else")))
        try WhT.text(Units.formatLength(100.0, "cm") + " from the front wall, " + Units.formatLength(0.0, "cm") + " from the left wall, on the floor",
                PalletsModel.loadedFact(Py.dict("x", 100.0, "y", 0.0, "on", "", "as_planned", true), "cm"))
        try WhT.yes(PalletsModel.loadedFact(Py.dict("x", 100.0, "y", 0.0, "on", "PLT-001", "as_planned", false), "cm")
                .hasSuffix(", on top of PLT-001 (not as planned)"))
    }

    func testWhatAPalletCarries() throws {
        try WhT.text("Nothing", PalletsModel.capacityText(Py.dict("status", "no", "kg", 0.0), "kg"))
        try WhT.text("Not known", PalletsModel.capacityText(Py.dict("status", "unverified", "kg", nil), "kg"))
        try WhT.text(Units.formatWeight(400.0, "kg"), PalletsModel.capacityText(Py.dict("status", "verified", "kg", 400.0), "kg"))
        try WhT.text("verified", PalletsModel.capacityPill(Py.dict("status", "verified")))
        try WhT.text("not stackable", PalletsModel.capacityPill(Py.dict("status", "no")))
        try WhT.text("UNVERIFIED", PalletsModel.capacityPill(Py.dict("status", "unverified")))
        try WhT.tone(Tone.SUCCESS, PalletsModel.capacityTone(Py.dict("status", "verified")))
        try WhT.tone(Tone.NEUTRAL, PalletsModel.capacityTone(Py.dict("status", "no")))
        try WhT.tone(Tone.WARNING, PalletsModel.capacityTone(Py.dict("status", "unverified")))
        let wh: PyDict = Py.dict("views", Py.listOf(Py.dict("label", "A"), Py.dict("label", "B", "stacked_on", "A")))
        try WhT.text("B", PalletsModel.carries(wh, "A"))
        try WhT.null(PalletsModel.carries(wh, "B"))
    }

    func testMeasuringIsOpenForAPackedPalletWithAnEstimatedSize() throws {
        try WhT.yes(PalletsModel.measureOpen(Py.dict("dims_source", "estimate", "packing_status", "packed")))
        try WhT.no(PalletsModel.measureOpen(Py.dict("dims_source", "estimate", "packing_status", "in_packing")))
        try WhT.no(PalletsModel.measureOpen(Py.dict("dims_source", "measured", "packing_status", "packed")))
    }

    func testAProposalComparedWithThePalletAsItIs() throws {
        try WhT.yes(PalletsModel.compare(Py.dict(), "cm", "kg").isEmpty())
        let proposal: PyDict = Py.dict("before", Py.dict("height_cm", 127.0, "actual_known", false, "envelope_utilization", 0.72, "gross_kg", nil),
                "metrics", Py.dict("height_cm", 117.0, "envelope_utilization", 0.79, "layers", 3, "top_coverage", 0.7, "gross_kg", 250.0),
                "steps", Py.listOf(Py.dict(), Py.dict()))
        let rows: JList<PalletsModel.Compare> = try PalletsModel.compare(proposal, "cm", "kg")
        try WhT.record(PalletsModel.Compare("Loaded height", Units.formatLength(127.0, "cm") + " (estimate)",
                Units.formatLength(117.0, "cm") + " (" + Units.formatLength(10.0, "cm") + " lower)"), rows.get(0))
        try WhT.record(PalletsModel.Compare("Space used inside the outline", Format.percent(0.72), Format.percent(0.79)), rows.get(1))
        try WhT.record(PalletsModel.Compare("Layers", "–", "3"), rows.get(2))
        try WhT.record(PalletsModel.Compare("Top surface covered", "–", Format.percent(0.7)), rows.get(3))
        try WhT.record(PalletsModel.Compare("Gross weight", "not known", Units.formatWeight(250.0, "kg")), rows.get(4))
        let unmeasured: PyDict = Py.dict("before", Py.dict("height_cm", nil), "metrics", Py.dict("height_cm", 117.0))
        try WhT.text("not measured", PalletsModel.compare(unmeasured, "cm", "kg").get(0).now)
        try WhT.text(Units.formatLength(117.0, "cm"), PalletsModel.compare(unmeasured, "cm", "kg").get(0).proposed)
        try WhT.text("Show the 2 build steps", PalletsModel.stepsToggleText(false, proposal))
        try WhT.text("Hide the 2 build steps", PalletsModel.stepsToggleText(true, proposal))
    }

    func testConfirmingAProposal() throws {
        try WhT.no(PalletsModel.confirmDisabled(Py.dict(), Py.dict("validation", Py.dict("ok", true))))
        try WhT.no(PalletsModel.confirmDisabled(Py.dict(), Py.dict()))
        try WhT.yes(PalletsModel.confirmDisabled(Py.dict("stale_proposal", true), Py.dict("validation", Py.dict("ok", true))))
        try WhT.yes(PalletsModel.confirmDisabled(Py.dict(), Py.dict("validation", Py.dict("ok", false))))
    }

    func testABuildStepInWords() throws {
        let onDeck: PyDict = Py.dict("sku", "A-100", "name", "Carton A", "layer", 1, "from_front_cm", 0.0, "from_left_cm", 30.0, "on_deck", true,
                "turned", false)
        try WhT.text("A-100", PalletsModel.stepName(onDeck))
        try WhT.text("Carton A", PalletsModel.stepName(Py.dict("sku", "", "name", "Carton A")))
        try WhT.text(", layer 1: " + Units.formatLength(0.0, "cm") + " from the front edge, " + Units.formatLength(30.0, "cm")
                + " from the left edge, on the pallet deck", PalletsModel.stepWords(onDeck, "cm"))
        let above: PyDict = Py.dict("layer", 2, "from_front_cm", 0.0, "from_left_cm", 0.0, "on_deck", false, "up_cm", 30.0, "turned", true,
                "upright", true, "l", 40.0, "w", 60.0, "h", 30.0)
        try WhT.yes(PalletsModel.stepWords(above, "cm").hasSuffix(", " + Units.formatLength(30.0, "cm") + " above the deck — placed "
                + Units.formatDims(40.0, 60.0, 30.0, "cm") + " (turned, still upright)"))
        above.put("upright", false)
        try WhT.yes(PalletsModel.stepWords(above, "cm").hasSuffix(" (laid on another side)"))
    }

    func testTheContents() throws {
        try WhT.text("SO-1 / 2", PalletsModel.orderCell(Py.dict("order_number", "SO-1", "order_line", "2")))
        try WhT.text("–", PalletsModel.orderCell(Py.dict("order_number", "", "order_line", "")))
        try WhT.text("SO-1", PalletsModel.orderCell(Py.dict("order_number", "SO-1")))
        try WhT.text(Units.formatDims(60.0, 40.0, 30.0, "cm"), PalletsModel.sizeCell(Py.dict("length_cm", 60.0, "width_cm", 40.0, "height_cm", 30.0), "cm"))
        try WhT.text(Units.formatDims(nil, 40.0, 30.0, "cm"), PalletsModel.sizeCell(Py.dict("length_cm", 0.0, "width_cm", 40.0, "height_cm", 30.0), "cm"))
        try WhT.null(PalletsModel.deleteWords(Py.dict("boxes", 0)))
        try WhT.text("Its 8 boxes stay on the manifest as packed boxes on no pallet.", PalletsModel.deleteWords(Py.dict("boxes", 8)))
        try WhT.text("Its 1 box stay on the manifest as packed boxes on no pallet.", PalletsModel.deleteWords(Py.dict("boxes", 1)))
    }
}
