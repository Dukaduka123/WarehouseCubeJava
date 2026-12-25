package com.warehousecube.ui.truck;

import com.warehousecube.ui.kit.Tid;
import com.warehousecube.ui.kit.Ui;
import com.warehousecube.ui.lib.Format;
import java.util.ArrayList;
import java.util.List;
import javafx.beans.binding.Bindings;
import javafx.beans.binding.DoubleBinding;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.Region;

/**
 * The table of the freight that was left behind. It is at least 480 wide and at most 256
 * high and scrolls both ways inside its frame; the heading stays in view. Columns whose
 * content does not wrap are as wide as their widest cell; the description and the reason
 * share what is left and wrap.
 */
final class UnplacedTable extends ScrollPane {
    private static final double MIN_WIDTH = 480;
    private static final double MAX_HEIGHT = 256;
    private static final String[] TITLES = {"SKU", "Description", "Qty left", "Size", "Weight", "Why"};
    private static final boolean[] WRAPS = {false, true, false, false, false, true};
    private static final boolean[] RIGHT = {false, false, true, false, true, false};

    private final Grid grid;

    UnplacedTable(List<ResultsModel.UnplacedRow> rows) {
        grid = new Grid(rows);
        setContent(grid);
        setFitToWidth(true);
        setFocusTraversable(false);
        setMinHeight(0);
        setMaxHeight(MAX_HEIGHT);
        getStyleClass().add("unplaced-table");
        // the heading rides along with the vertical scrolling, so it stays at the top of what is seen
        DoubleBinding offset = Bindings.createDoubleBinding(
                () -> Math.max(0, getVvalue() * (grid.getHeight() - getViewportBounds().getHeight())),
                vvalueProperty(), grid.heightProperty(), viewportBoundsProperty());
        for (Node n : grid.heading) {
            n.translateYProperty().bind(offset);
        }
    }

    @Override
    protected double computePrefHeight(double width) {
        double w = Math.max(MIN_WIDTH, (width > 0 ? width : getWidth()) - 2);
        // room for the bar that scrolls sideways, which is there whenever the frame is narrower than the table
        return Math.min(MAX_HEIGHT, Math.ceil(grid.prefHeight(w)) + 2 + 10);
    }

    private static final class Grid extends Region {
        final List<Node> heading = new ArrayList<>();
        private final Region headBackground = new Region();
        private final List<Label[]> lines = new ArrayList<>();
        private final List<Region> rules = new ArrayList<>();
        private final List<Region> marks = new ArrayList<>();

        Grid(List<ResultsModel.UnplacedRow> rows) {
            for (ResultsModel.UnplacedRow row : rows) {
                String[] texts = {ResultsModel.skuText(row), row.description(), Format.count(row.count()), row.dims(), row.weight(),
                    row.reason() == null ? "" : row.reason()};
                Label[] cells = new Label[TITLES.length];
                for (int c = 0; c < cells.length; c++) {
                    cells[c] = cell(texts[c], c == 0 ? "text-xs font-medium" : c == 1 || c == 5 ? "text-xs" : "text-xs tnum", c);
                }
                Region rule = new Region();
                rule.getStyleClass().add("unplaced-line");
                Region mark = Tid.set(new Region(), "unplaced-row");
                mark.setMouseTransparent(true);
                Bits.data(mark, "text", String.join(" | ", texts));
                lines.add(cells);
                rules.add(rule);
                marks.add(mark);
                getChildren().add(mark);
                getChildren().addAll(cells);
                getChildren().add(rule);
            }
            headBackground.getStyleClass().add("unplaced-head");
            Label[] titles = new Label[TITLES.length];
            heading.add(headBackground);
            for (int c = 0; c < titles.length; c++) {
                titles[c] = cell(TITLES[c], "text-xs font-medium text-muted-foreground", c);
                titles[c].setWrapText(false);
                heading.add(titles[c]);
            }
            lines.add(0, titles);
            // the heading is drawn over the rows it passes while they scroll
            getChildren().addAll(heading);
        }

