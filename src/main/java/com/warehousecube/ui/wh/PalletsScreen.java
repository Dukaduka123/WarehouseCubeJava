package com.warehousecube.ui.wh;

import com.warehousecube.ui.kit.Btn;
import com.warehousecube.ui.kit.Check;
import com.warehousecube.ui.kit.Icons;
import com.warehousecube.ui.kit.Input;
import com.warehousecube.ui.kit.Lucide;
import com.warehousecube.ui.kit.NativeSelect;
import com.warehousecube.ui.kit.Pill;
import com.warehousecube.ui.kit.Tid;
import com.warehousecube.ui.kit.Tone;
import com.warehousecube.ui.kit.Ui;
import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.lib.Js;
import com.warehousecube.ui.state.AppState;
import com.warehousecube.ui.state.Store;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.OverrunStyle;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

/**
 * The Pallets section: every physical pallet by its label, what is on it, how it is (or could
 * be) built. What was recorded, what was measured, what is estimated and what is only
 * proposed are kept apart and named.
 */
public final class PalletsScreen extends Page {
    private final Store store;
    private final Memo memo = new Memo();

    private final Label countLabel = Tid.set(Ui.text("", "text-xs text-muted-foreground"), "pallet-count");
    private final Input newLabel = new Input().placeholder("Label (empty: generate one)").label("Label of the new pallet").tid("new-pallet-label");
    private final Btn newButton = new Btn("New", Lucide.PLUS).size(Btn.Size.SM).iconSize(16).tid("new-pallet");
    private final Btn markPacked = new Btn("Mark Packed").variant(Btn.Variant.OUTLINE).size(Btn.Size.SM).tid("pallets-mark-packed");
    private final Btn markInPacking = new Btn("In Packing").variant(Btn.Variant.OUTLINE).size(Btn.Size.SM);
    private final Btn printLabels = new Btn("Labels", Lucide.PRINTER).variant(Btn.Variant.GHOST).size(Btn.Size.SM).iconSize(16).tid("print-labels");
    private final Btn exportButton = new Btn("Excel", Lucide.FILE_SPREADSHEET).variant(Btn.Variant.GHOST).size(Btn.Size.SM).iconSize(16).tid("export-pallets");
    private final Input search = new Input().placeholder("Scan or type a pallet label, SKU or order").label("Find a pallet").tid("pallet-search");
    private final NativeSelect filterSelect = new NativeSelect().label("Show pallets").tid("pallet-filter");
    private final ListView<Map<String, Object>> list = new ListView<>();
    private final Label noMatch = Ui.text("No pallet matches.", "text-sm text-muted-foreground");
    private final Input seed = new Input("1").cls("tnum wh-input-sm").tid("sim-seed");
    private final Btn simulate = new Btn("Simulate", Lucide.DICES).variant(Btn.Variant.OUTLINE).size(Btn.Size.SM).iconSize(16).tid("simulate");
    private final Btn simulateClear = new Btn("Remove").variant(Btn.Variant.GHOST).size(Btn.Size.SM).tid("simulate-clear");
    private final VBox centre = new VBox();
    private final VBox slot = new VBox();

    private Set<String> picked = new HashSet<>();
    private String filter = "all";
    private List<Map<String, Object>> views = List.of();
    private String selected;
    private String lengthUnit = "in";
    private PalletDetail detail;
    private String detailLabel;

    public PalletsScreen(Store store) {
        super("section-pallets-page");
        this.store = store;
        WhStyles.add(this);
        getChildren().addAll(side(), Ui.grow(centre()));
        Watch.on(this, store, s -> new Object[] {s.wh(), Docs.maps(s.project(), "pallets"), Docs.maps(s.project(), "lines"), s.palletLabel(),
            s.whBusy(), Store.lengthUnit(s), Store.weightUnit(s), s.boot()}, this::render);
    }

    // ------------------------------------------------------------------ the column at the left

