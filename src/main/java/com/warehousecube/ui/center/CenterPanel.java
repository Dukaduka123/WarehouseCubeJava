package com.warehousecube.ui.center;

import com.warehousecube.ui.kit.Btn;
import com.warehousecube.ui.kit.Callout;
import com.warehousecube.ui.kit.Icons;
import com.warehousecube.ui.kit.Input;
import com.warehousecube.ui.kit.Lucide;
import com.warehousecube.ui.kit.NativeSelect;
import com.warehousecube.ui.kit.Pill;
import com.warehousecube.ui.kit.RangeSlider;
import com.warehousecube.ui.kit.Spinner;
import com.warehousecube.ui.kit.Tid;
import com.warehousecube.ui.kit.Tip;
import com.warehousecube.ui.kit.Tone;
import com.warehousecube.ui.kit.Ui;
import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.lib.Format;
import com.warehousecube.ui.lib.History;
import com.warehousecube.ui.lib.Instructions;
import com.warehousecube.ui.lib.Js;
import com.warehousecube.ui.lib.Project;
import com.warehousecube.ui.lib.Units;
import com.warehousecube.ui.state.AppState;
import com.warehousecube.ui.state.Store;
import com.warehousecube.ui.viewer.EmptyCanvas;
import com.warehousecube.ui.viewer.TrailerViewer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.geometry.Side;
import javafx.scene.AccessibleRole;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ContentDisplay;
import javafx.scene.control.Label;
import javafx.scene.control.OverrunStyle;
import javafx.scene.control.ScrollPane;
import javafx.scene.effect.ColorAdjust;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.text.TextFlow;

/**
 * The middle of the window: truck tabs, the 3D view, and under it the loading sequence,
 * the loading instructions or the manual adjustment tools.
 */
public final class CenterPanel extends VBox {
    /** The speeds the loading sequence can be played at. */
    static final double[] SPEEDS = {0.5, 1, 2, 4, 10};

    /** A distance one press of a move button moves a unit by. */
    record MoveStep(double cm, String label) {
    }

    static final List<MoveStep> IMPERIAL_STEPS = List.of(new MoveStep(2.54, "1 in"), new MoveStep(5.08, "2 in"), new MoveStep(15.24, "6 in"),
            new MoveStep(30.48, "12 in"));
    static final List<MoveStep> METRIC_STEPS = List.of(new MoveStep(1, "1 cm"), new MoveStep(5, "5 cm"), new MoveStep(10, "10 cm"), new MoveStep(25, "25 cm"));

    static List<MoveStep> moveSteps(String lengthUnit) {
        return "in".equals(lengthUnit) || "ft".equals(lengthUnit) ? IMPERIAL_STEPS : METRIC_STEPS;
    }

    /** The words beside the loading sequence slider. */
    static String sequenceText(int at, int n) {
        return at >= n ? "All " + Format.count(n) + " units loaded" : "Loaded " + Format.count(at) + " of " + Format.count(n);
    }

    /** The step the loading instructions show. */
    static int instructionStep(Integer upTo, int n) {
        return Math.max(1, Math.min(n, upTo == null ? 1 : upTo));
    }

    /** One way a unit may stand, as the orientation list names it. */
    static String orientationText(Map<String, Object> o, String lengthUnit) {
        List<String> sizes = new ArrayList<>();
        for (String key : new String[] {"l", "w", "h"}) {
            sizes.add(Js.str(Double.parseDouble(String.format(Locale.ROOT, "%.1f", Units.fromCm(Docs.num(o, key, 0), lengthUnit)))));
        }
        String turn = Docs.str(o, "turn", "");
        return String.join(" × ", sizes) + " " + lengthUnit + " · " + Format.TURN_LABEL.getOrDefault(turn, turn);
    }

    /** The words of the tooltip of "Re-optimize the rest". */
    static String reoptimizeTip(int locked) {
        return locked == 0 ? "Lock the units that must stay where they are first"
                : "Keeps the " + Format.count(locked) + " locked " + (locked == 1 ? "unit" : "units") + " in place and plans everything else again";
    }

    /** The status pill of manual adjustment for a plan that broke rules. */
    static String invalidText(int violations) {
        return "INVALID · " + Format.count(violations) + " " + (violations == 1 ? "violation" : "violations");
    }

    private final Store store;
    private final Playback playback;
    /** Set while the controls are brought up to date, so that this is not taken for the user's doing. */
    private boolean rendering;

    private final HBox tabs = new HBox();
    private final ScrollPane tabsScroll = new ScrollPane(tabs);
    private String tabsKey = "";
    private final HBox outdatedBanner = new HBox();
    private final Btn reoptimize = new Btn("Optimize again", Lucide.SPARKLES).size(Btn.Size.SM).tid("reoptimize-button");
    private final HBox invalidBanner = new HBox();

    private final Stage stage = new Stage();
    private final TrailerViewer viewer;
    private final StackPane noTruck = new StackPane();
    private final Label stamp = Ui.text("OUTDATED PLAN", "center-stamp");
    private final Hint hint = new Hint();
    private final ColorAdjust faded = new ColorAdjust(0, -0.5, 0, 0);

    private final VBox bottomContent = new VBox();
    private final ScrollPane bottom = new ScrollPane(bottomContent);
    private final List<Button> modeButtons = new ArrayList<>();
    private final Pill viewingOnly = new Pill(Tone.NEUTRAL, "Viewing instructions only · nothing is recorded as loaded").icon(false).tid("viewing-only");
    private final Label loadedText = Ui.text("", "tnum text-xs text-muted-foreground");
    private final SequenceBar sequence = new SequenceBar();
    private final InstructionsBar instructions = new InstructionsBar();
    private final AdjustBar adjust = new AdjustBar();

