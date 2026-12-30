import Foundation

// PORT: helper. Swift holds two texts for equal that look the same (an accent apart or not); Java
// compares them unit by unit. Where that decides something (column names, pallet labels, bar codes,
// duplicates) a text is a key through this type, which compares the bytes.
private struct ExactText: Hashable {
    let text: String

    init(_ text: String) {
        self.text = text
    }

    static func == (a: ExactText, b: ExactText) -> Bool {
        return a.text.utf8.elementsEqual(b.text.utf8)
    }

    func hash(into hasher: inout Hasher) {
        for b in text.utf8 {
            hasher.combine(b)
        }
    }
}

// PORT: helper. Java's `texts.contains(text)` and `a.equals(b)`, unit by unit (see `ExactText`).
private func holdsExactly(_ texts: JList<String>, _ text: String) -> Bool {
    for t in texts {
        if t.utf8.elementsEqual(text.utf8) {
            return true
        }
    }
    return false
}

private func sameText(_ a: String, _ b: String) -> Bool {
    return a.utf8.elementsEqual(b.utf8)
}

// PORT: helper. A `List<Object>` as the key of a map: its values written out one after the other,
// each with its kind and its length, so that two lists have the same key only when Java's
// `List.equals` holds them for equal (the whole number 1 is not the float 1.0).
private func listKey(_ list: PyList) -> ExactText {
    var out: String = ""
    for item in list {
        let v: Any? = jValue(item)
        var kind: String = "o"
        var text: String = ""
        if v == nil {
            kind = "n"
        } else if let s = v as? String {
            kind = "s"
            text = s
        } else if let b = v as? Bool {
            kind = "b"
            text = b ? "1" : "0"
        } else if let i = v as? Int {
            kind = "i"
            text = String(i)
        } else if let d = v as? Double {
            kind = "d"
            text = String(d.bitPattern)
        } else {
            text = jStr(v)
        }
        out += kind + String(text.utf8.count) + ":"
        out += text
    }
    return ExactText(out)
}

/**
 * Freight import from Excel (.xlsx, .xlsm, .xls) and CSV files.
 *
 * Table reading, header matching and number parsing (the alias lists and the number parser
 * are the engine's own, from `CsvIo`), with the desktop application's extra columns,
 * legacy `.xls` support, cell corrections, and one strict rule:
 *
 * a unit of measure is never guessed. It is taken from a column header that names it
 * ("Length (in)", "weight_kg") or chosen by the user. Until then no size or weight is read.
 *
 * Nothing is filled in either: a missing dimension is an error on that row, and a missing
 * weight stays unknown (it is never read as 0).
 */
public enum Importer {

    public static let LENGTH_TO_CM: JMap<String, Double> = numbersOf(JList<String>.of("in", "ft", "cm", "mm", "m"),
            JList<Double>.of(2.54, 30.48, 1.0, 0.1, 100.0))
    public static let WEIGHT_TO_KG: JMap<String, Double> = numbersOf(JList<String>.of("lb", "kg"),
            JList<Double>.of(0.45359237, 1.0))
    public static let MAX_ROWS: Int = 20000
    public static let MAX_ROWS_SHOWN: Int = 2000
    public static let MAX_ISSUES: Int = 500
    public static let MAX_FILE_BYTES: Int = 60 * 1024 * 1024
    public static let MAX_UNZIPPED: Int = 300 * 1024 * 1024

    // PORT: Java's `ordered(Object...)`, which takes keys and values of any kind in turn, is three
    // functions here: for texts, for numbers and for lists of texts.
    private static func ordered(_ kv: String...) -> JMap<String, String> {
        let m = JMap<String, String>()
        var i = 0
        while i + 1 < kv.count {
            m.put(kv[i], kv[i + 1])
            i += 2
        }
        return m
    }

    private static func numbersOf(_ keys: JList<String>, _ values: JList<Double>) -> JMap<String, Double> {
        let m = JMap<String, Double>()
        for i in 0..<keys.size() {
            m.put(keys.get(i), values.get(i))
        }
        return m
    }

    /** Each list begins with its key. */
    private static func wordsOf(_ lists: JList<String>...) -> JMap<String, JList<String>> {
        let m = JMap<String, JList<String>>()
        for l in lists {
            m.put(l.get(0), l)
        }
        return m
    }

    private static func field(_ key: String, _ label: String, _ required: Bool, _ group: String) -> PyDict {
        return Py.dict("key", key, "label", label, "required", required, "group", group)
    }

    public static let FIELDS: PyList = {
        let f = PyList()
        f.add(field("sku", "SKU / item ID", false, "Identity"))
        f.add(field("name", "Product name", false, "Identity"))
        f.add(field("description", "Product description", false, "Identity"))
        f.add(field("quantity", "Quantity", false, "Size and weight"))
        f.add(field("length", "Length", true, "Size and weight"))
        f.add(field("width", "Width", true, "Size and weight"))
        f.add(field("height", "Height", true, "Size and weight"))
        f.add(field("size", "Size in one column (W 33 x D 24 x H 34.5 in)", false, "Size and weight"))
        f.add(field("weight", "Weight per unit", false, "Size and weight"))
        f.add(field("stackable", "Stackable (yes/no)", false, "Stacking"))
        f.add(field("max_load", "Maximum stacking weight (carried on top)", false, "Stacking"))
        f.add(field("max_stack", "Maximum stacking layers", false, "Stacking"))
        f.add(field("max_stack_height", "Maximum stacking height", false, "Stacking"))
        f.add(field("fragile", "Fragile (yes/no)", false, "Stacking"))
        f.add(field("floor_only", "Floor only (yes/no)", false, "Stacking"))
        f.add(field("upright", "Upright only (yes/no)", false, "Orientation"))
        f.add(field("rotation", "Allowed rotations (any / upright / fixed)", false, "Orientation"))
        f.add(field("freight_type", "Freight type", false, "Other"))
        f.add(field("category", "Product category", false, "Other"))
        f.add(field("destination", "Destination", false, "Other"))
        f.add(field("stop", "Delivery stop", false, "Other"))
        f.add(field("priority", "Priority", false, "Other"))
        f.add(field("order_number", "Order number", false, "Other"))
        f.add(field("handling", "Handling restrictions", false, "Other"))
        f.add(field("order_line", "Order line number", false, "Packing and pallets"))
        f.add(field("qty_packed", "Quantity packed", false, "Packing and pallets"))
        f.add(field("qty_remaining", "Quantity remaining (not packed yet)", false, "Packing and pallets"))
        f.add(field("packing_status", "Packing status (Packed / In Packing)", false, "Packing and pallets"))
        f.add(field("pallet_label", "Pallet label", false, "Packing and pallets"))
        f.add(field("pallet_barcode", "Pallet barcode", false, "Packing and pallets"))
        f.add(field("pallet_status", "Pallet status (complete / open)", false, "Packing and pallets"))
        return f
    }()
    public static let FIELD_KEYS: JList<String> = {
        let keys = JList<String>()
        for f in FIELDS {
            if let d = f as? PyDict, let key = d.get("key") as? String {
                keys.add(key)
            }
        }
        return keys
    }()
    public static let LENGTH_FIELDS: JList<String> = JList<String>.of("length", "width", "height", "max_stack_height")
    public static let WEIGHT_FIELDS: JList<String> = JList<String>.of("weight", "max_load")

    private static func with(_ engineKey: String, _ more: String...) -> JList<String> {
        let out = JList<String>()
        if let known = CsvIo.ALIASES.get(engineKey) {
            out.addAll(known)
        }
        out.addAll(more)
        return out
    }

    static let ALIAS_TABLE: JMap<String, JList<String>> = {
        let a = JMap<String, JList<String>>()
        a.put("sku", with("item_id", "sku number", "sku no", "item code", "product code", "material", "article",
                "store sku", "item sku", "product sku", "sku #", "stock number"))
        a.put("name", with("name"))
        a.put("description", JList<String>.of("description", "desc", "product description", "item description",
                "details", "notes"))
        a.put("quantity", with("quantity", "quantity ordered", "qty ordered", "cases", "cartons", "no of units",
                "number of units", "unit count"))
        a.put("length", with("length", "long", "length each", "unit length"))
        a.put("width", with("width", "wide", "unit width", "breadth"))
        a.put("height", with("height", "high", "unit height", "tall"))
        a.put("size", JList<String>.of("size", "dimensions", "dimension", "dims", "measurements", "l x w x h", "lxwxh",
                "w x d x h", "wxdxh", "w x l x h", "size l x w x h", "size w x d x h", "dimensions l x w x h",
                "dimensions w x d x h", "product size", "item size", "package size"))
        a.put("weight", with("weight", "gross weight", "weight each", "wt", "unit wt"))
        a.put("stackable", with("stackable", "can stack", "stacking allowed", "stackable?"))
        a.put("max_load", with("max_load", "max stacking weight", "maximum stacking weight", "max weight on top",
                "max top weight", "stacking weight", "max top load"))
        a.put("max_stack", with("max_stack", "max stacking layers", "maximum stacking layers", "max layers", "layers",
                "stack layers", "max stack layers", "tiers", "max stack high"))
        a.put("max_stack_height", JList<String>.of("max stack height", "maximum stack height",
                "max stacking height limit", "stack height limit", "max height stacked"))
        a.put("fragile", with("fragile", "fragile?", "is fragile"))
        a.put("floor_only", JList<String>.of("floor only", "floor", "floor loaded", "floor load only", "bottom only",
                "no stacking on others", "must be on floor"))
        a.put("upright", JList<String>.of("upright", "upright only", "this side up", "keep upright", "do not tip",
                "do not lay down"))
        a.put("rotation", with("rotation", "allowed rotations", "allowed rotation", "rotations",
                "allowed orientations", "rotatable", "can rotate", "rotate"))
        a.put("freight_type", JList<String>.of("type", "freight type", "freight_type", "shape", "packaging",
                "package type", "unit type", "handling unit"))
        a.put("category", JList<String>.of("category", "product category", "class", "commodity", "product group",
                "product type", "family"))
        a.put("destination", with("destination", "city", "deliver to", "store", "customer"))
        a.put("stop", with("stop", "stop no", "route stop", "sequence"))
        a.put("priority", with("priority"))
        a.put("order_number", JList<String>.of("order", "order number", "order_number", "order no", "order #", "po",
                "po number", "po #", "sales order", "shipment", "shipment number"))
        a.put("handling", JList<String>.of("handling", "special handling", "handling instructions",
                "handling restrictions", "instructions", "remarks", "restrictions", "handling restriction"))
        a.put("order_line", JList<String>.of("order line", "order line number", "order line no", "order line #", "line",
                "line number", "line no", "line #", "line item", "po line", "so line"))
        a.put("qty_packed", JList<String>.of("quantity packed", "qty packed", "packed qty", "packed quantity",
                "boxes packed", "packed boxes", "quantity picked", "qty picked", "picked qty", "picked quantity",
                "packed units"))
        a.put("qty_remaining", JList<String>.of("quantity remaining", "qty remaining", "remaining qty",
                "remaining quantity", "remaining", "open qty", "open quantity", "qty open", "qty to pack", "to pack",
                "outstanding", "balance"))
        a.put("packing_status", JList<String>.of("packing status", "pack status", "packed status", "status",
                "order status", "line status", "packing state"))
        a.put("pallet_label", JList<String>.of("pallet", "pallet label", "pallet id", "pallet number", "pallet no",
                "pallet #", "pallet name", "plt", "plt id", "lpn", "license plate", "pallet lpn", "handling unit id",
                "hu id", "pallet tag"))
        a.put("pallet_barcode", JList<String>.of("pallet barcode", "barcode", "pallet sscc", "sscc", "pallet bar code"))
        a.put("pallet_status", JList<String>.of("pallet status", "pallet state", "pallet complete", "pallet completed",
                "pallet closed", "pallet packed", "pallet ready"))
        // "stack height" is ambiguous in the engine's alias list (layers); keep the layer meaning there
        let layers = JList<String>()
        let heights: JList<String> = a.getOrDefault("max_stack_height", JList<String>())
        for alias in a.getOrDefault("max_stack", JList<String>()) {
            if !heights.contains(alias) {
                layers.add(alias)
            }
        }
        a.put("max_stack", layers)
        return a
    }()

