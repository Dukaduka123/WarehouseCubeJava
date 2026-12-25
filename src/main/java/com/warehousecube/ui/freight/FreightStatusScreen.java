package com.warehousecube.ui.freight;

import com.warehousecube.ui.kit.Btn;
import com.warehousecube.ui.kit.Callout;
import com.warehousecube.ui.kit.Check;
import com.warehousecube.ui.kit.Input;
import com.warehousecube.ui.kit.Lucide;
import com.warehousecube.ui.kit.Meter;
import com.warehousecube.ui.kit.NativeSelect;
import com.warehousecube.ui.kit.Theme;
import com.warehousecube.ui.kit.Tid;
import com.warehousecube.ui.kit.Tone;
import com.warehousecube.ui.kit.Ui;
import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.lib.Format;
import com.warehousecube.ui.state.AppState;
import com.warehousecube.ui.state.Store;
import com.warehousecube.ui.wh.CardGrid;
import com.warehousecube.ui.wh.Data;
import com.warehousecube.ui.wh.Empty;
import com.warehousecube.ui.wh.FlowRow;
import com.warehousecube.ui.wh.GridRow;
import com.warehousecube.ui.wh.Hint;
import com.warehousecube.ui.wh.Labels;
import com.warehousecube.ui.wh.PackingPill;
import com.warehousecube.ui.wh.Page;
import com.warehousecube.ui.wh.RowList;
import com.warehousecube.ui.wh.Stat;
import com.warehousecube.ui.wh.TextMeasure;
import com.warehousecube.ui.wh.TrackSet;
import com.warehousecube.ui.wh.Tracks;
import com.warehousecube.ui.wh.WhError;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.OverrunStyle;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

/**
 * The Freight section: what was ordered, what is packed, what is still in packing, by order
 * line or by order. Quantities packed are typed in; rows are marked Packed or In Packing
 * together. The rules live in the backend: every change is one action.
 */
public final class FreightStatusScreen extends Page {
    private static final String STYLESHEET = FreightStatusScreen.class.getResource("/com/warehousecube/ui/freight/freight.css").toExternalForm();

    /** The note that follows the rows of a table that is cut off. */
    private record Cut(int rows) {
    }

    private final Store store;
    private Node emptyView;
    private VBox mainView;

    private final Stat boxes = new Stat("Boxes on the manifest", "").tid("total-boxes");
    private final Stat packed = new Stat("Packed", "").tone(Tone.SUCCESS).tid("total-packed");
    private final Stat inPacking = new Stat("In Packing", "").tid("total-in-packing");
    private final Stat onPalletsStat = new Stat("On pallets", "").tid("total-on-pallets");
    private final Stat loose = new Stat("Packed, on no pallet", "");
    private final Stat orders = new Stat("Orders", "");
    private final Meter share = new Meter(0.0, Meter.MeterTone.SUCCESS, 5).label("Share packed");
    private final Callout accounting = new Callout(Tone.DANGER, "The freight count does not add up").tid("accounting-problem");
    private final Button byLines = new Button("Order lines");
    private final Button byOrders = new Button("Orders");
    private final NativeSelect filterSelect = new NativeSelect().label("Packing status").tid("freight-filter");
    private final Input search = new Input().placeholder("Search order, SKU, destination").label("Search").tid("freight-search");
    private final Label pickedLabel = Tid.set(Ui.text("", "text-sm text-muted-foreground"), "freight-picked");
    private final Btn markPacked = new Btn("Mark Packed").size(Btn.Size.SM).tid("mark-packed");
    private final Btn markInPacking = new Btn("Mark In Packing").variant(Btn.Variant.OUTLINE).size(Btn.Size.SM).tid("mark-in-packing");
    private final RowList<Object> table = new RowList<>(29, 37);
    private final Check pickAll = new Check().label("Select all shown").tid("pick-all");
    private final Label nothing = Ui.text("Nothing matches.", "text-sm text-muted-foreground");

    private boolean linesView = true;
    private String filter = "all";
    private String query = "";
    private Set<String> picked = new HashSet<>();

    private List<Map<String, Object>> lines = List.of();
    private List<Map<String, Object>> pallets = List.of();
    private Map<String, Object> wh;
    private boolean busy;
    private Map<String, Double> onPallets = Map.of();
    private Map<String, List<String>> palletsOf = Map.of();
    private List<String> ids = List.of();
    private boolean headerForLines;
    private boolean headerBuilt;
    private double[] naturalShown = new double[0];

