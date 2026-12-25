package com.warehousecube.ui.truck;

import com.warehousecube.ui.kit.Btn;
import com.warehousecube.ui.kit.Field;
import com.warehousecube.ui.kit.Icons;
import com.warehousecube.ui.kit.Lucide;
import com.warehousecube.ui.kit.NativeSelect;
import com.warehousecube.ui.kit.RangeSlider;
import com.warehousecube.ui.kit.Switch;
import com.warehousecube.ui.kit.Tid;
import com.warehousecube.ui.kit.Tip;
import com.warehousecube.ui.kit.Ui;
import com.warehousecube.ui.kit.UnitField;
import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.state.AppState;
import com.warehousecube.ui.state.Store;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

/**
 * Step 3 of the left panel: the search mode, one truck or several, and the advanced
 * settings. Every control writes to the settings of the project at once.
 */
final class OptimizeStep {
    private final Store store;
    private boolean advanced;

    OptimizeStep(Store store) {
        this.store = store;
    }

    private static Map<String, Object> settings(AppState s) {
        return Docs.map(s.project(), "settings");
    }

    private static List<Map<String, Object>> trucks(AppState s) {
        return Docs.maps(s.project(), "trucks");
    }

    private void set(Object... kv) {
        store.setSettings(Docs.of(kv));
    }

    /** Keep a control showing one of the settings. */
    private void follow(Node node, String key, Consumer<Map<String, Object>> apply) {
        Bits.follow(node, store, s -> new Object[] {settings(s).get(key)}, s -> apply.accept(settings(s)));
    }

    Node node() {
        VBox holder = new VBox();
        return LeftPanel.step(store, 3, "Optimize", TruckModel::optimizeStepDone, "step-optimize", modes(), Bits.top(planning(), 10), multiOptions(),
                Bits.top(advancedToggle(holder), 8), holder);
    }

    // ------------------------------------------------------------------ search mode

    private Node modes() {
        VBox list = Bits.live(new VBox(6), store, s -> new Object[] {s.boot()}, s -> {
            List<Node> cards = new ArrayList<>();
            for (Map<String, Object> m : Docs.maps(s.boot(), "modes")) {
                cards.add(modeCard(m));
            }
            return cards;
        });
        list.setAccessibleText("Optimization mode");
        return list;
    }

    private Node modeCard(Map<String, Object> mode) {
        String key = Docs.str(mode, "key");
        StackPane mark = Bits.radio(false);
        HBox.setMargin(mark, new Insets(2, 0, 0, 0));
        Label target = Ui.text(TruckModel.targetText(mode), "tnum text-xs text-muted-foreground");
        target.setMinWidth(Region.USE_PREF_SIZE);
        Tip.install(target, "A target, not a guarantee: the first loading strategy always runs to the end");
        HBox top = new HBox(8, Ui.text(Docs.str(mode, "label", ""), "text-sm font-medium"), Ui.spacer(), target);
        top.setAlignment(Pos.BASELINE_LEFT);
        VBox words = new VBox(top, Ui.wrapped(Docs.str(mode, "description", ""), "text-xs text-muted-foreground"));
        words.setMinWidth(0);
        HBox.setHgrow(words, Priority.ALWAYS);
        Clickable card = new Clickable(mark, words).cls("mode-card").tid("mode-" + key).onClick(() -> set("mode", key));
        Ui.watch(card, store.select(s -> key.equals(settings(s).get("mode"))), on -> {
            Ui.pseudo(card, "current", on);
            Bits.radio(mark, on);
            Bits.data(card, "checked", on);
        });
        Ui.watch(card, store.select(s -> s.job() != null), card::setDisable);
        return card;
    }

    // ------------------------------------------------------------------ one truck or several

    private static Button segment(String text, String testId) {
        Button b = new Button(text);
        b.getStyleClass().setAll("segment");
        b.setMnemonicParsing(false);
        b.setMaxWidth(Double.MAX_VALUE);
        b.setAlignment(Pos.CENTER);
        return Tid.set(b, testId);
    }

