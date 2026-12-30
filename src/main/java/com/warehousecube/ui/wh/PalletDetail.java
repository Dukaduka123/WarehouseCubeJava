package com.warehousecube.ui.wh;

import com.warehousecube.ui.kit.Btn;
import com.warehousecube.ui.kit.Callout;
import com.warehousecube.ui.kit.Check;
import com.warehousecube.ui.kit.Input;
import com.warehousecube.ui.kit.Lucide;
import com.warehousecube.ui.kit.NativeSelect;
import com.warehousecube.ui.kit.Pill;
import com.warehousecube.ui.kit.RangeSlider;
import com.warehousecube.ui.kit.Tid;
import com.warehousecube.ui.kit.Tip;
import com.warehousecube.ui.kit.Tone;
import com.warehousecube.ui.kit.Ui;
import com.warehousecube.ui.kit.UnitField;
import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.lib.Format;
import com.warehousecube.ui.lib.Js;
import com.warehousecube.ui.lib.Units;
import com.warehousecube.ui.state.AppState;
import com.warehousecube.ui.state.Store;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.geometry.Side;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.OverrunStyle;
import javafx.scene.control.ScrollPane;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.text.TextFlow;

/**
 * One pallet of the Pallets section: its name and statuses, what can be done with it, its
 * arrangement in 3D, the facts about it, its measurements, its contents and its exception.
 * One is made for each pallet that is opened; {@link #update} brings it in line with the state.
 */
final class PalletDetail extends VBox {
    /** The window width from which the 3D view and the facts stand side by side. */
    static final double WIDE = 1024;

    private final Store store;
    private final Memo memo = new Memo();

    private Map<String, Object> view;
    private Map<String, Object> pallet;
    private List<String> others = List.of();
    private boolean busy;
    private String lengthUnit = "in";
    private String weightUnit = "lb";

    // what the user has open in this pallet
    private String show = "current";
    private Integer buildStep;
    private boolean renaming;
    private String exception;
    private String moveLine;
    private boolean stepsOpen;
    private Boolean measureProp;
    private boolean measureOpen;

    private final FlowRow header = new FlowRow(8);
    private final Button title = new Button();
    private final Input renameInput = new Input().label("Pallet label").tid("pallet-rename");
    private final HBox actions = new HBox(6);

    private final StackPane body = new StackPane();
    private final VBox left = new VBox();
    private final FlowRow toolbar = new FlowRow(8);
    private final HBox switchBox = new HBox();
    private final Button showCurrent = new Button("Now");
    private final Button showProposed = new Button("Proposed");
    private final Label kindLabel = Tid.set(Ui.text("", "text-sm font-medium"), "arrangement-kind");
    private final RangeSlider slider = new RangeSlider(1, 1, 1).step(1).label("Build step").tid("pallet-step");
    private final Label stepLabel = Ui.text("", "tnum text-xs text-muted-foreground");
    private final HBox stepBox;
    private final PalletViewer viewer;
    private final StackPane emptySlot = new StackPane();

    private final VBox right = new VBox(12);
    private final ScrollPane rightScroll = new ScrollPane();
    private final ScrollPane narrowScroll = new ScrollPane();
    private final VBox exceptionSlot = new VBox();
    private final Callout overHeight = new Callout(Tone.WARNING, null);
    private final Callout overWeight = new Callout(Tone.DANGER, null, "Heavier than the pallet's maximum gross weight.");
    private final Callout moreExpected = new Callout(Tone.INFO, null);
    private final VBox proposalBox = Tid.set(new VBox(8), "pallet-proposal");
    private final Facts facts = new Facts();
    private final Label weightNote = Ui.wrapped("", "text-xs text-warning-fg");

    private final VBox measure = new VBox();
    private final Region measureArrow = new Region();
    private final CardGrid measureGrid;
    private final VBox measureBody;
    private final UnitField measuredLength;
    private final UnitField measuredWidth;
    private final UnitField measuredHeight;
    private final UnitField measuredGross;
    private final UnitField maxTopLoad;
    private final Btn scan = new Btn("Scan box", Lucide.SCAN_LINE).variant(Btn.Variant.OUTLINE).size(Btn.Size.SM).tid("pallet-scan")
            .tip("Measure length, width and height with the WarehouseCube Scan app on an Android phone");
    private final ScanPanel scanPanel;
    private final NativeSelect stacking = new NativeSelect().label("May a pallet stand on it").tid("pallet-stacking");
    private final Check mayTop = new Check("May stand on another pallet").tid("pallet-may-top");

    private final VBox contentsSlot = new VBox();
    private Input moveCount;
    private NativeSelect moveTo;
    private final VBox addSlot = new VBox();
    private final NativeSelect addLine = new NativeSelect().label("Freight to add").tid("add-boxes-line");
    private final Input addCount = new Input().placeholder("Boxes").label("Number of boxes").cls("tnum").tid("add-boxes-count");
    private final Btn addButton = new Btn("Add").size(Btn.Size.SM).tid("add-boxes");
    private final HBox addRow;
    private final Label addNone = Ui.wrapped("Every box of the manifest is on a pallet.", "text-xs text-muted-foreground");
    private List<PalletsModel.Free> free = List.of();
    private final VBox contents;

    private final HBox exceptionRow = new HBox(8);
    private final NativeSelect reason = new NativeSelect().label("Reason").tid("pallet-exception-reason");

