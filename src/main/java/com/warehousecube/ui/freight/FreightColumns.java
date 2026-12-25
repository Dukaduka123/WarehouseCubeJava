package com.warehousecube.ui.freight;

import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.lib.Js;
import com.warehousecube.ui.lib.Units;
import com.warehousecube.ui.wh.Tracks;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The columns of the freight table and what typing into one of their cells means. */
final class FreightColumns {
    private FreightColumns() {
    }

    enum Kind { TEXT, LENGTH, WEIGHT, INT, BOOL, TYPE, ROTATION }

    /**
     * One column. {@code nullable}: an empty cell means "not set" instead of being refused.
     * {@code min}: the smallest number accepted, or null. {@code title}: the tooltip of the header, or null.
     */
    record Column(String key, String label, Kind kind, double width, boolean nullable, String placeholder, Double min, String title) {
        boolean numeric() {
            return kind != Kind.TEXT;
        }
    }

    private static Column col(String key, String label, Kind kind, double rem) {
        return new Column(key, label, kind, rem * 16, false, null, null, null);
    }

    private static Column col(String key, String label, Kind kind, double rem, boolean nullable, String placeholder, Double min, String title) {
        return new Column(key, label, kind, rem * 16, nullable, placeholder, min, title);
    }

    static final List<Column> COLUMNS = List.of(
            col("sku", "SKU", Kind.TEXT, 8),
            col("name", "Description", Kind.TEXT, 12),
            col("quantity", "Qty", Kind.INT, 4.5, false, null, 1.0, null),
            col("length_cm", "Length", Kind.LENGTH, 5.5),
            col("width_cm", "Width", Kind.LENGTH, 5.5),
            col("height_cm", "Height", Kind.LENGTH, 5.5),
            col("weight_kg", "Weight", Kind.WEIGHT, 6, true, "unknown", null, "Weight of one unit. Leave empty when it is not known."),
            col("freight_type", "Type", Kind.TYPE, 7.5),
            col("rotation", "Rotation", Kind.ROTATION, 8),
            col("stackable", "Stackable", Kind.BOOL, 5, false, null, null, "Off: nothing is placed on it"),
            col("floor_only", "Floor only", Kind.BOOL, 5),
            col("fragile", "Fragile", Kind.BOOL, 4.5),
            col("max_stack", "Max stack", Kind.INT, 5.5, true, "no limit", 1.0, "Highest stack in layers, counting this unit"),
            col("max_load_kg", "Max load", Kind.WEIGHT, 6, true, "no limit", null, "Weight it carries on top"),
            col("priority", "Priority", Kind.INT, 5, false, null, null, "Higher loads first when not everything fits"),
            col("delivery_stop", "Stop", Kind.INT, 4.5, true, "–", 1.0, "Delivery stop. 1 = first delivery"),
            col("destination", "Destination", Kind.TEXT, 9),
            col("order_number", "Order", Kind.TEXT, 8),
            col("category", "Category", Kind.TEXT, 8));

    /** Width of the column with the status icon, before the others. */
    static final double STATUS_WIDTH = 36;
    /** Width of the column with the remove button, after the others. */
    static final double REMOVE_WIDTH = 40;

    /** The columns as tracks of the table: the status icon, every column, the remove button. */
    static List<Tracks.Track> template() {
        List<Tracks.Track> out = new ArrayList<>();
        out.add(Tracks.px(STATUS_WIDTH));
        for (Column c : COLUMNS) {
            out.add(Tracks.px(c.width()));
        }
        out.add(Tracks.px(REMOVE_WIDTH));
        return out;
    }

    static Column column(String key) {
        for (Column c : COLUMNS) {
            if (c.key().equals(key)) {
                return c;
            }
        }
        return null;
    }

    /** A filter of the table: its key and the words of its choice. */
    record FilterOption(String key, String label) {
    }

