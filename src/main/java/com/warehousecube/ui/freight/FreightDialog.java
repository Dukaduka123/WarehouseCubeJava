package com.warehousecube.ui.freight;

import com.warehousecube.ui.freight.FreightColumns.Column;
import com.warehousecube.ui.freight.FreightColumns.Kind;
import com.warehousecube.ui.kit.Btn;
import com.warehousecube.ui.kit.Check;
import com.warehousecube.ui.kit.Icons;
import com.warehousecube.ui.kit.Input;
import com.warehousecube.ui.kit.Lucide;
import com.warehousecube.ui.kit.Modal;
import com.warehousecube.ui.kit.NativeSelect;
import com.warehousecube.ui.kit.Pill;
import com.warehousecube.ui.kit.Tid;
import com.warehousecube.ui.kit.Tip;
import com.warehousecube.ui.kit.Tone;
import com.warehousecube.ui.kit.Ui;
import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.lib.Format;
import com.warehousecube.ui.lib.Project;
import com.warehousecube.ui.state.AppState;
import com.warehousecube.ui.state.Store;
import com.warehousecube.ui.wh.Data;
import com.warehousecube.ui.wh.FlowRow;
import com.warehousecube.ui.wh.GridRow;
import com.warehousecube.ui.wh.Hint;
import com.warehousecube.ui.wh.PhoneLink;
import com.warehousecube.ui.wh.RowList;
import com.warehousecube.ui.wh.ScanPanel;
import com.warehousecube.ui.wh.TrackSet;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.geometry.Side;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ContentDisplay;
import javafx.scene.control.Label;
import javafx.scene.control.OverrunStyle;
import javafx.scene.control.ScrollPane;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.text.Text;

/**
 * The freight list: search, sort, filter, edit in place. Missing weight is "unknown", never 0.
 *
 * <p>Only the rows on screen exist, so the table stays quick with ten thousand records.
 * A cell commits on leaving it or on Enter; what cannot be a value of its column is marked and
 * not stored.
 */
public final class FreightDialog {
    private static final String STYLESHEET = FreightDialog.class.getResource("/com/warehousecube/ui/freight/freight.css").toExternalForm();

    private final Store store;
    private final VBox root = new VBox(12);
    private final Text summary = Tid.set(Ui.run("", "text-sm tnum"), "freight-table-summary");
    private final Text unitsNote = Ui.run("", "text-sm");
    private final Input search = new Input().placeholder("Search SKU, description, order…").label("Search freight").tid("freight-search");
    private final NativeSelect filterSelect = new NativeSelect().label("Filter").tid("freight-filter");
    private final Pill attentionPill = new Pill(Tone.WARNING, "");
    private final Button attention = new Button();
    private final Label shown = Tid.set(Ui.text("", "tnum text-xs text-muted-foreground"), "freight-shown");
    private final Btn scan = new Btn("Scan box", Lucide.SCAN_LINE).variant(Btn.Variant.OUTLINE).size(Btn.Size.SM).tid("freight-scan")
            .tip("Measure a box with the WarehouseCube Scan app on an Android phone");
    private final ScanPanel scanPanel;
    private final ScrollPane scanScroll = new ScrollPane();
    /** The freight line a cell of which had the keyboard last: what "Scan box" offers to fill. */
    private String touchedLine;
    private final Btn add = new Btn("Add row", Lucide.PLUS).variant(Btn.Variant.OUTLINE).size(Btn.Size.SM).tid("freight-add");
    private final Btn importMore = new Btn("Import another file", Lucide.UPLOAD).variant(Btn.Variant.OUTLINE).size(Btn.Size.SM).tid("freight-import");
    private final Btn clear = new Btn("Clear all", Lucide.TRASH_2).variant(Btn.Variant.OUTLINE).size(Btn.Size.SM).tid("freight-clear");
    private final RowList<Map<String, Object>> table = new RowList<>(32, 32);
    private final Label empty = Tid.set(Ui.wrapped("", "text-sm text-muted-foreground"), "freight-empty");
    private final Label footnote = Ui.wrapped("Changing the freight makes the current plan outdated: optimize again afterwards.", "text-xs text-muted-foreground");
    private final Map<String, Button> heads = new LinkedHashMap<>();
    private final List<String[]> types;

