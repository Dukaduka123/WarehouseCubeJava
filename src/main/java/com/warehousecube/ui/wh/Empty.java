package com.warehousecube.ui.wh;

import com.warehousecube.ui.kit.Tid;
import com.warehousecube.ui.kit.Ui;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.text.TextAlignment;

/**
 * What a section shows when there is nothing to show yet: a heading and, under it, grey words
 * and buttons, in the middle of the room it is given and at most 448 pixels wide.
 */
public class Empty extends StackPane {
    private final VBox column = new VBox(8);
    private final VBox body = new VBox(8);

    public Empty(String title, Node... children) {
        Wh.styled(this);
        getStyleClass().add("wh-empty");
        setPadding(new Insets(32));
        setMinSize(0, 0);
        HBox.setHgrow(this, Priority.ALWAYS);
        VBox.setVgrow(this, Priority.ALWAYS);
        Label heading = Ui.text(title, "text-base font-medium");
        heading.setWrapText(true);
        heading.setTextAlignment(TextAlignment.CENTER);
        body.setAlignment(Pos.TOP_CENTER);
        body.getStyleClass().addAll("text-muted-foreground");
        column.setAlignment(Pos.TOP_CENTER);
        column.setMaxWidth(448);
        column.setMaxHeight(USE_PREF_SIZE);
        column.getChildren().addAll(heading, body);
        getChildren().add(column);
        add(children);
    }

    /** A paragraph of grey words, centred. */
    public Empty words(String text) {
        Label l = Ui.wrapped(text, "text-sm");
        l.setTextAlignment(TextAlignment.CENTER);
        l.setAlignment(Pos.CENTER);
        body.getChildren().add(l);
        return this;
    }

    /** A row of buttons, centred, 8 pixels apart. */
    public Empty buttons(Node... buttons) {
        HBox row = new HBox(8, buttons);
        row.setAlignment(Pos.CENTER);
        body.getChildren().add(row);
        return this;
    }

    /** Anything else under the heading. */
    public Empty add(Node... children) {
        body.getChildren().addAll(children);
        return this;
    }

    public Empty tid(String id) {
        Tid.set(this, id);
        return this;
    }
}
