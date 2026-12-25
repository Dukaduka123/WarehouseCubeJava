package com.warehousecube.ui.wh;

import javafx.geometry.Orientation;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.Region;

/** A list that is as high as its content up to a limit and scrolls beyond it. */
public class YScroll extends ScrollPane {
    private final Region content;
    private double limit;

    public YScroll(Region content, double limit) {
        this.content = content;
        this.limit = limit;
        Wh.styled(this);
        getStyleClass().add("wh-yscroll");
        setContent(content);
        setFitToWidth(true);
        setHbarPolicy(ScrollBarPolicy.NEVER);
        setMinWidth(0);
    }

    /** Another limit in pixels. */
    public YScroll limit(double px) {
        if (limit != px) {
            limit = px;
            requestLayout();
        }
        return this;
    }

    /** The limit is this part of the window's height ("38% of the window"). */
    public YScroll limitOfWindow(double part) {
        sceneProperty().addListener((o, was, scene) -> {
            if (scene != null) {
                scene.heightProperty().addListener((h, a, b) -> limit(b.doubleValue() * part));
                limit(scene.getHeight() * part);
            }
        });
        if (getScene() != null) {
            limit(getScene().getHeight() * part);
        }
        return this;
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
        double inner = width < 0 ? -1 : Math.max(0, width - snappedLeftInset() - snappedRightInset());
        return Math.min(limit, content.prefHeight(inner) + snappedTopInset() + snappedBottomInset());
    }
}
