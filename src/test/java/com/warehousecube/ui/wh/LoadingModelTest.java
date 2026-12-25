package com.warehousecube.ui.wh;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.warehousecube.ui.kit.Tone;
import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.lib.Units;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class LoadingModelTest {
    private static Map<String, Object> unit(String label, long step, String kind) {
        return Docs.of("label", label, "step", step, "kind", kind, "placed", true, "x", 0.0, "y", 0.0, "l", 120.0, "w", 100.0, "h", 90.0,
                "boxes", 8L, "gross_kg", 200.0, "destination", "Columbus, OH", "warnings", List.of(), "forecast", "forecast".equals(kind));
    }

    private static Map<String, Object> pallet(String label, String packing, Map<String, Object> loaded) {
        return Docs.of("label", label, "barcode", "BC-" + label, "packing_status", packing, "exception", null, "loaded", loaded);
    }

    /** Four moves: A (loaded), the banded stack B + C, D (still in packing), E (a forecast position); F has no place. */
    private static Map<String, Object> record() {
        Map<String, Object> a = unit("A", 1, "loaded");
        Map<String, Object> b = unit("B", 2, "ready");
        b.put("built", true);
        b.put("under", "C");
        b.put("tier", "lower");
        Map<String, Object> c = unit("C", 3, "ready");
        c.put("built", true);
        c.put("tier", "upper");
        c.put("on", "B");
        c.put("h", 60.0);
        c.put("gross_kg", 100.0);
        c.put("boxes", 4L);
        Map<String, Object> d = unit("D", 4, "ready");
        d.put("destination", "");
        Map<String, Object> e = unit("E", 5, "forecast");
        Map<String, Object> f = unit("F", 6, "ready");
        f.put("placed", false);
        return Docs.of("version", 1L, "units", new ArrayList<>(List.of(e, c, a, f, d, b)), "plan", Docs.of("valid", true));
    }

    private static List<Map<String, Object>> pallets() {
        return List.of(pallet("A", "packed", Docs.of("seq", 1L, "z", 0.0)), pallet("B", "packed", null), pallet("C", "packed", null),
                pallet("D", "in_packing", null), pallet("E", "in_packing", null), pallet("F", "packed", null));
    }

    private static LoadingModel.Sequence seq() {
        return LoadingModel.sequence(record(), pallets());
    }

    @Test
    void whatThePalletRecordsSay() {
        LoadingModel.State state = LoadingModel.state(pallets(), record());
        assertEquals(List.of("a"), List.copyOf(state.loaded().keySet()));
        assertEquals("B", LoadingModel.labelOf(state, " b "));
        assertEquals("B", LoadingModel.labelOf(state, "bc-b"));
        assertNull(LoadingModel.labelOf(state, "nothing"));
        assertTrue(state.packed().contains("b") && state.packed().contains("f"));
        assertFalse(state.packed().contains("d"));
    }

    @Test
    void aPalletShownAsItWillBeAfterAConsolidationIsNotPackedYet() {
        Map<String, Object> record = record();
        Docs.maps(record, "units").get(5).put("consolidation", "c1");
        assertFalse(LoadingModel.state(pallets(), record).packed().contains("b"));
        Map<String, Object> hold = pallet("G", "packed", null);
        hold.put("exception", Docs.of("reason", "hold"));
        assertFalse(LoadingModel.state(List.of(hold), record()).packed().contains("g"));
    }

    @Test
    void aBandedStackIsOneMove() {
        LoadingModel.Sequence seq = seq();
        assertEquals(List.of("A", "B", "D", "E"), seq.steps().stream().map(u -> Docs.str(u, "label")).toList());
        assertEquals(List.of("A", "B", "C", "D", "E"), seq.placed().stream().map(u -> Docs.str(u, "label")).toList());
        assertEquals(4, seq.total());
        Map<String, Object> b = seq.steps().get(1);
        assertEquals("C", Docs.str(seq.topOf(b), "label"));
        assertNull(seq.topOf(seq.steps().get(0)));
        assertEquals(2, seq.numberOf(b));
        assertEquals("B + C", seq.stepTitle(b));
        assertEquals("banded stack of two, one move · Columbus, OH", seq.stepLine(b));
        assertEquals("floor · no destination", seq.stepLine(seq.steps().get(2)));
        assertEquals("B + C are loaded as shown", seq.confirmText());
    }

    @Test
    void whereTheLoadingStands() {
        LoadingModel.Sequence seq = seq();
        assertSame(seq.steps().get(1), seq.next());
        assertEquals(1, seq.done());
        assertEquals(3, seq.realSteps());
        assertEquals(" of 3 moves confirmed loaded · 1 positions reserved for freight that is not ready", seq.progressTail());
        assertTrue(seq.nextReady());
        assertEquals(List.of("loaded", "next", "waiting", "waiting"), seq.steps().stream().map(seq::stepState).toList());
        assertEquals(Map.of("A", "loaded", "B", "ready", "C", "ready", "D", "in_packing", "E", "forecast", "F", "ready"), seq.kinds());
    }

    @Test
    void whatTheTrailerViewShows() {
        LoadingModel.Sequence seq = seq();
        assertEquals(1, seq.shown(null));
        assertEquals(1.0, seq.shownStep(null));
        assertEquals(0, seq.shown(0));
        assertEquals(0.0, seq.shownStep(0));
        assertEquals(2, seq.shown(2));
        assertEquals(3.0, seq.shownStep(2), "a banded stack is drawn whole: up to the step of its upper pallet");
        assertEquals(4, seq.shown(99));
        assertEquals(0, seq.shown(-3));
        assertEquals("Empty truck", seq.shownText(0));
        assertEquals("Step 2 of 4", seq.shownText(2));
        assertNull(seq.viewed(null));
        assertNull(seq.viewed(0));
        assertSame(seq.steps().get(3), seq.viewed(99));
        assertSame(seq.next(), seq.current(null));
        assertSame(seq.steps().get(0), seq.current(1));
    }

    @Test
    void pickingAPalletLeadsToItsMove() {
        LoadingModel.Sequence seq = seq();
        assertNull(seq.pick(null));
        assertEquals(1, seq.pick("A"));
        assertEquals(2, seq.pick("B"));
        assertEquals(2, seq.pick("C"), "the upper pallet of a banded stack leads to the stack's move");
        assertEquals(3, seq.pick("D"));
        assertNull(seq.pick("F"));
        assertNull(seq.pick("nothing"));
    }

    @Test
    void thePanelOfAMove() {
        LoadingModel.Sequence seq = seq();
        Map<String, Object> a = seq.steps().get(0);
        Map<String, Object> b = seq.steps().get(1);
        Map<String, Object> d = seq.steps().get(2);
        assertEquals("Loaded · step 1 of 4", seq.panelHead(a));
        assertEquals("Load now · step 2 of 4", seq.panelHead(b));
        assertEquals("Selected · step 3 of 4", seq.panelHead(d));
        assertEquals("Straight in: " + Units.formatDims(120.0, 100.0, 150.0, "cm") + " (length along the trailer × width × height of the stack)",
                seq.dimsLine(b, "cm"));
        assertEquals("Straight in: " + Units.formatDims(120.0, 100.0, 90.0, "cm") + " (length along the trailer × width × height)", seq.dimsLine(a, "cm"));
        assertEquals("Gross weight: " + Units.formatWeight(300.0, "kg") + " · 12 boxes · Columbus, OH", seq.grossLine(b, "kg"));
        assertEquals("Gross weight: " + Units.formatWeight(200.0, "kg") + " · 8 boxes", seq.grossLine(d, "kg"));
        assertEquals(Labels.KIND_LABEL.get("loaded"), seq.kindLine(a));
        assertEquals(Labels.KIND_LABEL.get("in_packing"), seq.kindLine(d));
        d.put("rotated", true);
        assertTrue(seq.dimsLine(d, "cm").startsWith("Turn it a quarter: "));
        d.put("consolidation", "c1");
        assertEquals("After consolidation: this pallet is not built yet", seq.kindLine(d));
        d.put("loose", true);
        d.put("contents", List.of(Docs.of("sku", "S-1", "name", "Drum")));
        assertEquals("Loose freight, not on a pallet: S-1 Drum", seq.kindLine(d));
    }

    @Test
    void aStackWithAnUnknownWeightHasNone() {
        Map<String, Object> record = record();
        Docs.maps(record, "units").get(1).put("gross_kg", null);
        LoadingModel.Sequence seq = LoadingModel.sequence(record, pallets());
        assertEquals("Gross weight: not known · 12 boxes · Columbus, OH", seq.grossLine(seq.steps().get(1), "kg"));
    }

    @Test
    void anotherPlaceOnlyForWhatCanBeLoaded() {
        LoadingModel.Sequence seq = seq();
        assertFalse(seq.mayGoElsewhere(null));
        assertFalse(seq.mayGoElsewhere(seq.steps().get(0)), "loaded already");
        assertTrue(seq.mayGoElsewhere(seq.steps().get(1)));
        assertFalse(seq.mayGoElsewhere(seq.steps().get(2)), "still in packing");
        assertFalse(seq.mayGoElsewhere(seq.steps().get(3)), "a forecast position");
        assertEquals(List.of("A"), seq.floorLoaded());
        assertEquals(Docs.of("type", "confirm_load", "label", "B", "actual", Docs.of("x_cm", 762.0, "y_cm", 0.0, "rotated", false, "on", "")),
                LoadingModel.actualAction("B", 762.0, 0.0, false, ""));
    }

    @Test
    void scanning() {
        LoadingModel.Sequence seq = seq();
        assertEquals(new LoadingModel.Scan(LoadingModel.ScanKind.UNKNOWN, "zzz"), LoadingModel.scan(seq, "zzz"));
        assertEquals(new LoadingModel.Scan(LoadingModel.ScanKind.CONFIRM, "B"), LoadingModel.scan(seq, " b"));
        assertEquals(new LoadingModel.Scan(LoadingModel.ScanKind.OUT_OF_ORDER, "D"), LoadingModel.scan(seq, "bc-d"));
        assertEquals(new LoadingModel.Scan(LoadingModel.ScanKind.OUT_OF_ORDER, "A"), LoadingModel.scan(seq, "A"));
        // a pallet that is no move of its own is asked of the backend, which says why
        assertEquals(new LoadingModel.Scan(LoadingModel.ScanKind.CONFIRM, "F"), LoadingModel.scan(seq, "F"));
    }

    @Test
    void theLastLoadedPallet() {
        assertNull(LoadingModel.lastLoaded(List.of(pallet("A", "packed", null))));
        List<Map<String, Object>> pallets = List.of(pallet("A", "packed", Docs.of("seq", 1L)), pallet("B", "packed", Docs.of("seq", 3L)),
                pallet("C", "packed", Docs.of("seq", 2L)), pallet("D", "packed", null));
        assertEquals("B", Docs.str(LoadingModel.lastLoaded(pallets), "label"));
    }

    @Test
    void everythingLoaded() {
        Map<String, Object> record = Docs.of("units", List.of(unit("A", 1, "loaded")), "plan", Docs.of("valid", true));
        LoadingModel.Sequence seq = LoadingModel.sequence(record, List.of(pallet("A", "packed", Docs.of("seq", 1L, "z", 0.0))));
        assertNull(seq.next());
        assertNull(seq.current(null));
        assertFalse(seq.nextReady());
        assertEquals(" of 1 moves confirmed loaded", seq.progressTail());
        LoadingModel.Sequence none = LoadingModel.sequence(Docs.of("units", List.of()), List.of());
        assertEquals(0, none.shown(null));
        assertNull(none.viewed(1));
    }

    @Test
    void smallWords() {
        assertEquals(Tone.DANGER, LoadingModel.warningTone("UNVERIFIED stack: weights are not known"));
        assertEquals(Tone.WARNING, LoadingModel.warningTone("Overhangs"));
        assertEquals("a b c", LoadingModel.reviewText(Docs.of("reasons", List.of("a", "b", "c", "d"))));
    }
}