    public FreightStatusScreen(Store store) {
        super("section-freight-page");
        this.store = store;
        getStylesheets().add(STYLESHEET);
        Ui.watch(this, store.select(s -> Docs.maps(s.project(), "lines")), v -> {
            lines = v;
            render();
        });
        Ui.watch(this, store.select(s -> Docs.maps(s.project(), "pallets")), v -> {
            pallets = v;
            onPallets = FreightStatusModel.onPallets(v);
            palletsOf = FreightStatusModel.palletsOf(v);
            render();
        });
        Ui.watch(this, store.select(AppState::wh), v -> {
            wh = v;
            render();
        });
        Ui.watch(this, store.select(AppState::whBusy), v -> {
            busy = v;
            render();
        });
    }

    // ------------------------------------------------------------------ nothing to show yet

    private Node emptyView() {
        Btn importManifest = new Btn("Import a manifest", Lucide.UPLOAD).iconSize(16).tid("freight-import").onClick(store::chooseImportFile);
        Btn byHand = new Btn("Enter freight by hand").variant(Btn.Variant.OUTLINE).onClick(() -> store.setSection("truck"));
        return new Empty("No freight yet")
                .words("Import the order manifest: order number, SKU, quantities ordered and packed, box sizes, and the pallet label of what is "
                        + "already on a pallet.")
                .buttons(importManifest, byHand);
    }

    // ------------------------------------------------------------------ the section

    private VBox mainView() {
        CardGrid totals = new CardGrid(8, 2, boxes, packed, inPacking, onPalletsStat, loose, orders).from(768, 3).from(1280, 6);
        Tid.set(totals, "freight-totals");
        VBox.setMargin(share, new Insets(4, 0, 0, 0));
        share.setMaxWidth(Double.MAX_VALUE);

        HBox by = new HBox(byLines, byOrders);
        by.getStyleClass().add("wh-switch");
        by.setAccessibleText("Show");
        by.setMaxWidth(Region.USE_PREF_SIZE);
        for (Button b : List.of(byLines, byOrders)) {
            b.getStyleClass().setAll("button");
            b.setMnemonicParsing(false);
            b.setMinWidth(Region.USE_PREF_SIZE);
        }
        Tid.set(byLines, "freight-by-lines");
        Tid.set(byOrders, "freight-by-orders");
        byLines.setOnAction(e -> show(true));
        byOrders.setOnAction(e -> show(false));

        filterSelect.option("all", "All statuses").option("in_packing", "In Packing").option("packed", "Packed").value(filter);
        Ui.fixed(filterSelect, 160, -1);
        filterSelect.onChange(v -> {
            filter = v;
            render();
        });
        Ui.fixed(search, 256, -1);
        search.onInput(text -> {
            query = text;
            render();
        });
        markPacked.onClick(() -> mark("packed"));
        markInPacking.onClick(() -> mark("in_packing"));
        Btn importButton = new Btn("Import", Lucide.UPLOAD).variant(Btn.Variant.GHOST).size(Btn.Size.SM).iconSize(16).onClick(store::chooseImportFile);
        HBox actions = new HBox(8, pickedLabel, markPacked, markInPacking, importButton);
        actions.setAlignment(Pos.CENTER_LEFT);
        FlowRow bar = new FlowRow(8, by, filterSelect, search, actions).pushRight(actions);

        table.tid("freight-status-table").cls("bg-card");
        nothing.setPadding(new Insets(24, 12, 24, 12));
        table.empty(nothing);
        table.rows(() -> new StatusRow(table.trackSet()));
        pickAll.onChange(on -> {
            picked = on ? new HashSet<>(ids) : new HashSet<>();
            render();
        });

        Label foot = Ui.wrapped("A line is Packed when all its boxes are packed. Sizes, weights and handling rules of the freight are edited in the "
                + "Truck section.", "text-xs text-muted-foreground");
        VBox column = new VBox(12, new WhError(store), totals, accounting, bar, Ui.grow(table), foot);
        column.setPadding(new Insets(12));
        column.setMinSize(0, 0);
        return Ui.grow(column);
    }

