package com.warehousecube.ui.kit;

import java.util.function.Consumer;
import javafx.scene.Node;
import javafx.scene.control.TextArea;
import javafx.scene.text.Text;

/** A text input of several lines. It is at least 64 pixels high and grows with what is typed. */
public class Textarea extends TextArea {
    private boolean quiet;

    public Textarea() {
        getStyleClass().add("input");
        setWrapText(true);
        setPrefRowCount(2);
        setPrefHeight(64);
        skinProperty().addListener((o, a, b) -> javafx.application.Platform.runLater(this::follow));
    }

    private void follow() {
        Node text = lookup(".text");
        if (text instanceof Text t) {
            Runnable fit = () -> setPrefHeight(Math.max(64, Math.ceil(t.getLayoutBounds().getHeight()) + 18));
            t.layoutBoundsProperty().addListener((o, a, b) -> fit.run());
            fit.run();
        }
    }

    public Textarea placeholder(String text) {
        setPromptText(text);
        return this;
    }

    /** Set the text without telling the listener of {@link #onInput}. */
    public Textarea value(String text) {
        String next = text == null ? "" : text;
        if (!next.equals(getText())) {
            quiet = true;
            try {
                setText(next);
            } finally {
                quiet = false;
            }
        }
        return this;
    }

    public Textarea onInput(Consumer<String> listener) {
        textProperty().addListener((o, a, b) -> {
            if (!quiet) {
                listener.accept(b);
            }
        });
        return this;
    }

    public Textarea invalid(boolean invalid) {
        Ui.invalid(this, invalid);
        return this;
    }

    public Textarea tid(String id) {
        Tid.set(this, id);
        return this;
    }
}
