package com.warehousecube.ui.viewer;

import com.warehousecube.ui.kit.Btn;
import com.warehousecube.ui.kit.Lucide;
import com.warehousecube.ui.kit.Tid;
import com.warehousecube.ui.kit.Ui;
import com.warehousecube.ui.lib.Colors;
import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.lib.Format;
import com.warehousecube.ui.lib.Js;
import com.warehousecube.ui.lib.Units;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.control.OverrunStyle;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

/** The details card of the selected unit: where it stands, what it rests on, how it may be handled. */
final class Inspector extends VBox {

    /** Whether nothing may be put on a unit of this line. */
    static boolean carriesNothing(Map<String, Object> line) {
        if (!Docs.bool(line, "stackable")) {
            return true;
        }
        Double max = Docs.num(line, "max_load_kg");
        if (max != null) {
            return max <= 0;
        }
        return Docs.bool(line, "fragile");
    }

    /** The words about stacking and handling that a line's rules come to. */
    static List<String> restrictions(Map<String, Object> line, String lengthUnit, String weightUnit) {
        List<String> out = new ArrayList<>();
        String rotation = Docs.str(line, "rotation");
        if (!"any".equals(rotation)) {
            out.add(Format.ROTATION_LABEL.get(rotation));
        }
        if (Docs.bool(line, "fragile")) {
            out.add("Fragile");
        }
        if (Docs.bool(line, "floor_only")) {
            out.add("Floor only");
        }
        if (carriesNothing(line)) {
            out.add("Nothing on top");
        } else if (Docs.num(line, "max_load_kg") != null) {
            out.add("Carries up to " + Units.formatWeight(Docs.num(line, "max_load_kg"), weightUnit));
        }
        if (Docs.num(line, "max_stack") != null) {
            out.add("Stack " + Js.str(Docs.num(line, "max_stack")) + " high at most");
        }
        if (Docs.num(line, "max_stack_height_cm") != null) {
            out.add("Stack up to " + Units.formatLength(Docs.num(line, "max_stack_height_cm"), lengthUnit) + " high");
        }
        return out;
    }

    /** What a unit rests on, by name: the units below it, or nothing for the floor. */
    static List<String> below(Map<String, Object> box, List<Map<String, Object>> lines, Map<Long, Map<String, Object>> byStep) {
        List<String> out = new ArrayList<>();
        if (box.get("on") == null) {
            return out;
        }
        for (Object s : Docs.list(box, "on")) {
            long step = ((Number) s).longValue();
            Map<String, Object> q = byStep.get(step);
            if (q == null) {
                out.add("step " + Js.str(((Number) s).doubleValue()));
                continue;
            }
            Map<String, Object> l = Drawing.lineOf(lines, q);
            String name = l == null ? null : text(l, "sku").isEmpty() ? text(l, "name") : text(l, "sku");
            out.add((name == null || name.isEmpty() ? "?" : name) + " #" + number(q.get("unit")));
        }
        return out;
    }

    private static String text(Map<String, Object> doc, String key) {
        String s = Docs.str(doc, key);
        return s == null ? "" : s;
    }

    private static String number(Object v) {
        return v instanceof Number n ? Js.str(n.doubleValue()) : String.valueOf(v);
    }

    static String flagText(String flag) {
        return "tip_risk".equals(flag) ? "Tall stack: secure" : "reach_exceeded".equals(flag) ? "Out of reach" : flag.replace('_', ' ');
    }

