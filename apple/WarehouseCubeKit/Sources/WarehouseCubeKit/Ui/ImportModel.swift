import Foundation

/** What the import dialog works out from the backend's reading of a file and the user's choices. */
public enum ImportModel {

    /** The names of the units as the selects show them: "Inches (in)". */
    public static let UNIT_NAME: JMap<String, String> = unitNames()

    private static func unitNames() -> JMap<String, String> {
        let m = JMap<String, String>()
        for u in Units.LENGTH_UNITS {
            m.put(u.key, u.label + " (" + u.key + ")")
        }
        for u in Units.WEIGHT_UNITS {
            m.put(u.key, u.label + " (" + u.key + ")")
        }
        return m
    }

    public static func unitName(_ key: String) -> String {
        return UNIT_NAME.get(key) ?? key
    }

    /** The units a file may be in: the backend's list, or the built-in one. */
    public static func unitKeys(_ boot: PyDict?, _ key: String, _ otherwise: JList<Units.Option>) throws -> JList<String> {
        let out = JList<String>()
        if let b = boot, jValue(b.get(key)) != nil {
            for u in try Docs.list(b, key) {
                out.add(jStr(jValue(u)))
            }
        } else {
            for u in otherwise {
                out.add(u.key)
            }
        }
        return out
    }

    /** What the user chose so far. Null means "not chosen": the backend then decides. */
    public final class Choices {
        public var sheet: String?
        public var mapping: PyDict?
        public var lengthUnit: String?
        public var weightUnit: String?
        public var overrides: PyDict = PyDict()

        public init() {
        }
    }

    /** The choices as the backend takes them: only what was chosen is sent. */
    public static func options(_ token: String, _ c: Choices) -> PyDict {
        let out: PyDict = Docs.of("token", token)
        if let sheet = c.sheet {
            out.put("sheet", sheet)
        }
        if let mapping = c.mapping {
            out.put("mapping", mapping)
        }
        if let lengthUnit = c.lengthUnit {
            out.put("length_unit", lengthUnit)
        }
        if let weightUnit = c.weightUnit {
            out.put("weight_unit", weightUnit)
        }
        if !c.overrides.isEmpty() {
            out.put("overrides", c.overrides)
        }
        return out
    }

    /** Another sheet: the columns are matched anew and the corrections are dropped. */
    public static func chooseSheet(_ c: Choices, _ sheet: String) {
        c.sheet = sheet
        c.mapping = nil
        c.overrides = PyDict()
    }

    /** A column for a field (empty: none). The matching the backend suggested stays for the other fields. */
    public static func chooseColumn(_ c: Choices, _ preview: PyDict?, _ field: String, _ column: String?) throws {
        let next = PyDict()
        if let suggested = try Docs.map(preview, "mapping") {
            next.putAll(suggested)
        }
        if let chosen = c.mapping {
            next.putAll(chosen)
        }
        if let name = column, !name.isEmpty {
            next.put(field, name)
        } else {
            next.put(field, nil)
        }
        c.mapping = next
    }

    /** A corrected cell: the text for a field of a row of the file. */
    public static func `override`(_ c: Choices, _ row: Int, _ field: String, _ text: String) throws {
        let next = PyDict(c.overrides)
        let key: String = jStr(row)
        let ofRow = PyDict()
        if let before = try Docs.map(c.overrides, key) {
            ofRow.putAll(before)
        }
        ofRow.put(field, text)
        next.put(key, ofRow)
        c.overrides = next
    }

    /** The fields that can be matched: the ones the backend lists with the file, or the ones it listed at start-up. */
    public static func fields(_ preview: PyDict?, _ boot: PyDict?) throws -> JList<PyDict> {
        if let p = preview, jValue(p.get("fields")) != nil {
            return try Docs.maps(p, "fields")
        }
        if let b = boot, jValue(b.get("import_fields")) != nil {
            return try Docs.maps(b, "import_fields")
        }
        return JList<PyDict>()
    }

    /** Fields under one heading. */
    public final class Group {
        public let name: String
        public let fields: JList<PyDict>

        public init(_ name: String, _ fields: JList<PyDict>) {
            self.name = name
            self.fields = fields
        }
    }

