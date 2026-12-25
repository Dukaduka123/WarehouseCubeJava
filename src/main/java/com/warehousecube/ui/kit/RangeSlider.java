package com.warehousecube.ui.kit;

import java.util.Locale;
import java.util.function.Consumer;
import javafx.scene.Node;
import javafx.scene.control.Slider;

/**
 * A slider with one thumb: a thin track, filled with the primary colour up to the thumb.
 * Values snap to the step.
 */
public class RangeSlider extends Slider {
    private double step = 1;
    private boolean quiet;
    private Consumer<Double> commit;

    public RangeSlider() {
        this(0, 100, 0);
    }

    public RangeSlider(double min, double max, double value) {
        super(min, max, value);
        setBlockIncrement(step);
        skinProperty().addListener((o, a, b) -> paint());
        valueProperty().addListener((o, a, b) -> {
            double snapped = snap(b.doubleValue());
            if (snapped != b.doubleValue()) {
                setValue(snapped);
                return;
            }
            paint();
        });
        minProperty().addListener((o, a, b) -> paint());
        maxProperty().addListener((o, a, b) -> paint());
        valueChangingProperty().addListener((o, was, changing) -> {
            if (!changing && commit != null) {
                commit.accept(getValue());
            }
        });
    }

    private double snap(double v) {
        if (step <= 0) {
            return v;
        }
        double s = getMin() + Math.round((v - getMin()) / step) * step;
        return Math.max(getMin(), Math.min(getMax(), s));
    }

    private void paint() {
        Node track = lookup(".track");
        if (track == null) {
            return;
        }
        double span = getMax() - getMin();
        double pct = span > 0 ? (getValue() - getMin()) / span * 100 : 0;
        String p = String.format(Locale.ROOT, "%.2f%%", Math.max(0, Math.min(100, pct)));
        track.setStyle("-fx-background-color: linear-gradient(to right, -color-primary " + p + ", -color-muted " + p + ");");
    }

    /** The distance between two values the slider can take. */
    public RangeSlider step(double s) {
        step = s;
        setBlockIncrement(s);
        return this;
    }

    public RangeSlider range(double min, double max) {
        setMin(min);
        setMax(max);
        return this;
    }

    /** Set the value without telling the listener of {@link #onChange}. */
    public RangeSlider value(double v) {
        quiet = true;
        try {
            setValue(v);
        } finally {
            quiet = false;
        }
        return this;
    }

    /** Be told every value while the user drags or uses the keys. */
    public RangeSlider onChange(Consumer<Double> listener) {
        valueProperty().addListener((o, a, b) -> {
            if (!quiet && snap(b.doubleValue()) == b.doubleValue()) {
                listener.accept(b.doubleValue());
            }
        });
        return this;
    }

    /** Be told the value when the user lets go of the thumb. */
    public RangeSlider onCommit(Consumer<Double> listener) {
        commit = listener;
        return this;
    }

    public RangeSlider tid(String id) {
        Tid.set(this, id);
        return this;
    }

    public RangeSlider label(String text) {
        setAccessibleText(text);
        return this;
    }
}