    private static ColumnConstraints half() {
        ColumnConstraints c = new ColumnConstraints();
        c.setPercentWidth(50);
        c.setFillWidth(true);
        return c;
    }

    private Node planning() {
        Button single = segment("One truck", "planning-single");
        Button several = segment("Several trucks", "planning-multi");
        single.setOnAction(e -> set("planning", "single"));
        several.setOnAction(e -> store.setSettings(TruckModel.planningMultiPatch(settings(store.get()), trucks(store.get()))));
        GridPane grid = new GridPane();
        grid.getStyleClass().add("segmented");
        grid.setAccessibleText("How many trucks");
        grid.getColumnConstraints().addAll(half(), half());
        grid.add(single, 0, 0);
        grid.add(several, 1, 0);
        Ui.watch(grid, store.select(TruckModel::multi), multi -> {
            Ui.pseudo(single, "pressed-on", !multi);
            Ui.pseudo(several, "pressed-on", multi);
            Bits.data(single, "pressed", !multi);
            Bits.data(several, "pressed", multi);
        });
        Ui.watch(grid, store.select(s -> s.job() != null), running -> {
            single.setDisable(running);
            several.setDisable(running);
        });
        return grid;
    }

    private Node multiOptions() {
        return Bits.live(new VBox(), store, s -> new Object[] {TruckModel.multi(s), Docs.bool(settings(s), "auto_allocate")}, s -> {
            if (!TruckModel.multi(s)) {
                return List.of();
            }
            VBox box = new VBox(8);
            box.getChildren().add(Ui.wrapped("The trucks of step 1 are filled in the order listed, each with what the earlier ones left.", "text-xs text-muted-foreground"));
            Switch auto = new Switch().checked(Docs.bool(settings(s), "auto_allocate")).tid("auto-allocate")
                    .onChange(v -> store.setSettings(TruckModel.autoAllocatePatch(v, settings(store.get()), trucks(store.get()))));
            box.getChildren().add(Bits.switchRow("Add trucks automatically until everything is loaded", auto, 3));
            if (Docs.bool(settings(s), "auto_allocate")) {
                NativeSelect type = new NativeSelect().tid("auto-truck").onChange(v -> set("auto_truck_id", v.isEmpty() ? null : v));
                Bits.follow(type, store, x -> new Object[] {trucks(x), settings(x).get("auto_truck_id")}, x -> {
                    List<NativeSelect.Option> options = new ArrayList<>();
                    if (!TruckModel.autoTruckKnown(settings(x), trucks(x))) {
                        options.add(new NativeSelect.Option("", "Choose…"));
                    }
                    for (Map<String, Object> t : trucks(x)) {
                        options.add(new NativeSelect.Option(Docs.str(t, "id"), Docs.str(t, "name", "")));
                    }
                    type.options(options);
                    type.value(Docs.str(settings(x), "auto_truck_id", ""));
                });
                Field typeField = new Field("Truck type to add", type);
                typeField.setMinWidth(0);
                HBox.setHgrow(typeField, Priority.ALWAYS);
                UnitField max = new UnitField(store, "Max trucks", UnitField.Quantity.PLAIN).integer(true).min(1.0).required(true).testId("max-trucks")
                        .onChange(v -> {
                            if (v != null) {
                                set("max_trucks", v);
                            }
                        });
                follow(max, "max_trucks", x -> max.value(Docs.num(x, "max_trucks")));
                Ui.fixed(max, 88, -1);
                HBox row = new HBox(8, typeField, max);
                row.setAlignment(Pos.TOP_LEFT);
                box.getChildren().add(row);
            }
            Ui.cls(box, "panel");
            Ui.pad(box, 2.5);
            return List.of(Bits.top(Tid.set(box, "multi-options"), 8));
        });
    }

    // ------------------------------------------------------------------ advanced settings

