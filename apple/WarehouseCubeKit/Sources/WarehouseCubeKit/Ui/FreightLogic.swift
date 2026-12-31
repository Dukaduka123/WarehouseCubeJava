import Foundation

/**
 * What the drawing classes of the freight dialog, the Freight section and the import dialog decide
 * and say beside `FreightRows`, `FreightColumns`, `FreightStatusModel` and `ImportModel`. Each
 * function names the Java method it comes from.
 */
public enum FreightLogic {

    // ------------------------------------------------------------------ FreightDialog

    public static let CLEAR_TITLE: String = "Remove all freight?"
    public static let CLEAR_BUTTON: String = "Remove all"
    /** Shown only while there are plans. (Java: constructor of `FreightDialog`.) */
    public static let OUTDATED_NOTE: String = "Changing the freight makes the current plan outdated: optimize again afterwards."

    /** What the table says when it has no rows. (Java: `FreightDialog.sync`.) */
    public static func emptyText(_ lines: JList<PyDict>) -> String {
        return lines.isEmpty() ? "No freight yet. Import an Excel file, or add rows by hand." : "No record matches the search or the filter."
    }

    /** The tooltip of a header. (Java: `FreightDialog.buildTable`.) */
    public static func headTip(_ col: FreightColumns.Column) -> String {
        return col.title ?? "Sort by " + col.label
    }

    /** Lengths, weights and whole numbers have their header at the right. (Java: `FreightDialog.buildTable`.) */
    public static func headAtRight(_ col: FreightColumns.Column) -> Bool {
        return col.kind == .LENGTH || col.kind == .WEIGHT || col.kind == .INT
    }

    /** The state of a record: "" (in order), "attention" or "error". (Java: `FreightDialog.LineRow.show`.) */
    public static func rowState(_ problems: JList<PyDict>?) -> String {
        guard let mine = problems, !mine.isEmpty() else {
            return ""
        }
        return FreightRows.hasError(mine) ? "error" : "attention"
    }

    /** The state of a record in words, for screen readers. (Java: `FreightDialog.LineRow.show`.) */
    public static func rowStateText(_ state: String) -> String {
        return state == "error" ? "Has an error" : state == "attention" ? "Needs attention" : ""
    }

    /** Is a stored flag set? Numbers other than 0 and texts that are not empty count as set. (Java: `FreightDialog.LineRow.isTrue`.) */
    public static func isTrue(_ v: Any?) -> Bool {
        guard let x = jValue(v) else {
            return false
        }
        if let b = x as? Bool {
            return b
        }
        if Py.isNumber(x) {
            return Py.number(x) != 0
        }
        if let s = x as? String {
            return !s.isEmpty
        }
        return false
    }

    /** What a select of a row shows: the stored value, or the first choice when the value is none of them. (Java: `FreightDialog.LineRow.show`.) */
    public static func selected(_ stored: Any?, _ keys: JList<String>) throws -> String {
        let v: String = try FreightColumns.text(stored)
        if keys.contains(v) || keys.isEmpty() {
            return v
        }
        return keys.get(0)
    }

    /** What choosing in a select of a row changes; null when it is the stored value. (Java: constructor of `FreightDialog.LineRow`.) */
    public static func selectPatch(_ line: PyDict, _ col: FreightColumns.Column, _ v: String) throws -> PyDict? {
        let stored: String = try FreightColumns.text(line.get(col.key))
        return v == stored ? nil : Docs.of(col.key, v)
    }

    /** Is a cell marked: what was typed was refused, or the checks found an error in it. (Java: `FreightDialog.EditCell.mark`.) */
    public static func cellInvalid(_ refused: Bool, _ problem: PyDict?) -> Bool {
        return refused || jEquals("error", problem?.get("severity"))
    }

    /** The hint of a cell, or null. (Java: `FreightDialog.EditCell.mark`.) */
    public static func cellHint(_ refused: Bool, _ col: FreightColumns.Column, _ problem: PyDict?) -> String? {
        return refused ? FreightColumns.refusal(col) : Docs.str(problem, "message")
    }

