package com.warehousecube.ui.kit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import org.junit.jupiter.api.Test;

class TidTest {
    @Test
    void aNodeIsFoundByItsIdentifier() {
        Region save = Tid.set(new Region(), "save-button");
        Region other = Tid.set(new Region(), "open-button");
        VBox root = new VBox(new HBox(other), new HBox(new HBox(save)));
        assertSame(save, Tid.find(root, "save-button"));
        assertSame(other, Tid.find(root, "open-button"));
        assertNull(Tid.find(root, "nothing"));
        assertEquals("save-button", Tid.get(save));
        assertEquals("save-button", save.getId());
        assertNull(Tid.get(root));
    }

    @Test
    void theRootItselfCanBeTheOneLookedFor() {
        VBox root = Tid.set(new VBox(), "app");
        assertSame(root, Tid.find(root, "app"));
    }

    @Test
    void severalNodesMayShareAnIdentifierAndComeInDrawingOrder() {
        Region a = Tid.set(new Region(), "recent-item");
        Region b = Tid.set(new Region(), "recent-item");
        Region c = Tid.set(new Region(), "recent-item");
        VBox root = new VBox(a, new HBox(b), c);
        assertEquals(java.util.List.of(a, b, c), Tid.findAll(root, "recent-item"));
        assertSame(a, Tid.find(root, "recent-item"));
    }

    @Test
    void theSpacingScaleIsFourPixelsAStep() {
        assertEquals(10.0, Ui.sp(2.5));
        assertEquals(0.0, Ui.sp(0));
    }

    @Test
    void styleClassesAreAddedOnceAndToggled() {
        Region r = Ui.cls(new Region(), "text-sm  font-medium text-sm");
        assertEquals(java.util.List.of("text-sm", "font-medium"), r.getStyleClass());
        Ui.toggleCls(r, "dark", true);
        Ui.toggleCls(r, "dark", true);
        assertEquals(java.util.List.of("text-sm", "font-medium", "dark"), r.getStyleClass());
        Ui.toggleCls(r, "dark", false);
        assertEquals(java.util.List.of("text-sm", "font-medium"), r.getStyleClass());
    }

    @Test
    void everyIconHasADrawing() {
        for (Lucide icon : Lucide.values()) {
            assertEquals('M', icon.stroke().charAt(0), icon.name());
            assertEquals(icon.id().toLowerCase(java.util.Locale.ROOT), icon.id(), icon.name());
        }
        assertEquals(69, Lucide.values().length);
        assertEquals("save-all", Lucide.SAVE_ALL.id());
        assertNull(Lucide.SAVE.fill());
    }

    @Test
    void tonesAreFoundByName() {
        assertSame(Tone.WARNING, Tone.of("warning"));
        assertSame(Tone.NEUTRAL, Tone.of("unknown"));
        assertSame(Tone.NEUTRAL, Tone.of(null));
        assertSame(Lucide.CIRCLE_ALERT, Tone.DANGER.icon());
        assertNull(Tone.NEUTRAL.icon());
    }
}
