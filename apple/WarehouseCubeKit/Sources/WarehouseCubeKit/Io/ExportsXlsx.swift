import Foundation

/**
 * The workbooks of the reports: sheets of a header row (bold white on blue, wrapped, frozen)
 * and plain rows under it, with a width for every column of the header.
 */
// PORT: Java writes the workbook with Apache POI. Here the parts of the file are written by hand,
// with the same content as POI gives them.
final class ExportsXlsx {
    private static let MAIN_NS: String = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
    private static let REL_NS: String = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    private static let PACKAGE_NS: String = "http://schemas.openxmlformats.org/package/2006"
    private static let XML_HEAD: String = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
    private static let ERROR_CODES: JSet<String> = JSet<String>.of("#NULL!", "#DIV/0!", "#VALUE!", "#REF!", "#NAME?",
            "#NUM!", "#N/A")

    // The looks of cells: their places in the list of cell formats of the styles part.
    private static let PLAIN: Int = 0
    private static let HEAD: Int = 1
    private static let BOLD: Int = 2

    /** A cell that has been put in: its type as the file names it (none for a formula) and what stands in it. */
    private final class Cell {
        let column: Int
        let type: String
        let inner: String
        var style: Int = ExportsXlsx.PLAIN

        init(_ column: Int, _ type: String, _ inner: String) {
            self.column = column
            self.type = type
            self.inner = inner
        }
    }

    /** A row that is there, by its number counted from 0. */
    private final class Row {
        let number: Int
        let cells: JList<Cell> = JList<Cell>()

        init(_ number: Int) {
            self.number = number
        }
    }

    private final class Sheet {
        let title: String
        let rows: JList<Row> = JList<Row>()
        let widths: JList<Int> = JList<Int>()

        init(_ title: String) {
            self.title = title
        }

        /** The row of a number; nil when there is none. The rows stand in the order of their numbers. */
        func getRow(_ number: Int) -> Row? {
            var lo = 0
            var hi = rows.size()
            while lo < hi {
                let mid = (lo + hi) / 2
                if rows.get(mid).number < number {
                    lo = mid + 1
                } else {
                    hi = mid
                }
            }
            if lo < rows.size() && rows.get(lo).number == number {
                return rows.get(lo)
            }
            return nil
        }
    }

    /** The bytes of a part while it is written. */
    private final class Out {
        var bytes: [UInt8] = []

        init(_ start: String) {
            add(start)
        }

        func add(_ text: String) {
            bytes.append(contentsOf: text.utf8)
        }
    }

    private let sheets: JList<Sheet> = JList<Sheet>()
    private var bold: Bool = false
    private var last: Sheet? = nil
    private var lastRows: JList<PyList> = JList<PyList>()

    // PORT: the texts of the workbook, each once, by their UTF-8 bytes: two texts that Swift holds
    // for equal because they look the same (an accent apart or not) are two texts here, as in Java.
    private let textAt: JMap<[UInt8], Int> = JMap<[UInt8], Int>()
    private let texts: JList<String> = JList<String>()
    private var textCells: Int = 0

    init() {
    }

    /**
     * A float with at most 16 significant digits and no trailing zeros (`127`, `121.9`,
     * `1e+20`): the form in which numbers are stored in the workbook.
     */
    static func sixteenDigits(_ x: Double) -> String {
        if x.isNaN {
            return "nan"
        }
        if x.isInfinite {
            return x > 0 ? "inf" : "-inf"
        }
        if x == 0 {
            return x.sign == .minus ? "-0" : "0"
        }
        let sign: String = x < 0 ? "-" : ""
        let d: JDecimal = JDecimal(x).roundSignificant(16, .halfEven).stripTrailingZeros()
        let exp10: Int = d.digits.count - 1 - d.scale
        if exp10 < -4 || exp10 >= 16 {
            var mantissa: String = ""
            for i in 0..<d.digits.count {
                if i == 1 {
                    mantissa += "."
                }
                mantissa += String(d.digits[i])
            }
            let e: Int = abs(exp10)
            let power: String = (exp10 < 0 ? "-" : "+") + jPad(e, 2)
            return sign + mantissa + "e" + power
        }
        return sign + d.plain()
    }

