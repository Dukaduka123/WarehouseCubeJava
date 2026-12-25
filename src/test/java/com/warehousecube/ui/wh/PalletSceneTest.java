package com.warehousecube.ui.wh;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.viewer.ViewerPaint;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PalletSceneTest {
    private static Map<String, Object> box(String line, double x, double y, double z, double l, double w, double h) {
        return Docs.of("line_id", line, "x", x, "y", y, "z", z, "l", l, "w", w, "h", h);
    }

    private static Map<String, Object> space() {
        return Docs.of("length", 120.0, "width", 100.0, "deck", Docs.of("x", 0.0, "y", 0.0, "length", 120.0, "width", 100.0, "height", 15.0));
    }

    private static final List<Map<String, Object>> LINES = List.of(Docs.of("id", "a"), Docs.of("id", "b"));

    @Test
    void aPalletIsATruckWithADeckAndItsBoxesInBuildOrder() {
        List<Map<String, Object>> boxes = List.of(box("a", 0, 0, 15, 60, 40, 30), box("b", 60, 0, 15, 60, 40, 30), box("gone", 0, 40, 15, 60, 40, 30),
                box("a", 0, 0, 45, 60, 40, 30));
        PalletScene.Pallet pallet = PalletScene.pallet(boxes, space(), LINES);
        assertEquals(3, pallet.placements().size(), "a box of a line that is not in the project is left out");
        assertEquals(List.of(1L, 2L, 4L), pallet.placements().stream().map(p -> (Long) p.get("step")).toList());
        assertEquals(List.of("0#1", "1#1", "0#2"), pallet.placements().stream().map(p -> (String) p.get("unit_id")).toList());
        Map<String, Object> truck = pallet.truck();
        assertEquals(120.0, truck.get("length_cm"));
        assertEquals(100.0, truck.get("width_cm"));
        assertEquals(75.0, truck.get("height_cm"), "as high as the highest box");
        Map<String, Object> deck = Docs.maps(truck, "structures").get(0);
        assertEquals("raised_floor", deck.get("kind"));
        assertEquals(15.0, deck.get("height_cm"));
        assertEquals(Boolean.TRUE, deck.get("is_floor"));
    }

    @Test
    void anEmptyPalletHasSomeHeightAboveItsDeck() {
        PalletScene.Pallet pallet = PalletScene.pallet(List.of(), space(), LINES);
        assertTrue(pallet.placements().isEmpty());
        assertEquals(35.0, pallet.truck().get("height_cm"));
    }

    @Test
    void aPlacementThatCarriesOnlyItsPlace() {
        Map<String, Object> p = PalletScene.blankPlacement(3, 1, 2, box("b", 1, 2, 3, 4, 5, 6));
        assertEquals(3L, p.get("step"));
        assertEquals("1#2", p.get("unit_id"));
        assertEquals(4.0, p.get("l"));
        assertEquals("none", p.get("turn"));
        assertEquals(List.of(), p.get("flags"));
        assertEquals(3L, PalletScene.step(p));
        assertNull(PalletScene.step(Docs.of("step", null)));
        assertNull(PalletScene.step(null));
    }

    private static Map<String, Object> placement(long step, double x, double y, double z, double l, double w, double h) {
        return Docs.of("step", step, "x", x, "y", y, "z", z, "l", l, "w", w, "h", h, "flags", List.of());
    }

    private static Map<String, Object> unit(String label, long step, String kind, String source) {
        return Docs.of("label", label, "step", step, "kind", kind, "placed", true, "dims_source", source);
    }

    @Test
    void aPalletInTheTrailerIsItsDeckAndItsBoxes() {
        Map<String, Object> record = Docs.of("units", List.of(unit("PLT-001", 1, "ready", "estimate")),
                "plan", Docs.of("placements", List.of(placement(1, 200, 10, 0, 120, 100, 75))));
        List<Map<String, Object>> pallets = List.of(Docs.of("label", "plt-001", "estimate",
                Docs.of("boxes", List.of(box("a", 0, 0, 15, 60, 40, 30), box("a", 60, 0, 15, 60, 40, 30)))));
        PalletScene.Trailer scene = PalletScene.trailer(record, pallets, 15);
        assertEquals(3, scene.parts().size());
        Map<String, Object> deck = scene.parts().get(0);
        assertEquals(List.of("deck"), deck.get("flags"));
        assertEquals(15.0, deck.get("h"));
        assertEquals(120.0, deck.get("l"));
        Map<String, Object> second = scene.parts().get(2);
        assertEquals(260.0, second.get("x"));
        assertEquals(10.0, second.get("y"));
        assertEquals(15.0, second.get("z"));
        assertEquals(1L, second.get("step"), "every part belongs to the step of its pallet");
        assertEquals(List.of(), second.get("flags"));
        assertEquals(1, scene.outline().size());
        assertEquals("PLT-001", scene.byStep().get(1L).get("label"));
    }

    @Test
    void aPalletTurnedAQuarterHasItsBoxesTurnedWithIt() {
        Map<String, Object> turned = unit("PLT-001", 1, "ready", "estimate");
        turned.put("rotated", true);
        // the outline is 100 along the trailer and 120 across: the pallet's length lies across
        Map<String, Object> record = Docs.of("units", List.of(turned), "plan", Docs.of("placements", List.of(placement(1, 0, 0, 0, 100, 120, 75))));
        List<Map<String, Object>> pallets = List.of(Docs.of("label", "PLT-001", "estimate", Docs.of("boxes", List.of(box("a", 0, 0, 15, 60, 40, 30)))));
        PalletScene.Trailer scene = PalletScene.trailer(record, pallets, 15);
        assertEquals(2, scene.parts().size());
        Map<String, Object> b = scene.parts().get(1);
        assertEquals(0.0, b.get("x"));
        assertEquals(60.0, b.get("y"), "the box at the front of the pallet stands at the far side across");
        assertEquals(40.0, b.get("l"));
        assertEquals(60.0, b.get("w"));
    }

    @Test
    void withoutAUsableArrangementAPalletIsOneBlockOnItsDeck() {
        Map<String, Object> measured = unit("PLT-001", 1, "ready", "measured");
        Map<String, Object> outside = unit("PLT-002", 2, "ready", "estimate");
        Map<String, Object> record = Docs.of("units", List.of(measured, outside),
                "plan", Docs.of("placements", List.of(placement(1, 0, 0, 0, 120, 100, 75), placement(2, 130, 0, 0, 120, 100, 40))));
        List<Map<String, Object>> pallets = List.of(Docs.of("label", "PLT-001", "estimate", Docs.of("boxes", List.of(box("a", 0, 0, 15, 60, 40, 30)))),
                Docs.of("label", "PLT-002", "estimate", Docs.of("boxes", List.of(box("a", 0, 0, 15, 60, 40, 60)))));
        PalletScene.Trailer scene = PalletScene.trailer(record, pallets, 15);
        assertEquals(4, scene.parts().size());
        Map<String, Object> block = scene.parts().get(1);
        assertEquals(15.0, block.get("z"));
        assertEquals(60.0, block.get("h"), "a measured size says nothing about the arrangement");
        Map<String, Object> tooHigh = scene.parts().get(3);
        assertEquals(25.0, tooHigh.get("h"), "boxes that reach out of the outline are not drawn: one block instead");
    }

    @Test
    void aLowUnitHasADeckOfHalfItsHeightAndLooseFreightIsOnePiece() {
        Map<String, Object> low = unit("PLT-001", 1, "ready", "measured");
        Map<String, Object> loose = unit("LOOSE-1", 2, "loose", "estimate");
        loose.put("loose", true);
        Map<String, Object> record = Docs.of("units", List.of(low, loose),
                "plan", Docs.of("placements", List.of(placement(1, 0, 0, 0, 120, 100, 20), placement(2, 130, 0, 0, 80, 60, 50), placement(3, 300, 0, 0, 10, 10, 10))));
        PalletScene.Trailer scene = PalletScene.trailer(record, List.of(), 15);
        assertEquals(10.0, scene.parts().get(0).get("h"));
        assertEquals(10.0, scene.parts().get(1).get("h"));
        assertEquals(50.0, scene.parts().get(2).get("h"));
        assertEquals(List.of(), scene.parts().get(2).get("flags"));
        assertEquals(4, scene.parts().size(), "a placement without a unit is drawn as it is");
    }

    @Test
    void theArrangementOfAProposedConsolidationComesFromTheUnitNotThePalletRecord() {
        Map<String, Object> rebuilt = unit("PLT-001", 1, "forecast", "proposed");
        rebuilt.put("consolidation", "c1");
        Map<String, Object> record = Docs.of("units", List.of(rebuilt), "plan", Docs.of("placements", List.of(placement(1, 0, 0, 0, 120, 100, 75))));
        List<Map<String, Object>> pallets = List.of(Docs.of("label", "PLT-001", "estimate", Docs.of("boxes", List.of(box("a", 0, 0, 15, 60, 40, 30)))));
        assertEquals(2, PalletScene.trailer(record, pallets, 15).parts().size(), "the pallet as it stands now is not what the plan shows");
        rebuilt.put("arrangement", Docs.of("boxes", List.of(box("a", 0, 0, 15, 60, 40, 30), box("a", 60, 0, 15, 60, 40, 30))));
        assertEquals(3, PalletScene.trailer(record, pallets, 15).parts().size());
    }

    @Test
    void coloursAndLegend() {
        Map<String, Object> loaded = unit("A", 1, "loaded", "measured");
        Map<String, Object> ready = unit("B", 2, "ready", "measured");
        Map<String, Object> upper = unit("C", 3, "ready", "measured");
        upper.put("stack", "unverified");
        upper.put("tier", "upper");
        Map<String, Object> forecast = unit("D", 4, "forecast", "forecast");
        Map<String, Object> unplaced = unit("E", 5, "in_packing", "estimate");
        unplaced.put("placed", false);
        Map<String, Object> record = Docs.of("units", List.of(loaded, ready, upper, forecast, unplaced), "plan", Docs.of("placements", List.of(
                placement(1, 0, 0, 0, 120, 100, 60), placement(2, 130, 0, 0, 120, 100, 60), placement(3, 130, 0, 60, 120, 100, 60),
                placement(4, 260, 0, 0, 120, 100, 60))));
        PalletScene.Trailer scene = PalletScene.trailer(record, List.of(), 15);
        ViewerPaint paint = PalletScene.paint(record, null, scene);
        assertEquals("Pallet status", paint.title());
        assertEquals(List.of(Labels.KIND_LABEL.get("loaded"), Labels.KIND_LABEL.get("ready"), Labels.KIND_LABEL.get("forecast"),
                "UNVERIFIED stack (upper pallet)", "Pallet (deck)"), paint.legend().stream().map(ViewerPaint.Entry::label).toList());
        assertEquals(Labels.DECK_COLOR, paint.colorOf().apply(scene.parts().get(0)));
        assertEquals(Labels.KIND_COLOR.get("loaded"), paint.colorOf().apply(scene.parts().get(1)));
        assertEquals(Labels.KIND_COLOR.get("ready"), paint.colorOf().apply(scene.parts().get(3)));
        assertEquals(Labels.UNVERIFIED, paint.colorOf().apply(scene.parts().get(5)));
        assertEquals(Labels.KIND_COLOR.get("forecast"), paint.colorOf().apply(scene.parts().get(7)));
        assertTrue(paint.glass().test(scene.parts().get(7)));
        assertFalse(paint.glass().test(scene.parts().get(1)));

        // while loading goes on, a pallet has the kind of this moment
        ViewerPaint now = PalletScene.paint(record, Map.of("B", "loaded", "A", "ready"), scene);
        assertEquals(Labels.KIND_COLOR.get("loaded"), now.colorOf().apply(scene.parts().get(3)));
        assertEquals(Labels.KIND_COLOR.get("ready"), now.colorOf().apply(scene.parts().get(1)));
        assertEquals(3L, PalletScene.stepOf(record, "C"));
        assertNull(PalletScene.stepOf(record, "nothing"));
        assertNull(PalletScene.stepOf(record, null));
    }

    @Test
    void looseFreightAloneHasNoDeckInTheLegend() {
        Map<String, Object> loose = unit("LOOSE-1", 1, "loose", "estimate");
        loose.put("loose", true);
        Map<String, Object> record = Docs.of("units", List.of(loose), "plan", Docs.of("placements", List.of(placement(1, 0, 0, 0, 80, 60, 50))));
        ViewerPaint paint = PalletScene.paint(record, null, PalletScene.trailer(record, List.of(), 15));
        assertEquals(List.of(Labels.KIND_LABEL.get("loose")), paint.legend().stream().map(ViewerPaint.Entry::label).toList());
    }
}
