package com.warehousecube.ui.wh;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.viewer.SceneData.SceneTag;
import com.warehousecube.ui.viewer.ViewerPaint;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The words of the Load Planner about airbags, and the airbags as the trailer view draws them. */
class PlannerAirbagsTest {
    private static Map<String, Object> bag(String id, String across, Object a, Object b) {
        return Docs.of("id", id, "void", "V1", "of", 1L, "x", 0.0, "y", 101.6, "z", 0.0, "length", 121.92, "width", 25.4, "height", 152.4, "gap_cm", 25.4,
                "across", across, "between", Docs.listOf(a, b), "volume_m3", 0.4719);
    }

    /** A document with these bags and one void for each number given: how many bags stand side by side in it. */
    private static Map<String, Object> airbags(List<Map<String, Object>> bags, long... sideBySide) {
        List<Object> voids = new java.util.ArrayList<>();
        for (long n : sideBySide) {
            voids.add(Docs.of("id", "V" + (voids.size() + 1), "side_by_side", n, "bags", n));
        }
        return Docs.of("bags", bags, "count", (long) bags.size(), "volume_m3", 0.4719 * bags.size(), "voids", voids,
                "options", Docs.of("min_gap_cm", 10.16, "max_gap_cm", 45.72));
    }

    @Test
    void thereIsSomethingToSayWhenThereAreBags() {
        assertFalse(PlannerModel.hasAirbags(null));
        assertFalse(PlannerModel.hasAirbags(airbags(List.of())));
        assertTrue(PlannerModel.hasAirbags(airbags(List.of(bag("A1", "width", "PLT-001", "PLT-002")), 1)));
    }

    @Test
    void theTileSaysHowManyAndHowMuchSpace() {
        Map<String, Object> doc = airbags(List.of(bag("A1", "width", "PLT-001", "PLT-002"), bag("A2", "width", "PLT-002", "right wall")), 1, 1);
        PlannerModel.Figure imperial = PlannerModel.airbagFigure(doc, "in");
        assertEquals("Airbags", imperial.label());
        assertEquals("2 · 33.3 ft³", imperial.value());
        assertEquals("space the airbags take up in total · 2 gaps of 4 in or more, up to 18 in per airbag", imperial.note());
        assertEquals("plan-airbags", imperial.tid());
        assertNull(imperial.tone());
        PlannerModel.Figure metric = PlannerModel.airbagFigure(doc, "cm");
        assertEquals("2 · 0.94 m³", metric.value());
        assertEquals("space the airbags take up in total · 2 gaps of 10.2 cm or more, up to 45.7 cm per airbag", metric.note());
    }

    @Test
    void smallVolumesKeepTheirDecimals() {
        assertEquals("16.7 ft³", PlannerModel.airbagVolume(0.4719, "in"));
        assertEquals("3.53 ft³", PlannerModel.airbagVolume(0.1, "in"));
        assertEquals("0.47 m³", PlannerModel.airbagVolume(0.4719, "m"));
        assertEquals("1,766 ft³", PlannerModel.airbagVolume(50.0, "ft"));
        assertEquals("–", PlannerModel.airbagVolume(null, "in"));
    }

    @Test
    void gapsThatTakeMoreThanThreeBagsSideBySide() {
        assertNull(PlannerModel.airbagLarge(airbags(List.of())));
        assertNull(PlannerModel.airbagLarge(airbags(List.of(), 1, 3, 2)));
        assertEquals("1 large gap needs more than three airbags: consider blocking or bracing as well.", PlannerModel.airbagLarge(airbags(List.of(), 1, 4, 3)));
        assertEquals("2 large gaps need more than three airbags each: consider blocking or bracing as well.",
                PlannerModel.airbagLarge(airbags(List.of(), 5, 1, 4)));
        assertEquals("A gap in the plan at least this wide gets airbags; each airbag fills up to the second value.", PlannerModel.AIRBAG_HELP);
    }

    @Test
    void oneBagInWords() {
        Map<String, Object> between = bag("A1", "width", "PLT-001", "PLT-002");
        assertEquals("Between PLT-001 and PLT-002", PlannerModel.airbagWhere(between));
        assertEquals("Gap 10 in across the width · 48 × 10 × 60 in · 16.7 ft³", PlannerModel.airbagLine(between, "in"));
        Map<String, Object> shared = Docs.with(between, "of", 3L, "gap_cm", 76.2);
        assertEquals("Gap 30 in across the width, 3 airbags side by side · 48 × 10 × 60 in · 16.7 ft³", PlannerModel.airbagLine(shared, "in"));
        assertEquals("Between the left wall and PLT-001", PlannerModel.airbagWhere(bag("A2", "width", "left wall", "PLT-001")));
        assertEquals("Between PLT-009 and the right wall", PlannerModel.airbagWhere(bag("A3", "width", "PLT-009", "right wall")));
        Map<String, Object> rows = bag("A4", "length", "front wall", "PLT-001 + PLT-002");
        assertEquals("Between the front wall and PLT-001 + PLT-002", PlannerModel.airbagWhere(rows));
        assertTrue(PlannerModel.airbagLine(rows, "cm").startsWith("Gap 25.4 cm along the length · "), PlannerModel.airbagLine(rows, "cm"));
    }