    /**
     * Text as a cell holds it: at most 32,767 characters, none of the control characters a sheet
     * cannot hold, and line feeds for carriage returns.
     */
    private static func checked(_ given: String) throws -> String {
        var value: String = given
        if value.utf8.count > 32767 && value.unicodeScalars.count > 32767 {
            var kept = String.UnicodeScalarView()
            kept.append(contentsOf: value.unicodeScalars.prefix(32767))
            value = String(kept)
        }
        var returns = false
        for c in value.utf16 {
            if c <= 0x08 || c == 0x0B || c == 0x0C || (c >= 0x0E && c <= 0x1F) {
                throw IllegalStateException(value + " cannot be used in worksheets.")
            }
            if c == 0x0D {
                returns = true
            }
        }
        // A carriage return in a sheet's text is read as a line feed by every reader of the file.
        return returns ? value.jReplace("\r", "\n") : value
    }

    // PORT: helper. Text as it stands in the file: a character that XML cannot hold is a question
    // mark, as POI's writer has it (the control characters have been refused before).
    private static func xml(_ text: String) throws -> String {
        var clean: String = text
        for c in text.utf16 {
            if c == 0xFFFE || c == 0xFFFF {
                clean = text.jReplace(jChar(0xFFFE), "?").jReplace(jChar(0xFFFF), "?")
                break
            }
        }
        return try JXml.escape(clean)
    }

    /** The place of a text in the list of the workbook's texts. */
    private func shared(_ text: String) throws -> Int {
        textCells += 1
        let key: [UInt8] = Array(text.utf8)
        if let at = textAt.get(key) {
            return at
        }
        let at: Int = texts.size()
        let units = Array(text.utf16)
        var tag: String = "<si><t>"
        if let a = units.first, let b = units.last, jIsWhitespace(a) || jIsWhitespace(b) {
            tag = "<si><t xml:space=\"preserve\">"
        }
        texts.add(try tag + ExportsXlsx.xml(text) + "</t></si>")
        textAt.put(key, at)
        return at
    }

    // PORT: helper. Java's `BigInteger.doubleValue()`, which is infinite beyond the floats.
    private static func double(_ big: JBigInt) -> Double {
        let d: Double = big.doubleValue()
        if d.isNaN {
            return big.text.hasPrefix("-") ? -Double.infinity : Double.infinity
        }
        return d
    }

    /**
     * Puts a value in a cell: numbers as numbers, text as text; text that starts with an equals
     * sign is a formula and the names of error values are error values, as a spreadsheet takes
     * them when typed in.
     */
    private func put(_ row: Row, _ column: Int, _ given: Any?) throws {
        guard let value = jValue(given) else {
            return
        }
        if let b = value as? Bool {
            row.cells.add(Cell(column, "b", b ? "<v>1</v>" : "<v>0</v>"))
        } else if Py.isNumber(value) {
            var d: Double = 0.0
            if let big = value as? JBigInt {
                d = ExportsXlsx.double(big)
            } else {
                d = try Py.f(value)
            }
            // PORT: POI makes an error cell of a number that is none, and the Java then writes "nan" or "inf" in it
            let type: String = d.isNaN || d.isInfinite ? "e" : "n"
            row.cells.add(Cell(column, type, "<v>" + ExportsXlsx.sixteenDigits(d) + "</v>"))
        } else if let s = value as? String {
            let text: String = try ExportsXlsx.checked(s)
            let length: Int = text.jLength()
            if length > 1 && text.utf16.first == 61 {        // '='
                let formula: String = try ExportsXlsx.xml(text.jSubstring(1))
                row.cells.add(Cell(column, "", "<f>" + formula + "</f><v></v>"))
            } else if ExportsXlsx.ERROR_CODES.contains(text) {
                row.cells.add(Cell(column, "e", "<v>" + text + "</v>"))
            } else if text.isEmpty {
                row.cells.add(Cell(column, "inlineStr", ""))
            } else {
                // PORT: this refusal is POI's own (it counts UTF-16 units, `checked` counts characters)
                if length > 32767 {
                    throw IllegalArgumentException("The maximum length of cell contents (text) is 32767 characters")
                }
                let at: Int = try shared(text)
                row.cells.add(Cell(column, "s", "<v>" + String(at) + "</v>"))
            }
        } else {
            throw IllegalArgumentException("Cannot convert " + Values.repr(value) + " to Excel")
        }
    }

