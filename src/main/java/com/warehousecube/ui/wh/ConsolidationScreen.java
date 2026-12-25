package com.warehousecube.ui.wh;

import com.warehousecube.ui.kit.Btn;
import com.warehousecube.ui.kit.Callout;
import com.warehousecube.ui.kit.Check;
import com.warehousecube.ui.kit.Input;
import com.warehousecube.ui.kit.Lucide;
import com.warehousecube.ui.kit.NativeSelect;
import com.warehousecube.ui.kit.Pill;
import com.warehousecube.ui.kit.Tid;
import com.warehousecube.ui.kit.Tone;
import com.warehousecube.ui.kit.Ui;
import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.lib.Format;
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
import javafx.scene.control.OverrunStyle;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.text.TextFlow;

/**
 * The Consolidation section: combine partial pallets box by box, or set whole pallets on each
 * other. A plan is a proposal until it is approved, and the pallets change only when the
 * physical transfers are confirmed.
 */
public final class ConsolidationScreen extends Page {
    /** The window width from which a resulting pallet's facts and its 3D view stand side by side. */
    static final double WIDE = 1024;

    private final Store store;
    private final Memo memo = new Memo();

    // ---- the column at the left
    private final Btn pickAll = new Btn().variant(Btn.Variant.GHOST).size(Btn.Size.XS).tid("pick-all-eligible");
    private final NativeSelect destinationSelect = new NativeSelect().label("Destination").tid("consolidation-destination");
    private final VBox palletRows = new VBox();
    private final NativeSelect strategySelect = new NativeSelect().label("Strategy").tid("consolidation-strategy");
    private final Label strategyWords = Ui.wrapped("", "text-xs text-muted-foreground");
    private final Input target = new Input().placeholder("none").cls("tnum wh-input-sm").tid("consolidation-target");
    private final Check mixed = new Check("Allow different destinations on one pallet").tid("allow-mixed-destinations");
    private final Check separate = new Check("Keep orders on separate pallets").tid("keep-orders-separate");
    private final Btn consolidate = new Btn("Consolidate Pallets", Lucide.COMBINE).iconSize(16).tid("consolidate-button");
    private final Label atLeastTwo = Ui.wrapped("Choose at least two pallets. Loaded pallets and pallets with an exception cannot be chosen.",
            "text-xs text-muted-foreground");

    private Set<String> picked = new HashSet<>();
    private String destination = "";
    private List<Map<String, Object>> eligible = List.of();
    private List<String> chosen = List.of();

    // ---- the plan
    private final HBox planBar = new HBox();
    private final NativeSelect planSelect = new NativeSelect().label("Consolidation plan").tid("consolidation-select");
    private final StackPane slot = new StackPane();
    private final VBox planColumn = new VBox(12);
    private final ScrollPane planScroll = new ScrollPane(planColumn);
    private final PalletViewer resultViewer;
    private String planId;
    private String open;

    public ConsolidationScreen(Store store) {
        super("section-consolidation-page");
        this.store = store;
        WhStyles.add(this);
        resultViewer = new PalletViewer(store);
        getChildren().addAll(side(), Ui.grow(centre()));
        Watch.on(this, store, s -> new Object[] {s.wh(), Docs.map(s.project(), "pallet_settings"), Docs.maps(s.project(), "consolidations"),
            Docs.maps(s.project(), "lines"), s.consolidationId(), s.whBusy(), s.whJob() != null, Store.lengthUnit(s), Store.weightUnit(s), s.boot()},
                this::render);
        sceneProperty().addListener((o, was, scene) -> {
            if (scene != null) {
                scene.widthProperty().addListener((w, a, b) -> {
                    if ((a.doubleValue() >= WIDE) != (b.doubleValue() >= WIDE)) {
                        memo.forget("plan");
                        render();
                    }
                });
            }
        });
    }

    // ------------------------------------------------------------------ what to consolidate, and how

