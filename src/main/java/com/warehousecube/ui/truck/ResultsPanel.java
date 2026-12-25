package com.warehousecube.ui.truck;

import com.warehousecube.ui.kit.Btn;
import com.warehousecube.ui.kit.Callout;
import com.warehousecube.ui.kit.Icons;
import com.warehousecube.ui.kit.Lucide;
import com.warehousecube.ui.kit.Meter;
import com.warehousecube.ui.kit.Pill;
import com.warehousecube.ui.kit.Tid;
import com.warehousecube.ui.kit.Tone;
import com.warehousecube.ui.kit.Ui;
import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.lib.Format;
import com.warehousecube.ui.lib.Js;
import com.warehousecube.ui.lib.Project;
import com.warehousecube.ui.lib.Units;
import com.warehousecube.ui.state.AppState;
import com.warehousecube.ui.state.Store;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javafx.beans.binding.Bindings;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.shape.Rectangle;
import javafx.scene.text.TextAlignment;
import javafx.scene.text.TextFlow;

/**
 * The right panel of the Truck section: what the plan achieved, whether it passed the
 * checks, what is left, and the exports.
 */
public final class ResultsPanel extends VBox {
    private final Store store;

    public ResultsPanel(Store store) {
        this.store = store;
        Bits.root(this);
        Tid.set(this, "results-panel");
        setAccessibleText("Results");
        Ui.fixed(this, 344, -1);
        Ui.cls(this, "border-l bg-background");

        HBox header = Bits.live(new HBox(8), store, s -> new Object[] {Store.activePlan(s) == null ? null : Store.activePlan(s).get("load_number"),
            Store.activePlan(s) != null, s.outdated()}, this::header);
        header.setAlignment(Pos.CENTER_LEFT);
        Ui.cls(header, "border-b");
        header.setPadding(new Insets(0, 12, 0, 12));
        header.setMinHeight(40);
        header.setPrefHeight(40);
        header.setMaxHeight(40);

        VBox empty = new VBox();
        Bits.live(empty, store, s -> new Object[] {Store.activePlan(s) == null, s.job() != null}, s -> {
            boolean none = Store.activePlan(s) == null;
            VBox.setVgrow(empty, none ? Priority.ALWAYS : Priority.NEVER);
            return none ? List.of(emptyState(s.job() != null)) : List.of();
        });
        empty.setAlignment(Pos.CENTER);

        VBox content = new VBox(header, empty,
                block(s -> new Object[] {Store.activePlan(s) != null, s.outdated(), s.jobMessage()}, this::notices),
                block(s -> new Object[] {Store.activePlan(s), s.outdated(), Store.lengthUnit(s), Store.weightUnit(s)}, this::summary),
                block(s -> new Object[] {Store.activePlan(s)}, this::validation),
                block(s -> new Object[] {Store.activePlan(s)}, this::warnings),
                block(s -> new Object[] {Store.activePlan(s), s.project().get("lines"), s.project().get("remaining"), several(s), Store.lengthUnit(s),
                    Store.weightUnit(s)}, this::unplaced),
                block(s -> new Object[] {s.project().get("plans"), s.project().get("remaining"), Store.activePlan(s)}, this::multiOverview),
                block(s -> new Object[] {Store.activePlan(s) != null, s.mode(), s.job() != null, s.outdated()}, this::adjust),
                block(s -> new Object[] {Store.activePlan(s), s.busy() != null, several(s)}, this::exports));
        content.setFillWidth(true);
        ScrollPane scroll = new ScrollPane(content);
        scroll.setFitToWidth(true);
        // with no plan the content fills the panel, so that its words stand in the middle
        content.minHeightProperty().bind(Bindings.createDoubleBinding(() -> scroll.getViewportBounds().getHeight(), scroll.viewportBoundsProperty()));
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        scroll.setFocusTraversable(false);
        scroll.setMinHeight(0);
        VBox.setVgrow(scroll, Priority.ALWAYS);
        getChildren().add(scroll);
    }

    private VBox block(java.util.function.Function<AppState, Object[]> deps, java.util.function.Function<AppState, List<Node>> build) {
        VBox box = Bits.live(new VBox(), store, deps, s -> Store.activePlan(s) == null ? List.of() : build.apply(s));
        box.setFillWidth(true);
        return box;
    }

