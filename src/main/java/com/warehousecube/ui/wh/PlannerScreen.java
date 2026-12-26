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
import com.warehousecube.ui.kit.UnitField;
import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.lib.Units;
import com.warehousecube.ui.state.Api;
import com.warehousecube.ui.state.AppState;
import com.warehousecube.ui.state.Store;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

/**
 * The Load Planner section: the trailer planned from pallets. Plan by Truck (the whole
 * manifest, with space reserved for what is not ready) or Plan by Packed Status (only
 * confirmed pallets). A new plan is a proposal next to the approved one until the user
 * approves it.
 */
public final class PlannerScreen extends Page {
    private final Store store;
    private final Memo memo = new Memo();

    // ---- the settings at the left
    private final Block truckBlock = new Block("Truck");
    private final VBox byTruck = modeCard("Plan by Truck", "The whole manifest. Pallets that are not ready get a reserved, forecast position.",
            "mode-by-truck", () -> mode("by_truck", null));
    private final VBox byPacked = modeCard("Plan by Packed Status", "Only pallets confirmed as Packed. Nothing in packing is planned.",
            "mode-by-packed", () -> mode("by_packed", null));
    private final Check reserve = new Check().tid("reserve-space");
    private final HBox reserveRow;
    private final Label counts = Tid.set(Ui.wrapped("", "text-xs text-muted-foreground"), "planner-counts");
    private final NativeSelect stackMode = new NativeSelect().label("Stacking").tid("stack-mode");
    private final Label stackWords = Ui.wrapped("", "text-xs text-muted-foreground");
    private final Check sameDestination = new Check("Stack only pallets of one destination").tid("stack-same-destination");
    private final Check unverified = new Check().tid("allow-unverified");
    private final HBox unverifiedRow;
    private final UnitField clearance;
    private final Input goal = new Input().placeholder("no goal").label("Volume goal").tid("volume-goal");
    private final Label goalUnit = Ui.text("", "text-sm text-muted-foreground");
    private final UnitField length;
    private final UnitField width;
    private final UnitField deck;
    private final UnitField maxHeight;
    private final UnitField tare;
    private final UnitField maxGross;
    private final UnitField liftWeight;
    private final UnitField liftHeight;
    private final UnitField airbagMin;
    private final UnitField airbagMax;
    private final Btn planButton = new Btn("Plan the load", Lucide.ROUTE).size(Btn.Size.LG).iconSize(16).tid("plan-load");

    // ---- the plan
    private final VBox notices = new VBox(8);
    private final Callout review = new Callout(Tone.WARNING, "The approved plan needs review").tid("plan-review");
    private final HBox showBar = new HBox();
    private final Button showPending = new Button();
    private final Button showApproved = new Button();
    private final StackPane slot = new StackPane();
    private String show = "pending";

    // ---- the record on screen
    private HBox recordPanel;
    private String recordId;
    private PalletTrailer trailer;
    private Input reason;
    private Btn approve;
    private Btn reject;
    private Block headBlock;
    private Block resultBlock;
    private Block leftOutBlock;
    private Block airbagBlock;
    private Block unitsBlock;
    private Block versionsBlock;
    private String selected;

    // ---- the airbags of the record on screen. The two widths are kept here, for the session: the preferences keep only what
    // ---- they know, and the project file is not given anything new.
    private Double airbagMinTyped;
    private Double airbagMaxTyped;
    private Object[] airbagAsked = {};
    private Map<String, Object> airbagRecord;
    private Map<String, Object> airbags;