    Inspector(Map<String, Object> box, Map<String, Object> line, List<Map<String, Object>> lines, Map<Long, Map<String, Object>> byStep,
            Map<String, Object> truck, String lengthUnit, String weightUnit, Runnable onClose) {
        getStyleClass().add("viewer-inspector");
        Tid.set(this, "inspector");

        VBox titles = new VBox();
        titles.setMinWidth(0);
        HBox.setHgrow(titles, Priority.ALWAYS);
        Label step = Ui.text("Loading step " + number(box.get("step")) + " · unit " + number(box.get("unit")) + " of " + number(line.get("quantity")),
                "label-caps");
        Tid.set(step, "inspector-step");
        String sku = text(line, "sku");
        String name = text(line, "name");
        Label title = Ui.text(!sku.isEmpty() ? sku : !name.isEmpty() ? name : "No SKU", "text-sm font-medium");
        title.setTextOverrun(OverrunStyle.ELLIPSIS);
        Tid.set(title, "inspector-sku");
        titles.getChildren().addAll(step, title);
        if (!name.isEmpty() && !name.equals(sku)) {
            titles.getChildren().add(Ui.text(name, "text-xs text-muted-foreground"));
        }
        String description = text(line, "description");
        if (!description.isEmpty()) {
            Label d = Ui.wrapped(description, "text-xs text-muted-foreground");
            d.setMinHeight(Region.USE_COMPUTED_SIZE);
            d.setMaxHeight(32);
            titles.getChildren().add(d);
        }
        Btn close = new Btn(Lucide.X).variant(Btn.Variant.GHOST).size(Btn.Size.ICON_SM).label("Close details").onClick(onClose);
        HBox head = new HBox(titles, close);
        head.getStyleClass().add("viewer-inspector-head");
        head.setAlignment(Pos.TOP_LEFT);

        VBox rows = new VBox();
        rows.getStyleClass().add("viewer-inspector-rows");
        Double weight = Docs.num(line, "weight_kg");
        double rightGap = Docs.num(truck, "width_cm", Double.NaN) - Docs.num(box, "y", Double.NaN) - Docs.num(box, "w", Double.NaN);
        List<String> below = below(box, lines, byStep);
        String turn = text(box, "turn");
        String access = text(box, "access");
        String type = Docs.str(line, "freight_type");
        rows.getChildren().addAll(
                row("Size as placed", Units.formatDims(Docs.num(box, "l"), Docs.num(box, "w"), Docs.num(box, "h"), lengthUnit)),
                row("Weight", weight == null ? "unknown" : Units.formatWeight(weight, weightUnit)),
                row("Orientation", Format.TURN_LABEL.getOrDefault(turn, turn)),
                row("From front wall", Units.formatLength(Docs.num(box, "x"), lengthUnit)),
                row("From left wall", Units.formatLength(Docs.num(box, "y"), lengthUnit)),
                row("From right wall", Units.formatLength(Math.max(0, rightGap), lengthUnit)),
                row("Above floor", Units.formatLength(Docs.num(box, "z"), lengthUnit)),
                row("Rests on", below.isEmpty() ? "Floor" : String.join(", ", below)),
                row("Base supported", Format.percent(Docs.num(box, "support"))));
        if (weight != null) {
            rows.getChildren().add(row("Weight on top", Units.formatWeight(Docs.num(box, "load_above_kg"), weightUnit)));
        }
        rows.getChildren().add(row("Path from doors", "clear".equals(access) ? "Clear" : "blocked".equals(access) ? "Blocked by earlier freight" : "Not checked"));
        rows.getChildren().add(row("Type", Colors.TYPE_LABELS.getOrDefault(type, type)));
        if (!text(line, "category").isEmpty()) {
            rows.getChildren().add(row("Category", text(line, "category")));
        }
        if (line.get("delivery_stop") != null) {
            rows.getChildren().add(row("Delivery stop", number(line.get("delivery_stop"))));
        }
        if (!text(line, "destination").isEmpty()) {
            rows.getChildren().add(row("Destination", text(line, "destination")));
        }
        if (!text(line, "order_number").isEmpty()) {
            rows.getChildren().add(row("Order", text(line, "order_number")));
        }

        VBox handling = new VBox();
        handling.getStyleClass().add("viewer-inspector-handling");
        VBox.setMargin(handling, new javafx.geometry.Insets(4, 0, 0, 0));
        handling.getChildren().add(Ui.text("Stacking and handling", "text-xs text-muted-foreground"));
        FlowPane chips = new FlowPane(4, 4);
        VBox.setMargin(chips, new javafx.geometry.Insets(4, 0, 0, 0));
        List<String> restrictions = restrictions(line, lengthUnit, weightUnit);
        if (restrictions.isEmpty()) {
            chips.getChildren().add(Ui.text("No restrictions", "text-sm"));
        }
        for (String r : restrictions) {
            chips.getChildren().add(Ui.text(r, "viewer-chip"));
        }
        if (box.get("flags") != null) {
            for (Object f : Docs.list(box, "flags")) {
                chips.getChildren().add(Ui.text(flagText(String.valueOf(f)), "viewer-chip warning"));
            }
        }
        if (Docs.bool(box, "locked")) {
            chips.getChildren().add(Ui.text("Position locked", "viewer-chip"));
        }
        handling.getChildren().add(chips);
        if (!text(line, "handling").isEmpty()) {
            Label words = Ui.wrapped(text(line, "handling"), "text-sm");
            VBox.setMargin(words, new javafx.geometry.Insets(6, 0, 0, 0));
            handling.getChildren().add(words);
        }
        rows.getChildren().add(handling);

        ScrollPane scroll = new ScrollPane(rows);
        scroll.setFitToWidth(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        scroll.setMinHeight(0);
        VBox.setVgrow(scroll, Priority.ALWAYS);
        getChildren().addAll(head, scroll);
    }

    private static HBox row(String label, String value) {
        Label name = Ui.text(label, "text-xs text-muted-foreground");
        name.setMinWidth(Region.USE_PREF_SIZE);
        Label words = Ui.wrapped(value, "tnum text-sm");
        words.setAlignment(Pos.BASELINE_RIGHT);
        words.setTextAlignment(javafx.scene.text.TextAlignment.RIGHT);
        words.setMaxWidth(Double.MAX_VALUE);
        words.setMinWidth(0);
        HBox.setHgrow(words, Priority.ALWAYS);
        HBox row = new HBox(name, words);
        row.getStyleClass().add("viewer-inspector-row");
        return row;
    }
}
