package com.warehousecube.ui.wh;

import com.warehousecube.ui.kit.Tid;
import com.warehousecube.ui.kit.Ui;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.event.EventTarget;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.ContentDisplay;
import javafx.scene.control.Control;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.ScrollBar;
import javafx.scene.control.skin.VirtualFlow;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.shape.Rectangle;

/**
 * A long table: a header that stays in place and rows of one height under it, of which only
 * those on screen exist. It stays quick with tens of thousands of records. Header and rows
 * are {@link GridRow}s on one {@link TrackSet}, so their columns line up; when the columns are
 * wider than the table, rows and header scroll sideways together.
 *
 * <pre>{@code
 * RowList<Map<String, Object>> table = new RowList<>(32, 32);
 * table.tracks(List.of(Tracks.px(36), Tracks.flex(120, 1)), 0);
 * table.header().getChildren().addAll(GridRow.cell(null, Pos.CENTER, 0), GridRow.cell(Ui.text("Name"), Pos.CENTER_LEFT, 8));
 * table.rows(() -> new NameRow(table.trackSet()));        // a RowList.Row that fills itself in show(item, index)
 * table.items(records);
 * }</pre>
 *
 * A row is made once and shown again and again with other records as the table scrolls:
 * {@link Row#show} must set everything the row displays.
 */
public class RowList<T> extends VBox {

    /** One row. It is reused for other records while the table scrolls. */
    public abstract static class Row<T> extends GridRow {
        private T item;
        private int index = -1;

        protected Row(TrackSet tracks, double height) {
            super(tracks, height);
        }

        /** The record the row shows now, or null. */
        public T item() {
            return item;
        }

        /** The place of the record in the table. */
        public int index() {
            return index;
        }

        /** Show a record. Called when the row gets another record and when its record or anything around it changed. */
        protected abstract void show(T item, int index);
    }

    private final TrackSet tracks = new TrackSet();
    private final double rowHeight;
    private final double headerHeight;
    private final ObservableList<T> items = FXCollections.observableArrayList();
    private final ListView<T> list = new ListView<>(items);
    private final GridRow header;
    private final Pane headerBand;
    private final StackPane body = new StackPane();
    private final List<Cell> cells = new ArrayList<>();
    private Supplier<? extends Row<T>> factory;
    private ScrollBar hbar;
    private ScrollBar vbar;
    private Node empty;

    /** A table with a header and rows of these heights in pixels (a header height of 0: no header). */
    public RowList(double headerHeight, double rowHeight) {
        this.rowHeight = rowHeight;
        this.headerHeight = headerHeight;
        Wh.styled(this);
        getStyleClass().add("row-list");
        setMinSize(0, 0);
        header = new GridRow(tracks, headerHeight);
        header.getStyleClass().add("row-list-header");
        headerBand = new Pane(header) {
            @Override
            protected void layoutChildren() {
                double bar = vbar != null && vbar.isVisible() ? vbar.getWidth() : 0;
                double offset = hbar != null && hbar.isVisible() ? hbar.getValue() : 0;
                header.resizeRelocate(-offset, 0, Math.max(tracks.minWidth(), getWidth() - bar), headerHeight);
            }
        };
        headerBand.getStyleClass().add("row-list-header-band");
        Ui.fixed(headerBand, -1, headerHeight);
        headerBand.setMinWidth(0);
        Rectangle clip = new Rectangle();
        clip.widthProperty().bind(headerBand.widthProperty());
        clip.heightProperty().bind(headerBand.heightProperty());
        headerBand.setClip(clip);

        list.setFixedCellSize(rowHeight);
        list.setFocusTraversable(false);
        list.setMinSize(0, 0);
        list.setCellFactory(view -> new Cell());
        list.skinProperty().addListener((o, a, skin) -> findBars());
        list.widthProperty().addListener((o, a, b) -> headerBand.requestLayout());
        body.setMinSize(0, 0);
        body.getChildren().add(list);
        VBox.setVgrow(body, Priority.ALWAYS);
        if (headerHeight > 0) {
            getChildren().add(headerBand);
        }
        getChildren().add(body);
        items.addListener((javafx.beans.Observable o) -> syncEmpty());
        setOnMousePressed(e -> {
            if (!inControl(e.getTarget())) {
                requestFocus();
            }
        });
    }

