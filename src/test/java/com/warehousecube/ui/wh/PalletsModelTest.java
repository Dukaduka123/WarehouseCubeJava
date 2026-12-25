package com.warehousecube.ui.wh;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.warehousecube.ui.kit.Tone;
import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.lib.Format;
import com.warehousecube.ui.lib.Units;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class PalletsModelTest {
    private static Map<String, Object> view(String label, String state, String packing, String loading, Object exception, String sku, String order) {
        return Docs.of("label", label, "barcode", "BC" + label, "state", state, "packing_status", packing, "loading_status", loading,
                "exception", exception, "destination", "Columbus, OH", "boxes", 8L, "height_cm", 76.2, "mixed", false, "skus", 1L,
                "contents", List.of(Docs.of("sku", sku, "order_number", order)));
    }

    private static final List<Map<String, Object>> VIEWS = List.of(
            view("PLT-001", "active", "packed", "ready", null, "A-100", "SO-1"),
            view("PLT-002", "active", "in_packing", "not_ready", null, "B-200", "SO-1"),
            view("PLT-003", "active", "packed", "loaded", null, "B-200", "SO-2"),
            view("PLT-004", "active", "packed", "exception", Docs.of("reason", "hold"), "C-300", "SO-2"),
            view("PLT-005", "empty", "packed", "not_ready", null, "C-300", "SO-2"));

    private static List<String> labels(List<Map<String, Object>> views) {
        return views.stream().map(v -> Docs.str(v, "label")).toList();
    }

    @Test
    void theFilters() {
        assertEquals(List.of("all", "in_packing", "packed", "loaded", "exception", "empty"), List.copyOf(PalletsModel.FILTERS.keySet()));
        assertEquals(List.of("PLT-001", "PLT-002", "PLT-003", "PLT-004", "PLT-005"), labels(PalletsModel.shown(VIEWS, "all", "")));
        assertEquals(List.of("PLT-002"), labels(PalletsModel.shown(VIEWS, "in_packing", "")));
        assertEquals(List.of("PLT-001", "PLT-003", "PLT-004"), labels(PalletsModel.shown(VIEWS, "packed", "")), "an emptied pallet is not packed freight");
        assertEquals(List.of("PLT-003"), labels(PalletsModel.shown(VIEWS, "loaded", "")));
        assertEquals(List.of("PLT-004"), labels(PalletsModel.shown(VIEWS, "exception", "")));
        assertEquals(List.of("PLT-005"), labels(PalletsModel.shown(VIEWS, "empty", "")));
    }

    @Test
    void theSearchLooksAtLabelsBarcodesDestinationsSkusAndOrders() {
        assertEquals("b-200", PalletsModel.needle("  B-200 "));
        assertEquals(List.of("PLT-002", "PLT-003"), labels(PalletsModel.shown(VIEWS, "all", "b-200")));
        assertEquals(List.of("PLT-003", "PLT-004", "PLT-005"), labels(PalletsModel.shown(VIEWS, "all", "so-2")));
        assertEquals(List.of("PLT-004"), labels(PalletsModel.shown(VIEWS, "all", "bcplt-004")));
        assertEquals(5, PalletsModel.shown(VIEWS, "all", "columbus").size());
        assertEquals(List.of(), PalletsModel.shown(VIEWS, "all", "nothing"));
        assertEquals(List.of("PLT-003"), labels(PalletsModel.shown(VIEWS, "loaded", "plt")));
    }

    @Test
    void aScanNamesOnePalletExactly() {
        assertSame(VIEWS.get(1), PalletsModel.scanHit(VIEWS, "plt-002"));
        assertSame(VIEWS.get(2), PalletsModel.scanHit(VIEWS, "bcplt-003"));
        assertNull(PalletsModel.scanHit(VIEWS, "plt-00"));
    }

    @Test
    void theWordsOfTheList() {
        assertEquals("All pallets (6)", PalletsModel.allLabel(6));
        assertEquals("8 boxes · A-100 · " + Units.formatLength(76.2, "in") + " high · Columbus, OH", PalletsModel.rowSummary(VIEWS.get(0), "in"));
        Map<String, Object> mixed = Docs.of("boxes", 1L, "mixed", true, "skus", 2L, "contents", List.of(), "height_cm", null, "destination", "");
        assertEquals("1 box · 2 SKUs · height not known", PalletsModel.rowSummary(mixed, "in"));
        Map<String, Object> bare = Docs.of("boxes", 0L, "mixed", false, "contents", List.of(), "height_cm", 0L);
        assertEquals("0 boxes · no SKU · height not known", PalletsModel.rowSummary(bare, "in"));
        Map<String, Object> wh = Docs.of("totals", Docs.of("pallets", 6L, "on_pallets", 66L, "boxes", 86L));
        assertEquals("6 pallets · 66 boxes on them", PalletsModel.countText(wh));
        assertEquals(20, PalletsModel.freeBoxes(wh));
        assertEquals(List.of("PLT-001", "PLT-003"), PalletsModel.chosen(VIEWS, Set.of("PLT-003", "PLT-001", "GONE")));
    }

    @Test
    void theSeedOfASimulation() {
        assertEquals(1L, PalletsModel.seed(""));
        assertEquals(1L, PalletsModel.seed("0"));
        assertEquals(1L, PalletsModel.seed("seven"));
        assertEquals(7L, PalletsModel.seed(" 7 "));
    }

    @Test
    void wherBoxesCanBeMovedTo() {
        List<Map<String, Object>> views = List.of(Docs.of("label", "A"), Docs.of("label", "B", "loaded", Docs.of("seq", 1L)),
                Docs.of("label", "C", "state", "empty"), Docs.of("label", "D"));
        assertEquals(List.of("D"), PalletsModel.others(views, "A"));
        assertEquals(List.of("A"), PalletsModel.others(views, "D"));
    }

    @Test
    void theLinesWithBoxesOnNoPallet() {
        List<Map<String, Object>> lines = List.of(Docs.of("id", "l1", "sku", "A-100", "order_number", "SO-1", "quantity", 24L),
                Docs.of("id", "l2", "sku", "", "name", "Carton C", "order_number", "", "quantity", 20L),
                Docs.of("id", "l3", "sku", "D-400", "order_number", "SO-2", "quantity", 10L));
        List<Map<String, Object>> pallets = List.of(Docs.of("contents", List.of(Docs.of("line_id", "l1", "count", 8L), Docs.of("line_id", "l3", "count", 4L))),
                Docs.of("contents", List.of(Docs.of("line_id", "l1", "count", 16L))));
        List<PalletsModel.Free> free = PalletsModel.freeLines(lines, pallets);
        assertEquals(2, free.size());
        assertEquals("Carton C (20 not on a pallet)", PalletsModel.freeLabel(free.get(0)));
        assertEquals("D-400 · SO-2 (6 not on a pallet)", PalletsModel.freeLabel(free.get(1)));
    }

    @Test
    void theActionsOnBoxes() {
        assertEquals(Docs.of("type", "pallet_assign", "label", "P", "line_id", "l1", "count", 20L), PalletsModel.assignAction("P", "l1", 20));
        assertEquals(Docs.of("type", "pallet_transfer", "from", "P", "to", "Q", "line_id", "l1", "count", 4L), PalletsModel.moveAction("P", "Q", "l1", 4));
        assertEquals(Docs.of("type", "pallet_unassign", "label", "P", "line_id", "l1", "count", 4L), PalletsModel.moveAction("P", "", "l1", 4));
    }

    @Test
    void theArrangementShown() {
        Map<String, Object> confirmed = Docs.of("boxes", List.of(Docs.of("x", 0L)), "space", Docs.of("deck", Docs.of("height", 15L)));
        Map<String, Object> estimate = Docs.of("boxes", List.of(Docs.of("x", 0L)), "space", Docs.of("deck", Docs.of("height", 15L)));
        assertSame(confirmed, PalletsModel.currentArrangement(Docs.of("arrangement", confirmed, "estimate", estimate)));
        assertSame(estimate, PalletsModel.currentArrangement(Docs.of("arrangement", null, "estimate", estimate)));
        assertNull(PalletsModel.currentArrangement(Docs.of("arrangement", null, "estimate", Docs.of("boxes", List.of()))));
        assertNull(PalletsModel.currentArrangement(Docs.of()));
        assertTrue(PalletsModel.drawable(confirmed));
        assertFalse(PalletsModel.drawable(null));
        assertFalse(PalletsModel.drawable(Docs.of("boxes", List.of(), "space", Docs.of("deck", Docs.of()))));
        assertFalse(PalletsModel.drawable(Docs.of("boxes", List.of(Docs.of()), "space", Docs.of())));
        assertEquals("Proposed arrangement (not applied)", PalletsModel.arrangementKind(true, Docs.of("arrangement", confirmed)));
        assertEquals("Confirmed arrangement", PalletsModel.arrangementKind(false, Docs.of("arrangement", confirmed)));
        assertEquals("Estimated arrangement — nobody recorded how this pallet is built", PalletsModel.arrangementKind(false, Docs.of()));
        assertNull(PalletsModel.noArrangementWords(Docs.of("boxes", 0L)));
        assertEquals("By estimate these boxes do not fit on one pallet of this type (about 2 needed). Check the box sizes and the maximum pallet height.",
                PalletsModel.noArrangementWords(Docs.of("boxes", 40L, "fits", false, "pallets_needed", 2L)));
        assertEquals("The size of some boxes is not known, so the pallet cannot be drawn.", PalletsModel.noArrangementWords(Docs.of("boxes", 4L, "fits", null)));
    }

    @Test
    void theFacts() {
        assertEquals("18 (2 SKUs)", PalletsModel.boxesFact(Docs.of("boxes", 18L, "skus", 2L)));
        assertEquals("8 (1 SKU)", PalletsModel.boxesFact(Docs.of("boxes", 8L, "skus", 1L)));
        assertEquals(Units.formatWeight(100.0, "kg"), PalletsModel.boxWeightFact(Docs.of("known_weight_kg", 100.0, "unknown_weight_boxes", 0L), "kg"));
        assertEquals(Units.formatWeight(100.0, "kg") + " + 3 boxes of unknown weight",
                PalletsModel.boxWeightFact(Docs.of("known_weight_kg", 100.0, "unknown_weight_boxes", 3L), "kg"));
        assertEquals("Columbus, OH", PalletsModel.destinationFact(Docs.of("destination", "Columbus, OH")));
        assertEquals("Mixed: Akron, Columbus", PalletsModel.destinationFact(Docs.of("destination", "", "destinations", List.of("Akron", "Columbus"))));
        assertEquals("–", PalletsModel.destinationFact(Docs.of("destination", "", "destinations", List.of())));
        assertEquals("SO-1, SO-2", PalletsModel.ordersFact(Docs.of("orders", List.of("SO-1", "SO-2"))));
        assertEquals("–", PalletsModel.ordersFact(Docs.of("orders", List.of())));
        assertEquals("Imported with the manifest", PalletsModel.sourceFact(Docs.of("source", "imported")));
        assertEquals("Entered by hand", PalletsModel.sourceFact(Docs.of("source", "manual")));
        assertEquals("something else", PalletsModel.sourceFact(Docs.of("source", "something else")));
        assertEquals(Units.formatLength(100.0, "cm") + " from the front wall, " + Units.formatLength(0.0, "cm") + " from the left wall, on the floor",
                PalletsModel.loadedFact(Docs.of("x", 100.0, "y", 0.0, "on", "", "as_planned", true), "cm"));
        assertTrue(PalletsModel.loadedFact(Docs.of("x", 100.0, "y", 0.0, "on", "PLT-001", "as_planned", false), "cm")
                .endsWith(", on top of PLT-001 (not as planned)"));
    }

    @Test
    void whatAPalletCarries() {
        assertEquals("Nothing", PalletsModel.capacityText(Docs.of("status", "no", "kg", 0.0), "kg"));
        assertEquals("Not known", PalletsModel.capacityText(Docs.of("status", "unverified", "kg", null), "kg"));
        assertEquals(Units.formatWeight(400.0, "kg"), PalletsModel.capacityText(Docs.of("status", "verified", "kg", 400.0), "kg"));
        assertEquals("verified", PalletsModel.capacityPill(Docs.of("status", "verified")));
        assertEquals("not stackable", PalletsModel.capacityPill(Docs.of("status", "no")));
        assertEquals("UNVERIFIED", PalletsModel.capacityPill(Docs.of("status", "unverified")));
        assertEquals(Tone.SUCCESS, PalletsModel.capacityTone(Docs.of("status", "verified")));
        assertEquals(Tone.NEUTRAL, PalletsModel.capacityTone(Docs.of("status", "no")));
        assertEquals(Tone.WARNING, PalletsModel.capacityTone(Docs.of("status", "unverified")));
        Map<String, Object> wh = Docs.of("views", List.of(Docs.of("label", "A"), Docs.of("label", "B", "stacked_on", "A")));
        assertEquals("B", PalletsModel.carries(wh, "A"));
        assertNull(PalletsModel.carries(wh, "B"));
    }

    @Test
    void measuringIsOpenForAPackedPalletWithAnEstimatedSize() {
        assertTrue(PalletsModel.measureOpen(Docs.of("dims_source", "estimate", "packing_status", "packed")));
        assertFalse(PalletsModel.measureOpen(Docs.of("dims_source", "estimate", "packing_status", "in_packing")));
        assertFalse(PalletsModel.measureOpen(Docs.of("dims_source", "measured", "packing_status", "packed")));
    }

    @Test
    void aProposalComparedWithThePalletAsItIs() {
        assertEquals(List.of(), PalletsModel.compare(Docs.of(), "cm", "kg"));
        Map<String, Object> proposal = Docs.of("before", Docs.of("height_cm", 127.0, "actual_known", false, "envelope_utilization", 0.72, "gross_kg", null),
                "metrics", Docs.of("height_cm", 117.0, "envelope_utilization", 0.79, "layers", 3L, "top_coverage", 0.7, "gross_kg", 250.0),
                "steps", List.of(Docs.of(), Docs.of()));
        List<PalletsModel.Compare> rows = PalletsModel.compare(proposal, "cm", "kg");
        assertEquals(new PalletsModel.Compare("Loaded height", Units.formatLength(127.0, "cm") + " (estimate)",
                Units.formatLength(117.0, "cm") + " (" + Units.formatLength(10.0, "cm") + " lower)"), rows.get(0));
        assertEquals(new PalletsModel.Compare("Space used inside the outline", Format.percent(0.72), Format.percent(0.79)), rows.get(1));
        assertEquals(new PalletsModel.Compare("Layers", "–", "3"), rows.get(2));
        assertEquals(new PalletsModel.Compare("Top surface covered", "–", Format.percent(0.7)), rows.get(3));
        assertEquals(new PalletsModel.Compare("Gross weight", "not known", Units.formatWeight(250.0, "kg")), rows.get(4));
        Map<String, Object> unmeasured = Docs.of("before", Docs.of("height_cm", null), "metrics", Docs.of("height_cm", 117.0));
        assertEquals("not measured", PalletsModel.compare(unmeasured, "cm", "kg").get(0).now());
        assertEquals(Units.formatLength(117.0, "cm"), PalletsModel.compare(unmeasured, "cm", "kg").get(0).proposed());
        assertEquals("Show the 2 build steps", PalletsModel.stepsToggleText(false, proposal));
        assertEquals("Hide the 2 build steps", PalletsModel.stepsToggleText(true, proposal));
    }

    @Test
    void confirmingAProposal() {
        assertFalse(PalletsModel.confirmDisabled(Docs.of(), Docs.of("validation", Docs.of("ok", true))));
        assertFalse(PalletsModel.confirmDisabled(Docs.of(), Docs.of()));
        assertTrue(PalletsModel.confirmDisabled(Docs.of("stale_proposal", true), Docs.of("validation", Docs.of("ok", true))));
        assertTrue(PalletsModel.confirmDisabled(Docs.of(), Docs.of("validation", Docs.of("ok", false))));
    }

    @Test
    void aBuildStepInWords() {
        Map<String, Object> onDeck = Docs.of("sku", "A-100", "name", "Carton A", "layer", 1L, "from_front_cm", 0.0, "from_left_cm", 30.0, "on_deck", true,
                "turned", false);
        assertEquals("A-100", PalletsModel.stepName(onDeck));
        assertEquals("Carton A", PalletsModel.stepName(Docs.of("sku", "", "name", "Carton A")));
        assertEquals(", layer 1: " + Units.formatLength(0.0, "cm") + " from the front edge, " + Units.formatLength(30.0, "cm")
                + " from the left edge, on the pallet deck", PalletsModel.stepWords(onDeck, "cm"));
        Map<String, Object> above = Docs.of("layer", 2L, "from_front_cm", 0.0, "from_left_cm", 0.0, "on_deck", false, "up_cm", 30.0, "turned", true,
                "upright", true, "l", 40.0, "w", 60.0, "h", 30.0);
        assertTrue(PalletsModel.stepWords(above, "cm").endsWith(", " + Units.formatLength(30.0, "cm") + " above the deck — placed "
                + Units.formatDims(40.0, 60.0, 30.0, "cm") + " (turned, still upright)"));
        above.put("upright", false);
        assertTrue(PalletsModel.stepWords(above, "cm").endsWith(" (laid on another side)"));
    }

    @Test
    void theContents() {
        assertEquals("SO-1 / 2", PalletsModel.orderCell(Docs.of("order_number", "SO-1", "order_line", "2")));
        assertEquals("–", PalletsModel.orderCell(Docs.of("order_number", "", "order_line", "")));
        assertEquals("SO-1", PalletsModel.orderCell(Docs.of("order_number", "SO-1")));
        assertEquals(Units.formatDims(60.0, 40.0, 30.0, "cm"), PalletsModel.sizeCell(Docs.of("length_cm", 60.0, "width_cm", 40.0, "height_cm", 30.0), "cm"));
        assertEquals(Units.formatDims(null, 40.0, 30.0, "cm"), PalletsModel.sizeCell(Docs.of("length_cm", 0.0, "width_cm", 40.0, "height_cm", 30.0), "cm"));
        assertNull(PalletsModel.deleteWords(Docs.of("boxes", 0L)));
        assertEquals("Its 8 boxes stay on the manifest as packed boxes on no pallet.", PalletsModel.deleteWords(Docs.of("boxes", 8L)));
        assertEquals("Its 1 box stay on the manifest as packed boxes on no pallet.", PalletsModel.deleteWords(Docs.of("boxes", 1L)));
    }
}