        private static Label cell(String text, String classes, int column) {
            Label l = Ui.text(text, classes);
            l.setPadding(new Insets(6, 8, 6, 8));
            l.setWrapText(WRAPS[column]);
            l.setAlignment(RIGHT[column] ? Pos.TOP_RIGHT : Pos.TOP_LEFT);
            l.setManaged(false);
            return l;
        }

        /** How wide each column is when the table is this wide. */
        private double[] widths(double total) {
            double[] natural = new double[TITLES.length];
            for (Label[] line : lines) {
                for (int c = 0; c < line.length; c++) {
                    boolean wraps = line[c].isWrapText();
                    line[c].setWrapText(false);
                    natural[c] = Math.max(natural[c], Math.ceil(line[c].prefWidth(-1)));
                    line[c].setWrapText(wraps);
                }
            }
            double fixed = 0;
            double flexible = 0;
            for (int c = 0; c < natural.length; c++) {
                if (WRAPS[c]) {
                    flexible += natural[c];
                } else {
                    fixed += natural[c];
                }
            }
            double[] out = natural.clone();
            double rest = Math.max(0, total - fixed);
            for (int c = 0; c < out.length; c++) {
                if (WRAPS[c]) {
                    out[c] = flexible <= 0 ? rest / 2 : rest * natural[c] / flexible;
                }
            }
            // neither wrapping column gets narrower than its heading or than a few words
            double least1 = Math.max(72, Math.ceil(lines.get(0)[1].prefWidth(-1)));
            double least5 = Math.max(72, Math.ceil(lines.get(0)[5].prefWidth(-1)));
            if (out[1] < least1 && out[5] > least5) {
                out[5] = Math.max(least5, out[5] - (least1 - out[1]));
                out[1] = least1;
            } else if (out[5] < least5 && out[1] > least1) {
                out[1] = Math.max(least1, out[1] - (least5 - out[5]));
                out[5] = least5;
            }
            return out;
        }

        private double rowHeight(Label[] line, double[] widths) {
            double h = 0;
            for (int c = 0; c < line.length; c++) {
                h = Math.max(h, line[c].prefHeight(widths[c]));
            }
            return Math.ceil(h);
        }

        @Override
        protected double computeMinWidth(double height) {
            return MIN_WIDTH;
        }

        @Override
        protected double computePrefWidth(double height) {
            return MIN_WIDTH;
        }

        @Override
        public javafx.geometry.Orientation getContentBias() {
            return javafx.geometry.Orientation.HORIZONTAL;
        }

        @Override
        protected double computePrefHeight(double width) {
            double[] widths = widths(Math.max(MIN_WIDTH, width));
            double h = 0;
            for (int r = 0; r < lines.size(); r++) {
                h += rowHeight(lines.get(r), widths) + (r > 0 ? 1 : 0);
            }
            return h;
        }

        @Override
        protected double computeMinHeight(double width) {
            return computePrefHeight(width);
        }

        @Override
        protected void layoutChildren() {
            double total = Math.max(MIN_WIDTH, getWidth());
            double[] widths = widths(total);
            double y = 0;
            for (int r = 0; r < lines.size(); r++) {
                Label[] line = lines.get(r);
                if (r > 0) {
                    rules.get(r - 1).resizeRelocate(0, y, total, 1);
                    y += 1;
                }
                double h = rowHeight(line, widths);
                double x = 0;
                for (int c = 0; c < line.length; c++) {
                    line[c].resizeRelocate(x, y, widths[c], h);
                    x += widths[c];
                }
                if (r == 0) {
                    headBackground.resizeRelocate(0, y, total, h);
                } else {
                    marks.get(r - 1).resizeRelocate(0, y, total, h);
                }
                y += h;
            }
        }
    }
}