    private String query = "";
    private String filter = "all";
    private FreightRows.Sort sort;
    private List<Map<String, Object>> lines = List.of();
    private List<Map<String, Object>> problems = List.of();
    private Map<String, List<Map<String, Object>>> byLine = Map.of();
    private String lengthUnit = "in";
    private String weightUnit = "lb";

    /** The dialog the state opens under the name "freight". */
    public static Modal create(Store store) {
        FreightDialog dialog = new FreightDialog(store);
        Modal modal = new Modal().height(0.92).maxWidth(1500).maxWidthFraction(0.97).gap(12).tid("freight-dialog");
        VBox header = modal.header("Freight", null);
        header.getChildren().add(Ui.cls(Ui.flow(dialog.summary, dialog.unitsNote), "modal-description"));
        modal.body().setSpacing(12);
        modal.body().getChildren().add(Ui.grow(dialog.root));
        modal.panel().getStylesheets().add(STYLESHEET);
        modal.initialFocus(dialog.search);
        // closing the dialog ends the waiting for a scan
        modal.onClosed(dialog.scanPanel::close);
        // a press beside the controls takes the keyboard from the cell that has it, which commits it
        modal.panel().setOnMousePressed(e -> {
            if (e.getTarget() instanceof Node n && !(n instanceof javafx.scene.control.Control) && !insideControl(n, modal.panel())) {
                modal.panel().requestFocus();
            }
        });
        return modal;
    }

    private static boolean insideControl(Node node, Node stop) {
        for (Node n = node; n != null && n != stop; n = n.getParent()) {
            if (n instanceof javafx.scene.control.Control && !(n instanceof Label)) {
                return true;
            }
        }
        return false;
    }

    private FreightDialog(Store store) {
        this.store = store;
        types = FreightRows.typeOptions(store.get().boot());
        root.setMinSize(0, 0);
        scanPanel = new ScanPanel(store, "freight-scan-panel").onOpenChange(open -> {
            scanScroll.setVisible(open);
            scanScroll.setManaged(open);
            scan.expanded(open);
        });
        scanScroll.setContent(scanPanel);
        scanScroll.setFitToWidth(true);
        scanScroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        scanScroll.setMinHeight(0);
        scanScroll.setFocusTraversable(false);
        scanScroll.getStylesheets().add(com.warehousecube.ui.wh.WhStyles.STYLESHEET);
        scanScroll.getStyleClass().add("wh-phone-scroll");
        scanScroll.setVisible(false);
        scanScroll.setManaged(false);
        Ui.fixed(scanScroll, 336, -1);
        table.setMinWidth(0);
        HBox middle = new HBox(12, Ui.grow(table), scanScroll);
        middle.setMinSize(0, 0);
        middle.setFillHeight(true);
        root.getChildren().addAll(toolbar(), Ui.grow(middle), footnote);
        buildTable();
        Ui.watch(root, store.select(s -> Docs.maps(s.project(), "lines")), v -> {
            lines = v;
            sync(false);
            scanTargets();
        });
        Ui.watch(root, store.select(AppState::lineProblems), v -> {
            problems = v == null ? List.of() : v;
            byLine = FreightRows.byLine(problems);
            sync(true);
        });
        Ui.watch(root, store.select(s -> !Docs.list(s.project(), "plans").isEmpty()), has -> {
            footnote.setVisible(has);
            footnote.setManaged(has);
        });
        Ui.watch(root, store.select(s -> Store.lengthUnit(s) + "|" + Store.weightUnit(s)), v -> {
            lengthUnit = Store.lengthUnit(store.get());
            weightUnit = Store.weightUnit(store.get());
            for (Column c : FreightColumns.COLUMNS) {
                heads.get(c.key()).setText(FreightColumns.headerText(c, lengthUnit, weightUnit));
            }
            sync(true);
        });
    }

