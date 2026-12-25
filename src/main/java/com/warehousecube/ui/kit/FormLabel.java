package com.warehousecube.ui.kit;

import javafx.scene.Node;
import javafx.scene.control.Label;

/** The label of a control: medium weight, and a click on it goes to its control. */
public class FormLabel extends Label {
    public FormLabel(String text) {
        super(text);
        getStyleClass().add("form-label");
        setMnemonicParsing(false);
    }

    /** The control this label names: clicking the label gives it the focus, and a check box or switch is switched. */
    public FormLabel forControl(Node control) {
        setLabelFor(control);
        setOnMouseClicked(e -> {
            if (control.isDisabled()) {
                return;
            }
            control.requestFocus();
            if (control instanceof javafx.scene.control.CheckBox c) {
                c.fire();
            } else if (control instanceof Switch s) {
                s.toggle();
            }
        });
        return this;
    }

    public FormLabel cls(String classes) {
        Ui.cls(this, classes);
        return this;
    }
}
