package com.warehousecube.ui.wh;

import com.warehousecube.ui.kit.Btn;
import com.warehousecube.ui.kit.Callout;
import com.warehousecube.ui.kit.Check;
import com.warehousecube.ui.kit.Icons;
import com.warehousecube.ui.kit.Input;
import com.warehousecube.ui.kit.Lucide;
import com.warehousecube.ui.kit.NativeSelect;
import com.warehousecube.ui.kit.Pill;
import com.warehousecube.ui.kit.RangeSlider;
import com.warehousecube.ui.kit.Tid;
import com.warehousecube.ui.kit.Tone;
import com.warehousecube.ui.kit.Ui;
import com.warehousecube.ui.kit.UnitField;
import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.lib.Js;
import com.warehousecube.ui.state.AppState;
import com.warehousecube.ui.state.Store;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

/**
 * Loading Mode: the approved pallet plan, one pallet at a time. A pallet counts as loaded
 * only when the loader confirms it by its label; where it really went is recorded.
 */
public final class LoadingScreen extends Page {
    private final Store store;
    private final Memo memo = new Memo();

    /** Which step of the sequence the trailer view shows: null follows the loading (what is confirmed so far). */
    private Integer at;
    private LoadingModel.Sequence seq;
    private Map<String, Object> record;

    // ---- another position than planned: null fields while the editor is closed
    private boolean elsewhereOpen;
    private Double elsewhereX;
    private Double elsewhereY;
    private boolean elsewhereRotated;
    private String elsewhereOn = "";

    private Node empty;
    private List<Node> main;

    // ---- the sequence at the left
    private final Block sequenceBlock = new Block("");
    private final Label progress = new Label();
    private final VBox stepList = new VBox();
    private final ScrollPane stepScroll = new ScrollPane(stepList);

    // ---- the trailer and its stepper
    private final VBox notices = new VBox(8);
    private final Callout invalid = new Callout(Tone.DANGER, "This plan failed validation", "Do not load from it. Replan in the Load Planner.");
    private final Callout review = new Callout(Tone.WARNING, "The plan needs review before loading goes on").tid("loading-review");
    private PalletTrailer trailer;
    private final Btn first = stepButton(Lucide.CHEVRON_FIRST, "First: empty truck", "Empty truck", "loading-first");
    private final Btn prev = stepButton(Lucide.CHEVRON_LEFT, "Previous step", "Previous step", "loading-prev");
    private final RangeSlider slider = new RangeSlider(0, 1, 0).step(1).label("Loading sequence").tid("loading-slider");
    private final Btn forward = stepButton(Lucide.CHEVRON_RIGHT, "Next step", "Next step", "loading-next");
    private final Btn last = stepButton(Lucide.CHEVRON_LAST, "Last: the whole plan", "The whole plan", "loading-last");
    private final Label shownLabel = Tid.set(Ui.text("", "tnum text-sm"), "loading-shown");
    private final Btn follow = new Btn("As loaded now").variant(Btn.Variant.GHOST).size(Btn.Size.SM).tid("loading-follow")
            .tip("Show the trailer as it is loaded now");

    // ---- the panel at the right
    private final Block currentBlock = new Block();
    private final Block confirmBlock = new Block("Confirm");
    private final Callout notReady = new Callout(Tone.WARNING, "", "The next position is for freight that is still in packing or not built yet. Do not "
            + "load anything into it. Wait for it, or switch to Plan by Packed Status and replan with what is ready.").tid("next-not-ready");
    private final Input scan = new Input().placeholder("Scan or type the pallet label").label("Pallet label or barcode").cls("wh-scan").tid("loading-scan");
    private final Btn scanConfirm = new Btn("Confirm").tid("loading-scan-confirm");
    private final Btn confirmLoaded = new Btn("", Lucide.CHECK).size(Btn.Size.LG).iconSize(16).tid("confirm-loaded");
    private final Block elsewhereBlock = new Block("Put somewhere else?");
    private final Btn recordElsewhere = new Btn("Record the actual position…").size(Btn.Size.SM).variant(Btn.Variant.OUTLINE).tid("record-elsewhere");
    private final VBox elsewhereEditor = new VBox(8);
    private final UnitField actualX;
    private final UnitField actualY;
    private final Check turned = new Check("Turned a quarter (its width along the trailer)");
    private final NativeSelect standsOn = new NativeSelect().label("Stands on");
    private final Btn elsewhereConfirm = new Btn("").size(Btn.Size.SM).tid("record-elsewhere-confirm");
    private final Btn exception = new Btn("Cannot load it: report an exception").size(Btn.Size.SM).variant(Btn.Variant.GHOST).tid("loading-exception");
    private final Block mistakeBlock = new Block("Mistake?");
    private final Btn undo = new Btn("").size(Btn.Size.SM).variant(Btn.Variant.GHOST).tid("undo-last");