    /** The fields by the group they belong to, groups and fields in the order listed. A field without a group goes under "Columns". */
    public static func groups(_ fields: JList<PyDict>) -> JList<Group> {
        let out = JList<Group>()
        for f in fields {
            let name: String = Docs.str(f, "group", "Columns")
            var g: Group? = nil
            for x in out {
                if x.name == name {
                    g = x
                    break
                }
            }
            if let there = g {
                there.fields.add(f)
            } else {
                let made = Group(name, JList<PyDict>())
                made.fields.add(f)
                out.add(made)
            }
        }
        return out
    }

    public static func truthy(_ v: Any?) -> Bool {
        guard let x = jValue(v) else {
            return false
        }
        if let b = x as? Bool {
            return b
        }
        if Py.isNumber(x) {
            let n: Double = Py.number(x)
            return n != 0 && !n.isNaN
        }
        if let s = x as? String {
            return !s.isEmpty
        }
        return true
    }

    public static func count(_ summary: PyDict?, _ key: String) -> Int {
        return Docs.integer(summary, key, 0)
    }

    /** Where the import stands. `why`: the reason it cannot be done yet, or null. */
    public final class Status {
        public let needsLength: Bool
        public let weightMapped: Bool
        public let needsWeight: Bool
        public let needMapping: Bool
        public let ready: Bool
        public let mustChooseAppend: Bool
        public let canImport: Bool
        public let why: String?

        public init(_ needsLength: Bool, _ weightMapped: Bool, _ needsWeight: Bool, _ needMapping: Bool, _ ready: Bool,
                    _ mustChooseAppend: Bool, _ canImport: Bool, _ why: String?) {
            self.needsLength = needsLength
            self.weightMapped = weightMapped
            self.needsWeight = needsWeight
            self.needMapping = needMapping
            self.ready = ready
            self.mustChooseAppend = mustChooseAppend
            self.canImport = canImport
            self.why = why
        }
    }

    /**
     * Where the import stands for a reading of the file. `existing`: the records the project
     * has already; `append`: add to them (true), replace them (false) or not chosen (null).
     */
    public static func status(_ preview: PyDict, _ fields: JList<PyDict>, _ existing: Int, _ append: Bool?, _ skipInvalid: Bool,
                              _ loading: Bool, _ committing: Bool) throws -> Status {
        let s: PyDict? = try Docs.map(preview, "summary")
        let needs: PyList = try Docs.list(preview, "needs")
        let missing: PyList = try Docs.list(preview, "missing_required")
        let mapping: PyDict? = try Docs.map(preview, "mapping")
        let needsLength: Bool = jValue(preview.get("length_unit")) == nil
        let weightMapped: Bool = truthy(mapping?.get("weight")) || needs.contains("weight_unit")
        let needsWeight: Bool = jValue(preview.get("weight_unit")) == nil && weightMapped
        let needMapping: Bool = needs.contains("mapping") || !missing.isEmpty()
        let ready: Bool = needs.isEmpty() && missing.isEmpty()
        let mustChooseAppend: Bool = existing > 0 && append == nil
        let valid: Int = count(s, "valid")
        let invalid: Int = count(s, "invalid")
        let idle: Bool = !loading && !committing
        let canImport: Bool = ready && idle && valid > 0 && (invalid == 0 || skipInvalid) && !mustChooseAppend
        let why: String?
        if !ready {
            if needsLength {
                why = "Choose the unit of the size columns."
            } else if needsWeight {
                why = "Choose the unit of the weight column."
            } else {
                let labels = JList<String>()
                for k in missing {
                    let f: PyDict? = Docs.byKey(fields, "key", k)
                    let label: String? = Docs.str(f, "label")
                    labels.add(label ?? jStr(jValue(k)))
                }
                let joined: String = jJoin(", ", labels)
                why = "Choose a column for: " + (joined.isEmpty ? "the required fields" : joined) + "."
            }
        } else if valid == 0 {
            why = "No row can be imported yet."
        } else if invalid > 0 && !skipInvalid {
            let counted: String = Format.plural(Double(invalid), "row")
            let has: String = invalid == 1 ? "has" : "have"
            let them: String = invalid == 1 ? "it" : "them"
            why = counted + " " + has + " errors: correct " + them + " below, or import the valid rows only."
        } else if mustChooseAppend {
            why = "Choose whether to replace the current freight or add to it."
        } else {
            why = nil
        }
        return Status(needsLength, weightMapped, needsWeight, needMapping, ready, mustChooseAppend, canImport, why)
    }

