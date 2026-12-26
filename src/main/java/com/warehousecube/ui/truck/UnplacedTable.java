package com.warehousecube.ui.truck;

import com.warehousecube.ui.kit.Tid;
import com.warehousecube.ui.kit.Ui;
import com.warehousecube.ui.lib.Format;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javafx.beans.binding.Bindings;
import javafx.beans.binding.DoubleBinding;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.Region;
import javafx.scene.text.Font;

/**
 * The table of the freight that was left behind. It is at least 480 wide and at most 256
 * high and scrolls both ways inside its frame; the heading stays in view. Columns whose
 * content does not wrap are as wide as their widest cell; the description and the reason
 * share what is left and wrap.
 *
 * <p>A long list (a manifest of thousands of records of which most stay behind) is not built row
 * by row: above {@link #WINDOWED_FROM} records only the rows in view exist, and the sizes of the
 * others are measured from their texts, each different text once.
 */
final class UnplacedTable extends ScrollPane {
    private static final double MIN_WIDTH = 480;
    private static final double MAX_HEIGHT = 256;
    private static final String[] TITLES = {"SKU", "Description", "Qty left", "Size", "Weight", "Why"};
    private static final boolean[] WRAPS = {false, true, false, false, false, true};
    private static final boolean[] RIGHT = {false, false, true, false, true, false};
    private static final String[] CLASSES = {"text-xs font-medium", "text-xs", "text-xs tnum", "text-xs tnum", "text-xs tnum", "text-xs"};
    /** Above this many records only the rows in view are built. */
    static final int WINDOWED_FROM = 150;

    private final Body grid;

    UnplacedTable(List<ResultsModel.UnplacedRow> rows) {
        this(rows, rows.size() > WINDOWED_FROM);
    }