    private void show(boolean byLinesNow) {
        linesView = byLinesNow;
        picked = new HashSet<>();
        render();
    }

    private void toggle(String id) {
        Set<String> next = new HashSet<>(picked);
        if (!next.remove(id)) {
            next.add(id);
        }
        picked = next;
        render();
    }

    private void mark(String status) {
        List<String> chosen = FreightStatusModel.chosen(ids, picked);
        if (chosen.isEmpty()) {
            return;
        }
        store.whAct(FreightStatusModel.markAction(linesView, chosen, status)).thenRun(ok -> {
            if (ok) {
                picked = new HashSet<>();
                render();
            }
        });
    }

    // ------------------------------------------------------------------ bringing the screen in line with the state

    private void render() {
        if (lines.isEmpty()) {
            if (emptyView == null) {
                emptyView = emptyView();
            }
            if (!getChildren().contains(emptyView)) {
                content(emptyView);
            }
            return;
        }
        if (mainView == null) {
            mainView = mainView();
        }
        if (!getChildren().contains(mainView)) {
            content(mainView);
        }

        Map<String, Object> t = Docs.map(wh, "totals");
        boxes.value(count(t, "boxes"));
        packed.value(count(t, "packed"));
        Double packedShare = FreightStatusModel.packedShare(t);
        if (packedShare != null) {
            share.value(packedShare);
            packed.note(share);
        } else {
            packed.note((Node) null);
        }
        inPacking.value(count(t, "in_packing"));
        inPacking.tone(t != null && Docs.num(t, "in_packing", 0) > 0 ? Tone.WARNING : null);
        onPalletsStat.value(count(t, "on_pallets"));
        loose.value(count(t, "packed_not_on_pallet"));
        loose.note(t != null && Docs.num(t, "packed_not_on_pallet", 0) > 0 ? "Put them on a pallet in Pallets" : null);
        orders.value(count(t, "orders"));
        orders.note(packedShare != null ? Format.percent(packedShare) + " of all boxes packed" : null);

        List<Object> problems = Docs.list(Docs.map(wh, "results"), "accounting");
        accounting.setVisible(!problems.isEmpty());
        accounting.setManaged(!problems.isEmpty());
        accounting.body(problems.isEmpty() ? null : String.valueOf(problems.get(0)));

        Ui.pseudo(byLines, "pressed-on", linesView);
        Ui.pseudo(byOrders, "pressed-on", !linesView);

        String q = FreightStatusModel.needle(query);
        List<Map<String, Object>> shown = linesView ? FreightStatusModel.shownLines(lines, filter, q) : FreightStatusModel.shownOrders(wh, filter, q);
        ids = FreightStatusModel.ids(linesView, shown);
        int nPicked = FreightStatusModel.chosen(ids, picked).size();
        pickedLabel.setText(FreightStatusModel.pickedText(nPicked));
        markPacked.disabled(nPicked == 0 || busy);
        markInPacking.disabled(nPicked == 0 || busy);
        pickAll.checked(FreightStatusModel.allPicked(ids, picked));

        List<Object> rows = new ArrayList<>(shown.subList(0, Math.min(shown.size(), FreightStatusModel.MAX_ROWS)));
        if (shown.size() > FreightStatusModel.MAX_ROWS) {
            rows.add(new Cut(shown.size()));
        }
        header();
        columns(rows);
        table.items(rows);
        table.refresh();
    }

    private static String count(Map<String, Object> totals, String key) {
        return Format.count(Docs.num(totals, key));
    }

    // ------------------------------------------------------------------ the table

    private static final String[] LINE_HEADS = {"", "Order", "Line", "SKU", "Description", "Ordered", "Packed", "Remaining", "On pallets", "Status",
        "Pallets", "Destination"};
    private static final String[] ORDER_HEADS = {"", "Order", "Lines", "Ordered", "Packed", "Remaining", "On pallets", "Status", "Pallets", "Destination"};
    private static final Set<Integer> LINE_RIGHT = Set.of(5, 6, 7, 8);
    private static final Set<Integer> ORDER_RIGHT = Set.of(2, 3, 4, 5, 6);

