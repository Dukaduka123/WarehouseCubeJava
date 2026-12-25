package com.warehousecube.ui.wh;

import javafx.scene.AccessibleRole;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.Region;

/**
 * Makes a row or a card pressable like a button: a click, Enter or Space does its action and
 * the Tab key reaches it. It gets the class {@code wh-press} (hand cursor, focus ring).
 */
public final class Press {
    private static final String KEY = "wc.press";

    private Press() {
    }

    public static <T extends Region> T on(T region, Runnable action) {
        boolean armed = region.getProperties().containsKey(KEY);
        region.getProperties().put(KEY, action);
        if (armed) {
            return region;
        }
        region.getStyleClass().add("wh-press");
        region.setFocusTraversable(true);
        region.setAccessibleRole(AccessibleRole.BUTTON);
        region.addEventHandler(MouseEvent.MOUSE_PRESSED, e -> {
            if (e.getButton() == MouseButton.PRIMARY && !region.isDisabled()) {
                region.requestFocus();
            }
        });
        region.addEventHandler(MouseEvent.MOUSE_CLICKED, e -> {
            if (e.getButton() == MouseButton.PRIMARY && !region.isDisabled()) {
                fire(region);
                e.consume();
            }
        });
        region.addEventHandler(KeyEvent.KEY_PRESSED, e -> {
            if ((e.getCode() == KeyCode.ENTER || e.getCode() == KeyCode.SPACE) && !region.isDisabled() && e.getTarget() == region) {
                fire(region);
                e.consume();
            }
        });
        return region;
    }

    /** Do what a press on the region does. */
    public static void fire(Region region) {
        Object action = region.getProperties().get(KEY);
        if (action instanceof Runnable r && !region.isDisabled()) {
            r.run();
        }
    }
}