    public PlannerScreen(Store store) {
        super("section-planner-page");
        this.store = store;
        WhStyles.add(this);

        reserveRow = checkLine(reserve, "Reserve Space for Incoming Freight",
                "Ready pallets load first; the rest of the manifest is fitted behind them as a forecast.", "text-xs text-muted-foreground");
        unverifiedRow = checkLine(unverified, "Allow unverified stacks", "Stacks without known weights or load-bearing information. They are marked "
                + "UNVERIFIED and are not a validated arrangement.", "text-xs text-warning-fg");
        clearance = new UnitField(store, "Clearance above a stack", UnitField.Quantity.LENGTH).min(0.0)
                .onChange(v -> set(Docs.of("stack_clearance_cm", v == null ? Double.valueOf(0) : v)));
        length = new UnitField(store, "Length", UnitField.Quantity.LENGTH).required(true).onChange(v -> setIfThere("length_cm", v));
        width = new UnitField(store, "Width", UnitField.Quantity.LENGTH).required(true).onChange(v -> setIfThere("width_cm", v));
        deck = new UnitField(store, "Pallet height (deck)", UnitField.Quantity.LENGTH).min(0.0)
                .onChange(v -> set(Docs.of("deck_height_cm", v == null ? Double.valueOf(0) : v)));
        maxHeight = new UnitField(store, "Max loaded height", UnitField.Quantity.LENGTH).required(true).onChange(v -> setIfThere("max_height_cm", v));
        tare = new UnitField(store, "Pallet weight (tare)", UnitField.Quantity.WEIGHT).min(0.0).testId("tare").onChange(v -> set(Docs.of("tare_kg", v)));
        maxGross = new UnitField(store, "Max gross weight", UnitField.Quantity.WEIGHT).min(0.0).onChange(v -> set(Docs.of("max_gross_kg", v)));
        liftWeight = new UnitField(store, "Equipment lifts up to", UnitField.Quantity.WEIGHT).min(0.0).onChange(v -> set(Docs.of("equipment_max_kg", v)));
        liftHeight = new UnitField(store, "Equipment lift height", UnitField.Quantity.LENGTH).min(0.0)
                .onChange(v -> set(Docs.of("equipment_lift_height_cm", v)));

        airbagMin = new UnitField(store, "Airbag from gap", UnitField.Quantity.LENGTH).required(true).testId("airbag-min-gap")
                .onChange(v -> airbagRange(v, airbagMaxCm()));
        airbagMax = new UnitField(store, "up to", UnitField.Quantity.LENGTH).required(true).testId("airbag-max-gap")
                .onChange(v -> airbagRange(airbagMinCm(), v));

        getChildren().addAll(side(), Ui.grow(centre()));
        Watch.on(this, store, s -> new Object[] {s.wh(), Store.activeTruck(s), Docs.map(s.project(), "load"), Docs.map(s.project(), "pallet_settings"),
            s.whBusy(), s.whJob() != null, Store.lengthUnit(s), Store.weightUnit(s), s.boot()}, this::render);
    }

    // ------------------------------------------------------------------ small parts

    private static VBox modeCard(String title, String words, String testId, Runnable action) {
        VBox card = new VBox(Ui.text(title, "text-sm font-medium"), Ui.wrapped(words, "text-xs text-muted-foreground"));
        card.getStyleClass().add("wh-mode-card");
        Tid.set(card, testId);
        Press.on(card, action);
        card.getStyleClass().remove("wh-press");
        return card;
    }

    /** A check box with a line of words and a smaller note under it; a click on the words ticks the box. */
    private static HBox checkLine(Check box, String title, String note, String noteClasses) {
        VBox words = new VBox(Ui.wrapped(title, "text-sm"), Ui.wrapped(note, noteClasses));
        words.setMinWidth(0);
        words.addEventHandler(MouseEvent.MOUSE_CLICKED, e -> {
            if (!box.isDisabled()) {
                box.fire();
            }
        });
        HBox.setMargin(box, new Insets(2, 0, 0, 0));
        HBox row = new HBox(8, box, Ui.grow(words));
        row.setAlignment(Pos.TOP_LEFT);
        return row;
    }

    private void set(Map<String, Object> patch) {
        store.whAct(Docs.of("type", "settings", "patch", patch), true);
    }

    private void setIfThere(String key, Double v) {
        if (v != null && v != 0) {
            set(Docs.of(key, v));
        }
    }

    private void mode(String m, Boolean reserveNow) {
        Map<String, Object> load = Docs.map(store.get().project(), "load");
        store.whAct(PlannerModel.modeAction(m, reserveNow != null ? reserveNow : Vals.truthy(load, "reserve")), true);
    }

    /** The smallest gap that gets an airbag: what the user typed, else the usual width in the unit of the project. */
    private double airbagMinCm() {
        return airbagMinTyped != null ? airbagMinTyped : PlannerModel.airbagMinGap(Store.lengthUnit(store.get()));
    }

    /** The widest gap one airbag fills: what the user typed, else the usual width in the unit of the project. */
    private double airbagMaxCm() {
        return airbagMaxTyped != null ? airbagMaxTyped : PlannerModel.airbagMaxGap(Store.lengthUnit(store.get()));
    }