    public CenterPanel(Store store) {
        this.store = store;
        this.playback = new Playback(store);
        getStyleClass().add("center-panel");
        getStylesheets().add(TrailerViewer.STYLESHEET);
        Tid.set(this, "center-panel");
        setMinWidth(0);
        HBox.setHgrow(this, Priority.ALWAYS);

        tabs.getStyleClass().add("center-tabs");
        tabs.setAccessibleRole(AccessibleRole.TAB_PANE);
        tabs.setAccessibleText("Trucks");
        Tid.set(tabs, "plan-tabs");
        tabsScroll.setFitToHeight(true);
        tabsScroll.setFitToWidth(true);
        tabsScroll.setVbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        tabsScroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        tabsScroll.setMinHeight(41);
        tabsScroll.setPrefHeight(41);
        tabsScroll.setMaxHeight(41);

        outdatedBanner.getStyleClass().addAll("center-banner", "outdated");
        outdatedBanner.setAccessibleRole(AccessibleRole.TEXT);
        Tid.set(outdatedBanner, "outdated-banner");
        TextFlow outdatedWords = Ui.flow(Ui.run("Freight or truck changed — re-optimize.", "font-medium"),
                Ui.run(" The plan below was made for the earlier data and is outdated."));
        outdatedWords.setMinWidth(0);
        HBox.setHgrow(outdatedWords, Priority.ALWAYS);
        reoptimize.onClick(() -> store.optimize());
        outdatedBanner.getChildren().addAll(Icons.of(Lucide.TRIANGLE_ALERT, 16, "text-warning-fg"), outdatedWords, reoptimize);

        invalidBanner.getStyleClass().addAll("center-banner", "invalid");
        invalidBanner.setAccessibleRole(AccessibleRole.TEXT);
        Tid.set(invalidBanner, "invalid-banner");
        TextFlow invalidWords = Ui.flow(Ui.run("INVALID plan.", "font-medium"),
                Ui.run(" It did not pass the checks and must not be used for loading. See the reasons under Results."));
        invalidWords.setMinWidth(0);
        HBox.setHgrow(invalidWords, Priority.ALWAYS);
        invalidBanner.getChildren().addAll(Icons.of(Lucide.TRIANGLE_ALERT, 16), invalidWords);

        viewer = new TrailerViewer(store).onSelect(this::select);
        noTruck.getStyleClass().add("center-no-truck");
        Tid.set(noTruck, "no-truck");
        noTruck.getChildren().add(new EmptyCanvas());
        Tid.set(stamp, "outdated-stamp");
        stamp.setMouseTransparent(true);
        stage.getChildren().addAll(viewer, noTruck, stamp, hint);
        stage.setMinHeight(0);
        VBox.setVgrow(stage, Priority.ALWAYS);

        bottom.getStyleClass().add("center-bottom");
        bottom.setFitToWidth(true);
        bottom.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        bottom.setMinHeight(Region.USE_PREF_SIZE);
        Tid.set(bottom, "bottom-bar");
        bottomContent.getStyleClass().add("center-bottom-content");
        HBox modes = new HBox();
        modes.getStyleClass().add("center-modes");
        modes.setAccessibleText("What the lower panel shows");
        String[][] items = {{"view", "View", "mode-view"}, {"instructions", "Loading instructions", "instructions-toggle"},
            {"adjust", "Adjust manually", "adjust-toggle"}};
        Lucide[] icons = {Lucide.EYE, Lucide.LIST_ORDERED, Lucide.WRENCH};
        for (int i = 0; i < items.length; i++) {
            String[] item = items[i];
            Button b = new Button(item[1], Icons.of(icons[i], 14));
            b.getStyleClass().setAll("center-mode");
            b.setMnemonicParsing(false);
            b.setUserData(item[0]);
            b.setOnAction(e -> store.setMode(item[0]));
            Tid.set(b, item[2]);
            modeButtons.add(b);
            modes.getChildren().add(b);
        }
        HBox head = new HBox(8, modes, Ui.spacer(), viewingOnly, loadedText);
        head.setAlignment(Pos.CENTER_LEFT);
        VBox.setMargin(head, new Insets(0, 0, 8, 0));
        bottomContent.getChildren().addAll(head, sequence, instructions, adjust);

        getChildren().addAll(tabsScroll, outdatedBanner, invalidBanner, stage, bottom);
        heightProperty().addListener((o, a, b) -> bottom.setMaxHeight(Math.floor(b.doubleValue() * 0.46)));

        Ui.watch(this, store.select(s -> s), this::render);
        sceneProperty().addListener((o, was, now) -> {
            if (now != null) {
                playback.start();
            } else {
                playback.stop();
            }
        });
    }

    /** The 3D view of this panel. */
    public TrailerViewer viewer() {
        return viewer;
    }

    private void select(Long step) {
        Map<String, Object> plan = Store.activePlan(store.get());
        Map<String, Object> found = null;
        if (step != null && plan != null) {
            for (Map<String, Object> p : Docs.maps(plan, "placements")) {
                if (Docs.num(p, "step", Double.NaN) == step) {
                    found = p;
                    break;
                }
            }
        }
        store.select(found == null ? null : Project.unitKey(found));
    }

    private static void show(Node node, boolean on) {
        node.setVisible(on);
        node.setManaged(on);
    }

    private static boolean sized(Map<String, Object> truck) {
        return truck != null && Docs.num(truck, "length_cm", 0) > 0 && Docs.num(truck, "width_cm", 0) > 0 && Docs.num(truck, "height_cm", 0) > 0;
    }

    private void render(AppState s) {
        rendering = true;
        try {
            renderAll(s);
        } finally {
            rendering = false;
        }
    }

    private void renderAll(AppState s) {
        playback.sync();
        Map<String, Object> plan = Store.activePlan(s);
        Map<String, Object> truck = Store.activeTruck(s);
        String mode = s.mode();
        boolean running = s.job() != null;
        String blocker = Store.optimizeBlocker(s);
        List<Map<String, Object>> placements = plan == null ? List.of() : Docs.maps(plan, "placements");
        int n = placements.size();
        Map<String, Object> shownTruck = plan != null ? Docs.map(plan, "truck") : truck;
        boolean outdated = plan != null && s.outdated();

        renderTabs(s, plan);
        show(outdatedBanner, outdated);
        reoptimize.disabled(blocker != null || running);
        show(invalidBanner, plan != null && !Docs.bool(plan, "valid"));

        boolean drawn = sized(shownTruck);
        show(viewer, drawn);
        show(noTruck, !drawn);
        if (drawn) {
            Integer current = "instructions".equals(mode) && plan != null && n > 0 ? Integer.valueOf(instructionStep(s.upTo(), n)) : null;
            viewer.truck(shownTruck)
                    .lines(plan == null ? List.of() : Docs.maps(plan, "lines"))
                    .placements(placements)
                    .upTo(s.upTo() == null ? n : s.upTo())
                    .current(current)
                    .selected(Store.selectedStep(plan, s.selected()))
                    .loadLength(plan != null && !s.outdated() ? Docs.num(Docs.map(plan, "summary"), "load_length_cm") : null)
                    .inspector("view".equals(mode))
                    .legend("view".equals(mode));
        }
        viewer.setOpacity(outdated ? 0.6 : 1);
        viewer.setEffect(outdated ? faded : null);
        show(stamp, outdated);
        boolean hinted = !drawn || plan == null;
        show(hint, hinted);
        if (hinted) {
            hint.render(s, drawn, blocker, running);
        }
        stage.requestLayout();

        show(bottom, plan != null);
        if (plan == null) {
            return;
        }
        for (Button b : modeButtons) {
            Ui.pseudo(b, "selected", mode.equals(b.getUserData()));
            b.setDisable(running);
        }
        show(viewingOnly, "instructions".equals(mode));
        show(loadedText, !"instructions".equals(mode));
        loadedText.setText(Docs.str(Docs.map(plan, "truck"), "name", "") + " · " + Format.count(n) + " units loaded");
        show(sequence, "view".equals(mode));
        show(instructions, "instructions".equals(mode));
        show(adjust, "adjust".equals(mode));
        if ("view".equals(mode)) {
            sequence.render(s, n);
        } else if ("instructions".equals(mode)) {
            instructions.render(s, plan, placements);
        } else if ("adjust".equals(mode)) {
            adjust.render(s, plan, placements, running);
        }
    }

