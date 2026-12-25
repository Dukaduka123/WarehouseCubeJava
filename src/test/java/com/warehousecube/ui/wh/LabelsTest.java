package com.warehousecube.ui.wh;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.warehousecube.ui.kit.Tone;
import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.state.WhJob;
import java.util.List;
import org.junit.jupiter.api.Test;

class LabelsTest {
    @Test
    void statusesHaveTheirWords() {
        assertEquals("In Packing", Labels.PACKING_LABEL.get("in_packing"));
        assertEquals("Packed", Labels.PACKING_LABEL.get("packed"));
        assertEquals(Tone.SUCCESS, Labels.LOADING_TONE.get("loaded"));
        assertEquals(Tone.DANGER, Labels.LOADING_TONE.get("exception"));
        assertEquals(Labels.LOADING_LABEL.keySet(), Labels.LOADING_TONE.keySet());
    }

    @Test
    void kindsHaveAColourALabelAndALook() {
        assertEquals(List.of("loaded", "ready", "in_packing", "forecast", "loose", "consolidated"), List.copyOf(Labels.KIND_COLOR.keySet()));
        assertEquals(Labels.KIND_COLOR.keySet(), Labels.KIND_LABEL.keySet());
        assertEquals(Labels.KIND_COLOR.keySet(), Labels.KIND_GLASS.keySet());
        assertEquals("#2f9e6b", Labels.KIND_COLOR.get("loaded"));
        assertEquals("Packed, ready to load", Labels.KIND_LABEL.get("ready"));
        assertEquals("Consolidated pallet (confirm the transfers before loading)", Labels.KIND_LABEL.get("consolidated"));
        assertEquals(true, Labels.KIND_GLASS.get("forecast"));
        assertEquals(false, Labels.KIND_GLASS.get("loose"));
        assertEquals("#b08a5a", Labels.DECK_COLOR);
        assertEquals("#c2410c", Labels.UNVERIFIED);
    }

    @Test
    void whatAUnitIsShownAs() {
        assertEquals("ready", Labels.showKind(Docs.of("kind", "ready")));
        assertEquals("loose", Labels.showKind(Docs.of("kind", "ready", "loose", true)));
        assertEquals("consolidated", Labels.showKind(Docs.of("kind", "ready", "consolidation", Docs.of("id", "c1"))));
        assertEquals("loaded", Labels.showKind(Docs.of("kind", "loaded", "loose", true)));
        assertEquals("loaded", Labels.showKind(Docs.of("kind", "ready", "loose", true), "loaded"));
        assertEquals("in_packing", Labels.showKind(Docs.of("kind", "ready"), "in_packing"));
        assertEquals("loose", Labels.showKind(Docs.of("kind", "ready", "loose", true, "consolidation", "c1"), "forecast"));
    }

    @Test
    void positionsInTheLoadersWords() {
        assertEquals("No position", Labels.positionText(Docs.of("placed", false, "x", 100.0, "y", 0.0), "cm"));
        assertEquals("No position", Labels.positionText(Docs.of("placed", true, "x", null, "y", 0.0), "cm"));
        assertEquals("On the floor, 100 cm from the front wall, 20 cm from the left wall",
                Labels.positionText(Docs.of("placed", true, "x", 100.0, "y", 20.0), "cm"));
        assertEquals("ON TOP OF PLT-001 (100 cm from the front wall, 20 cm from the left wall)",
                Labels.positionText(Docs.of("placed", true, "x", 100.0, "y", 20.0, "on", "PLT-001"), "cm"));
    }

    @Test
    void grossWeights() {
        assertEquals("not known", Labels.grossText(null, "kg"));
        assertEquals("250 kg", Labels.grossText(250.0, "kg"));
    }

    @Test
    void wordsOfACalculation() {
        assertEquals("Planning the load…", JobProgress.text(new WhJob("j", "plan", Docs.of(), false)));
        assertEquals("Consolidating…", JobProgress.text(new WhJob("j", "consolidate", Docs.of("progress", 0.0), false)));
        assertEquals("Placing pallets (42%)", JobProgress.text(new WhJob("j", "plan", Docs.of("stage", "Placing pallets", "progress", 0.42), false)));
        assertEquals("Consolidating… (100%)", JobProgress.text(new WhJob("j", "consolidate", Docs.of("stage", "", "progress", 1.0), false)));
    }
}