    private boolean inControl(EventTarget target) {
        for (Node n = target instanceof Node node ? node : null; n != null && n != this; n = n.getParent()) {
            if (n instanceof Control && !(n instanceof ListView) && !(n instanceof ListCell) && !(n instanceof javafx.scene.control.Label)) {
                return true;
            }
        }
        return false;
    }

    private void findBars() {
        for (Node n : list.lookupAll(".scroll-bar")) {
            if (n instanceof ScrollBar bar && bar.getParent() instanceof VirtualFlow) {
                if (bar.getOrientation() == Orientation.HORIZONTAL && bar != hbar) {
                    hbar = bar;
                    bar.valueProperty().addListener((o, a, b) -> headerBand.requestLayout());
                    bar.visibleProperty().addListener((o, a, b) -> headerBand.requestLayout());
                } else if (bar.getOrientation() == Orientation.VERTICAL && bar != vbar) {
                    vbar = bar;
                    bar.visibleProperty().addListener((o, a, b) -> headerBand.requestLayout());
                    bar.widthProperty().addListener((o, a, b) -> headerBand.requestLayout());
                }
            }
        }
        headerBand.requestLayout();
    }

    // ------------------------------------------------------------------ columns

    /** The columns header and rows share. */
    public TrackSet trackSet() {
        return tracks;
    }

    /** Set the columns. {@code floor}: a width the rows never go under (0 for none); narrower than it, the table scrolls sideways. */
    public RowList<T> tracks(List<Tracks.Track> next, double floor) {
        double before = tracks.minWidth();
        tracks.set(next, floor);
        header.requestLayout();
        headerBand.requestLayout();
        for (Cell cell : cells) {
            cell.row.requestLayout();
        }
        if (before != tracks.minWidth()) {
            for (Cell cell : cells) {
                cell.requestLayout();
            }
            list.requestLayout();
        }
        return this;
    }

    /** The header row: give it one child per column. */
    public GridRow header() {
        return header;
    }

    // ------------------------------------------------------------------ rows

    /** How a row is made. Rows are made as the table needs them and reused. */
    public RowList<T> rows(Supplier<? extends Row<T>> factory) {
        this.factory = factory;
        return this;
    }

    /** The height of one row. */
    public double rowHeight() {
        return rowHeight;
    }

    /** The records, in the order shown. */
    public List<T> items() {
        return items;
    }

    /**
     * Show these records. Where only some records were replaced by others, just their rows are
     * shown anew: the rest of the table, the place it is scrolled to and the control that has
     * the keyboard stay as they are.
     */
    public RowList<T> items(List<? extends T> next) {
        if (next.size() == items.size()) {
            List<Integer> changed = new ArrayList<>();
            for (int i = 0; i < next.size() && changed.size() <= 64; i++) {
                if (items.get(i) != next.get(i)) {
                    changed.add(i);
                }
            }
            if (changed.size() <= 64) {
                for (int i : changed) {
                    items.set(i, next.get(i));
                }
                return this;
            }
        }
        items.setAll(next);
        return this;
    }

    /** Show every row on screen anew (something they display besides their record changed). */
    public void refresh() {
        for (Cell cell : cells) {
            if (!cell.isEmpty() && cell.getItem() != null) {
                cell.row.item = cell.getItem();
                cell.row.index = cell.getIndex();
                cell.row.show(cell.getItem(), cell.getIndex());
            }
        }
    }