    /** What leaving a cell leads to: the text it shows, whether it is marked as refused, and the change of the record (null: none). */
    public final class CellResult {
        public let text: String
        public let refused: Bool
        public let patch: PyDict?

        public init(_ text: String, _ refused: Bool, _ patch: PyDict?) {
            self.text = text
            self.refused = refused
            self.patch = patch
        }
    }

    /**
     * What leaving a cell does. `stored` is the text of the stored value, `wasRefused` whether the
     * cell was marked before. The caller remembers a text it has sent, so that Enter followed by
     * leaving the cell does not send it twice. (Java: `FreightDialog.EditCell.commit`.)
     */
    public static func leaveCell(_ col: FreightColumns.Column, _ text: String, _ stored: String, _ wasRefused: Bool,
                                 _ lengthUnit: String, _ weightUnit: String) throws -> CellResult {
        let edit: FreightColumns.Edit = try FreightColumns.edit(col, text, stored, lengthUnit, weightUnit)
        switch edit.outcome {
        case .SAME:
            return CellResult(text, false, nil)
        case .RESTORE:
            return CellResult(stored, false, nil)
        case .REFUSED:
            return CellResult(text, true, nil)
        case .STORE:
            let refused: Bool = col.kind == .TEXT && wasRefused
            return CellResult(text, refused, Docs.of(col.key, edit.value))
        }
    }

    // ------------------------------------------------------------------ FreightStatusScreen

    public static let NO_FREIGHT_TITLE: String = "No freight yet"
    public static let NO_FREIGHT_TEXT: String =
        "Import the order manifest: order number, SKU, quantities ordered and packed, box sizes, and the pallet label of what is "
        + "already on a pallet."
    public static let STATUS_NOTE: String =
        "A line is Packed when all its boxes are packed. Sizes, weights and handling rules of the freight are edited in the "
        + "Truck section."

    /** The choices of the filter by status. (Java: `FreightStatusScreen.mainView`.) */
    public static let STATUS_FILTERS: JList<FreightColumns.FilterOption> = JList<FreightColumns.FilterOption>.of(
        FreightColumns.FilterOption("all", "All statuses"),
        FreightColumns.FilterOption("in_packing", "In Packing"),
        FreightColumns.FilterOption("packed", "Packed"))

    /** The figures over the table: ordered, packed, in packing, on pallets, packed on no pallet, orders. (Java: `FreightStatusScreen.render`.) */
    public static func statusFacts(_ wh: PyDict?) throws -> JList<TruckLogic.Fact> {
        let t: PyDict? = try Docs.map(wh, "totals")
        let share: Double? = FreightStatusModel.packedShare(t)
        let waiting: Bool = Docs.num(t, "in_packing", 0.0) > 0
        let loose: Bool = Docs.num(t, "packed_not_on_pallet", 0.0) > 0
        let shareText: String? = share == nil ? nil : Format.percent(share) + " of all boxes packed"
        let out = JList<TruckLogic.Fact>()
        out.add(TruckLogic.Fact("Boxes on the manifest", total(t, "boxes"), nil, nil))
        out.add(TruckLogic.Fact("Packed", total(t, "packed"), nil, Tone.SUCCESS))
        out.add(TruckLogic.Fact("In Packing", total(t, "in_packing"), nil, waiting ? Tone.WARNING : nil))
        out.add(TruckLogic.Fact("On pallets", total(t, "on_pallets"), nil, nil))
        out.add(TruckLogic.Fact("Packed, on no pallet", total(t, "packed_not_on_pallet"), loose ? "Put them on a pallet in Pallets" : nil, nil))
        out.add(TruckLogic.Fact("Orders", total(t, "orders"), shareText, nil))
        return out
    }

    /** (Java: `FreightStatusScreen.count`.) */
    private static func total(_ totals: PyDict?, _ key: String) -> String {
        return Format.count(Docs.num(totals, key))
    }