    private void header() {
        if (headerBuilt && headerForLines == linesView) {
            return;
        }
        headerBuilt = true;
        headerForLines = linesView;
        naturalShown = new double[0];
        String[] heads = linesView ? LINE_HEADS : ORDER_HEADS;
        Set<Integer> right = linesView ? LINE_RIGHT : ORDER_RIGHT;
        GridRow head = table.header();
        head.getChildren().clear();
        head.getChildren().add(GridRow.cell(pickAll, Pos.CENTER, 0));
        for (int i = 1; i < heads.length; i++) {
            Label label = Ui.text(heads[i], "text-xs font-medium");
            head.getChildren().add(GridRow.cell(label, right.contains(i) ? Pos.CENTER_RIGHT : Pos.CENTER_LEFT, 8));
        }
    }

    private static double pillWidth(String status) {
        return 28 + TextMeasure.width(Labels.PACKING_LABEL.get(status), Theme.FONT_MEDIUM, 12) + 2;
    }

    private static double text(String s) {
        return TextMeasure.width(s, Theme.FONT, 14);
    }

    private static double digits(String s) {
        return TextMeasure.width(s, Theme.FONT_TNUM, 14);
    }

    /**
     * The columns are as wide as what is in them, the way a table sizes itself, and share the
     * room that is left in proportion to that width. Long descriptions, lists of pallets and
     * destinations are cut off at a fixed width.
     */
    private void columns(List<Object> rows) {
        String[] heads = linesView ? LINE_HEADS : ORDER_HEADS;
        double[] natural = new double[heads.length];
        for (int i = 1; i < heads.length; i++) {
            natural[i] = TextMeasure.width(heads[i], Theme.FONT_MEDIUM, 12);
        }
        for (Object row : rows) {
            if (!(row instanceof Map<?, ?>)) {
                continue;
            }
            Map<String, Object> m = Docs.map(row);
            if (linesView) {
                String id = Docs.str(m, "id", "");
                double on = onPallets.getOrDefault(id, 0.0);
                natural[1] = Math.max(natural[1], text(FreightStatusModel.orDash(m.get("order_number"))));
                natural[2] = Math.max(natural[2], text(FreightStatusModel.orDash(m.get("order_line"))));
                natural[3] = Math.max(natural[3], TextMeasure.width(FreightStatusModel.orDash(m.get("sku")), Theme.FONT_MEDIUM, 14));
                natural[4] = Math.max(natural[4], text(Docs.str(m, "name", "")));
                natural[5] = Math.max(natural[5], digits(Format.count(Docs.num(m, "quantity"))));
                natural[6] = Math.max(natural[6], 80);
                natural[7] = Math.max(natural[7], digits(Format.count(Docs.num(m, "quantity", 0) - Docs.num(m, "qty_packed", 0))));
                natural[8] = Math.max(natural[8], digits(Format.count(on)));
                natural[9] = Math.max(natural[9], pillWidth(FreightStatusModel.isPacked(m) ? "packed" : "in_packing"));
                natural[10] = Math.max(natural[10], TextMeasure.width(FreightStatusModel.joined(palletsOf.getOrDefault(id, List.of())), Theme.FONT, 12));
                natural[11] = Math.max(natural[11], text(FreightStatusModel.orDash(m.get("destination"))));
            } else {
                String number = Docs.str(m, "order_number", "");
                natural[1] = Math.max(natural[1], TextMeasure.width(number.isEmpty() ? "(no order number)" : number, Theme.FONT_MEDIUM, 14));
                natural[2] = Math.max(natural[2], digits(Format.count(Docs.num(m, "lines"))));
                natural[3] = Math.max(natural[3], digits(Format.count(Docs.num(m, "ordered"))));
                natural[4] = Math.max(natural[4], digits(Format.count(Docs.num(m, "packed"))));
                natural[5] = Math.max(natural[5], digits(Format.count(Docs.num(m, "remaining"))));
                natural[6] = Math.max(natural[6], digits(Format.count(Docs.num(m, "on_pallets"))));
                natural[7] = Math.max(natural[7], pillWidth(Docs.str(m, "status", "in_packing")));
                natural[8] = Math.max(natural[8], TextMeasure.width(FreightStatusModel.joined(Docs.list(m, "pallets")), Theme.FONT, 12));
                natural[9] = Math.max(natural[9], text(FreightStatusModel.joined(Docs.list(m, "destinations"))));
            }
        }
        for (int i = 1; i < natural.length; i++) {
            natural[i] += 16;
        }
        if (linesView) {
            natural[4] = Math.min(natural[4], 256);
            natural[10] = Math.min(natural[10], 192);
            natural[11] = Math.min(natural[11], 160);
        } else {
            natural[8] = Math.min(natural[8], 256);
            natural[9] = Math.min(natural[9], 192);
        }
        if (Arrays.equals(natural, naturalShown)) {
            return;
        }
        naturalShown = natural;
        List<Tracks.Track> tracks = new ArrayList<>();
        tracks.add(Tracks.px(32));
        for (int i = 1; i < natural.length; i++) {
            tracks.add(Tracks.flex(natural[i], natural[i]));
        }
        table.tracks(tracks, 0);
    }

