package com.warehousecube.ui.truck;

import com.warehousecube.ui.kit.Btn;
import com.warehousecube.ui.kit.Callout;
import com.warehousecube.ui.kit.DropMenu;
import com.warehousecube.ui.kit.Icons;
import com.warehousecube.ui.kit.Input;
import com.warehousecube.ui.kit.Lucide;
import com.warehousecube.ui.kit.Pill;
import com.warehousecube.ui.kit.Switch;
import com.warehousecube.ui.kit.Tid;
import com.warehousecube.ui.kit.Tip;
import com.warehousecube.ui.kit.Tone;
import com.warehousecube.ui.kit.Ui;
import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.lib.Format;
import com.warehousecube.ui.lib.Project;
import com.warehousecube.ui.lib.Units;
import com.warehousecube.ui.state.AppState;
import com.warehousecube.ui.state.Store;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.text.TextAlignment;

/**
 * The left panel of the Truck section: 1 Truck, 2 Freight, 3 Optimize. The numbers are the
 * workflow. The steps scroll; the action of step 3 stays in view at the foot of the panel.
 */
public final class LeftPanel extends VBox {
    private final Store store;

    public LeftPanel(Store store) {
        this.store = store;
        Bits.root(this);
        Tid.set(this, "left-panel");
        setAccessibleText("Truck and freight");
        Ui.fixed(this, 320, -1);
        Ui.cls(this, "border-r bg-background");
        VBox steps = new VBox(truckStep(), freightStep(), new OptimizeStep(store).node());
        steps.setFillWidth(true);
        ScrollPane scroll = new ScrollPane(steps);
        scroll.setFitToWidth(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        scroll.setFocusTraversable(false);
        scroll.setMinHeight(0);
        VBox.setVgrow(scroll, Priority.ALWAYS);
        getChildren().addAll(scroll, new OptimizeAction(store));
    }

    /** One numbered step: its number in a circle (a check mark once it is done), its title and what belongs to it. */
    static VBox step(Store store, int n, String title, Function<AppState, Boolean> done, String testId, Node... children) {
        StackPane badge = new StackPane();
        badge.getStyleClass().add("step-badge");
        Ui.fixed(badge, 20, 20);
        HBox heading = Ui.row(2, badge, Ui.text(title, "text-sm font-medium"));
        VBox.setMargin(heading, new Insets(0, 0, 8, 0));
        VBox section = new VBox(heading);
        section.getChildren().addAll(children);
        section.setFillWidth(true);
        Ui.cls(section, "border-b");
        Ui.pad(section, 3);
        section.setAccessibleText("Step " + n + ": " + title);
        Ui.watch(badge, store.select(done), isDone -> {
            Ui.pseudo(badge, "done", isDone);
            badge.getChildren().setAll(isDone ? Icons.of(Lucide.CHECK, 12) : Ui.text(String.valueOf(n), "text-xs font-medium leading-none"));
            Bits.data(section, "done", isDone);
            badge.setAccessibleText(isDone ? "Step " + n + ", done" : "Step " + n);
        });
        return Tid.set(section, testId);
    }

    private static List<Map<String, Object>> trucks(AppState s) {
        return Docs.maps(s.project(), "trucks");
    }

    // ------------------------------------------------------------------ 1 truck

    private Node truckStep() {
        VBox body = Bits.live(new VBox(), store, s -> new Object[] {trucks(s).isEmpty()}, s -> {
            if (trucks(s).isEmpty()) {
                Label words = Ui.wrapped("Choose the truck or trailer you are loading.", "text-sm text-muted-foreground");
                VBox.setMargin(words, new Insets(0, 0, 8, 0));
                return List.of(words, Bits.wide(new Btn("Add truck", Lucide.PLUS).cls("h-10").tid("add-truck").onClick(() -> store.openDialog("addTruck"))));
            }
            VBox list = Bits.live(Tid.set(new VBox(4), "truck-list"), store,
                    x -> new Object[] {trucks(x), id(Store.activeTruck(x)), TruckModel.multi(x)}, this::truckRows);
            Btn add = Bits.wide(new Btn("Add truck", Lucide.PLUS).variant(Btn.Variant.OUTLINE).size(Btn.Size.SM).tid("add-truck")
                    .onClick(() -> store.openDialog("addTruck")));
            VBox summary = Bits.live(new VBox(), store,
                    x -> new Object[] {Store.activeTruck(x), x.usableVolumeM3(), Store.lengthUnit(x), Store.weightUnit(x)}, this::truckSummary);
            VBox problems = Bits.live(new VBox(), store, x -> new Object[] {x.truckProblems()}, this::truckProblems);
            VBox all = new VBox(list, Bits.top(add, 8), summary, problems);
            all.setFillWidth(true);
            return List.of(all);
        });
        return step(store, 1, "Truck", TruckModel::truckStepDone, "step-truck", body);
    }

    private static Object id(Map<String, Object> doc) {
        return doc == null ? null : doc.get("id");
    }

    private List<Node> truckRows(AppState s) {
        List<Map<String, Object>> trucks = trucks(s);
        Object active = id(Store.activeTruck(s));
        boolean multi = TruckModel.multi(s);
        List<Node> rows = new ArrayList<>();
        for (int i = 0; i < trucks.size(); i++) {
            rows.add(truckRow(trucks.get(i), Docs.same(trucks.get(i).get("id"), active), multi, i, trucks.size()));
        }
        return rows;
    }

    private Node truckRow(Map<String, Object> truck, boolean active, boolean multi, int index, int total) {
        String truckId = Docs.str(truck, "id");
        String name = Docs.str(truck, "name", "");
        HBox row = new HBox();
        row.getStyleClass().add("truck-row");
        Ui.pseudo(row, "current", active);
        Tid.set(row, "truck-row");
        Bits.data(row, "active", active);

        Label nameLabel = Ui.text(name, "text-sm font-medium");
        nameLabel.setMinWidth(0);
        nameLabel.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(nameLabel, Priority.ALWAYS);
        Clickable choose = new Clickable(Bits.radio(active), nameLabel).cls("row-button").onClick(() -> store.setActiveTruck(truckId));
        if (multi) {
            Label position = Ui.text("#" + (index + 1), "tnum text-xs text-muted-foreground");
            position.setMinWidth(Region.USE_PREF_SIZE);
            choose.getChildren().add(position);
        }
        choose.setMinWidth(0);
        Bits.focusKey(choose, "truck-choose");
        Bits.data(choose, "pressed", active);
        Tip.install(choose, TruckModel.rowTitle(multi));
        HBox.setHgrow(choose, Priority.ALWAYS);

        DropMenu menu = new DropMenu().align(DropMenu.Align.END);
        Btn more = new Btn(Lucide.MORE_HORIZONTAL).variant(Btn.Variant.GHOST).size(Btn.Size.ICON_SM).label("Actions for " + name).tid("truck-menu");
        more.onClick(() -> {
            menu.clear();
            menu.item("Edit dimensions…", Lucide.PENCIL, () -> store.openDialog("editTruck", truckId)).tid("truck-edit");
            menu.item("Rename", () -> store.loop().post(() -> rename(row, choose, more, truck))).tid("truck-rename");
            menu.item("Duplicate", Lucide.COPY, () -> store.duplicateTruck(truckId)).tid("truck-duplicate");
            if (total > 1) {
                menu.item("Load earlier", Lucide.ARROW_UP, () -> store.moveTruck(truckId, -1)).disabled(index == 0);
                menu.item("Load later", Lucide.ARROW_DOWN, () -> store.moveTruck(truckId, 1)).disabled(index == total - 1);
            }
            menu.separator();
            menu.item("Remove", Lucide.TRASH_2, () -> store.removeTruck(truckId)).destructive().tid("truck-remove");
            menu.toggle(more);
        });
        row.getChildren().addAll(choose, more);
        return row;
    }

    /** Turn the name of a row into a text field: Enter or leaving commits, Escape cancels. */
    private void rename(HBox row, Clickable choose, Btn more, Map<String, Object> truck) {
        if (row.getScene() == null || !row.getChildren().contains(choose)) {
            return;
        }
        Input field = new Input(Docs.str(truck, "name", "")).cls("rename-input").label("Truck name").tid("truck-rename-input");
        HBox.setHgrow(field, Priority.ALWAYS);
        boolean[] finished = {false};
        Function<Boolean, Void> finish = commit -> {
            if (finished[0]) {
                return null;
            }
            finished[0] = true;
            String name = commit ? TruckModel.renameTo(field.getText(), truck, trucks(store.get())) : null;
            if (row.getChildren().contains(field)) {
                row.getChildren().setAll(choose, more);
            }
            if (name != null) {
                store.updateTruck(Docs.with(truck, "name", name));
            }
            return null;
        };
        field.addEventHandler(KeyEvent.KEY_PRESSED, e -> {
            if (e.getCode() == KeyCode.ENTER) {
                finish.apply(true);
                e.consume();
            } else if (e.getCode() == KeyCode.ESCAPE) {
                finish.apply(false);
                e.consume();
            }
        });
        field.focusedProperty().addListener((o, was, focused) -> {
            if (was && !focused) {
                finish.apply(true);
            }
        });
        row.getChildren().setAll(field, more);
        field.requestFocus();
        field.selectAll();
    }

    private List<Node> truckSummary(AppState s) {
        Map<String, Object> truck = Store.activeTruck(s);
        if (truck == null) {
            return List.of();
        }
        String length = Store.lengthUnit(s);
        String weight = Store.weightUnit(s);
        VBox facts = new VBox(4);
        facts.getChildren().add(Bits.pair("Inside L × W × H", Tid.set(Bits.value(TruckModel.dimsText(truck, length), "text-sm tnum"), "truck-dims"), 2));
        facts.getChildren().add(Bits.pair("Payload", Bits.value(TruckModel.payloadText(truck, weight), "text-sm tnum"), 2));
        facts.getChildren().add(Bits.pair("Door W × H", Bits.value(TruckModel.doorText(truck, length), "text-sm tnum"), 2));
        if (s.usableVolumeM3() != null) {
            facts.getChildren().add(Bits.pair("Usable volume", Bits.value(Units.formatVolume(s.usableVolumeM3(), length), "text-sm tnum"), 2));
        }
        String builtIn = TruckModel.builtInText(truck);
        if (builtIn != null) {
            facts.getChildren().add(Bits.pair("Built in", Bits.value(builtIn, "text-sm"), 2));
        }
        boolean verified = Docs.bool(truck, "verified");
        Switch toggle = new Switch().checked(verified).label("Verified dimensions").tid("verified-toggle")
                .onChange(v -> store.updateTruck(Docs.with(truck, "verified", v)));
        HBox verify = Bits.switchRow("Verified dimensions", toggle, 2);
        Ui.cls(verify, "border-t");
        verify.setPadding(new Insets(8, 0, 0, 0));
        VBox card = new VBox(facts, Bits.top(verify, 8));
        if (!verified) {
            Label words = Ui.wrapped(TruckModel.unverifiedNotice(truck), "text-xs");
            HBox.setHgrow(words, Priority.ALWAYS);
            Label sign = Ui.text("⚠", "text-xs");
            sign.setMinWidth(Region.USE_PREF_SIZE);
            HBox notice = new HBox(6, sign, words);
            notice.setAlignment(Pos.TOP_LEFT);
            Ui.cls(notice, "text-warning-fg");
            card.getChildren().add(Bits.top(Tid.set(notice, "unverified-notice"), 6));
        }
        Btn edit = Bits.wide(new Btn("Edit truck", Lucide.PENCIL).variant(Btn.Variant.GHOST).size(Btn.Size.SM).tid("edit-truck")
                .onClick(() -> store.openDialog("editTruck", Docs.str(truck, "id"))));
        card.getChildren().add(Bits.top(edit, 6));
        Ui.cls(card, "panel");
        Ui.pad(card, 2.5);
        card.setFillWidth(true);
        return List.of(Bits.top(Tid.set(card, "truck-summary"), 8));
    }

    private List<Node> truckProblems(AppState s) {
        if (s.truckProblems().isEmpty()) {
            return List.of();
        }
        List<String> messages = new ArrayList<>();
        for (Map<String, Object> p : s.truckProblems()) {
            messages.add(Docs.str(p, "message", ""));
        }
        Callout callout = new Callout(Tone.DANGER, "This truck cannot be used yet").body(Bits.bullets(messages, "text-sm", 0)).tid("truck-problems-panel");
        return List.of(Bits.top(callout, 8));
    }

    // ------------------------------------------------------------------ 2 freight

    private Node freightStep() {
        VBox body = Bits.live(new VBox(), store,
                s -> new Object[] {Docs.list(s.project(), "lines"), s.project().get("import_info"), s.lineProblems(), Store.lengthUnit(s), Store.weightUnit(s)},
                this::freight);
        body.setFillWidth(true);
        return step(store, 2, "Freight", TruckModel::freightStepDone, "step-freight", body);
    }

    private static Button link(String text, String testId, Runnable action) {
        Button b = new Button(text);
        b.getStyleClass().setAll("link-xs");
        b.setMnemonicParsing(false);
        b.setOnAction(e -> action.run());
        return Tid.set(b, testId);
    }

    private List<Node> freight(AppState s) {
        List<Map<String, Object>> lines = Docs.maps(s.project(), "lines");
        boolean has = !lines.isEmpty();
        String length = Store.lengthUnit(s);
        String weight = Store.weightUnit(s);
        List<Node> out = new ArrayList<>();
        out.add(Bits.wide(new Btn(TruckModel.importLabel(has), Lucide.UPLOAD).variant(has ? Btn.Variant.OUTLINE : Btn.Variant.DEFAULT).cls("h-10")
                .tid("import-button").onClick(store::chooseImportFile)));
        Label drop = Ui.wrapped("or drop an .xlsx, .xls or .csv file anywhere in this window", "text-xs text-muted-foreground");
        drop.setTextAlignment(TextAlignment.CENTER);
        drop.setAlignment(Pos.CENTER);
        drop.setMaxWidth(Double.MAX_VALUE);
        out.add(Bits.top(drop, 6));
        HBox template = new HBox(4, Icons.of(Lucide.DOWNLOAD, 14, "text-muted-foreground"), Ui.text("Download template:", "text-xs text-muted-foreground"),
                link("Excel", "template-xlsx", () -> store.downloadTemplate("xlsx")), link("CSV", "template-csv", () -> store.downloadTemplate("csv")));
        template.setAlignment(Pos.CENTER);
        out.add(Bits.top(template, 6));

        if (has) {
            Project.FreightTotals totals = Project.freightTotals(lines);
            VBox card = new VBox();
            String file = TruckModel.importInfoText(Docs.map(s.project(), "import_info"));
            if (file != null) {
                Label words = Ui.text(file, "text-xs");
                words.setMinWidth(0);
                HBox.setHgrow(words, Priority.ALWAYS);
                Tip.install(words, Docs.str(Docs.map(s.project(), "import_info"), "filename"));
                HBox from = Ui.row(1.5, Icons.of(Lucide.FILE_SPREADSHEET, 14), words);
                Ui.cls(from, "text-muted-foreground");
                VBox.setMargin(from, new Insets(0, 0, 6, 0));
                card.getChildren().add(from);
            }
            VBox facts = new VBox(4);
            facts.getChildren().add(Bits.pair("Records", Tid.set(Bits.value(Format.count(totals.records()), "text-sm tnum"), "freight-records"), 2));
            facts.getChildren().add(Bits.pair("Units", Tid.set(Bits.value(Format.count(totals.units()), "text-sm tnum"), "freight-units"), 2));
            facts.getChildren().add(Bits.pair("Volume", Bits.value(Units.formatVolume(totals.volumeM3(), length), "text-sm tnum"), 2));
            facts.getChildren().add(Bits.pair("Known weight", Bits.value(TruckModel.knownWeightText(totals, weight), "text-sm tnum"), 2));
            if (totals.missingWeightRecords() > 0) {
                facts.getChildren().add(Bits.pair("Weight unknown", Bits.value(Format.plural(totals.missingWeightRecords(), "record"), "text-sm tnum"), 2));
            }
            card.getChildren().add(facts);
            int attention = TruckModel.attention(s.lineProblems());
            int errors = TruckModel.errors(s.lineProblems());
            if (attention > 0) {
                VBox notes = new VBox(new Pill(errors > 0 ? Tone.DANGER : Tone.WARNING, TruckModel.attentionText(attention)).tid("freight-attention"));
                if (errors > 0) {
                    notes.getChildren().add(Bits.top(Ui.wrapped(TruckModel.errorsText(errors), "text-xs text-danger-fg"), 4));
                }
                Ui.cls(notes, "border-t");
                notes.setPadding(new Insets(8, 0, 0, 0));
                card.getChildren().add(Bits.top(notes, 8));
            }
            Ui.cls(card, "panel");
            Ui.pad(card, 2.5);
            out.add(Bits.top(Tid.set(card, "freight-summary"), 10));
        }
        out.add(Bits.top(Bits.wide(new Btn(TruckModel.viewFreightLabel(has), Lucide.TABLE_2).variant(Btn.Variant.GHOST).size(Btn.Size.SM).tid("view-freight")
                .onClick(() -> store.openDialog("freight"))), 6));
        return out;
    }
}