    private Node advancedToggle(VBox holder) {
        Clickable toggle = new Clickable().cls("adv-toggle").tid("advanced-toggle");
        Runnable show = () -> {
            toggle.getChildren().setAll(Icons.of(advanced ? Lucide.CHEVRON_DOWN : Lucide.CHEVRON_RIGHT, 16), Ui.text("Advanced settings", "text-sm"));
            Bits.data(toggle, "expanded", advanced);
            if (advanced) {
                holder.getChildren().setAll(Bits.top(advancedSettings(), 8));
            } else {
                holder.getChildren().clear();
            }
        };
        toggle.onClick(() -> {
            advanced = !advanced;
            show.run();
        });
        show.run();
        return toggle;
    }

    private Switch flag(String key, String testId) {
        Switch sw = new Switch().onChange(v -> set(key, v));
        if (testId != null) {
            sw.tid(testId);
        }
        follow(sw, key, x -> sw.checked(Docs.bool(x, key)));
        return sw;
    }

    private Node advancedSettings() {
        UnitField time = new UnitField(store, "Time limit per truck (seconds)", UnitField.Quantity.PLAIN).min(1.0).testId("time-limit")
                .onChange(v -> set("time_limit_s", v));
        follow(time, "time_limit_s", x -> time.value(Docs.num(x, "time_limit_s")));
        Bits.follow(time, store, s -> new Object[] {TruckModel.mode(s)}, s -> time.placeholder(TruckModel.timeLimitPlaceholder(TruckModel.mode(s))));

        NativeSelect objective = new NativeSelect().tid("objective").onChange(v -> set("objective", v));
        Field objectiveField = new Field("Objective", objective);
        Bits.follow(objective, store, s -> new Object[] {s.boot(), settings(s).get("objective")}, s -> {
            List<NativeSelect.Option> options = new ArrayList<>();
            String hint = null;
            for (Map<String, Object> o : Docs.maps(s.boot(), "objectives")) {
                options.add(new NativeSelect.Option(Docs.str(o, "key"), Docs.str(o, "label", "")));
                if (Docs.same(o.get("key"), settings(s).get("objective"))) {
                    hint = Docs.str(o, "description");
                }
            }
            objective.options(options);
            objective.value(Docs.str(settings(s), "objective"));
            objectiveField.hint(hint);
        });

        RangeSlider support = new RangeSlider(50, 100, 50).step(5).tid("min-support").onChange(v -> set("min_support", v / 100));
        Field supportField = new Field("", support).hint("Share of a unit's base that must rest on something.");
        follow(support, "min_support", x -> {
            supportField.label(TruckModel.minSupportLabel(x));
            support.value(TruckModel.minSupportPercent(x));
        });

        UnitField reach = new UnitField(store, "Reach limit over freight", UnitField.Quantity.LENGTH).min(0.0).placeholder("not limited")
                .hint("How far a loader reaches over freight that is already in.").onChange(v -> set("reach_limit_cm", v));
        follow(reach, "reach_limit_cm", x -> reach.value(Docs.num(x, "reach_limit_cm")));

        UnitField guard = new UnitField(store, "Weight guard (times heavier than what is below)", UnitField.Quantity.PLAIN).min(1.0).placeholder("off")
                .hint("A unit weighs at most this many times each unit it rests on. Empty: off.").onChange(v -> set("weight_guard_ratio", v));
        follow(guard, "weight_guard_ratio", x -> guard.value(Docs.num(x, "weight_guard_ratio")));

        for (Field field : List.of(time, objectiveField, supportField, reach, guard)) {
            Bits.wrapLabel(field);
        }
        VBox box = new VBox(12, time, objectiveField, supportField,
                Bits.switchRow("Support must be under the middle", flag("require_centered_support", null), 3),
                Bits.switchRow("Every unit needs a clear path from the doors", flag("enforce_access", "enforce-access"), 3),
                reach, guard,
                Bits.switchRow("Keep orders together", flag("keep_orders_together", "keep-orders"), 3),
                Bits.switchRow("Load in delivery stop order", flag("enforce_stop_order", "stop-order"), 3),
                stackRules());
        Ui.cls(box, "panel");
        Ui.pad(box, 2.5);
        box.setFillWidth(true);
        return Tid.set(box, "advanced-settings");
    }