    // ------------------------------------------------------------------ the bar above the table

    private Node toolbar() {
        StackPane searchBox = new StackPane(search, Icons.of(Lucide.SEARCH, 16, "text-muted-foreground"));
        StackPane.setAlignment(searchBox.getChildren().get(1), Pos.CENTER_LEFT);
        StackPane.setMargin(searchBox.getChildren().get(1), new Insets(0, 0, 0, 8));
        searchBox.getChildren().get(1).setMouseTransparent(true);
        search.setStyle("-fx-padding: 3 9 3 32;");
        Ui.fixed(searchBox, 256, -1);
        search.onInput(text -> {
            query = text;
            sync(false);
        });

        for (FreightColumns.FilterOption f : FreightColumns.FILTERS) {
            filterSelect.option(f.key(), f.label());
        }
        filterSelect.value(filter);
        Ui.fixed(filterSelect, 176, -1);
        filterSelect.onChange(v -> {
            filter = v;
            sync(false);
        });

        attention.getStyleClass().setAll("pill-button");
        attention.setGraphic(attentionPill);
        attention.setContentDisplay(ContentDisplay.GRAPHIC_ONLY);
        attention.setOnAction(e -> {
            filter = "attention";
            filterSelect.value(filter);
            sync(false);
        });

        scan.onClick(() -> {
            if (scanPanel.isOpen()) {
                scanPanel.close();
            } else {
                scanPanel.open(scanTargetList());
            }
        });
        add.onClick(this::addRow);
        importMore.onClick(store::chooseImportFile);
        clear.onClick(this::clearAll);
        HBox actions = new HBox(6, scan, add, importMore, clear);
        actions.setAlignment(Pos.CENTER_LEFT);
        actions.setPadding(new Insets(0, 32, 0, 0));
        return new FlowRow(8, searchBox, filterSelect, attention, shown, actions).pushRight(actions);
    }

    /** What a scan can fill: the line a cell of which had the keyboard last, when it is still there, or a new line for every scan. */
    private List<ScanPanel.Target> scanTargetList() {
        List<ScanPanel.Target> out = new ArrayList<>();
        Map<String, Object> line = touchedLine == null ? null : Docs.find(lines, l -> touchedLine.equals(Docs.str(l, "id")));
        if (line != null) {
            out.add(ScanPanel.line(touchedLine, PhoneLink.lineTitle(lines, line)));
        }
        out.add(ScanPanel.newLine());
        return out;
    }

    private void scanTargets() {
        if (scanPanel.isOpen()) {
            scanPanel.targets(scanTargetList());
        }
    }

    /** A control of this line has the keyboard. */
    private void touched(Map<String, Object> line) {
        String id = line == null ? null : Docs.str(line, "id");
        if (id != null && !id.equals(touchedLine)) {
            touchedLine = id;
            scanTargets();
        }
    }

    private void clearAll() {
        boolean hasPlans = !Docs.list(store.get().project(), "plans").isEmpty();
        store.ask("Remove all freight?", FreightRows.clearQuestion(lines.size(), hasPlans), "Remove all", true).thenRun(ok -> {
            if (ok) {
                store.setLines(new ArrayList<>(), null);
            }
        });
    }

    private void addRow() {
        int at = lines.size();
        store.addLine(Project.newLine());
        query = "";
        filter = "all";
        sort = null;
        search.value("");
        filterSelect.value(filter);
        sync(false);
        store.loop().later(30, () -> {
            table.scrollTo(at);
            store.loop().later(60, () -> {
                List<RowList.Row<Map<String, Object>>> rows = table.shownRows();
                if (!rows.isEmpty() && rows.get(rows.size() - 1) instanceof LineRow last) {
                    last.focus("sku");
                }
            });
        });
    }

    // ------------------------------------------------------------------ the table

