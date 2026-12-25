package com.warehousecube.ui.wh;

import java.util.List;
import java.util.TreeMap;
import javafx.scene.Node;
import javafx.scene.layout.Pane;

/**
 * Cards in columns of equal width, as many columns as the window is wide for: a row of
 * {@link Stat}s. The number of columns follows the width of the window, not of the grid.
 *
 * <pre>{@code new CardGrid(8, 2).from(768, 3).from(1280, 6)   // two columns, three from 768 pixels, six from 1280}</pre>
 */
public class CardGrid extends Pane {
    private final double gap;
    private final TreeMap<Double, Integer> steps = new TreeMap<>();

    /** A grid with this gap in pixels and this many columns in the narrowest window. */
    public CardGrid(double gap, int columns, Node... children) {
        this.gap = gap;
        steps.put(0.0, columns);
        getChildren().addAll(children);
        setMinWidth(0);
        sceneProperty().addListener((o, was, scene) -> {
            if (scene != null) {
                scene.widthProperty().addListener((w, a, b) -> requestLayout());
            }
        });
    }

    /** From this width of the window on, this many columns. */
    public CardGrid from(double windowWidth, int columns) {
        steps.put(windowWidth, columns);
        requestLayout();
        return this;
    }

    /** The number of columns for a window of the given width. */
    public int columnsFor(double windowWidth) {
        return steps.floorEntry(Math.max(0, windowWidth)).getValue();
    }

    private int columns() {
        return columnsFor(getScene() == null ? 0 : getScene().getWidth());
    }

    @Override
    public javafx.geometry.Orientation getContentBias() {
        return javafx.geometry.Orientation.HORIZONTAL;
    }

    @Override
    protected double computeMinWidth(double height) {
        return 0;
    }

    @Override
    protected double computePrefWidth(double height) {
        int n = columns();
        double widest = 0;
        for (Node c : getManagedChildren()) {
            widest = Math.max(widest, c.prefWidth(-1));
        }
        return n * widest + (n - 1) * gap;
    }

    private double rowHeight(List<Node> children, int from, int n, double cell) {
        double h = 0;
        for (int i = from; i < Math.min(children.size(), from + n); i++) {
            h = Math.max(h, children.get(i).prefHeight(cell));
        }
        return h;
    }

    @Override
    protected double computeMinHeight(double width) {
        return computePrefHeight(width);
    }

    @Override
    protected double computePrefHeight(double width) {
        int n = columns();
        List<Node> children = getManagedChildren();
        double cell = width < 0 ? -1 : (width - (n - 1) * gap) / n;
        double h = 0;
        for (int i = 0; i < children.size(); i += n) {
            h += (i > 0 ? gap : 0) + rowHeight(children, i, n, cell);
        }
        return h;
    }

    @Override
    protected void layoutChildren() {
        int n = columns();
        List<Node> children = getManagedChildren();
        double cell = (getWidth() - (n - 1) * gap) / n;
        double y = 0;
        for (int i = 0; i < children.size(); i += n) {
            double h = rowHeight(children, i, n, cell);
            for (int k = 0; k < n && i + k < children.size(); k++) {
                double x = snapPositionX(k * (cell + gap));
                double right = snapPositionX(k * (cell + gap) + cell);
                children.get(i + k).resizeRelocate(x, snapPositionY(y), right - x, h);
            }
            y += h + gap;
        }
    }
}
