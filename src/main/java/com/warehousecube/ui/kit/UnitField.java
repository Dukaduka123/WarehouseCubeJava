package com.warehousecube.ui.kit;

import com.warehousecube.ui.lib.Js;
import com.warehousecube.ui.lib.Units;
import com.warehousecube.ui.state.Store;
import java.util.Objects;
import java.util.function.Consumer;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.layout.StackPane;

/**
 * A number field for a stored metric value, shown and typed in the user's unit. It keeps
 * the text while the user types and reports a new stored value only when the text really
 * changed, so opening a form and saving it never rewrites numbers through a conversion.
 *
 * <pre>{@code
 * UnitField length = new UnitField(store, "Length", UnitField.Quantity.LENGTH)
 *         .required(true).testId("truck-length").onChange(v -> draft.put("length", v));
 * length.value(Docs.num(truck, "length"));
 * }</pre>
 *
 * The field follows the units of the load: when the user changes them, the text is shown
 * anew in the new unit.
 */
public class UnitField extends Field {

    public enum Quantity {
        /** Stored in centimetres. */
        LENGTH,
        /** Stored in kilograms. */
        WEIGHT,
        /** Stored in kilograms per square metre. */
        FLOOR,
        /** A number without a unit. */
        PLAIN
    }

    /** The input with the unit written inside its right edge. */
    static final class Box extends StackPane {
        private final Input input = new Input();
        private final Label unit = new Label();

        Box() {
            input.cls("tnum");
            unit.getStyleClass().add("unit-suffix");
            unit.setMouseTransparent(true);
            StackPane.setAlignment(unit, Pos.CENTER_RIGHT);
            StackPane.setMargin(unit, new Insets(0, 10, 0, 0));
            getChildren().addAll(input, unit);
        }

        Input input() {
            return input;
        }

        void unit(String text) {
            unit.setText(text);
            input.setPadding(text.isEmpty() ? new Insets(3, 9, 3, 9) : new Insets(3, 47, 3, 9));
        }
    }

    private final Store store;
    private final Quantity quantity;
    private final Box box;
    private Double value;
    private String unit = "";
    private boolean required;
    private Double min;
    private boolean integer;
    private String outerError;
    private String problem;
    private Consumer<Double> onChange = v -> { };

    public UnitField(Store store, String label, Quantity quantity) {
        this(store, label, quantity, new Box());
    }

    private UnitField(Store store, String label, Quantity quantity, Box box) {
        super(label, box);
        this.store = store;
        this.quantity = quantity;
        this.box = box;
        box.input().onInput(this::commit);
        Ui.watch(this, store.select(s -> Store.lengthUnit(s) + "|" + Store.weightUnit(s)), u -> {
            String next = unitNow();
            if (!next.equals(unit)) {
                unit = next;
                box.unit(unit);
                box.input().value(show(value));
                problem = null;
                refreshError();
            }
        });
        unit = unitNow();
        box.unit(unit);
    }

    private String lengthUnit() {
        return Store.lengthUnit(store.get());
    }

    private String weightUnit() {
        return Store.weightUnit(store.get());
    }

    private String unitNow() {
        return switch (quantity) {
            case LENGTH -> lengthUnit();
            case WEIGHT -> weightUnit();
            case FLOOR -> Units.floorLoadUnit(weightUnit());
            case PLAIN -> "";
        };
    }

    private String show(Double v) {
        if (v == null) {
            return "";
        }
        return switch (quantity) {
            case LENGTH -> Units.lengthInput(v, lengthUnit());
            case WEIGHT -> Units.weightInput(v, weightUnit());
            case FLOOR -> Units.tidy(Units.fromKgM2(v, weightUnit()), 1);
            case PLAIN -> Units.tidy(v);
        };
    }

    private double stored(double n) {
        return switch (quantity) {
            case LENGTH -> Units.toCm(n, lengthUnit());
            case WEIGHT -> Units.toKg(n, weightUnit());
            case FLOOR -> Units.toKgM2(n, weightUnit());
            case PLAIN -> n;
        };
    }

    private void commit(String raw) {
        String trimmed = Js.trim(raw == null ? "" : raw);
        if (trimmed.isEmpty()) {
            problem = required ? "Required" : null;
            refreshError();
            if (!required) {
                onChange.accept(null);
            }
            return;
        }
        Double n = Units.parseNumber(raw);
        if (n == null) {
            problem = "Not a number";
        } else if (integer && n != Math.rint(n)) {
            problem = "Whole number";
        } else if (min != null && n < min) {
            problem = min == 0 ? "Cannot be negative" : "At least " + Js.str(min);
        } else if (quantity != Quantity.PLAIN && required && n <= 0) {
            problem = "Must be greater than 0";
        } else {
            problem = null;
            refreshError();
            if (!trimmed.equals(show(value))) {
                onChange.accept(stored(n));
            }
            return;
        }
        refreshError();
    }

    private void refreshError() {
        String shownError = outerError != null ? outerError : problem;
        super.error(shownError);
        box.input().invalid(shownError != null && !shownError.isEmpty());
    }

    /**
     * The stored value to show (null: empty). Call it whenever the value in the state may
     * have changed: the text is rewritten only when the value really is another one, so the
     * user's typing is left alone.
     */
    public UnitField value(Double v) {
        if (!Objects.equals(v, value)) {
            value = v;
            box.input().value(show(v));
            problem = null;
            refreshError();
        }
        return this;
    }

    public Double value() {
        return value;
    }

    /** Be told the new stored value (null: the field was emptied) when the user typed another one. */
    public UnitField onChange(Consumer<Double> listener) {
        onChange = listener;
        return this;
    }

    /** An empty field is an error ("Required") and is not reported. */
    public UnitField required(boolean on) {
        required = on;
        return this;
    }

    /** The smallest number allowed, in the unit shown. */
    public UnitField min(Double least) {
        min = least;
        return this;
    }

    /** Only whole numbers. */
    public UnitField integer(boolean on) {
        integer = on;
        return this;
    }

    public UnitField placeholder(String text) {
        box.input().placeholder(text);
        return this;
    }

    public UnitField disabled(boolean on) {
        box.input().setDisable(on);
        return this;
    }

    /** An error from outside (the backend's check); it goes before the field's own. */
    @Override
    public UnitField error(String text) {
        outerError = text;
        refreshError();
        return this;
    }

    @Override
    public UnitField hint(String text) {
        super.hint(text);
        return this;
    }

    /** What the field itself finds wrong with the text, or null. */
    public String problem() {
        return problem;
    }

    /** The identifier tests find the input by. */
    public UnitField testId(String id) {
        box.input().tid(id);
        return this;
    }

    /** The input itself. */
    public Input input() {
        return box.input();
    }

    @Override
    public UnitField cls(String classes) {
        super.cls(classes);
        return this;
    }
}
