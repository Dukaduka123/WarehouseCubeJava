package com.warehousecube.ui.wh;

import com.warehousecube.ui.kit.Tid;
import com.warehousecube.ui.kit.Ui;
import java.util.ArrayList;
import java.util.List;
import javafx.geometry.Orientation;
import javafx.scene.Node;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Region;

/**
 * A small table whose columns are as wide as what is in them, the way a table of a page
 * sizes itself: room that is left over is shared in proportion to those widths, and when the
 * room is short the columns that may wrap give way first. Every row is a node of its own, so
 * a row can be pressed, coloured and found. For tables of a few dozen rows; long lists use
 * {@link RowList}.
 */
public class AutoTable extends Pane {
    /** How a column behaves. */
    public static final class Col {
        private boolean right;
        private double cap = -1;
        private double shrinkTo = -1;

        /** Content at the right edge of the column (numbers). */
        public Col right() {
            right = true;
            return this;
        }

        /** Never wider than this: longer content is cut off. */
        public Col cap(double px) {
            cap = px;
            return this;
        }

        /** When the room is short the column may become as narrow as this; its content wraps or is cut off. */
        public Col shrinkTo(double px) {
            shrinkTo = px;
            return this;
        }
    }

    public static Col col() {
        return new Col();
    }

    /** One row: its cells stand in the table's columns. */
    public final class Row extends Pane {
        private final List<Node> cells = new ArrayList<>();
        private final boolean spanning;

        private Row(boolean spanning, Node... content) {
            this.spanning = spanning;
            getStyleClass().add("wh-table-row");
            for (Node n : content) {
                Node cell = n == null ? new Region() : n;
                cells.add(cell);
                getChildren().add(cell);
            }
        }

        public Row cls(String classes) {
            Ui.cls(this, classes);
            return this;
        }

        public Row tid(String id) {
            Tid.set(this, id);
            return this;
        }

        private double inner(double[] widths, int i) {
            double w = spanning ? sum(widths) : i < widths.length ? widths[i] : 0;
            return Math.max(0, w - 2 * padX);
        }

        private double height(double[] widths) {
            double h = 0;
            for (int i = 0; i < cells.size(); i++) {
                h = Math.max(h, cells.get(i).prefHeight(Math.min(inner(widths, i), natural(cells.get(i)))));
            }
            return snapSizeY(h + 2 * (spanning ? spanPadY : padY) + snappedTopInset() + snappedBottomInset());
        }

        private double natural(Node cell) {
            return Math.ceil(cell.prefWidth(-1));
        }

        @Override
        protected void layoutChildren() {
            double[] widths = resolve(getWidth());
            double top = snappedTopInset() + (spanning ? spanPadY : padY);
            double room = getHeight() - snappedTopInset() - snappedBottomInset() - 2 * (spanning ? spanPadY : padY);
            double x = 0;
            for (int i = 0; i < cells.size(); i++) {
                Node cell = cells.get(i);
                double column = spanning ? sum(widths) : i < widths.length ? widths[i] : 0;
                double inner = Math.max(0, column - 2 * padX);
                double w = Math.min(inner, natural(cell));
                if (cell instanceof Region r && r.getMaxWidth() == Double.MAX_VALUE) {
                    w = inner;
                }
                double h = Math.min(room, cell.prefHeight(w));
                boolean right = !spanning && i < columns.size() && columns.get(i).right;
                double cx = spanning ? x + padX + (inner - w) / 2 : right ? x + padX + inner - w : x + padX;
                double cy = alignTop || header(this) ? top : top + (room - h) / 2;
                cell.resizeRelocate(snapPositionX(cx), snapPositionY(cy), w, h);
                x += column;
            }
        }
    }

    private final List<Col> columns = new ArrayList<>();
    private final double padX;
    private final double padY;
    private double spanPadY = 16;
    private boolean alignTop;
    private Row head;

    /** A table whose cells have this padding at the sides and above and below. */
    public AutoTable(double padX, double padY) {
        this.padX = padX;
        this.padY = padY;
        Wh.styled(this);
        getStyleClass().add("wh-table");
        setMinHeight(USE_PREF_SIZE);
    }

    public AutoTable columns(Col... cols) {
        columns.clear();
        columns.addAll(List.of(cols));
        requestLayout();
        return this;
    }

    /** Cells stand at the top of their row instead of in its middle. */
    public AutoTable alignTop() {
        alignTop = true;
        return this;
    }