    private static boolean several(AppState s) {
        return Docs.list(s.project(), "plans").size() > 1;
    }

    private static Map<String, Object> summaryOf(Map<String, Object> plan) {
        Map<String, Object> summary = Docs.map(plan, "summary");
        return summary == null ? Map.of() : summary;
    }

    // ------------------------------------------------------------------ pieces

    /** A titled part of the panel with a hairline under it. */
    private static VBox section(String title, String testId, Node aside, Node... children) {
        Label name = Ui.wrapped(title, "text-sm font-medium");
        name.setMinWidth(0);
        HBox head = new HBox(8, name, Ui.spacer());
        head.setAlignment(Pos.CENTER_LEFT);
        if (aside != null) {
            if (aside instanceof Region r) {
                r.setMinWidth(Region.USE_PREF_SIZE);
            }
            head.getChildren().add(aside);
        }
        VBox.setMargin(head, new Insets(0, 0, 8, 0));
        VBox box = new VBox(head);
        box.getChildren().addAll(children);
        box.setFillWidth(true);
        Ui.cls(box, "border-b");
        Ui.pad(box, 3);
        if (testId != null) {
            Tid.set(box, testId);
        }
        return box;
    }

    /** A figure with its name: the name in grey at the left, the figure at the right. */
    private static HBox stat(String name, Node value, String testId) {
        if (testId != null) {
            Tid.set(value, testId);
        }
        HBox row = Bits.pair(name, value, 3);
        row.setPadding(new Insets(2, 0, 2, 0));
        return row;
    }

    private static HBox stat(String name, String value, String testId) {
        return stat(name, Bits.value(value, "text-sm tnum"), testId);
    }

    /** A figure made of runs of text in different styles, set at the right. */
    private static TextFlow runs(Node... runs) {
        TextFlow flow = Ui.flow(runs);
        flow.setTextAlignment(TextAlignment.RIGHT);
        flow.setMaxWidth(Double.MAX_VALUE);
        return flow;
    }

    /** Two shares of a whole as a bar in two parts. */
    private static final class SplitBar extends Region {
        private final Region a = new Region();
        private final Region b = new Region();
        private final Rectangle clip = new Rectangle();
        private final double share;

        SplitBar(double share) {
            this.share = share;
            a.getStyleClass().add("split-a");
            b.getStyleClass().add("split-b");
            a.setManaged(false);
            b.setManaged(false);
            getChildren().addAll(a, b);
            setClip(clip);
            setMinHeight(8);
            setPrefHeight(8);
            setMaxHeight(8);
            setMaxWidth(Double.MAX_VALUE);
        }

        @Override
        protected void layoutChildren() {
            double w = getWidth();
            double h = getHeight();
            clip.setWidth(w);
            clip.setHeight(h);
            clip.setArcWidth(h);
            clip.setArcHeight(h);
            double first = Math.max(0, Math.min(w * share, w - 2));
            a.resizeRelocate(0, 0, first, h);
            b.resizeRelocate(first + 2, 0, Math.max(0, w - first - 2), h);
        }

        @Override
        protected double computePrefWidth(double height) {
            return 40;
        }
    }

    private static Node split(String label, String aLabel, String bLabel, double a, double b) {
        HBox left = new HBox(4, Ui.text(aLabel, "text-xs text-muted-foreground"), Ui.text(ResultsModel.share(a), "text-xs tnum font-medium"));
        HBox right = new HBox(4, Ui.text(ResultsModel.share(b), "text-xs tnum font-medium"), Ui.text(bLabel, "text-xs text-muted-foreground"));
        HBox words = new HBox(left, Ui.spacer(), Ui.text(label, "text-xs text-muted-foreground"), Ui.spacer(), right);
        words.setAlignment(Pos.CENTER_LEFT);
        VBox.setMargin(words, new Insets(0, 0, 4, 0));
        VBox box = new VBox(words, new SplitBar(ResultsModel.shareWidth(a)));
        box.setPadding(new Insets(4, 0, 4, 0));
        box.setAccessibleText(ResultsModel.splitLabel(label, aLabel, a, bLabel, b));
        return box;
    }