    public static let ACCOUNTING_TITLE: String = "The freight count does not add up"

    /** The first thing that does not add up in the count of the freight, or null. (Java: `FreightStatusScreen.render`.) */
    public static func accountingProblem(_ wh: PyDict?) throws -> String? {
        let problems: PyList = try Docs.list(try Docs.map(wh, "results"), "accounting")
        return problems.isEmpty() ? nil : jStr(jValue(problems.get(0)))
    }

    /** Can the selected rows be marked? (Java: `FreightStatusScreen.render`.) */
    public static func canMark(_ picked: Int, _ busy: Bool) -> Bool {
        return picked != 0 && !busy
    }

    /** The selection after a click on the check of a row. (Java: `FreightStatusScreen.toggle`.) */
    public static func toggled(_ picked: JSet<String>, _ id: String) -> JSet<String> {
        let next = JSet<String>(picked)
        if !next.remove(id) {
            next.add(id)
        }
        return next
    }

    /** The selection after a click on "Select all shown". (Java: `FreightStatusScreen.mainView`.) */
    public static func pickedAll(_ on: Bool, _ ids: JList<String>) -> JSet<String> {
        return on ? JSet<String>(ids) : JSet<String>()
    }

    /** The rows the table shows: no more than `FreightStatusModel.MAX_ROWS`; with more, `cutText` goes under them. (Java: `FreightStatusScreen.render`.) */
    public static func shownRows(_ rows: JList<PyDict>) -> JList<PyDict> {
        if rows.size() <= FreightStatusModel.MAX_ROWS {
            return rows
        }
        return rows.subList(0, FreightStatusModel.MAX_ROWS)
    }

    /** The headers of the two tables, after the column with the check; the places are those of `lineTexts` and `orderTexts`. */
    public static let LINE_HEADS: JList<String> = JList<String>.of(
        "Order", "Line", "SKU", "Description", "Ordered", "Packed", "Remaining", "On pallets", "Status", "Pallets", "Destination")
    public static let ORDER_HEADS: JList<String> = JList<String>.of(
        "Order", "Lines", "Ordered", "Packed", "Remaining", "On pallets", "Status", "Pallets", "Destination")

    /** The packing status of a row: "packed" or "in_packing". (Java: `FreightStatusScreen.StatusRow.show`.) */
    public static func statusOf(_ row: PyDict, _ byLines: Bool) -> String {
        if byLines {
            return FreightStatusModel.isPacked(row) ? "packed" : "in_packing"
        }
        return Docs.str(row, "status", "in_packing")
    }

    /** The cells of an order line, by `LINE_HEADS`. (Java: `FreightStatusScreen.StatusRow.show`.) */
    public static func lineTexts(_ line: PyDict, _ onPallets: JMap<String?, Double>, _ palletsOf: JMap<String?, JList<String>>) throws -> JList<String> {
        let id: String = Docs.str(line, "id", "")
        let on: Double = onPallets.get(id) ?? 0.0
        let quantity: Double = Docs.num(line, "quantity", 0.0)
        let packed: Double = Docs.num(line, "qty_packed", 0.0)
        let status: String = try statusOf(line, true)
        let pallets: JList<String> = palletsOf.get(id) ?? JList<String>()
        let out = JList<String>()
        out.add(FreightStatusModel.orDash(line.get("order_number")))
        out.add(FreightStatusModel.orDash(line.get("order_line")))
        out.add(FreightStatusModel.orDash(line.get("sku")))
        out.add(Docs.str(line, "name", ""))
        out.add(Format.count(Docs.num(line, "quantity")))
        out.add(try packedText(line))
        out.add(Format.count(quantity - packed))
        out.add(Format.count(on))
        out.add(WhLabels.PACKING_LABEL.get(status) ?? status)
        out.add(FreightStatusModel.joined(pallets))
        out.add(FreightStatusModel.orDash(line.get("destination")))
        return out
    }

