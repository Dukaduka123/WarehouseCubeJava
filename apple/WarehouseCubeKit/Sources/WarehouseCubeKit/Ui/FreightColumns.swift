import Foundation

/** The columns of the freight table and what typing into one of their cells means. */
public enum FreightColumns {

    public enum Kind {
        case TEXT, LENGTH, WEIGHT, INT, BOOL, TYPE, ROTATION
    }

    /**
     * One column. `nullable`: an empty cell means "not set" instead of being refused.
     * `min`: the smallest number accepted, or null. `title`: the tooltip of the header, or null.
     */
    public final class Column {
        public let key: String
        public let label: String
        public let kind: Kind
        public let width: Double
        public let nullable: Bool
        public let placeholder: String?
        public let min: Double?
        public let title: String?

        public init(_ key: String, _ label: String, _ kind: Kind, _ width: Double, _ nullable: Bool,
                    _ placeholder: String?, _ min: Double?, _ title: String?) {
            self.key = key
            self.label = label
            self.kind = kind
            self.width = width
            self.nullable = nullable
            self.placeholder = placeholder
            self.min = min
            self.title = title
        }

        public func numeric() -> Bool {
            return kind != Kind.TEXT
        }
    }

    private static func col(_ key: String, _ label: String, _ kind: Kind, _ rem: Double) -> Column {
        return Column(key, label, kind, rem * 16, false, nil, nil, nil)
    }

    private static func col(_ key: String, _ label: String, _ kind: Kind, _ rem: Double, _ nullable: Bool,
                            _ placeholder: String?, _ min: Double?, _ title: String?) -> Column {
        return Column(key, label, kind, rem * 16, nullable, placeholder, min, title)
    }

    public static let COLUMNS: JList<Column> = {
        let l = JList<Column>()
        l.add(col("sku", "SKU", Kind.TEXT, 8.0))
        l.add(col("name", "Description", Kind.TEXT, 12.0))
        l.add(col("quantity", "Qty", Kind.INT, 4.5, false, nil, 1.0, nil))
        l.add(col("length_cm", "Length", Kind.LENGTH, 5.5))
        l.add(col("width_cm", "Width", Kind.LENGTH, 5.5))
        l.add(col("height_cm", "Height", Kind.LENGTH, 5.5))
        l.add(col("weight_kg", "Weight", Kind.WEIGHT, 6.0, true, "unknown", nil, "Weight of one unit. Leave empty when it is not known."))
        l.add(col("freight_type", "Type", Kind.TYPE, 7.5))
        l.add(col("rotation", "Rotation", Kind.ROTATION, 8.0))
        l.add(col("stackable", "Stackable", Kind.BOOL, 5.0, false, nil, nil, "Off: nothing is placed on it"))
        l.add(col("floor_only", "Floor only", Kind.BOOL, 5.0))
        l.add(col("fragile", "Fragile", Kind.BOOL, 4.5))
        l.add(col("max_stack", "Max stack", Kind.INT, 5.5, true, "no limit", 1.0, "Highest stack in layers, counting this unit"))
        l.add(col("max_load_kg", "Max load", Kind.WEIGHT, 6.0, true, "no limit", nil, "Weight it carries on top"))
        l.add(col("priority", "Priority", Kind.INT, 5.0, false, nil, nil, "Higher loads first when not everything fits"))
        l.add(col("delivery_stop", "Stop", Kind.INT, 4.5, true, "–", 1.0, "Delivery stop. 1 = first delivery"))
        l.add(col("destination", "Destination", Kind.TEXT, 9.0))
        l.add(col("order_number", "Order", Kind.TEXT, 8.0))
        l.add(col("category", "Category", Kind.TEXT, 8.0))
        return l
    }()

    /** Width of the column with the status icon, before the others. */
    public static let STATUS_WIDTH: Double = 36
    /** Width of the column with the remove button, after the others. */
    public static let REMOVE_WIDTH: Double = 40

    /** The columns as tracks of the table: the status icon, every column, the remove button. */
    public static func template() throws -> JList<Tracks.Track> {
        let out = JList<Tracks.Track>()
        out.add(try Tracks.px(STATUS_WIDTH))
        for c in COLUMNS {
            out.add(try Tracks.px(c.width))
        }
        out.add(try Tracks.px(REMOVE_WIDTH))
        return out
    }

    public static func column(_ key: String) -> Column? {
        for c in COLUMNS {
            if c.key == key {
                return c
            }
        }
        return nil
    }

    /** A filter of the table: its key and the words of its choice. */
    public final class FilterOption {
        public let key: String
        public let label: String

        public init(_ key: String, _ label: String) {
            self.key = key
            self.label = label
        }
    }