    /** The two widths between which a gap gets an airbag were changed: taken when they are a range, and the airbags worked out anew. */
    private void airbagRange(Double min, Double max) {
        boolean usable = PlannerModel.airbagRange(min, max);
        airbagMax.error(min != null && max != null && min > 0 && max > 0 && max < min ? "Smaller than the first width" : null);
        if (!usable || (min == airbagMinCm() && max == airbagMaxCm())) {
            return;
        }
        airbagMinTyped = min;
        airbagMaxTyped = max;
        render();
    }

    /**
     * Ask the backend for the airbags of the record on screen, once for a record and a pair of widths. The answer for a record
     * that is no longer the one on screen, or for widths that were changed meanwhile, is dropped.
     */
    private void askAirbags(Map<String, Object> record, boolean pending) {
        double min = airbagMinCm();
        double max = airbagMaxCm();
        if (airbagAsked.length == 3 && airbagAsked[0] == record && airbagAsked[1].equals(min) && airbagAsked[2].equals(max)) {
            return;
        }
        Object[] asked = {record, min, max};
        airbagAsked = asked;
        store.api().call("wh_airbags", Docs.of("project", Docs.of("load", Docs.of(pending ? "pending" : "plan", record)),
                "which", pending ? "pending" : "approved", "min_gap_cm", min, "max_gap_cm", max))
                .thenRun(answer -> {
                    if (airbagAsked == asked) {
                        airbagRecord = record;
                        airbags = Docs.map(answer, "airbags");
                        render();
                    }
                })
                .rescue(e -> {
                    if (airbagAsked == asked) {
                        airbagRecord = null;
                        airbags = null;
                        store.toasts().error("The airbags could not be worked out", Api.errorText(e));
                        render();
                    }
                    return null;
                });
    }

    private Map<String, Object> settings() {
        return Docs.map(store.get().project(), "pallet_settings");
    }

    // ------------------------------------------------------------------ the settings at the left

    private Side side() {
        reserve.onChange(on -> mode("by_packed", on));
        Block planning = new Block("Planning mode", byTruck, byPacked, reserveRow, counts);

        stackMode.setMaxWidth(Double.MAX_VALUE);
        stackMode.onChange(v -> set(Docs.of("stack_mode", v)));
        sameDestination.onChange(on -> set(Docs.of("stack_same_destination", on)));
        unverified.onChange(on -> set(Docs.of("allow_unverified_stacks", on)));
        Block stacking = new Block("Stacking", stackMode, stackWords, sameDestination, unverifiedRow, clearance);

        Ui.fixed(goal, 112, -1);
        goal.focusedProperty().addListener((o, was, focused) -> {
            if (!focused && goal.getScene() != null) {
                commitGoal();
            }
        });
        goal.addEventHandler(KeyEvent.KEY_PRESSED, e -> {
            if (e.getCode() == KeyCode.ENTER) {
                requestFocus();
            }
        });
        HBox goalRow = new HBox(8, goal, goalUnit);
        goalRow.setAlignment(Pos.CENTER_LEFT);
        Block volume = new Block("Volume goal for a truck", goalRow, Ui.wrapped("The plan is compared with this figure. It does not limit what is "
                + "loaded. Plan again after changing it.", "text-xs text-muted-foreground"));

        Block type = new Block("Pallet type", new CardGrid(8, 2, length, width, deck, maxHeight, tare, maxGross, liftWeight, liftHeight));

        Block bags = new Block("Airbags", new CardGrid(8, 2, airbagMin, airbagMax), Ui.wrapped("A gap in the plan between these two widths gets an "
                + "airbag. Wider gaps are listed for blocking or bracing.", "text-xs text-muted-foreground"));

        planButton.setMaxWidth(Double.MAX_VALUE);
        planButton.onClick(() -> store.startWhJob("load_plan"));
        Block plan = new Block(planButton, new JobProgress(store), new SafetyNote()).noBorder();
        setFocusTraversable(false);
        return new Side(truckBlock, planning, stacking, volume, bags, type, plan);
    }

    private void commitGoal() {
        Map<String, Object> settings = settings();
        Double m3 = PlannerModel.goalValue(goal.getText(), Store.lengthUnit(store.get()));
        if (PlannerModel.goalChanged(m3, Docs.num(settings, "volume_goal_m3"))) {
            set(Docs.of("volume_goal_m3", m3));
        }
    }