    /** The cells of an order, by `ORDER_HEADS`. (Java: `FreightStatusScreen.StatusRow.show`.) */
    public static func orderTexts(_ order: PyDict) throws -> JList<String> {
        let id: String = Docs.str(order, "order_number", "")
        let status: String = try statusOf(order, false)
        let out = JList<String>()
        out.add(id.isEmpty ? "(no order number)" : id)
        for key in JList<String>.of("lines", "ordered", "packed", "remaining", "on_pallets") {
            out.add(Format.count(Docs.num(order, key)))
        }
        out.add(WhLabels.PACKING_LABEL.get(status) ?? status)
        out.add(FreightStatusModel.joined(try Docs.list(order, "pallets")))
        out.add(FreightStatusModel.joined(try Docs.list(order, "destinations")))
        return out
    }

    /** The name of the check of a row. (Java: `FreightStatusScreen.StatusRow.show`.) */
    public static func pickLabel(_ row: PyDict, _ byLines: Bool) -> String {
        if byLines {
            return "Select " + skuOrName(row)
        }
        let id: String = Docs.str(row, "order_number", "")
        return "Select order " + (id.isEmpty ? "without a number" : id)
    }

    /** The name of the "packed" field of a line. (Java: `FreightStatusScreen.PackedInput.show`.) */
    public static func packedLabel(_ line: PyDict) -> String {
        return "Quantity packed of " + skuOrName(line)
    }

    private static func skuOrName(_ line: PyDict) -> String {
        let sku: String = Docs.str(line, "sku", "")
        return sku.isEmpty ? Docs.str(line, "name", "") : sku
    }

    /** What the "packed" field of a line shows; it goes back to it when what was typed is refused. (Java: `FreightStatusScreen.PackedInput.stored`.) */
    public static func packedText(_ line: PyDict?) throws -> String {
        return try FreightColumns.text(line?.get("qty_packed"))
    }

    // ------------------------------------------------------------------ ImportDialog

    /**
     * What a file is told apart by: name, size and time of change in milliseconds (null: not known).
     * The same file again leaves the work on it as it is. (Java: `ImportDialog.keyOf`.)
     */
    public static func fileKey(_ name: String, _ size: Int?, _ changed: Int?) -> String {
        return name + "|" + jStr(size ?? -1) + "|" + jStr(changed ?? -1)
    }

    /** What is sent to import: the choices, and whether rows with errors are left out. (Java: `ImportDialog.Wizard.commit`.) */
    public static func commitOptions(_ token: String, _ choices: ImportModel.Choices, _ skipInvalid: Bool) -> PyDict {
        let options: PyDict = ImportModel.options(token, choices)
        options.put("skip_invalid", skipInvalid)
        return options
    }

    /** The notes of an import that are shown: at most six. (Java: `ImportDialog.Wizard.commit`.) */
    public static func importNotes(_ result: PyDict?) throws -> JList<String> {
        let notes: PyList = try Docs.list(result, "notes")
        let out = JList<String>()
        for note in notes.subList(0, Swift.min(6, notes.size())) {
            out.add(jStr(jValue(note)))
        }
        return out
    }

    /** The sheets of the file; the choice is there only when there are several. (Java: `ImportDialog.Wizard.update`.) */
    public static func sheets(_ preview: PyDict?) throws -> JList<String> {
        let out = JList<String>()
        for n in try Docs.list(preview, "sheets") {
            out.add(jStr(jValue(n)))
        }
        return out
    }

    public static func showsSheets(_ preview: PyDict?) throws -> Bool {
        return try Docs.list(preview, "sheets").size() > 1
    }

    /** The choices for the unit of the size columns; the empty one is not a choice and changes nothing. (Java: `ImportDialog.Wizard.update`.) */
    public static func lengthChoices(_ boot: PyDict?, _ status: ImportModel.Status) throws -> JList<TruckModel.Choice> {
        let out = JList<TruckModel.Choice>()
        if status.needsLength {
            out.add(TruckModel.Choice("", "Choose the unit of the size columns"))
        }
        for u in try ImportModel.unitKeys(boot, "length_units", Units.LENGTH_UNITS) {
            out.add(TruckModel.Choice(u, ImportModel.unitName(u)))
        }
        return out
    }