    public LoadingScreen(Store store) {
        super("section-loading-page");
        this.store = store;
        WhStyles.add(this);
        actualX = new UnitField(store, "From the front wall", UnitField.Quantity.LENGTH).min(0.0).testId("actual-x").onChange(v -> {
            elsewhereX = v;
            syncElsewhere();
        });
        actualY = new UnitField(store, "From the left wall", UnitField.Quantity.LENGTH).min(0.0).testId("actual-y").onChange(v -> {
            elsewhereY = v;
            syncElsewhere();
        });
        Watch.on(this, store, s -> new Object[] {Docs.map(s.project(), "load"), Docs.maps(s.project(), "pallets"), Docs.map(s.wh(), "review"), s.whBusy(),
            Store.lengthUnit(s), Store.weightUnit(s), s.whError()}, this::render);
    }

    private static Btn stepButton(Lucide icon, String label, String tip, String testId) {
        return new Btn(icon).variant(Btn.Variant.OUTLINE).size(Btn.Size.ICON).label(label).tip(tip).tid(testId);
    }

    // ------------------------------------------------------------------ building

    private Node empty() {
        return new Empty("No approved loading plan").words("Loading Mode follows an approved pallet plan. Make one in the Load Planner and approve it.")
                .buttons(new Btn("Go to the Load Planner").tid("go-planner").onClick(() -> store.setSection("planner")));
    }