    private Side side() {
        newLabel.addEventHandler(KeyEvent.KEY_PRESSED, e -> {
            if (e.getCode() == KeyCode.ENTER) {
                create();
            }
        });
        newButton.onClick(this::create);
        HBox make = new HBox(8, Ui.grow(newLabel), newButton);
        make.setAlignment(Pos.CENTER_LEFT);
        newButton.setMinWidth(Region.USE_PREF_SIZE);

        markPacked.onClick(() -> mark("packed"));
        markInPacking.onClick(() -> mark("in_packing"));
        printLabels.onClick(() -> {
            List<String> chosen = PalletsModel.chosen(views, picked);
            store.printPallets("labels", chosen.isEmpty() ? Docs.of() : Docs.of("labels", new ArrayList<Object>(chosen)));
        });
        exportButton.onClick(store::exportPallets);
        FlowRow actions = new FlowRow(6, markPacked, markInPacking, printLabels, exportButton);
        Block head = new Block("Pallets", make, actions).action(countLabel);

        search.onInput(text -> render());
        search.addEventHandler(KeyEvent.KEY_PRESSED, e -> {
            if (e.getCode() == KeyCode.ENTER) {
                scan();
            }
        });
        for (Map.Entry<String, String> f : PalletsModel.FILTERS.entrySet()) {
            filterSelect.option(f.getKey(), f.getValue());
        }
        filterSelect.value(filter);
        filterSelect.setMaxWidth(Double.MAX_VALUE);
        filterSelect.onChange(v -> {
            filter = v;
            render();
        });
        VBox find = new VBox(8, search, filterSelect);
        find.getStyleClass().add("wh-find");

        Tid.set(list, "pallet-list");
        list.getStyleClass().add("wh-list");
        list.setCellFactory(v -> new PalletCell());
        list.setFocusTraversable(false);
        list.setMinHeight(96);
        list.setPrefHeight(96);
        noMatch.setPadding(new Insets(24, 12, 24, 12));
        list.setPlaceholder(noMatch);
        VBox.setVgrow(list, Priority.ALWAYS);

        Label seedLabel = Ui.text("Seed", "text-xs text-muted-foreground");
        seedLabel.setLabelFor(seed);
        Ui.fixed(seed, 64, -1);
        simulate.onClick(() -> store.whAct(Docs.of("type", "simulate", "seed", PalletsModel.seed(seed.getText()))));
        simulateClear.onClick(() -> store.whAct(Docs.of("type", "simulate_clear")));
        HBox sim = new HBox(8, seedLabel, seed, simulate, simulateClear);
        sim.setAlignment(Pos.CENTER_LEFT);
        Block simulated = new Block("Simulated picking",
                Ui.wrapped("For trying the planner without real pallet data: puts the boxes that are on no pallet on random, partly filled pallets "
                        + "labelled SIM-. Recorded pallets are never changed.", "text-xs text-muted-foreground"), sim).cls("wh-block-top").noBorder();

        Side side = new Side(head, find, list, simulated);
        side.setFitToHeight(true);
        return side;
    }

    private Node centre() {
        WhError error = new WhError(store);
        VBox errorBox = new VBox(error);
        errorBox.setPadding(new Insets(12, 12, 0, 12));
        errorBox.visibleProperty().bind(error.managedProperty());
        errorBox.managedProperty().bind(error.managedProperty());
        slot.setMinSize(0, 0);
        VBox.setVgrow(slot, Priority.ALWAYS);
        centre.setMinSize(0, 0);
        centre.getChildren().addAll(errorBox, slot);
        return centre;
    }

    // ------------------------------------------------------------------ what the buttons do

    private void create() {
        String label = Js.trim(newLabel.getText());
        Map<String, Object> action = label.isEmpty() ? Docs.of("type", "pallet_create") : Docs.of("type", "pallet_create", "label", label);
        store.whAct(action).thenRun(ok -> {
            if (ok) {
                newLabel.value("");
                List<Map<String, Object>> pallets = Docs.maps(store.get().project(), "pallets");
                if (!pallets.isEmpty()) {
                    store.selectPallet(Docs.str(pallets.get(pallets.size() - 1), "label"));
                }
            }
        });
    }

