import Foundation
import XCTest
@testable import WarehouseCubeKit

final class ConsolidationModelTest: XCTestCase {
    private static func view(_ label: String, _ state: String, _ boxes: Int, _ destination: String, _ reason: String) -> PyDict {
        return Py.dict("label", label, "state", state, "boxes", boxes, "destination", destination, "eligible", reason, "height_cm", 76.2,
                "dims_source", "estimate", "packing_status", "packed")
    }

    private static let VIEWS: PyList = Py.listOf(view("PLT-001", "active", 8, "Columbus, OH", ""),
            ConsolidationModelTest.view("PLT-002", "active", 18, "Akron, OH", ""), ConsolidationModelTest.view("PLT-003", "empty", 0, "Akron, OH", ""), ConsolidationModelTest.view("PLT-004", "active", 0, "", ""),
            ConsolidationModelTest.view("PLT-005", "active", 4, "Columbus, OH", "Already loaded"), ConsolidationModelTest.view("PLT-006", "active", 6, "", ""))

    func testStatusWords() throws {
        try WhT.text("Proposed — nothing changed", ConsolidationModel.statusLabel("proposed"))
        try WhT.text("Approved — transfers not confirmed", ConsolidationModel.statusLabel("approved"))
        try WhT.text("Carried out and confirmed", ConsolidationModel.statusLabel("confirmed"))
        try WhT.text("Rejected", ConsolidationModel.statusLabel("rejected"))
        try WhT.tone(Tone.INFO, ConsolidationModel.statusTone("proposed"))
        try WhT.tone(Tone.WARNING, ConsolidationModel.statusTone("approved"))
        try WhT.tone(Tone.SUCCESS, ConsolidationModel.statusTone("confirmed"))
        try WhT.tone(Tone.NEUTRAL, ConsolidationModel.statusTone("rejected"))
    }

    func testOnlyPalletsWithBoxesAreOffered() throws {
        let views: PyList = try ConsolidationModel.views(Py.dict("views", ConsolidationModelTest.VIEWS))
        try WhT.texts(["PLT-001", "PLT-002", "PLT-005", "PLT-006"], WhT.each(views, "label"))
        try WhT.texts(["Akron, OH", "Columbus, OH"], ConsolidationModel.destinations(views))
        try assertEquals(4, ConsolidationModel.shown(views, "").size())
        try WhT.texts(["PLT-001", "PLT-005"], WhT.each(ConsolidationModel.shown(views, "Columbus, OH"), "label"))
    }

    func testChoosingAmongThePalletsThatCanBeConsolidated() throws {
        let views: PyList = try ConsolidationModel.views(Py.dict("views", ConsolidationModelTest.VIEWS))
        let eligible: PyList = try ConsolidationModel.eligible(views)
        try WhT.whole(3, eligible.size())
        try WhT.texts(["PLT-001", "PLT-006"], ConsolidationModel.chosen(eligible, JSet<String>.of("PLT-006", "PLT-001", "PLT-005", "GONE")))
        try WhT.text("All eligible (3)", ConsolidationModel.pickAllText(2, 3))
        try WhT.text("Clear", ConsolidationModel.pickAllText(3, 3))
        try WhT.text("All eligible (0)", ConsolidationModel.pickAllText(0, 0))
        try WhT.texts(["PLT-001", "PLT-002", "PLT-006"], ConsolidationModel.pickAll(1, eligible))
        try WhT.texts([], ConsolidationModel.pickAll(3, eligible))
        try WhT.text("Consolidate Pallets", ConsolidationModel.consolidateText(1))
        try WhT.text("Consolidate 3 pallets", ConsolidationModel.consolidateText(3))
    }

    func testTheLineOfAPallet() throws {
        try WhT.text("8 boxes · " + Units.formatLength(76.2, "in") + " (est.) · Columbus, OH", ConsolidationModel.rowSummary(WhT.at(ConsolidationModelTest.VIEWS, 0), "in"))
        let bare: PyDict = Py.dict("label", "X", "boxes", 1, "dims_source", "measured")
        try WhT.text("1 box · height ?", ConsolidationModel.rowSummary(bare, "in"))
    }

    func testTheTargetIsANumberOrNothing() throws {
        try WhT.null(ConsolidationModel.target(""))
        try WhT.null(ConsolidationModel.target("   "))
        try WhT.null(ConsolidationModel.target("few"))
        try assertEquals(3, ConsolidationModel.target(" 3 "))
        try assertEquals(2.5, ConsolidationModel.target("2.5"))
        let request: PyDict = try ConsolidationModel.request(JList<String>.of("A", "B"), "min_pallets", "4")
        try assertEquals(Py.listOf("A", "B"), request.get("labels"))
        try assertEquals("min_pallets", request.get("strategy"))
        try assertEquals(4, request.get("target"))
        try WhT.yes(ConsolidationModel.request(JList<String>.of("A", "B"), "balanced", "").containsKey("target"))
        try WhT.null(ConsolidationModel.request(JList<String>.of("A", "B"), "balanced", "").get("target"))
    }