    private void buildTable() {
        table.tid("freight-table");
        table.tracks(FreightColumns.template(), 0);
        GridRow header = table.header();
        header.getChildren().add(new Region());
        for (Column c : FreightColumns.COLUMNS) {
            Button head = new Button(FreightColumns.headerText(c, lengthUnit, weightUnit));
            head.getStyleClass().setAll("sort-head");
            head.setMnemonicParsing(false);
            head.setTextOverrun(OverrunStyle.ELLIPSIS);
            head.setContentDisplay(ContentDisplay.RIGHT);
            head.setAlignment(c.kind() == Kind.LENGTH || c.kind() == Kind.WEIGHT || c.kind() == Kind.INT ? Pos.CENTER_RIGHT
                    : c.kind() == Kind.BOOL ? Pos.CENTER : Pos.CENTER_LEFT);
            head.setMinWidth(0);
            head.setMaxSize(Double.MAX_VALUE, Double.MAX_VALUE);
            Tid.set(head, "sort-" + c.key());
            Tip.install(head, c.title() != null ? c.title() : "Sort by " + c.label(), Side.TOP);
            head.setOnAction(e -> {
                sort = FreightRows.toggle(sort, c.key());
                sync(false);
            });
            heads.put(c.key(), head);
            header.getChildren().add(head);
        }
        header.getChildren().add(new Region());
        empty.setPadding(new Insets(40));
        empty.setAlignment(Pos.CENTER);
        table.empty(empty);
        table.rows(() -> new LineRow(table.trackSet()));
    }

    private void syncHeads() {
        for (Column c : FreightColumns.COLUMNS) {
            Button head = heads.get(c.key());
            boolean on = sort != null && sort.key().equals(c.key());
            Ui.toggleCls(head, "sorted", on);
            head.setGraphic(on ? Icons.of(sort.dir() == 1 ? Lucide.ARROW_UP : Lucide.ARROW_DOWN, 12) : null);
            head.setAccessibleText(FreightRows.sortLabel(c, sort));
        }
    }

    /** Bring everything on screen in line with the freight, the checks, the search, the filter and the sorting. */
    private void sync(boolean rowsLookDifferent) {
        List<Map<String, Object>> rows = FreightRows.rows(lines, query, filter, sort, byLine, Locale.getDefault());
        Node owner = root.getScene() == null ? null : root.getScene().getFocusOwner();
        LineRow focusedRow = rowOf(owner);
        String focusedLine = focusedRow == null || focusedRow.item() == null ? null : Docs.str(focusedRow.item(), "id");
        String focusedField = owner == null ? null : Data.get(owner, "field");

        table.items(rows);
        if (rowsLookDifferent) {
            table.refresh();
        }
        syncHeads();
        summary.setText(FreightRows.summary(lines, lengthUnit, weightUnit));
        unitsNote.setText(FreightRows.unitsNote(lengthUnit, weightUnit));
        int attentionCount = byLine.size();
        attentionPill.setText(FreightRows.attentionText(attentionCount));
        attention.setVisible(attentionCount > 0);
        attention.setManaged(attentionCount > 0);
        shown.setText(FreightRows.shownText(rows.size(), lines.size()));
        clear.disabled(lines.isEmpty());
        empty.setText(lines.isEmpty() ? "No freight yet. Import an Excel file, or add rows by hand." : "No record matches the search or the filter.");

        if (focusedLine != null && focusedField != null) {
            // the cell being edited goes with its record when the order of the rows changes
            store.loop().frames(1, () -> {
                Node now = root.getScene() == null ? null : root.getScene().getFocusOwner();
                LineRow row = rowOf(now);
                if (now != owner || row == null || row.item() == null || focusedLine.equals(Docs.str(row.item(), "id"))) {
                    return;
                }
                for (RowList.Row<Map<String, Object>> r : table.shownRows()) {
                    if (r.item() != null && focusedLine.equals(Docs.str(r.item(), "id")) && r instanceof LineRow moved) {
                        moved.focus(focusedField);
                        return;
                    }
                }
                table.requestFocus();
            });
        }
    }