    // ------------------------------------------------------------------ truck tabs

    private void renderTabs(AppState s, Map<String, Object> active) {
        List<Map<String, Object>> plans = Docs.maps(s.project(), "plans");
        show(tabsScroll, plans.size() >= 2);
        if (plans.size() < 2) {
            tabsKey = "";
            return;
        }
        StringBuilder key = new StringBuilder();
        for (Map<String, Object> p : plans) {
            key.append(Docs.str(p, "id")).append('|').append(number(p.get("load_number"))).append('|').append(Docs.str(Docs.map(p, "truck"), "name", ""))
                    .append('|').append(Docs.num(Docs.map(p, "summary"), "cube_utilization")).append('|').append(Docs.bool(p, "valid")).append('\n');
        }
        if (!key.toString().equals(tabsKey)) {
            tabsKey = key.toString();
            List<Node> made = new ArrayList<>();
            for (Map<String, Object> p : plans) {
                String id = Docs.str(p, "id");
                HBox content = new HBox(6, Ui.text("Truck " + number(p.get("load_number"))),
                        Ui.text(Format.percent(Docs.num(Docs.map(p, "summary"), "cube_utilization")), "tab-share"));
                content.setAlignment(Pos.CENTER);
                if (!Docs.bool(p, "valid")) {
                    Node warn = Icons.of(Lucide.TRIANGLE_ALERT, 14);
                    warn.setAccessibleText("Invalid plan");
                    content.getChildren().add(warn);
                }
                Button b = new Button();
                b.setGraphic(content);
                b.setContentDisplay(ContentDisplay.GRAPHIC_ONLY);
                b.getStyleClass().setAll("center-tab");
                b.setAccessibleRole(AccessibleRole.TAB_ITEM);
                b.setAccessibleText("Truck " + number(p.get("load_number")));
                b.setMinWidth(Region.USE_PREF_SIZE);
                b.setUserData(id);
                b.setOnAction(e -> store.selectPlan(id));
                Tid.set(b, "plan-tab-" + number(p.get("load_number")));
                Tip.install(b, Docs.str(Docs.map(p, "truck"), "name", ""));
                made.add(b);
            }
            tabs.getChildren().setAll(made);
        }
        String activeId = active == null ? null : Docs.str(active, "id");
        for (Node b : tabs.getChildren()) {
            Ui.pseudo(b, "selected", Objects.equals(b.getUserData(), activeId));
        }
    }

    private static String number(Object v) {
        return v instanceof Number n ? Js.str(n.doubleValue()) : String.valueOf(v);
    }

    // ------------------------------------------------------------------ the 3D view and what stands over it

    private final class Stage extends Pane {
        @Override
        protected void layoutChildren() {
            double w = getWidth();
            double h = getHeight();
            viewer.resizeRelocate(0, 0, w, h);
            noTruck.resizeRelocate(0, 0, w, h);
            if (stamp.isVisible()) {
                double sw = stamp.prefWidth(-1);
                double sh = stamp.prefHeight(-1);
                stamp.resizeRelocate(Math.round((w - sw) / 2), 56, sw, sh);
            }
            if (hint.isVisible()) {
                double hw = Math.min(w, hint.prefWidth(-1));
                double hh = hint.prefHeight(hw);
                hint.resizeRelocate(Math.round((w - hw) / 2), h - 24 - hh, hw, hh);
            }
        }
    }

    /** The three steps to a first plan, shown over the view while there is no plan. */
    private final class Hint extends VBox {
        private final Label title = Ui.text("", "text-sm font-medium");
        private final HBox steps = new HBox(16);
        private final Btn go = new Btn("Optimize Load", Lucide.SPARKLES).size(Btn.Size.SM);
        private String key = "";

        Hint() {
            getStyleClass().add("center-hint");
            Tid.set(this, "empty-hint");
            steps.setAlignment(Pos.CENTER_LEFT);
            VBox.setMargin(steps, new Insets(8, 0, 0, 0));
            VBox.setMargin(go, new Insets(10, 0, 0, 0));
            go.onClick(() -> store.optimize());
            getChildren().addAll(title, steps, go);
        }

        void render(AppState s, boolean hasTruck, String blocker, boolean running) {
            boolean hasLines = !Docs.list(s.project(), "lines").isEmpty();
            title.setText(hasTruck ? "This is your empty truck, drawn to scale." : "Plan a load in three steps");
            String now = hasTruck + "|" + hasLines;
            if (!now.equals(key)) {
                key = now;
                String[] texts = {"Add a truck", "Import your Excel freight list", "Click Optimize Load"};
                boolean[] done = {hasTruck, hasLines, false};
                List<Node> made = new ArrayList<>();
                for (int i = 0; i < texts.length; i++) {
                    Label number = Ui.text(String.valueOf(i + 1), "center-hint-number");
                    Ui.fixed(number, 20, 20);
                    Label words = Ui.text(texts[i], "text-sm t");
                    HBox step = new HBox(6, number, words);
                    step.setAlignment(Pos.CENTER_LEFT);
                    step.getStyleClass().add("center-hint-step");
                    if (done[i]) {
                        number.getStyleClass().add("done");
                        step.getStyleClass().add("done");
                        javafx.scene.shape.Line strike = new javafx.scene.shape.Line();
                        strike.setManaged(false);
                        strike.setStrokeWidth(1);
                        strike.strokeProperty().bind(words.textFillProperty());
                        strike.startXProperty().bind(words.layoutXProperty());
                        strike.endXProperty().bind(words.layoutXProperty().add(words.widthProperty()));
                        strike.startYProperty().bind(words.layoutYProperty().add(words.heightProperty().multiply(0.56)));
                        strike.endYProperty().bind(strike.startYProperty());
                        step.getChildren().add(strike);
                    }
                    made.add(step);
                }
                steps.getChildren().setAll(made);
            }
            show(go, hasTruck && hasLines && blocker == null && !running);
        }
    }

