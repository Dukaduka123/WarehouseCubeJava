package com.warehousecube.ui.kit;

import javafx.animation.KeyFrame;
import javafx.animation.KeyValue;
import javafx.animation.Timeline;
import javafx.beans.property.DoubleProperty;
import javafx.beans.property.SimpleDoubleProperty;
import javafx.scene.layout.Region;
import javafx.scene.shape.Rectangle;
import javafx.util.Duration;

/** A ratio against a limit, as a bar. */
public class Meter extends Region {

    public enum MeterTone { PRIMARY, INFO, SUCCESS, WARNING, DANGER }

    private final Region fill = new Region();
    private final Rectangle clip = new Rectangle();
    private final DoubleProperty shown = new SimpleDoubleProperty(0);
    private MeterTone tone;
    private boolean toneGiven;
    private double value;
    private Timeline running;

    /** A bar of 8 pixels for a value from 0 to 1 (null counts as 0; more than 1 is full). */
    public Meter(Double value) {
        this(value, null, 8);
    }

    public Meter(Double value, MeterTone tone) {
        this(value, tone, 8);
    }

    public Meter(Double value, MeterTone tone, double height) {
        getStyleClass().add("meter");
        fill.getStyleClass().add("meter-fill");
        fill.setManaged(false);
        getChildren().add(fill);
        setClip(clip);
        setMinHeight(height);
        setPrefHeight(height);
        setMaxHeight(height);
        setMaxWidth(Double.MAX_VALUE);
        setMinWidth(0);
        shown.addListener((o, a, b) -> requestLayout());
        toneGiven = tone != null;
        applyTone(tone == null ? MeterTone.INFO : tone);
        this.value = clamp(value);
        shown.set(this.value);
    }

    private static double clamp(Double v) {
        return Math.max(0, Math.min(1, v == null ? 0 : v));
    }

    private void applyTone(MeterTone t) {
        if (tone != null) {
            getStyleClass().remove("meter-" + tone.name().toLowerCase(java.util.Locale.ROOT));
        }
        tone = t;
        getStyleClass().add("meter-" + t.name().toLowerCase(java.util.Locale.ROOT));
    }

    /** A new value: the bar slides to it. */
    public Meter value(Double v) {
        double next = clamp(v);
        if (next == value) {
            return this;
        }
        value = next;
        setAccessibleText(accessibleLabel());
        if (running != null) {
            running.stop();
        }
        if (getScene() == null) {
            shown.set(next);
        } else {
            running = new Timeline(new KeyFrame(Duration.millis(300), new KeyValue(shown, next)));
            running.play();
        }
        return this;
    }

    /** The value on the bar, from 0 to 1. */
    public double value() {
        return value;
    }

    public Meter tone(MeterTone t) {
        toneGiven = t != null;
        applyTone(t == null ? MeterTone.INFO : t);
        return this;
    }

    private String label;

    private String accessibleLabel() {
        return (label == null ? "" : label + " ") + Math.round(value * 100) + "%";
    }

    /** What the bar measures, for screen readers. */
    public Meter label(String text) {
        label = text;
        setAccessibleText(accessibleLabel());
        return this;
    }

    public Meter tid(String id) {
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
        fill.resizeRelocate(0, 0, w * shown.get(), h);
    }

    @Override
    protected double computePrefWidth(double height) {
        return 40;
    }
}