    @Test
    void theRangeOfTheTwoFields() {
        assertTrue(PlannerModel.airbagRange(10.0, 45.0));
        assertTrue(PlannerModel.airbagRange(20.0, 20.0));
        assertFalse(PlannerModel.airbagRange(30.0, 20.0));
        assertFalse(PlannerModel.airbagRange(0.0, 20.0));
        assertFalse(PlannerModel.airbagRange(null, 20.0));
        assertFalse(PlannerModel.airbagRange(10.0, null));
        // until the user types others: round figures in the unit of the project
        assertEquals(10.16, PlannerModel.airbagMinGap("in"), 1e-9);
        assertEquals(45.72, PlannerModel.airbagMaxGap("ft"), 1e-9);
        assertEquals(10.0, PlannerModel.airbagMinGap("cm"));
        assertEquals(45.0, PlannerModel.airbagMaxGap("mm"));
    }

    @Test
    void theNoteClaimsNoSafety() {
        assertEquals("Airbag positions are a planning suggestion from the plan's geometry. Follow your approved securement procedure.",
                PlannerModel.AIRBAG_NOTE);
    }

    @Test
    void everyAirbagHasItsNumberOnTop() {
        List<SceneTag> marks = PalletScene.airbagMarks(List.of(bag("A1", "width", "PLT-001", "PLT-002"), bag("A2", "width", "PLT-002", "right wall")));
        assertEquals(List.of("A1", "A2"), marks.stream().map(SceneTag::text).toList());
        assertEquals(60.96, marks.get(0).x(), 1e-9);
        assertEquals(114.3, marks.get(0).y(), 1e-9);
        assertEquals(152.4, marks.get(0).z(), 1e-9);
        assertEquals(2, marks.stream().map(SceneTag::key).distinct().count());
    }

    @Test
    void airbagsAreBoxesOfTheirOwnInAColourNoPalletHas() {
        List<Map<String, Object>> parts = PalletScene.airbagParts(List.of(bag("A1", "width", "PLT-001", "PLT-002"), bag("A2", "width", "PLT-002", "right wall")));
        assertEquals(2, parts.size());
        Map<String, Object> first = parts.get(0);
        assertEquals(0L, first.get("step"), "no step of the loading sequence");
        assertEquals(-1L, first.get("line"), "no freight line");
        assertEquals(List.of(0.0, 101.6, 0.0, 121.92, 25.4, 152.4),
                List.of(first.get("x"), first.get("y"), first.get("z"), first.get("l"), first.get("w"), first.get("h")));
        assertTrue(PalletScene.isAirbag(first));
        assertFalse(PalletScene.isAirbag(PalletScene.blankPlacement(1, 0, 1, first)));
        assertFalse(Labels.KIND_COLOR.containsValue(Labels.AIRBAG_COLOR));
        assertFalse(List.of(Labels.DECK_COLOR, Labels.UNVERIFIED).contains(Labels.AIRBAG_COLOR));

        Map<String, Object> unit = Docs.of("label", "PLT-001", "kind", "ready", "placed", true, "step", 1L);
        Map<String, Object> placement = PalletScene.blankPlacement(1, 0, 1, Docs.of("x", 0.0, "y", 0.0, "z", 0.0, "l", 121.92, "w", 101.6, "h", 152.4));
        Map<String, Object> record = Docs.of("units", Docs.listOf(unit), "plan", Docs.of("placements", Docs.listOf(placement)));
        PalletScene.Trailer scene = PalletScene.trailer(record, List.of(), 15);

        ViewerPaint with = PalletScene.paint(record, null, scene, true);
        ViewerPaint.Entry last = with.legend().get(with.legend().size() - 1);
        assertEquals("Airbag", last.label());
        assertEquals(Labels.AIRBAG_COLOR, last.color());
        assertFalse(last.glass(), "at full strength");
        assertEquals(Labels.AIRBAG_COLOR, with.colorOf().apply(first));
        assertFalse(with.glass().test(first), "drawn solid");
        assertEquals(Labels.KIND_COLOR.get("ready"), with.colorOf().apply(scene.parts().get(scene.parts().size() - 1)));

        ViewerPaint without = PalletScene.paint(record, null, scene);
        assertTrue(without.legend().stream().noneMatch(e -> "Airbag".equals(e.label())), "no airbags, no legend entry");
        assertEquals(with.legend().size() - 1, without.legend().size());
    }
}