    // ------------------------------------------------------------------ the loading sequence

    /** First, previous, play or pause, next, last, and the speed. */
    private final class Transport extends HBox {
        private final Btn first;
        private final Btn prev;
        private final Btn play;
        private final Btn next;
        private final Btn last;
        private final NativeSelect speed = new NativeSelect();
        private int n;
        private int at;

        Transport(boolean compact) {
            super(4);
            setAlignment(Pos.CENTER_LEFT);
            Btn.Size size = compact ? Btn.Size.ICON_SM : Btn.Size.ICON;
            first = new Btn(Lucide.CHEVRON_FIRST).variant(Btn.Variant.OUTLINE).size(size).label("First step").tip("First step (Home)").tid("instructions-first")
                    .onClick(() -> go(1));
            prev = new Btn(Lucide.CHEVRON_LEFT).variant(Btn.Variant.OUTLINE).size(size).label("Previous step").tip("Previous step (←)").tid("instructions-prev")
                    .onClick(() -> go(at - 1));
            play = new Btn(Lucide.PLAY).size(size).tid("instructions-play").onClick(() -> store.setPlaying(!store.get().playing()));
            next = new Btn(Lucide.CHEVRON_RIGHT).variant(Btn.Variant.OUTLINE).size(size).label("Next step").tip("Next step (→)").tid("instructions-next")
                    .onClick(() -> go(at + 1));
            last = new Btn(Lucide.CHEVRON_LAST).variant(Btn.Variant.OUTLINE).size(size).label("Last step").tip("Last step (End)").tid("instructions-last")
                    .onClick(() -> go(n));
            for (double v : SPEEDS) {
                speed.option(Js.str(v), Js.str(v) + "×");
            }
            speed.label("Playback speed").tid("instructions-speed").cls("speed-select").onChange(v -> store.setSpeed(Double.parseDouble(v)));
            speed.setMinWidth(72);
            speed.setPrefWidth(72);
            speed.setMaxWidth(72);
            HBox.setMargin(speed, new Insets(0, 0, 0, 4));
            getChildren().addAll(first, prev, play, next, last, speed);
        }

        private void go(int step) {
            store.setPlaying(false);
            store.setUpTo(step);
        }

        void render(AppState s, int count) {
            n = count;
            at = s.upTo() == null ? n : s.upTo();
            first.disabled(at <= 1);
            prev.disabled(at <= 1);
            next.disabled(at >= n);
            last.disabled(at >= n);
            boolean playing = s.playing();
            if (play.variant() != (playing ? Btn.Variant.SECONDARY : Btn.Variant.DEFAULT) || Tip.textOf(play) == null) {
                play.variant(playing ? Btn.Variant.SECONDARY : Btn.Variant.DEFAULT).icon(playing ? Lucide.PAUSE : Lucide.PLAY)
                        .label(playing ? "Pause" : "Play the loading sequence").tip(playing ? "Pause (Space)" : "Play (Space)");
            }
            speed.value(Js.str(s.speed()));
        }
    }

    private final class SequenceBar extends HBox {
        private final Transport transport = new Transport(true);
        private final RangeSlider slider = new RangeSlider(1, 1, 1);
        private final Label text = Ui.text("", "tnum text-xs text-muted-foreground");
        private int n;

        SequenceBar() {
            super(12);
            setAlignment(Pos.CENTER_LEFT);
            Tid.set(this, "sequence-bar");
            slider.step(1).label("Loading sequence").tid("sequence-slider").onChange(v -> {
                if (rendering) {
                    return;
                }
                int step = (int) Math.round(v);
                store.setPlaying(false);
                store.setUpTo(step >= n ? null : Integer.valueOf(step));
            });
            HBox.setHgrow(slider, Priority.ALWAYS);
            slider.setMaxWidth(Double.MAX_VALUE);
            text.setMinWidth(144);
            text.setPrefWidth(144);
            text.setMaxWidth(144);
            text.setAlignment(Pos.CENTER_RIGHT);
            Tid.set(text, "sequence-text");
            getChildren().addAll(transport, slider, text);
        }

        void render(AppState s, int count) {
            n = count;
            int at = s.upTo() == null ? n : s.upTo();
            transport.render(s, n);
            slider.range(Math.min(1, n), Math.max(1, n));
            slider.value(at);
            text.setText(sequenceText(at, n));
        }
    }

    // ------------------------------------------------------------------ the loading instructions

    private static VBox fact(String label, Label value) {
        value.getStyleClass().addAll("tnum", "text-sm");
        value.setTextOverrun(OverrunStyle.ELLIPSIS);
        value.setMinWidth(0);
        VBox box = new VBox(Ui.text(label, "center-coord-label"), value);
        box.setMinWidth(0);
        return box;
    }

    private final class InstructionsBar extends VBox {
        private final Label nothing = Ui.wrapped("This plan has no loaded units, so there is nothing to step through.", "text-sm text-muted-foreground");
        private final VBox panel = new VBox();
        private final Label stepText = Ui.text("", "text-base font-medium");
        private final Transport transport = new Transport(false);
        private final RangeSlider slider = new RangeSlider(1, 1, 1);
        private final Label product = Ui.text("", "text-sm font-medium");
        private final Label unit = Ui.text("", "tnum text-xs text-muted-foreground");
        private final Label text = Ui.wrapped("", "text-sm");
        private final VBox notes = new VBox(2);
        private final Label sku = new Label();
        private final Label weight = new Label();
        private final Label dims = new Label();
        private final Label turn = new Label();
        private String notesKey = "";