    PalletDetail(Store store) {
        this.store = store;
        WhStyles.add(this);
        Tid.set(this, "pallet-detail");
        setMinSize(0, 0);

        header.getStyleClass().add("wh-detail-header");
        title.getStyleClass().setAll("wh-title-button");
        title.setMnemonicParsing(false);
        Tid.set(title, "pallet-title");
        Tip.install(title, "Rename", Side.BOTTOM);
        title.setOnAction(e -> startRename());
        Ui.fixed(renameInput, 192, -1);
        renameInput.focusedProperty().addListener((o, was, focused) -> {
            if (!focused && renaming && renameInput.getScene() != null) {
                endRename();
            }
        });
        renameInput.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            if (e.getCode() == KeyCode.ESCAPE) {
                endRename();
                e.consume();
            } else if (e.getCode() == KeyCode.ENTER) {
                String to = Js.trim(renameInput.getText());
                String from = label();
                endRename();
                if (!to.isEmpty() && !to.equals(from)) {
                    store.whAct(Docs.of("type", "pallet_update", "label", from, "patch", Docs.of("label", to))).thenRun(ok -> {
                        if (ok) {
                            store.selectPallet(to);
                        }
                    });
                }
                e.consume();
            }
        });
        actions.setAlignment(Pos.CENTER_LEFT);

        // the 3D view with its bar
        toolbar.getStyleClass().add("wh-detail-toolbar");
        switchBox.getStyleClass().addAll("wh-switch", "wh-switch-xs");
        switchBox.setAccessibleText("Arrangement shown");
        switchBox.setMaxWidth(Region.USE_PREF_SIZE);
        switchBox.getChildren().addAll(showCurrent, showProposed);
        for (Button b : List.of(showCurrent, showProposed)) {
            b.getStyleClass().setAll("button");
            b.setMnemonicParsing(false);
            b.setMinWidth(Region.USE_PREF_SIZE);
        }
        Tid.set(showCurrent, "show-current");
        Tid.set(showProposed, "show-proposed");
        showCurrent.setOnAction(e -> show("current"));
        showProposed.setOnAction(e -> show("proposed"));
        kindLabel.setMinWidth(0);
        kindLabel.setWrapText(true);
        toolbar.widthProperty().addListener((o, was, now) -> fitKind());
        kindLabel.textProperty().addListener((o, was, now) -> fitKind());
        Ui.fixed(slider, 128, -1);
        slider.onChange(v -> {
            buildStep = (int) Math.round(v);
            render();
        });
        Ui.fixed(stepLabel, 56, -1);
        stepBox = new HBox(8, Ui.text("Build step", "text-xs text-muted-foreground"), slider, stepLabel);
        stepBox.setAlignment(Pos.CENTER_LEFT);
        viewer = new PalletViewer(store);
        VBox.setVgrow(viewer, Priority.ALWAYS);
        VBox.setVgrow(emptySlot, Priority.ALWAYS);
        emptySlot.setMinSize(0, 0);
        left.setMinSize(0, 0);
        left.getStyleClass().add("wh-detail-left");

        // the column of facts
        right.setPadding(new Insets(12));
        right.setFillWidth(true);
        right.setMinWidth(0);
        overHeight.setVisible(false);
        proposalBox.getStyleClass().add("wh-proposal");
        Tid.set(measure, "pallet-measure");
        measure.getStyleClass().add("wh-details");
        measureArrow.getStyleClass().add("wh-details-arrow");
        Label summary = Ui.text("Measured size, weight and stacking", "text-sm font-medium");
        HBox summaryRow = new HBox(8, measureArrow, summary);
        summaryRow.setAlignment(Pos.CENTER_LEFT);
        summaryRow.getStyleClass().add("wh-details-summary");
        Tid.set(summaryRow, "pallet-measure-toggle");
        scanPanel = new ScanPanel(store, "pallet-scan-panel").onOpenChange(scan::expanded);
        Press.on(summaryRow, () -> {
            measureOpen = !measureOpen;
            if (!measureOpen) {
                scanPanel.close();                    // folded away, the panel would wait where nobody sees it
            }
            render();
        });
        measuredLength = new UnitField(store, "Measured length", UnitField.Quantity.LENGTH).onChange(v -> patchMeasured("length_cm", v));
        measuredWidth = new UnitField(store, "Measured width", UnitField.Quantity.LENGTH).onChange(v -> patchMeasured("width_cm", v));
        measuredHeight = new UnitField(store, "Measured height (with pallet)", UnitField.Quantity.LENGTH).testId("measured-height")
                .onChange(v -> patchMeasured("height_cm", v));
        measuredGross = new UnitField(store, "Weighed gross weight", UnitField.Quantity.WEIGHT).testId("measured-gross")
                .onChange(v -> patchMeasured("gross_kg", v));
        maxTopLoad = new UnitField(store, "Can carry on top", UnitField.Quantity.WEIGHT).min(0.0).hint("Enter it to allow a verified double stack")
                .testId("max-top-load").onChange(v -> patch(Docs.of("max_top_load_kg", v)));
        stacking.option("auto", "By its contents").option("no", "Nothing on top");
        stacking.setMaxWidth(Double.MAX_VALUE);
        stacking.onChange(v -> patch(Docs.of("stackable", "no".equals(v) ? Boolean.FALSE : null)));
        mayTop.getStyleClass().add("text-xs");
        mayTop.setWrapText(true);
        mayTop.setMinHeight(Region.USE_PREF_SIZE);
        mayTop.onChange(on -> patch(Docs.of("may_top", on)));
        VBox.setMargin(mayTop, new Insets(4, 0, 0, 0));
        VBox stackingCell = new VBox(4, Ui.text("Stacking", "text-xs font-medium text-muted-foreground"), stacking, mayTop);
        measureGrid = new CardGrid(8, 2, measuredLength, measuredWidth, measuredHeight, measuredGross, maxTopLoad, stackingCell);
        scan.onClick(() -> {
            if (scanPanel.isOpen()) {
                scanPanel.close();
            } else {
                scanPanel.open(List.of(ScanPanel.pallet(label())));
            }
        });
        HBox scanRow = new HBox(scan);
        scanRow.setAlignment(Pos.CENTER_LEFT);
        measureBody = new VBox(8, scanRow, scanPanel, measureGrid);
        measureBody.getStyleClass().add("wh-details-body");
        measure.getChildren().addAll(summaryRow, measureBody);

        addLine.setMaxWidth(Double.MAX_VALUE);
        addLine.onChange(v -> syncAdd());
        Ui.fixed(addCount, 80, -1);
        addCount.onInput(text -> syncAdd());
        addCount.addEventHandler(KeyEvent.KEY_PRESSED, e -> {
            if (e.getCode() == KeyCode.ENTER) {
                addBoxes();
            }
        });
        addButton.onClick(this::addBoxes);
        addRow = new HBox(8, Ui.grow(addLine), addCount, addButton);
        addRow.setAlignment(Pos.BOTTOM_LEFT);
        addLine.setMinWidth(0);
        contents = new VBox(8, Ui.text("Contents", "text-sm font-medium"), contentsSlot, addSlot);

        exceptionRow.setAlignment(Pos.CENTER_LEFT);
        right.getChildren().addAll(exceptionSlot, overHeight, overWeight, moreExpected, proposalBox, facts, weightNote, measure, contents,
                exceptionRow, new SafetyNote());

        rightScroll.setFitToWidth(true);
        rightScroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        rightScroll.setMinHeight(0);
        narrowScroll.setFitToWidth(true);
        narrowScroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        narrowScroll.setMinHeight(0);
        body.setMinSize(0, 0);
        VBox.setVgrow(body, Priority.ALWAYS);
        getChildren().addAll(header, body);

        sceneProperty().addListener((o, was, scene) -> {
            if (scene != null) {
                scene.widthProperty().addListener((w, a, b) -> arrange());
                arrange();
            }
        });
        Watch.on(this, store, s -> new Object[] {Docs.maps(s.project(), "lines"), Docs.maps(s.project(), "pallets"), s.boot(), s.wh()}, () -> {
            if (view != null) {
                render();
            }
        });
    }

    // ------------------------------------------------------------------ side by side, or one under the other

    private Boolean wide;

    private void arrange() {
        boolean now = getScene() == null || getScene().getWidth() >= WIDE;
        if (wide != null && wide == now) {
            return;
        }
        wide = now;
        narrowScroll.setContent(null);
        rightScroll.setContent(null);
        Ui.toggleCls(left, "wh-detail-left-wide", now);
        if (now) {
            left.setMinHeight(0);
            left.setPrefHeight(Region.USE_COMPUTED_SIZE);
            left.setMaxHeight(Double.MAX_VALUE);
            rightScroll.setContent(right);
            Ui.fixed(rightScroll, 416, -1);
            HBox row = new HBox(Ui.grow(left), rightScroll);
            row.setFillHeight(true);
            row.setMinSize(0, 0);
            body.getChildren().setAll(row);
        } else {
            Ui.fixed(left, -1, 416);
            VBox column = new VBox(left, right);
            column.setFillWidth(true);
            narrowScroll.setContent(column);
            body.getChildren().setAll(narrowScroll);
        }
    }

    // ------------------------------------------------------------------ what the user does

    private String label() {
        return Docs.str(view, "label", "");
    }

    private void startRename() {
        renaming = true;
        renameInput.value(label());
        render();
        renameInput.requestFocus();
        renameInput.selectAll();
    }

    private void endRename() {
        if (renaming) {
            renaming = false;
            render();
        }
    }

    private void show(String which) {
        show = which;
        buildStep = null;
        render();
    }

    private void patch(Map<String, Object> p) {
        store.whAct(Docs.of("type", "pallet_update", "label", label(), "patch", p), true);
    }

    private Map<String, Object> measured() {
        Map<String, Object> measured = Docs.map(pallet, "measured");
        return measured != null ? measured : Docs.of("length_cm", null, "width_cm", null, "height_cm", null, "gross_kg", null);
    }

    private void patchMeasured(String key, Double value) {
        patch(Docs.of("measured", Docs.with(measured(), key, value)));
    }

    private void ask(String title, String description, String confirm, boolean destructive, Runnable then) {
        store.ask(title, description, confirm, destructive).thenRun(ok -> {
            if (ok) {
                then.run();
            }
        });
    }

    private void addBoxes() {
        PalletsModel.Free chosen = chosenFree();
        Long k = Vals.boxCount(addCount.getText());
        if (chosen == null || k == null) {
            return;
        }
        store.whAct(PalletsModel.assignAction(label(), Docs.str(chosen.line(), "id"), k)).thenRun(ok -> {
            if (ok) {
                addCount.value("");
                syncAdd();
            }
        });
    }

    private PalletsModel.Free chosenFree() {
        String id = addLine.value();
        for (PalletsModel.Free f : free) {
            if (Docs.str(f.line(), "id", "").equals(id)) {
                return f;
            }
        }
        return null;
    }

    private void syncAdd() {
        addButton.disabled(chosenFree() == null || addCount.getText().isEmpty());
    }

    // ------------------------------------------------------------------ bringing it in line with the state

    /** Show this pallet: what the backend worked out about it, its record, and the pallets boxes can be moved to. */
    void update(Map<String, Object> view, Map<String, Object> pallet, List<String> others) {
        this.view = view;
        this.pallet = pallet;
        this.others = others;
        render();
    }

    /** The words above the arrangement take lines of their own when the toolbar is narrower than they are. */
    private void fitKind() {
        kindLabel.setPrefSize(Region.USE_COMPUTED_SIZE, Region.USE_COMPUTED_SIZE);
        double room = toolbar.getWidth() - toolbar.snappedLeftInset() - toolbar.snappedRightInset();
        if (room > 0 && kindLabel.prefWidth(-1) > room) {
            kindLabel.setPrefWidth(room);
            kindLabel.setPrefHeight(kindLabel.prefHeight(room));
        }
    }

    private void render() {
        Watch.keepingFocus(this, this::draw);
    }

    private void draw() {
        AppState s = store.get();
        busy = s.whBusy();
        lengthUnit = Store.lengthUnit(s);
        weightUnit = Store.weightUnit(s);
        List<Map<String, Object>> lines = Docs.maps(s.project(), "lines");
        boolean locked = Vals.truthy(view, "loaded");
        boolean empty = "empty".equals(view.get("state"));
        double boxes = Vals.num(view, "boxes");
        Map<String, Object> proposal = Docs.map(pallet, "proposal");
        Map<String, Object> current = PalletsModel.currentArrangement(pallet);
        Map<String, Object> showing = "proposed".equals(show) && proposal != null ? proposal : current;
        boolean showingProposal = showing == proposal && proposal != null;
        int total = showing == null ? 0 : Docs.list(showing, "boxes").size();
        String carries = PalletsModel.carries(s.wh(), label());

        header(locked, empty, boxes);

        // ---- the arrangement
        if (PalletsModel.drawable(showing)) {
            WhStyles.vis(switchBox, proposal != null);
            Ui.pseudo(showCurrent, "pressed-on", "current".equals(show));
            Ui.pseudo(showProposed, "pressed-on", "proposed".equals(show));
            kindLabel.setText(PalletsModel.arrangementKind(showingProposal, pallet));
            int at = buildStep != null ? buildStep : total;
            slider.range(1, Math.max(1, total));
            slider.value(at);
            stepLabel.setText(at + " of " + total);
            if (memo.changed("toolbar", proposal != null)) {
                toolbar.getChildren().clear();
                if (proposal != null) {
                    toolbar.getChildren().add(switchBox);
                }
                toolbar.getChildren().addAll(kindLabel, stepBox);
                toolbar.pushRight(stepBox);
            }
            viewer.show(Docs.maps(showing, "boxes"), Docs.map(showing, "space"), lines).upTo(at);
            if (memo.changed("left", true)) {
                left.getChildren().setAll(toolbar, viewer);
            }
        } else {
            String words = PalletsModel.noArrangementWords(view);
            if (memo.changed("left", false, boxes == 0, words)) {
                Empty nothing = new Empty(boxes == 0 ? "An empty pallet" : "No arrangement to show");
                if (words != null) {
                    nothing.words(words);
                }
                emptySlot.getChildren().setAll(nothing);
                left.getChildren().setAll(emptySlot);
            }
        }

        // ---- notices
        Map<String, Object> exceptionNow = Docs.map(view, "exception");
        Map<String, Object> reasons = reasons(s);
        if (memo.changed("exception", exceptionNow, reasons)) {
            exceptionSlot.getChildren().clear();
            if (exceptionNow != null) {
                String key = Vals.str(exceptionNow, "reason");
                Object words = reasons.get(key);
                TextFlow note = Txt.flow("text-sm", Txt.t(Vals.str(exceptionNow, "note") + " "),
                        Txt.link("Clear the exception", () -> store.whAct(Docs.of("type", "pallet_exception", "label", label(), "clear", true))));
                exceptionSlot.getChildren().add(new Callout(Tone.DANGER, "Exception: " + (words != null ? words : key), note));
            }
        }
        WhStyles.vis(exceptionSlot, exceptionNow != null);
        WhStyles.vis(overHeight, Vals.truthy(view, "over_height"));
        if (Vals.truthy(view, "over_height")) {
            overHeight.body("Higher than the maximum pallet height (" + Units.formatLength(Docs.num(Docs.map(view, "base"), "max_height_cm"), lengthUnit) + ").");
        }
        WhStyles.vis(overWeight, Vals.truthy(view, "over_weight"));
        double more = Vals.num(view, "more_expected");
        WhStyles.vis(moreExpected, more > 0);
        if (more > 0) {
            moreExpected.body("Still in packing: " + Format.plural(more, "more box", "more boxes") + " of its orders are not packed yet.");
        }

        // ---- the proposal
        WhStyles.vis(proposalBox, proposal != null);
        if (proposal != null && memo.changed("proposal", proposal, Vals.truthy(view, "stale_proposal"), lengthUnit, weightUnit, stepsOpen)) {
            proposal(proposal);
        } else if (proposal == null) {
            memo.forget("proposal");
        }

        // ---- the facts
        if (memo.changed("facts", view, pallet, carries, locked, busy, lengthUnit, weightUnit)) {
            facts(locked, carries);
        }
        String note = Vals.str(view, "weight_note");
        weightNote.setText(note);
        WhStyles.vis(weightNote, !note.isEmpty());

        // ---- measuring
        boolean measurable = !locked && !empty;
        WhStyles.vis(measure, measurable);
        // a scan is for one pallet that can be measured: not for the next one shown here, and not for one that was loaded meanwhile
        if (scanPanel.isOpen() && scanPanel.request() != null && (!measurable || !scanPanel.request().target().equals(label()))) {
            scanPanel.close();
        }
        if (measurable) {
            boolean prop = PalletsModel.measureOpen(view);
            if (measureProp == null || measureProp != prop) {
                measureProp = prop;
                measureOpen = prop;
            }
            // the block folds once a size is measured; not under a panel that just received that size
            measureOpen |= scanPanel.isOpen();
            WhStyles.vis(measureBody, measureOpen);
            Ui.pseudo(measure, "expanded", measureOpen);
            Map<String, Object> measured = measured();
            field(measuredLength, Docs.num(measured, "length_cm"));
            field(measuredWidth, Docs.num(measured, "width_cm"));
            field(measuredHeight, Docs.num(measured, "height_cm"));
            field(measuredGross, Docs.num(measured, "gross_kg"));
            field(maxTopLoad, Docs.num(pallet, "max_top_load_kg"));
            stacking.value(Boolean.FALSE.equals(pallet.get("stackable")) ? "no" : "auto");
            mayTop.checked(Vals.truthy(pallet, "may_top"));
        }

        // ---- contents
        if (memo.changed("contents", Docs.maps(view, "contents"), locked, moveLine, String.join("\n", others), lengthUnit, weightUnit)) {
            contents(locked);
        }
        WhStyles.vis(addSlot, !locked);
        if (!locked && memo.changed("add", lines, Docs.maps(s.project(), "pallets"))) {
            free = PalletsModel.freeLines(lines, Docs.maps(s.project(), "pallets"));
            if (free.isEmpty()) {
                addSlot.getChildren().setAll(addNone);
            } else {
                List<NativeSelect.Option> options = new ArrayList<>();
                options.add(new NativeSelect.Option("", "Add boxes of…"));
                for (PalletsModel.Free f : free) {
                    options.add(new NativeSelect.Option(Docs.str(f.line(), "id", ""), PalletsModel.freeLabel(f)));
                }
                String had = addLine.value();
                addLine.options(options);
                if (addLine.value() == null) {
                    addLine.value(had != null && options.stream().anyMatch(o -> o.value().equals(had)) ? had : "");
                }
                if (!addSlot.getChildren().contains(addRow)) {
                    addSlot.getChildren().setAll(addRow);
                }
            }
            syncAdd();
        }

        // ---- reporting an exception
        boolean reportable = !locked && exceptionNow == null && !empty;
        WhStyles.vis(exceptionRow, reportable);
        if (reportable && memo.changed("report", exception == null, reasons)) {
            if (exception == null) {
                exceptionRow.getChildren().setAll(new Btn("Report an exception…").variant(Btn.Variant.GHOST).size(Btn.Size.SM).tid("pallet-exception")
                        .onClick(() -> {
                            exception = "damaged";
                            render();
                        }));
            } else {
                List<NativeSelect.Option> options = new ArrayList<>();
                for (Map.Entry<String, Object> e : reasons.entrySet()) {
                    options.add(new NativeSelect.Option(e.getKey(), Vals.text(e.getValue())));
                }
                reason.options(options);
                reason.value(exception);
                if (memo.changed("reason-listener", true)) {
                    reason.onChange(v -> exception = v);
                }
                Btn markIt = new Btn("Mark").variant(Btn.Variant.DESTRUCTIVE).size(Btn.Size.SM).tid("pallet-exception-mark").onClick(() ->
                        store.whAct(Docs.of("type", "pallet_exception", "label", label(), "reason", exception)).thenRun(ok -> {
                            exception = null;
                            render();
                        }));
                Btn cancel = new Btn("Cancel").variant(Btn.Variant.GHOST).size(Btn.Size.SM).onClick(() -> {
                    exception = null;
                    render();
                });
                reason.setMinWidth(0);
                exceptionRow.getChildren().setAll(Ui.grow(reason), markIt, cancel);
            }
        }
    }

    private Map<String, Object> reasons(AppState s) {
        Map<String, Object> reasons = Docs.map(s.boot(), "exception_reasons");
        return reasons != null ? reasons : OTHER;
    }

    private static final Map<String, Object> OTHER = Docs.of("other", "Other");

    /** A field follows the state, but not against the hand that is typing in it while its changes are still on their way. */
    private void field(UnitField field, Double value) {
        if (busy && field.input().isFocused()) {
            return;
        }
        field.value(value);
    }

    // ------------------------------------------------------------------ the head

    private void header(boolean locked, boolean empty, double boxes) {
        String label = label();
        if (!memo.changed("header", label, renaming, view.get("state"), view.get("packing_status"), view.get("loading_status"),
                Vals.truthy(view, "simulated"), Vals.truthy(view, "mixed"), boxes > 0, boxes, locked, busy)) {
            return;
        }
        title.setText(label);
        List<Node> nodes = new ArrayList<>();
        nodes.add(renaming ? renameInput : title);
        if (empty) {
            nodes.add(new Pill("Empty"));
        } else {
            nodes.add(new PackingPill(Docs.str(view, "packing_status")).tid("detail-packing"));
            nodes.add(new LoadingPill(Docs.str(view, "loading_status")).tid("detail-loading"));
        }
        if (Vals.truthy(view, "simulated")) {
            nodes.add(new Pill(Tone.WARNING, "SIMULATED — not real picking"));
        }
        if (Vals.truthy(view, "mixed")) {
            nodes.add(new Pill("Mixed SKU").icon(false));
        } else if (boxes > 0) {
            nodes.add(new Pill("Single SKU").icon(false));
        }

        actions.getChildren().clear();
        if (boxes > 0 && !locked) {
            if ("in_packing".equals(view.get("packing_status"))) {
                actions.getChildren().add(new Btn("Mark Packed (complete)").size(Btn.Size.SM).disabled(busy).tid("pallet-mark-packed")
                        .onClick(() -> status("packed")));
            } else {
                actions.getChildren().add(new Btn("Reopen (In Packing)").variant(Btn.Variant.OUTLINE).size(Btn.Size.SM).disabled(busy)
                        .tid("pallet-mark-in-packing").onClick(() -> status("in_packing")));
            }
            actions.getChildren().add(new Btn("Optimize Pallet", Lucide.SPARKLES).variant(Btn.Variant.OUTLINE).size(Btn.Size.SM).iconSize(16)
                    .disabled(busy).tid("optimize-pallet").onClick(() -> store.whAct(Docs.of("type", "optimize_pallet", "label", label)).thenRun(ok -> {
                        if (ok) {
                            show = "proposed";
                            render();
                        }
                    })));
        }
        actions.getChildren().add(new Btn("Label", Lucide.PRINTER).variant(Btn.Variant.GHOST).size(Btn.Size.SM).iconSize(16).disabled(boxes == 0)
                .tid("pallet-print-label").onClick(() -> store.printPallets("labels", Docs.of("labels", Docs.listOf(label)))));
        if (locked) {
            actions.getChildren().add(new Btn("Record unloading").variant(Btn.Variant.OUTLINE).size(Btn.Size.SM).tid("pallet-unload").onClick(() ->
                    ask("Was " + label + " taken off the trailer?", "Confirm only when the pallet was physically unloaded. It becomes available again "
                            + "for changes and for consolidation.", "Yes, it was unloaded", false,
                            () -> store.whAct(Docs.of("type", "pallet_unload", "label", label)))));
        } else {
            actions.getChildren().add(new Btn(Lucide.TRASH_2).variant(Btn.Variant.GHOST).size(Btn.Size.SM).iconSize(16).label("Delete the pallet")
                    .tid("pallet-delete").onClick(() -> ask("Delete pallet " + label + "?", PalletsModel.deleteWords(view), "Delete", true,
                            () -> store.whAct(Docs.of("type", "pallet_delete", "label", label)).thenRun(ok -> {
                                if (ok) {
                                    store.selectPallet(null);
                                }
                            }))));
        }
        for (Node n : actions.getChildren()) {
            ((Region) n).setMinWidth(Region.USE_PREF_SIZE);
        }
        nodes.add(actions);
        header.getChildren().setAll(nodes);
        header.pushRight(actions);
    }

    private void status(String status) {
        store.whAct(Docs.of("type", "pallet_status", "labels", Docs.listOf(label()), "status", status));
    }

    // ------------------------------------------------------------------ the facts

    private void facts(boolean locked, String carries) {
        facts.clear();
        String source = Vals.str(view, "dims_source");
        TextFlow dims = Tid.set(Txt.flow("text-sm",
                Txt.t(Units.formatDims(Docs.num(view, "length_cm"), Docs.num(view, "width_cm"), Docs.num(view, "height_cm"), lengthUnit) + " "),
                Txt.t("(" + PalletsModel.DIMS_SOURCE.get(source) + ")", "text-xs " + ("estimate".equals(source) ? "text-warning-fg" : "text-muted-foreground"))),
                "pallet-dims");
        facts.row("Outline", dims);
        facts.row("Boxes", PalletsModel.boxesFact(view));
        facts.row("Box weight", PalletsModel.boxWeightFact(view, weightUnit));
        Double tare = Docs.num(view, "tare_kg");
        facts.row("Pallet (tare)", tare == null ? Ui.text("not entered", "text-sm text-warning-fg") : Ui.wrapped(Units.formatWeight(tare, weightUnit), "text-sm"));
        Double gross = Docs.num(view, "gross_kg");
        boolean weighed = Vals.truthy(Docs.map(pallet, "measured"), "gross_kg");
        facts.row("Gross weight", Tid.set(Txt.flow("text-sm",
                gross == null ? Txt.t("not known", "text-warning-fg") : Txt.t(Units.formatWeight(gross, weightUnit)), Txt.t(weighed ? " (weighed)" : "")),
                "pallet-gross"));
        Map<String, Object> cap = Docs.map(view, "capacity");
        Pill capPill = new Pill(PalletsModel.capacityTone(cap), PalletsModel.capacityPill(cap)).icon(false);
        HBox capLine = new HBox(6, Ui.text(PalletsModel.capacityText(cap, weightUnit), "text-sm"), capPill);
        capLine.setAlignment(Pos.CENTER_LEFT);
        VBox capBox = Tid.set(new VBox(capLine, Ui.wrapped(Vals.str(cap, "reason"), "text-xs text-muted-foreground")), "pallet-capacity");
        facts.row("Carries on top", capBox);
        String stackedOn = Vals.str(view, "stacked_on");
        if (!stackedOn.isEmpty() || carries != null) {
            TextFlow words = !stackedOn.isEmpty()
                    ? Txt.flow("text-sm", Txt.t("Stands on "), Txt.b(stackedOn), Txt.t(", banded to it"))
                    : Txt.flow("text-sm", Txt.t("Carries "), Txt.b(carries), Txt.t(", banded to it"));
            FlowRow stack = Tid.set(new FlowRow(8, words), "pallet-stack");
            if (!locked) {
                stack.getChildren().add(new Btn("Unstack").variant(Btn.Variant.OUTLINE).size(Btn.Size.XS).disabled(busy).tid("pallet-unstack").onClick(() ->
                        ask("Was the stack taken apart?", "The two pallets are recorded as standing by themselves again. Confirm only when they were "
                                + "physically separated.", "Yes, unstack", false, () -> store.whAct(Docs.of("type", "pallet_unstack", "label", label())))));
            }
            facts.row("Stack", stack);
        }
        facts.row("Destination", PalletsModel.destinationFact(view));
        facts.row("Orders", PalletsModel.ordersFact(view));
        facts.row("Source", PalletsModel.sourceFact(view));
        List<String> origin = Vals.texts(view, "origin");
        if (!origin.isEmpty()) {
            facts.row("Boxes came from", String.join(", ", origin));
        }
        Map<String, Object> loaded = Docs.map(view, "loaded");
        if (loaded != null) {
            facts.row("On the trailer", PalletsModel.loadedFact(loaded, lengthUnit));
        }
    }

    // ------------------------------------------------------------------ the proposal

    private void proposal(Map<String, Object> proposal) {
        String label = label();
        proposalBox.getChildren().clear();
        FlowRow pills = new FlowRow(8, new Pill(Tone.INFO, "Proposed arrangement — not applied"));
        if (Vals.truthy(view, "stale_proposal")) {
            pills.getChildren().add(new Pill(Tone.WARNING, "The pallet changed since: optimize again"));
        }
        proposalBox.getChildren().add(pills);
        List<PalletsModel.Compare> rows = PalletsModel.compare(proposal, lengthUnit, weightUnit);
        if (!rows.isEmpty()) {
            AutoTable table = new AutoTable(8, 2).columns(AutoTable.col().shrinkTo(96), AutoTable.col().shrinkTo(64), AutoTable.col().shrinkTo(64))
                    .tid("proposal-compare").cls("wh-table-plain");
            table.head(null, Ui.text("Now", "text-xs font-medium"), Ui.text("Proposed", "text-xs font-medium"));
            for (PalletsModel.Compare row : rows) {
                table.row(Ui.wrapped(row.what(), "text-sm text-muted-foreground"), Ui.wrapped(row.now(), "text-sm"),
                        Ui.wrapped(row.proposed(), "text-sm font-medium"));
            }
            proposalBox.getChildren().add(new XScroll(table));
        }
        Map<String, Object> validation = Docs.map(proposal, "validation");
        if (validation != null && !Vals.truthy(validation, "ok")) {
            proposalBox.getChildren().add(new Callout(Tone.DANGER, "This arrangement did not pass the checks",
                    String.join(" ", Vals.texts(validation, "problems"))));
        }
        for (String n : Vals.texts(validation, "notes")) {
            proposalBox.getChildren().add(new Callout(Tone.WARNING, null, n));
        }
        for (String n : Vals.texts(proposal, "notes")) {
            proposalBox.getChildren().add(Ui.wrapped(n, "text-xs text-muted-foreground"));
        }
        proposalBox.getChildren().add(Ui.wrapped("A heuristic result, not a proven optimum. Nothing is recorded as rearranged until you confirm that the "
                + "pallet was physically rebuilt this way.", "text-xs text-muted-foreground"));
        Btn confirm = new Btn("Confirm: rebuilt this way").size(Btn.Size.SM).disabled(PalletsModel.confirmDisabled(view, proposal)).tid("proposal-confirm")
                .onClick(() -> ask("Was " + label + " rebuilt as proposed?", "Confirm only when the boxes physically stand as the build steps say. "
                        + "The pallet's size is then taken from this arrangement.", "Yes, it was rebuilt", false,
                        () -> store.whAct(Docs.of("type", "arrangement", "label", label, "decision", "confirm"))));
        Btn reject = new Btn("Reject").variant(Btn.Variant.OUTLINE).size(Btn.Size.SM).tid("proposal-reject")
                .onClick(() -> store.whAct(Docs.of("type", "arrangement", "label", label, "decision", "reject")));
        Btn toggle = new Btn(PalletsModel.stepsToggleText(stepsOpen, proposal)).variant(Btn.Variant.GHOST).size(Btn.Size.SM).tid("proposal-steps-toggle")
                .onClick(() -> {
                    stepsOpen = !stepsOpen;
                    render();
                });
        proposalBox.getChildren().add(new FlowRow(8, confirm, reject, toggle));
        if (stepsOpen) {
            VBox steps = new VBox(2);
            steps.setPadding(new Insets(8));
            for (Map<String, Object> st : Docs.maps(proposal, "steps")) {
                Label n = Ui.text(Vals.text(st.get("n")) + ".", "tnum text-sm text-muted-foreground");
                n.setAlignment(Pos.TOP_RIGHT);
                Ui.fixed(n, 28, -1);
                TextFlow words = Txt.flow("text-sm", Txt.b(PalletsModel.stepName(st)), Txt.t(PalletsModel.stepWords(st, lengthUnit)));
                HBox li = Tid.set(new HBox(8, n, Ui.grow(words)), "proposal-step");
                li.setAlignment(Pos.TOP_LEFT);
                steps.getChildren().add(li);
            }
            YScroll list = new YScroll(steps, 256);
            list.getStyleClass().add("wh-steps");
            Tid.set(list, "proposal-steps");
            proposalBox.getChildren().add(list);
        }
    }

    // ------------------------------------------------------------------ the contents

    private void contents(boolean locked) {
        AutoTable table = new AutoTable(8, 4).alignTop().tid("pallet-contents").columns(AutoTable.col(), AutoTable.col(), AutoTable.col().right(),
                AutoTable.col(), AutoTable.col().right(), AutoTable.col().right());
        table.head(head("SKU"), head("Order"), head("Boxes"), head("Box size"), head("Box weight"), null);
        List<Map<String, Object>> rows = Docs.maps(view, "contents");
        for (Map<String, Object> c : rows) {
            String lineId = Vals.str(c, "line_id");
            String sku = Vals.str(c, "sku");
            Label name = Ui.text(Vals.str(c, "name"), "text-xs text-muted-foreground");
            name.setMaxWidth(192);
            name.setMinWidth(0);
            name.setTextOverrun(OverrunStyle.ELLIPSIS);
            VBox what = new VBox(Ui.text(sku.isEmpty() ? "–" : sku, "text-sm font-medium"), name);
            Double weight = Docs.num(c, "weight_kg");
            Node action = null;
            if (!locked && lineId.equals(moveLine)) {
                action = moveEditor(c);
            } else if (!locked) {
                action = new Btn("Move…").variant(Btn.Variant.GHOST).size(Btn.Size.XS).tid("move-boxes").onClick(() -> {
                    moveLine = lineId;
                    moveCount = new Input(Vals.text(c.get("count"))).label("Boxes to move").cls("tnum wh-input-sm").tid("move-count");
                    Ui.fixed(moveCount, 56, -1);
                    moveTo = new NativeSelect().label("Move to").cls("wh-select-sm text-xs").tid("move-to");
                    moveTo.option("", "Off the pallet");
                    for (String o : others) {
                        moveTo.option(o, "to " + o);
                    }
                    moveTo.value("");
                    Ui.fixed(moveTo, 128, -1);
                    render();
                });
            }
            table.row(what, Ui.text(PalletsModel.orderCell(c), "text-sm"), Ui.text(Format.count(Docs.num(c, "count")), "tnum text-sm"),
                    Ui.text(PalletsModel.sizeCell(c, lengthUnit), "text-xs"),
                    weight == null ? Ui.text("not known", "tnum text-xs text-warning-fg") : Ui.text(Units.formatWeight(weight, weightUnit), "tnum text-xs"),
                    action).tid("pallet-content-row");
        }
        if (rows.isEmpty()) {
            table.spanning(Ui.text("No boxes on this pallet.", "text-sm text-muted-foreground"), 16);
        }
        XScroll scroll = new XScroll(table);
        scroll.getStyleClass().add("wh-table-frame");
        contentsSlot.getChildren().setAll(scroll);
    }

    private static Label head(String text) {
        return Ui.text(text, "text-xs font-medium");
    }

    private Node moveEditor(Map<String, Object> c) {
        String lineId = Vals.str(c, "line_id");
        Runnable close = () -> {
            moveLine = null;
            render();
        };
        Btn move = new Btn("Move").size(Btn.Size.XS).tid("move-confirm").onClick(() -> {
            Long k = Vals.boxCount(moveCount.getText());
            if (k == null) {
                return;
            }
            store.whAct(PalletsModel.moveAction(label(), moveTo.value(), lineId, k)).thenRun(ok -> {
                if (ok) {
                    close.run();
                }
            });
        });
        Btn cancel = new Btn("Cancel").variant(Btn.Variant.GHOST).size(Btn.Size.XS).onClick(close);
        HBox editor = new HBox(4, moveCount, moveTo, move, cancel);
        editor.setAlignment(Pos.CENTER_RIGHT);
        return editor;
    }

    /** For tests of the layout: is the 3D view beside the facts. */
    boolean sideBySide() {
        return Boolean.TRUE.equals(wide);
    }
}
