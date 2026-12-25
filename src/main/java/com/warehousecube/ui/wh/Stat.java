package com.warehousecube.ui.wh;

import com.warehousecube.ui.kit.Tid;
import com.warehousecube.ui.kit.Tone;
import com.warehousecube.ui.kit.Ui;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.control.OverrunStyle;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

/**
 * One figure in a small card: a grey label, the value under it in digits of equal width, and
 * an optional note (words or anything else, a meter for instance). The value may be coloured:
 * {@link Tone#WARNING}, {@link Tone#DANGER} or {@link Tone#SUCCESS}; any other tone or null
 * leaves it in the text colour.
 */
public class Stat extends VBox {
    private final Label label = Ui.text("", "text-xs text-muted-foreground");
    private final Label value = Ui.text("", "wh-stat-value");
    private final Label noteWords = Ui.wrapped("", "wh-note");
    private Node note;
    private Tone tone;

    public Stat(String label, String value) {
        Wh.styled(this);
        getStyleClass().add("wh-stat");
        setMinWidth(0);
        this.label.setMinWidth(0);
        this.label.setMaxWidth(Double.MAX_VALUE);
        this.label.setTextOverrun(OverrunStyle.ELLIPSIS);
        Ui.fixed(this.value, -1, 20);
        this.value.setMinWidth(0);
        noteWords.setMinHeight(Region.USE_PREF_SIZE);
        getChildren().addAll(this.label, this.value);
        label(label);
        value(value);
    }

    public Stat label(String text) {
        label.setText(text == null ? "" : text);
        return this;
    }

    public Stat value(String text) {
        value.setText(text == null ? "" : text);
        return this;
    }

    /** The value as it is shown. */
    public String value() {
        return value.getText();
    }

    /** A note in words under the value; null or empty for none. */
    public Stat note(String words) {
        if (words == null || words.isEmpty()) {
            return note((Node) null);
        }
        noteWords.setText(words);
        return note(noteWords);
    }

    /** Anything under the value; null for nothing. */
    public Stat note(Node node) {
        if (note == node) {
            return this;
        }
        if (note != null) {
            getChildren().remove(note);
        }
        note = node;
        if (node != null) {
            getChildren().add(node);
        }
        return this;
    }

    /** The note as it is shown: its words, or null when there is none or it is not words. */
    public String note() {
        return note == noteWords ? noteWords.getText() : null;
    }

    /** Colour the value: warning, danger or success; anything else is the text colour. */
    public Stat tone(Tone t) {
        if (tone == t) {
            return this;
        }
        value.getStyleClass().removeAll("text-warning-fg", "text-danger-fg", "text-success-fg");
        tone = t;
        if (t == Tone.WARNING) {
            value.getStyleClass().add("text-warning-fg");
        } else if (t == Tone.DANGER) {
            value.getStyleClass().add("text-danger-fg");
        } else if (t == Tone.SUCCESS) {
            value.getStyleClass().add("text-success-fg");
        }
        return this;
    }

    public Tone tone() {
        return tone;
    }

    public Stat tid(String id) {
        Tid.set(this, id);
        return this;
    }
}