    private Side side() {
        pickAll.onClick(() -> {
            picked = new HashSet<>(ConsolidationModel.pickAll(chosen.size(), eligible));
            render();
        });
        destinationSelect.setMaxWidth(Double.MAX_VALUE);
        destinationSelect.onChange(v -> {
            destination = v;
            picked = new HashSet<>();
            render();
        });
        YScroll list = new YScroll(palletRows, 300).limitOfWindow(0.38);
        list.getStyleClass().addAll("wh-rows", "wh-rows-plain");
        Tid.set(list, "consolidation-pallets");
        Block what = new Block("Pallets to consolidate", destinationSelect, list).action(pickAll);

        strategySelect.setMaxWidth(Double.MAX_VALUE);
        strategySelect.onChange(v -> set(Docs.of("strategy", v)));
        Label targetLabel = Ui.text("Target number of pallets", "text-sm");
        targetLabel.setLabelFor(target);
        Ui.fixed(target, 80, -1);
        HBox targetRow = new HBox(8, targetLabel, target);
        targetRow.setAlignment(Pos.CENTER_LEFT);
        mixed.onChange(on -> set(Docs.of("allow_mixed_destinations", on)));
        separate.onChange(on -> set(Docs.of("keep_orders_separate", on)));
        consolidate.setMaxWidth(Double.MAX_VALUE);
        consolidate.onClick(() -> store.startWhJob("consolidate", ConsolidationModel.request(chosen,
                Docs.map(store.get().project(), "pallet_settings").get("strategy"), target.getText())));
        Block how = new Block("How", strategySelect, strategyWords, targetRow, mixed, separate, consolidate, atLeastTwo, new JobProgress(store),
                new SafetyNote());
        return new Side(what, how).width(368);
    }

    private void set(Map<String, Object> patch) {
        store.whAct(Docs.of("type", "settings", "patch", patch), true);
    }

    private void toggle(String label) {
        Set<String> next = new HashSet<>(picked);
        if (!next.remove(label)) {
            next.add(label);
        }
        picked = next;
        render();
    }

    private Node centre() {
        WhError error = new WhError(store);
        VBox errorBox = new VBox(error);
        errorBox.setPadding(new Insets(12, 12, 0, 12));
        errorBox.visibleProperty().bind(error.managedProperty());
        errorBox.managedProperty().bind(error.managedProperty());

        planBar.getStyleClass().add("wh-bar");
        planBar.setAlignment(Pos.CENTER_LEFT);
        Ui.fixed(planSelect, 384, -1);
        planSelect.onChange(store::selectConsolidation);
        planBar.getChildren().addAll(Ui.text("Plan", "text-sm text-muted-foreground"), planSelect);

        planColumn.setPadding(new Insets(12));
        planColumn.setFillWidth(true);
        Tid.set(planColumn, "consolidation-plan");
        planScroll.setFitToWidth(true);
        planScroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        planScroll.setMinSize(0, 0);
        slot.setMinSize(0, 0);
        VBox.setVgrow(slot, Priority.ALWAYS);
        VBox centre = new VBox(errorBox, planBar, slot);
        centre.setMinSize(0, 0);
        return centre;
    }

    // ------------------------------------------------------------------ bringing the screen in line with the state

    private void render() {
        Watch.keepingFocus(this, this::draw);
    }

