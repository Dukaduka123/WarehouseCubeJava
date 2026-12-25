package com.warehousecube.ui.wh;

import javafx.geometry.Orientation;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.Region;

/**
 * Something that scrolls sideways when it is wider than its room and is otherwise as wide as
 * the room: a table in a narrow column. It is as high as its content.
 */
public class XScroll extends ScrollPane {
    private static final double BAR = 10;
    private final Region content;

    public XScroll(Region content) {
        this.content = content;
        Wh.styled(this);
        getStyleClass().add("wh-xscroll");
        setContent(content);
        setFitToWidth(true);
        setFitToHeight(false);
        setVbarPolicy(ScrollBarPolicy.NEVER);
        setHbarPolicy(ScrollBarPolicy.AS_NEEDED);
        setMinWidth(0);
        setMaxWidth(Double.MAX_VALUE);
    }

    @Override
    public Orientation getContentBias() {
        return Orientation.HORIZONTAL;
    }

    @Override
    protected double computeMinHeight(double width) {
        return computePrefHeight(width);
    }

    @Override
    protected double computeMaxHeight(double width) {
        return computePrefHeight(width);
    }

    @Override
    protected double computePrefHeight(double width) {
        double inner = width - snappedLeftInset() - snappedRightInset();
        double least = content.minWidth(-1);
        double w = width < 0 ? content.prefWidth(-1) : Math.max(inner, least);
        double h = content.prefHeight(w) + snappedTopInset() + snappedBottomInset();
        return width >= 0 && least > inner + 0.5 ? h + BAR : h;
    }
}
