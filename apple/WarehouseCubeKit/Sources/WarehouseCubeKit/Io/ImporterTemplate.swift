import Foundation

/** Writes the import template as an Excel workbook. */
// PORT: Java writes the workbook with Apache POI. Here the parts of the file are written by hand,
// with the same content as POI gives them (as in `ExportsXlsx`).
enum ImporterTemplate {

    private static let MAIN_NS: String = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
    private static let REL_NS: String = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    private static let PACKAGE_NS: String = "http://schemas.openxmlformats.org/package/2006"
    private static let XML_HEAD: String = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"

    // The looks of cells: their places in the list of cell formats of the styles part.
    private static let PLAIN: Int = 0
    private static let HEAD: Int = 1
    private static let TITLE: Int = 2

    private static let README: JList<String> = JList<String>.of(
        "WarehouseCubeApp freight import template",
        "",
        "One row per kind of freight. Only Length, Width and Height are required; Quantity is 1 when the column is missing.",
        "Delete the example rows before importing your own freight.",
        "",
        "Units: the size and weight columns name their unit in the header, e.g. 'Length (in)'. If you rename a",
        "header so that it no longer names a unit, the application asks you for the unit. It never guesses.",
        "",
        "Weight: leave it empty if it is not known. Such freight is planned by size only, and the plan says so.",
        "Stackable / Upright only / Fragile / Floor only: yes or no.",
        "Max stacking weight: the weight one unit can carry on top of it.",
        "Max stacking layers: how many units high a stack may be, counting the bottom one.",
        "Allowed rotations: any (any side up), upright (this side up; may be turned on the floor), fixed (do not turn).",
        "Delivery stop: 1 = first delivery. Priority: higher numbers load first when not everything fits.",
        "Freight type: carton, pallet, crate, long, appliance, furniture, irregular.",
        "Product category: free text; used for stacking-compatibility rules and for colouring the 3D view.",
        "",
        "Packing and pallets (all optional):",
        "Quantity is the quantity ordered. Quantity packed: how many of them are packed so far (or give a",
        "'Quantity remaining' or a 'Packing status' column: Packed / In Packing).",
        "Pallet label: the label of the pallet this row's packed boxes stand on. Several rows may name one pallet",
        "(a mixed pallet), and one order line may be on several pallets: repeat the row with the same Order number,",
        "Order line and SKU, and give the boxes on each pallet in Quantity packed.")

    /** A cell that has been put in: its column counted from 0, its type as the file names it and what stands in it. */
    private final class Cell {
        let column: Int
        let type: String
        let inner: String
        var style: Int = ImporterTemplate.PLAIN

        init(_ column: Int, _ type: String, _ inner: String) {
            self.column = column
            self.type = type
            self.inner = inner
        }
    }

    /** A sheet: its rows one after the other, the widths of its first columns, and whether the first row is a header. */
    private final class Sheet {
        let title: String
        let rows: JList<JList<Cell>> = JList<JList<Cell>>()
        let widths: JList<Int> = JList<Int>()
        /** The first row is 32 points high and stays in view. */
        var header: Bool = false

        init(_ title: String) {
            self.title = title
        }
    }

    /** The texts of the workbook, each once. */
    private final class Texts {
        // PORT: by their UTF-8 bytes: two texts that Swift holds for equal because they look the
        // same (an accent apart or not) are two texts here, as in Java.
        private let places: JMap<[UInt8], Int> = JMap<[UInt8], Int>()
        let entries: JList<String> = JList<String>()
        /** How many cells hold a text. */
        var uses: Int = 0

        init() {
        }

        /** The place of a text in the list. */
        func place(_ text: String) -> Int {
            uses += 1
            let key: [UInt8] = Array(text.utf8)
            if let at = places.get(key) {
                return at
            }
            let at: Int = entries.size()
            var open: String = "<si><t>"
            if let a = text.utf16.first, let b = text.utf16.last, jIsWhitespace(a) || jIsWhitespace(b) {
                open = "<si><t xml:space=\"preserve\">"
            }
            entries.add(open + JXml.escape(text) + "</t></si>")
            places.put(key, at)
            return at
        }
    }