    /** The choices for the unit of the weight column; the empty one is not a choice and changes nothing. (Java: `ImportDialog.Wizard.update`.) */
    public static func weightChoices(_ preview: PyDict, _ boot: PyDict?, _ status: ImportModel.Status) throws -> JList<TruckModel.Choice> {
        let out = JList<TruckModel.Choice>()
        if jValue(preview.get("weight_unit")) == nil {
            out.add(TruckModel.Choice("", status.weightMapped ? "Choose the unit of the weight column" : "No weight column"))
        }
        for u in try ImportModel.unitKeys(boot, "weight_units", Units.WEIGHT_UNITS) {
            out.add(TruckModel.Choice(u, ImportModel.unitName(u)))
        }
        return out
    }

    /** Where the units were read from. (Java: `ImportDialog.Wizard.update`.) */
    public static func unitNotes(_ preview: PyDict?) -> JList<String> {
        let out = JList<String>()
        if jEquals("header", preview?.get("length_unit_source")) {
            out.add("Size unit read from a column header.")
        }
        if jEquals("cells", preview?.get("length_unit_source")) {
            out.add("Size unit read from the size cells.")
        }
        if jEquals("header", preview?.get("weight_unit_source")) {
            out.add("Weight unit read from a column header.")
        }
        return out
    }

    /** The warning that a unit must be chosen, or null. (Java: `ImportDialog.Wizard.update`.) */
    public static func needsUnitText(_ status: ImportModel.Status) -> String? {
        if status.needsLength || status.needsWeight {
            return "The file does not say its units. They are never guessed: choose them."
        }
        return nil
    }

    /** The name of a field of the matching; a required one has a star. (Java: `ImportDialog.Wizard.updateMapping`.) */
    public static func fieldLabel(_ field: PyDict) -> String {
        return Docs.str(field, "label", "") + (isRequired(field) ? " *" : "")
    }

    public static func isRequired(_ field: PyDict) -> Bool {
        return ImportModel.truthy(field.get("required"))
    }

    /** The columns of the file a field can be matched with; the empty choice is none. (Java: `ImportDialog.Wizard.updateMapping`.) */
    public static func columnChoices(_ preview: PyDict?, _ field: PyDict) throws -> JList<TruckModel.Choice> {
        let out = JList<TruckModel.Choice>()
        out.add(TruckModel.Choice("", isRequired(field) ? "Choose a column…" : "Not in the file"))
        for col in try Docs.list(preview, "columns") {
            let name: String = jStr(jValue(col))
            out.add(TruckModel.Choice(name, name))
        }
        return out
    }

    /** The column a field is matched with; empty when there is none. (Java: `ImportDialog.Wizard.updateMapping`.) */
    public static func columnOf(_ preview: PyDict?, _ field: PyDict) throws -> String {
        return Docs.str(try Docs.map(preview, "mapping"), Docs.str(field, "key", ""), "")
    }

    /** Is a column for this field still missing? (Java: `ImportDialog.Wizard.updateMapping`.) */
    public static func lacksColumn(_ preview: PyDict?, _ field: PyDict) throws -> Bool {
        return try Docs.list(preview, "missing_required").contains(field.get("key"))
    }

    public static let NEEDS_TITLE: String = "Before the rows can be read"

    /** The note that the preview does not show every row, or null. (Java: `ImportDialog.Wizard.update`.) */
    public static func truncatedText(_ preview: PyDict?) throws -> String? {
        if !ImportModel.truthy(preview?.get("rows_truncated")) {
            return nil
        }
        let n: Int = try Docs.list(preview, "rows").size()
        return "Showing the first " + Format.count(n) + " rows. All rows are imported."
    }

    /** Is "Import valid rows only" on offer? (Java: `ImportDialog.Wizard.update`.) */
    public static func showsSkip(_ preview: PyDict?, _ status: ImportModel.Status) throws -> Bool {
        let summary: PyDict? = try Docs.map(preview, "summary")
        let invalid: Int = try ImportModel.count(summary, "invalid")
        return status.ready && invalid > 0
    }