        InstructionsBar() {
            Tid.set(panel, "instructions-panel");
            Tid.set(stepText, "instructions-step");
            Btn print = new Btn("Print", Lucide.PRINTER).variant(Btn.Variant.OUTLINE).size(Btn.Size.SM).height(32).tid("print-button")
                    .onClick(() -> store.printInstructions(false));
            HBox top = new HBox(8, stepText, Ui.spacer(), transport, print);
            top.setAlignment(Pos.CENTER_LEFT);
            slider.step(1).label("Loading step").tid("instructions-slider").onChange(v -> {
                if (rendering) {
                    return;
                }
                store.setPlaying(false);
                store.setUpTo((int) Math.round(v));
            });
            VBox.setMargin(slider, new Insets(8, 0, 0, 0));

            Region swatch = new Region();
            swatch.getStyleClass().add("center-swatch");
            Ui.fixed(swatch, 14, 14);
            product.setTextOverrun(OverrunStyle.ELLIPSIS);
            product.setMinWidth(0);
            unit.setMinWidth(Region.USE_PREF_SIZE);
            Tid.set(product, "instructions-product");
            HBox name = new HBox(8, swatch, product, unit);
            name.setAlignment(Pos.CENTER_LEFT);
            Tid.set(text, "instructions-text");
            VBox.setMargin(text, new Insets(4, 0, 0, 0));
            Tid.set(notes, "instructions-notes");
            VBox.setMargin(notes, new Insets(6, 0, 0, 0));
            VBox left = new VBox(name, text, notes);
            left.setMinWidth(0);

            Tid.set(sku, "instructions-sku");
            Tid.set(dims, "instructions-dims");
            GridPane facts = new GridPane();
            facts.setHgap(12);
            facts.setVgap(6);
            ColumnConstraints half = new ColumnConstraints();
            half.setPercentWidth(50);
            facts.getColumnConstraints().addAll(half, half);
            facts.add(fact("SKU", sku), 0, 0);
            facts.add(fact("Weight", weight), 1, 0);
            facts.add(fact("Size as placed (L × W × H)", dims), 0, 1);
            facts.add(fact("Orientation", turn), 1, 1);

            GridPane grid = new GridPane();
            grid.setHgap(16);
            ColumnConstraints wide = new ColumnConstraints();
            wide.setPercentWidth(100 * 1.3 / 2.3);
            ColumnConstraints narrow = new ColumnConstraints();
            narrow.setPercentWidth(100 / 2.3);
            grid.getColumnConstraints().addAll(wide, narrow);
            grid.add(left, 0, 0);
            grid.add(facts, 1, 0);
            javafx.scene.layout.GridPane.setValignment(facts, javafx.geometry.VPos.TOP);
            VBox.setMargin(grid, new Insets(10, 0, 0, 0));
            panel.getChildren().addAll(top, slider, grid);
            getChildren().addAll(nothing, panel);
        }

        void render(AppState s, Map<String, Object> plan, List<Map<String, Object>> placements) {
            int n = placements.size();
            int step = instructionStep(s.upTo(), n);
            Map<String, Object> p = step - 1 < n ? placements.get(step - 1) : null;
            List<Map<String, Object>> lines = Docs.maps(plan, "lines");
            Map<String, Object> line = null;
            if (p != null) {
                int index = (int) Docs.integer(p, "line", -1);
                line = index >= 0 && index < lines.size() ? lines.get(index) : null;
            }
            boolean any = p != null && line != null;
            show(nothing, !any);
            show(panel, any);
            if (!any) {
                return;
            }
            String lengthUnit = Store.lengthUnit(s);
            stepText.setText("Step " + Format.count(step) + " of " + Format.count(n));
            transport.render(s, n);
            slider.range(1, Math.max(1, n));
            slider.value(step);
            String name = Docs.str(line, "name", "");
            String skuText = Docs.str(line, "sku", "");
            product.setText(!name.isEmpty() ? name : !skuText.isEmpty() ? skuText : "Freight");
            unit.setText("unit " + number(p.get("unit")) + " of " + number(line.get("quantity")));
            text.setText(Instructions.instructionText(p, lines, Docs.map(plan, "truck"), q -> q >= 1 && q <= n ? placements.get((int) q - 1) : null, lengthUnit));

            List<String> words = new ArrayList<>();
            if (p.get("notes") != null) {
                for (Object note : Docs.list(p, "notes")) {
                    words.add(String.valueOf(note));
                }
            }
            String handling = Docs.str(line, "handling", "");
            if (!handling.isEmpty() && !words.contains(handling)) {
                words.add(handling);
            }
            boolean blocked = "blocked".equals(Docs.str(p, "access"));
            boolean flagged = (p.get("flags") != null && !Docs.list(p, "flags").isEmpty()) || blocked;
            boolean shown = !words.isEmpty() || flagged;
            show(notes, shown);
            String key = words + "|" + blocked;
            if (!key.equals(notesKey)) {
                notesKey = key;
                List<Node> rows = new ArrayList<>();
                for (String w : words) {
                    rows.add(note(w, "text-warning-fg"));
                }
                if (blocked) {
                    rows.add(note("Earlier freight is in the way of this spot.", "text-danger-fg"));
                }
                notes.getChildren().setAll(rows);
            }
            sku.setText(skuText.isEmpty() ? "–" : skuText);
            Double kg = Docs.num(line, "weight_kg");
            weight.setText(kg == null ? "unknown" : Units.formatWeight(kg, Store.weightUnit(s)));
            dims.setText(Units.formatDims(Docs.num(p, "l"), Docs.num(p, "w"), Docs.num(p, "h"), lengthUnit));
            String t = Docs.str(p, "turn", "");
            turn.setText(Format.TURN_LABEL.getOrDefault(t, t));
        }

        private HBox note(String words, String tone) {
            Node icon = Icons.of(Lucide.TRIANGLE_ALERT, 14, tone);
            HBox.setMargin(icon, new Insets(2, 0, 0, 0));
            Label l = Ui.wrapped(words, "text-xs " + tone);
            HBox row = new HBox(6, icon, l);
            row.setAlignment(Pos.TOP_LEFT);
            return row;
        }
    }

    // ------------------------------------------------------------------ manual adjustment

    /** A distance to type, in the unit on screen; what was typed is taken when the field is left or Enter is pressed. */
    private final class CoordInput extends VBox {
        private final Input input = new Input();
        private final Label unit = Ui.text("", "center-coord-unit");
        private final Consumer<Double> onCommit;
        private String stored = "";
        private String lengthUnit = "cm";
        private boolean leaving;