    /** {@code windowed}: only the rows in view are built. */
    UnplacedTable(List<ResultsModel.UnplacedRow> rows, boolean windowed) {
        grid = windowed ? new Window(rows, this) : new Grid(rows);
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

    /** The heading and the rows: what the frame scrolls. */
    Region body() {
        return grid;
    }

    @Override
    protected double computePrefHeight(double width) {
        double w = Math.max(MIN_WIDTH, (width > 0 ? width : getWidth()) - 2);
        // room for the bar that scrolls sideways, which is there whenever the frame is narrower than the table
        return Math.min(MAX_HEIGHT, Math.ceil(grid.prefHeight(w)) + 2 + 10);
    }

    private static String[] texts(ResultsModel.UnplacedRow row) {
        return new String[] {ResultsModel.skuText(row), row.description(), Format.count(row.count()), row.dims(), row.weight(),
            row.reason() == null ? "" : row.reason()};
    }

    private static Label cell(String text, String classes, int column) {
        Label l = Ui.text(text, classes);
        l.setPadding(new Insets(6, 8, 6, 8));
        l.setWrapText(WRAPS[column]);
        l.setAlignment(RIGHT[column] ? Pos.TOP_RIGHT : Pos.TOP_LEFT);
        l.setManaged(false);
        return l;
    }

    /**
     * The widths of the columns in a table this wide, from the widths their content asks for: the
     * wrapping columns share what the others leave, and neither gets narrower than its heading or
     * than a few words.
     */
    private static double[] share(double[] natural, double total, double least1, double least5) {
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
        if (out[1] < least1 && out[5] > least5) {
            out[5] = Math.max(least5, out[5] - (least1 - out[1]));
            out[1] = least1;
        } else if (out[5] < least5 && out[1] > least1) {
            out[1] = Math.max(least1, out[1] - (least5 - out[5]));
            out[5] = least5;
        }
        return out;
    }

    /** What the frame scrolls: the heading and the rows. */
    private abstract static class Body extends Region {
        final List<Node> heading = new ArrayList<>();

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
        protected double computeMinHeight(double width) {
            return computePrefHeight(width);
        }
    }

    /** Every row built: the table of a list of ordinary length. */
    private static final class Grid extends Body {
        private final Region headBackground = new Region();
        private final List<Label[]> lines = new ArrayList<>();
        private final List<Region> rules = new ArrayList<>();
        private final List<Region> marks = new ArrayList<>();

        Grid(List<ResultsModel.UnplacedRow> rows) {
            for (ResultsModel.UnplacedRow row : rows) {
                String[] texts = texts(row);
                Label[] cells = new Label[TITLES.length];
                for (int c = 0; c < cells.length; c++) {
                    cells[c] = cell(texts[c], CLASSES[c], c);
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
            return share(natural, total, Math.max(72, Math.ceil(lines.get(0)[1].prefWidth(-1))), Math.max(72, Math.ceil(lines.get(0)[5].prefWidth(-1))));
        }

        private double rowHeight(Label[] line, double[] widths) {
            double h = 0;
            for (int c = 0; c < line.length; c++) {
                h = Math.max(h, line[c].prefHeight(widths[c]));
            }
            return Math.ceil(h);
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

    /**
     * Only the rows in view built: the table of a long list. The widths of the columns and the
     * heights of the rows come from the texts, measured by one unseen cell a column, so the table
     * is as long and scrolls as far as it would with every row in it.
     */
    private static final class Window extends Body {
        /** Rows kept built above and below what is seen. */
        private static final int SPARE = 6;

        /** Where everything stands in a table of one width. */
        private record Plan(double[] widths, double[] tops, double head) {
        }

        private final ScrollPane frame;
        private final String[][] texts;
        private final Region headBackground = new Region();
        private final Label[] titles = new Label[TITLES.length];
        /** One unseen cell a column, styled as the cells of that column: it measures their texts. */
        private final Label[] probes = new Label[TITLES.length];
        private final Map<Integer, Node[]> built = new HashMap<>();
        private final Map<Double, Plan> plans = new LinkedHashMap<>();
        private Font[] fonts;
        private double[] natural;
        private double[] oneLine;

        Window(List<ResultsModel.UnplacedRow> rows, ScrollPane frame) {
            this.frame = frame;
            texts = new String[rows.size()][];
            for (int r = 0; r < texts.length; r++) {
                texts[r] = texts(rows.get(r));
            }
            for (int c = 0; c < probes.length; c++) {
                probes[c] = cell("0", CLASSES[c], c);
                probes[c].setOpacity(0);
                probes[c].setMouseTransparent(true);
                // the style sheets may reach the cells after the table was first measured
                probes[c].fontProperty().addListener((o, was, now) -> requestLayout());
                probes[c].lineSpacingProperty().addListener((o, was, now) -> requestLayout());
                getChildren().add(probes[c]);
            }
            headBackground.getStyleClass().add("unplaced-head");
            heading.add(headBackground);
            for (int c = 0; c < titles.length; c++) {
                titles[c] = cell(TITLES[c], "text-xs font-medium text-muted-foreground", c);
                titles[c].setWrapText(false);
                heading.add(titles[c]);
            }
            getChildren().addAll(heading);
            frame.vvalueProperty().addListener((o, a, b) -> requestLayout());
            frame.viewportBoundsProperty().addListener((o, a, b) -> requestLayout());
        }

        /**
         * How wide and how high a cell of this column is with this text: asked of the column's unseen
         * cell, so it is measured exactly as the cells that are shown measure themselves.
         */
        private double width(int c, String text) {
            Label probe = probes[c];
            probe.setText(text);
            probe.setWrapText(false);
            double w = Math.ceil(probe.prefWidth(-1));
            probe.setWrapText(WRAPS[c]);
            return w;
        }

        private double height(int c, String text, double width) {
            probes[c].setText(text);
            return probes[c].prefHeight(width);
        }

        /** Measures the texts again when the cells are not drawn as they were when last measured. */
        private void measure() {
            Font[] now = new Font[probes.length];
            double[] high = new double[probes.length];
            for (int c = 0; c < now.length; c++) {
                now[c] = probes[c].getFont();
                high[c] = height(c, "0", -1);
            }
            if (Arrays.equals(now, fonts) && Arrays.equals(high, oneLine)) {
                return;
            }
            fonts = now;
            oneLine = high;
            plans.clear();
            natural = new double[TITLES.length];
            for (int c = 0; c < natural.length; c++) {
                Map<String, Double> seen = new HashMap<>();
                double widest = 0;
                for (String[] line : texts) {
                    Double w = seen.get(line[c]);
                    if (w == null) {
                        w = width(c, line[c]);
                        seen.put(line[c], w);
                    }
                    widest = Math.max(widest, w);
                }
                natural[c] = Math.max(widest, Math.ceil(titles[c].prefWidth(-1)));
                probes[c].setText("0");
            }
        }

        private Plan plan(double total) {
            measure();
            Plan known = plans.get(total);
            if (known != null) {
                return known;
            }
            double[] widths = share(natural, total, Math.max(72, Math.ceil(titles[1].prefWidth(-1))), Math.max(72, Math.ceil(titles[5].prefWidth(-1))));
            double head = 0;
            for (int c = 0; c < titles.length; c++) {
                head = Math.max(head, titles[c].prefHeight(widths[c]));
            }
            List<Map<String, Double>> measured = new ArrayList<>();
            for (int c = 0; c < widths.length; c++) {
                measured.add(new HashMap<>());
            }
            double[] tops = new double[texts.length + 1];
            for (int r = 0; r < texts.length; r++) {
                double h = 0;
                for (int c = 0; c < widths.length; c++) {
                    String text = texts[r][c];
                    if (!WRAPS[c] && !text.isEmpty() && text.indexOf('\n') < 0) {
                        // one line whatever it says
                        h = Math.max(h, oneLine[c]);
                        continue;
                    }
                    Double high = measured.get(c).get(text);
                    if (high == null) {
                        high = height(c, text, widths[c]);
                        measured.get(c).put(text, high);
                    }
                    h = Math.max(h, high);
                }
                // the line above the row, then the row
                tops[r + 1] = tops[r] + 1 + Math.ceil(h);
            }
            for (Label probe : probes) {
                probe.setText("0");
            }
            Plan made = new Plan(widths, tops, Math.ceil(head));
            if (plans.size() >= 3) {
                Iterator<Double> oldest = plans.keySet().iterator();
                oldest.next();
                oldest.remove();
            }
            plans.put(total, made);
            return made;
        }

        @Override
        protected double computePrefHeight(double width) {
            Plan p = plan(Math.max(MIN_WIDTH, width > 0 ? width : getWidth()));
            return p.head() + p.tops()[texts.length];
        }

        /** The row whose line or cells are at this distance below the heading. */
        private static int rowAt(double[] tops, double y) {
            int lo = 0;
            int hi = tops.length - 2;
            while (lo < hi) {
                int mid = (lo + hi + 1) >>> 1;
                if (tops[mid] <= y) {
                    lo = mid;
                } else {
                    hi = mid - 1;
                }
            }
            return lo;
        }

        private Node[] build(int r) {
            Node[] nodes = new Node[TITLES.length + 2];
            Region mark = Tid.set(new Region(), "unplaced-row");
            mark.setMouseTransparent(true);
            Bits.data(mark, "text", String.join(" | ", texts[r]));
            nodes[0] = mark;
            for (int c = 0; c < TITLES.length; c++) {
                nodes[c + 1] = cell(texts[r][c], CLASSES[c], c);
            }
            Region rule = new Region();
            rule.getStyleClass().add("unplaced-line");
            nodes[nodes.length - 1] = rule;
            return nodes;
        }

        @Override
        protected void layoutChildren() {
            double total = Math.max(MIN_WIDTH, getWidth());
            Plan p = plan(total);
            double[] widths = p.widths();
            double[] tops = p.tops();
            double x = 0;
            for (int c = 0; c < titles.length; c++) {
                titles[c].resizeRelocate(x, 0, widths[c], p.head());
                probes[c].resizeRelocate(0, 0, 0, 0);
                x += widths[c];
            }
            headBackground.resizeRelocate(0, 0, total, p.head());

            double seen = frame.getViewportBounds().getHeight();
            double offset = Math.max(0, frame.getVvalue() * (getHeight() - seen));
            int first = Math.max(0, rowAt(tops, offset - p.head()) - SPARE);
            int last = Math.min(texts.length - 1, rowAt(tops, offset + seen - p.head()) + SPARE);
            for (Iterator<Map.Entry<Integer, Node[]>> it = built.entrySet().iterator(); it.hasNext();) {
                Map.Entry<Integer, Node[]> e = it.next();
                if (e.getKey() < first || e.getKey() > last) {
                    getChildren().removeAll(e.getValue());
                    it.remove();
                }
            }
            for (int r = first; r <= last; r++) {
                Node[] nodes = built.get(r);
                if (nodes == null) {
                    nodes = build(r);
                    built.put(r, nodes);
                    // under the heading, which is drawn over the rows it passes
                    getChildren().addAll(0, Arrays.asList(nodes));
                    for (Node n : nodes) {
                        n.applyCss();
                    }
                }
                double y = p.head() + tops[r];
                double h = tops[r + 1] - tops[r] - 1;
                nodes[nodes.length - 1].resizeRelocate(0, y, total, 1);
                nodes[0].resizeRelocate(0, y + 1, total, h);
                x = 0;
                for (int c = 0; c < widths.length; c++) {
                    nodes[c + 1].resizeRelocate(x, y + 1, widths[c], h);
                    x += widths[c];
                }
            }
        }
    }
}