    public static let FILTERS: JList<FilterOption> = JList<FilterOption>.of(
        FilterOption("all", "All freight"),
        FilterOption("attention", "Needs attention"),
        FilterOption("errors", "Has an error"),
        FilterOption("no_weight", "Missing weight"),
        FilterOption("not_stackable", "Not stackable"),
        FilterOption("fragile", "Fragile"),
        FilterOption("floor_only", "Floor only"))

    /** A stored value as text: a whole number without a fraction, a flag as true or false. */
    public static func text(_ v: Any?) throws -> String {
        guard let x = jValue(v) else {
            return ""
        }
        if Py.isNumber(x) {
            return Js.str(try Py.f(x))
        }
        return jStr(x as Any?)
    }

    /** What a cell shows for a record, in the units chosen. A size of 0 is an empty cell. */
    public static func show(_ line: PyDict, _ col: Column, _ lengthUnit: String, _ weightUnit: String) throws -> String {
        guard let v = jValue(line.get(col.key)) else {
            return ""
        }
        if col.kind == Kind.LENGTH {
            let cm: Double? = Docs.num(v)
            guard let size = cm, size > 0 else {
                return ""
            }
            return try Units.lengthInput(size, lengthUnit)
        }
        if col.kind == Kind.WEIGHT {
            let kg: Double? = Docs.num(v)
            return try Units.weightInput(kg, weightUnit)
        }
        return try text(v)
    }

    /** The words of a header: lengths and weights carry their unit. */
    public static func headerText(_ col: Column, _ lengthUnit: String, _ weightUnit: String) -> String {
        if col.kind == Kind.LENGTH {
            return col.label + " (" + lengthUnit + ")"
        }
        if col.kind == Kind.WEIGHT {
            return col.label + " (" + weightUnit + ")"
        }
        return col.label
    }

    /** What the tooltip of a cell says when what was typed is refused. */
    public static func refusal(_ col: Column) -> String {
        return col.key == "weight_kg" ? "Enter a weight above 0, or leave it empty when it is not known" : "Not a valid value"
    }

    /** What leaving a cell does. */
    public enum Outcome {
        /** Nothing was changed. */
        case SAME
        /** The record gets a new value. */
        case STORE
        /** The cell cannot be empty: it shows the stored value again. */
        case RESTORE
        /** What was typed is not a value for this column: it is marked and nothing is stored. */
        case REFUSED
    }

    /** The outcome of leaving a cell and, for `Outcome.STORE`, the value to store (metric; null for "not set"). */
    public final class Edit {
        public let outcome: Outcome
        public let value: Any?

        public init(_ outcome: Outcome, _ value: Any?) {
            self.outcome = outcome
            self.value = value
        }
    }

    /**
     * What leaving a cell with this text does. `stored` is the text the cell shows for
     * the stored value. Numbers are read in the units chosen and stored in centimetres and
     * kilograms; a whole-number column takes whole numbers only; a weight of one unit of 0 is
     * refused, because an unknown weight is an empty cell.
     */
    public static func edit(_ col: Column, _ text: String, _ stored: String, _ lengthUnit: String, _ weightUnit: String) throws -> Edit {
        let raw: String = Js.trim(text)
        if raw == stored {
            return Edit(Outcome.SAME, nil)
        }
        if col.kind == Kind.TEXT {
            return Edit(Outcome.STORE, raw)
        }
        if raw.isEmpty {
            return col.nullable ? Edit(Outcome.STORE, nil) : Edit(Outcome.RESTORE, nil)
        }
        let parsed: Double? = Units.parseNumber(raw)
        let whole: Bool = col.kind == Kind.INT
        guard let n = parsed else {
            return Edit(Outcome.REFUSED, nil)
        }
        if refused(col, n) {
            return Edit(Outcome.REFUSED, nil)
        }
        if col.kind == Kind.LENGTH {
            let cm: Double = try Units.toCm(n, lengthUnit)
            return Edit(Outcome.STORE, cm)
        }
        if col.kind == Kind.WEIGHT {
            let kg: Double = try Units.toKg(n, weightUnit)
            return Edit(Outcome.STORE, kg)
        }
        if whole && abs(n) < 9.0e15 {
            return Edit(Outcome.STORE, jLong(n))
        }
        return Edit(Outcome.STORE, n)
    }

    // PORT: helper. The long condition of `edit`, taken apart.
    private static func refused(_ col: Column, _ n: Double) -> Bool {
        if col.kind == Kind.INT {
            let isWhole: Bool = Js.isInteger(n)
            if !isWhole {
                return true
            }
        }
        if let least = col.min, n < least {
            return true
        }
        if col.kind == Kind.LENGTH && n <= 0 {
            return true
        }
        if col.kind == Kind.WEIGHT && n < 0 {
            return true
        }
        return col.key == "weight_kg" && n == 0
    }
}