    private Node centre() {
        notices.setPadding(new Insets(12, 12, 0, 12));
        notices.getChildren().addAll(new WhError(store), review);
        showBar.getStyleClass().add("wh-bar");
        showBar.setAlignment(Pos.CENTER_LEFT);
        showBar.setAccessibleText("Plan shown");
        for (Button b : List.of(showPending, showApproved)) {
            b.getStyleClass().setAll("wh-choice");
            b.setMnemonicParsing(false);
            b.setMinWidth(Region.USE_PREF_SIZE);
        }
        Tid.set(showPending, "show-pending-plan");
        Tid.set(showApproved, "show-approved-plan");
        showPending.setOnAction(e -> show("pending"));
        showApproved.setOnAction(e -> show("approved"));
        showBar.getChildren().addAll(Ui.text("Showing", "text-sm text-muted-foreground"), showPending, showApproved);
        slot.setMinSize(0, 0);
        VBox.setVgrow(slot, Priority.ALWAYS);
        VBox centre = new VBox(notices, showBar, slot);
        centre.setMinSize(0, 0);
        return centre;
    }

    private void show(String which) {
        show = which;
        render();
    }

    // ------------------------------------------------------------------ bringing the screen in line with the state

    private void field(UnitField field, Double value, boolean busy) {
        if (busy && field.input().isFocused()) {
            return;
        }
        field.value(value);
    }

    private void render() {
        Watch.keepingFocus(this, this::draw);
    }