        CoordInput(String label, String testId, Consumer<Double> onCommit) {
            this.onCommit = onCommit;
            getStyleClass().add("center-coord");
            setMinWidth(0);
            input.tid(testId).label(label);
            input.setMaxWidth(Double.MAX_VALUE);
            input.setPrefColumnCount(4);
            input.focusedProperty().addListener((o, was, now) -> {
                if (!now && !leaving) {
                    commit();
                }
            });
            input.setOnKeyPressed(e -> {
                if (e.getCode() == KeyCode.ENTER) {
                    // Enter takes what was typed and leaves the field
                    commit();
                    leaving = true;
                    try {
                        CenterPanel.this.requestFocus();
                    } finally {
                        leaving = false;
                    }
                    e.consume();
                }
            });
            unit.setMouseTransparent(true);
            StackPane field = new StackPane(input, unit);
            StackPane.setAlignment(unit, Pos.CENTER_RIGHT);
            StackPane.setMargin(unit, new Insets(0, 8, 0, 0));
            getChildren().addAll(Ui.text(label, "center-coord-label"), field);
        }

        private void commit() {
            Double n = Units.parseNumber(input.getText());
            if (n == null || input.getText().trim().equals(stored)) {
                input.setText(stored);
                return;
            }
            onCommit.accept(Units.toCm(n, lengthUnit));
        }

        void render(Double cm, String unitName, boolean disabled) {
            lengthUnit = unitName;
            unit.setText(unitName);
            String now = Units.lengthInput(cm, unitName);
            if (!now.equals(stored)) {
                stored = now;
                input.setText(now);
            } else if (!input.isFocused() && !now.equals(input.getText())) {
                input.setText(now);
            }
            input.disabled(disabled);
        }
    }

    private final class AdjustBar extends VBox {
        private final Pill status = new Pill(Tone.SUCCESS, "Valid").tid("adjust-status");
        private final HBox checking = new HBox(4, new Spinner(14), Ui.text("Checking…", "text-xs text-muted-foreground"));
        private final Btn undo = new Btn("Undo", Lucide.UNDO_2).variant(Btn.Variant.OUTLINE).size(Btn.Size.SM).tid("adjust-undo").tip("Undo (Ctrl+Z)");
        private final Btn redo = new Btn("Redo", Lucide.REDO_2).variant(Btn.Variant.OUTLINE).size(Btn.Size.SM).tid("adjust-redo").tip("Redo (Ctrl+Y)");
        private final Btn rest = new Btn("Re-optimize the rest", Lucide.REFRESH_CW).size(Btn.Size.SM).tid("adjust-reoptimize");
        private final HBox restWrap = new HBox(rest);
        private final Label hintText = Ui.wrapped("", "text-sm text-muted-foreground");
        private final HBox unitBlock = new HBox(16);
        private final Label selectedName = Ui.text("", "text-sm font-medium");
        private final Label selectedStep = Ui.text("", "tnum text-xs text-muted-foreground");
        private final Pill lockedPill = new Pill(Tone.NEUTRAL, "Locked").icon(false);
        private final CoordInput x = new CoordInput("From front wall", "adjust-x", v -> change(p -> Docs.with(p, "x", v)));
        private final CoordInput y = new CoordInput("From left wall", "adjust-y", v -> change(p -> Docs.with(p, "y", v)));
        private final CoordInput z = new CoordInput("Above floor", "adjust-z", v -> change(p -> Docs.with(p, "z", v)));
        private final NativeSelect rotate = new NativeSelect();
        private final Btn lock = new Btn("Lock position", Lucide.LOCK).variant(Btn.Variant.OUTLINE).size(Btn.Size.SM).height(32).tid("adjust-lock");
        private final Btn remove = new Btn("Remove from plan", Lucide.TRASH_2).variant(Btn.Variant.OUTLINE).size(Btn.Size.SM).height(32).tid("adjust-remove");
        private final List<Btn> moves = new ArrayList<>();
        private final NativeSelect stepSelect = new NativeSelect();
        private final Btn lockAll = new Btn("Lock all", Lucide.LOCK).variant(Btn.Variant.GHOST).size(Btn.Size.SM).tid("adjust-lock-all");
        private final Btn unlockAll = new Btn("Unlock all", Lucide.LOCK_OPEN).variant(Btn.Variant.GHOST).size(Btn.Size.SM).tid("adjust-unlock-all");
        private final Label lockedText = Ui.text("", "tnum text-xs text-muted-foreground");
        private final Callout error = new Callout(Tone.DANGER, null).tid("adjust-error");
        private final VBox violationList = new VBox();
        private final Callout violations;
        private String violationsKey = "";

        private double stepCm = Double.NaN;
        private List<MoveStep> steps = METRIC_STEPS;
        private Map<String, Object> box;
        private String orientKey = "";
        private String orientLoaded;
        private List<Map<String, Object>> orientations = List.of();
        private String rotateKey = "";
        private boolean lockShown;

