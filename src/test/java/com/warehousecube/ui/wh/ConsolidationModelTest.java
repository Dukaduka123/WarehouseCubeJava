package com.warehousecube.ui.wh;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.warehousecube.ui.kit.Tone;
import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.lib.Units;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ConsolidationModelTest {
    private static Map<String, Object> view(String label, String state, long boxes, String destination, String reason) {
        return Docs.of("label", label, "state", state, "boxes", boxes, "destination", destination, "eligible", reason, "height_cm", 76.2,
                "dims_source", "estimate", "packing_status", "packed");
    }

    private static final List<Map<String, Object>> VIEWS = List.of(view("PLT-001", "active", 8, "Columbus, OH", ""),
            view("PLT-002", "active", 18, "Akron, OH", ""), view("PLT-003", "empty", 0, "Akron, OH", ""), view("PLT-004", "active", 0, "", ""),
            view("PLT-005", "active", 4, "Columbus, OH", "Already loaded"), view("PLT-006", "active", 6, "", ""));

    @Test
    void statusWords() {
        assertEquals("Proposed — nothing changed", ConsolidationModel.statusLabel("proposed"));
        assertEquals("Approved — transfers not confirmed", ConsolidationModel.statusLabel("approved"));
        assertEquals("Carried out and confirmed", ConsolidationModel.statusLabel("confirmed"));
        assertEquals("Rejected", ConsolidationModel.statusLabel("rejected"));
        assertEquals(Tone.INFO, ConsolidationModel.statusTone("proposed"));
        assertEquals(Tone.WARNING, ConsolidationModel.statusTone("approved"));
        assertEquals(Tone.SUCCESS, ConsolidationModel.statusTone("confirmed"));
        assertEquals(Tone.NEUTRAL, ConsolidationModel.statusTone("rejected"));
    }

    @Test
    void onlyPalletsWithBoxesAreOffered() {
        List<Map<String, Object>> views = ConsolidationModel.views(Docs.of("views", VIEWS));
        assertEquals(List.of("PLT-001", "PLT-002", "PLT-005", "PLT-006"), views.stream().map(v -> Docs.str(v, "label")).toList());
        assertEquals(List.of("Akron, OH", "Columbus, OH"), ConsolidationModel.destinations(views));
        assertEquals(4, ConsolidationModel.shown(views, "").size());
        assertEquals(List.of("PLT-001", "PLT-005"), ConsolidationModel.shown(views, "Columbus, OH").stream().map(v -> Docs.str(v, "label")).toList());
    }

    @Test
    void choosingAmongThePalletsThatCanBeConsolidated() {
        List<Map<String, Object>> views = ConsolidationModel.views(Docs.of("views", VIEWS));
        List<Map<String, Object>> eligible = ConsolidationModel.eligible(views);
        assertEquals(3, eligible.size());
        assertEquals(List.of("PLT-001", "PLT-006"), ConsolidationModel.chosen(eligible, Set.of("PLT-006", "PLT-001", "PLT-005", "GONE")));
        assertEquals("All eligible (3)", ConsolidationModel.pickAllText(2, 3));
        assertEquals("Clear", ConsolidationModel.pickAllText(3, 3));
        assertEquals("All eligible (0)", ConsolidationModel.pickAllText(0, 0));
        assertEquals(List.of("PLT-001", "PLT-002", "PLT-006"), ConsolidationModel.pickAll(1, eligible));
        assertEquals(List.of(), ConsolidationModel.pickAll(3, eligible));
        assertEquals("Consolidate Pallets", ConsolidationModel.consolidateText(1));
        assertEquals("Consolidate 3 pallets", ConsolidationModel.consolidateText(3));
    }

    @Test
    void theLineOfAPallet() {
        assertEquals("8 boxes · " + Units.formatLength(76.2, "in") + " (est.) · Columbus, OH", ConsolidationModel.rowSummary(VIEWS.get(0), "in"));
        Map<String, Object> bare = Docs.of("label", "X", "boxes", 1L, "dims_source", "measured");
        assertEquals("1 box · height ?", ConsolidationModel.rowSummary(bare, "in"));
    }

    @Test
    void theTargetIsANumberOrNothing() {
        assertNull(ConsolidationModel.target(""));
        assertNull(ConsolidationModel.target("   "));
        assertNull(ConsolidationModel.target("few"));
        assertEquals(3L, ConsolidationModel.target(" 3 "));
        assertEquals(2.5, ConsolidationModel.target("2.5"));
        Map<String, Object> request = ConsolidationModel.request(List.of("A", "B"), "min_pallets", "4");
        assertEquals(List.of("A", "B"), request.get("labels"));
        assertEquals("min_pallets", request.get("strategy"));
        assertEquals(4L, request.get("target"));
        assertTrue(ConsolidationModel.request(List.of("A", "B"), "balanced", "").containsKey("target"));
        assertNull(ConsolidationModel.request(List.of("A", "B"), "balanced", "").get("target"));
    }

    @Test
    void thePlanShown() {
        Map<String, Object> a = Docs.of("id", "a");
        Map<String, Object> b = Docs.of("id", "b");
        assertNull(ConsolidationModel.current(List.of(), null));
        assertSame(b, ConsolidationModel.current(List.of(a, b), null));
        assertSame(a, ConsolidationModel.current(List.of(a, b), "a"));
        assertSame(b, ConsolidationModel.current(List.of(a, b), "gone"));
    }

    private static Map<String, Object> plan(String kind, boolean ok, List<Map<String, Object>> transfers, long boxesToTransfer) {
        return Docs.of("id", "c1", "kind", kind, "status", "proposed", "validation", Docs.of("ok", ok, "weight_validated", false,
                "notes", List.of("Weights NOT validated."), "problems", List.of("p1", "p2", "p3", "p4", "p5", "p6")), "transfers", transfers,
                "notes", List.of("A note."), "metrics", Docs.of("boxes_to_transfer", boxesToTransfer, "transfer_steps", (long) transfers.size(),
                        "original_pallets", 6L, "proposed_pallets", 4L, "eliminated", 2L, "reduction_pct", 33.3, "handling_minutes_estimate", 5L,
                        "tallest_before_cm", 100.0, "tallest_after_cm", 150.0, "gross_after_kg", null, "stacks", 2L, "floor_positions_before", 6L,
                        "floor_positions_after", 4L));
    }

    @Test
    void approvingNeedsAPassedPlanWithSomethingToDo() {
        List<Map<String, Object>> boxes = List.of(Docs.of("count", 4L, "from", "A", "to", "B", "done", false));
        List<Map<String, Object>> stacks = List.of(Docs.of("kind", "stack", "from", "A", "to", "B", "done", false));
        assertFalse(ConsolidationModel.approveDisabled(plan("merge", true, boxes, 4), false));
        assertTrue(ConsolidationModel.approveDisabled(plan("merge", true, boxes, 4), true));
        assertTrue(ConsolidationModel.approveDisabled(plan("merge", false, boxes, 4), false));
        assertTrue(ConsolidationModel.approveDisabled(plan("merge", true, List.of(), 0), false));
        // a plan that stacks whole pallets moves no box, and can be approved all the same
        assertFalse(ConsolidationModel.approveDisabled(plan("stack", true, stacks, 0), false));
        assertTrue(ConsolidationModel.approveDisabled(plan("stack", true, List.of(), 0), false));
    }

    @Test
    void figuresOfAPlanThatMovesBoxes() {
        List<Map<String, Object>> boxes = List.of(Docs.of("count", 4L, "from", "A", "to", "B", "done", false));
        List<ConsolidationModel.Figure> f = ConsolidationModel.figures(plan("merge", true, boxes, 4), "cm", "kg");
        assertEquals(4, f.size());
        assertEquals(new ConsolidationModel.Figure("Pallets", "6 → 4", "2 eliminated (33.3%)", Tone.SUCCESS), f.get(0));
        assertEquals(new ConsolidationModel.Figure("Boxes to transfer", "4", "1 move · about 5 min by hand (assumption)", null), f.get(1));
        assertEquals("Tallest pallet", f.get(2).label());
        assertEquals(Units.formatLength(100.0, "cm") + " → " + Units.formatLength(150.0, "cm"), f.get(2).value());
        assertEquals("NOT validated", f.get(3).note());
        assertEquals(Tone.WARNING, f.get(3).tone());
    }

    @Test
    void figuresOfAPlanThatStacksPallets() {
        List<Map<String, Object>> stacks = List.of(Docs.of("kind", "stack", "from", "A", "to", "B", "done", true),
                Docs.of("kind", "stack", "from", "C", "to", "D", "done", false));
        Map<String, Object> plan = plan("stack", true, stacks, 0);
        assertTrue(ConsolidationModel.stacking(plan));
        assertFalse(ConsolidationModel.allDone(plan));
        List<ConsolidationModel.Figure> f = ConsolidationModel.figures(plan, "cm", "kg");
        assertEquals(new ConsolidationModel.Figure("Floor positions", "6 → 4", "2 stacks of two pallets", Tone.SUCCESS), f.get(0));
        assertEquals(new ConsolidationModel.Figure("Boxes moved by hand", "0", "2 pallet lifts with the handling equipment", null), f.get(1));
        String[] q = ConsolidationModel.confirmQuestion(plan);
        assertEquals("Were all stacks built and banded?", q[0]);
        assertEquals("Confirming records 2 stacks of two pallets. Confirm only when each upper pallet physically stands on the pallet named and the "
                + "two are banded together.", q[1]);
        assertEquals("Yes, record the stacks", q[2]);
        assertTrue(ConsolidationModel.transferNote(true).startsWith("Nothing is stacked by approving."));
    }

    @Test
    void theQuestionBeforeTransfersAreConfirmed() {
        String[] q = ConsolidationModel.confirmQuestion(plan("merge", true, List.of(Docs.of("count", 4L, "done", true)), 4));
        assertEquals("Were all transfers carried out?", q[0]);
        assertEquals("Confirming updates the pallet records: 4 boxes move, 2 pallets become empty. Confirm only when the boxes physically stand on "
                + "the pallets named.", q[1]);
        assertEquals("Yes, update the pallets", q[2]);
        assertTrue(ConsolidationModel.transferNote(false).startsWith("Nothing is moved by approving."));
    }

    @Test
    void notesAndProblems() {
        Map<String, Object> plan = plan("merge", false, List.of(), 0);
        assertEquals(List.of("Weights NOT validated.", "A note."), ConsolidationModel.notes(plan));
        assertEquals(Tone.WARNING, ConsolidationModel.noteTone("Weights NOT validated."));
        assertEquals(Tone.INFO, ConsolidationModel.noteTone("A note."));
        assertEquals("p1 p2 p3 p4 p5", ConsolidationModel.problems(plan));
    }

    @Test
    void doneStepsAreStruckOnlyOnceApproved() {
        Map<String, Object> done = Docs.of("done", true);
        assertFalse(ConsolidationModel.struck(Docs.of("status", "proposed"), done));
        assertTrue(ConsolidationModel.struck(Docs.of("status", "approved"), done));
        assertFalse(ConsolidationModel.struck(Docs.of("status", "approved"), Docs.of("done", false)));
    }

    @Test
    void resultingPallets() {
        Map<String, Object> r = Docs.of("label", "PLT-002", "boxes_total", 28L, "height_cm", 120.0, "gross_kg", null, "unchanged", false,
                "dims_source", "estimate", "contents", List.of(Docs.of("count", 8L, "sku", "A-100", "name", "Carton A"),
                        Docs.of("count", 20L, "sku", "", "name", "Carton B")), "sources", Docs.of("PLT-002", 18L, "PLT-004", 10L));
        assertEquals("8 × A-100, 20 × Carton B", ConsolidationModel.contentsText(r));
        assertEquals("PLT-002 (18), PLT-004 (10)", ConsolidationModel.sourcesText(r));
        assertEquals("From: PLT-002 (18), PLT-004 (10)", ConsolidationModel.fromText(r));
        assertEquals("From: –", ConsolidationModel.fromText(Docs.of("sources", Docs.of())));
        assertEquals(Units.formatLength(120.0, "cm") + " (proposed)", ConsolidationModel.heightCell(r, "cm"));
        assertEquals("28 boxes · " + Units.formatLength(120.0, "cm") + " high (proposed) · gross " + Labels.grossText(null, "kg"),
                ConsolidationModel.resultSummary(r, "cm", "kg"));
        Map<String, Object> same = Docs.of("boxes_total", 1L, "height_cm", 0L, "unchanged", true, "gross_kg", 10.0);
        assertEquals("1 box · height not known · gross " + Labels.grossText(10.0, "kg"), ConsolidationModel.resultSummary(same, "cm", "kg"));
    }

    @Test
    void theTruckForecastInWords() {
        assertEquals("not evaluated", ConsolidationModel.fitText(null, "cm"));
        Map<String, Object> fit = Docs.of("loaded_pallets", 6L, "total_pallets", 7L, "loaded_product_m3", 4.0, "stacks", 1L, "load_length_cm", 500.0);
        assertEquals("6 of 7 pallets, " + Units.formatVolume(4.0, "cm") + " of product, 1 stacks, " + Units.formatLength(500.0, "cm") + " of floor length",
                ConsolidationModel.fitText(fit, "cm"));
        assertEquals("6/7 pallets, 1 stacks", ConsolidationModel.candidateFit(Docs.of("fit", fit)));
        assertEquals("–", ConsolidationModel.candidateFit(Docs.of("fit", null)));
    }

    @Test
    void stackingMoveInWords() {
        assertEquals("· " + Units.formatLength(200.0, "cm") + " high · " + Labels.grossText(300.0, "kg"),
                ConsolidationModel.stackWords(Docs.of("height_cm", 200.0, "gross_kg", 300.0), "cm", "kg"));
    }
}