    static let TYPE_WORDS: JMap<String, String> = ordered(
            "carton", "carton", "box", "carton", "case", "carton", "standard", "carton", "cartons", "carton",
            "boxes", "carton",
            "pallet", "pallet", "skid", "pallet", "pallets", "pallet", "plt", "pallet",
            "crate", "crate", "crates", "crate",
            "long", "long", "pipe", "long", "tube", "long", "lumber", "long", "bundle", "long",
            "appliance", "appliance", "appliances", "appliance",
            "furniture", "furniture",
            "irregular", "irregular", "roll", "irregular", "odd", "irregular", "other", "irregular")
    static let ROTATION_WORDS: JMap<String, String> = ordered(
            "any", "any", "free", "any", "all", "any", "yes", "any", "y", "any", "true", "any", "all sides", "any",
            "any side up", "any", "6", "any",
            "upright", "upright", "this side up", "upright", "up", "upright", "no", "upright", "n", "upright",
            "false", "upright", "horizontal", "upright", "horizontal only", "upright", "spin", "upright",
            "turn on floor", "upright", "2", "upright",
            "fixed", "fixed", "none", "fixed", "do not turn", "fixed", "no rotation", "fixed", "locked", "fixed",
            "1", "fixed")
    static let PACKED_WORDS: JSet<String> = JSet<String>.of("packed", "complete", "completed", "done", "closed",
            "finished", "ready", "full", "fully packed", "yes", "y", "true", "1")
    static let PACKING_WORDS: JSet<String> = JSet<String>.of("in packing", "packing", "in progress", "open", "partial",
            "partially packed", "picking", "in picking", "not packed", "pending", "not started", "new", "no", "n",
            "false", "0", "in pack")
    static let LENGTH_WORDS: JMap<String, JList<String>> = wordsOf(
            JList<String>.of("in", "inch", "inches", "\""), JList<String>.of("ft", "feet", "foot", "'"),
            JList<String>.of("cm", "centimeter", "centimeters", "centimetre", "centimetres"),
            JList<String>.of("mm", "millimeter", "millimeters", "millimetre", "millimetres"),
            JList<String>.of("m", "meter", "meters", "metre", "metres"))
    static let WEIGHT_WORDS: JMap<String, JList<String>> = wordsOf(
            JList<String>.of("lb", "lbs", "pound", "pounds"),
            JList<String>.of("kg", "kgs", "kilogram", "kilograms", "kilo", "kilos"))

    static let SIZE_LABELS: JMap<String, String> = ordered("w", "width", "width", "width", "wide", "width",
            "d", "depth", "depth", "depth", "deep", "depth", "l", "length", "length", "length", "long", "length",
            "h", "height", "height", "height", "high", "height", "tall", "height")
    static let SIZE_UNITS: JMap<String, String> = ordered("in", "in", "in.", "in", "inch", "in", "inches", "in",
            "\"", "in", "ft", "ft", "ft.", "ft", "feet", "ft", "foot", "ft", "cm", "cm", "mm", "mm", "m", "m")

    private static let WS: String = "[" + ImporterText.WS + "]"
    private static let NOTE: JPattern = JPattern.compile("\\(([^)]*)\\)")
    private static let TIMES: JPattern = JPattern.compile(
            WS + "*[xX\u{d7}*]" + WS + "*|" + WS + "+[bB][yY]" + WS + "+")
    private static let SIZE_PART: JPattern = JPattern.compile(
            "^([A-Za-z .]*?)" + WS + "*(-?\\p{Nd}+(?:[.,]\\p{Nd}+)?)" + WS + "*([^\\n]*)\\z")

    /**
     * Read a size written in one cell: `W 33 x D 24 x H 34.5 in`, `48 x 40 x 50`,
     * `L 4.63 x W 2.5 x H 2.5 in (est.)`.
     *
     * Returns `{"dims": [length, width, height] | null, "unit": unit named in the cell | null,
     * "note": remark in the cell, "problem": why it is not a full size}`, the numbers in
     * the cell's own unit. With labels: the height is H, the longer of the other two is the
     * length; three labels without a height (W, D, L) lie flat with the depth as height.
     * Without labels the three numbers are length, width, height in the order written.
     * A size with fewer than three usable dimensions gives no dimensions: none is guessed.
     */
    public static func parseSize(_ text: String?) throws -> PyDict {
        let out: PyDict = Py.dict("dims", nil, "unit", nil, "note", "", "problem", "")
        let raw: String = ImporterText.strip(text ?? "")
        if raw.isEmpty {
            out.put("problem", "is missing")
            return out
        }
        let notes = JList<String>()
        let nm: JMatcher = NOTE.matcher(raw)
        while nm.find() {
            let n: String = ImporterText.strip(nm.group(1) ?? "")
            if !n.isEmpty {
                notes.add(n)
            }
        }
        let body: String = ImporterText.strip(NOTE.matcher(raw).replaceAll(" "))
        let parts = JList<String>()
        let tm: JMatcher = TIMES.matcher(body)
        var from = 0
        while tm.find() {
            parts.add(body.jSubstring(from, tm.start()))
            from = tm.end()
        }
        parts.add(body.jSubstring(from))
        let found = JMap<String, Double>()
        let plain = JList<Double>()
        let unknown = JList<String>()
        for piece in parts {
            let part: String = ImporterText.strip(piece)
            if part.isEmpty {
                continue
            }
            let m: JMatcher = SIZE_PART.matcher(part)
            if !m.find() {
                unknown.add(part)
                continue
            }
            let label: String = ImporterText.lower(ImporterText.strip(m.group(1) ?? "", " ."))
            let digits: String = ImporterText.asciiDigits(m.group(2) ?? "").jReplace(",", ".")
            let number: Double = try jParseDouble(digits)
            var rest: String = ImporterText.strip(m.group(3) ?? "")
            if !rest.isEmpty {
                let words: JList<String> = ImporterText.words(rest)
                let word: String = ImporterText.lower(try words.getChecked(0))
                var unit: String? = SIZE_UNITS.get(word)
                if unit == nil {
                    unit = SIZE_UNITS.get(ImporterText.stripEnd(word, "."))
                }
                if let u = unit {
                    if let named = out.get("unit") as? String, named != u {
                        out.put("problem", "names more than one unit")
                        return out
                    }
                    out.put("unit", u)
                    rest = jJoin(" ", words.subList(1, words.size()))
                }
                if !rest.isEmpty {
                    notes.add(rest)
                }
            }
            if number <= 0 {
                unknown.add(part)
            } else if label.isEmpty {
                plain.add(number)
            } else if let side = SIZE_LABELS.get(label), !found.containsKey(side) {
                found.put(side, number)
            } else {
                unknown.add(part)
            }
        }
        out.put("note", jJoin("; ", notes))
        if found.size() >= 3 && plain.isEmpty() {
            if let height = found.get("height") {
                let others = JList<Double>()
                for e in found.entrySet() {
                    if e.key != "height" && others.size() < 2 {
                        others.add(e.value)
                    }
                }
                let a: Double = try others.getChecked(0)
                let b: Double = try others.getChecked(1)
                let longer: Double = b > a ? b : a
                let shorter: Double = b < a ? b : a
                out.put("dims", Py.listOf(longer, shorter, height))
            } else {
                out.put("dims", Py.listOf(found.get("length"), found.get("width"), found.get("depth")))
            }
        } else if plain.size() == 3 && found.isEmpty() && unknown.isEmpty() {
            out.put("dims", Py.listOf(plain.get(0), plain.get(1), plain.get(2)))
        } else {
            let have: Int = found.size() + plain.size()
            var problem: String = "has no recognisable dimensions"
            if have != 0 {
                problem = "has " + String(have) + " of 3 dimensions"
            }
            if !unknown.isEmpty() {
                problem += " (not understood: " + ImporterText.head(jJoin(", ", unknown), 60) + ")"
            }
            out.put("problem", problem)
        }
        return out
    }