    private void draw() {
        AppState s = store.get();
        Map<String, Object> truck = Store.activeTruck(s);
        Map<String, Object> load = Docs.map(s.project(), "load");
        Map<String, Object> settings = Docs.map(s.project(), "pallet_settings");
        List<Map<String, Object>> modes = Docs.maps(s.boot(), "stack_modes");
        Map<String, Object> wh = s.wh();
        boolean busy = s.whBusy();
        boolean job = s.whJob() != null;
        String lengthUnit = Store.lengthUnit(s);
        String weightUnit = Store.weightUnit(s);

        // ---- the truck
        if (memo.changed("truck", truck, lengthUnit, weightUnit)) {
            if (truck != null) {
                truckBlock.content(new VBox(Tid.set(Ui.text(Vals.str(truck, "name"), "text-sm font-medium"), "planner-truck"),
                        Ui.wrapped(PlannerModel.truckLine(truck, lengthUnit, weightUnit), "text-sm text-muted-foreground")));
            } else {
                truckBlock.content(new Callout(Tone.WARNING, null, Txt.flow("text-sm", Txt.t("No truck yet. "),
                        Txt.link("Add one in the Truck section.", () -> store.setSection("truck")))).tid("planner-no-truck"));
            }
        }

        // ---- the mode
        String mode = Vals.str(load, "mode");
        pressed(byTruck, "by_truck".equals(mode));
        pressed(byPacked, "by_packed".equals(mode));
        WhStyles.vis(reserveRow, "by_packed".equals(mode));
        reserve.checked(Vals.truthy(load, "reserve"));
        Map<String, Object> totals = Docs.map(wh, "totals");
        WhStyles.vis(counts, totals != null);
        if (totals != null) {
            counts.setText(PlannerModel.counts(totals));
        }

        // ---- stacking
        if (memo.changed("modes", modes)) {
            List<NativeSelect.Option> options = new ArrayList<>();
            for (Map<String, Object> m : modes) {
                options.add(new NativeSelect.Option(Vals.str(m, "key"), Vals.str(m, "label")));
            }
            stackMode.options(options);
        }
        String stack = Vals.str(settings, "stack_mode");
        stackMode.value(stack);
        stackWords.setText(Vals.str(Docs.byKey(modes, "key", stack), "description"));
        boolean stacks = !"single".equals(stack);
        WhStyles.vis(sameDestination, stacks);
        WhStyles.vis(unverifiedRow, stacks);
        WhStyles.vis(clearance, stacks);
        sameDestination.checked(Vals.truthy(settings, "stack_same_destination"));
        unverified.checked(Vals.truthy(settings, "allow_unverified_stacks"));
        field(clearance, Docs.num(settings, "stack_clearance_cm"), busy);

        // ---- the volume goal: the text follows the stored goal and the unit, not the typing
        Double goalNow = Docs.num(settings, "volume_goal_m3");
        if (memo.changed("goal", goalNow, lengthUnit)) {
            goal.value(PlannerModel.goalText(goalNow, lengthUnit));
        }
        goalUnit.setText(Units.volumeUnit(lengthUnit) + " of freight (boxes only)");

        // ---- the pallet type
        field(length, Docs.num(settings, "length_cm"), busy);
        field(width, Docs.num(settings, "width_cm"), busy);
        field(deck, Docs.num(settings, "deck_height_cm"), busy);
        field(maxHeight, Docs.num(settings, "max_height_cm"), busy);
        field(tare, Docs.num(settings, "tare_kg"), busy);
        tare.hint(Docs.num(settings, "tare_kg") == null ? "Not entered: gross weights are unknown" : null);
        field(maxGross, Docs.num(settings, "max_gross_kg"), busy);
        field(liftWeight, Docs.num(settings, "equipment_max_kg"), busy);
        field(liftHeight, Docs.num(settings, "equipment_lift_height_cm"), busy);

        // ---- the airbag widths: the usual ones of the unit until the user types others
        airbagMin.value(airbagMinCm());
        airbagMax.value(airbagMaxCm());

        Map<String, Object> approved = Docs.map(load, "plan");
        Map<String, Object> pending = Docs.map(load, "pending");
        planButton.text(PlannerModel.planButton(approved != null || pending != null));
        planButton.disabled(truck == null || job || busy);

        // ---- the notices above the plan
        boolean needsReview = PlannerModel.needsReview(wh, load);
        WhStyles.vis(review, needsReview);
        if (needsReview && memo.changed("review", Docs.map(wh, "review"), job)) {
            VBox reasons = new VBox();
            for (String r : PlannerModel.reviewReasons(wh, 6)) {
                HBox li = new HBox(6, Ui.text("•", "text-sm"), Ui.grow(Ui.wrapped(r, "text-sm")));
                li.setAlignment(Pos.TOP_LEFT);
                li.setPadding(new Insets(0, 0, 0, 4));
                reasons.getChildren().add(li);
            }
            Btn replan = new Btn("Replan — loaded pallets stay where they are").size(Btn.Size.SM).disabled(job).tid("replan")
                    .onClick(() -> store.startWhJob("load_plan"));
            VBox.setMargin(replan, new Insets(8, 0, 0, 0));
            review.body(reasons, replan);
        }
        boolean anyNotice = needsReview || (s.whError() != null && !s.whError().isEmpty());
        WhStyles.vis(notices, anyNotice);

        // ---- which plan
        boolean both = pending != null && approved != null;
        WhStyles.vis(showBar, both);
        if (both) {
            showPending.setText(PlannerModel.showLabel("pending", load));
            showApproved.setText(PlannerModel.showLabel("approved", load));
            pressed(showPending, "pending".equals(show));
            pressed(showApproved, "approved".equals(show));
        }
        Map<String, Object> record = PlannerModel.record(load, show);
        if (record == null) {
            recordPanel = null;
            recordId = null;
            airbagAsked = new Object[] {};
            airbagRecord = null;
            airbags = null;
            if (memo.changed("slot", (Object) null)) {
                slot.getChildren().setAll(new Empty("No pallet loading plan yet")
                        .words("Choose a planning mode and press Plan the load. The trailer is planned from the pallets, by the same engine and under "
                                + "the same checks as a box-by-box plan.")
                        .words("Loose freight that is not on pallets is planned box by box in the Truck section."));
            }
            return;
        }
        String id = Vals.str(record, "id");
        if (recordPanel == null || !id.equals(recordId)) {
            recordId = id;
            recordPanel = recordPanel();
            memo.changed("slot", id);
            slot.getChildren().setAll(recordPanel);
        }
        askAirbags(record, record == pending);
        record(record, record == pending, busy, lengthUnit, weightUnit, Docs.maps(load, "versions"));
    }

    private static void pressed(Node node, boolean on) {
        Ui.pseudo(node, "pressed-on", on);
        Data.set(node, "pressed", String.valueOf(on));
    }

    // ------------------------------------------------------------------ one plan record