    func testThePlanShown() throws {
        let a: PyDict = Py.dict("id", "a")
        let b: PyDict = Py.dict("id", "b")
        try WhT.null(ConsolidationModel.current(Py.listOf(), nil))
        try WhT.same(b, ConsolidationModel.current(Py.listOf(a, b), nil))
        try WhT.same(a, ConsolidationModel.current(Py.listOf(a, b), "a"))
        try WhT.same(b, ConsolidationModel.current(Py.listOf(a, b), "gone"))
    }

    private static func plan(_ kind: String, _ ok: Bool, _ transfers: PyList, _ boxesToTransfer: Int) -> PyDict {
        return Py.dict("id", "c1", "kind", kind, "status", "proposed", "validation", Py.dict("ok", ok, "weight_validated", false,
                "notes", Py.listOf("Weights NOT validated."), "problems", Py.listOf("p1", "p2", "p3", "p4", "p5", "p6")), "transfers", transfers,
                "notes", Py.listOf("A note."), "metrics", Py.dict("boxes_to_transfer", boxesToTransfer, "transfer_steps", transfers.size(),
                        "original_pallets", 6, "proposed_pallets", 4, "eliminated", 2, "reduction_pct", 33.3, "handling_minutes_estimate", 5,
                        "tallest_before_cm", 100.0, "tallest_after_cm", 150.0, "gross_after_kg", nil, "stacks", 2, "floor_positions_before", 6,
                        "floor_positions_after", 4))
    }

    func testApprovingNeedsAPassedPlanWithSomethingToDo() throws {
        let boxes: PyList = Py.listOf(Py.dict("count", 4, "from", "A", "to", "B", "done", false))
        let stacks: PyList = Py.listOf(Py.dict("kind", "stack", "from", "A", "to", "B", "done", false))
        try WhT.no(ConsolidationModel.approveDisabled(ConsolidationModelTest.plan("merge", true, boxes, 4), false))
        try WhT.yes(ConsolidationModel.approveDisabled(ConsolidationModelTest.plan("merge", true, boxes, 4), true))
        try WhT.yes(ConsolidationModel.approveDisabled(ConsolidationModelTest.plan("merge", false, boxes, 4), false))
        try WhT.yes(ConsolidationModel.approveDisabled(ConsolidationModelTest.plan("merge", true, Py.listOf(), 0), false))
        // a plan that stacks whole pallets moves no box, and can be approved all the same
        try WhT.no(ConsolidationModel.approveDisabled(ConsolidationModelTest.plan("stack", true, stacks, 0), false))
        try WhT.yes(ConsolidationModel.approveDisabled(ConsolidationModelTest.plan("stack", true, Py.listOf(), 0), false))
    }

    func testFiguresOfAPlanThatMovesBoxes() throws {
        let boxes: PyList = Py.listOf(Py.dict("count", 4, "from", "A", "to", "B", "done", false))
        let f: JList<ConsolidationModel.Figure> = try ConsolidationModel.figures(ConsolidationModelTest.plan("merge", true, boxes, 4), "cm", "kg")
        try WhT.whole(4, f.size())
        try WhT.record(ConsolidationModel.Figure("Pallets", "6 → 4", "2 eliminated (33.3%)", Tone.SUCCESS), f.get(0))
        try WhT.record(ConsolidationModel.Figure("Boxes to transfer", "4", "1 move · about 5 min by hand (assumption)", nil), f.get(1))
        try WhT.text("Tallest pallet", f.get(2).label)
        try WhT.text(Units.formatLength(100.0, "cm") + " → " + Units.formatLength(150.0, "cm"), f.get(2).value)
        try WhT.text("NOT validated", f.get(3).note)
        try WhT.tone(Tone.WARNING, f.get(3).tone)
    }

    func testFiguresOfAPlanThatStacksPallets() throws {
        let stacks: PyList = Py.listOf(Py.dict("kind", "stack", "from", "A", "to", "B", "done", true),
                Py.dict("kind", "stack", "from", "C", "to", "D", "done", false))
        let plan: PyDict = ConsolidationModelTest.plan("stack", true, stacks, 0)
        try WhT.yes(ConsolidationModel.stacking(plan))
        try WhT.no(ConsolidationModel.allDone(plan))
        let f: JList<ConsolidationModel.Figure> = try ConsolidationModel.figures(plan, "cm", "kg")
        try WhT.record(ConsolidationModel.Figure("Floor positions", "6 → 4", "2 stacks of two pallets", Tone.SUCCESS), f.get(0))
        try WhT.record(ConsolidationModel.Figure("Boxes moved by hand", "0", "2 pallet lifts with the handling equipment", nil), f.get(1))
        let q: JList<String> = try ConsolidationModel.confirmQuestion(plan)
        try WhT.text("Were all stacks built and banded?", q.get(0))
        try WhT.text("Confirming records 2 stacks of two pallets. Confirm only when each upper pallet physically stands on the pallet named and the "
                + "two are banded together.", q.get(1))
        try WhT.text("Yes, record the stacks", q.get(2))
        try WhT.yes(ConsolidationModel.transferNote(true).hasPrefix("Nothing is stacked by approving."))
    }

