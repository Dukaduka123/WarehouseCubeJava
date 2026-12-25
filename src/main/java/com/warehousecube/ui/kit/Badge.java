package com.warehousecube.ui.kit;

import javafx.scene.control.ContentDisplay;
import javafx.scene.control.Label;
import javafx.scene.layout.Region;

/** A small rounded label: a count, a state, a tag. */
public class Badge extends Label {

    public enum Variant {
        DEFAULT(null), SECONDARY("badge-secondary"), DESTRUCTIVE("badge-destructive"), OUTLINE("badge-outline"), GHOST("badge-ghost"), LINK("badge-link");

        final String cls;

        Variant(String cls) {
            this.cls = cls;
        }
    }

    private Variant variant = Variant.DEFAULT;

    public Badge(String text) {
        super(text);
        getStyleClass().setAll("badge");
        setMnemonicParsing(false);
        setMinWidth(Region.USE_PREF_SIZE);
    }

    public Badge(String text, Variant variant) {
        this(text);
        variant(variant);
    }

    public Badge variant(Variant v) {
        if (variant.cls != null) {
            getStyleClass().remove(variant.cls);
        }
        variant = v;
        if (v.cls != null) {
            getStyleClass().add(v.cls);
        }
        return this;
    }

    /** An icon of 12 pixels before the text. */
    public Badge icon(Lucide drawing) {
        setGraphic(drawing == null ? null : Icons.of(drawing, 12));
        setContentDisplay(ContentDisplay.LEFT);
        return this;
    }

    public Badge tid(String id) {
        Tid.set(this, id);
        return this;
    }

    public Badge cls(String classes) {
        Ui.cls(this, classes);
        return this;
    }
}