    private List<Node> main() {
        // ---- the sequence
        progress.getStyleClass().add("text-sm");
        Btn phone = new Btn("Phone", Lucide.SCAN_LINE).size(Btn.Size.XS).variant(Btn.Variant.GHOST).iconSize(14).tid("loader-phone")
                .tip("Loader's phone: follow and confirm this plan on a phone").onClick(() -> store.openDialog(PhonePanel.DIALOG));
        Btn print = new Btn("Print", Lucide.PRINTER).size(Btn.Size.XS).variant(Btn.Variant.GHOST).iconSize(14)
                .onClick(() -> store.printPallets("loading"));
        phone.setMinWidth(Region.USE_PREF_SIZE);
        print.setMinWidth(Region.USE_PREF_SIZE);
        sequenceBlock.action(new HBox(2, phone, print));
        stepScroll.getStyleClass().add("wh-aside-list");
        stepScroll.setFitToWidth(true);
        stepScroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        stepScroll.setMinHeight(0);
        Tid.set(stepScroll, "loading-steps");
        VBox.setVgrow(stepScroll, Priority.ALWAYS);
        VBox side = new VBox(sequenceBlock, stepScroll);
        side.getStyleClass().add("wh-side-column");
        Ui.fixed(side, 336, -1);
        side.setMinHeight(0);

        // ---- the trailer
        notices.setPadding(new Insets(12, 12, 0, 12));
        notices.getChildren().addAll(new WhError(store), invalid, review);
        trailer = new PalletTrailer(store);
        trailer.setMinHeight(288);
        trailer.onSelect(this::setPicked);
        VBox.setVgrow(trailer, Priority.ALWAYS);
        first.onClick(() -> setAt(0));
        prev.onClick(() -> setAt(seq.shown(at) - 1));
        forward.onClick(() -> setAt(seq.shown(at) + 1));
        last.onClick(() -> setAt(seq.total()));
        slider.onChange(v -> {
            int to = (int) Math.round(v);
            if (seq != null && to != seq.shown(at)) {
                setAt(to);
            }
        });
        HBox.setHgrow(slider, Priority.ALWAYS);
        slider.setMaxWidth(Double.MAX_VALUE);
        slider.setMinWidth(0);
        shownLabel.setAlignment(Pos.CENTER_RIGHT);
        Ui.fixed(shownLabel, 144, -1);
        follow.onClick(() -> setAt(null));
        follow.setMinWidth(Region.USE_PREF_SIZE);
        HBox stepper = new HBox(first, prev, slider, forward, last, shownLabel, follow);
        stepper.getStyleClass().add("wh-stepper");
        Tid.set(stepper, "loading-stepper");
        VBox centre = new VBox(notices, trailer, stepper);
        centre.setMinSize(0, 0);

        // ---- the panel
        scan.textProperty().addListener((o, was, now) -> syncScan());
        scan.addEventHandler(KeyEvent.KEY_PRESSED, e -> {
            if (e.getCode() == KeyCode.ENTER && !Js.trim(scan.getText()).isEmpty()) {
                onScan();
                e.consume();
            }
        });
        Node icon = Icons.of(Lucide.SCAN_LINE, 16, "wh-scan-icon");
        StackPane.setAlignment(icon, Pos.CENTER_LEFT);
        StackPane.setMargin(icon, new Insets(0, 0, 0, 8));
        StackPane scanBox = new StackPane(scan, icon);
        scanBox.setMinWidth(0);
        scanConfirm.onClick(this::onScan);
        scanConfirm.setMinWidth(Region.USE_PREF_SIZE);
        HBox scanRow = new HBox(8, Ui.grow(scanBox), scanConfirm);
        confirmLoaded.setMaxWidth(Double.MAX_VALUE);
        confirmLoaded.onClick(() -> confirm(Vals.str(seq.next(), "label")));
        confirmBlock.content(notReady, scanRow, confirmLoaded, Ui.wrapped("Confirm only when the pallet physically stands at the position shown. "
                + "Nothing is marked as loaded automatically.", "text-xs text-muted-foreground"));

        recordElsewhere.onClick(() -> {
            Map<String, Object> current = seq.current(at);
            elsewhereOpen = true;
            elsewhereX = Docs.num(current, "x", 0);
            elsewhereY = Docs.num(current, "y", 0);
            elsewhereRotated = Vals.truthy(current, "rotated");
            elsewhereOn = "";
            actualX.value(elsewhereX);
            actualY.value(elsewhereY);
            render();
        });
        turned.getStyleClass().add("text-sm");
        turned.onChange(on -> elsewhereRotated = on);
        standsOn.setMaxWidth(Double.MAX_VALUE);
        standsOn.onChange(v -> elsewhereOn = v);
        elsewhereConfirm.onClick(this::recordElsewhere);
        Btn cancel = new Btn("Cancel").size(Btn.Size.SM).variant(Btn.Variant.GHOST).onClick(() -> {
            elsewhereOpen = false;
            render();
        });
        elsewhereEditor.getChildren().addAll(new CardGrid(8, 2, actualX, actualY), turned, standsOn, new HBox(8, elsewhereConfirm, cancel));
        exception.onClick(() -> {
            String label = Vals.str(seq.current(at), "label");
            store.ask("Report an exception for " + label + "?", "The pallet is put on hold and left out of the plan, which then needs review.",
                    "Put on hold", true).thenRun(ok -> {
                        if (ok) {
                            store.whAct(Docs.of("type", "pallet_exception", "label", label, "reason", "hold", "note", "Reported in Loading Mode"));
                        }
                    });
        });
        VBox elsewhereBox = new VBox(8, recordElsewhere, elsewhereEditor, exception);
        elsewhereBlock.content(elsewhereBox);
        for (Btn b : List.of(recordElsewhere, exception, undo)) {
            b.setMaxWidth(Region.USE_PREF_SIZE);
        }

        undo.onClick(() -> {
            Map<String, Object> lastLoaded = LoadingModel.lastLoaded(Docs.maps(store.get().project(), "pallets"));
            if (lastLoaded == null) {
                return;
            }
            String label = Vals.str(lastLoaded, "label");
            store.ask("Was " + label + " taken off the trailer?", "Its loaded record is removed. Confirm only when it was physically unloaded.",
                    "Yes, it was unloaded").thenRun(ok -> {
                        if (ok) {
                            store.whAct(Docs.of("type", "pallet_unload", "label", label));
                        }
                    });
        });
        mistakeBlock.content(undo);

        VBox column = new VBox(currentBlock, confirmBlock, elsewhereBlock, mistakeBlock, new Block(new SafetyNote()).noBorder());
        column.setFillWidth(true);
        ScrollPane aside = new ScrollPane(column);
        aside.getStyleClass().add("wh-aside");
        aside.setFitToWidth(true);
        aside.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        aside.setMinHeight(0);
        Ui.fixed(aside, 384, -1);
        Tid.set(aside, "loading-panel");
        return List.of(side, Ui.grow(centre), aside);
    }