    // ------------------------------------------------------------------ header, empty, notices

    private List<Node> header(AppState s) {
        Map<String, Object> plan = Store.activePlan(s);
        List<Node> out = new ArrayList<>();
        out.add(Ui.text(ResultsModel.title(plan), "text-sm font-medium"));
        out.add(Ui.spacer());
        if (plan != null && s.outdated()) {
            out.add(new Pill(Tone.WARNING, "Outdated").tid("outdated-pill"));
        }
        return out;
    }

    private static Node emptyState(boolean running) {
        Label words = Ui.wrapped(ResultsModel.emptyText(running), "text-sm text-muted-foreground");
        words.setTextAlignment(TextAlignment.CENTER);
        words.setAlignment(Pos.CENTER);
        VBox box = new VBox(4, Ui.text("No plan yet", "text-sm font-medium"), words);
        box.setAlignment(Pos.CENTER);
        box.setPadding(new Insets(0, 24, 0, 24));
        return Tid.set(box, "results-empty");
    }

    private static Node strip(Node callout) {
        VBox box = new VBox(callout);
        Ui.cls(box, "border-b");
        Ui.pad(box, 2, 3);
        return box;
    }

    private List<Node> notices(AppState s) {
        List<Node> out = new ArrayList<>();
        if (s.outdated()) {
            out.add(strip(new Callout(Tone.WARNING, "Freight or truck changed — re-optimize", "These figures describe the earlier data, not what is on the left now.")
                    .tid("results-outdated")));
        }
        if (s.jobMessage() != null && !s.jobMessage().isEmpty() && !s.outdated()) {
            out.add(strip(new Callout(Tone.INFO, null, s.jobMessage()).tid("job-message")));
        }
        return out;
    }

    // ------------------------------------------------------------------ summary