    private HBox recordPanel() {
        selected = null;
        trailer = new PalletTrailer(store);
        trailer.setMinHeight(320);
        trailer.onSelect(label -> {
            selected = label;
            render();
        });
        reason = new Input().placeholder("Reason for this version (optional)").label("Reason").tid("plan-reason");
        approve = new Btn("Approve this plan").tid("plan-approve").onClick(() ->
                store.whAct(Docs.of("type", "load_decide", "decision", "approve", "reason", reason.getText())));
        approve.setMaxWidth(Double.MAX_VALUE);
        reject = new Btn("Reject").variant(Btn.Variant.OUTLINE).tid("plan-reject").onClick(() ->
                store.whAct(Docs.of("type", "load_decide", "decision", "reject")));
        reject.setMinWidth(Region.USE_PREF_SIZE);
        headBlock = new Block();
        resultBlock = new Block("Result");
        leftOutBlock = new Block("Left out, and why");
        airbagBlock = new Block("Airbags").tid("plan-airbag-block");
        unitsBlock = new Block("Pallets in loading order");
        versionsBlock = new Block("Version history").noBorder();
        VBox column = new VBox(headBlock, resultBlock, airbagBlock, leftOutBlock, unitsBlock, versionsBlock);
        column.setFillWidth(true);
        ScrollPane aside = new ScrollPane(column);
        aside.getStyleClass().add("wh-aside");
        aside.setFitToWidth(true);
        aside.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        aside.setMinHeight(0);
        Ui.fixed(aside, 400, -1);
        Tid.set(aside, "plan-panel");
        HBox panel = new HBox(Ui.grow(trailer), aside);
        panel.setFillHeight(true);
        panel.setMinSize(0, 0);
        return panel;
    }

