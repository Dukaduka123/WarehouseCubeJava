package com.warehousecube.ui.wh;

import com.warehousecube.ui.kit.Tid;
import com.warehousecube.ui.kit.Ui;
import javafx.geometry.HPos;
import javafx.geometry.VPos;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;

/**
 * A list of facts in two columns: what it is in grey at the left (at least 112 pixels wide),
 * the value at the right, which takes the rest of the width and wraps.
 *
 * <pre>{@code new Facts().row("Label", "PLT-001").row("Status", new PackingPill("packed"))}</pre>
 */
public class Facts extends GridPane {
    private int rows;

    public Facts() {
        Wh.styled(this);
        getStyleClass().add("wh-facts");
        setHgap(12);
        setVgap(4);
        ColumnConstraints key = new ColumnConstraints();
        key.setMinWidth(112);
        key.setHgrow(Priority.NEVER);
        ColumnConstraints value = new ColumnConstraints();
        value.setHgrow(Priority.ALWAYS);
        value.setMinWidth(0);
        value.setFillWidth(true);
        getColumnConstraints().addAll(key, value);
    }

    public Facts row(String key, String value) {
        Label v = Ui.wrapped(value == null ? "" : value, "text-sm");
        v.setMinWidth(0);
        return row(key, v);
    }

    public Facts row(String key, Node value) {
        Label k = Ui.text(key == null ? "" : key, "text-sm text-muted-foreground");
        k.setMinWidth(Region.USE_PREF_SIZE);
        return row(k, value);
    }

    public Facts row(Node key, Node value) {
        GridPane.setValignment(key, VPos.TOP);
        GridPane.setHalignment(key, HPos.LEFT);
        GridPane.setValignment(value, VPos.TOP);
        GridPane.setHalignment(value, HPos.LEFT);
        add(key, 0, rows);
        add(value, 1, rows);
        rows++;
        return this;
    }

    /** Take every row away. */
    public Facts clear() {
        getChildren().clear();
        rows = 0;
        return this;
    }

    public Facts tid(String id) {
        Tid.set(this, id);
        return this;
    }
}