    private List<Node> summary(AppState s) {
        Map<String, Object> plan = Store.activePlan(s);
        Map<String, Object> sum = summaryOf(plan);
        String length = Store.lengthUnit(s);
        String weight = Store.weightUnit(s);
        boolean valid = Docs.bool(plan, "valid");
        double dim = s.outdated() ? 0.6 : 1;
        List<Node> out = new ArrayList<>();

        VBox top = new VBox();
        if (!valid) {
            HBox word = Ui.row(2, Icons.of(Lucide.CIRCLE_ALERT, 20), Ui.text("INVALID", "text-lg font-medium"));
            VBox invalid = new VBox(word, Ui.wrapped("This plan did not pass the checks. Do not load from it.", "text-sm"));
            invalid.getStyleClass().add("invalid-box");
            VBox.setMargin(invalid, new Insets(0, 0, 8, 0));
            top.getChildren().add(Tid.set(invalid, "invalid-result"));
        }
        Label cube = Tid.set(Ui.text(Format.percent(Docs.num(sum, "cube_utilization"), 1), "figure"), "cube-utilization");
        cube.setMinHeight(40);
        cube.setPrefHeight(40);
        cube.setMaxHeight(40);
        cube.setMinWidth(Region.USE_PREF_SIZE);
        if (!valid) {
            Ui.cls(cube, "text-danger-fg strike");
        }
        VBox figure = new VBox(Ui.text(ResultsModel.cubeLabel(plan), "text-xs text-muted-foreground"), cube);
        Label volumes = Bits.value(Units.formatVolume(Docs.num(sum, "loaded_volume_m3"), length) + "\nof " + Units.formatVolume(Docs.num(sum, "usable_volume_m3"), length)
                + " usable", "tnum text-xs text-muted-foreground");
        volumes.setPadding(new Insets(0, 0, 2, 0));
        HBox figures = new HBox(8, figure, volumes);
        figures.setAlignment(Pos.BOTTOM_LEFT);
        top.getChildren().add(figures);
        top.getChildren().add(Bits.top(new Meter(Docs.num(sum, "cube_utilization"), valid ? Meter.MeterTone.PRIMARY : Meter.MeterTone.DANGER, 10).label("Cube utilization"), 8));

        Node weightBlock;
        switch (ResultsModel.weightBlock(sum)) {
            case UTILIZATION -> {
                Double used = Docs.num(sum, "payload_utilization");
                HBox head = new HBox(Ui.text("Weight utilization", "text-sm text-muted-foreground"), Ui.spacer(),
                        Tid.set(Ui.text(Format.percent(used, 1), "text-sm tnum font-medium"), "payload-utilization"));
                head.setAlignment(Pos.BASELINE_LEFT);
                VBox box = new VBox(head, Bits.top(new Meter(used, used > 1 ? Meter.MeterTone.DANGER : Meter.MeterTone.INFO).label("Weight utilization"), 4),
                        Bits.top(Ui.text(ResultsModel.payloadLine(sum, weight), "tnum text-xs text-muted-foreground"), 4));
                weightBlock = Tid.set(box, "weight-utilization");
            }
            case GEOMETRY_ONLY -> weightBlock = new Callout(Tone.WARNING, ResultsModel.GEOMETRY_TITLE, ResultsModel.geometryText(sum)).tid("geometry-only");
            default -> {
                HBox box = new HBox(Ui.text("Loaded weight", "text-sm text-muted-foreground"), Ui.spacer(),
                        runs(Ui.run(Units.formatWeight(Docs.num(sum, "loaded_weight_kg"), weight) + " ", "text-sm tnum"),
                                Ui.run("(no payload limit set)", "text-xs tnum text-muted-foreground")));
                box.setAlignment(Pos.BASELINE_LEFT);
                weightBlock = Tid.set(box, "weight-no-limit");
            }
        }
        top.getChildren().add(Bits.top(weightBlock, 12));
        top.setFillWidth(true);
        top.setOpacity(dim);
        Ui.cls(top, "border-b");
        Ui.pad(top, 3);
        out.add(Tid.set(top, "results-summary"));

        double notLoaded = Docs.num(sum, "unplaced_units", Double.NaN);
        TextFlow loadedWeight = runs(Ui.run(ResultsModel.loadedWeightText(sum, weight), "text-sm tnum"));
        if (ResultsModel.knownPartOnly(sum)) {
            loadedWeight.getChildren().add(Ui.run(" (known part only)", "text-xs tnum text-muted-foreground"));
        }
        VBox load = new VBox(
                stat("Units loaded", runs(Ui.run(Format.count(Docs.num(sum, "loaded_units")), "text-sm tnum font-medium"),
                        Ui.run(" of " + Format.count(Docs.num(sum, "total_units")), "text-sm tnum")), "loaded-units"),
                stat("Units not loaded", Bits.value(Format.count(notLoaded), notLoaded > 0 ? "text-sm tnum font-medium text-warning-fg" : "text-sm tnum"), "unplaced-units"),
                stat("Loaded volume", Units.formatVolume(Docs.num(sum, "loaded_volume_m3"), length), null),
                stat("Loaded weight", loadedWeight, "loaded-weight"));
        load.setOpacity(dim);
        out.add(section("Load", "results-load", null, load));

        VBox remaining = new VBox(
                stat("Volume", Units.formatVolume(Docs.num(sum, "remaining_volume_m3"), length), null),
                stat("Payload", ResultsModel.remainingPayloadText(sum, weight), null),
                stat("Length at the doors", Units.formatLength(Docs.num(sum, "remaining_length_cm"), length), "remaining-length"),
                stat("Load length", Units.formatLength(Docs.num(sum, "load_length_cm"), length), null));
        remaining.setOpacity(dim);
        out.add(section("Remaining capacity", "results-remaining", null, remaining));

        Map<String, Object> frontRear = Docs.map(sum, "front_rear");
        Map<String, Object> leftRight = Docs.map(sum, "left_right");
        if (frontRear != null || leftRight != null) {
            List<Node> parts = new ArrayList<>();
            if (frontRear != null) {
                parts.add(split("Front / rear", "Front", "Rear", Docs.num(frontRear, "front_pct", Double.NaN), Docs.num(frontRear, "rear_pct", Double.NaN)));
            }
            if (leftRight != null) {
                parts.add(split("Left / right", "Left", "Right", Docs.num(leftRight, "left_pct", Double.NaN), Docs.num(leftRight, "right_pct", Double.NaN)));
            }
            Map<String, Object> axles = Docs.map(sum, "axle_estimate");
            if (axles != null) {
                VBox estimate = new VBox(
                        stat("On the front support (estimate)", ResultsModel.axleText(Docs.num(axles, "front_kg"), Docs.num(axles, "front_limit_kg"), weight), null),
                        stat("On the rear axles (estimate)", ResultsModel.axleText(Docs.num(axles, "rear_kg"), Docs.num(axles, "rear_limit_kg"), weight), null));
                parts.add(Bits.top(estimate, 4));
            }
            out.add(section("Weight distribution", "results-distribution", null, parts.toArray(Node[]::new)));
        }

        List<Node> run = new ArrayList<>();
        run.add(Tid.set(Ui.wrapped(Docs.str(sum, "result_statement", ""), "text-sm"), "result-statement"));
        run.add(Bits.top(new VBox(
                stat("Runtime", Format.seconds(Docs.num(sum, "runtime_s")), "runtime"),
                stat("Strategy", ResultsModel.strategyText(sum), "strategy"),
                stat("Strategies tried", ResultsModel.strategiesTried(sum), null)), 6));
        for (Object n : Docs.list(plan, "notes")) {
            run.add(Bits.top(Ui.wrapped(String.valueOf(n), "text-xs text-muted-foreground"), 4));
        }
        out.add(section("How it was found", "results-run", null, run.toArray(Node[]::new)));
        return out;
    }

