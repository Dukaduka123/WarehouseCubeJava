package com.warehousecube.ui.kit;

import javafx.geometry.Insets;
import javafx.scene.AccessibleRole;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

/**
 * A notice inside a panel: an icon, a title in medium weight and words under it. The tone
 * tints it; the default is info.
 */
public class Callout extends HBox {
    private final StackPane iconSlot = new StackPane();
    private final VBox text = new VBox();
    private final Label title = new Label();
    private final VBox body = new VBox();
    private Tone tone;

    public Callout() {
        this(Tone.INFO, null, (Node) null);
    }

    public Callout(Tone tone, String title) {
        this(tone, title, (Node) null);
    }

    public Callout(Tone tone, String title, String body) {
        this(tone, title, body == null ? null : Ui.wrapped(body, null));
    }

    public Callout(Tone tone, String title, Node body) {
        getStyleClass().setAll("callout");
        iconSlot.setPadding(new Insets(2, 0, 0, 0));
        iconSlot.setMinWidth(16);
        iconSlot.setMaxHeight(USE_PREF_SIZE);
        text.getStyleClass().add("callout-text");
        this.title.getStyleClass().addAll("font-medium", "text-sm");
        this.title.setWrapText(true);
        this.title.setMinHeight(USE_PREF_SIZE);
        this.body.getStyleClass().add("callout-body");
        HBox.setHgrow(text, Priority.ALWAYS);
        text.setMinWidth(0);
        getChildren().addAll(iconSlot, text);
        tone(tone);
        title(title);
        body(body);
    }

    public Callout tone(Tone t) {
        if (tone != null) {
            getStyleClass().remove(tone.cls);
        }
        tone = t;
        getStyleClass().add(t.cls);
        iconSlot.getChildren().setAll(Icons.of(t.icon == null ? Lucide.INFO : t.icon, 16));
        setAccessibleRole(t == Tone.DANGER ? AccessibleRole.TEXT : AccessibleRole.NODE);
        return this;
    }

    public Callout title(String value) {
        title.setText(value);
        arrange();
        return this;
    }

    /** The words under the title, wrapped to the width. */
    public Callout body(String words) {
        return body(words == null ? null : Ui.wrapped(words, "text-sm"));
    }

    /** Anything under the title: text, a button, a list. */
    public Callout body(Node... content) {
        body.getChildren().clear();
        if (content != null) {
            for (Node n : content) {
                if (n != null) {
                    body.getChildren().add(n);
                }
            }
        }
        arrange();
        return this;
    }

    private void arrange() {
        boolean hasTitle = title.getText() != null && !title.getText().isEmpty();
        boolean hasBody = !body.getChildren().isEmpty();
        text.getChildren().clear();
        if (hasTitle) {
            text.getChildren().add(title);
        }
        if (hasBody) {
            body.setPadding(new Insets(hasTitle ? 2 : 0, 0, 0, 0));
            text.getChildren().add(body);
        }
    }

    public Callout tid(String id) {
        Tid.set(this, id);
        return this;
    }

    public Callout cls(String classes) {
        Ui.cls(this, classes);
        return this;
    }
}