    private void record(Map<String, Object> record, boolean pending, boolean busy, String lengthUnit, String weightUnit,
            List<Map<String, Object>> versions) {
        Map<String, Object> m = Docs.map(record, "metrics");
        Map<String, Object> plan = Docs.map(record, "plan");
        boolean valid = Vals.truthy(plan, "valid");
        // the airbags that were worked out for this plan (a plan keeps its id while the project around it changes); for another plan, none until its own arrive
        Map<String, Object> bags = airbagRecord != null && Vals.str(airbagRecord, "id").equals(Vals.str(record, "id")) && PlannerModel.hasAirbags(airbags) ? airbags : null;
        trailer.record(record).airbags(bags == null ? null : Docs.maps(bags, "bags")).selected(selected);
        Data.set(Tid.find(recordPanel, "plan-panel"), "pending", String.valueOf(pending));

        // ---- what it is, and the decision
        approve.disabled(busy || !valid);
        reject.disabled(busy);
        if (memo.changed("head", record, pending)) {
            FlowRow pills = new FlowRow(8,
                    new Pill(pending ? Tone.WARNING : Tone.SUCCESS, PlannerModel.stateText(record, pending)).tid("plan-state"),
                    new Pill(valid ? Tone.SUCCESS : Tone.DANGER, valid ? "Passed the checks" : "FAILED the checks").tid("plan-valid"));
            List<Node> nodes = new ArrayList<>();
            nodes.add(pills);
            nodes.add(Tid.set(Ui.wrapped(Vals.str(record, "statement"), "text-sm"), "plan-statement"));
            nodes.add(Ui.wrapped(PlannerModel.modeLine(record), "text-xs text-muted-foreground"));
            if (pending) {
                VBox decide = new VBox(8);
                Map<String, Object> diff = Docs.map(record, "diff");
                if (!Vals.truthy(diff, "first")) {
                    VBox changes = new VBox(2);
                    for (Map<String, Object> c : Docs.maps(diff, "changes")) {
                        changes.getChildren().add(Txt.flow("text-xs", Txt.b(Vals.str(c, "label")), Txt.t(": " + Vals.str(c, "text"))));
                    }
                    YScroll list = new YScroll(changes, 160);
                    VBox.setMargin(list, new Insets(4, 0, 0, 0));
                    VBox box = new VBox(Ui.wrapped("Compared with the approved plan: " + Vals.str(diff, "summary"), "text-sm font-medium"), list);
                    if (Vals.num(m, "loaded_pallets") > 0) {
                        Label stay = Ui.wrapped(PlannerModel.loadedStay(m), "text-xs text-muted-foreground");
                        VBox.setMargin(stay, new Insets(4, 0, 0, 0));
                        box.getChildren().add(stay);
                    }
                    box.getStyleClass().addAll("wh-card", "wh-card-plain");
                    decide.getChildren().add(Tid.set(box, "plan-diff"));
                }
                HBox buttons = new HBox(8, Ui.grow(approve), reject);
                decide.getChildren().addAll(reason, buttons);
                nodes.add(decide);
            } else {
                nodes.add(new FlowRow(8, new Btn("Go to Loading Mode").size(Btn.Size.SM).tid("go-loading").onClick(() -> store.setSection("loading")),
                        new Btn("Print the steps", Lucide.PRINTER).variant(Btn.Variant.OUTLINE).size(Btn.Size.SM).iconSize(16).tid("print-steps")
                                .onClick(() -> store.printPallets("loading"))));
            }
            headBlock.content(nodes.toArray(new Node[0]));
        }

        // ---- the result
        if (memo.changed("result", record, lengthUnit, weightUnit, bags)) {
            CardGrid grid = new CardGrid(8, 2);
            List<PlannerModel.Figure> figures = new ArrayList<>(PlannerModel.figures(record, lengthUnit, weightUnit));
            if (bags != null) {
                // after the first row of tiles, so that it is seen without scrolling
                figures.add(Math.min(2, figures.size()), PlannerModel.airbagFigure(bags, lengthUnit));
            }
            for (PlannerModel.Figure f : figures) {
                Stat stat = WhStyles.wrapping(new Stat(f.label(), f.value()).note(f.note()).tone(f.tone()));
                if (f.tid() != null) {
                    stat.tid(f.tid());
                }
                grid.getChildren().add(stat);
            }
            VBox checks = new VBox(2);
            Tid.set(checks, "plan-checks");
            for (PlannerModel.CheckLine c : PlannerModel.checks(record)) {
                checks.getChildren().add(Ui.wrapped(c.text(), "text-xs " + switch (c.kind()) {
                    case "danger" -> "font-medium text-danger-fg";
                    case "warning" -> "text-warning-fg";
                    default -> "text-muted-foreground";
                }));
            }
            List<Node> nodes = new ArrayList<>(List.of(grid, checks));
            for (Map<String, Object> w : PlannerModel.warnings(Docs.maps(plan, "warnings"), 6)) {
                nodes.add(new Callout(PlannerModel.warningTone(w), null, Vals.str(w, "message")));
            }
            for (String n : Vals.texts(record, "notes")) {
                nodes.add(Ui.wrapped(n, "text-xs text-muted-foreground"));
            }
            resultBlock.content(nodes.toArray(new Node[0]));
        }

        // ---- the airbags: gaps one bag does not fill, the bags one by one, and what the list is and is not
        WhStyles.vis(airbagBlock, bags != null);
        if (bags != null && memo.changed("airbags", bags, lengthUnit)) {
            List<Node> nodes = new ArrayList<>();
            String tooWide = PlannerModel.airbagTooWide(bags, lengthUnit);
            if (tooWide != null) {
                nodes.add(Tid.set(Ui.wrapped(tooWide, "text-sm text-warning-fg"), "plan-airbags-too-wide"));
            }
            VBox list = new VBox();
            list.getStyleClass().add("wh-rows");
            Tid.set(list, "plan-airbag-list");
            for (Map<String, Object> bag : Docs.maps(bags, "bags")) {
                Label id = Ui.text(Vals.str(bag, "id"), "tnum text-sm text-muted-foreground");
                Ui.fixed(id, 32, -1);
                VBox words = new VBox(Ui.wrapped(PlannerModel.airbagWhere(bag), "text-sm font-medium"),
                        Ui.wrapped(PlannerModel.airbagLine(bag, lengthUnit), "text-xs text-muted-foreground"));
                words.setMinWidth(0);
                HBox row = new HBox(8, id, Ui.grow(words));
                row.setAlignment(Pos.TOP_LEFT);
                row.setPadding(new Insets(6, 10, 6, 10));
                row.getStyleClass().add("wh-rows-item");
                Tid.set(row, "plan-airbag");
                Data.set(row, "airbag", Vals.str(bag, "id"));
                list.getChildren().add(row);
            }
            if (!list.getChildren().isEmpty()) {
                Ui.pseudo(list.getChildren().get(list.getChildren().size() - 1), "last", true);
                nodes.add(list);
            }
            nodes.add(Tid.set(Ui.wrapped(PlannerModel.AIRBAG_NOTE, "text-xs text-muted-foreground"), "plan-airbag-note"));
            airbagBlock.content(nodes.toArray(new Node[0]));
        }

        // ---- what was left out
        boolean leftOut = PlannerModel.hasLeftOut(record);
        WhStyles.vis(leftOutBlock, leftOut);
        if (leftOut && memo.changed("left-out", record)) {
            List<Node> nodes = new ArrayList<>();
            if (Vals.num(record, "waiting_in_packing") > 0) {
                nodes.add(Ui.wrapped(PlannerModel.waitingText(record), "text-sm"));
            }
            VBox list = new VBox(4);
            Tid.set(list, "plan-excluded");
            for (Map<String, Object> e : Docs.maps(record, "excluded")) {
                list.getChildren().add(Txt.flow("text-sm", Txt.b(Vals.str(e, "label")), Txt.t(": " + Vals.str(e, "reason"))));
            }
            for (Map<String, Object> e : Docs.maps(record, "unverified")) {
                list.getChildren().add(Txt.flow("text-sm", Txt.b(Vals.str(e, "label")), Txt.t(" was not stacked on: " + Vals.str(e, "reason"))));
            }
            nodes.add(list);
            leftOutBlock.content(nodes.toArray(new Node[0]));
        }

        // ---- the pallets in loading order
        if (memo.changed("units", record, selected, lengthUnit, weightUnit)) {
            VBox list = new VBox();
            list.getStyleClass().add("wh-rows");
            Tid.set(list, "plan-units");
            for (Map<String, Object> u : PlannerModel.ordered(record)) {
                list.getChildren().add(unitRow(u, lengthUnit, weightUnit));
            }
            if (!list.getChildren().isEmpty()) {
                Ui.pseudo(list.getChildren().get(list.getChildren().size() - 1), "last", true);
            }
            unitsBlock.content(list);
        }

        // ---- the versions
        WhStyles.vis(versionsBlock, !versions.isEmpty());
        if (!versions.isEmpty() && memo.changed("versions", versions)) {
            VBox list = new VBox(4);
            Tid.set(list, "plan-versions");
            for (int i = versions.size() - 1; i >= 0; i--) {
                Map<String, Object> v = versions.get(i);
                VBox li = new VBox(Ui.wrapped(PlannerModel.versionTitle(v), "text-sm font-medium"),
                        Ui.wrapped(PlannerModel.versionLine(v), "text-xs text-muted-foreground"));
                li.getStyleClass().add("wh-version");
                list.getChildren().add(Tid.set(li, "plan-version"));
            }
            versionsBlock.content(list);
        }
    }