        AdjustBar() {
            Tid.set(this, "adjust-panel");
            checking.setAlignment(Pos.CENTER_LEFT);
            undo.onClick(() -> store.adjustUndo());
            redo.onClick(() -> store.adjustRedo());
            rest.onClick(() -> store.reoptimizeRest());
            HBox right = new HBox(4, undo, redo, restWrap);
            right.setAlignment(Pos.CENTER_LEFT);
            HBox top = new HBox(8, Ui.text("Manual adjustment", "text-sm font-medium"), status, checking, Ui.spacer(), right);
            top.setAlignment(Pos.CENTER_LEFT);

            Tid.set(hintText, "adjust-hint");
            VBox.setMargin(hintText, new Insets(8, 0, 0, 0));

            selectedName.setTextOverrun(OverrunStyle.ELLIPSIS);
            selectedName.setMinWidth(0);
            Tid.set(selectedName, "adjust-selected");
            selectedStep.setMinWidth(Region.USE_PREF_SIZE);
            lockedPill.setGraphic(Icons.of(Lucide.LOCK, 12));
            HBox name = new HBox(8, selectedName, selectedStep, lockedPill);
            name.setAlignment(Pos.CENTER_LEFT);
            GridPane coords = new GridPane();
            coords.setHgap(8);
            for (int i = 0; i < 3; i++) {
                ColumnConstraints c = new ColumnConstraints();
                c.setPercentWidth(100.0 / 3);
                coords.getColumnConstraints().add(c);
            }
            coords.add(x, 0, 0);
            coords.add(y, 1, 0);
            coords.add(z, 2, 0);
            VBox.setMargin(coords, new Insets(6, 0, 0, 0));
            rotate.label("Orientation").tid("adjust-rotate").cls("select-xs").onChange(v -> {
                if (v == null || v.isEmpty()) {
                    return;
                }
                int i = Integer.parseInt(v);
                if (i >= 0 && i < orientations.size()) {
                    Map<String, Object> o = orientations.get(i);
                    change(p -> Docs.with(p, "l", o.get("l"), "w", o.get("w"), "h", o.get("h"), "turn", o.get("turn")));
                }
            });
            rotate.setMaxWidth(272);
            lock.onClick(() -> change(p -> Docs.with(p, "locked", !Docs.bool(p, "locked"))));
            remove.onClick(() -> {
                change(p -> null);
                store.select((String) null);
            });
            HBox actions = new HBox(6, rotate, lock, remove);
            actions.setAlignment(Pos.CENTER_LEFT);
            VBox.setMargin(actions, new Insets(8, 0, 0, 0));
            VBox left = new VBox(name, coords, actions);
            left.setMinWidth(0);
            HBox.setHgrow(left, Priority.ALWAYS);

            GridPane pad = new GridPane();
            pad.setHgap(4);
            pad.setVgap(4);
            pad.setAccessibleText("Move the unit");
            pad.add(move(Lucide.ARROW_UP, "Move toward the front wall", "Toward the front wall", "adjust-move-front", "x", -1), 1, 0);
            pad.add(move(Lucide.CHEVRONS_UP, "Move up", "Up", "adjust-move-up", "z", 1), 2, 0);
            pad.add(move(Lucide.ARROW_LEFT, "Move toward the left wall", "Toward the left wall", "adjust-move-left", "y", -1), 0, 1);
            pad.add(move(Lucide.ARROW_DOWN, "Move toward the doors", "Toward the doors", "adjust-move-rear", "x", 1), 1, 1);
            pad.add(move(Lucide.ARROW_RIGHT, "Move toward the right wall", "Toward the right wall", "adjust-move-right", "y", 1), 2, 1);
            pad.add(move(Lucide.CHEVRONS_DOWN, "Move down", "Down", "adjust-move-down", "z", -1), 2, 2);
            ColumnConstraints square = new ColumnConstraints(32);
            pad.getColumnConstraints().addAll(square, square, square);
            stepSelect.tid("adjust-step").label("Step").onChange(v -> {
                stepCm = Double.parseDouble(v);
                render(store.get());
            });
            VBox stepBox = new VBox(Ui.text("Step", "center-coord-label"), stepSelect);
            stepBox.setMinWidth(80);
            stepBox.setPrefWidth(80);
            stepBox.setMaxWidth(80);
            stepSelect.setMaxWidth(Double.MAX_VALUE);
            HBox rightSide = new HBox(8, pad, stepBox);
            rightSide.setAlignment(Pos.TOP_LEFT);
            unitBlock.getChildren().addAll(left, rightSide);
            VBox.setMargin(unitBlock, new Insets(8, 0, 0, 0));

            lockAll.onClick(() -> store.adjustPlacements(list -> Docs.mapEach(list, p -> Docs.with(p, "locked", true))));
            unlockAll.onClick(() -> store.adjustPlacements(list -> Docs.mapEach(list, p -> Docs.with(p, "locked", false))));
            HBox all = new HBox(6, lockAll, unlockAll, lockedText);
            all.setAlignment(Pos.CENTER_LEFT);
            VBox.setMargin(all, new Insets(8, 0, 0, 0));

            VBox.setMargin(error, new Insets(8, 0, 0, 0));
            ScrollPane scroll = new ScrollPane(violationList);
            scroll.setFitToWidth(true);
            scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
            scroll.setMaxHeight(96);
            violations = new Callout(Tone.DANGER, "This arrangement breaks the loading rules", scroll).tid("adjust-violations");
            VBox.setMargin(violations, new Insets(8, 0, 0, 0));
            getChildren().addAll(top, hintText, unitBlock, all, error, violations);
        }

        private Btn move(Lucide icon, String label, String tip, String testId, String axis, int direction) {
            Btn b = new Btn(icon).variant(Btn.Variant.OUTLINE).size(Btn.Size.ICON).label(label).tip(tip).tid(testId)
                    .onClick(() -> change(p -> Docs.with(p, axis, Math.max(0, Docs.num(p, axis, 0) + direction * step()))));
            moves.add(b);
            return b;
        }

        private double step() {
            for (MoveStep s : steps) {
                if (s.cm() == stepCm) {
                    return stepCm;
                }
            }
            return steps.get(2).cm();
        }

        /** Change the selected unit (or take it out, with null from the function) and have the plan checked. */
        private void change(Function<Map<String, Object>, Map<String, Object>> fn) {
            if (box == null) {
                return;
            }
            String key = Project.unitKey(box);
            store.adjustPlacements(list -> {
                List<Map<String, Object>> next = new ArrayList<>(list.size());
                for (Map<String, Object> p : list) {
                    if (!Project.unitKey(p).equals(key)) {
                        next.add(p);
                        continue;
                    }
                    Map<String, Object> changed = fn.apply(p);
                    if (changed != null) {
                        next.add(changed);
                    }
                }
                return next;
            });
        }

        private void render(AppState s) {
            Map<String, Object> plan = Store.activePlan(s);
            if (plan != null && "adjust".equals(s.mode())) {
                render(s, plan, Docs.maps(plan, "placements"), s.job() != null);
            }
        }