    private void draw() {
        AppState s = store.get();
        Map<String, Object> wh = s.wh();
        Map<String, Object> settings = Docs.map(s.project(), "pallet_settings");
        List<Map<String, Object>> strategies = Docs.maps(s.boot(), "consolidation_strategies");
        boolean busy = s.whBusy();
        String lengthUnit = Store.lengthUnit(s);
        String weightUnit = Store.weightUnit(s);

        // ---- the pallets
        List<Map<String, Object>> views = ConsolidationModel.views(wh);
        List<String> destinations = ConsolidationModel.destinations(views);
        List<Map<String, Object>> shown = ConsolidationModel.shown(views, destination);
        eligible = ConsolidationModel.eligible(shown);
        chosen = ConsolidationModel.chosen(eligible, picked);
        pickAll.text(ConsolidationModel.pickAllText(chosen.size(), eligible.size()));
        WhStyles.vis(destinationSelect, destinations.size() > 1);
        if (memo.changed("destinations", String.join("\n", destinations))) {
            List<NativeSelect.Option> options = new ArrayList<>();
            options.add(new NativeSelect.Option("", "All destinations"));
            for (String d : destinations) {
                options.add(new NativeSelect.Option(d, d));
            }
            destinationSelect.options(options);
        }
        destinationSelect.value(destination);
        if (memo.changed("rows", wh, destination, picked, lengthUnit)) {
            palletRows.getChildren().clear();
            for (Map<String, Object> v : shown) {
                palletRows.getChildren().add(palletRow(v, lengthUnit));
            }
            if (shown.isEmpty()) {
                Label none = Ui.text("No pallet holds boxes.", "text-sm text-muted-foreground");
                none.setMaxWidth(Double.MAX_VALUE);
                none.setAlignment(Pos.CENTER);
                none.setPadding(new Insets(16, 12, 16, 12));
                palletRows.getChildren().add(none);
            } else {
                Ui.pseudo(palletRows.getChildren().get(palletRows.getChildren().size() - 1), "last", true);
            }
        }

        // ---- how
        if (memo.changed("strategies", strategies)) {
            List<NativeSelect.Option> options = new ArrayList<>();
            for (Map<String, Object> st : strategies) {
                options.add(new NativeSelect.Option(Vals.str(st, "key"), Vals.str(st, "label")));
            }
            strategySelect.options(options);
        }
        strategySelect.value(Vals.str(settings, "strategy"));
        Map<String, Object> strategy = Docs.byKey(strategies, "key", settings == null ? null : settings.get("strategy"));
        String description = Vals.str(strategy, "description");
        strategyWords.setText(description);
        WhStyles.vis(strategyWords, !description.isEmpty());
        mixed.checked(Vals.truthy(settings, "allow_mixed_destinations"));
        separate.checked(Vals.truthy(settings, "keep_orders_separate"));
        consolidate.text(ConsolidationModel.consolidateText(chosen.size()));
        consolidate.disabled(chosen.size() < 2 || s.whJob() != null || busy);
        WhStyles.vis(atLeastTwo, chosen.size() < 2);

        // ---- the plan
        List<Map<String, Object>> plans = Docs.maps(s.project(), "consolidations");
        Map<String, Object> plan = ConsolidationModel.current(plans, s.consolidationId());
        WhStyles.vis(planBar, plans.size() > 1);
        if (plans.size() > 1) {
            List<NativeSelect.Option> options = new ArrayList<>();
            for (int i = plans.size() - 1; i >= 0; i--) {
                options.add(new NativeSelect.Option(Vals.str(plans.get(i), "id"), ConsolidationModel.planOption(plans.get(i))));
            }
            planSelect.options(options);
            planSelect.value(plan == null ? "" : Vals.str(plan, "id"));
        }
        if (plan == null) {
            planId = null;
            open = null;
            if (memo.changed("plan", (Object) null)) {
                slot.getChildren().setAll(new Empty("No consolidation plan yet")
                        .words("Choose the partial pallets on the left and a strategy. The result is a proposal: how many pallets remain, which boxes to "
                                + "move where, and how each new pallet is built.")
                        .words("To rearrange the boxes of a single pallet, use Optimize Pallet in the Pallets section."));
            }
            return;
        }
        String id = Vals.str(plan, "id");
        if (!id.equals(planId)) {
            planId = id;
            open = null;
            planScroll.setVvalue(0);
        }
        if (memo.changed("plan", plan, busy, lengthUnit, weightUnit, open, strategies, Docs.maps(s.project(), "lines"))) {
            plan(plan, busy, strategies, lengthUnit, weightUnit, Docs.maps(s.project(), "lines"));
            if (!slot.getChildren().contains(planScroll)) {
                slot.getChildren().setAll(planScroll);
            }
        }
    }

    private Node palletRow(Map<String, Object> v, String lengthUnit) {
        String label = Vals.str(v, "label");
        String reason = Vals.str(v, "eligible");
        Check pick = new Check().label("Select " + label).tid("consolidation-pick").disabled(!reason.isEmpty()).checked(picked.contains(label));
        pick.onChange(on -> toggle(label));
        Label name = Ui.text(label, "text-sm font-medium");
        name.setMinWidth(0);
        name.setTextOverrun(OverrunStyle.ELLIPSIS);
        HBox first = new HBox(6, name, new PackingPill(Docs.str(v, "packing_status")));
        first.setAlignment(Pos.CENTER_LEFT);
        Label summary = Ui.text(ConsolidationModel.rowSummary(v, lengthUnit), "text-xs text-muted-foreground");
        summary.setMinWidth(0);
        summary.setMaxWidth(Double.MAX_VALUE);
        summary.setTextOverrun(OverrunStyle.ELLIPSIS);
        VBox words = new VBox(first, summary);
        words.setMinWidth(0);
        if (!reason.isEmpty()) {
            words.getStyleClass().add("wh-dimmed");
            words.getChildren().add(Ui.wrapped(reason, "text-xs text-warning-fg"));
        }
        HBox.setMargin(pick, new Insets(2, 0, 0, 0));
        HBox row = new HBox(8, pick, Ui.grow(words));
        row.setAlignment(Pos.TOP_LEFT);
        row.setPadding(new Insets(6, 8, 6, 8));
        row.getStyleClass().add("wh-rows-item");
        Tid.set(row, "consolidation-pallet");
        Data.set(row, "label", label);
        return row;
    }

