package com.warehousecube.ui.wh;

import com.warehousecube.ui.kit.Ui;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;

/**
 * One row of a table: its children stand side by side, the first in the first column of a
 * {@link TrackSet}, the second in the second and so on, each as wide as its column and as high
 * as the row. Header and rows that share a track set line up.
 */
public class GridRow extends Pane {
    private final TrackSet tracks;
    private final double height;

    public GridRow(TrackSet tracks, double height) {
        this.tracks = tracks;
        this.height = height;
        getStyleClass().add("grid-row");
        setMinHeight(height);
        setPrefHeight(height);
        setMaxHeight(height);
    }

    public TrackSet tracks() {
        return tracks;
    }

    @Override
    protected double computeMinWidth(double h) {
        return tracks.minWidth();
    }

    @Override
    protected double computePrefWidth(double h) {
        return tracks.minWidth();
    }

    @Override
    protected double computePrefHeight(double w) {
        return height;
    }

    @Override
    protected void layoutChildren() {
        double[] widths = tracks.widths(getWidth());
        double h = getHeight() - snappedBottomInset() - snappedTopInset();
        double x = 0;
        int column = 0;
        for (Node child : getChildren()) {
            if (!child.isManaged()) {
                continue;
            }
            double w = column < widths.length ? widths[column] : 0;
            double left = snapPositionX(x);
            double right = snapPositionX(x + w);
            child.resizeRelocate(left, snappedTopInset(), Math.max(0, right - left), h);
            x += w;
            column++;
        }
    }

    /**
     * A cell: something placed in its column with a padding at its left and right. Content
     * that is narrower than the column stands where {@code at} says; content that is wider is
     * cut down to the column (a label then ends in an ellipsis).
     */
    public static StackPane cell(Node content, Pos at, double padding) {
        StackPane cell = new StackPane();
        cell.setAlignment(at);
        cell.setPadding(new Insets(0, padding, 0, padding));
        cell.setMinWidth(0);
        if (content != null) {
            if (content instanceof Region r) {
                r.setMinWidth(0);
            }
            cell.getChildren().add(content);
        }
        return cell;
    }

    /** A cell whose content is as wide as the column less the padding (an input, a select). */
    public static StackPane fill(Region content, double padding) {
        content.setMaxWidth(Double.MAX_VALUE);
        return cell(content, Pos.CENTER, padding);
    }

    public GridRow cls(String classes) {
        Ui.cls(this, classes);
        return this;
    }
}
