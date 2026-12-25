package com.warehousecube.ui.kit;

import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.layout.VBox;

/**
 * A control with its small label above and a hint or an error below. A click on the label
 * goes to the control.
 */
public class Field extends VBox {
    private final FormLabel label;
    private final Label note = new Label();
    private final Node control;
    private String hint;
    private String error;

    public Field(String label, Node control) {
        this.control = control;
        setSpacing(4);
        getStyleClass().add("field");
        this.label = new FormLabel(label).cls("field-label").forControl(focusTarget(control));
        note.setWrapText(true);
        note.setMinHeight(USE_PREF_SIZE);
        note.setMnemonicParsing(false);
        getChildren().addAll(this.label, control);
        setFillWidth(true);
    }

    private static Node focusTarget(Node control) {
        if (control instanceof UnitField.Box box) {
            return box.input();
        }
        return control;
    }

    public Field label(String text) {
        label.setText(text);
        return this;
    }

    /** A graphic after the label's words (an info icon with a tooltip). */
    public Field labelGraphic(Node graphic) {
        label.setGraphic(graphic);
        label.setContentDisplay(javafx.scene.control.ContentDisplay.RIGHT);
        return this;
    }

    /** Words under the control. An error takes their place while there is one. */
    public Field hint(String text) {
        hint = text;
        refresh();
        return this;
    }

    /** What is wrong with the value, under the control in red; null or empty for nothing. */
    public Field error(String text) {
        error = text;
        refresh();
        return this;
    }

    public String error() {
        return error;
    }

    public Node control() {
        return control;
    }

    private void refresh() {
        boolean isError = error != null && !error.isEmpty();
        String text = isError ? error : hint;
        getChildren().remove(note);
        if (text != null && !text.isEmpty()) {
            note.setText(text);
            note.getStyleClass().setAll("label", isError ? "field-error" : "field-hint");
            getChildren().add(note);
        }
    }

    public Field cls(String classes) {
        Ui.cls(this, classes);
        return this;
    }
}