    // ------------------------------------------------------------------ one plan

    private void decide(Map<String, Object> plan, String decision) {
        store.whAct(Docs.of("type", "consolidation_decide", "id", plan.get("id"), "decision", decision));
    }

    private void plan(Map<String, Object> plan, boolean busy, List<Map<String, Object>> strategies, String lengthUnit, String weightUnit,
            List<Map<String, Object>> lines) {
        Map<String, Object> m = Docs.map(plan, "metrics");
        String status = Vals.str(plan, "status");
        Object id = plan.get("id");
        boolean stacking = ConsolidationModel.stacking(plan);
        boolean allDone = ConsolidationModel.allDone(plan);
        List<Map<String, Object>> transfers = Docs.maps(plan, "transfers");
        List<Map<String, Object>> results = Docs.maps(plan, "result");
        Data.set(planColumn, "status", status);
        List<Node> out = new ArrayList<>();

        // ---- status and what can be done
        HBox buttons = new HBox(6);
        buttons.setAlignment(Pos.CENTER_LEFT);
        if ("proposed".equals(status)) {
            buttons.getChildren().add(new Btn("Approve").size(Btn.Size.SM).disabled(ConsolidationModel.approveDisabled(plan, busy))
                    .tid("consolidation-approve").onClick(() -> decide(plan, "approve")));
        }
        if ("proposed".equals(status) || "approved".equals(status)) {
            buttons.getChildren().add(new Btn("Reject").variant(Btn.Variant.OUTLINE).size(Btn.Size.SM).disabled(busy).tid("consolidation-reject")
                    .onClick(() -> decide(plan, "reject")));
        }
        if (!transfers.isEmpty()) {
            buttons.getChildren().add(new Btn("Transfer list", Lucide.PRINTER).variant(Btn.Variant.GHOST).size(Btn.Size.SM).iconSize(16)
                    .tid("print-transfers").onClick(() -> store.printPallets("transfers", Docs.of("id", id))));
        }
        if ("confirmed".equals(status)) {
            List<Object> labels = new ArrayList<>();
            for (Map<String, Object> r : results) {
                labels.add(r.get("label"));
            }
            buttons.getChildren().add(new Btn("Labels", Lucide.PRINTER).variant(Btn.Variant.GHOST).size(Btn.Size.SM).iconSize(16)
                    .tid("print-result-labels").onClick(() -> store.printPallets("labels", Docs.of("labels", labels))));
        }
        if (!"approved".equals(status)) {
            buttons.getChildren().add(new Btn(Lucide.TRASH_2).variant(Btn.Variant.GHOST).size(Btn.Size.SM).iconSize(16).label("Remove this plan")
                    .tid("consolidation-delete").onClick(() -> store.whAct(Docs.of("type", "consolidation_delete", "id", id), true)
                            .thenRun(ok -> store.selectConsolidation(null))));
        }
        for (Node b : buttons.getChildren()) {
            ((Region) b).setMinWidth(Region.USE_PREF_SIZE);
        }
        Label when = Ui.text(ConsolidationModel.strategyLine(plan, strategies), "text-sm text-muted-foreground");
        FlowRow top = new FlowRow(8, new Pill(ConsolidationModel.statusTone(status), ConsolidationModel.statusLabel(status)).tid("consolidation-status"),
                when, buttons).pushRight(buttons);
        out.add(top);
        out.add(Tid.set(Ui.wrapped(Vals.str(plan, "statement"), "text-sm"), "consolidation-statement"));
        if ("proposed".equals(status)) {
            out.add(Ui.wrapped("To modify it, change the pallets, the strategy or the target on the left and consolidate again: the new proposal "
                    + "replaces this one.", "text-xs text-muted-foreground"));
        }

        // ---- figures
        List<ConsolidationModel.Figure> figures = ConsolidationModel.figures(plan, lengthUnit, weightUnit);
        CardGrid grid = new CardGrid(8, 2).from(768, 4);
        String[] ids = {"con-pallets", "con-transfers", null, null};
        for (int i = 0; i < figures.size(); i++) {
            ConsolidationModel.Figure f = figures.get(i);
            Stat stat = WhStyles.wrapping(new Stat(f.label(), f.value()).note(f.note()).tone(f.tone()));
            if (ids[i] != null) {
                stat.tid(ids[i]);
            }
            grid.getChildren().add(stat);
        }
        out.add(grid);
        Map<String, Object> before = Docs.map(m, "trailer_before");
        Map<String, Object> after = Docs.map(m, "trailer_after");
        if (before != null || after != null) {
            VBox trailer = new VBox(Ui.text("In the selected truck (forecast)", "text-sm font-medium"),
                    Ui.wrapped("As the pallets are: " + ConsolidationModel.fitText(before, lengthUnit) + ".", "text-sm text-muted-foreground"),
                    Ui.wrapped("After this consolidation: " + ConsolidationModel.fitText(after, lengthUnit) + ".", "text-sm text-muted-foreground"));
            trailer.getStyleClass().add("wh-card");
            out.add(Tid.set(trailer, "con-trailer"));
        }
        if (!Vals.truthy(Docs.map(plan, "validation"), "ok")) {
            out.add(new Callout(Tone.DANGER, "This plan did not pass the checks", ConsolidationModel.problems(plan)).tid("consolidation-problems"));
        }
        for (String n : ConsolidationModel.notes(plan)) {
            out.add(new Callout(ConsolidationModel.noteTone(n), null, n));
        }

        // ---- the steps to carry out
        if (!transfers.isEmpty()) {
            HBox head = new HBox(8, Ui.text(stacking ? "Stacks to build" : "Transfers", "text-sm font-medium"), Ui.spacer());
            head.setAlignment(Pos.CENTER_LEFT);
            if ("approved".equals(status)) {
                Btn all = new Btn("Tick all").variant(Btn.Variant.OUTLINE).size(Btn.Size.SM).disabled(busy || allDone).tid("transfers-all-done")
                        .onClick(() -> store.whAct(Docs.of("type", "transfer_done", "id", id, "all", true), true));
                Btn confirm = new Btn(stacking ? "Confirm stacks built" : "Confirm transfers carried out").size(Btn.Size.SM).disabled(busy || !allDone)
                        .tid("consolidation-confirm").onClick(() -> {
                            String[] q = ConsolidationModel.confirmQuestion(plan);
                            store.ask(q[0], q[1], q[2]).thenRun(sure -> {
                                if (sure) {
                                    store.whAct(Docs.of("type", "consolidation_confirm", "id", id));
                                }
                            });
                        });
                HBox both = new HBox(6, all, confirm);
                head.getChildren().add(both);
            }
            VBox list = new VBox();
            list.getStyleClass().add("wh-rows");
            Tid.set(list, "transfer-list");
            for (int i = 0; i < transfers.size(); i++) {
                list.getChildren().add(transferRow(plan, transfers.get(i), i, lengthUnit, weightUnit));
            }
            Ui.pseudo(list.getChildren().get(list.getChildren().size() - 1), "last", true);
            VBox section = new VBox(6, head, list);
            if ("proposed".equals(status)) {
                section.getChildren().add(Ui.wrapped(ConsolidationModel.transferNote(stacking), "text-xs text-muted-foreground"));
            }
            out.add(section);
        }

        // ---- the pallets that result
        AutoTable table = new AutoTable(8, 4).tid("result-pallets").columns(AutoTable.col(), AutoTable.col().right(), AutoTable.col().cap(256 - 16),
                AutoTable.col(), AutoTable.col(), AutoTable.col().cap(192 - 16));
        table.head(head("Pallet"), head("Boxes"), head("Contents"), head("Height"), head("Gross"), head("Boxes from"));
        Map<String, Object> shownResult = null;
        for (Map<String, Object> r : results) {
            String label = Vals.str(r, "label");
            AutoTable.Row row = table.row(Ui.text(label + (Vals.truthy(r, "new") ? " (new)" : ""), "text-sm font-medium"),
                    Ui.text(Vals.text(r.get("boxes_total")), "tnum text-sm"), cut(ConsolidationModel.contentsText(r), "text-xs"),
                    Ui.text(ConsolidationModel.heightCell(r, lengthUnit), "text-sm"), Ui.text(Labels.grossText(Docs.num(r, "gross_kg"), weightUnit), "text-sm"),
                    cut(ConsolidationModel.sourcesText(r), "text-xs text-muted-foreground")).tid("result-pallet");
            Data.set(row, "label", label);
            Press.on(row, () -> {
                open = label.equals(open) ? null : label;
                render();
            });
            if (label.equals(open)) {
                row.cls("wh-row-selected");
                shownResult = r;
            }
        }
        XScroll frame = new XScroll(table);
        frame.getStyleClass().add("wh-table-frame");
        VBox resulting = new VBox(6, Ui.text("Resulting pallets", "text-sm font-medium"), frame);
        List<String> eliminated = Vals.texts(plan, "eliminated");
        if (!eliminated.isEmpty()) {
            resulting.getChildren().add(Txt.flow("text-sm", Txt.t("Pallets emptied: "), Txt.b(String.join(", ", eliminated)),
                    Txt.t(". Their labels are kept in the records, as empty, so every box can be traced.")));
        }
        if (shownResult != null) {
            resulting.getChildren().add(resultPallet(shownResult, lengthUnit, weightUnit, lines));
        }
        out.add(resulting);

        // ---- what was compared
        List<Map<String, Object>> candidates = Docs.maps(plan, "candidates");
        if (candidates.size() > 1) {
            AutoTable compared = new AutoTable(8, 4).tid("consolidation-candidates").columns(AutoTable.col().shrinkTo(120), AutoTable.col().right(),
                    AutoTable.col().right(), AutoTable.col().right(), AutoTable.col().shrinkTo(96));
            compared.head(head("Approach"), head("Pallets"), head("Boxes moved"), head("Outline used"), head("In the truck (forecast)"));
            for (Map<String, Object> c : candidates) {
                boolean was = Vals.truthy(c, "chosen");
                String weight = was ? " font-medium" : "";
                compared.row(Ui.wrapped(Vals.str(c, "name") + (was ? " ← chosen" : ""), "text-sm" + weight),
                        Ui.text(Vals.text(c.get("pallets")), "tnum text-sm" + weight), Ui.text(Vals.text(c.get("boxes_to_transfer")), "tnum text-sm" + weight),
                        Ui.text(Format.percent(Docs.num(c, "envelope_utilization")), "tnum text-sm" + weight),
                        Ui.wrapped(ConsolidationModel.candidateFit(c), "text-xs" + weight));
            }
            XScroll comparedFrame = new XScroll(compared);
            comparedFrame.getStyleClass().add("wh-table-frame");
            out.add(new VBox(6, Ui.text("What was compared", "text-sm font-medium"), comparedFrame));
        }
        planColumn.getChildren().setAll(out);
    }