    /** The words of the button that imports: "Import 28 records", or "Import" while nothing can be imported. */
    public static func commitText(_ preview: PyDict?, _ status: Status, _ skipInvalid: Bool) throws -> String {
        let s: PyDict? = try Docs.map(preview, "summary")
        let valid: Int = count(s, "valid")
        if !status.ready || valid <= 0 {
            return "Import"
        }
        let invalid: Int = count(s, "invalid")
        let records: Int = count(s, "records")
        let n: Int = invalid > 0 && skipInvalid ? valid : records
        let counted: String = Format.plural(Double(n), "record")
        return "Import " + counted
    }

    /** The rows the preview shows: all of them, or only those that are not in order. */
    public static func rows(_ preview: PyDict?, _ onlyProblems: Bool) throws -> JList<PyDict> {
        let rows: JList<PyDict> = try Docs.maps(preview, "rows")
        if !onlyProblems {
            return rows
        }
        let out = JList<PyDict>()
        for r in rows {
            if !jEquals("ok", r.get("status")) {
                out.add(r)
            }
        }
        return out
    }

    /** The matched fields, in the order the backend lists them; fields with an error somewhere are always shown. At most eleven. */
    public static func columns(_ preview: PyDict?, _ fields: JList<PyDict>) throws -> JList<PyDict> {
        let withErrors = PyList()
        for r in try Docs.maps(preview, "rows") {
            for e in try Docs.maps(r, "errors") {
                let field: Any? = jValue(e.get("field"))
                if !withErrors.contains(field) {
                    withErrors.add(field)
                }
            }
        }
        let mapping: PyDict? = try Docs.map(preview, "mapping")
        let out = JList<PyDict>()
        for f in fields {
            if out.size() == 11 {
                break
            }
            let key: String? = Docs.str(f, "key")
            var mapped = false
            if let k = key {
                mapped = jValue(mapping?.get(k)) != nil
            }
            if mapped || withErrors.contains(jValue(f.get("key"))) {
                out.add(f)
            }
        }
        return out
    }

    /** The tracks of the preview table: row number, status, the columns (names and descriptions wider), what to check. */
    public static func tracks(_ columns: JList<PyDict>) throws -> JList<Tracks.Track> {
        let out = JList<Tracks.Track>()
        out.add(try Tracks.px(56.0))
        out.add(try Tracks.px(72.0))
        for c in columns {
            let key: String? = Docs.str(c, "key")
            if key == "name" || key == "description" {
                out.add(try Tracks.flex(112.0, 1.6))
            } else {
                out.add(try Tracks.flex(72.0, 1.0))
            }
        }
        out.add(try Tracks.flex(192.0, 2.2))
        return out
    }

    /** The narrowest the preview table gets before it scrolls sideways. */
    public static func minWidth(_ columns: Int) -> Double {
        return (Double(columns) * 5.5 + 22) * 16
    }

    /** What the preview says when it has no rows to show. */
    public static func emptyText(_ preview: PyDict?, _ onlyProblems: Bool) throws -> String {
        let needs: PyList = try Docs.list(preview, "needs")
        let missing: PyList = try Docs.list(preview, "missing_required")
        if !needs.isEmpty() || !missing.isEmpty() {
            return "The rows appear here once the units and the required columns are chosen."
        }
        return onlyProblems ? "No row has a problem." : "The file has no data rows."
    }

    /** The status of a row in a word. */
    public static func statusWord(_ status: String?) -> String {
        if status == "error" {
            return "Error"
        }
        if status == "pending" {
            return "Waiting"
        }
        if status == "warning" {
            return "Check"
        }
        return "OK"
    }

    /** The error of a row for a field, or null. When a field has several, the last one counts. */
    public static func errorOf(_ row: PyDict?, _ field: String) throws -> PyDict? {
        var hit: PyDict? = nil
        for e in try Docs.maps(row, "errors") {
            if jEquals(field, e.get("field")) {
                hit = e
            }
        }
        return hit
    }

