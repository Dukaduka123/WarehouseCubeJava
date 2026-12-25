package com.warehousecube.ui.kit;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import javafx.geometry.Pos;
import javafx.scene.layout.HBox;

/**
 * Toggles that belong together: one of them pressed at a time ({@link #single}), or any
 * number ({@link #multiple}). With a spacing of 0 they are joined into one bar.
 */
public class ToggleSet extends HBox {
    private final Map<String, Toggle> items = new LinkedHashMap<>();
    private final boolean single;
    private Toggle.Variant variant = Toggle.Variant.DEFAULT;
    private Toggle.Size size = Toggle.Size.DEFAULT;
    private Consumer<String> onValue;
    private Consumer<List<String>> onValues;
    private boolean quiet;

    private ToggleSet(boolean single) {
        this.single = single;
        getStyleClass().add("toggle-set");
        setAlignment(Pos.CENTER_LEFT);
        setSpacing(8);
        setMaxWidth(USE_PREF_SIZE);
    }

    /** One value at a time; pressing the pressed one again releases it. */
    public static ToggleSet single() {
        return new ToggleSet(true);
    }

    public static ToggleSet multiple() {
        return new ToggleSet(false);
    }

    public ToggleSet variant(Toggle.Variant v) {
        variant = v;
        items.values().forEach(t -> t.variant(v));
        return this;
    }

    public ToggleSet size(Toggle.Size s) {
        size = s;
        items.values().forEach(t -> t.size(s));
        return this;
    }

    /** The gap between the toggles in steps of the spacing scale; 0 joins them. */
    public ToggleSet spacing(double units) {
        setSpacing(Ui.sp(units));
        Ui.toggleCls(this, "toggle-set-joined", units == 0);
        return this;
    }

    public Toggle add(String value, String text) {
        return add(value, text, null);
    }

    public Toggle add(String value, String text, Lucide icon) {
        Toggle t = new Toggle(text, icon).variant(variant).size(size);
        items.put(value, t);
        getChildren().add(t);
        int n = getChildren().size();
        for (int i = 0; i < n; i++) {
            Ui.toggleCls(getChildren().get(i), "first", i == 0);
            Ui.toggleCls(getChildren().get(i), "last", i == n - 1);
        }
        t.selectedProperty().addListener((o, was, on) -> {
            if (quiet) {
                return;
            }
            if (single && on) {
                quiet = true;
                items.forEach((k, other) -> {
                    if (other != t) {
                        other.setSelected(false);
                    }
                });
                quiet = false;
            }
            if (single && onValue != null) {
                onValue.accept(value());
            }
            if (!single && onValues != null) {
                onValues.accept(values());
            }
        });
        return t;
    }

    /** The pressed value, or null. */
    public String value() {
        for (Map.Entry<String, Toggle> e : items.entrySet()) {
            if (e.getValue().isSelected()) {
                return e.getKey();
            }
        }
        return null;
    }

    public List<String> values() {
        List<String> out = new ArrayList<>();
        items.forEach((k, t) -> {
            if (t.isSelected()) {
                out.add(k);
            }
        });
        return out;
    }

    /** Press exactly these values, without telling the listeners. */
    public ToggleSet value(String... values) {
        List<String> on = List.of(values);
        quiet = true;
        items.forEach((k, t) -> t.setSelected(on.contains(k)));
        quiet = false;
        return this;
    }

    /** Be told the pressed value (null: none) after the user changed it. For {@link #single}. */
    public ToggleSet onChange(Consumer<String> listener) {
        onValue = listener;
        return this;
    }

    /** Be told the pressed values after the user changed them. For {@link #multiple}. */
    public ToggleSet onChangeAll(Consumer<List<String>> listener) {
        onValues = listener;
        return this;
    }

    public ToggleSet tid(String id) {
        Tid.set(this, id);
        return this;
    }
}