    /** The file itself could not be read. The message is for the user. */
    public final class ImportFailure: IllegalArgumentException {
    }

    // ------------------------------------------------------------------------- reading files
    /**
     * One sheet as a table: the column names, the data rows (every row as long as the column
     * list) and the spreadsheet row number of each data row. A sheet that cannot be used has
     * `failure` instead, and the other three are empty.
     */
    // PORT: the three lists are null in Java when there is a failure; here they are empty.
    public final class Table {
        public let columns: JList<String>
        public let rows: JList<JList<String>>
        public let numbers: JList<Int>
        public let failure: ImportFailure?

        init(_ columns: JList<String>, _ rows: JList<JList<String>>, _ numbers: JList<Int>) {
            self.columns = columns
            self.rows = rows
            self.numbers = numbers
            self.failure = nil
        }

        init(_ failure: ImportFailure) {
            self.columns = JList<String>()
            self.rows = JList<JList<String>>()
            self.numbers = JList<Int>()
            self.failure = failure
        }

        public func ok() -> Bool {
            return failure == nil
        }
    }

    /**
     * Collects the rows of a sheet and makes the table. The first row that is not empty holds the
     * column names; empty rows are skipped without shifting numbers.
     */
    final class TableBuilder {
        private let numbers = JList<Int>()
        private let cells = JList<JList<String>>()
        private var count: Int = 0

        init() {
        }

        func add(_ number: Int, _ row: JList<String>) {
            // PORT: called `any` in Java, which is a word of the language in Swift.
            var filled = false
            for c in row {
                if !c.isEmpty {
                    filled = true
                    break
                }
            }
            if !filled {
                return
            }
            count += 1
            if count <= Importer.MAX_ROWS + 2 {              // rows past the limit are only counted
                numbers.add(number)
                cells.add(row)
            }
        }

        func table() throws -> Table {
            if count == 0 {
                throw ImportFailure("The sheet is empty.")
            }
            let header = JList<String>(cells.get(0))
            while !header.isEmpty() && header.get(header.size() - 1).isEmpty {
                header.removeAt(header.size() - 1)
            }
            if header.isEmpty() {
                throw ImportFailure("The first row must contain the column names.")
            }
            let columns = JList<String>()
            // PORT: names that differ only in how an accent is written are two names, as in Java
            let seen = JMap<ExactText, Int>()
            for i in 0..<header.size() {
                let h: String = header.get(i)
                let label: String = !h.isEmpty ? h : "Column " + String(i + 1)
                let n: Int = seen.merge(ExactText(label), 1) { a, b in a + b }
                columns.add(n == 1 ? label : label + " (" + String(n) + ")")
            }
            if count - 1 > Importer.MAX_ROWS {
                throw ImportFailure("The sheet has more than " + Py.grouped(Importer.MAX_ROWS) + " rows. Split it into "
                        + "smaller files.")
            }
            let data = JList<JList<String>>()
            let rowNumbers = JList<Int>()
            let width: Int = columns.size()
            for i in 1..<Swift.max(1, cells.size()) {
                let row: JList<String> = cells.get(i)
                let fitted = JList<String>()
                for c in 0..<width {
                    fitted.add(c < row.size() ? row.get(c) : "")
                }
                data.add(fitted)
                rowNumbers.add(numbers.get(i))
            }
            return Table(columns, data, rowNumbers)
        }

        /** The table, or the reason the sheet cannot be used. */
        func finish() throws -> Table {
            do {
                return try table()
            } catch let e as ImportFailure {
                return Table(e)
            }
        }
    }

    private static func readCsv(_ data: [UInt8]) throws -> JMap<String, Table> {
        guard let text = ImporterCsv.decode(data), text.jIndexOf(UInt16(0)) < 0 else {
            throw ImportFailure("The file is not readable text. Save it as CSV (UTF-8) or as .xlsx.")
        }
        if ImporterText.isBlank(text) {
            throw ImportFailure("The file is empty.")
        }
        let sniffed: ImporterCsv.Dialect? = try ImporterCsv.sniff(ImporterText.head(text, 8192), ",;\t|")
        let dialect: ImporterCsv.Dialect = sniffed ?? ImporterCsv.Dialect.EXCEL
        let reader = ImporterCsv.Reader(text, dialect)
        let builder = TableBuilder()
        var n = 0
        while let row = try reader.nextRow() {
            n += 1
            let cells = JList<String>()
            for c in row {
                cells.add(ImporterText.strip(c))
            }
            builder.add(n, cells)
        }
        let out = JMap<String, Table>()
        out.put("", try builder.table())
        return out
    }

    private static func endsWith(_ name: String, _ endings: String...) -> Bool {
        for e in endings {
            if name.jEndsWith(e) {
                return true
            }
        }
        return false
    }

    // PORT: the sheets are kept by their names in Swift's way of comparing texts. Two sheets whose
    // names differ only in how an accent is written would be one here (in Java two); a spreadsheet
    // program does not make such a workbook.
    /** {sheet name: table, or why the sheet cannot be used}. CSV has one sheet named "". */
    public static func readFile(_ filename: String?, _ data: [UInt8]) throws -> JMap<String, Table> {
        if data.count > MAX_FILE_BYTES {
            throw ImportFailure("The file is larger than 60 MB.")
        }
        if data.count == 0 {
            throw ImportFailure("The file is empty.")
        }
        let name: String = ImporterText.lower(filename ?? "")
        let zip: Bool = data.count >= 2 && data[0] == 80 && data[1] == 75            // 'P', 'K'
        if endsWith(name, ".xlsx", ".xlsm") || (zip && !endsWith(name, ".csv")) {
            return try ImporterXlsx.read(data)
        }
        if endsWith(name, ".xls") {
            return try ImporterXls.read(data)
        }
        if try ImporterXls.isCompoundDocument(data) {
            return try ImporterXls.read(data)
        }
        if endsWith(name, ".csv", ".txt", ".tsv") || name.isEmpty {
            return try readCsv(data)
        }
        throw ImportFailure("Unsupported file type. Use an Excel workbook (.xlsx, .xls) or a CSV file.")
    }

    // ------------------------------------------------------------------- headers and units
    private static let SEPARATORS: JPattern = JPattern.compile("[_\\-/]+")
    private static let BRACKETED: JPattern = JPattern.compile("\\([^\\n]*?\\)|\\[[^\\n]*?\\]")
    private static let UNIT_WORD: JPattern = JPattern.compile("(?<![" + ImporterText.WORD + "])"
            + "(?:cm|mm|in|inch|inches|ft|feet|kg|kgs|lb|lbs|pounds|m)(?![" + ImporterText.WORD + "])")
    private static let PUNCTUATION: JPattern = JPattern.compile("[()\\[\\].,:]")

    static func norm(_ header: String?) -> String {
        let h: String = ImporterText.lower(ImporterText.strip(header ?? ""))
        return ImporterText.collapse(SEPARATORS.matcher(h).replaceAll(" "))
    }

    static func stripUnit(_ header: String) -> String {
        var h: String = BRACKETED.matcher(header).replaceAll(" ")
        h = UNIT_WORD.matcher(h).replaceAll(" ")
        return ImporterText.strip(ImporterText.collapse(h), " .:#")
    }

    /** Match columns to fields by name. Each column is used once; exact names win. */
    public static func suggestMapping(_ columns: JList<String>) -> JMap<String, String?> {
        // PORT: the columns are told apart as Java does it (`ExactText`)
        let normalized = JMap<ExactText, String>()
        for c in columns {
            normalized.put(ExactText(c), norm(c))
        }
        let stripped = JMap<ExactText, String>()
        for e in normalized.entrySet() {
            stripped.put(e.key, stripUnit(e.value))
        }
        let mapping = JMap<String, String?>()
        for k in FIELD_KEYS {
            mapping.put(k, nil)
        }
        let used = JSet<ExactText>()
        for exact in JList<Bool>.of(true, false) {
            for key in FIELD_KEYS {
                if columnOf(mapping, key) != nil {
                    continue
                }
                let aliases = JList<String>(ALIAS_TABLE.getOrDefault(key, JList<String>()))
                aliases.add(key.jReplace("_", " "))
                for col in columns {
                    let c = ExactText(col)
                    if used.contains(c) {
                        continue
                    }
                    let name: String? = exact ? normalized.get(c) : stripped.get(c)
                    if let n = name, aliases.contains(n) {
                        mapping.put(key, col)
                        used.add(c)
                        break
                    }
                }
            }
        }
        return mapping
    }

    // PORT: helper. The column a field is matched to; nil when there is none or its name is empty.
    fileprivate static func columnOf(_ mapping: JMap<String, String?>, _ key: String) -> String? {
        guard let held = mapping.get(key), let col = held, !col.isEmpty else {
            return nil
        }
        return col
    }

    /** The unit a column header names, e.g. 'Length (in)' or 'weight_kg'. Null if it names none. */
    public static func headerUnit(_ column: String?, _ words: JMap<String, JList<String>>) -> String? {
        guard let c = column, !c.isEmpty else {
            return nil
        }
        let n: String = " " + PUNCTUATION.matcher(norm(c)).replaceAll(" ") + " "
        let found = JList<String>()
        for e in words.entrySet() {
            for w in e.value {
                if n.jContains(" " + w + " ") {
                    found.add(e.key)
                    break
                }
            }
        }
        return found.size() == 1 ? found.get(0) : nil
    }