    /** Adds a sheet: the header, the rows, a width for every header column, the header kept in view. */
    func sheet(_ title: String, _ header: JList<String>, _ rows: JList<PyList>, _ widths: JList<Int>?) throws {
        let ws = Sheet(title)
        sheets.add(ws)
        var at = 0
        let first = Row(at)
        at += 1
        ws.rows.add(first)
        for i in 0..<header.size() {
            try put(first, i, header.get(i))
        }
        for cell in first.cells {
            cell.style = ExportsXlsx.HEAD
        }
        for r in rows {
            let n: Int = at
            at += 1
            if r.isEmpty() {
                continue
            }
            // PORT: this refusal is POI's own: a sheet has no more rows
            if n > 1048575 {
                throw IllegalArgumentException("Invalid row number (" + String(n) + ") outside allowable range (0..1048575)")
            }
            let row = Row(n)
            ws.rows.add(row)
            for i in 0..<r.size() {
                try put(row, i, r.get(i))
            }
        }
        for i in 0..<header.size() {
            let name: String = header.get(i)
            var width: Int = Swift.max(12, Swift.min(40, name.unicodeScalars.count + 4))
            if let w = widths, i < w.length {
                width = w[i]
            }
            ws.widths.add(width)
        }
        last = ws
        lastRows = rows
    }