    /** The header row; it is the first row and has the class {@code wh-table-head}. */
    public Row head(Node... cells) {
        head = new Row(false, cells);
        head.getStyleClass().add("wh-table-head");
        getChildren().add(0, head);
        return head;
    }

    private boolean header(Row row) {
        return row == head;
    }

    public Row row(Node... cells) {
        Row row = new Row(false, cells);
        getChildren().add(row);
        return row;
    }

    /** A row of one cell across the whole table, in its middle. */
    public Row spanning(Node cell, double padY) {
        spanPadY = padY;
        Row row = new Row(true, cell);
        getChildren().add(row);
        return row;
    }

    /** Take every row but the header away. */
    public AutoTable clearRows() {
        getChildren().removeIf(n -> n != head);
        return this;
    }

    /** The rows under the header. */
    public List<Row> rows() {
        List<Row> out = new ArrayList<>();
        for (Node n : getChildren()) {
            if (n != head && n instanceof Row r) {
                out.add(r);
            }
        }
        return out;
    }

    public AutoTable tid(String id) {
        Tid.set(this, id);
        return this;
    }

    public AutoTable cls(String classes) {
        Ui.cls(this, classes);
        return this;
    }

    // ------------------------------------------------------------------ the arithmetic

    private static double sum(double[] v) {
        double s = 0;
        for (double d : v) {
            s += d;
        }
        return s;
    }

    private double[] natural() {
        double[] natural = new double[columns.size()];
        for (Node n : getChildren()) {
            if (n instanceof Row row && !row.spanning) {
                for (int i = 0; i < Math.min(natural.length, row.cells.size()); i++) {
                    natural[i] = Math.max(natural[i], row.natural(row.cells.get(i)) + 2 * padX);
                }
            }
        }
        for (int i = 0; i < natural.length; i++) {
            Col c = columns.get(i);
            if (c.cap >= 0) {
                natural[i] = Math.min(natural[i], c.cap + 2 * padX);
            }
        }
        return natural;
    }

    private double least(double[] natural, int i) {
        Col c = columns.get(i);
        return c.shrinkTo >= 0 ? Math.min(natural[i], c.shrinkTo + 2 * padX) : natural[i];
    }

    /** The widths of the columns in a table of the given width. */
    public double[] resolve(double width) {
        double[] natural = natural();
        return share(natural, leasts(natural), width);
    }

    private double[] leasts(double[] natural) {
        double[] least = new double[natural.length];
        for (int i = 0; i < natural.length; i++) {
            least[i] = least(natural, i);
        }
        return least;
    }

    /**
     * Share a width among columns: each gets what its content needs and a part of what is left
     * over in proportion to that; when the width is short, the columns that may be narrower
     * than their content give way in proportion to what they can give, never below their least.
     */
    public static double[] share(double[] natural, double[] least, double width) {
        double total = sum(natural);
        double[] out = new double[natural.length];
        if (natural.length == 0) {
            return out;
        }
        if (width >= total) {
            double extra = width - total;
            for (int i = 0; i < out.length; i++) {
                out[i] = natural[i] + (total > 0 ? extra * natural[i] / total : extra / out.length);
            }
            return out;
        }
        double give = 0;
        for (int i = 0; i < out.length; i++) {
            give += natural[i] - least[i];
        }
        double missing = Math.min(total - width, give);
        for (int i = 0; i < out.length; i++) {
            out[i] = natural[i] - (give > 0 ? missing * (natural[i] - least[i]) / give : 0);
        }
        return out;
    }

    @Override
    public Orientation getContentBias() {
        return Orientation.HORIZONTAL;
    }

    @Override
    protected double computeMinWidth(double height) {
        return Math.ceil(sum(leasts(natural())));
    }

    @Override
    protected double computePrefWidth(double height) {
        return Math.ceil(sum(natural()));
    }

    @Override
    protected double computePrefHeight(double width) {
        double[] widths = resolve(width < 0 ? computePrefWidth(-1) : width);
        double h = 0;
        for (Node n : getChildren()) {
            if (n instanceof Row row) {
                h += row.height(widths);
            }
        }
        return h;
    }

    @Override
    protected void layoutChildren() {
        double[] widths = resolve(getWidth());
        double y = 0;
        for (Node n : getChildren()) {
            if (n instanceof Row row) {
                double h = row.height(widths);
                row.resizeRelocate(0, y, getWidth(), h);
                y += h;
            }
        }
    }
}