    // --------------------------------------------------------------------------- the import
    private static let PROBLEM_FIELDS: JMap<String, String> = ordered("length_cm", "length", "width_cm", "width",
            "height_cm", "height", "weight_kg", "weight", "max_load_kg", "max_load",
            "max_stack_height_cm", "max_stack_height", "delivery_stop", "stop")
    private static let SIZE_FIELDS: JList<String> = JList<String>.of("length", "width", "height")

    /** One uploaded file and the choices made for it so far. */
    public final class Import {
        public let token: String
        public let filename: String
        public let sheets: JMap<String, Table>
        public var sheet: String
        /** The column of each field, per sheet. */
        public let mapping: JMap<String, JMap<String, String?>> = JMap<String, JMap<String, String?>>()
        public var lengthUnit: String? = nil
        public var weightUnit: String? = nil
        /** Corrected cells: spreadsheet row number, then field, then the text to read instead. */
        public var overrides: JMap<Int, JMap<String, String>> = JMap<Int, JMap<String, String>>()

        public init(_ filename: String?, _ data: [UInt8]) throws {
            self.token = "imp-" + jRandomHex().jSubstring(0, 12)
            let given: String = filename ?? ""
            self.filename = given.isEmpty ? "freight" : given
            let read: JMap<String, Table> = try Importer.readFile(filename, data)
            self.sheets = read
            var usable: String? = nil
            for e in read.entrySet() {
                if e.value.ok() {
                    usable = e.key
                    break
                }
            }
            guard var first = usable else {
                if let why = read.values().first?.failure {
                    throw why
                }
                throw NoSuchElementException()
            }
            // prefer the first sheet whose headers look like a freight list
            for e in read.entrySet() {
                if e.value.ok() {
                    let m: JMap<String, String?> = Importer.suggestMapping(e.value.columns)
                    if Import.mapped(m, "length") && Import.mapped(m, "width") && Import.mapped(m, "height") {
                        first = e.key
                        break
                    }
                }
            }
            self.sheet = first
        }

        private func currentMapping(_ columns: JList<String>) -> JMap<String, String?> {
            let suggested: JMap<String, String?> = Importer.suggestMapping(columns)
            if let current = mapping.get(sheet) {
                return current
            }
            mapping.put(sheet, suggested)
            return suggested
        }

        /**
         * Takes over the choices of a request: `sheet`, `mapping` ({field: column or
         * null}), `length_unit`, `weight_unit` and `overrides`
         * ({row number: {field: text}}); each only when it is given.
         */
        public func apply(_ opts: PyDict) throws {
            if let wanted = opts.get("sheet") {
                let name: String? = wanted as? String
                if name == nil || !sameText(name ?? "", sheet) {
                    guard let chosen = name, let t = sheets.get(chosen) else {
                        throw ImportFailure("The workbook has no sheet named '" + Py.str(wanted) + "'.")
                    }
                    if let why = t.failure {
                        throw why
                    }
                    sheet = chosen
                    overrides = JMap<Int, JMap<String, String>>()
                }
            }
            let columns: JList<String> = try jNeed(sheets.get(sheet)).columns
            if opts.get("mapping") != nil {
                let current: JMap<String, String?> = currentMapping(columns)
                for e in try Py.map(opts.get("mapping")).entrySet() {
                    let key: String = e.key
                    let col: Any? = jValue(e.value)
                    if !Importer.FIELD_KEYS.contains(key) {
                        throw ImportFailure("'" + key + "' is not a field that can be imported.")
                    }
                    if !Py.truthy(col) {
                        current.put(key, nil)
                        continue
                    }
                    guard let name = col as? String, holdsExactly(columns, name) else {
                        throw ImportFailure("The sheet has no column named '" + Py.str(col) + "'.")
                    }
                    current.put(key, name)
                }
            }
            if let unit = opts.get("length_unit") {
                guard let u = unit as? String, Importer.LENGTH_TO_CM.containsKey(u) else {
                    throw ImportFailure("Unknown length unit '" + Py.str(unit) + "'.")
                }
                lengthUnit = u
            }
            if let unit = opts.get("weight_unit") {
                guard let u = unit as? String, Importer.WEIGHT_TO_KG.containsKey(u) else {
                    throw ImportFailure("Unknown weight unit '" + Py.str(unit) + "'.")
                }
                weightUnit = u
            }
            if opts.get("overrides") != nil {
                overrides = JMap<Int, JMap<String, String>>()
                for e in try Py.map(opts.get("overrides")).entrySet() {
                    guard let n = try ImporterText.wholeNumber(e.key) else {
                        continue
                    }
                    let cells = JMap<String, String>()
                    if let given = jValue(e.value) as? AnyJMap {
                        for k in given.anyKeys() {
                            if let key = k.base as? String, Importer.FIELD_KEYS.contains(key) {
                                let v: Any? = given.anyGet(k)
                                cells.put(key, v == nil ? "" : Py.str(v))
                            }
                        }
                    }
                    overrides.put(n, cells)
                }
            }
        }

        // ------------------------------------------------------------------ reading the rows
        private static func issue(_ row: Int?, _ field: String, _ severity: String, _ message: String) -> PyDict {
            return Py.dict("row", row, "field", field, "severity", severity, "message", message)
        }

        /** One data row while it is read: its cells by field, and what is wrong with them. */
        private final class Reading {
            let mapping: JMap<String, String?>
            let raw: JMap<String, String>
            let errors: PyList = PyList()
            let warnings: PyList = PyList()

            init(_ mapping: JMap<String, String?>, _ raw: JMap<String, String>) {
                self.mapping = mapping
                self.raw = raw
            }

            func text(_ key: String) -> String {
                return raw.get(key) ?? ""
            }

            func fail(_ key: String, _ message: String) {
                let value: String = ImporterText.head(text(key), 80)
                let shown: String? = value.isEmpty ? nil : value
                errors.add(Py.dict("field", key, "column", mapping.get(key), "value", shown, "message", message))
            }

            func warn(_ field: String, _ message: String) {
                warnings.add(Py.dict("field", field, "message", message))
            }

            func number(_ key: String, _ required: Bool, _ positive: Bool, _ minimum: Int?) throws -> Double? {
                let text: String = self.text(key)
                if text.isEmpty {
                    if required {
                        fail(key, "is missing")
                    }
                    return nil
                }
                let v: Double
                do {
                    v = try CsvIo.parseNumber(text)
                } catch is NumberFormatException {
                    fail(key, "'" + ImporterText.head(text, 40) + "' is not a number")
                    return nil
                }
                if positive && v <= 0 {
                    fail(key, "must be greater than 0")
                    return nil
                }
                if let least = minimum, v < Double(least) {
                    fail(key, "cannot be less than " + Py.general(Double(least)))
                    return nil
                }
                return v
            }

            /** A whole number (`Int`, or a big whole number when it does not fit), or null. */
            func whole(_ key: String, _ minimum: Int?) throws -> Any? {
                guard let v = try number(key, false, false, minimum) else {
                    return nil
                }
                if v != jRint(v) {
                    fail(key, "must be a whole number")
                    return nil
                }
                return try Values.whole(v)
            }

            func flag(_ key: String, _ otherwise: Bool) -> Bool {
                let text: String = ImporterText.lower(self.text(key))
                if text.isEmpty {
                    return otherwise
                }
                if CsvIo.TRUE_WORDS.contains(text) {
                    return true
                }
                if CsvIo.FALSE_WORDS.contains(text) {
                    return false
                }
                fail(key, "'" + ImporterText.head(text, 40) + "' is not yes or no")
                return otherwise
            }
        }

        private func rawOf(_ mapping: JMap<String, String?>, _ index: JMap<ExactText, Int>, _ rowNumber: Int,
                _ row: JList<String>) throws -> JMap<String, String> {
            let fixed: JMap<String, String>? = overrides.get(rowNumber)
            let raw = JMap<String, String>()
            for key in mapping.keySet() {
                guard let col = Importer.columnOf(mapping, key) else {
                    continue
                }
                if let cell = fixed?.get(key) {
                    raw.put(key, ImporterText.strip(cell))
                } else {
                    let at: Int = try jNeed(index.get(ExactText(col)))
                    raw.put(key, ImporterText.strip(try row.getChecked(at)))
                }
            }
            return raw
        }

        private static func mapped(_ mapping: JMap<String, String?>, _ key: String) -> Bool {
            return Importer.columnOf(mapping, key) != nil
        }

        // PORT: helper. A size or weight in the program's own unit; null stays null.
        private static func scaled(_ v: Double?, _ factor: Double) -> Any? {
            guard let x = v else {
                return nil
            }
            let r: Double = x * factor
            return r
        }

        // PORT: helper. The units that the headers of some fields name, in the order of their letters.
        private static func namedUnits(_ mapping: JMap<String, String?>, _ fields: JList<String>,
                _ words: JMap<String, JList<String>>) -> JTreeSet<String> {
            let named = JTreeSet<String>({ a, b in Json.compareCodePoints(a, b) })
            for k in fields {
                if let col = Importer.columnOf(mapping, k), let u = Importer.headerUnit(col, words) {
                    named.add(u)
                }
            }
            return named
        }

        // PORT: helper. "packed" or "in packing" for a word, null when it is neither.
        private static func isPackedWord(_ text: String) -> Bool? {
            if Importer.PACKED_WORDS.contains(text) {
                return true
            }
            if Importer.PACKING_WORDS.contains(text) {
                return false
            }
            return nil
        }