        void render(AppState s, Map<String, Object> plan, List<Map<String, Object>> placements, boolean running) {
            boolean busy = s.adjustBusy();
            History<Map<String, Object>> history = s.adjust();
            String lengthUnit = Store.lengthUnit(s);
            List<MoveStep> nextSteps = moveSteps(lengthUnit);
            if (nextSteps != steps || stepSelect.getItems().isEmpty()) {
                steps = nextSteps;
                List<NativeSelect.Option> options = new ArrayList<>();
                for (MoveStep m : steps) {
                    options.add(new NativeSelect.Option(Js.str(m.cm()), m.label(), false));
                }
                stepSelect.options(options);
            }
            stepSelect.value(Js.str(step()));

            box = null;
            for (Map<String, Object> p : placements) {
                if (Project.unitKey(p).equals(s.selected())) {
                    box = p;
                    break;
                }
            }
            List<Map<String, Object>> lines = Docs.maps(plan, "lines");
            Map<String, Object> line = null;
            if (box != null) {
                int index = (int) Docs.integer(box, "line", -1);
                line = index >= 0 && index < lines.size() ? lines.get(index) : null;
            }
            orientKey = box == null ? "" : Docs.str(plan, "id") + "|" + number(box.get("line"));
            if (box != null && !orientKey.equals(orientLoaded)) {
                // the ways a unit may stand follow from the line's restrictions only, not from where its units stand
                String asked = orientKey;
                orientLoaded = asked;
                orientations = List.of();
                store.api().planOrientations(plan, Docs.integer(box, "line", 0)).then(r -> {
                    if (asked.equals(orientLoaded)) {
                        orientations = r.get("orientations") == null ? List.of() : Docs.maps(r, "orientations");
                        rotateKey = "";
                        render(store.get());
                    }
                    return null;
                }).rescue(e -> {
                    if (asked.equals(orientLoaded)) {
                        orientations = List.of();
                        rotateKey = "";
                        render(store.get());
                    }
                    return null;
                });
            } else if (box == null) {
                orientLoaded = null;
            }

            int lockedCount = 0;
            for (Map<String, Object> p : placements) {
                if (Docs.bool(p, "locked")) {
                    lockedCount++;
                }
            }
            List<Map<String, Object>> broken = plan.get("validation") == null || Docs.map(plan, "validation").get("violations") == null ? List.of()
                    : Docs.maps(Docs.map(plan, "validation"), "violations");
            boolean valid = Docs.bool(plan, "valid");
            status.tone(valid ? Tone.SUCCESS : Tone.DANGER).text(valid ? "Valid" : invalidText(broken.size()));
            show(checking, busy);
            undo.disabled(history == null || history.past().isEmpty() || busy);
            redo.disabled(history == null || history.future().isEmpty() || busy);
            rest.disabled(busy || running || lockedCount == 0);
            Tip.install(restWrap, reoptimizeTip(lockedCount), Side.TOP);

            boolean chosen = box != null && line != null;
            show(hintText, !chosen);
            show(unitBlock, chosen);
            hintText.setText("Click a unit in the 3D view to move, turn, lock or remove it. " + (lockedCount > 0 ? Format.count(lockedCount) + " locked." : ""));
            if (chosen) {
                boolean locked = Docs.bool(box, "locked");
                boolean frozen = busy || running || locked;
                String sku = Docs.str(line, "sku", "");
                selectedName.setText((sku.isEmpty() ? Docs.str(line, "name", "") : sku) + " #" + number(box.get("unit")));
                selectedStep.setText("step " + number(box.get("step")));
                show(lockedPill, locked);
                x.render(Docs.num(box, "x"), lengthUnit, frozen);
                y.render(Docs.num(box, "y"), lengthUnit, frozen);
                z.render(Docs.num(box, "z"), lengthUnit, frozen);

                List<Map<String, Object>> list = orientKey.equals(orientLoaded) ? orientations : List.of();
                int current = -1;
                for (int i = 0; i < list.size() && current < 0; i++) {
                    Map<String, Object> o = list.get(i);
                    if (Math.abs(Docs.num(o, "l", 0) - Docs.num(box, "l", 0)) < 1e-6 && Math.abs(Docs.num(o, "w", 0) - Docs.num(box, "w", 0)) < 1e-6
                            && Math.abs(Docs.num(o, "h", 0) - Docs.num(box, "h", 0)) < 1e-6) {
                        current = i;
                    }
                }
                String key = orientKey + "|" + System.identityHashCode(list) + "|" + list.size() + "|" + (current < 0) + "|" + lengthUnit;
                if (!key.equals(rotateKey)) {
                    rotateKey = key;
                    List<NativeSelect.Option> options = new ArrayList<>();
                    if (current < 0) {
                        options.add(new NativeSelect.Option("", list.isEmpty() ? "Orientation" : "Turn it…", false));
                    }
                    for (int i = 0; i < list.size(); i++) {
                        options.add(new NativeSelect.Option(String.valueOf(i), orientationText(list.get(i), lengthUnit), false));
                    }
                    rotate.options(options);
                    double widest = 0;
                    for (NativeSelect.Option o : options) {
                        javafx.scene.text.Text measure = new javafx.scene.text.Text(o.label());
                        measure.setFont(javafx.scene.text.Font.font("Geist", 12));
                        widest = Math.max(widest, measure.getLayoutBounds().getWidth());
                    }
                    rotate.setPrefWidth(Math.min(272, Math.ceil(widest) + 46));
                    rotate.setMinWidth(Math.min(272, Math.ceil(widest) + 46));
                }
                rotate.value(current >= 0 ? String.valueOf(current) : "");
                rotate.disabled(frozen || list.size() < 2);
                if (lockShown != locked || lock.getText() == null) {
                    lockShown = locked;
                    lock.text(locked ? "Unlock" : "Lock position").icon(locked ? Lucide.LOCK_OPEN : Lucide.LOCK);
                }
                lock.disabled(busy || running);
                remove.disabled(frozen);
                for (Btn b : moves) {
                    b.disabled(frozen);
                }
            }

            lockAll.disabled(busy || running || lockedCount == placements.size());
            unlockAll.disabled(busy || running || lockedCount == 0);
            lockedText.setText(Format.count(lockedCount) + " of " + Format.count(placements.size()) + " locked");
            show(error, s.adjustError() != null);
            if (s.adjustError() != null) {
                error.body(s.adjustError());
            }
            show(violations, !broken.isEmpty());
            String vKey = System.identityHashCode(broken) + "|" + broken.size();
            if (!broken.isEmpty() && !vKey.equals(violationsKey)) {
                List<Node> rows = new ArrayList<>();
                for (Map<String, Object> v : broken.subList(0, Math.min(50, broken.size()))) {
                    rows.add(bullet((v.get("step") != null ? "Step " + number(v.get("step")) + ": " : "") + Docs.str(v, "message", "")));
                }
                if (broken.size() > 50) {
                    rows.add(bullet("and " + Format.count(broken.size() - 50) + " more"));
                }
                violationList.getChildren().setAll(rows);
            }
            violationsKey = broken.isEmpty() ? "" : vKey;
        }

        private HBox bullet(String words) {
            Label dot = Ui.text("•", "center-violations");
            dot.setMinWidth(16);
            dot.setAlignment(Pos.TOP_CENTER);
            Label l = Ui.wrapped(words, "center-violations");
            HBox row = new HBox(dot, l);
            row.setAlignment(Pos.TOP_LEFT);
            return row;
        }
    }
}
