package com.warehousecube.ui.wh;

import com.warehousecube.ui.kit.Tid;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

/**
 * The whole area of a pallet section: a row on the page colour that takes all the room it is
 * given. Its children stand side by side, as high as the page: a {@link Side} keeps its own
 * width, anything made to grow ({@code Ui.grow}) takes the rest.
 */
public class Page extends HBox {
    public Page(String testId, Node... children) {
        Wh.styled(this);
        getStyleClass().add("wh-page");
        setAlignment(Pos.TOP_LEFT);
        setFillHeight(true);
        setMinSize(0, 0);
        HBox.setHgrow(this, Priority.ALWAYS);
        VBox.setVgrow(this, Priority.ALWAYS);
        setMaxSize(Double.MAX_VALUE, Double.MAX_VALUE);
        Tid.set(this, testId);
        getChildren().addAll(children);
    }

    /** Replace what the page shows. */
    public Page content(Node... children) {
        getChildren().setAll(children);
        return this;
    }
}