    // ------------------------------------------------------------------ stacking rules by category

    private static List<Map<String, Object>> rules(AppState s) {
        return Docs.maps(settings(s), "stack_rules");
    }

    private NativeSelect categorySelect(String value, List<String> categories, String label, Consumer<String> onChange) {
        NativeSelect select = new NativeSelect().cls("select-xs").label(label);
        for (TruckModel.Choice c : TruckModel.categoryChoices(value, categories)) {
            select.option(c.value(), c.label());
        }
        select.value(value);
        select.onChange(onChange);
        return select;
    }

    private Node stackRules() {
        VBox list = Bits.live(new VBox(), store,
                s -> new Object[] {rules(s), String.join("\u0000", TruckModel.categories(Docs.maps(s.project(), "lines")))}, s -> {
                    List<Map<String, Object>> rules = rules(s);
                    List<String> categories = TruckModel.categories(Docs.maps(s.project(), "lines"));
                    if (categories.isEmpty() && rules.isEmpty()) {
                        return List.of(Bits.top(Ui.wrapped("The freight has no categories. Fill the Category column to use these rules.", "text-xs text-muted-foreground"), 4));
                    }
                    VBox cards = new VBox(6);
                    for (int i = 0; i < rules.size(); i++) {
                        cards.getChildren().add(ruleCard(rules, i, categories));
                    }
                    cards.getChildren().add(Bits.wide(new Btn("Add rule", Lucide.PLUS).variant(Btn.Variant.OUTLINE).size(Btn.Size.SM).tid("add-stack-rule")
                            .onClick(() -> set("stack_rules", Docs.append(rules, TruckModel.newRule(categories))))));
                    return List.of(Bits.top(cards, 4));
                });
        return new VBox(Ui.text("Stacking rules by category", "text-xs font-medium text-muted-foreground"), list);
    }

    private Node ruleCard(List<Map<String, Object>> rules, int i, List<String> categories) {
        Map<String, Object> rule = rules.get(i);
        NativeSelect upper = categorySelect(Docs.str(rule, "upper", "*"), categories, "Category on top",
                v -> set("stack_rules", TruckModel.withRule(rules, i, "upper", v)));
        Bits.focusKey(upper, "rule-upper");
        HBox.setHgrow(upper, Priority.ALWAYS);
        Btn remove = new Btn(Lucide.X).variant(Btn.Variant.GHOST).size(Btn.Size.ICON_SM).iconSize(14).label("Remove this rule")
                .onClick(() -> set("stack_rules", TruckModel.withoutRule(rules, i)));
        HBox first = new HBox(4, upper, remove);
        first.setAlignment(Pos.CENTER_LEFT);
        NativeSelect allowed = new NativeSelect().cls("select-xs font-medium").label("Allowed or not").option("no", "must not stand on").option("yes", "may stand on");
        allowed.value(Docs.bool(rule, "allowed") ? "yes" : "no");
        allowed.onChange(v -> set("stack_rules", TruckModel.withRule(rules, i, "allowed", "yes".equals(v))));
        allowed.setMaxWidth(Region.USE_PREF_SIZE);
        Bits.focusKey(allowed, "rule-allowed");
        NativeSelect lower = categorySelect(Docs.str(rule, "lower", "*"), categories, "Category below",
                v -> set("stack_rules", TruckModel.withRule(rules, i, "lower", v)));
        Bits.focusKey(lower, "rule-lower");
        VBox card = new VBox(first, allowed, lower);
        VBox.setMargin(allowed, new Insets(4, 0, 4, 0));
        card.getStyleClass().add("rule-card");
        card.setFillWidth(true);
        return Tid.set(card, "stack-rule");
    }
}