    // ------------------------------------------------------------------ what the user does

    private void setAt(Integer to) {
        at = to;
        render();
    }

    private void setPicked(String label) {
        setAt(seq == null ? null : seq.pick(label));
    }

    private void confirm(String label) {
        store.whAct(Docs.of("type", "confirm_load", "label", label)).thenRun(ok -> {
            if (ok) {
                scan.value("");
                setPicked(null);
                scan.requestFocus();
            }
        });
    }

    private void onScan() {
        LoadingModel.Scan found = LoadingModel.scan(seq, scan.getText());
        switch (found.kind()) {
            case UNKNOWN -> store.whAct(Docs.of("type", "confirm_load", "label", scan.getText()));          // the backend says why
            case OUT_OF_ORDER -> {
                setPicked(found.label());
                store.whAct(Docs.of("type", "confirm_load", "label", found.label()));
            }
            default -> confirm(found.label());
        }
    }

    private void recordElsewhere() {
        Map<String, Object> current = seq.current(at);
        if (current == null || !elsewhereOpen || elsewhereX == null || elsewhereY == null) {
            return;
        }
        String label = Vals.str(current, "label");
        store.ask("Record " + label + " where it actually stands?", "The position you entered is stored as the pallet's real place on the trailer. "
                + "The rest of the plan must then be reviewed and replanned around it.", "Record the actual position").thenRun(ok -> {
                    if (!ok) {
                        return;
                    }
                    store.whAct(LoadingModel.actualAction(label, elsewhereX, elsewhereY, elsewhereRotated, elsewhereOn)).thenRun(done -> {
                        if (done) {
                            elsewhereOpen = false;
                            setPicked(null);
                        }
                    });
                });
    }

    private void syncScan() {
        scanConfirm.disabled(store.get().whBusy() || Js.trim(scan.getText()).isEmpty());
    }

    private void syncElsewhere() {
        elsewhereConfirm.disabled(store.get().whBusy() || elsewhereX == null || elsewhereY == null);
    }

    // ------------------------------------------------------------------ bringing the screen in line with the state

    private void render() {
        Watch.keepingFocus(this, this::draw);
    }