    private static Label head(String text) {
        return Ui.text(text, "text-xs font-medium");
    }

    private static Label cut(String text, String classes) {
        Label l = Ui.text(text, classes);
        l.setMinWidth(0);
        l.setTextOverrun(OverrunStyle.ELLIPSIS);
        return l;
    }

    private Node transferRow(Map<String, Object> plan, Map<String, Object> t, int index, String lengthUnit, String weightUnit) {
        HBox row = new HBox(8);
        row.setAlignment(Pos.CENTER_LEFT);
        row.setPadding(new Insets(6, 10, 6, 10));
        row.getStyleClass().add("wh-rows-item");
        Tid.set(row, "transfer-row");
        boolean stack = "stack".equals(t.get("kind"));
        if ("approved".equals(plan.get("status"))) {
            Check done = new Check().label("Transferred").tid("transfer-done").checked(Vals.truthy(t, "done"));
            done.onChange(on -> store.whAct(Docs.of("type", "transfer_done", "id", plan.get("id"), "index", (long) index, "done", on), true));
            row.getChildren().add(done);
        }
        TextFlow words;
        if (stack) {
            words = Txt.flow("text-sm", Txt.t("Set "), Txt.b(Vals.str(t, "from")), Txt.t(" on top of "), Txt.b(Vals.str(t, "to")),
                    Txt.t(" and band them together "), Txt.t(ConsolidationModel.stackWords(t, lengthUnit, weightUnit), "text-muted-foreground"));
        } else {
            double count = Vals.num(t, "count");
            words = Txt.flow("text-sm", Txt.t("Transfer "), Txt.bnum(Vals.text(t.get("count"))), Txt.t(count == 1 ? " box of " : " boxes of "),
                    Txt.b(ConsolidationModel.nameOf(t)), Txt.t(" from "), Txt.b(Vals.str(t, "from")), Txt.t(" to "), Txt.b(Vals.str(t, "to")));
        }
        if (ConsolidationModel.struck(plan, t)) {
            words.getStyleClass().addAll("text-muted-foreground", "wh-strike");
        }
        row.getChildren().add(words);
        HBox.setHgrow(words, Priority.SOMETIMES);
        if (stack && !"verified".equals(t.get("status"))) {
            row.getChildren().add(new Pill(Tone.DANGER, "UNVERIFIED").icon(false));
        }
        return row;
    }

