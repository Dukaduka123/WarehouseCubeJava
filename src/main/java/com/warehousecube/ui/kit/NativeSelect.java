package com.warehousecube.ui.kit;

import java.util.List;
import java.util.function.Consumer;
import javafx.scene.control.ComboBox;
import javafx.scene.control.ListCell;
import javafx.util.StringConverter;

/**
 * A plain select, styled like the inputs: quick to use, and fast in long tables. It is as
 * wide as the room it is given. Values are texts; each has words to show.
 *
 * <pre>{@code
 * NativeSelect length = new NativeSelect().tid("units-length").onChange(v -> store.setUnits(v, weight));
 * for (Units.Option u : Units.LENGTH_UNITS) length.option(u.key(), u.label() + " (" + u.key() + ")");
 * length.value("in");
 * }</pre>
 */
public class NativeSelect extends ComboBox<NativeSelect.Option> {

    /** One choice: the value that is stored and the words that are shown. */
    public record Option(String value, String label, boolean disabled) {
        public Option(String value, String label) {
            this(value, label, false);
        }

        @Override
        public String toString() {
            return label;
        }
    }

    private boolean quiet;

    public NativeSelect() {
        getStyleClass().add("native-select");
        setMaxWidth(Double.MAX_VALUE);
        setMinWidth(0);
        setVisibleRowCount(12);
        setConverter(new StringConverter<>() {
            @Override
            public String toString(Option o) {
                return o == null ? "" : o.label();
            }

            @Override
            public Option fromString(String s) {
                return null;
            }
        });
        setCellFactory(list -> new ListCell<>() {
            @Override
            protected void updateItem(Option item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? null : item.label());
                setDisable(!empty && item != null && item.disabled());
                setOpacity(!empty && item != null && item.disabled() ? 0.5 : 1);
            }
        });
    }

    public NativeSelect option(String value, String label) {
        getItems().add(new Option(value, label));
        return this;
    }

    public NativeSelect option(String value, String label, boolean disabled) {
        getItems().add(new Option(value, label, disabled));
        return this;
    }

    /** Replace the choices; the chosen value stays when it is still among them. */
    public NativeSelect options(List<Option> options) {
        String had = value();
        quiet = true;
        try {
            getItems().setAll(options);
            select(had);
        } finally {
            quiet = false;
        }
        return this;
    }

    private void select(String value) {
        for (Option o : getItems()) {
            if (o.value().equals(value)) {
                getSelectionModel().select(o);
                return;
            }
        }
        getSelectionModel().clearSelection();
    }

    /** Choose a value without telling the listener of {@link #onChange}. */
    public NativeSelect value(String value) {
        quiet = true;
        try {
            select(value);
        } finally {
            quiet = false;
        }
        return this;
    }

    /** The chosen value, or null. */
    public String value() {
        Option o = getValue();
        return o == null ? null : o.value();
    }

    /** Be told the value the user chose. */
    public NativeSelect onChange(Consumer<String> listener) {
        valueProperty().addListener((o, a, b) -> {
            if (!quiet && b != null) {
                listener.accept(b.value());
            }
        });
        return this;
    }

    public NativeSelect invalid(boolean invalid) {
        Ui.invalid(this, invalid);
        return this;
    }

    public NativeSelect tid(String id) {
        Tid.set(this, id);
        return this;
    }

    public NativeSelect label(String text) {
        setAccessibleText(text);
        return this;
    }

    public NativeSelect cls(String classes) {
        Ui.cls(this, classes);
        return this;
    }

    public NativeSelect disabled(boolean disabled) {
        setDisable(disabled);
        return this;
    }
}