    /** In the sheet just added: a row that has a first cell and nothing next to it is a title, in bold. */
    func boldTitles() throws {
        bold = true
        for i in 0..<lastRows.size() {
            let r: PyList = lastRows.get(i)
            if r.isEmpty() || !Py.truthy(r.get(0)) || (r.size() > 1 && jValue(r.get(1)) != nil) {
                continue
            }
            guard let row = last?.getRow(i + 1), !row.cells.isEmpty() else {
                continue
            }
            let cell: Cell = row.cells.get(0)
            if cell.column == 0 {
                cell.style = ExportsXlsx.BOLD
            }
        }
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

    private func contentTypes() -> [UInt8] {
        let doc: String = "application/vnd.openxmlformats-officedocument."
        let pack: String = "application/vnd.openxmlformats-package."
        let out = Out(ExportsXlsx.XML_HEAD)
        func part(_ name: String, _ type: String) {
            out.add("<Override PartName=\"" + name + "\" ContentType=\"" + type + "\"/>")
        }
        out.add("<Types xmlns=\"" + ExportsXlsx.PACKAGE_NS + "/content-types\">")
        out.add("<Default Extension=\"rels\" ContentType=\"" + pack + "relationships+xml\"/>")
        out.add("<Default Extension=\"xml\" ContentType=\"application/xml\"/>")
        part("/docProps/app.xml", doc + "extended-properties+xml")
        part("/docProps/core.xml", pack + "core-properties+xml")
        part("/xl/sharedStrings.xml", doc + "spreadsheetml.sharedStrings+xml")
        part("/xl/styles.xml", doc + "spreadsheetml.styles+xml")
        part("/xl/workbook.xml", doc + "spreadsheetml.sheet.main+xml")
        for i in 0..<sheets.size() {
            part("/xl/worksheets/sheet" + String(i + 1) + ".xml", doc + "spreadsheetml.worksheet+xml")
        }
        out.add("</Types>")
        return out.bytes
    }

    private static func relation(_ id: Int, _ type: String, _ target: String) -> String {
        let start: String = "<Relationship Id=\"rId" + String(id) + "\" Type=\"" + type
        return start + "\" Target=\"" + target + "\"/>"
    }

    private func packageRelations() -> [UInt8] {
        let core: String = ExportsXlsx.PACKAGE_NS + "/relationships/metadata/core-properties"
        let out = Out(ExportsXlsx.XML_HEAD)
        out.add("<Relationships xmlns=\"" + ExportsXlsx.PACKAGE_NS + "/relationships\">")
        out.add(ExportsXlsx.relation(1, ExportsXlsx.REL_NS + "/officeDocument", "xl/workbook.xml"))
        out.add(ExportsXlsx.relation(2, ExportsXlsx.REL_NS + "/extended-properties", "docProps/app.xml"))
        out.add(ExportsXlsx.relation(3, core, "docProps/core.xml"))
        out.add("</Relationships>")
        return out.bytes
    }

    // PORT: POI names itself as the application and the author of the file; here it is the program.
    private func appProperties() -> [UInt8] {
        let out = Out(ExportsXlsx.XML_HEAD)
        out.add("<Properties xmlns=\"http://schemas.openxmlformats.org/officeDocument/2006/extended-properties\">")
        out.add("<Application>" + Exports.APPLICATION + "</Application></Properties>")
        return out.bytes
    }

    private func coreProperties() throws -> [UInt8] {
        let t: JLocalDateTime = try JLocalDateTime.fromEpochSecond(jLong(Date().timeIntervalSince1970.rounded(.down)))
        let day: String = jPad(t.year, 4) + "-" + jPad(t.month, 2) + "-" + jPad(t.day, 2)
        let time: String = jPad(t.hour, 2) + ":" + jPad(t.minute, 2) + ":" + jPad(t.second, 2)
        let out = Out(ExportsXlsx.XML_HEAD)
        out.add("<cp:coreProperties xmlns:cp=\"" + ExportsXlsx.PACKAGE_NS + "/metadata/core-properties\"")
        out.add(" xmlns:dc=\"http://purl.org/dc/elements/1.1/\" xmlns:dcterms=\"http://purl.org/dc/terms/\"")
        out.add(" xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\">")
        out.add("<dc:creator>" + Exports.APPLICATION + "</dc:creator>")
        out.add("<dcterms:created xsi:type=\"dcterms:W3CDTF\">" + day + "T" + time + "Z</dcterms:created>")
        out.add("</cp:coreProperties>")
        return out.bytes
    }

    private func workbook() throws -> [UInt8] {
        let out = Out(ExportsXlsx.XML_HEAD)
        out.add("<workbook xmlns=\"" + ExportsXlsx.MAIN_NS + "\" xmlns:r=\"" + ExportsXlsx.REL_NS + "\">")
        out.add("<workbookPr date1904=\"0\"/><bookViews><workbookView activeTab=\"0\"/></bookViews><sheets>")
        for i in 0..<sheets.size() {
            let name: String = try ExportsXlsx.xml(sheets.get(i).title)
            out.add("<sheet name=\"" + name + "\" sheetId=\"" + String(i + 1) + "\"")
            out.add(" r:id=\"rId" + String(i + 3) + "\"/>")
        }
        out.add("</sheets></workbook>")
        return out.bytes
    }

    private func workbookRelations() -> [UInt8] {
        let out = Out(ExportsXlsx.XML_HEAD)
        out.add("<Relationships xmlns=\"" + ExportsXlsx.PACKAGE_NS + "/relationships\">")
        out.add(ExportsXlsx.relation(1, ExportsXlsx.REL_NS + "/sharedStrings", "sharedStrings.xml"))
        out.add(ExportsXlsx.relation(2, ExportsXlsx.REL_NS + "/styles", "styles.xml"))
        for i in 0..<sheets.size() {
            let target: String = "worksheets/sheet" + String(i + 1) + ".xml"
            out.add(ExportsXlsx.relation(i + 3, ExportsXlsx.REL_NS + "/worksheet", target))
        }
        out.add("</Relationships>")
        return out.bytes
    }

    /**
     * The looks: the plain one (the theme's text colour, the style named "Normal"), the header
     * (bold white on blue, wrapped, centred in its height) and, when it is used, bold titles.
     */
    private func styles() -> [UInt8] {
        let out = Out(ExportsXlsx.XML_HEAD)
        out.add("<styleSheet xmlns=\"" + ExportsXlsx.MAIN_NS + "\">")
        out.add("<fonts count=\"" + (bold ? "3" : "2") + "\">")
        out.add("<font><sz val=\"11\"/><color theme=\"1\"/><name val=\"Calibri\"/><family val=\"2\"/><scheme val=\"minor\"/></font>")
        // fonts that state only that they are bold, and their colour when there is one
        out.add("<font><b val=\"1\"/><color rgb=\"00FFFFFF\"/></font>")
        if bold {
            out.add("<font><b val=\"1\"/></font>")
        }
        out.add("</fonts><fills count=\"3\">")
        out.add("<fill><patternFill patternType=\"none\"/></fill>")
        out.add("<fill><patternFill patternType=\"darkGray\"/></fill>")
        out.add("<fill><patternFill patternType=\"solid\"><fgColor rgb=\"001C64D0\"/><bgColor rgb=\"00000000\"/></patternFill></fill>")
        out.add("</fills><borders count=\"1\"><border><left/><right/><top/><bottom/><diagonal/></border></borders>")
        out.add("<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>")
        out.add("<cellXfs count=\"" + (bold ? "3" : "2") + "\">")
        out.add("<xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/>")
        out.add("<xf numFmtId=\"0\" fontId=\"1\" fillId=\"2\" borderId=\"0\" xfId=\"0\" applyFont=\"1\" applyFill=\"1\"")
        out.add(" applyAlignment=\"1\"><alignment vertical=\"center\" wrapText=\"1\"/></xf>")
        if bold {
            out.add("<xf numFmtId=\"0\" fontId=\"2\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyFont=\"1\"/>")
        }
        out.add("</cellXfs><cellStyles count=\"1\"><cellStyle name=\"Normal\" xfId=\"0\" builtinId=\"0\"/></cellStyles>")
        out.add("</styleSheet>")
        return out.bytes
    }

    private func sharedStrings() -> [UInt8] {
        let out = Out(ExportsXlsx.XML_HEAD)
        out.add("<sst xmlns=\"" + ExportsXlsx.MAIN_NS + "\" count=\"" + String(textCells) + "\"")
        out.add(" uniqueCount=\"" + String(texts.size()) + "\">")
        for t in texts {
            out.add(t)
        }
        out.add("</sst>")
        return out.bytes
    }

    private func worksheet(_ ws: Sheet, _ selected: Bool) -> [UInt8] {
        var columns = 1
        var lines = 1
        for row in ws.rows {
            lines = Swift.max(lines, row.number + 1)
            for cell in row.cells {
                columns = Swift.max(columns, cell.column + 1)
            }
        }
        // the letters of the columns are asked for at every cell
        let names = JList<String>()
        for i in 0..<columns {
            names.add(ExportsXlsx.letters(i))
        }
        let out = Out(ExportsXlsx.XML_HEAD)
        out.add("<worksheet xmlns=\"" + ExportsXlsx.MAIN_NS + "\">")
        out.add("<dimension ref=\"A1:" + names.get(columns - 1) + String(lines) + "\"/>")
        out.add("<sheetViews><sheetView" + (selected ? " tabSelected=\"1\"" : "") + " workbookViewId=\"0\">")
        out.add("<pane ySplit=\"1\" topLeftCell=\"A2\" activePane=\"bottomLeft\" state=\"frozen\"/>")
        out.add("<selection pane=\"bottomLeft\"/></sheetView></sheetViews><sheetFormatPr defaultRowHeight=\"15\"/>")
        if !ws.widths.isEmpty() {
            out.add("<cols>")
            for i in 0..<ws.widths.size() {
                let n: String = String(i + 1)
                out.add("<col min=\"" + n + "\" max=\"" + n + "\" width=\"" + String(ws.widths.get(i)))
                out.add("\" customWidth=\"1\"/>")
            }
            out.add("</cols>")
        }
        out.add("<sheetData>")
        for row in ws.rows {
            let n: String = String(row.number + 1)
            out.add("<row r=\"" + n + "\">")
            for cell in row.cells {
                out.add("<c r=\"")
                out.add(names.get(cell.column))
                out.add(n)
                if cell.style != ExportsXlsx.PLAIN {
                    out.add("\" s=\"")
                    out.add(String(cell.style))
                }
                if !cell.type.isEmpty {
                    out.add("\" t=\"")
                    out.add(cell.type)
                }
                out.add("\">")
                out.add(cell.inner)
                out.add("</c>")
            }
            out.add("</row>")
        }
        out.add("</sheetData>")
        out.add("<pageMargins left=\"0.7\" right=\"0.7\" top=\"0.75\" bottom=\"0.75\" header=\"0.3\" footer=\"0.3\"/>")
        out.add("</worksheet>")
        return out.bytes
    }

    func bytes() throws -> [UInt8] {
        let zip = ZipWriter()
        try zip.add("[Content_Types].xml", contentTypes())
        try zip.add("_rels/.rels", packageRelations())
        try zip.add("docProps/app.xml", appProperties())
        try zip.add("docProps/core.xml", coreProperties())
        try zip.add("xl/workbook.xml", workbook())
        try zip.add("xl/_rels/workbook.xml.rels", workbookRelations())
        try zip.add("xl/styles.xml", styles())
        try zip.add("xl/sharedStrings.xml", sharedStrings())
        for i in 0..<sheets.size() {
            try zip.add("xl/worksheets/sheet" + String(i + 1) + ".xml", worksheet(sheets.get(i), i == 0))
        }
        return try zip.finish()
    }
}