    // ------------------------------------------------------------------ validation, warnings

    private List<Node> validation(AppState s) {
        Map<String, Object> plan = Store.activePlan(s);
        Map<String, Object> v = Docs.map(plan, "validation");
        List<Map<String, Object>> violations = Docs.maps(v, "violations");
        boolean valid = Docs.bool(plan, "valid");
        VBox checks = Tid.set(new VBox(4), "validation-checks");
        for (Map<String, Object> c : Docs.maps(v, "checks")) {
            String state = ResultsModel.checkState(c);
            Node icon = switch (state) {
                case "pass" -> Icons.of(Lucide.CIRCLE_CHECK, 16, "text-success-fg");
                case "fail" -> Icons.of(Lucide.CIRCLE_ALERT, 16, "text-danger-fg");
                default -> Icons.of(Lucide.CIRCLE_MINUS, 16, "text-muted-foreground");
            };
            Label name = Ui.wrapped(Docs.str(c, "label", ""), "text-sm");
            name.setMaxWidth(Double.MAX_VALUE);
            HBox.setHgrow(name, Priority.ALWAYS);
            Label word = Ui.text(ResultsModel.checkWord(c),
                    "pass".equals(state) ? "text-xs text-success-fg" : "fail".equals(state) ? "text-xs font-medium text-danger-fg" : "text-xs text-muted-foreground");
            word.setMinWidth(Region.USE_PREF_SIZE);
            HBox line = Ui.row(2, icon, name, word);
            VBox item = new VBox(line);
            String note = Docs.str(c, "note");
            if (note != null && !note.isEmpty()) {
                Label words = Ui.wrapped(note, "text-xs text-muted-foreground");
                words.setPadding(new Insets(0, 0, 0, 24));
                item.getChildren().add(words);
            }
            Bits.data(item, "state", state);
            checks.getChildren().add(Tid.set(item, "check-" + Docs.str(c, "key")));
        }
        List<Node> body = new ArrayList<>();
        body.add(checks);
        if (!violations.isEmpty()) {
            VBox lines = Bits.bullets(ResultsModel.violationLines(violations), "text-xs", 2);
            ScrollPane scroll = Bits.fitScroll(lines);
            scroll.setMaxHeight(160);
            VBox box = new VBox(Ui.text(ResultsModel.violationsTitle(violations), "text-xs font-medium text-danger-fg"), Bits.top(scroll, 4));
            box.getStyleClass().add("violations");
            body.add(Bits.top(Tid.set(box, "violations"), 8));
        }
        Pill status = (valid ? new Pill(Tone.SUCCESS, "Passed") : new Pill(Tone.DANGER, "INVALID")).tid("validation-status");
        return List.of(section("Validation", "results-validation", status, body.toArray(Node[]::new)));
    }