    static final List<FilterOption> FILTERS = List.of(
            new FilterOption("all", "All freight"),
            new FilterOption("attention", "Needs attention"),
            new FilterOption("errors", "Has an error"),
            new FilterOption("no_weight", "Missing weight"),
            new FilterOption("not_stackable", "Not stackable"),
            new FilterOption("fragile", "Fragile"),
            new FilterOption("floor_only", "Floor only"));

    /** A stored value as text: a whole number without a fraction, a flag as true or false. */
    static String text(Object v) {
        if (v == null) {
            return "";
        }
        if (v instanceof Number n) {
            return Js.str(n.doubleValue());
        }
        return v.toString();
    }

    /** What a cell shows for a record, in the units chosen. A size of 0 is an empty cell. */
    static String show(Map<String, Object> line, Column col, String lengthUnit, String weightUnit) {
        Object v = line.get(col.key());
        if (v == null) {
            return "";
        }
        if (col.kind() == Kind.LENGTH) {
            Double cm = Docs.num(v);
            return cm != null && cm > 0 ? Units.lengthInput(cm, lengthUnit) : "";
        }
        if (col.kind() == Kind.WEIGHT) {
            return Units.weightInput(Docs.num(v), weightUnit);
        }
        return text(v);
    }

    /** The words of a header: lengths and weights carry their unit. */
    static String headerText(Column col, String lengthUnit, String weightUnit) {
        return col.label() + (col.kind() == Kind.LENGTH ? " (" + lengthUnit + ")" : col.kind() == Kind.WEIGHT ? " (" + weightUnit + ")" : "");
    }

    /** What the tooltip of a cell says when what was typed is refused. */
    static String refusal(Column col) {
        return col.key().equals("weight_kg") ? "Enter a weight above 0, or leave it empty when it is not known" : "Not a valid value";
    }

    /** What leaving a cell does. */
    enum Outcome {
        /** Nothing was changed. */
        SAME,
        /** The record gets a new value. */
        STORE,
        /** The cell cannot be empty: it shows the stored value again. */
        RESTORE,
        /** What was typed is not a value for this column: it is marked and nothing is stored. */
        REFUSED
    }

    /** The outcome of leaving a cell and, for {@link Outcome#STORE}, the value to store (metric; null for "not set"). */
    record Edit(Outcome outcome, Object value) {
    }

    /**
     * What leaving a cell with this text does. {@code stored} is the text the cell shows for
     * the stored value. Numbers are read in the units chosen and stored in centimetres and
     * kilograms; a whole-number column takes whole numbers only; a weight of one unit of 0 is
     * refused, because an unknown weight is an empty cell.
     */
    static Edit edit(Column col, String text, String stored, String lengthUnit, String weightUnit) {
        String raw = Js.trim(text);
        if (raw.equals(stored)) {
            return new Edit(Outcome.SAME, null);
        }
        if (col.kind() == Kind.TEXT) {
            return new Edit(Outcome.STORE, raw);
        }
        if (raw.isEmpty()) {
            return col.nullable() ? new Edit(Outcome.STORE, null) : new Edit(Outcome.RESTORE, null);
        }
        Double n = Units.parseNumber(raw);
        boolean whole = col.kind() == Kind.INT;
        if (n == null || (whole && !Js.isInteger(n)) || (col.min() != null && n < col.min()) || (col.kind() == Kind.LENGTH && n <= 0)
                || (col.kind() == Kind.WEIGHT && n < 0) || (col.key().equals("weight_kg") && n == 0)) {
            return new Edit(Outcome.REFUSED, null);
        }
        if (col.kind() == Kind.LENGTH) {
            return new Edit(Outcome.STORE, Units.toCm(n, lengthUnit));
        }
        if (col.kind() == Kind.WEIGHT) {
            return new Edit(Outcome.STORE, Units.toKg(n, weightUnit));
        }
        return new Edit(Outcome.STORE, whole && Math.abs(n) < 9.0e15 ? (Object) Long.valueOf(n.longValue()) : (Object) n);
    }
}