    private Node unitRow(Map<String, Object> u, String lengthUnit, String weightUnit) {
        String label = Vals.str(u, "label");
        Label step = Ui.text(PlannerModel.stepText(u), "tnum text-sm text-muted-foreground");
        step.setAlignment(Pos.TOP_RIGHT);
        Ui.fixed(step, 24, -1);
        FlowRow first = new FlowRow(6, Ui.text(label, "text-sm font-bold"), Ui.text(PlannerModel.unitKindText(u), "text-xs text-muted-foreground"));
        if (Vals.truthy(u, "built")) {
            first.getChildren().add(new Pill(Tone.INFO, "Banded stack, loaded as one").icon(false));
        }
        Object stack = u.get("stack");
        if ("unverified".equals(stack)) {
            first.getChildren().add(new Pill(Tone.DANGER, "UNVERIFIED stack").icon(false));
        }
        if ("forecast".equals(stack)) {
            first.getChildren().add(new Pill(Tone.WARNING, "Forecast stack").icon(false));
        }
        if ("verified".equals(stack) && "upper".equals(u.get("tier"))) {
            first.getChildren().add(new Pill(Tone.SUCCESS, "Verified stack").icon(false));
        }
        VBox words = new VBox(first, Ui.wrapped(PlannerModel.unitLine(u, lengthUnit, weightUnit), "text-xs text-muted-foreground"));
        for (String w : PlannerModel.unitWarnings(u)) {
            words.getChildren().add(Ui.wrapped(w, "text-xs text-warning-fg"));
        }
        words.setMinWidth(0);
        HBox row = new HBox(8, step, Ui.grow(words));
        row.setAlignment(Pos.TOP_LEFT);
        row.setPadding(new Insets(6, 10, 6, 10));
        row.getStyleClass().add("wh-rows-item");
        Tid.set(row, "plan-unit");
        Data.set(row, "label", label);
        Data.set(row, "kind", Vals.str(u, "kind"));
        Data.set(row, "placed", String.valueOf(Vals.truthy(u, "placed")));
        Press.on(row, () -> {
            selected = label;
            render();
        });
        if (label.equals(selected)) {
            row.getStyleClass().add("wh-row-selected");
        }
        return row;
    }
}