    private List<Node> warnings(AppState s) {
        List<Map<String, Object>> list = Project.bySeverity(Docs.maps(Store.activePlan(s), "warnings"));
        if (list.isEmpty()) {
            return List.of();
        }
        VBox items = new VBox(6);
        for (Map<String, Object> w : list) {
            String severity = ResultsModel.severity(w);
            String tone = ResultsModel.severityClass(severity);
            Lucide drawing = "danger".equals(severity) ? Lucide.CIRCLE_ALERT : "warning".equals(severity) ? Lucide.TRIANGLE_ALERT : Lucide.INFO;
            Node icon = Icons.of(drawing, 16, tone);
            HBox.setMargin(icon, new Insets(2, 0, 0, 0));
            TextFlow words = Ui.flow(Ui.run(ResultsModel.warningLead(w), "text-xs font-medium " + tone), Ui.run(Docs.str(w, "message", ""), "text-sm"));
            words.getStyleClass().add("flow-sm");
            HBox.setHgrow(words, Priority.ALWAYS);
            HBox item = new HBox(8, icon, words);
            item.setAlignment(Pos.TOP_LEFT);
            Bits.data(item, "severity", Docs.str(w, "severity"));
            items.getChildren().add(item);
        }
        ScrollPane scroll = Bits.fitScroll(items);
        scroll.setMaxHeight(224);
        return List.of(section("Warnings (" + list.size() + ")", "results-warnings", null, scroll));
    }

    // ------------------------------------------------------------------ freight not loaded

    private List<Node> unplaced(AppState s) {
        boolean several = several(s);
        List<ResultsModel.UnplacedRow> rows = ResultsModel.unplacedRows(Store.activePlan(s), Docs.maps(s.project(), "lines"), Docs.maps(s.project(), "remaining"),
                several, Store.lengthUnit(s), Store.weightUnit(s));
        double total = ResultsModel.unplacedTotal(rows);
        Pill aside = total > 0 ? new Pill(Tone.WARNING, Format.plural(total, "unit")) : new Pill(Tone.SUCCESS, "Everything is loaded");
        Node body = rows.isEmpty() ? Ui.wrapped("No freight was left behind.", "text-sm text-muted-foreground") : Tid.set(new UnplacedTable(rows), "unplaced-table");
        return List.of(section(ResultsModel.unplacedTitle(several), "results-unplaced", aside, body));
    }

    // ------------------------------------------------------------------ all trucks

    private List<Node> multiOverview(AppState s) {
        List<Map<String, Object>> plans = Docs.maps(s.project(), "plans");
        if (plans.size() < 2) {
            return List.of();
        }
        Object active = Store.activePlan(s).get("id");
        double left = ResultsModel.leftBehind(Docs.maps(s.project(), "remaining"));
        VBox figures = new VBox(
                stat("Trailer loads required", Bits.value(Format.count(plans.size()), "text-sm tnum font-medium"), "loads-required"),
                stat("Overall cube utilization", Format.percent(Project.overallUtilization(plans), 1), "overall-utilization"),
                stat("Units not loaded on any truck", Bits.value(Format.count(left), left > 0 ? "text-sm tnum font-medium text-warning-fg" : "text-sm tnum"), "multi-remaining"));
        VBox rows = new VBox(4);
        for (Map<String, Object> p : plans) {
            Map<String, Object> sum = summaryOf(p);
            boolean valid = Docs.bool(p, "valid");
            String number = Js.str(Docs.num(p, "load_number", Double.NaN));
            Label truck = Ui.text("Truck " + number, "text-sm font-medium");
            truck.setMinWidth(Region.USE_PREF_SIZE);
            Label name = Ui.text(Docs.str(Docs.map(p, "truck"), "name", ""), "text-xs text-muted-foreground");
            name.setMinWidth(0);
            HBox who = new HBox(4, truck, name);
            who.setAlignment(Pos.BASELINE_LEFT);
            who.setMinWidth(0);
            HBox.setHgrow(who, Priority.ALWAYS);
            HBox figure = new HBox(4);
            figure.setAlignment(Pos.BASELINE_LEFT);
            figure.setMinWidth(Region.USE_PREF_SIZE);
            if (!valid) {
                figure.getChildren().add(Ui.text("INVALID", "text-xs font-medium text-danger-fg"));
            }
            figure.getChildren().add(Ui.text(Format.percent(Docs.num(sum, "cube_utilization"), 1), "text-sm tnum"));
            HBox head = new HBox(8, who, figure);
            head.setAlignment(Pos.BASELINE_LEFT);
            VBox inside = new VBox(head,
                    Bits.top(new Meter(Docs.num(sum, "cube_utilization"), valid ? Meter.MeterTone.PRIMARY : Meter.MeterTone.DANGER, 6)
                            .label("Truck " + number + " cube utilization"), 4),
                    Bits.top(Ui.text(Format.count(Docs.num(sum, "loaded_units")) + " units", "tnum text-xs text-muted-foreground"), 4));
            inside.setFillWidth(true);
            HBox.setHgrow(inside, Priority.ALWAYS);
            String id = Docs.str(p, "id");
            Clickable row = new Clickable(inside).cls("multi-row").tid("multi-row-" + number).onClick(() -> store.selectPlan(id));
            Ui.pseudo(row, "current", Docs.same(p.get("id"), active));
            rows.getChildren().add(row);
        }
        Label note = Tid.set(Ui.wrapped(ResultsModel.FLEET_NOTE, "text-xs text-muted-foreground"), "fleet-note");
        return List.of(section("All trucks", "multi-overview", null, figures, Bits.top(rows, 8), Bits.top(note, 8)));
    }

