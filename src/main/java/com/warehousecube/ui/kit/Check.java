package com.warehousecube.ui.kit;

import java.util.function.Consumer;
import javafx.scene.control.CheckBox;

/** A check box: a square of 16 pixels, filled with the primary colour when checked. */
public class Check extends CheckBox {
    private boolean quiet;

    public Check() {
        setMnemonicParsing(false);
    }

    /** A check box with its words beside it. */
    public Check(String text) {
        super(text);
        setMnemonicParsing(false);
    }

    /** Set the state without telling the listener of {@link #onChange}. */
    public Check checked(boolean on) {
        quiet = true;
        try {
            setSelected(on);
        } finally {
            quiet = false;
        }
        return this;
    }

    /** Be told when the user checks or unchecks the box. */
    public Check onChange(Consumer<Boolean> listener) {
        selectedProperty().addListener((o, a, b) -> {
            if (!quiet) {
                listener.accept(b);
            }
        });
        return this;
    }

    public Check tid(String id) {
        Tid.set(this, id);
        return this;
    }

    public Check label(String text) {
        setAccessibleText(text);
        return this;
    }

    public Check disabled(boolean disabled) {
        setDisable(disabled);
        return this;
    }
}