    private void mark(String status) {
        List<String> chosen = PalletsModel.chosen(views, picked);
        store.whAct(Docs.of("type", "pallet_status", "labels", new ArrayList<Object>(chosen), "status", status)).thenRun(ok -> {
            if (ok) {
                picked = new HashSet<>();
                render();
            }
        });
    }

    private void scan() {
        Map<String, Object> hit = PalletsModel.scanHit(views, PalletsModel.needle(search.getText()));
        if (hit != null) {
            store.selectPallet(Docs.str(hit, "label"));
            search.value("");
            render();
        }
    }

    private void toggle(String label) {
        Set<String> next = new HashSet<>(picked);
        if (!next.remove(label)) {
            next.add(label);
        }
        picked = next;
        render();
    }

    // ------------------------------------------------------------------ bringing the screen in line with the state

    private void render() {
        Watch.keepingFocus(this, this::draw);
    }

    private void draw() {
        AppState s = store.get();
        Map<String, Object> wh = s.wh();
        List<Map<String, Object>> pallets = Docs.maps(s.project(), "pallets");
        List<Map<String, Object>> lines = Docs.maps(s.project(), "lines");
        boolean busy = s.whBusy();
        views = Docs.maps(wh, "views");
        selected = s.palletLabel();
        lengthUnit = Store.lengthUnit(s);
        Map<String, Object> view = selected == null ? null : Docs.byKey(views, "label", selected);
        Map<String, Object> pallet = selected == null ? null : Docs.byKey(pallets, "label", selected);
        List<String> chosen = PalletsModel.chosen(views, picked);
        boolean simulated = views.stream().anyMatch(v -> Vals.truthy(v, "simulated"));

        countLabel.setText(PalletsModel.countText(wh));
        newButton.disabled(busy);
        markPacked.disabled(chosen.isEmpty() || busy);
        markInPacking.disabled(chosen.isEmpty() || busy);
        printLabels.disabled(views.stream().allMatch(v -> Vals.num(v, "boxes") == 0));
        exportButton.disabled(views.isEmpty());
        simulate.disabled(busy || PalletsModel.freeBoxes(wh) <= 0);
        simulateClear.disabled(busy);
        simulateClear.setVisible(simulated);
        simulateClear.setManaged(simulated);

        if (memo.changed("filter", views.size())) {
            List<NativeSelect.Option> options = new ArrayList<>();
            for (Map.Entry<String, String> f : PalletsModel.FILTERS.entrySet()) {
                options.add(new NativeSelect.Option(f.getKey(), "all".equals(f.getKey()) ? PalletsModel.allLabel(views.size()) : f.getValue()));
            }
            filterSelect.options(options);
            filterSelect.value(filter);
        }
        List<Map<String, Object>> shown = PalletsModel.shown(views, filter, PalletsModel.needle(search.getText()));
        if (!sameItems(list.getItems(), shown)) {
            list.getItems().setAll(shown);
        }
        list.refresh();

        if (view != null && pallet != null) {
            String label = Docs.str(view, "label");
            if (detail == null || !label.equals(detailLabel)) {
                detail = new PalletDetail(store);
                detailLabel = label;
                slot.getChildren().setAll(Ui.grow(detail));
            } else if (!slot.getChildren().contains(detail)) {
                slot.getChildren().setAll(Ui.grow(detail));
            }
            detail.update(view, pallet, PalletsModel.others(views, label));
            memo.forget("empty");
        } else {
            detail = null;
            detailLabel = null;
            if (memo.changed("empty", lines.isEmpty(), views.isEmpty())) {
                slot.getChildren().setAll(empty(lines.isEmpty(), views.isEmpty()));
            }
        }
    }