    // ------------------------------------------------------------------ adjust, export

    private List<Node> adjust(AppState s) {
        String mode = s.mode();
        Btn button = Bits.wide(new Btn(ResultsModel.adjustLabel(mode), Lucide.WRENCH).variant("adjust".equals(mode) ? Btn.Variant.SECONDARY : Btn.Variant.OUTLINE)
                .size(Btn.Size.SM).tid("adjust-button").disabled(s.job() != null || s.outdated()).onClick(() -> store.setMode(ResultsModel.adjustTarget(store.get().mode()))));
        Label words = Ui.wrapped("Move, turn, lock or remove single units. Every change is checked again.", "text-xs text-muted-foreground");
        return List.of(section("Adjust", "results-adjust", null, button, Bits.top(words, 6)));
    }

    private Btn export(String text, Lucide icon, String testId, boolean disabled, Runnable action) {
        return Bits.wide(new Btn(text, icon).variant(Btn.Variant.OUTLINE).size(Btn.Size.SM).tid(testId).disabled(disabled).onClick(action));
    }

    private List<Node> exports(AppState s) {
        Map<String, Object> plan = Store.activePlan(s);
        boolean busy = s.busy() != null;
        boolean several = several(s);
        GridPane grid = new GridPane();
        grid.setHgap(6);
        grid.setVgap(6);
        for (int i = 0; i < 2; i++) {
            ColumnConstraints c = new ColumnConstraints();
            c.setPercentWidth(50);
            c.setFillWidth(true);
            grid.getColumnConstraints().add(c);
        }
        grid.add(export("PDF report", Lucide.FILE_TEXT, "export-pdf", busy, () -> store.exportPlans("pdf")), 0, 0);
        grid.add(export("Excel report", Lucide.FILE_SPREADSHEET, "export-xlsx", busy, () -> store.exportPlans("xlsx")), 1, 0);
        grid.add(export("CSV assignment", Lucide.TABLE_2, "export-csv", busy, () -> store.exportPlans("csv")), 0, 1);
        grid.add(export("PNG image", Lucide.FILE_IMAGE, "export-png", busy, () -> store.exportPlans("png")), 1, 1);
        grid.add(export("Print instructions", Lucide.PRINTER, "export-print", busy || Docs.list(plan, "placements").isEmpty(),
                () -> store.printInstructions(several)), 0, 2);
        grid.add(export("Save project", Lucide.SAVE, "export-save-project", busy, () -> store.saveProject(false)), 1, 2);
        List<Node> body = new ArrayList<>();
        body.add(grid);
        if (!Docs.bool(plan, "valid")) {
            body.add(Bits.top(Ui.wrapped("This plan is invalid. Exports ask for confirmation and stay marked as invalid.", "text-xs text-danger-fg"), 6));
        }
        return List.of(section("Export", "results-export", null, body.toArray(Node[]::new)));
    }
}