        /**
         * Reads the chosen sheet with the choices made so far: the preview of the import. The
         * result also carries the valid freight lines (`_lines`), their row numbers
         * (`_valid_rows`) and whether rows are grouped by order line (`_grouped`);
         * `Importer.publicResult` leaves those out.
         */
        public func analyse() throws -> PyDict {
            let table: Table = try jNeed(sheets.get(sheet))
            let columns: JList<String> = table.columns
            let rows: JList<JList<String>> = table.rows
            let numbers: JList<Int> = table.numbers
            let mapping: JMap<String, String?> = currentMapping(columns)
            let index = JMap<ExactText, Int>()
            for i in 0..<columns.size() {
                index.put(ExactText(columns.get(i)), i)
            }
            let issues = PyList()

            // ---- units: from the user, else from the headers, else not chosen
            let namedL: JTreeSet<String> = Import.namedUnits(mapping, Importer.LENGTH_FIELDS, Importer.LENGTH_WORDS)
            let namedW: JTreeSet<String> = Import.namedUnits(mapping, Importer.WEIGHT_FIELDS, Importer.WEIGHT_WORDS)
            // PORT: a unit that is not chosen is null or empty in Java; both are the empty text here,
            // and become null again where the result shows them (an empty one cannot be chosen).
            var lengthUnitNow: String = lengthUnit ?? ""
            var weightUnitNow: String = weightUnit ?? ""
            let userLength: Bool = !lengthUnitNow.isEmpty
            let userWeight: Bool = !weightUnitNow.isEmpty
            var lengthSource: String? = userLength ? "user" : nil
            var weightSource: String? = userWeight ? "user" : nil
            let firstL: String = namedL.first() ?? ""
            let firstW: String = namedW.first() ?? ""
            if namedL.size() > 1 {
                var message: String = "The size columns name different units (" + jJoin(", ", namedL.items())
                message += "). All sizes of a file must be in one unit: convert the columns in the file, or choose the "
                message += "unit that is right for all of them."
                issues.add(Import.issue(nil, "length", !userLength ? "error" : "warning", message))
            } else if namedL.size() == 1 {
                if !userLength {
                    lengthUnitNow = firstL
                    lengthSource = "header"
                } else if lengthUnitNow != firstL {
                    var message: String = "The column headers say the sizes are in " + firstL
                    message += ", but " + lengthUnitNow + " was chosen. Sizes are read as " + lengthUnitNow + "."
                    issues.add(Import.issue(nil, "length", "warning", message))
                }
            }
            if namedW.size() > 1 {
                let message: String = "The weight columns name different units (" + jJoin(", ", namedW.items()) + ")."
                issues.add(Import.issue(nil, "weight", !userWeight ? "error" : "warning", message))
            } else if namedW.size() == 1 {
                if !userWeight {
                    weightUnitNow = firstW
                    weightSource = "header"
                } else if weightUnitNow != firstW {
                    var message: String = "The column headers say the weights are in " + firstW
                    message += ", but " + weightUnitNow + " was chosen. Weights are read as " + weightUnitNow + "."
                    issues.add(Import.issue(nil, "weight", "warning", message))
                }
            }

            var missingRequired = JList<String>()
            for k in Importer.SIZE_FIELDS {
                if !Import.mapped(mapping, k) {
                    missingRequired.add(k)
                }
            }
            // one combined size column stands in for the three, when they are not all matched
            let useSize: Bool = Import.mapped(mapping, "size") && !missingRequired.isEmpty()
            let sizes = JList<PyDict>()
            if useSize {
                missingRequired = JList<String>()
                let sizeColumn: String = try jNeed(Importer.columnOf(mapping, "size"))
                let col: Int = try jNeed(index.get(ExactText(sizeColumn)))
                let inCells = JTreeSet<String>({ a, b in Json.compareCodePoints(a, b) })
                var without = false
                for n in 0..<rows.size() {
                    var cell: String = try rows.get(n).getChecked(col)
                    if let fixed = overrides.get(numbers.get(n))?.get("size") {
                        cell = fixed
                    }
                    let z: PyDict = try Importer.parseSize(cell)
                    sizes.add(z)
                    if let u = z.get("unit") as? String {
                        inCells.add(u)
                    }
                    if z.get("dims") != nil && z.get("unit") == nil {
                        without = true
                    }
                }
                let noUnit: Bool = lengthUnitNow.isEmpty
                let firstCell: String = inCells.first() ?? ""
                if noUnit && inCells.size() == 1 && !without && !Import.mapped(mapping, "max_stack_height") {
                    lengthUnitNow = firstCell
                    lengthSource = "cells"
                } else if noUnit && !inCells.isEmpty() && !without && inCells.size() > 1 {
                    lengthUnitNow = firstCell                // every cell names its own unit
                    lengthSource = "cells"
                }
            }
            let needs = PyList()
            if !missingRequired.isEmpty() {
                needs.add("mapping")
                for k in missingRequired {
                    let message: String = "No column is matched to " + k + ". Choose the column "
                            + "that holds it, or one column that holds the whole size."
                    issues.add(Import.issue(nil, k, "error", message))
                }
            }
            if lengthUnitNow.isEmpty {
                needs.add("length_unit")
            }
            let weightMapped: Bool = Import.mapped(mapping, "weight") || Import.mapped(mapping, "max_load")
            if weightMapped && weightUnitNow.isEmpty {
                needs.add("weight_unit")
            }

            let outRows = PyList()
            var lines = PyList()
            if !needs.isEmpty() {
                for n in 0..<Swift.min(rows.size(), Importer.MAX_ROWS_SHOWN) {
                    let raw: JMap<String, String> = try rawOf(mapping, index, numbers.get(n), rows.get(n))
                    outRows.add(Py.dict("row", numbers.get(n), "status", "pending", "values", nil,
                            "raw", raw, "errors", PyList(), "warnings", PyList()))
                }
                return try result(columns, mapping, lengthUnitNow, weightUnitNow, lengthSource, weightSource, needs,
                        missingRequired, outRows, rows.size(), issues, PyList(), JList<Int>())
            }

            let kLenFile: Double = try jNeed(Importer.LENGTH_TO_CM.get(lengthUnitNow))
            // PORT: null in Java when no unit is chosen; then no weight column is matched, and it is not used
            let kWt: Double = Importer.WEIGHT_TO_KG.get(weightUnitNow) ?? 0.0
            let grouped: Bool = Import.mapped(mapping, "order_line")
            let firstSeen = JMap<ExactText, Int>()
            let skuRows = JMap<ExactText, Int>()
            let skuDims = JMap<ExactText, JList<Double>>()
            var validRows = JList<Int>()
            for n in 0..<rows.size() {
                let rowNo: Int = numbers.get(n)
                let raw: JMap<String, String> = try rawOf(mapping, index, rowNo, rows.get(n))
                let r = Reading(mapping, raw)

                var kLen: Double = kLenFile
                var length: Double? = nil
                var width: Double? = nil
                var height: Double? = nil
                if useSize {
                    let z: PyDict = sizes.get(n)
                    if z.get("dims") != nil {
                        let dims: PyList = try Py.list(z.get("dims"))
                        length = try Py.fN(dims.getChecked(0))
                        width = try Py.fN(dims.getChecked(1))
                        height = try Py.fN(dims.getChecked(2))
                        if let u = z.get("unit") as? String {
                            kLen = try jNeed(Importer.LENGTH_TO_CM.get(u))           // the unit the cell itself names
                        }
                        let note: String = try Py.s(z.get("note"))
                        if !note.isEmpty {
                            r.warn("size", "The size cell carries a remark: " + ImporterText.head(note, 160))
                        }
                    } else {
                        r.fail("size", try Py.s(z.get("problem")))
                    }
                } else {
                    length = try r.number("length", true, true, nil)
                    width = try r.number("width", true, true, nil)
                    height = try r.number("height", true, true, nil)
                }
                let weight: Double? = try r.number("weight", false, false, 0)
                var quantity: Any? = 1
                if Import.mapped(mapping, "quantity") {
                    quantity = try r.whole("quantity", 0)
                    if r.text("quantity").isEmpty {
                        r.fail("quantity", "is missing")
                    }
                }
                let maxLoad: Double? = try r.number("max_load", false, false, 0)
                let stackHeight: Double? = try r.number("max_stack_height", false, true, nil)

                var freightType: String? = nil
                let typeText: String = ImporterText.lower(r.text("freight_type"))
                if !typeText.isEmpty {
                    freightType = Importer.TYPE_WORDS.get(typeText)
                    if freightType == nil {
                        r.fail("freight_type", "'" + ImporterText.head(typeText, 40) + "' is not a supported freight "
                                + "type (carton, pallet, crate, long, appliance, furniture, irregular)")
                    }
                }
                var rotation: String? = nil
                let rotText: String = ImporterText.lower(r.text("rotation"))
                if !rotText.isEmpty {
                    rotation = Importer.ROTATION_WORDS.get(rotText)
                    if rotation == nil {
                        r.fail("rotation", "'" + ImporterText.head(rotText, 40) + "' is not a rotation rule (any, "
                                + "upright, fixed)")
                    }
                }
                if Import.mapped(mapping, "upright") && r.flag("upright", false) {
                    if rotation == "any" {
                        r.warn("rotation", "Marked upright only and 'any' rotation: it is kept upright.")
                    }
                    if rotation != "fixed" {
                        rotation = "upright"
                    }
                }

                let sku: String = ImporterText.head(r.text("sku"), 64)
                // ---- packing progress and the pallet this row's boxes stand on
                let palletWords: String = ImporterText.strip(ImporterText.collapse(r.text("pallet_label")))
                let palletLabel: String = ImporterText.head(palletWords, 64)
                let statusText: String = ImporterText.lower(ImporterText.strip(r.text("packing_status")))
                var packing: String? = nil
                if !statusText.isEmpty {
                    if let done = Import.isPackedWord(statusText) {
                        packing = done ? "packed" : "in_packing"
                    } else {
                        r.fail("packing_status", "'" + ImporterText.head(statusText, 40) + "' is not a packing status "
                                + "(Packed or In Packing)")
                    }
                }
                var palletComplete: Bool? = nil
                let palletText: String = ImporterText.lower(ImporterText.strip(r.text("pallet_status")))
                if !palletText.isEmpty {
                    palletComplete = Import.isPackedWord(palletText)
                    if palletComplete == nil {
                        r.fail("pallet_status", "'" + ImporterText.head(palletText, 40) + "' is not a pallet status "
                                + "(complete or open)")
                    }
                }
                var packed: Any? = try r.whole("qty_packed", 0)
                let remaining: Any? = try r.whole("qty_remaining", 0)
                if quantity != nil {
                    if try packed != nil && Values.gt(packed, quantity) {
                        r.fail("qty_packed", "is more than the quantity ordered (" + jStr(quantity) + ")")
                        packed = nil
                    } else if packed == nil && remaining != nil {
                        if try Values.gt(remaining, quantity) {
                            r.fail("qty_remaining", "is more than the quantity ordered (" + jStr(quantity) + ")")
                        } else {
                            packed = try Values.sub(quantity, remaining)
                        }
                    } else if packed != nil && remaining != nil {
                        let sum: Any = try Values.add(packed, remaining)
                        if try !Values.eq(sum, quantity) && !grouped {
                            var message: String = "Packed (" + jStr(packed) + ") and remaining (" + jStr(remaining)
                            message += ") do not add up to the quantity (" + jStr(quantity)
                            message += "). The packed quantity is used."
                            r.warn("qty_remaining", message)
                        }
                    }
                    if packed == nil {
                        // no quantity given: the status decides; boxes listed on a pallet label are packed
                        if packing == "packed" || (packing == nil && !palletLabel.isEmpty) {
                            packed = quantity
                        } else {
                            packed = 0
                        }
                    } else if try packing == "packed" && Values.lt(packed, quantity) && !grouped {
                        var message: String = "The status says Packed, but " + jStr(packed) + " of " + jStr(quantity)
                        message += " are packed. The quantities are used: the rest is In Packing."
                        r.warn("packing_status", message)
                    }
                }
                let values = PyDict()
                var name: String = ImporterText.head(r.text("name"), 300)
                if name.isEmpty {
                    name = ImporterText.head(r.text("description"), 300)
                }
                if name.isEmpty {
                    name = sku
                }
                if name.isEmpty {
                    name = "Row " + String(rowNo)
                }
                let shownSku: String = !sku.isEmpty ? sku : "ROW-" + String(rowNo)
                values.put("sku", shownSku)
                values.put("name", name)
                values.put("description", ImporterText.head(r.text("description"), 2000))
                values.put("length_cm", Import.scaled(length, kLen))
                values.put("width_cm", Import.scaled(width, kLen))
                values.put("height_cm", Import.scaled(height, kLen))
                // a weight that is missing, or entered as 0, is not known: it is never stored as 0
                let known: Double? = weight == 0.0 ? nil : weight
                values.put("weight_kg", Import.scaled(known, kWt))
                values.put("quantity", quantity)
                values.put("stackable", r.flag("stackable", true))
                values.put("max_stack", try r.whole("max_stack", 1))
                values.put("max_load_kg", Import.scaled(maxLoad, kWt))
                values.put("max_stack_height_cm", Import.scaled(stackHeight, kLenFile))
                values.put("fragile", r.flag("fragile", false))
                values.put("floor_only", r.flag("floor_only", false))
                let priority: Any? = try r.whole("priority", nil)
                values.put("priority", Py.truthy(priority) ? priority : 0)
                values.put("destination", ImporterText.head(r.text("destination"), 120))
                values.put("delivery_stop", try r.whole("stop", 1))
                values.put("order_number", ImporterText.head(r.text("order_number"), 64))
                values.put("category", ImporterText.head(r.text("category"), 120))
                values.put("handling", ImporterText.head(r.text("handling"), 2000))
                values.put("source_row", rowNo)
                values.put("order_line", ImporterText.head(r.text("order_line"), 32))
                values.put("qty_packed", Py.truthy(packed) ? packed : 0)
                if sku.isEmpty {
                    r.warn("sku", "No SKU: it is imported as '" + shownSku + "'.")
                }
                var rowDims: JList<Double>? = nil
                if let l = values.get("length_cm") as? Double, let w = values.get("width_cm") as? Double,
                        let h = values.get("height_cm") as? Double {
                    rowDims = JList<Double>.of(l, w, h)
                    if freightType == nil {
                        freightType = try CsvIo.guessLong(l, w, h) ? "long" : "carton"
                    }
                }
                values.put("freight_type", freightType ?? "carton")
                values.put("rotation", rotation ?? "any")
                values.put("allowed_up", nil)
                let forLine = PyDict(values)
                forLine.put("id", "row-" + String(rowNo))
                let line: PyDict = try Planner.normalizeLine(forLine)
                line.put("pallet_label", palletLabel)
                line.put("pallet_barcode", ImporterText.head(ImporterText.strip(r.text("pallet_barcode")), 64))
                line.put("pallet_complete", palletComplete)
                if r.errors.isEmpty() {
                    for p in try Py.maps(Planner.lineProblems(line)) {
                        let field: String = try Py.s(p.get("field"))
                        var key: String = Importer.PROBLEM_FIELDS.getOrDefault(field, field)
                        if useSize && Importer.SIZE_FIELDS.contains(key) {
                            key = "size"
                        }
                        if (p.get("severity") as? String) == "error" {
                            r.fail(key, try Py.s(p.get("message")))
                        } else if key == "weight" {
                            var message: String = "Weight is 0, which is read as not known: planned by size only."
                            if r.text("weight").isEmpty {
                                message = "Weight is missing: this freight will be planned by size only, and no weight "
                                        + "limit can be verified for it."
                            }
                            r.warn("weight", message)
                        } else {
                            r.warn(key, try Py.s(p.get("message")))
                        }
                    }
                }

                if !sku.isEmpty {
                    let dup = PyList(try Planner.duplicateKey(line).toList())
                    dup.add(try ImporterText.casefold(palletLabel))
                    dup.add(line.get("order_line"))
                    let dupKey: ExactText = listKey(dup)
                    if let earlier = firstSeen.get(dupKey) {
                        r.warn("sku", "Duplicate record: same SKU, order and destination as row " + String(earlier)
                                + ". Both are imported.")
                    } else {
                        firstSeen.put(dupKey, rowNo)
                    }
                    if let dims = rowDims {
                        let key = ExactText(ImporterText.lower(sku))
                        if let known = skuDims.get(key), let knownRow = skuRows.get(key) {
                            let a: JList<Double> = dims.copy()
                            let b: JList<Double> = known.copy()
                            a.sort()
                            b.sort()
                            var differs = false
                            for i in 0..<3 {
                                if abs(a[i] - b[i]) > 1e-6 {
                                    differs = true
                                    break
                                }
                            }
                            if differs {
                                r.warn("sku", "SKU " + sku + " has different dimensions in row " + String(knownRow) + ".")
                            }
                        }
                        skuDims.putIfAbsent(key, dims)
                        skuRows.putIfAbsent(key, rowNo)
                    }
                }

                let status: String = !r.errors.isEmpty() ? "error" : (!r.warnings.isEmpty() ? "warning" : "ok")
                for e in try Py.maps(r.errors) {
                    let field: String = try Py.s(e.get("field"))
                    issues.add(Import.issue(rowNo, field, "error", field + " " + jStr(e.get("message"))))
                }
                for w in try Py.maps(r.warnings) {
                    let field: String = try Py.s(w.get("field"))
                    issues.add(Import.issue(rowNo, field, "warning", try Py.s(w.get("message"))))
                }
                if r.errors.isEmpty() {
                    lines.add(line)
                    validRows.add(rowNo)
                }
                if n < Importer.MAX_ROWS_SHOWN {
                    let shownValues = PyDict(line)
                    shownValues.remove("id")
                    outRows.add(Py.dict("row", rowNo, "status", status, "values", shownValues, "raw", raw,
                            "errors", r.errors, "warnings", r.warnings))
                }
            }
            // ---- one order line on several pallets: the rows share the ordered quantity
            if grouped {
                let ordered = JMap<ExactText, Any>()
                for line in try Py.maps(lines) {
                    if let group = try Importer.groupKey(line) {
                        let key: ExactText = listKey(group)
                        let so: Any = ordered.getOrDefault(key, 0)
                        let q: Any = try jNeed(line.get("quantity"))
                        ordered.put(key, try Values.gt(q, so) ? q : so)
                    }
                }
                let packedSoFar = JMap<ExactText, Any>()
                let shown = JMap<Int, PyDict>()
                for r in try Py.maps(outRows) {
                    shown.put(try Py.i(r.get("row")), r)
                }
                let kept = PyList()
                let keptRows = JList<Int>()
                for i in 0..<lines.size() {
                    let line: PyDict = try Py.map(lines.get(i))
                    let rowNo: Int = validRows.get(i)
                    if let group = try Importer.groupKey(line) {
                        let key: ExactText = listKey(group)
                        let most: Any = ordered.getOrDefault(key, 0)
                        let would: Any = try Values.add(packedSoFar.getOrDefault(key, 0), line.get("qty_packed"))
                        if try Values.gt(would, most) {
                            let order: String = Py.truthy(line.get("order_number")) ? jStr(line.get("order_number")) : "(none)"
                            var message: String = "Duplicate freight assignment: with this row, " + jStr(would)
                            message += " boxes of order " + order + " line " + jStr(line.get("order_line"))
                            message += " would be packed, but " + jStr(most) + " were ordered. Give the number of boxes "
                            message += "on each pallet in a 'Quantity packed' column."
                            issues.add(Import.issue(rowNo, "qty_packed", "error", message))
                            if let row = shown.get(rowNo) {
                                row.put("status", "error")
                                try Py.list(row.get("errors")).add(Py.dict("field", "qty_packed",
                                        "column", mapping.get("qty_packed"), "value", Py.str(line.get("qty_packed")),
                                        "message", message))
                            }
                            continue
                        }
                        packedSoFar.put(key, would)
                    }
                    kept.add(line)
                    keptRows.add(rowNo)
                }
                lines = kept
                validRows = keptRows
            }
            let out: PyDict = try result(columns, mapping, lengthUnitNow, weightUnitNow, lengthSource,
                    weightSource, needs, missingRequired, outRows, rows.size(), issues, lines, validRows)
            out.put("_grouped", grouped)
            if useSize {
                let fields = PyList()
                for f in try Py.maps(Importer.FIELDS) {
                    if Importer.SIZE_FIELDS.contains(try Py.s(f.get("key"))) {
                        let optional = PyDict(f)
                        optional.put("required", false)
                        fields.add(optional)
                    } else {
                        fields.add(f)
                    }
                }
                out.put("fields", fields)
            }
            return out
        }