    func testTheQuestionBeforeTransfersAreConfirmed() throws {
        let q: JList<String> = try ConsolidationModel.confirmQuestion(ConsolidationModelTest.plan("merge", true, Py.listOf(Py.dict("count", 4, "done", true)), 4))
        try WhT.text("Were all transfers carried out?", q.get(0))
        try WhT.text("Confirming updates the pallet records: 4 boxes move, 2 pallets become empty. Confirm only when the boxes physically stand on "
                + "the pallets named.", q.get(1))
        try WhT.text("Yes, update the pallets", q.get(2))
        try WhT.yes(ConsolidationModel.transferNote(false).hasPrefix("Nothing is moved by approving."))
    }

    func testNotesAndProblems() throws {
        let plan: PyDict = ConsolidationModelTest.plan("merge", false, Py.listOf(), 0)
        try WhT.texts(["Weights NOT validated.", "A note."], ConsolidationModel.notes(plan))
        try WhT.tone(Tone.WARNING, ConsolidationModel.noteTone("Weights NOT validated."))
        try WhT.tone(Tone.INFO, ConsolidationModel.noteTone("A note."))
        try WhT.text("p1 p2 p3 p4 p5", ConsolidationModel.problems(plan))
    }

    func testDoneStepsAreStruckOnlyOnceApproved() throws {
        let done: PyDict = Py.dict("done", true)
        try WhT.no(ConsolidationModel.struck(Py.dict("status", "proposed"), done))
        try WhT.yes(ConsolidationModel.struck(Py.dict("status", "approved"), done))
        try WhT.no(ConsolidationModel.struck(Py.dict("status", "approved"), Py.dict("done", false)))
    }

    func testResultingPallets() throws {
        let r: PyDict = Py.dict("label", "PLT-002", "boxes_total", 28, "height_cm", 120.0, "gross_kg", nil, "unchanged", false,
                "dims_source", "estimate", "contents", Py.listOf(Py.dict("count", 8, "sku", "A-100", "name", "Carton A"),
                        Py.dict("count", 20, "sku", "", "name", "Carton B")), "sources", Py.dict("PLT-002", 18, "PLT-004", 10))
        try WhT.text("8 × A-100, 20 × Carton B", ConsolidationModel.contentsText(r))
        try WhT.text("PLT-002 (18), PLT-004 (10)", ConsolidationModel.sourcesText(r))
        try WhT.text("From: PLT-002 (18), PLT-004 (10)", ConsolidationModel.fromText(r))
        try WhT.text("From: –", ConsolidationModel.fromText(Py.dict("sources", Py.dict())))
        try WhT.text(Units.formatLength(120.0, "cm") + " (proposed)", ConsolidationModel.heightCell(r, "cm"))
        try WhT.text("28 boxes · " + Units.formatLength(120.0, "cm") + " high (proposed) · gross " + WhLabels.grossText(nil, "kg"),
                ConsolidationModel.resultSummary(r, "cm", "kg"))
        let same: PyDict = Py.dict("boxes_total", 1, "height_cm", 0, "unchanged", true, "gross_kg", 10.0)
        try WhT.text("1 box · height not known · gross " + WhLabels.grossText(10.0, "kg"), ConsolidationModel.resultSummary(same, "cm", "kg"))
    }

    func testTheTruckForecastInWords() throws {
        try WhT.text("not evaluated", ConsolidationModel.fitText(nil, "cm"))
        let fit: PyDict = Py.dict("loaded_pallets", 6, "total_pallets", 7, "loaded_product_m3", 4.0, "stacks", 1, "load_length_cm", 500.0)
        try WhT.text("6 of 7 pallets, " + Units.formatVolume(4.0, "cm") + " of product, 1 stacks, " + Units.formatLength(500.0, "cm") + " of floor length",
                ConsolidationModel.fitText(fit, "cm"))
        try WhT.text("6/7 pallets, 1 stacks", ConsolidationModel.candidateFit(Py.dict("fit", fit)))
        try WhT.text("–", ConsolidationModel.candidateFit(Py.dict("fit", nil)))
    }

    func testStackingMoveInWords() throws {
        try WhT.text("· " + Units.formatLength(200.0, "cm") + " high · " + WhLabels.grossText(300.0, "kg"),
                ConsolidationModel.stackWords(Py.dict("height_cm", 200.0, "gross_kg", 300.0), "cm", "kg"))
    }
}
