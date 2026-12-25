package com.warehousecube.ui.kit;

import java.util.function.Consumer;
import javafx.scene.control.ContentDisplay;
import javafx.scene.control.ToggleButton;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.Region;

/**
 * A button that stays pressed: on or off. Alone it switches on every click; inside a
 * {@link ToggleSet} it is one of a group.
 */
public class Toggle extends ToggleButton {

    public enum Variant { DEFAULT, OUTLINE }

    public enum Size { DEFAULT, SM, LG }

    private Size size = Size.DEFAULT;
    private Lucide icon;
    private boolean quiet;

    public Toggle() {
        this(null, null);
    }

    public Toggle(String text) {
        this(text, null);
    }

    public Toggle(Lucide icon) {
        this(null, icon);
    }

    public Toggle(String text, Lucide icon) {
        super(text);
        getStyleClass().setAll("btn", "toggle");
        setMnemonicParsing(false);
        setMinWidth(Region.USE_PREF_SIZE);
        addEventHandler(KeyEvent.KEY_PRESSED, e -> {
            if (e.getCode() == KeyCode.ENTER && !isDisabled()) {
                fire();
                e.consume();
            }
        });
        if (icon != null) {
            icon(icon);
        }
    }

    public Toggle variant(Variant v) {
        Ui.toggleCls(this, "toggle-outline", v == Variant.OUTLINE);
        return this;
    }

    public Toggle size(Size s) {
        getStyleClass().removeAll("toggle-sm", "toggle-lg");
        size = s;
        if (s == Size.SM) {
            getStyleClass().add("toggle-sm");
        } else if (s == Size.LG) {
            getStyleClass().add("toggle-lg");
        }
        icon(icon);
        return this;
    }

    public Toggle icon(Lucide drawing) {
        icon = drawing;
        if (drawing == null) {
            setGraphic(null);
        } else {
            setGraphic(Icons.of(drawing, size == Size.SM ? 14 : 16));
            setContentDisplay(getText() == null || getText().isEmpty() ? ContentDisplay.GRAPHIC_ONLY : ContentDisplay.LEFT);
        }
        return this;
    }

    /** Set whether the toggle is pressed, without telling the listener of {@link #onChange}. */
    public Toggle pressed(boolean on) {
        quiet = true;
        try {
            setSelected(on);
        } finally {
            quiet = false;
        }
        return this;
    }

    /** Be told when the user presses or releases the toggle. */
    public Toggle onChange(Consumer<Boolean> listener) {
        selectedProperty().addListener((o, a, b) -> {
            if (!quiet) {
                listener.accept(b);
            }
        });
        return this;
    }

    public Toggle tid(String id) {
        Tid.set(this, id);
        return this;
    }

    public Toggle label(String text) {
        setAccessibleText(text);
        return this;
    }

    public Toggle tip(String text) {
        Tip.install(this, text);
        return this;
    }

    public Toggle cls(String classes) {
        Ui.cls(this, classes);
        return this;
    }
}