        private func result(_ columns: JList<String>, _ mapping: JMap<String, String?>, _ lengthUnitNow: String,
                _ weightUnitNow: String, _ lengthSource: String?, _ weightSource: String?, _ needs: PyList,
                _ missingRequired: JList<String>, _ outRows: PyList, _ totalRows: Int,
                _ issues: PyList, _ lines: PyList, _ validRows: JList<Int>) throws -> PyDict {
            let summary: PyDict = try Planner.linesSummary(lines)
            let invalidRows = JSet<Int>()
            let attentionRows = JSet<Int>()
            for i in try Py.maps(issues) {
                if let row = i.get("row") as? Int {
                    attentionRows.add(row)
                    if (i.get("severity") as? String) == "error" {
                        invalidRows.add(row)
                    }
                }
            }
            summary.put("records", totalRows)
            summary.put("valid", needs.isEmpty() ? lines.size() : 0)
            summary.put("invalid", invalidRows.size())
            summary.put("attention", attentionRows.size())
            let sorted = JList<PyDict>(try Py.maps(issues))
            sorted.sort { a, b in
                let sa: Int = (a.get("severity") as? String) == "error" ? 0 : 1
                let sb: Int = (b.get("severity") as? String) == "error" ? 0 : 1
                if sa != sb {
                    return jCompare(sa, sb)
                }
                let ra: Int = (a.get("row") as? Int) ?? 0
                let rb: Int = (b.get("row") as? Int) ?? 0
                return jCompare(ra, rb)
            }
            let sheetNames = PyList()
            let unreadable = PyDict()
            for e in sheets.entrySet() {
                if !e.key.isEmpty {
                    sheetNames.add(e.key)
                }
                if let why = e.value.failure {
                    unreadable.put(e.key, why.getMessage())
                }
            }
            let shownIssues = PyList()
            for i in 0..<Swift.min(sorted.size(), Importer.MAX_ISSUES) {
                shownIssues.add(sorted.get(i))
            }
            let out = PyDict()
            out.put("ok", true)
            out.put("token", token)
            out.put("filename", filename)
            out.put("sheets", sheetNames)
            out.put("sheet", sheet.isEmpty ? nil : sheet)
            out.put("unreadable_sheets", unreadable)
            out.put("columns", columns)
            out.put("mapping", mapping)
            out.put("fields", Importer.FIELDS)
            out.put("length_unit", lengthUnitNow.isEmpty ? nil : lengthUnitNow)
            out.put("weight_unit", weightUnitNow.isEmpty ? nil : weightUnitNow)
            out.put("length_unit_source", lengthSource)
            out.put("weight_unit_source", weightSource)
            out.put("needs", needs)
            out.put("missing_required", missingRequired)
            out.put("summary", summary)
            out.put("rows", outRows)
            out.put("rows_truncated", totalRows > outRows.size())
            out.put("issues", shownIssues)
            out.put("issues_truncated", sorted.size() > Importer.MAX_ISSUES)
            out.put("_lines", lines)
            out.put("_valid_rows", validRows)
            return out
        }