    /**
     * Puts a value in a cell. Whole numbers are stored without a decimal point, so that they are
     * whole numbers again when the workbook is read; an empty text is a cell without content.
     */
    private static func put(_ row: JList<Cell>, _ column: Int, _ given: Any?, _ texts: Texts) throws {
        guard let value = jValue(given) else {
            return
        }
        if let b = value as? Bool {
            row.add(Cell(column, "b", b ? "<v>1</v>" : "<v>0</v>"))
        } else if Py.isInt(value) {
            row.add(Cell(column, "n", "<v>" + jStr(value) + "</v>"))
        } else if let d = value as? Double {
            // PORT: POI makes an error cell of a number that is none, and the Java then writes "nan" or "inf" in it
            let type: String = d.isNaN || d.isInfinite ? "e" : "n"
            let digits: String = try sixteenDigits(d)
            row.add(Cell(column, type, "<v>" + digits + "</v>"))
        } else {
            let text: String = jStr(value)
            if text.isEmpty {
                row.add(Cell(column, "inlineStr", ""))
            } else {
                // PORT: this refusal is POI's own
                if text.jLength() > 32767 {
                    throw IllegalArgumentException("The maximum length of cell contents (text) is 32767 characters")
                }
                row.add(Cell(column, "s", "<v>" + String(texts.place(text)) + "</v>"))
            }
        }
    }

    /**
     * A float with at most 16 significant digits and no trailing zeros (`127`, `121.9`,
     * `1e+20`): the form in which numbers are stored in the workbook.
     */
    // PORT: the Java has the same method here and in `ExportsXlsx`; it is written out once, there.
    static func sixteenDigits(_ x: Double) throws -> String {
        return try ExportsXlsx.sixteenDigits(x)
    }

    private static func append(_ sheet: Sheet, _ values: AnyJList, _ texts: Texts) throws {
        let row = JList<Cell>()
        sheet.rows.add(row)
        let items: [Any?] = values.anyItems()
        for i in 0..<items.count {
            try put(row, i, items[i], texts)
        }
    }

    static func workbook(_ table: Importer.TemplateTable, _ examples: Bool, _ extraRows: JList<PyList>?) throws -> [UInt8] {
        let texts = Texts()
        let ws = Sheet("Freight")
        try append(ws, table.header, texts)
        let rows = JList<PyList>(table.rows)
        if let extra = extraRows {
            rows.addAll(extra)
        }
        for r in rows {
            try append(ws, r, texts)
        }
        for cell in ws.rows.get(0) {
            cell.style = HEAD
        }
        for name in table.header {
            ws.widths.add(Swift.max(12, Swift.min(34, name.unicodeScalars.count + 4)))
        }
        ws.header = true

        let notes = Sheet("Read me")
        for i in 0..<README.size() {
            let line: String = i == 3 && !examples ? "" : README.get(i)
            try append(notes, JList<String>.of(line), texts)
        }
        notes.widths.add(110)
        for cell in notes.rows.get(0) {
            cell.style = TITLE
        }

        let sheets = JList<Sheet>.of(ws, notes)
        let zip = ZipWriter()
        zip.add("[Content_Types].xml", jUtf8(contentTypes(sheets)))
        zip.add("_rels/.rels", jUtf8(packageRelations()))
        zip.add("docProps/app.xml", jUtf8(appProperties()))
        zip.add("docProps/core.xml", jUtf8(try coreProperties()))
        zip.add("xl/workbook.xml", jUtf8(workbookPart(sheets)))
        zip.add("xl/_rels/workbook.xml.rels", jUtf8(workbookRelations(sheets)))
        zip.add("xl/styles.xml", jUtf8(styles()))
        zip.add("xl/sharedStrings.xml", jUtf8(sharedStrings(texts)))
        for i in 0..<sheets.size() {
            zip.add("xl/worksheets/sheet" + String(i + 1) + ".xml", jUtf8(worksheet(sheets.get(i), i == 0)))
        }
        return zip.finish()
    }

    // ------------------------------------------------------------------------------- the parts
    /** The letters of a column counted from 0: `A`, `Z`, `AA`. */
    private static func letters(_ column: Int) -> String {
        var out: [UInt8] = []
        var n: Int = column + 1
        while n > 0 {
            out.insert(UInt8(65 + (n - 1) % 26), at: 0)
            n = (n - 1) / 26
        }
        return String(decoding: out, as: UTF8.self)
    }

    private static func part(_ name: String, _ type: String) -> String {
        return "<Override PartName=\"" + name + "\" ContentType=\"" + type + "\"/>"
    }