    /** The reason beside the buttons why the file cannot be imported yet, or null. (Java: `ImportDialog.Wizard.update`: `whyLabel`.) */
    public static func whyText(_ status: ImportModel.Status) -> String? {
        return status.ready ? status.why : nil
    }

    /** The columns that are missing, beside the buttons, or null: once the units are known. (Java: `ImportDialog.Wizard.update`: `mappingWhy`.) */
    public static func mappingText(_ status: ImportModel.Status) -> String? {
        let missing: Bool = status.needMapping && !status.needsLength && !status.needsWeight
        return missing ? status.why ?? "" : nil
    }

    /** What the file holds: records, units, volume and known weight. (Java: `ImportDialog.Wizard.summary`.) */
    public static func summaryTexts(_ summary: PyDict?, _ lengthUnit: String, _ weightUnit: String) throws -> JList<String> {
        let out = JList<String>()
        out.add(Format.count(Docs.num(summary, "records")) + " records")
        out.add(Format.count(Docs.num(summary, "units")) + " units")
        out.add(Units.formatVolume(Docs.num(summary, "volume_m3"), lengthUnit))
        out.add("Known weight " + (try Units.formatWeight(Docs.num(summary, "known_weight_kg"), weightUnit)))
        return out
    }

    /** A pill: its words and its mood. */
    public final class PillText {
        public let text: String
        public let tone: Tone

        public init(_ text: String, _ tone: Tone) {
            self.text = text
            self.tone = tone
        }
    }

    /** The pills beside the figures: the valid rows always, the others when there are any. (Java: `ImportDialog.Wizard.summary`.) */
    public static func summaryPills(_ summary: PyDict?) throws -> JList<PillText> {
        let out = JList<PillText>()
        let valid: Int = try ImportModel.count(summary, "valid")
        out.add(PillText(Format.count(valid) + " valid", Tone.SUCCESS))
        try pill(out, summary, "invalid", " with errors", Tone.DANGER)
        try pill(out, summary, "attention", " need attention", Tone.WARNING)
        try pill(out, summary, "missing_weight_records", " without weight", Tone.NEUTRAL)
        try pill(out, summary, "duplicate_records", " duplicates", Tone.NEUTRAL)
        return out
    }

    private static func pill(_ out: JList<PillText>, _ summary: PyDict?, _ key: String, _ words: String, _ tone: Tone) throws {
        let n: Int = try ImportModel.count(summary, key)
        if n > 0 {
            out.add(PillText(Format.count(n) + words, tone))
        }
    }

    /** The mood of the status of a row. (Java: `ImportDialog.PreviewRow.show`.) */
    public static func rowTone(_ status: String) -> Tone {
        switch status {
        case "error":
            return Tone.DANGER
        case "pending":
            return Tone.NEUTRAL
        case "warning":
            return Tone.WARNING
        default:
            return Tone.SUCCESS
        }
    }

    /** The text to correct in a cell with an error: the value the error names, or what the file has. (Java: `ImportDialog.PreviewRow.show`.) */
    public static func fixValue(_ row: PyDict, _ field: String, _ error: PyDict) throws -> String {
        if let value = jValue(error.get("value")) {
            return jStr(value as Any?)
        }
        return try ImportModel.raw(row, field)
    }

    /** The name of a cell that is corrected. (Java: `ImportDialog.PreviewRow.show`.) */
    public static func fixLabel(_ column: PyDict, _ row: PyDict) -> String {
        return Docs.str(column, "label", "") + ", row " + Js.str(Docs.num(row, "row", 0.0))
    }

    /** Is a correction sent on leaving the cell: the text is another one than shown and than sent last. (Java: `ImportDialog.FixCell.commit`.) */
    public static func sendsFix(_ text: String, _ value: String, _ sent: String?) -> Bool {
        return text != value && text != sent
    }
}