        private static let NEEDED: JMap<String, String> = Importer.ordered(
                "mapping", "match the length, width and height columns",
                "length_unit", "choose the unit of the size columns",
                "weight_unit", "choose the unit of the weight columns")

        // PORT: helper. Java's `OffsetDateTime.now(ZoneOffset.UTC)` to the second, as text.
        private static func now() throws -> String {
            let second: Int = jLong(Date().timeIntervalSince1970.rounded(.down))
            let t: JLocalDateTime = try JLocalDateTime.fromEpochSecond(second)
            let day: String = jPad(t.year, 4) + "-" + jPad(t.month, 2) + "-" + jPad(t.day, 2)
            let time: String = jPad(t.hour, 2) + ":" + jPad(t.minute, 2) + ":" + jPad(t.second, 2)
            return day + "T" + time + "+00:00"
        }

        /**
         * Imports the file: the freight lines, the pallets the file names, remarks, and what was
         * imported from where. Refused while a choice is still open, and when rows are invalid
         * unless `skipInvalid` leaves them out.
         */
        public func commit(_ skipInvalid: Bool) throws -> PyDict {
            let result: PyDict = try analyse()
            let needs: PyList = try Py.list(result.get("needs"))
            if !needs.isEmpty() {
                let what = JList<String>()
                for n in needs {
                    what.add(try jNeed(Import.NEEDED.get(try Py.s(n))))
                }
                throw ImportFailure("Before importing, " + jJoin(" and ", what) + ".")
            }
            for i in try Py.maps(result.get("issues")) {
                if (i.get("severity") as? String) == "error" && i.get("row") == nil {
                    throw ImportFailure(try Py.sN(i.get("message")))
                }
            }
            let invalid: Int = try Py.i(Py.map(result.get("summary")).get("invalid"))
            if invalid != 0 && !skipInvalid {
                let rows: String = String(invalid) + " row" + (invalid != 1 ? "s are" : " is")
                throw ImportFailure(rows + " invalid. Correct them, or choose to import the valid rows only.")
            }
            let valid: PyList = try Py.list(result.get("_lines"))
            if valid.isEmpty() {
                throw ImportFailure("The file has no valid freight rows.")
            }
            let done: Assembled = try Importer.assemble(valid, Py.b(result.get("_grouped")))
            let validRows = JSet<Int>()
            for n in try Py.list(result.get("_valid_rows")) {
                validRows.add(try Py.i(n))
            }
            let skipped = PyList()
            for n in try jNeed(sheets.get(sheet)).numbers {
                if !validRows.contains(n) {
                    skipped.add(n)
                }
            }
            let info = PyDict()
            info.put("filename", filename)
            info.put("sheet", sheet.isEmpty ? nil : sheet)
            info.put("imported_at", try Import.now())
            info.put("length_unit", result.get("length_unit"))
            info.put("weight_unit", result.get("weight_unit"))
            info.put("records", done.lines.size())
            let out = PyDict()
            out.put("ok", true)
            out.put("lines", done.lines)
            out.put("pallets", done.pallets)
            out.put("notes", done.notes)
            out.put("import_info", info)
            out.put("skipped_rows", skipped)
            out.put("summary", try Planner.linesSummary(done.lines))
            return out
        }
    }

    /** Rows with the same order number, order line number and SKU are one order line. Null without an order line. */
    public static func groupKey(_ line: PyDict) throws -> PyList? {
        if !Py.truthy(line.get("order_line")) {
            return nil
        }
        let order: String = try ImporterText.casefold(Py.s(line.get("order_number")))
        let number: String = try ImporterText.casefold(Py.s(line.get("order_line")))
        let sku: String = try ImporterText.casefold(Py.s(line.get("sku")))
        return Py.listOf(order, number, sku)
    }

    /** What `assemble` gives: the freight lines, the pallets and the remarks. */
    public final class Assembled {
        public let lines: PyList
        public let pallets: PyList
        public let notes: PyList

        public init(_ lines: PyList, _ pallets: PyList, _ notes: PyList) {
            self.lines = lines
            self.pallets = pallets
            self.notes = notes
        }
    }