    /** The quantity packed of a line: typed in, sent on leaving the field or on Enter. A refused quantity goes back to what it was. */
    private final class PackedInput extends Input {
        private String seenLine;
        private double seen = Double.NaN;
        private Map<String, Object> line;
        private String sent;

        PackedInput() {
            cls("tnum wh-input-sm");
            tid("qty-packed");
            setStyle("-fx-alignment: center-right;");
            Ui.fixed(this, 80, -1);
            focusedProperty().addListener((o, a, focused) -> {
                if (!focused && getScene() != null && line != null) {
                    commit();
                }
            });
            addEventFilter(KeyEvent.KEY_PRESSED, e -> {
                if (e.getCode() == KeyCode.ENTER) {
                    commit();
                    table.requestFocus();
                    e.consume();
                } else if (e.getCode() == KeyCode.ESCAPE) {
                    value(stored());
                }
            });
        }

        private String stored() {
            return FreightColumns.text(line == null ? null : line.get("qty_packed"));
        }

        void show(Map<String, Object> l, double on) {
            String id = Docs.str(l, "id", "");
            double qty = Docs.num(l, "qty_packed", 0);
            line = l;
            if (!id.equals(seenLine) || qty != seen) {
                seenLine = id;
                seen = qty;
                sent = null;
                value(stored());
            }
            String sku = Docs.str(l, "sku", "");
            label("Quantity packed of " + (!sku.isEmpty() ? sku : Docs.str(l, "name", "")));
            Hint.set(this, FreightStatusModel.packedTip(on));
        }

        private void commit() {
            Map<String, Object> at = line;
            if (getText().equals(sent)) {
                return;
            }
            sent = null;
            String before = stored();
            Long qty = FreightStatusModel.packedEdit(getText(), Docs.num(at, "qty_packed", 0));
            if (qty == null) {
                value(before);
                return;
            }
            sent = getText();
            store.whAct(FreightStatusModel.packedAction(Docs.str(at, "id"), qty), true).thenRun(ok -> {
                sent = null;
                if (!ok && line != null && Docs.str(at, "id", "").equals(Docs.str(line, "id"))) {
                    value(before);
                }
            });
        }
    }

    private final class StatusRow extends RowList.Row<Object> {
        private final Check pick = new Check();
        private final List<Label> labels = new ArrayList<>();
        private final PackedInput packedInput = new PackedInput();
        private final PackingPill pill = new PackingPill("in_packing");
        private final Label note = Ui.text("", "text-xs text-muted-foreground");
        private int builtFor = -1;
        private String id = "";

        StatusRow(TrackSet tracks) {
            super(tracks, 37);
            cls("row-line");
            note.setManaged(false);
            note.setPadding(new Insets(0, 12, 0, 12));
            pick.onChange(on -> toggle(id));
        }

        private Label label(String classes, Pos at) {
            Label l = Ui.text("", "text-sm" + (classes.isEmpty() ? "" : " " + classes));
            l.setTextOverrun(OverrunStyle.ELLIPSIS);
            labels.add(l);
            getChildren().add(GridRow.cell(l, at, 8));
            return l;
        }

