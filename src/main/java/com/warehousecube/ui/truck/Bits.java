package com.warehousecube.ui.truck;

import com.warehousecube.ui.kit.Btn;
import com.warehousecube.ui.kit.Field;
import com.warehousecube.ui.kit.Switch;
import com.warehousecube.ui.kit.Tid;
import com.warehousecube.ui.kit.Ui;
import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.state.AppState;
import com.warehousecube.ui.state.Store;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.text.TextAlignment;

/** Building blocks the panels and dialogs of the Truck section share. */
final class Bits {
    private static final String CSS = Bits.class.getResource("truck.css").toExternalForm();
    private static final String FOCUS_KEY = "wc.truck.focus";

    private Bits() {
    }

    /** Make a node the root of one of this package's screens: it gets the package's style sheet. */
    static <T extends Parent> T root(T node) {
        if (!node.getStylesheets().contains(CSS)) {
            node.getStylesheets().add(CSS);
        }
        Ui.cls(node, "truck-ui");
        return node;
    }

    /** Note a fact about a node for whoever inspects the screen ("state" of a check, "active" of a row). */
    static <T extends Node> T data(T node, String name, Object value) {
        node.getProperties().put("data-" + name, value);
        return node;
    }

    // ------------------------------------------------------------------ following the state

    private static boolean same(Object[] a, Object[] b) {
        if (a.length != b.length) {
            return false;
        }
        for (int i = 0; i < a.length; i++) {
            if (!Docs.same(a[i], b[i])) {
                return false;
            }
        }
        return true;
    }

    /**
     * Call {@code apply} when the node comes on screen and whenever one of the values
     * {@code deps} picks from the state is another one (texts, numbers and flags by value,
     * documents by identity).
     */
    static void follow(Node node, Store store, Function<AppState, Object[]> deps, Consumer<AppState> apply) {
        Object[][] last = {null};
        Ui.watch(node, store.select(s -> s), s -> {
            Object[] now = deps.apply(s);
            if (last[0] != null && same(last[0], now)) {
                return;
            }
            last[0] = now;
            apply.accept(s);
        });
    }

    /**
     * A pane whose children are made anew whenever one of the values {@code deps} picks from
     * the state changes. The keyboard stays where it was when the control it was on is made again.
     */
    static <T extends Pane> T live(T pane, Store store, Function<AppState, Object[]> deps, Function<AppState, List<Node>> build) {
        follow(pane, store, deps, s -> {
            String focus = focusedIn(pane);
            pane.getChildren().setAll(build.apply(s));
            if (focus != null) {
                restoreFocus(pane, focus);
            }
        });
        return pane;
    }

    private static String focusedIn(Pane pane) {
        Scene scene = pane.getScene();
        Node owner = scene == null ? null : scene.getFocusOwner();
        String key = owner == null ? null : keyOf(owner);
        if (key == null) {
            return null;
        }
        for (Node n = owner; n != null; n = n.getParent()) {
            if (n == pane) {
                List<Node> same = new ArrayList<>();
                collect(pane, key, same);
                return key + "\n" + same.indexOf(owner);
            }
        }
        return null;
    }

    private static void restoreFocus(Pane pane, String focus) {
        int cut = focus.indexOf('\n');
        List<Node> same = new ArrayList<>();
        collect(pane, focus.substring(0, cut), same);
        int index = Integer.parseInt(focus.substring(cut + 1));
        if (index >= 0 && index < same.size() && !same.get(index).isDisabled()) {
            same.get(index).requestFocus();
        }
    }

    /** Name a control so that the keyboard finds it again after its pane was made anew; controls with a test identifier need none. */
    static <T extends Node> T focusKey(T node, String key) {
        node.getProperties().put(FOCUS_KEY, key);
        return node;
    }

    private static String keyOf(Node node) {
        Object own = node.getProperties().get(FOCUS_KEY);
        return own != null ? own.toString() : Tid.get(node);
    }

    private static void collect(Node node, String key, List<Node> out) {
        if (key.equals(keyOf(node))) {
            out.add(node);
        }
        if (node instanceof Parent p) {
            for (Node child : p.getChildrenUnmodifiable()) {
                collect(child, key, out);
            }
        }
    }

    // ------------------------------------------------------------------ small pieces