    /**
     * Valid rows -> freight lines and the pallets the file names.
     *
     * Every row becomes a freight line, except that rows of one order line (when the file has
     * an order line number column) become one line whose packed quantity is the sum of its
     * rows. A row with a pallet label puts its packed boxes on that pallet. Labels are compared
     * without regard to case; the first spelling is kept.
     */
    // PORT: labels, bar codes and remarks are told apart as Java does it (`ExactText`).
    public static func assemble(_ rows: PyList, _ grouped: Bool) throws -> Assembled {
        let lines = PyList()
        let byKey = JMap<ExactText, PyDict>()
        let pallets = JMap<ExactText, PyDict>()
        let stated = JMap<ExactText, JList<Bool>>()
        let linesOn = JMap<ExactText, JList<PyDict>>()
        let notes = JList<String>()
        let barcodes = JMap<ExactText, String>()
        for row in try Py.maps(rows) {
            let label: String = try Py.truthy(row.get("pallet_label")) ? Py.s(row.get("pallet_label")) : ""
            let barcode: String = try Py.truthy(row.get("pallet_barcode")) ? Py.s(row.get("pallet_barcode")) : ""
            let complete: Any? = row.get("pallet_complete")
            var key: ExactText? = nil
            if grouped, let group = try groupKey(row) {
                key = listKey(group)
            }
            var held: PyDict? = nil
            if let k = key {
                held = byKey.get(k)
            }
            let line: PyDict
            if let known = held {
                line = known
                if try !Values.eq(row.get("quantity"), line.get("quantity")) {
                    let order: String = Py.truthy(row.get("order_number")) ? jStr(row.get("order_number")) : "(none)"
                    var note: String = "Order " + order + " line " + jStr(row.get("order_line"))
                    note += ": the quantity ordered differs between rows (" + Py.str(line.get("quantity"))
                    note += " and " + Py.str(row.get("quantity")) + "). The larger is used."
                    notes.add(note)
                    if try Values.gt(row.get("quantity"), line.get("quantity")) {
                        line.put("quantity", row.get("quantity"))
                    }
                }
                line.put("qty_packed", try Values.add(line.get("qty_packed"), row.get("qty_packed")))
                if line.get("weight_kg") == nil {
                    line.put("weight_kg", row.get("weight_kg"))
                }
            } else {
                line = PyDict()
                for e in row.entrySet() {
                    if Planner.LINE_DEFAULTS.containsKey(e.key) {
                        line.put(e.key, e.value)
                    }
                }
                line.put("id", try Planner.newLineId())
                lines.add(line)
                if let k = key {
                    byKey.put(k, line)
                }
            }
            if !label.isEmpty {
                let folded: String = try ImporterText.casefold(label)
                let k = ExactText(folded)
                let spelling = ExactText("spelling:" + folded)
                let pallet: PyDict
                if let known = pallets.get(k) {
                    pallet = known
                    let first: String = try Py.s(pallet.get("label"))
                    if !sameText(first, label) && !barcodes.containsKey(spelling) {
                        barcodes.put(spelling, label)
                        notes.add("Pallet label '" + label + "' and '" + first + "' differ only in capitals "
                                + "or spaces: they are taken as one pallet.")
                    }
                } else {
                    pallet = Py.dict("label", label, "barcode", "", "source", "imported", "contents", PyList())
                    pallets.put(k, pallet)
                    stated.put(k, JList<Bool>())
                    linesOn.put(k, JList<PyDict>())
                }
                if !barcode.isEmpty {
                    let code = ExactText(try ImporterText.casefold(barcode))
                    let owner: String = barcodes.get(code) ?? ""
                    if !owner.isEmpty && !sameText(owner, folded) {
                        let other: String = jStr(try jNeed(pallets.get(ExactText(owner))).get("label"))
                        var note: String = "Barcode " + barcode + " is given for two pallets (" + other
                        note += " and " + label + "). It is kept for " + other + " only."
                        notes.add(note)
                    } else if try Py.s(pallet.get("barcode")).isEmpty {
                        pallet.put("barcode", barcode)
                        barcodes.put(code, folded)
                    }
                }
                if try Values.gt(row.get("qty_packed"), 0) {
                    let content: PyDict = Py.dict("line_id", line.get("id"), "count", row.get("qty_packed"))
                    try Py.list(pallet.get("contents")).add(content)
                } else {
                    notes.add("Row " + Py.str(row.get("source_row")) + ": pallet " + label + " is named, but no box of "
                            + "this row is packed yet, so nothing was put on the pallet for it.")
                }
                linesOn.get(k)?.add(line)
                if complete != nil {
                    stated.get(k)?.add(Py.truthy(complete))
                }
            }
        }
        let out = PyList()
        var inferred: Int = 0
        for e in pallets.entrySet() {
            let pallet: PyDict = e.value
            let said: JList<Bool> = stated.getOrDefault(e.key, JList<Bool>())
            let on: JList<PyDict> = linesOn.getOrDefault(e.key, JList<PyDict>())
            let hasContents: Bool = try !Py.list(pallet.get("contents")).isEmpty()
            var done: Bool
            if !said.isEmpty() {
                if JSet<Bool>(said).size() > 1 {
                    notes.add("Pallet " + jStr(pallet.get("label")) + " is called complete on some rows and open on "
                            + "others: it is taken as still In Packing.")
                }
                done = !said.contains(false)
            } else {
                done = hasContents
                if done {
                    for x in on {
                        if try !Values.ge(x.get("qty_packed"), x.get("quantity")) {
                            done = false
                            break
                        }
                    }
                }
                inferred += done ? 1 : 0
            }
            pallet.put("packing_status", done && hasContents ? "packed" : "in_packing")
            out.add(pallet)
        }
        if inferred != 0 {
            var note: String = String(inferred) + " pallet" + (inferred != 1 ? "s were" : " was")
            note += " taken as complete (Packed) because everything listed on " + (inferred != 1 ? "them" : "it")
            note += " is packed. If a pallet is still being built, set it back to In Packing on the Pallets page."
            notes.add(note)
        }
        let seen = JSet<ExactText>()
        let unique = PyList()
        for note in notes {
            if seen.add(ExactText(note)) {
                unique.add(note)
            }
        }
        return Assembled(lines, out, unique.size() > 60 ? unique.subList(0, 60) : unique)
    }

    /** A result of `Import.analyse` without its working entries (those whose name begins with "_"). */
    public static func publicResult(_ result: PyDict) -> PyDict {
        let out = PyDict()
        for e in result.entrySet() {
            if !e.key.jStartsWith("_") {
                out.put(e.key, e.value)
            }
        }
        return out
    }

    // ------------------------------------------------------------------------- templates
    public static let TEMPLATE_COLUMNS: JList<String> = JList<String>.of("SKU", "Product description", "Quantity",
            "Length", "Width", "Height", "Weight", "Stackable", "Max stacking weight", "Max stacking layers",
            "Upright only", "Allowed rotations", "Fragile", "Floor only", "Destination", "Delivery stop", "Priority",
            "Order number", "Product category", "Freight type", "Handling restrictions", "Order line",
            "Quantity packed", "Pallet label")
    private static let LEN_COLS: JList<String> = JList<String>.of("Length", "Width", "Height")
    private static let WT_COLS: JList<String> = JList<String>.of("Weight", "Max stacking weight")
    /** Invented example rows (not real products). Sizes in inches, weights in pounds. */
    public static let EXAMPLE_ROWS: JList<PyList> = {
        let rows = JList<PyList>()
        rows.add(Py.listOf("PAL-4840", "Mixed goods on a 48 x 40 pallet", 12, 48,
                40, 50, 950, "yes", 1000, 2, "yes", "upright", "no", "no", "Chicago, IL", 2, 1, "SO-10021",
                "Grocery", "pallet", "Keep upright", 1, "", ""))
        rows.add(Py.listOf("BOX-M", "Medium carton", 60, 24, 16, 16, 28, "yes",
                "", "", "no", "any", "no", "no", "Chicago, IL", 2, 0, "SO-10021", "General", "carton", "", 2, 40,
                "PLT-001"))
        rows.add(Py.listOf("TV-55", "55 inch television, boxed", 8, 55, 8, 34,
                48, "no", "", "", "yes", "upright", "yes", "no", "Columbus, OH", 1, 2, "SO-10034", "Electronics",
                "carton", "Fragile. Do not lay flat.", 1, 8, "PLT-002"))
        rows.add(Py.listOf("DRUM-55", "55 gallon drum", 6, 24, 24, 35, 420,
                "no", "", "", "yes", "upright", "no", "yes", "Columbus, OH", 1, 0, "SO-10034", "Chemicals",
                "irregular", "Floor only", 2, "", ""))
        return rows
    }()

    /** The header and the example rows of the import template. */
    public final class TemplateTable {
        public let header: JList<String>
        public let rows: JList<PyList>

        public init(_ header: JList<String>, _ rows: JList<PyList>) {
            self.header = header
            self.rows = rows
        }
    }

    public static func templateTable(_ units: String?) throws -> TemplateTable {
        return try templateTable(units, true)
    }

    /** Header and example rows of the import template, in imperial or metric units. */
    public static func templateTable(_ units: String?, _ examples: Bool) throws -> TemplateTable {
        let metric: Bool = units == "metric"
        let lu: String = metric ? "cm" : "in"
        let wu: String = metric ? "kg" : "lb"
        let header = JList<String>()
        for c in TEMPLATE_COLUMNS {
            if LEN_COLS.contains(c) {
                header.add(c + " (" + lu + ")")
            } else if WT_COLS.contains(c) {
                header.add(c + " (" + wu + ")")
            } else {
                header.add(c)
            }
        }
        let rows = JList<PyList>()
        if examples {
            for example in EXAMPLE_ROWS {
                let r = PyList(example)
                if metric {
                    for i in 0..<TEMPLATE_COLUMNS.size() {
                        let c: String = TEMPLATE_COLUMNS.get(i)
                        if (r.get(i) as? String) == "" {
                            continue
                        }
                        if LEN_COLS.contains(c) {
                            let v: Double = Py.round(try Py.f(r.get(i)) * 2.54, 1)
                            r.set(i, v)
                        } else if WT_COLS.contains(c) {
                            let v: Double = Py.round(try Py.f(r.get(i)) * 0.45359237, 1)
                            r.set(i, v)
                        }
                    }
                }
                rows.add(r)
            }
        }
        return TemplateTable(header, rows)
    }

    private static func csvRow(_ out: StringBuilder, _ row: AnyJList) {
        var first = true
        let items: [Any?] = row.anyItems()
        for v in items {
            if !first {
                out.append(UInt16(44))                       // ','
            }
            first = false
            let s: String = v == nil ? "" : Py.str(v)
            var quote = false
            for c in s.utf16 {
                if c == 44 || c == 34 || c == 13 || c == 10 {        // ',', '"', '\r', '\n'
                    quote = true
                    break
                }
            }
            if quote {
                out.append(UInt16(34)).append(s.jReplace("\"", "\"\"")).append(UInt16(34))
            } else {
                out.append(s)
            }
        }
        if items.count == 1 && (items[0] == nil || Py.str(items[0]).isEmpty) {
            out.append("\"\"")
        }
        out.append("\r\n")
    }

    /** The import template as a CSV file: UTF-8 with a byte order mark, lines ending in CR LF. */
    public static func templateCsv(_ units: String?) throws -> [UInt8] {
        let t: TemplateTable = try templateTable(units)
        let buf = StringBuilder()
        csvRow(buf, t.header)
        for r in t.rows {
            csvRow(buf, r)
        }
        let bom: [UInt8] = [0xEF, 0xBB, 0xBF]
        return bom + jUtf8(buf.toString())
    }

    public static func templateXlsx(_ units: String?) throws -> [UInt8] {
        return try templateXlsx(units, true, nil)
    }

    public static func templateXlsx(_ units: String?, _ examples: Bool) throws -> [UInt8] {
        return try templateXlsx(units, examples, nil)
    }

    /**
     * The import template as an Excel workbook: a "Freight" sheet with the header (and the
     * example rows, then `extraRows`) and a "Read me" sheet that explains the columns.
     */
    public static func templateXlsx(_ units: String?, _ examples: Bool, _ extraRows: JList<PyList>?) throws -> [UInt8] {
        return try ImporterTemplate.workbook(templateTable(units, examples), examples, extraRows)
    }
}
