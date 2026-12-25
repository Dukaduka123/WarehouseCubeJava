package com.warehousecube.ui.kit;

import javafx.scene.control.Label;
import javafx.scene.layout.Region;

/** Status is never colour alone: a pill carries an icon and words. */
public class Pill extends Label {
    private Tone tone;
    private boolean withIcon = true;

    public Pill(String text) {
        this(Tone.NEUTRAL, text);
    }

    public Pill(Tone tone, String text) {
        super(text);
        getStyleClass().setAll("pill");
        setMnemonicParsing(false);
        setMinWidth(Region.USE_PREF_SIZE);
        tone(tone);
    }

    public Pill tone(Tone t) {
        if (tone != null) {
            getStyleClass().remove(tone.cls);
        }
        tone = t;
        getStyleClass().add(t.cls);
        refresh();
        return this;
    }

    /** Leave the tone's icon out (or bring it back). */
    public Pill icon(boolean show) {
        withIcon = show;
        refresh();
        return this;
    }

    private void refresh() {
        setGraphic(withIcon && tone.icon != null ? Icons.of(tone.icon, 14) : null);
    }

    public Pill text(String text) {
        setText(text);
        return this;
    }

    public Pill tid(String id) {
        Tid.set(this, id);
        return this;
    }

    public Pill cls(String classes) {
        Ui.cls(this, classes);
        return this;
    }
}
