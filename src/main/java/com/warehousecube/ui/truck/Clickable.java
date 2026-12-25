package com.warehousecube.ui.truck;

import com.warehousecube.ui.kit.Tid;
import com.warehousecube.ui.kit.Ui;
import javafx.scene.AccessibleRole;
import javafx.scene.Node;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.HBox;

/**
 * A row or a card that is pressed like a button: a click, Enter or Space does its action,
 * and the Tab key reaches it. Its content is laid out as a row.
 */
final class Clickable extends HBox {
    private Runnable action = () -> { };

    Clickable(Node... content) {
        super(content);
        getStyleClass().add("clickable");
        setFocusTraversable(true);
        setAccessibleRole(AccessibleRole.BUTTON);
        addEventHandler(MouseEvent.MOUSE_PRESSED, e -> {
            if (e.getButton() == MouseButton.PRIMARY && !isDisabled()) {
                requestFocus();
            }
        });
        addEventHandler(MouseEvent.MOUSE_CLICKED, e -> {
            if (e.getButton() == MouseButton.PRIMARY && !isDisabled()) {
                action.run();
                e.consume();
            }
        });
        addEventHandler(KeyEvent.KEY_PRESSED, e -> {
            if ((e.getCode() == KeyCode.ENTER || e.getCode() == KeyCode.SPACE) && !isDisabled() && e.getTarget() == this) {
                action.run();
                e.consume();
            }
        });
    }

    Clickable onClick(Runnable run) {
        action = run;
        return this;
    }

    /** Do what a click does. */
    void fire() {
        if (!isDisabled()) {
            action.run();
        }
    }

    Clickable tid(String id) {
        Tid.set(this, id);
        return this;
    }

    Clickable cls(String classes) {
        Ui.cls(this, classes);
        return this;
    }

    Clickable label(String text) {
        setAccessibleText(text);
        return this;
    }
}