    /** The round mark of a choice of one: a ring, with a dot when it is the chosen one. */
    static StackPane radio(boolean on) {
        StackPane mark = new StackPane();
        mark.getStyleClass().add("radio-mark");
        Ui.fixed(mark, 14, 14);
        Region dot = new Region();
        dot.getStyleClass().add("radio-dot");
        Ui.fixed(dot, 8, 8);
        mark.getChildren().add(dot);
        radio(mark, on);
        return mark;
    }

    static void radio(StackPane mark, boolean on) {
        Ui.pseudo(mark, "on", on);
        mark.getChildren().get(0).setVisible(on);
    }

    /** A value at the right of a row: it takes the free width and wraps when it must. */
    static Label value(String text, String classes) {
        Label l = Ui.text(text, classes);
        l.setWrapText(true);
        l.setMinHeight(Region.USE_PREF_SIZE);
        l.setMaxWidth(Double.MAX_VALUE);
        l.setAlignment(Pos.CENTER_RIGHT);
        l.setTextAlignment(TextAlignment.RIGHT);
        HBox.setHgrow(l, Priority.ALWAYS);
        return l;
    }

    /** A name in grey at the left and its value at the right. */
    static HBox pair(String name, Node value, double gap) {
        Label l = Ui.text(name, "text-sm text-muted-foreground");
        l.setMinWidth(Region.USE_PREF_SIZE);
        HBox.setHgrow(value, Priority.ALWAYS);
        HBox row = new HBox(Ui.sp(gap), l, value);
        row.setAlignment(Pos.BASELINE_LEFT);
        return row;
    }

    /** Words at the left and a switch at the right; a click on the words switches too. */
    static HBox switchRow(String words, Switch sw, double gap) {
        Label l = Ui.wrapped(words, "text-sm");
        l.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(l, Priority.ALWAYS);
        clickToggles(l, sw);
        HBox row = new HBox(Ui.sp(gap), l, sw);
        row.setAlignment(Pos.CENTER_LEFT);
        return row;
    }

    static void clickToggles(Node words, Switch sw) {
        words.setOnMouseClicked(e -> {
            if (!sw.isDisabled()) {
                sw.requestFocus();
                sw.toggle();
            }
        });
    }

    /** A list with a dot before every entry; entries wrap under their own first line. */
    static VBox bullets(List<String> items, String classes, double gap) {
        VBox box = new VBox(gap);
        for (String item : items) {
            Label dot = Ui.text("•", classes);
            dot.setMinWidth(16);
            dot.setPrefWidth(16);
            dot.setMaxWidth(16);
            dot.setAlignment(Pos.TOP_RIGHT);
            dot.setPadding(new Insets(0, 5, 0, 0));
            Label words = Ui.wrapped(item, classes);
            words.setMaxWidth(Double.MAX_VALUE);
            HBox.setHgrow(words, Priority.ALWAYS);
            HBox row = new HBox(dot, words);
            row.setAlignment(Pos.TOP_LEFT);
            box.getChildren().add(row);
        }
        return box;
    }

    /** A button as wide as the room it is given. */
    static Btn wide(Btn button) {
        button.setMaxWidth(Double.MAX_VALUE);
        return button;
    }

    /** Space above a node in a column. */
    static <T extends Node> T top(T node, double px) {
        VBox.setMargin(node, new Insets(px, 0, 0, 0));
        return node;
    }

    /** Show or leave out a node; one that is left out takes no room. */
    static void shown(Node node, boolean on) {
        node.setVisible(on);
        node.setManaged(on);
    }

    /**
     * A pane that scrolls up and down and is as high as its content when nothing holds it
     * back: give it a greatest height, or put it where its height is limited.
     */
    static ScrollPane fitScroll(Region content) {
        ScrollPane scroll = new ScrollPane(content) {
            @Override
            public javafx.geometry.Orientation getContentBias() {
                return javafx.geometry.Orientation.HORIZONTAL;
            }

            @Override
            protected double computePrefHeight(double width) {
                double w = width > 0 ? width : getWidth();
                return w > 0 ? Math.ceil(content.prefHeight(w)) + 2 : super.computePrefHeight(width);
            }
        };
        scroll.setFitToWidth(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        scroll.setFocusTraversable(false);
        scroll.setMinHeight(0);
        return scroll;
    }

    /** Let the name of a field run on to a second line instead of being cut short. */
    static <T extends Field> T wrapLabel(T field) {
        for (Node n : field.getChildren()) {
            if (n instanceof Label l && l.getStyleClass().contains("field-label")) {
                l.setWrapText(true);
                l.setMinHeight(Region.USE_PREF_SIZE);
            }
        }
        return field;
    }
}