    private void draw() {
        AppState s = store.get();
        Map<String, Object> load = Docs.map(s.project(), "load");
        record = Docs.map(load, "plan");
        if (record == null) {
            seq = null;
            if (empty == null || !getChildren().contains(empty)) {
                empty = empty();
                getChildren().setAll(Ui.grow(empty));
            }
            return;
        }
        if (main == null) {
            main = main();
        }
        if (getChildren().size() != main.size() || getChildren().get(0) != main.get(0)) {
            getChildren().setAll(main);
        }
        List<Map<String, Object>> pallets = Docs.maps(s.project(), "pallets");
        boolean busy = s.whBusy();
        String lengthUnit = Store.lengthUnit(s);
        String weightUnit = Store.weightUnit(s);
        if (memo.changed("sequence", record, pallets)) {
            seq = LoadingModel.sequence(record, pallets);
        }
        Map<String, Object> next = seq.next();
        Map<String, Object> viewed = seq.viewed(at);
        Map<String, Object> current = seq.current(at);
        Map<String, Object> riding = seq.topOf(current);
        int total = seq.total();
        int shown = seq.shown(at);

        // ---- the sequence
        sequenceBlock.title("Loading sequence · version " + Vals.text(record.get("version")));
        if (memo.changed("progress", seq)) {
            sequenceBlock.content(Tid.set(Txt.flow("text-sm", Txt.b(String.valueOf(seq.done())), Txt.t(seq.progressTail())), "loading-progress"));
        }
        if (memo.changed("steps", seq, current)) {
            stepList.getChildren().clear();
            for (Map<String, Object> u : seq.steps()) {
                stepList.getChildren().add(stepRow(u, current));
            }
        }

        // ---- the notices
        boolean valid = Vals.truthy(Docs.map(record, "plan"), "valid");
        Map<String, Object> rev = Docs.map(s.wh(), "review");
        boolean needsReview = Vals.truthy(rev, "needs_review");
        WhStyles.vis(invalid, !valid);
        WhStyles.vis(review, needsReview);
        if (needsReview && memo.changed("review", rev)) {
            review.body(Txt.flow("text-sm", Txt.t(LoadingModel.reviewText(rev) + " "),
                    Txt.link("Replan in the Load Planner", () -> store.setSection("planner"))));
        }
        WhStyles.vis(notices, !valid || needsReview || (s.whError() != null && !s.whError().isEmpty()));

        // ---- the trailer
        trailer.record(record).kinds(seq.kinds());
        if (memo.changed("view", record, seq, at)) {
            trailer.upTo(seq.shownStep(at));
            trailer.current(viewed != null && !seq.isLoaded(viewed) ? Docs.num(viewed, "step") : null);
            trailer.selected(viewed == null ? null : Vals.str(viewed, "label"));
        }
        first.disabled(shown <= 0);
        prev.disabled(shown <= 0);
        forward.disabled(shown >= total);
        last.disabled(shown >= total);
        slider.range(0, Math.max(1, total));
        slider.value(shown);
        shownLabel.setText(seq.shownText(at));
        follow.disabled(at == null);

        // ---- the panel: the pallet
        if (memo.changed("current", seq, current, lengthUnit, weightUnit)) {
            if (current != null) {
                List<Node> nodes = new ArrayList<>();
                nodes.add(Ui.text(seq.panelHead(current), "text-xs font-medium text-muted-foreground"));
                nodes.add(Tid.set(Ui.wrapped(Vals.str(current, "label"), "wh-loading-label"), "loading-label"));
                if (riding != null) {
                    nodes.add(Tid.set(Txt.flow("text-lg font-medium", Txt.t("with "), Txt.b(Vals.str(riding, "label")),
                            Txt.t(" banded on top: one stack, one move")), "loading-stack"));
                }
                nodes.add(Tid.set(Ui.wrapped(Labels.positionText(current, lengthUnit), "wh-position text-base font-medium"), "loading-position"));
                VBox lines = new VBox(2, Ui.wrapped(seq.dimsLine(current, lengthUnit), "text-sm"), Ui.wrapped(seq.grossLine(current, weightUnit), "text-sm"),
                        Ui.wrapped(seq.kindLine(current), "text-sm"));
                if (Vals.truthy(current, "under") && riding == null) {
                    lines.getChildren().add(Txt.flow("text-sm", Txt.t("Carries "), Txt.b(Vals.text(current.get("under"))), Txt.t(" on top later.")));
                }
                nodes.add(lines);
                for (String w : Vals.texts(current, "warnings")) {
                    nodes.add(new Callout(LoadingModel.warningTone(w), null, w));
                }
                currentBlock.content(nodes.toArray(new Node[0]));
            } else {
                currentBlock.content(new Callout(Tone.SUCCESS, "Every planned pallet is confirmed loaded",
                        "Check the securement of the load before the doors are closed.").tid("loading-complete"));
            }
        }

        // ---- the panel: confirming
        WhStyles.vis(confirmBlock, next != null);
        if (next != null) {
            boolean ready = seq.nextReady();
            WhStyles.vis(notReady, !ready);
            notReady.title(Vals.str(next, "label") + " is not ready");
            confirmLoaded.text(seq.confirmText());
            confirmLoaded.disabled(busy || !ready);
            syncScan();
        }

        // ---- the panel: somewhere else
        boolean may = seq.mayGoElsewhere(current);
        WhStyles.vis(elsewhereBlock, may);
        if (may) {
            WhStyles.vis(recordElsewhere, !elsewhereOpen);
            WhStyles.vis(elsewhereEditor, elsewhereOpen);
            if (elsewhereOpen) {
                List<String> floor = seq.floorLoaded();
                if (memo.changed("floor", String.join("\n", floor))) {
                    List<NativeSelect.Option> options = new ArrayList<>();
                    options.add(new NativeSelect.Option("", "On the floor"));
                    for (String label : floor) {
                        options.add(new NativeSelect.Option(label, "On top of " + label));
                    }
                    standsOn.options(options);
                }
                standsOn.value(elsewhereOn);
                turned.checked(elsewhereRotated);
                elsewhereConfirm.text("Record " + Vals.str(current, "label") + " there");
                syncElsewhere();
            }
        }

        // ---- the panel: a mistake
        Map<String, Object> lastLoaded = LoadingModel.lastLoaded(pallets);
        WhStyles.vis(mistakeBlock, lastLoaded != null);
        if (lastLoaded != null) {
            undo.text("Record that " + Vals.str(lastLoaded, "label") + " was unloaded");
        }
    }

