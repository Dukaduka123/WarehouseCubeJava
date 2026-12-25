package com.warehousecube.ui.kit;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.ToggleButton;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

/**
 * A row of tabs with the content of the chosen one under it. The arrow keys move between
 * the tabs.
 *
 * <pre>{@code
 * Tabs tabs = new Tabs();
 * tabs.add("plan", "Plan", planNode);
 * tabs.add("list", "List", listNode);
 * tabs.value("plan");
 * }</pre>
 */
public class Tabs extends VBox {

    public enum Variant {
        /** Tabs on a grey bar; the chosen one is raised. */
        DEFAULT,
        /** Plain tabs; the chosen one is underlined. */
        LINE
    }

    private final HBox list = new HBox();
    private final StackPane content = new StackPane();
    private final Map<String, ToggleButton> triggers = new LinkedHashMap<>();
    private final Map<String, Node> panels = new LinkedHashMap<>();
    private String value;
    private Consumer<String> onChange;

    public Tabs() {
        setSpacing(8);
        list.getStyleClass().add("tabs-list");
        list.setAlignment(Pos.CENTER);
        list.setMaxWidth(USE_PREF_SIZE);
        VBox.setVgrow(content, Priority.ALWAYS);
        getChildren().addAll(list, content);
    }

    public Tabs variant(Variant v) {
        Ui.toggleCls(list, "tabs-list-line", v == Variant.LINE);
        return this;
    }

    /** A tab and what it shows. The first tab added is the chosen one. */
    public ToggleButton add(String key, String label, Node panel) {
        return add(key, label, null, panel);
    }

    public ToggleButton add(String key, String label, Lucide icon, Node panel) {
        ToggleButton t = new ToggleButton(label);
        t.getStyleClass().setAll("tabs-trigger");
        t.setMnemonicParsing(false);
        t.setMaxHeight(Double.MAX_VALUE);
        HBox.setHgrow(t, Priority.ALWAYS);
        if (icon != null) {
            t.setGraphic(Icons.of(icon, 16));
        }
        t.setOnAction(e -> choose(key, true));
        t.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.RIGHT || e.getCode() == KeyCode.LEFT) {
                String[] keys = triggers.keySet().toArray(new String[0]);
                int at = java.util.Arrays.asList(keys).indexOf(key);
                int next = (at + (e.getCode() == KeyCode.RIGHT ? 1 : keys.length - 1)) % keys.length;
                choose(keys[next], true);
                triggers.get(keys[next]).requestFocus();
                e.consume();
            }
        });
        triggers.put(key, t);
        panels.put(key, panel);
        list.getChildren().add(t);
        if (value == null) {
            choose(key, false);
        }
        return t;
    }

    private void choose(String key, boolean tell) {
        boolean changed = !key.equals(value);
        value = key;
        triggers.forEach((k, t) -> t.setSelected(k.equals(key)));
        Node panel = panels.get(key);
        if (panel == null) {
            content.getChildren().clear();
        } else {
            content.getChildren().setAll(panel);
        }
        if (tell && changed && onChange != null) {
            onChange.accept(key);
        }
    }

    /** Choose a tab without telling the listener of {@link #onChange}. */
    public Tabs value(String key) {
        if (triggers.containsKey(key)) {
            choose(key, false);
        }
        return this;
    }

    public String value() {
        return value;
    }

    /** Be told the tab the user chose. */
    public Tabs onChange(Consumer<String> listener) {
        onChange = listener;
        return this;
    }

    /** The row of tabs, to place something beside it or give it another width. */
    public HBox list() {
        return list;
    }

    public Tabs tid(String id) {
        Tid.set(this, id);
        return this;
    }
}