    private static func contentTypes(_ sheets: JList<Sheet>) -> String {
        let doc: String = "application/vnd.openxmlformats-officedocument."
        let pack: String = "application/vnd.openxmlformats-package."
        var out: String = XML_HEAD
        out += "<Types xmlns=\"" + PACKAGE_NS + "/content-types\">"
        out += "<Default Extension=\"rels\" ContentType=\"" + pack + "relationships+xml\"/>"
        out += "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
        out += part("/docProps/app.xml", doc + "extended-properties+xml")
        out += part("/docProps/core.xml", pack + "core-properties+xml")
        out += part("/xl/sharedStrings.xml", doc + "spreadsheetml.sharedStrings+xml")
        out += part("/xl/styles.xml", doc + "spreadsheetml.styles+xml")
        out += part("/xl/workbook.xml", doc + "spreadsheetml.sheet.main+xml")
        for i in 0..<sheets.size() {
            out += part("/xl/worksheets/sheet" + String(i + 1) + ".xml", doc + "spreadsheetml.worksheet+xml")
        }
        out += "</Types>"
        return out
    }

    private static func relation(_ id: Int, _ type: String, _ target: String) -> String {
        let start: String = "<Relationship Id=\"rId" + String(id) + "\" Type=\"" + type
        return start + "\" Target=\"" + target + "\"/>"
    }

    private static func packageRelations() -> String {
        var out: String = XML_HEAD
        out += "<Relationships xmlns=\"" + PACKAGE_NS + "/relationships\">"
        out += relation(1, REL_NS + "/officeDocument", "xl/workbook.xml")
        out += relation(2, REL_NS + "/extended-properties", "docProps/app.xml")
        out += relation(3, PACKAGE_NS + "/relationships/metadata/core-properties", "docProps/core.xml")
        out += "</Relationships>"
        return out
    }

    // PORT: POI names itself as the application and the author of the file; here it is the program.
    private static func appProperties() -> String {
        var out: String = XML_HEAD
        out += "<Properties xmlns=\"http://schemas.openxmlformats.org/officeDocument/2006/extended-properties\">"
        out += "<Application>" + JXml.escape(Exports.APPLICATION) + "</Application></Properties>"
        return out
    }

    private static func coreProperties() throws -> String {
        let second: Int = jLong(Date().timeIntervalSince1970.rounded(.down))
        let t: JLocalDateTime = try JLocalDateTime.fromEpochSecond(second)
        let day: String = jPad(t.year, 4) + "-" + jPad(t.month, 2) + "-" + jPad(t.day, 2)
        let time: String = jPad(t.hour, 2) + ":" + jPad(t.minute, 2) + ":" + jPad(t.second, 2)
        var out: String = XML_HEAD
        out += "<cp:coreProperties xmlns:cp=\"" + PACKAGE_NS + "/metadata/core-properties\""
        out += " xmlns:dc=\"http://purl.org/dc/elements/1.1/\" xmlns:dcterms=\"http://purl.org/dc/terms/\""
        out += " xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\">"
        out += "<dc:creator>" + JXml.escape(Exports.APPLICATION) + "</dc:creator>"
        out += "<dcterms:created xsi:type=\"dcterms:W3CDTF\">" + day + "T" + time + "Z</dcterms:created>"
        out += "</cp:coreProperties>"
        return out
    }

    private static func workbookPart(_ sheets: JList<Sheet>) -> String {
        var out: String = XML_HEAD
        out += "<workbook xmlns=\"" + MAIN_NS + "\" xmlns:r=\"" + REL_NS + "\">"
        out += "<workbookPr date1904=\"0\"/><bookViews><workbookView activeTab=\"0\"/></bookViews><sheets>"
        for i in 0..<sheets.size() {
            out += "<sheet name=\"" + JXml.escape(sheets.get(i).title) + "\" sheetId=\"" + String(i + 1) + "\""
            out += " r:id=\"rId" + String(i + 3) + "\"/>"
        }
        out += "</sheets></workbook>"
        return out
    }

    private static func workbookRelations(_ sheets: JList<Sheet>) -> String {
        var out: String = XML_HEAD
        out += "<Relationships xmlns=\"" + PACKAGE_NS + "/relationships\">"
        out += relation(1, REL_NS + "/sharedStrings", "sharedStrings.xml")
        out += relation(2, REL_NS + "/styles", "styles.xml")
        for i in 0..<sheets.size() {
            out += relation(i + 3, REL_NS + "/worksheet", "worksheets/sheet" + String(i + 1) + ".xml")
        }
        out += "</Relationships>"
        return out
    }