    private Node stepRow(Map<String, Object> u, Map<String, Object> current) {
        boolean ok = seq.isLoaded(u);
        boolean isNext = u == seq.next();
        boolean waiting = seq.waiting(u);
        Label number = new Label();
        number.getStyleClass().add("wh-step-number");
        if (ok) {
            number.setGraphic(Icons.of(Lucide.CHECK, 14));
            number.getStyleClass().add("wh-step-number-done");
        } else {
            number.setText(String.valueOf(seq.numberOf(u)));
            if (isNext) {
                number.getStyleClass().add("wh-step-number-next");
            }
        }
        number.setMinSize(24, 24);
        FlowRow title = new FlowRow(6, Ui.text(seq.stepTitle(u), "text-sm font-bold"));
        if (ok) {
            title.getChildren().add(Ui.text("loaded", "text-xs"));
        } else if (isNext && !waiting) {
            title.getChildren().add(new Pill(Tone.INFO, "Next").icon(false));
        } else if (waiting) {
            title.getChildren().add(new Pill(Tone.WARNING, "Not ready").icon(false));
        }
        if ("unverified".equals(u.get("stack"))) {
            title.getChildren().add(new Pill(Tone.DANGER, "UNVERIFIED stack").icon(false));
        }
        VBox words = new VBox(title, Ui.wrapped(seq.stepLine(u), "text-xs text-muted-foreground"));
        words.setMinWidth(0);
        HBox row = new HBox(number, Ui.grow(words));
        row.setAlignment(Pos.TOP_LEFT);
        row.getStyleClass().addAll("wh-rows-item", "wh-step");
        if (ok) {
            row.getStyleClass().add("wh-step-done");
        }
        if (current != null && Vals.str(current, "label").equals(Vals.str(u, "label"))) {
            row.getStyleClass().add("wh-row-selected");
        }
        Tid.set(row, "loading-step");
        Data.set(row, "state", seq.stepState(u));
        Data.set(row, "label", Vals.str(u, "label"));
        String label = Vals.str(u, "label");
        Press.on(row, () -> setPicked(label));
        return row;
    }
}
