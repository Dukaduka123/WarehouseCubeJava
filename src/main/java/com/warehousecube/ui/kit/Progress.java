package com.warehousecube.ui.kit;

import javafx.scene.layout.Region;
import javafx.scene.shape.Rectangle;

/** How far a piece of work has come: a thin bar of 4 pixels, filled from the left. */
public class Progress extends Region {
    private final Region bar = new Region();
    private final Rectangle clip = new Rectangle();
    private double value;

    public Progress() {
        this(0);
    }

    /** A bar for a value from 0 to 100. */
    public Progress(double value) {
        getStyleClass().add("progress");
        bar.getStyleClass().add("progress-indicator-bar");
        bar.setManaged(false);
        getChildren().add(bar);
        setClip(clip);
        setMinHeight(4);
        setPrefHeight(4);
        setMaxHeight(4);
        setMinWidth(0);
        setMaxWidth(Double.MAX_VALUE);
        value(value);
    }

    /** The value from 0 to 100. */
    public Progress value(double v) {
        value = Math.max(0, Math.min(100, v));
        setAccessibleText(Math.round(value) + "%");
        requestLayout();
        return this;
    }

    public double value() {
        return value;
    }

    public Progress tid(String id) {
        Tid.set(this, id);
        return this;
    }

    @Override
    protected void layoutChildren() {
        double w = getWidth();
        double h = getHeight();
        clip.setWidth(w);
        clip.setHeight(h);
        clip.setArcWidth(h);
        clip.setArcHeight(h);
        bar.resizeRelocate(0, 0, w * value / 100.0, h);
    }

    @Override
    protected double computePrefWidth(double height) {
        return 40;
    }
}
