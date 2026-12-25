package com.warehousecube.ui.kit;

import java.util.function.Consumer;
import javafx.animation.TranslateTransition;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.scene.AccessibleRole;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.Region;
import javafx.util.Duration;

/** An on/off switch: a pill with a round thumb that slides. Click, Space or Enter switches it. */
public class Switch extends Region {

    public enum Size { DEFAULT, SM }

    private final BooleanProperty selected = new SimpleBooleanProperty(this, "selected", false);
    private final Region thumb = new Region();
    private double width = 32;
    private double height = 18.4;
    private double thumbSize = 16;
    private boolean quiet;

    public Switch() {
        getStyleClass().add("switch");
        thumb.getStyleClass().add("thumb");
        thumb.setManaged(false);
        thumb.setMouseTransparent(true);
        getChildren().add(thumb);
        setFocusTraversable(true);
        setAccessibleRole(AccessibleRole.CHECK_BOX);
        size(Size.DEFAULT);
        setOnMouseClicked(e -> {
            if (e.getButton() == MouseButton.PRIMARY && !isDisabled()) {
                requestFocus();
                toggle();
            }
        });
        addEventHandler(KeyEvent.KEY_PRESSED, e -> {
            if ((e.getCode() == KeyCode.SPACE || e.getCode() == KeyCode.ENTER) && !isDisabled()) {
                toggle();
                e.consume();
            }
        });
        selected.addListener((o, a, on) -> {
            Ui.pseudo(this, "selected", on);
            TranslateTransition slide = new TranslateTransition(Duration.millis(120), thumb);
            slide.setToX(on ? thumbSize - 2 : 0);
            slide.play();
        });
    }

    public Switch size(Size s) {
        boolean small = s == Size.SM;
        width = small ? 24 : 32;
        height = small ? 14 : 18.4;
        thumbSize = small ? 12 : 16;
        Ui.fixed(this, width, height);
        thumb.resizeRelocate(1, (height - thumbSize) / 2, thumbSize, thumbSize);
        thumb.setTranslateX(selected.get() ? thumbSize - 2 : 0);
        return this;
    }

    @Override
    protected void layoutChildren() {
        thumb.resizeRelocate(1, (height - thumbSize) / 2, thumbSize, thumbSize);
    }

    public BooleanProperty selectedProperty() {
        return selected;
    }

    public boolean isSelected() {
        return selected.get();
    }

    /** Switch over, as a click does. */
    public void toggle() {
        selected.set(!selected.get());
    }

    /** Set the state without telling the listener of {@link #onChange}. */
    public Switch checked(boolean on) {
        quiet = true;
        try {
            selected.set(on);
        } finally {
            quiet = false;
        }
        return this;
    }

    /** Be told when the user switches. */
    public Switch onChange(Consumer<Boolean> listener) {
        selected.addListener((o, a, b) -> {
            if (!quiet) {
                listener.accept(b);
            }
        });
        return this;
    }

    public Switch tid(String id) {
        Tid.set(this, id);
        return this;
    }

    public Switch label(String text) {
        setAccessibleText(text);
        return this;
    }

    public Switch disabled(boolean disabled) {
        setDisable(disabled);
        return this;
    }
}
