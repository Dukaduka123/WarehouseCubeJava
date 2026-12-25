package com.warehousecube.ui.wh;

import com.warehousecube.ui.kit.Tid;
import com.warehousecube.ui.kit.Ui;
import javafx.scene.Node;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.VBox;

/**
 * The column at the left of a pallet section: a card 352 pixels wide with a hairline at its
 * right, that scrolls when its content is higher than the page. It is filled with
 * {@link Block}s.
 */
public class Side extends ScrollPane {
    /** The usual width: 22 rem. */
    public static final double WIDTH = 352;
    private final VBox column = new VBox();

    public Side(Node... children) {
        Wh.styled(this);
        getStyleClass().add("wh-side");
        column.getChildren().addAll(children);
        column.setFillWidth(true);
        setContent(column);
        setFitToWidth(true);
        setHbarPolicy(ScrollBarPolicy.NEVER);
        setMinHeight(0);
        width(WIDTH);
    }

    /** Another width in pixels (23 rem is 368, 21 rem is 336). */
    public Side width(double px) {
        Ui.fixed(this, px, -1);
        return this;
    }

    /** The column the blocks stand in. */
    public VBox column() {
        return column;
    }

    public Side add(Node... children) {
        column.getChildren().addAll(children);
        return this;
    }

    public Side cls(String classes) {
        Ui.cls(this, classes);
        return this;
    }

    public Side tid(String id) {
        Tid.set(this, id);
        return this;
    }
}