    private static LineRow rowOf(Node node) {
        for (Node n = node; n != null; n = n.getParent()) {
            if (n instanceof LineRow row) {
                return row;
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ one row

    /** A cell that is typed into. It reports only a real change, in stored (metric) values. */
    private final class EditCell extends Input {
        private final Column col;
        private final LineRow row;
        private String seen = "";
        private String seenLine;
        private boolean bad;
        private String sent;
        private Map<String, Object> problem;

        EditCell(LineRow row, Column col) {
            this.row = row;
            this.col = col;
            cls("cell-input");
            if (col.numeric()) {
                cls("cell-num");
            }
            if ("unknown".equals(col.placeholder())) {
                cls("cell-unknown");
            }
            if (col.placeholder() != null) {
                placeholder(col.placeholder());
            }
            label(col.label());
            Data.set(this, "field", col.key());
            setMaxWidth(Double.MAX_VALUE);
            Ui.pseudo(this, "blank", true);
            textProperty().addListener((o, a, b) -> Ui.pseudo(this, "blank", b == null || b.isEmpty()));
            focusedProperty().addListener((o, a, focused) -> {
                if (!focused && getScene() != null && row.getScene() != null) {
                    commit();
                } else if (focused) {
                    touched(row.item());
                }
            });
            addEventHandler(KeyEvent.KEY_PRESSED, e -> {
                if (e.getCode() == KeyCode.ENTER) {
                    commit();
                    table.requestFocus();
                    e.consume();
                } else if (e.getCode() == KeyCode.ESCAPE) {
                    setText(seen);
                    bad = false;
                    mark();
                }
            });
        }

        void show(Map<String, Object> line, Map<String, Object> fieldProblem) {
            String id = Docs.str(line, "id");
            String stored = FreightColumns.show(line, col, lengthUnit, weightUnit);
            if (!id.equals(seenLine) || !stored.equals(seen)) {
                seenLine = id;
                seen = stored;
                value(stored);
                bad = false;
                sent = null;
            }
            problem = fieldProblem;
            mark();
        }

        private void mark() {
            boolean invalid = bad || (problem != null && "error".equals(problem.get("severity")));
            invalid(invalid);
            Hint.set(this, bad ? FreightColumns.refusal(col) : problem == null ? null : Docs.str(problem, "message"));
        }

        private void commit() {
            Map<String, Object> line = row.item();
            if (line == null || !Docs.str(line, "id").equals(seenLine) || getText().equals(sent)) {
                return;
            }
            sent = null;
            FreightColumns.Edit edit = FreightColumns.edit(col, getText(), seen, lengthUnit, weightUnit);
            switch (edit.outcome()) {
                case SAME -> bad = false;
                case RESTORE -> {
                    value(seen);
                    bad = false;
                }
                case REFUSED -> bad = true;
                case STORE -> {
                    if (col.kind() != Kind.TEXT) {
                        bad = false;
                    }
                    mark();
                    sent = getText();
                    store.updateLine(seenLine, Docs.of(col.key(), edit.value()));
                    return;
                }
                default -> { }
            }
            mark();
        }
    }

    private final class LineRow extends RowList.Row<Map<String, Object>> {
        private final StackPane status = new StackPane();
        private final Map<String, Node> controls = new LinkedHashMap<>();
        private final Button remove = new Button();
        private String statusShown = "";

        LineRow(TrackSet tracks) {
            super(tracks, 32);
            cls("row-line");
            Tid.set(this, "freight-row");
            status.setAlignment(Pos.CENTER);
            getChildren().add(status);
            for (Column c : FreightColumns.COLUMNS) {
                if (c.kind() == Kind.BOOL) {
                    Check check = new Check().label(c.label());
                    Data.set(check, "field", c.key());
                    check.focusedProperty().addListener((o, a, focused) -> {
                        if (focused) {
                            touched(item());
                        }
                    });
                    check.onChange(on -> {
                        if (item() != null) {
                            store.updateLine(Docs.str(item(), "id"), Docs.of(c.key(), on));
                        }
                    });
                    controls.put(c.key(), check);
                    getChildren().add(GridRow.cell(check, Pos.CENTER, 0));
                } else if (c.kind() == Kind.TYPE || c.kind() == Kind.ROTATION) {
                    NativeSelect select = new NativeSelect().label(c.label()).cls("cell-select");
                    Data.set(select, "field", c.key());
                    select.focusedProperty().addListener((o, a, focused) -> {
                        if (focused) {
                            touched(item());
                        }
                    });
                    if (c.kind() == Kind.TYPE) {
                        for (String[] t : types) {
                            select.option(t[0], t[1]);
                        }
                    } else {
                        Format.ROTATION_LABEL.forEach(select::option);
                    }
                    select.onChange(v -> {
                        if (item() != null && !v.equals(FreightColumns.text(item().get(c.key())))) {
                            store.updateLine(Docs.str(item(), "id"), Docs.of(c.key(), v));
                        }
                    });
                    controls.put(c.key(), select);
                    getChildren().add(GridRow.fill(select, 2));
                } else {
                    EditCell cell = new EditCell(this, c);
                    controls.put(c.key(), cell);
                    getChildren().add(GridRow.fill(cell, 2));
                }
            }
            remove.getStyleClass().setAll("cell-remove");
            remove.setGraphic(Icons.of(Lucide.TRASH_2, 14));
            remove.setContentDisplay(ContentDisplay.GRAPHIC_ONLY);
            Tid.set(remove, "freight-remove");
            remove.setOnAction(e -> {
                if (item() != null) {
                    store.removeLines(Set.of(Docs.str(item(), "id")));
                }
            });
            getChildren().add(GridRow.cell(remove, Pos.CENTER, 0));
        }

        @Override
        protected void show(Map<String, Object> line, int index) {
            String id = Docs.str(line, "id");
            Data.set(this, "line", id);
            List<Map<String, Object>> mine = byLine.get(id);
            boolean error = FreightRows.hasError(mine);
            Ui.toggleCls(this, "row-danger", error);
            String state = mine == null || mine.isEmpty() ? "" : error ? "error" : "attention";
            if (!state.equals(statusShown)) {
                statusShown = state;
                status.getChildren().clear();
                if (state.equals("error")) {
                    Node icon = Icons.of(Lucide.CIRCLE_ALERT, 16, "text-danger-fg");
                    icon.setAccessibleText("Has an error");
                    status.getChildren().add(icon);
                } else if (state.equals("attention")) {
                    Node icon = Icons.of(Lucide.TRIANGLE_ALERT, 16, "text-warning-fg");
                    icon.setAccessibleText("Needs attention");
                    status.getChildren().add(icon);
                }
            }
            Hint.set(status, FreightRows.messages(mine));
            for (Column c : FreightColumns.COLUMNS) {
                Node control = controls.get(c.key());
                if (control instanceof Check check) {
                    check.checked(isTrue(line.get(c.key())));
                } else if (control instanceof NativeSelect select) {
                    String v = FreightColumns.text(line.get(c.key()));
                    select.value(v);
                    if (select.value() == null && !select.getItems().isEmpty()) {
                        select.value(select.getItems().get(0).value());
                    }
                } else if (control instanceof EditCell cell) {
                    cell.show(line, FreightRows.fieldProblem(mine, c.key()));
                }
            }
            remove.setAccessibleText(FreightRows.removeLabel(line));
        }

        private boolean isTrue(Object v) {
            return v instanceof Boolean b ? b : v instanceof Number n ? n.doubleValue() != 0 : v instanceof String s && !s.isEmpty();
        }

        /** Put the keyboard into the cell of a column. */
        void focus(String field) {
            Node control = controls.get(field);
            if (control != null) {
                control.requestFocus();
            }
        }
    }
}
