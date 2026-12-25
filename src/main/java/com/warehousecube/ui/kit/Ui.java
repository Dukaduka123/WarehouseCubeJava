package com.warehousecube.ui.kit;

import java.util.function.Consumer;
import javafx.beans.value.ChangeListener;
import javafx.beans.value.ObservableValue;
import javafx.css.PseudoClass;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.paint.Paint;
import javafx.scene.text.Text;
import javafx.scene.text.TextFlow;

/**
 * Small helpers for building screens: the spacing scale, rows and columns, text, style
 * classes, and following a part of the state while a node is on screen.
 */
public final class Ui {
    private Ui() {
    }

    /** One step of the spacing scale is 4 pixels: {@code sp(2.5)} is 10. */
    public static double sp(double units) {
        return units * 4;
    }

    /** Add style classes, separated by spaces. Returns the node. */
    public static <T extends Node> T cls(T node, String classes) {
        if (classes != null) {
            for (String c : classes.trim().split("\\s+")) {
                if (!c.isEmpty() && !node.getStyleClass().contains(c)) {
                    node.getStyleClass().add(c);
                }
            }
        }
        return node;
    }

    /** Add or remove one style class. */
    public static void toggleCls(Node node, String cls, boolean on) {
        if (on) {
            if (!node.getStyleClass().contains(cls)) {
                node.getStyleClass().add(cls);
            }
        } else {
            node.getStyleClass().remove(cls);
        }
    }

    /** Set or clear a state the style sheet reacts to ("invalid", "expanded", "current"). */
    public static void pseudo(Node node, String name, boolean on) {
        node.pseudoClassStateChanged(PseudoClass.getPseudoClass(name), on);
    }

    /** Mark a control as holding a wrong value: it gets the red border. */
    public static void invalid(Node node, boolean invalid) {
        pseudo(node, "invalid", invalid);
    }

    /** A row of nodes, centred vertically, with a gap in steps of the spacing scale. */
    public static HBox row(double gap, Node... children) {
        HBox box = new HBox(sp(gap), children);
        box.setAlignment(Pos.CENTER_LEFT);
        return box;
    }

    /** A column of nodes with a gap in steps of the spacing scale. */
    public static VBox col(double gap, Node... children) {
        return new VBox(sp(gap), children);
    }

    /** Something that takes up the free room of a row or column. */
    public static Region spacer() {
        Region r = new Region();
        HBox.setHgrow(r, Priority.ALWAYS);
        VBox.setVgrow(r, Priority.ALWAYS);
        return r;
    }

    /** Let a node take the free room of the row and column it sits in. Returns the node. */
    public static <T extends Node> T grow(T node) {
        HBox.setHgrow(node, Priority.ALWAYS);
        VBox.setVgrow(node, Priority.ALWAYS);
        return node;
    }

    /** Padding in steps of the spacing scale. */
    public static <T extends Region> T pad(T region, double all) {
        region.setPadding(new Insets(sp(all)));
        return region;
    }

    public static <T extends Region> T pad(T region, double vertical, double horizontal) {
        region.setPadding(new Insets(sp(vertical), sp(horizontal), sp(vertical), sp(horizontal)));
        return region;
    }

    public static <T extends Region> T pad(T region, double top, double right, double bottom, double left) {
        region.setPadding(new Insets(sp(top), sp(right), sp(bottom), sp(left)));
        return region;
    }

    /** A region of exactly this size in pixels. */
    public static <T extends Region> T fixed(T region, double width, double height) {
        if (width >= 0) {
            region.setMinWidth(width);
            region.setPrefWidth(width);
            region.setMaxWidth(width);
        }
        if (height >= 0) {
            region.setMinHeight(height);
            region.setPrefHeight(height);
            region.setMaxHeight(height);
        }
        return region;
    }

    /** One line of text. */
    public static Label text(String text) {
        Label l = new Label(text);
        l.setMnemonicParsing(false);
        return l;
    }

    /** One line of text with style classes: {@code Ui.text("Units", "text-sm font-medium")}. */
    public static Label text(String text, String classes) {
        return cls(text(text), classes);
    }

    /** Text that wraps to the width it is given. */
    public static Label wrapped(String text, String classes) {
        Label l = text(text, classes);
        l.setWrapText(true);
        l.setMinHeight(Region.USE_PREF_SIZE);
        return l;
    }

    /** A run of text for {@link #flow}: it takes the text colour of where it stands. */
    public static Text run(String text, String classes) {
        Text t = new Text(text);
        t.getStyleClass().add("t");
        return cls(t, classes);
    }

    public static Text run(String text) {
        return run(text, null);
    }

    /** Runs of text (and other nodes) set one after the other, wrapping as one paragraph. */
    public static TextFlow flow(Node... runs) {
        return new TextFlow(runs);
    }

    /** A hairline across: 1 pixel high. */
    public static Region hline() {
        Region r = new Region();
        r.getStyleClass().add("sep");
        r.setMinHeight(1);
        r.setPrefHeight(1);
        r.setMaxHeight(1);
        return r;
    }

    /** A hairline down: 1 pixel wide and this high (negative: as high as the row). */
    public static Region vline(double height) {
        Region r = new Region();
        r.getStyleClass().add("sep");
        r.setMinWidth(1);
        r.setPrefWidth(1);
        r.setMaxWidth(1);
        if (height >= 0) {
            r.setMinHeight(height);
            r.setPrefHeight(height);
            r.setMaxHeight(height);
        }
        return r;
    }

    /** A colour as the style sheet writes it. */
    public static String css(Paint paint) {
        if (paint instanceof Color c) {
            return String.format(java.util.Locale.ROOT, "rgba(%d, %d, %d, %.3f)", Math.round(c.getRed() * 255), Math.round(c.getGreen() * 255),
                    Math.round(c.getBlue() * 255), c.getOpacity());
        }
        return String.valueOf(paint);
    }

    /**
     * Follow a value while a node is on screen. {@code apply} is called with the value when
     * the node enters a scene and after every change while it is in one; once the node has
     * left the scene nothing is called and nothing is held on to. Use it with
     * {@code store.select(...)}:
     *
     * <pre>{@code Ui.watch(label, store.select(AppState::busy), busy -> label.setText(busy == null ? "" : busy));}</pre>
     */
    public static <T> void watch(Node node, ObservableValue<T> value, Consumer<? super T> apply) {
        ChangeListener<T> listener = (o, a, b) -> apply.accept(b);
        boolean[] attached = {false};
        Runnable sync = () -> {
            boolean on = node.getScene() != null;
            if (on && !attached[0]) {
                attached[0] = true;
                value.addListener(listener);
                apply.accept(value.getValue());
            } else if (!on && attached[0]) {
                attached[0] = false;
                value.removeListener(listener);
            }
        };
        node.sceneProperty().addListener((o, a, b) -> sync.run());
        sync.run();
    }
}