    /** The text of a cell as it stands in the file. */
    public static func raw(_ row: PyDict?, _ field: String) throws -> String {
        let raw: PyDict? = try Docs.map(row, "raw")
        let v: Any? = jValue(raw?.get(field))
        return v == nil ? "" : jStr(v)
    }

    /** Everything to check about a row: its errors, then its warnings. */
    public static func notes(_ row: PyDict?) throws -> JList<String> {
        let out = JList<String>()
        for e in try Docs.maps(row, "errors") {
            let message: String = Docs.str(e, "message", "")
            out.add(message)
        }
        for w in try Docs.maps(row, "warnings") {
            let message: String = Docs.str(w, "message", "")
            out.add(message)
        }
        return out
    }

    /** Up to three messages about the file as a whole. */
    public static func fileIssues(_ preview: PyDict?) throws -> JList<String> {
        let out = JList<String>()
        for i in try Docs.maps(preview, "issues") {
            if jValue(i.get("row")) == nil {
                if out.size() == 3 {
                    break
                }
                let message: String = Docs.str(i, "message", "")
                out.add(message)
            }
        }
        return out
    }

    /** "2 rows with errors left out: 3, 9", with the first twelve row numbers; null when no row was left out. */
    public static func skippedText(_ skippedRows: PyList?) throws -> String? {
        guard let skipped = skippedRows, !skipped.isEmpty() else {
            return nil
        }
        let shown = JList<String>()
        for r in skipped.subList(0, Swift.min(12, skipped.size())) {
            if Py.isNumber(r) {
                let n: String = Js.str(try Py.f(r))
                shown.add(n)
            } else {
                shown.add(jStr(jValue(r)))
            }
        }
        let counted: String = Format.plural(Double(skipped.size()), "row")
        return counted + " with errors left out: " + jJoin(", ", shown) + (skipped.size() > 12 ? "…" : "")
    }

    /**
     * Does what was read touch packing progress or pallets? Then the backend merges it into the
     * project, so that no box is assigned twice.
     */
    public static func isWarehouse(_ result: PyDict?, _ project: PyDict?) throws -> Bool {
        let read: PyList = try Docs.list(result, "pallets")
        if !read.isEmpty() {
            return true
        }
        for l in try Docs.maps(result, "lines") {
            let packed: Double = Docs.num(l, "qty_packed", 0.0)
            if packed > 0 {
                return true
            }
        }
        let there: PyList = try Docs.list(project, "pallets")
        return !there.isEmpty()
    }

    /** Add to the freight that is there ("update") or put the file in its place ("replace"). */
    public static func mode(_ append: Bool?, _ current: Int) -> String {
        return append == true && current > 0 ? "update" : "replace"
    }

    /** The freight after an import without packing or pallet data. */
    public static func merged(_ append: Bool?, _ current: JList<PyDict>, _ imported: JList<PyDict>) -> JList<PyDict> {
        if append == true && !current.isEmpty() {
            let out = JList<PyDict>()
            out.addAll(current)
            out.addAll(imported)
            return out
        }
        return imported
    }

    /** "28 records imported (774 units)" */
    public static func importedText(_ imported: JList<PyDict>) -> String {
        var units: Double = 0
        for l in imported {
            let quantity: Double = Docs.num(l, "quantity", 0.0)
            units += quantity
        }
        let records: String = Format.plural(Double(imported.size()), "record")
        let counted: String = Format.plural(units, "unit")
        return records + " imported (" + counted + ")"
    }

    /** "Current freight (6 records):" */
    public static func existingText(_ existing: Int) -> String {
        let records: String = Format.plural(Double(existing), "record")
        return "Current freight (" + records + "):"
    }

    /** "Import valid rows only (5 of 6)" */
    public static func skipText(_ summary: PyDict?) throws -> String {
        let valid: String = Format.count(Double(try count(summary, "valid")))
        let records: String = Format.count(Double(try count(summary, "records")))
        return "Import valid rows only (" + valid + " of " + records + ")"
    }
}