        private void build(int kind) {
            builtFor = kind;
            labels.clear();
            getChildren().clear();
            if (kind == 2) {
                getChildren().add(note);
                return;
            }
            getChildren().add(GridRow.cell(pick, Pos.CENTER, 0));
            if (kind == 0) {
                label("", Pos.CENTER_LEFT);
                label("", Pos.CENTER_LEFT);
                label("font-medium", Pos.CENTER_LEFT);
                label("text-muted-foreground", Pos.CENTER_LEFT);
                label("tnum", Pos.CENTER_RIGHT);
                getChildren().add(GridRow.cell(packedInput, Pos.CENTER_RIGHT, 8));
                label("tnum", Pos.CENTER_RIGHT);
                label("tnum", Pos.CENTER_RIGHT);
                getChildren().add(GridRow.cell(pill, Pos.CENTER_LEFT, 8));
                Label on = label("text-muted-foreground", Pos.CENTER_LEFT);
                on.getStyleClass().remove("text-sm");
                on.getStyleClass().add("text-xs");
                label("", Pos.CENTER_LEFT);
            } else {
                label("font-medium", Pos.CENTER_LEFT);
                label("tnum", Pos.CENTER_RIGHT);
                label("tnum", Pos.CENTER_RIGHT);
                label("tnum", Pos.CENTER_RIGHT);
                label("tnum", Pos.CENTER_RIGHT);
                label("tnum", Pos.CENTER_RIGHT);
                getChildren().add(GridRow.cell(pill, Pos.CENTER_LEFT, 8));
                Label on = label("text-muted-foreground", Pos.CENTER_LEFT);
                on.getStyleClass().remove("text-sm");
                on.getStyleClass().add("text-xs");
                label("", Pos.CENTER_LEFT);
            }
        }

        @Override
        protected void layoutChildren() {
            if (builtFor == 2) {
                note.resizeRelocate(0, 0, getWidth(), getHeight() - 1);
            } else {
                super.layoutChildren();
            }
        }

        @Override
        protected void show(Object item, int index) {
            if (item instanceof Cut cut) {
                if (builtFor != 2) {
                    build(2);
                }
                Tid.set(this, "freight-status-cut");
                note.setText(FreightStatusModel.cutText(cut.rows()));
                return;
            }
            Map<String, Object> m = Docs.map(item);
            int kind = linesView ? 0 : 1;
            if (builtFor != kind) {
                build(kind);
            }
            if (linesView) {
                id = Docs.str(m, "id", "");
                Tid.set(this, "freight-status-row");
                Data.set(this, "line", id);
                double on = onPallets.getOrDefault(id, 0.0);
                String sku = Docs.str(m, "sku", "");
                pick.label("Select " + (!sku.isEmpty() ? sku : Docs.str(m, "name", "")));
                labels.get(0).setText(FreightStatusModel.orDash(m.get("order_number")));
                labels.get(1).setText(FreightStatusModel.orDash(m.get("order_line")));
                labels.get(2).setText(FreightStatusModel.orDash(m.get("sku")));
                labels.get(3).setText(Docs.str(m, "name", ""));
                labels.get(4).setText(Format.count(Docs.num(m, "quantity")));
                packedInput.show(m, on);
                labels.get(5).setText(Format.count(Docs.num(m, "quantity", 0) - Docs.num(m, "qty_packed", 0)));
                labels.get(6).setText(Format.count(on));
                pill.status(FreightStatusModel.isPacked(m) ? "packed" : "in_packing");
                labels.get(7).setText(FreightStatusModel.joined(palletsOf.getOrDefault(id, List.of())));
                labels.get(8).setText(FreightStatusModel.orDash(m.get("destination")));
            } else {
                id = Docs.str(m, "order_number", "");
                Tid.set(this, "order-status-row");
                Data.set(this, "line", id);
                pick.label("Select order " + (!id.isEmpty() ? id : "without a number"));
                labels.get(0).setText(!id.isEmpty() ? id : "(no order number)");
                labels.get(1).setText(Format.count(Docs.num(m, "lines")));
                labels.get(2).setText(Format.count(Docs.num(m, "ordered")));
                labels.get(3).setText(Format.count(Docs.num(m, "packed")));
                labels.get(4).setText(Format.count(Docs.num(m, "remaining")));
                labels.get(5).setText(Format.count(Docs.num(m, "on_pallets")));
                pill.status(Docs.str(m, "status", "in_packing"));
                labels.get(6).setText(FreightStatusModel.joined(Docs.list(m, "pallets")));
                labels.get(7).setText(FreightStatusModel.joined(Docs.list(m, "destinations")));
            }
            pick.checked(picked.contains(id));
        }
    }
}