    /** The rows that are on screen now, in no particular order. */
    public List<Row<T>> shownRows() {
        List<Row<T>> out = new ArrayList<>();
        for (Cell cell : cells) {
            if (!cell.isEmpty() && cell.isVisible() && cell.getScene() != null && cell.row.getScene() != null) {
                out.add(cell.row);
            }
        }
        out.sort((a, b) -> Integer.compare(a.index(), b.index()));
        return out;
    }

    /** Do something with every row on screen. */
    public void forEachRow(Consumer<Row<T>> action) {
        shownRows().forEach(action);
    }

    /** The row that shows the record at this place now, or null when it is not on screen. */
    public Row<T> rowAt(int index) {
        for (Row<T> row : shownRows()) {
            if (row.index() == index) {
                return row;
            }
        }
        return null;
    }

    /** Scroll so that the record at this place is on screen. */
    public void scrollTo(int index) {
        list.scrollTo(index);
    }

    /** The control that draws the rows (measurements and tests). */
    public ListView<T> view() {
        return list;
    }

    // ------------------------------------------------------------------ nothing to show

    /** What stands under the header while there are no records. */
    public RowList<T> empty(Node node) {
        if (empty != null) {
            body.getChildren().remove(empty);
        }
        empty = node;
        if (node != null) {
            StackPane.setAlignment(node, Pos.TOP_CENTER);
            body.getChildren().add(node);
        }
        syncEmpty();
        return this;
    }

    private void syncEmpty() {
        if (empty != null) {
            empty.setVisible(items.isEmpty());
            empty.setManaged(items.isEmpty());
        }
    }

    public RowList<T> tid(String id) {
        Tid.set(this, id);
        return this;
    }

    public RowList<T> cls(String classes) {
        Ui.cls(this, classes);
        return this;
    }

    // ------------------------------------------------------------------ the cell that carries a row

    private final class Cell extends ListCell<T> {
        private final Row<T> row = factory.get();

        Cell() {
            cells.add(this);
            getStyleClass().add("row-cell");
            setPadding(Insets.EMPTY);
            setContentDisplay(ContentDisplay.GRAPHIC_ONLY);
            setText(null);
            // a press on the row is not a selection, and keys typed in its controls are not for the list
            row.addEventHandler(MouseEvent.MOUSE_PRESSED, e -> {
                if (!inControl(e.getTarget())) {
                    RowList.this.requestFocus();
                }
                e.consume();
            });
            row.addEventHandler(MouseEvent.MOUSE_RELEASED, MouseEvent::consume);
            row.addEventHandler(MouseEvent.MOUSE_DRAGGED, MouseEvent::consume);
            row.addEventHandler(KeyEvent.KEY_PRESSED, e -> {
                KeyCode c = e.getCode();
                if (!e.isShortcutDown() && !e.isAltDown() && c != KeyCode.ESCAPE && c != KeyCode.TAB && c != KeyCode.PAGE_UP && c != KeyCode.PAGE_DOWN) {
                    e.consume();
                }
            });
        }

        @Override
        protected double computePrefWidth(double height) {
            return tracks.minWidth();
        }

        @Override
        protected double computeMinWidth(double height) {
            return 0;
        }

        @Override
        protected void updateItem(T item, boolean empty) {
            super.updateItem(item, empty);
            if (empty || item == null) {
                row.item = null;
                row.index = -1;
                setGraphic(null);
                return;
            }
            row.item = item;
            row.index = getIndex();
            row.show(item, getIndex());
            if (getGraphic() != row) {
                setGraphic(row);
            }
        }

        @Override
        public void updateIndex(int i) {
            super.updateIndex(i);
            if (!isEmpty() && row.index != i) {
                row.index = i;
            }
        }

        @Override
        protected void layoutChildren() {
            super.layoutChildren();
            if (row.getParent() == this) {
                row.resizeRelocate(0, 0, getWidth(), getHeight());
            }
        }
    }
}
