package com.warehousecube.ui.kit;

import java.util.function.Consumer;
import javafx.scene.control.TextField;

/** A one-line text input: 32 pixels high, with the blue ring while it has the focus. */
public class Input extends TextField {
    private boolean quiet;

    public Input() {
        getStyleClass().add("input");
    }

    public Input(String text) {
        this();
        setText(text);
    }

    public Input placeholder(String text) {
        setPromptText(text);
        return this;
    }

    /** Set the text without telling the listener of {@link #onInput}. The caret stays when the text is the same. */
    public Input value(String text) {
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

    /** Be told the text after every change the user makes. */
    public Input onInput(Consumer<String> listener) {
        textProperty().addListener((o, a, b) -> {
            if (!quiet) {
                listener.accept(b);
            }
        });
        return this;
    }

    /** Show the red border of a wrong value. */
    public Input invalid(boolean invalid) {
        Ui.invalid(this, invalid);
        return this;
    }

    public Input tid(String id) {
        Tid.set(this, id);
        return this;
    }

    public Input label(String text) {
        setAccessibleText(text);
        return this;
    }

    public Input cls(String classes) {
        Ui.cls(this, classes);
        return this;
    }

    public Input disabled(boolean disabled) {
        setDisable(disabled);
        return this;
    }
}
