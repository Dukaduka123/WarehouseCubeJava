package com.warehousecube.ui.kit;

import javafx.scene.layout.Region;

/** A hairline between things: across (1 pixel high, as wide as there is room) or down. */
public class Sep extends Region {
    public Sep() {
        this(false);
    }

    public Sep(boolean vertical) {
        getStyleClass().add("sep");
        if (vertical) {
            setMinWidth(1);
            setPrefWidth(1);
            setMaxWidth(1);
            setMaxHeight(Double.MAX_VALUE);
        } else {
            setMinHeight(1);
            setPrefHeight(1);
            setMaxHeight(1);
            setMaxWidth(Double.MAX_VALUE);
        }
    }

    /** A hairline down of a fixed height. */
    public static Sep vertical(double height) {
        Sep s = new Sep(true);
        s.setMinHeight(height);
        s.setPrefHeight(height);
        s.setMaxHeight(height);
        return s;
    }
}