    /**
     * The looks: the one every cell starts from (the theme's text colour, the style named "Normal"),
     * the header (bold white on blue, wrapped, centred in its height) and the title of the notes
     * (bold, 13 points).
     */
    private static func styles() -> String {
        var out: String = XML_HEAD
        out += "<styleSheet xmlns=\"" + MAIN_NS + "\"><fonts count=\"3\">"
        out += "<font><sz val=\"11\"/><color theme=\"1\"/><name val=\"Calibri\"/><family val=\"2\"/>"
        out += "<scheme val=\"minor\"/></font>"
        // fonts that state only what is asked for: bold, and a colour or a size
        out += "<font><b val=\"1\"/><color rgb=\"00FFFFFF\"/></font>"
        out += "<font><b val=\"1\"/><sz val=\"13\"/></font>"
        out += "</fonts><fills count=\"3\">"
        out += "<fill><patternFill patternType=\"none\"/></fill>"
        out += "<fill><patternFill patternType=\"darkGray\"/></fill>"
        out += "<fill><patternFill patternType=\"solid\"><fgColor rgb=\"001C64D0\"/><bgColor rgb=\"00000000\"/>"
        out += "</patternFill></fill></fills>"
        out += "<borders count=\"1\"><border><left/><right/><top/><bottom/><diagonal/></border></borders>"
        out += "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>"
        out += "<cellXfs count=\"3\">"
        out += "<xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/>"
        out += "<xf numFmtId=\"0\" fontId=\"1\" fillId=\"2\" borderId=\"0\" xfId=\"0\" applyFont=\"1\" applyFill=\"1\""
        out += " applyAlignment=\"1\"><alignment vertical=\"center\" wrapText=\"1\"/></xf>"
        out += "<xf numFmtId=\"0\" fontId=\"2\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyFont=\"1\"/>"
        out += "</cellXfs><cellStyles count=\"1\"><cellStyle name=\"Normal\" xfId=\"0\" builtinId=\"0\"/></cellStyles>"
        out += "</styleSheet>"
        return out
    }

    private static func sharedStrings(_ texts: Texts) -> String {
        var out: String = XML_HEAD
        out += "<sst xmlns=\"" + MAIN_NS + "\" count=\"" + String(texts.uses) + "\""
        out += " uniqueCount=\"" + String(texts.entries.size()) + "\">"
        for t in texts.entries {
            out += t
        }
        out += "</sst>"
        return out
    }

    private static func worksheet(_ ws: Sheet, _ selected: Bool) -> String {
        var columns = 1
        for row in ws.rows {
            for cell in row {
                columns = Swift.max(columns, cell.column + 1)
            }
        }
        var out: String = XML_HEAD
        out += "<worksheet xmlns=\"" + MAIN_NS + "\">"
        out += "<dimension ref=\"A1:" + letters(columns - 1) + String(ws.rows.size()) + "\"/>"
        out += "<sheetViews><sheetView" + (selected ? " tabSelected=\"1\"" : "") + " workbookViewId=\"0\">"
        if ws.header {
            out += "<pane ySplit=\"1\" topLeftCell=\"A2\" activePane=\"bottomLeft\" state=\"frozen\"/>"
            out += "<selection pane=\"bottomLeft\"/>"
        }
        out += "</sheetView></sheetViews><sheetFormatPr defaultRowHeight=\"15\"/><cols>"
        for i in 0..<ws.widths.size() {
            let n: String = String(i + 1)
            out += "<col min=\"" + n + "\" max=\"" + n + "\" width=\"" + String(ws.widths.get(i))
            out += "\" customWidth=\"1\"/>"
        }
        out += "</cols><sheetData>"
        for i in 0..<ws.rows.size() {
            let n: String = String(i + 1)
            out += "<row r=\"" + n + "\"" + (i == 0 && ws.header ? " ht=\"32\" customHeight=\"1\">" : ">")
            for cell in ws.rows.get(i) {
                out += "<c r=\"" + letters(cell.column) + n + "\""
                if cell.style != PLAIN {
                    out += " s=\"" + String(cell.style) + "\""
                }
                out += " t=\"" + cell.type + "\">" + cell.inner + "</c>"
            }
            out += "</row>"
        }
        out += "</sheetData>"
        out += "<pageMargins left=\"0.7\" right=\"0.7\" top=\"0.75\" bottom=\"0.75\" header=\"0.3\" footer=\"0.3\"/>"
        out += "</worksheet>"
        return out
    }
}