    private Node resultPallet(Map<String, Object> r, String lengthUnit, String weightUnit, List<Map<String, Object>> lines) {
        FlowRow name = new FlowRow(8, Ui.text(Vals.str(r, "label"), "text-base font-medium"));
        if (Vals.truthy(r, "new")) {
            name.getChildren().add(new Pill(Tone.INFO, "New label").icon(false));
        }
        if (Vals.truthy(r, "unchanged")) {
            name.getChildren().add(new Pill("Not touched").icon(false));
        }
        VBox words = new VBox(8, name, Ui.wrapped(ConsolidationModel.resultSummary(r, lengthUnit, weightUnit), "text-sm text-muted-foreground"));
        VBox contents = new VBox(2);
        for (Map<String, Object> c : Docs.maps(r, "contents")) {
            contents.getChildren().add(Txt.flow("text-sm", Txt.t(Vals.text(c.get("count")) + " ×", "tnum font-medium"),
                    Txt.t(" " + ConsolidationModel.nameOf(c))));
        }
        words.getChildren().addAll(contents, Ui.wrapped(ConsolidationModel.fromText(r), "text-xs text-muted-foreground"));
        Map<String, Object> metrics = Docs.map(r, "metrics");
        if (metrics != null) {
            words.getChildren().add(Ui.wrapped(ConsolidationModel.resultMetrics(metrics), "text-xs text-muted-foreground"));
        }
        for (String x : Vals.texts(r, "restrictions")) {
            words.getChildren().add(Ui.wrapped(x, "text-xs text-warning-fg"));
        }
        Map<String, Object> validation = Docs.map(r, "validation");
        if (validation != null && !Vals.truthy(validation, "ok")) {
            words.getChildren().add(new Callout(Tone.DANGER, null, String.join(" ", Vals.texts(validation, "problems"))));
        }
        words.setMinWidth(0);

        Map<String, Object> arrangement = Docs.map(r, "arrangement");
        Region picture;
        if (arrangement != null && !Docs.list(arrangement, "boxes").isEmpty()) {
            resultViewer.show(Docs.maps(arrangement, "boxes"), Docs.map(arrangement, "space"), lines);
            StackPane framed = new StackPane(resultViewer);
            framed.getStyleClass().add("wh-box");
            Ui.fixed(framed, -1, 288);
            picture = framed;
        } else {
            Label stays = Ui.text("Stays as it is: no new arrangement.", "text-sm text-muted-foreground");
            StackPane framed = new StackPane(stays);
            framed.getStyleClass().add("wh-box");
            Ui.fixed(framed, -1, 128);
            picture = framed;
        }
        picture.setMinWidth(0);
        boolean wide = getScene() == null || getScene().getWidth() >= WIDE;
        CardGrid card = new CardGrid(12, wide ? 2 : 1, words, picture);
        VBox box = new VBox(card);
        box.getStyleClass().add("wh-card");
        box.setPadding(new Insets(12));
        return Tid.set(box, "result-pallet-detail");
    }
}