    private static boolean sameItems(List<Map<String, Object>> a, List<Map<String, Object>> b) {
        if (a.size() != b.size()) {
            return false;
        }
        for (int i = 0; i < a.size(); i++) {
            if (a.get(i) != b.get(i)) {
                return false;
            }
        }
        return true;
    }

    private Node empty(boolean noFreight, boolean noPallets) {
        if (noFreight) {
            return new Empty("No freight yet").words("Import a manifest first. A manifest with a pallet label column creates the pallets too.")
                    .buttons(new Btn("Go to Freight").onClick(() -> store.setSection("freight")));
        }
        Label note = Ui.wrapped("A pallet is identified by its own label. A SKU never identifies a box or a pallet.", "text-xs");
        HBox identity = new HBox(6, Icons.of(Lucide.BOXES, 16), note);
        identity.setAlignment(Pos.CENTER);
        return new Empty(noPallets ? "No pallets yet" : "Choose a pallet")
                .words(noPallets ? "Pallets come with an imported manifest (a pallet label column), or make one here and put packed boxes on it."
                        : "Pick a pallet on the left, or scan its label.")
                .add(identity);
    }

    // ------------------------------------------------------------------ a row of the list

    private final class PalletCell extends ListCell<Map<String, Object>> {
        private final Check pick = new Check();
        private final Label name = Ui.text("", "text-sm font-medium");
        private final Pill simulatedPill = new Pill(Tone.WARNING, "SIMULATED").icon(false);
        private final Pill exceptionPill = new Pill(Tone.DANGER, "Exception");
        private final Pill emptyPill = new Pill("Empty");
        private final PackingPill packing = new PackingPill("in_packing");
        private final LoadingPill loading = new LoadingPill("not_ready");
        private final Label summary = Ui.text("", "text-xs text-muted-foreground");
        private final HBox first = new HBox(6, name);
        private final FlowRow pills = new FlowRow(4);
        private final VBox button = new VBox(2, first, pills, summary);
        private final HBox row = new HBox(8, pick, button);
        private String label = "";

        PalletCell() {
            getStyleClass().add("wh-list-cell");
            name.setMinWidth(0);
            name.setTextOverrun(OverrunStyle.ELLIPSIS);
            summary.setMinWidth(0);
            summary.setMaxWidth(Double.MAX_VALUE);
            summary.setTextOverrun(OverrunStyle.ELLIPSIS);
            first.setAlignment(Pos.CENTER_LEFT);
            button.setMinWidth(0);
            button.setFillWidth(true);
            HBox.setHgrow(button, Priority.ALWAYS);
            HBox.setMargin(pick, new Insets(4, 0, 0, 0));
            row.getStyleClass().add("wh-pallet-row");
            row.setAlignment(Pos.TOP_LEFT);
            Tid.set(button, "pallet-row");
            Press.on(button, () -> store.selectPallet(label));
            pick.onChange(on -> toggle(label));
            setPrefWidth(0);
        }

        @Override
        protected void updateItem(Map<String, Object> v, boolean empty) {
            super.updateItem(v, empty);
            if (empty || v == null) {
                setGraphic(null);
                return;
            }
            label = Docs.str(v, "label", "");
            Data.set(button, "label", label);
            pick.label("Select " + label);
            pick.checked(picked.contains(label));
            name.setText(label);
            first.getChildren().setAll(name);
            if (Vals.truthy(v, "simulated")) {
                first.getChildren().add(simulatedPill);
            }
            if (Vals.truthy(v, "exception")) {
                first.getChildren().add(exceptionPill);
            }
            if ("empty".equals(v.get("state"))) {
                pills.getChildren().setAll(emptyPill);
            } else {
                packing.status(Docs.str(v, "packing_status"));
                loading.status(Docs.str(v, "loading_status"));
                pills.getChildren().setAll(packing, loading);
            }
            summary.setText(PalletsModel.rowSummary(v, lengthUnit));
            Ui.toggleCls(row, "wh-row-selected", label.equals(selected));
            setGraphic(row);
        }
    }
}
