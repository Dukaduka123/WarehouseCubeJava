package com.warehousecube.ui.wh;

import java.util.ArrayList;
import java.util.List;
import javafx.geometry.HPos;
import javafx.geometry.VPos;
import javafx.scene.Node;
import javafx.scene.layout.Pane;

/**
 * A row of controls that wraps to further lines when it is too narrow: a toolbar. The
 * children stand one after the other with a gap; one of them may be pushed to the right end
 * of its line ({@link #pushRight}), as the group of buttons of a toolbar is. Children are
 * centred on their line unless {@link #alignBottom} is asked for.
 */
public class FlowRow extends Pane {
    private final double hgap;
    private final double vgap;
    private Node pushed;
    private boolean bottom;

    /** Gaps in pixels: between children on a line, and between lines. */
    public FlowRow(double hgap, double vgap, Node... children) {
        this.hgap = hgap;
        this.vgap = vgap;
        getChildren().addAll(children);
        setMinWidth(0);
    }

    public FlowRow(double gap, Node... children) {
        this(gap, gap, children);
    }

    /** Push this child (and what follows it on its line) to the right end of the line. */
    public FlowRow pushRight(Node child) {
        pushed = child;
        requestLayout();
        return this;
    }

    /** Stand the children on the bottom of their line instead of centring them. */
    public FlowRow alignBottom() {
        bottom = true;
        requestLayout();
        return this;
    }

    private List<List<Node>> lines(double width) {
        List<List<Node>> lines = new ArrayList<>();
        List<Node> line = new ArrayList<>();
        double x = 0;
        for (Node child : getManagedChildren()) {
            double w = snapSizeX(child.prefWidth(-1));
            if (!line.isEmpty() && x + hgap + w > width + 0.5) {
                lines.add(line);
                line = new ArrayList<>();
                x = 0;
            }
            x += (line.isEmpty() ? 0 : hgap) + w;
            line.add(child);
        }
        if (!line.isEmpty()) {
            lines.add(line);
        }
        return lines;
    }

    private static double lineHeight(List<Node> line) {
        double h = 0;
        for (Node n : line) {
            h = Math.max(h, n.prefHeight(-1));
        }
        return h;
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
        double w = 0;
        for (Node child : getManagedChildren()) {
            w += (w > 0 ? hgap : 0) + snapSizeX(child.prefWidth(-1));
        }
        return w + snappedLeftInset() + snappedRightInset();
    }

    @Override
    protected double computeMinHeight(double width) {
        return computePrefHeight(width);
    }

    @Override
    protected double computePrefHeight(double width) {
        double inner = width < 0 ? Double.MAX_VALUE : width - snappedLeftInset() - snappedRightInset();
        double h = 0;
        for (List<Node> line : lines(inner)) {
            h += (h > 0 ? vgap : 0) + lineHeight(line);
        }
        return h + snappedTopInset() + snappedBottomInset();
    }

    @Override
    protected void layoutChildren() {
        double left = snappedLeftInset();
        double inner = getWidth() - left - snappedRightInset();
        double y = snappedTopInset();
        for (List<Node> line : lines(inner)) {
            double h = lineHeight(line);
            double used = 0;
            for (Node n : line) {
                used += (used > 0 ? hgap : 0) + snapSizeX(n.prefWidth(-1));
            }
            double x = left;
            for (Node n : line) {
                double w = Math.min(snapSizeX(n.prefWidth(-1)), inner);
                if (n == pushed) {
                    x += Math.max(0, inner - used);
                }
                layoutInArea(n, x, y, w, h, 0, HPos.LEFT, bottom ? VPos.BOTTOM : VPos.CENTER);
                x += w + hgap;
            }
            y += h + vgap;
        }
    }
}
