import Foundation
import XCTest
@testable import WarehouseCubeKit

/**
 * What the reference tests of `Exports` share: the recorded cases, the fixed clock they
 * were recorded with, and the descriptions of workbooks and PDF files that are compared.
 */
enum ExportsFixture {
    static let GOLDEN: String = "io/exports/"

    /** The clock of the program, put back when a test has ended. */
    private static let CLOCK: () throws -> JLocalDateTime = Exports.clock

    /** The reports were recorded at 2026-01-31 09:05. */
    static func fixClock() {
        _ = CLOCK
        Exports.clock = { () throws -> JLocalDateTime in
            return try JLocalDateTime.of(2026, 1, 31, 9, 5, 7)
        }
    }

    // PORT: helper. In Java every test class ends with its own class loader's clock; here the next one would find it.
    static func restore() {
        Exports.clock = CLOCK
        Exports.wire(nil)
    }

    static func resource(_ path: String) throws -> [UInt8] {
        return try jReadBytes(Golden.url(GOLDEN + path).path)
    }

    static func load(_ path: String) throws -> Any? {
        var raw: [UInt8] = try resource(path)
        if path.hasSuffix(".gz") {
            raw = try JZip.gunzip(raw)
        }
        return try Json.loads(String(decoding: raw, as: UTF8.self))
    }

    static func loadMap(_ path: String) throws -> PyDict {
        return try Py.map(load(path))
    }

    private static let PROJECTS: JMap<String, String> = JMap<String, String>()

    /** A fresh copy of a recorded project. */
    static func project(_ key: Any?) throws -> PyDict {
        let text: String = try PROJECTS.computeIfAbsent(Py.s(key)) { (k: String) throws -> String in
            let raw: [UInt8] = try resource("projects/" + k + ".json.gz")
            return String(decoding: try JZip.gunzip(raw), as: UTF8.self)
        }
        return try Py.map(Json.loads(text))
    }

    static func names(_ kind: String) throws -> JList<String> {
        let out = JList<String>()
        for n in try Py.list(loadMap("index.json").get(kind)) {
            out.add(try Py.s(n))
        }
        return out
    }

    /**
     * The result of a report as the reference records it: the value, `{"error": message}`
     * when the report refuses with a message, `{"crash": ...}` when it breaks down.
     */
    static func outcome(_ call: () throws -> Any?) throws -> Any? {
        do {
            return try call()
        } catch let e as JException {
            let refused: Bool = e is IllegalArgumentException && !(e is NumberFormatException)
            if refused {
                return Py.dict("error", e.getMessage())
            }
            let kind: String = String(describing: type(of: e))
            return Py.dict("crash", kind, "message", e.getMessage() ?? "null")
        }
    }

    static func isCrash(_ recorded: Any?) -> Bool {
        if let m = jValue(recorded) as? PyDict {
            return m.containsKey("crash")
        }
        return false
    }

    static func isError(_ recorded: Any?) -> Bool {
        if let m = jValue(recorded) as? PyDict {
            return m.containsKey("error")
        }
        return false
    }

    // PORT: helpers. What the parameterised tests of Java share: the bytes of a report, what a
    // failure must look like, and the loop over the cases, which gathers every case that differs.
    static func bytes(_ actual: Any?) -> [UInt8]? {
        return jValue(actual) as? [UInt8]
    }

    static func brief(_ v: Any?) -> String {
        if let b = bytes(v) {
            return String(b.count) + " bytes"
        }
        let s: String = jStr(v)
        return s.jLength() > 200 ? s.jSubstring(0, 200) : s
    }

    static func sameFailure(_ recorded: Any?, _ actual: Any?, _ what: String) throws {
        if isError(recorded) {
            try CoreCases.assertEqualsOrThrow(recorded, actual, what)
        } else {
            try CoreCases.assertTrueOrThrow(isCrash(actual), what + ": the original breaks down (" + brief(recorded) + "), here: "
                    + brief(actual))
        }
    }

    static func mapOrNull(_ v: Any?) throws -> PyDict? {
        return try Py.mapN(v)
    }

    static func eachCase(_ kind: String, _ body: (String) throws -> Void) throws {
        let failures = JList<String>()
        var cases = 0
        var failed = 0
        for name in try names(kind) {
            cases += 1
            do {
                try body(name)
            } catch let e as JException {
                failed += 1
                if failures.size() < 6 {
                    failures.add(name + ": " + e.description)
                }
            }
        }
        XCTAssertTrue(cases > 0, "no cases of " + kind)
        if failed > 0 {
            XCTFail(String(failed) + " of " + String(cases) + " cases differ:\n" + jJoin("\n", failures))
        }
    }

    // ------------------------------------------------------------------------- workbooks
    // PORT: Java reads the workbook with Apache POI; here its parts are read as they lie in the file.

    private static func child(_ e: XmlElement?, _ name: String) -> XmlElement? {
        guard let x = e else {
            return nil
        }
        for c in x.children where c.localName == name {
            return c
        }
        return nil
    }

    private static func children(_ e: XmlElement?, _ name: String) -> JList<XmlElement> {
        let out = JList<XmlElement>()
        if let x = e {
            for c in x.children where c.localName == name {
                out.add(c)
            }
        }
        return out
    }

    private static func truth(_ text: String?, _ missing: Bool) -> Bool {
        guard let s = text else {
            return missing
        }
        return s == "1" || s == "true" || s == "on"
    }

    private static func color(_ given: XmlElement?) -> String? {
        guard let c = given else {
            return nil
        }
        if let rgb = c.attribute("rgb") {
            return "rgb:" + rgb.uppercased()
        }
        if let theme = c.attribute("theme") {
            return "theme:" + theme
        }
        if let indexed = c.attribute("indexed") {
            return "indexed:" + indexed
        }
        return "rgb:00000000"
    }

    private static func fillColor(_ c: XmlElement?) -> String {
        return color(c) ?? "rgb:00000000"
    }

    /** The parts of the styles that cells refer to by number. */
    private final class Styles {
        let formats: JMap<Int, String> = JMap<Int, String>()
        let fonts: JList<XmlElement>
        let fills: JList<XmlElement>
        let borders: JList<XmlElement>
        let cells: JList<XmlElement>

        init(_ root: XmlElement) throws {
            fonts = ExportsFixture.children(ExportsFixture.child(root, "fonts"), "font")
            fills = ExportsFixture.children(ExportsFixture.child(root, "fills"), "fill")
            borders = ExportsFixture.children(ExportsFixture.child(root, "borders"), "border")
            cells = ExportsFixture.children(ExportsFixture.child(root, "cellXfs"), "xf")
            for f in ExportsFixture.children(ExportsFixture.child(root, "numFmts"), "numFmt") {
                let id: Int = try jParseInt(jNeed(f.attribute("numFmtId")))
                formats.put(id, try jNeed(f.attribute("formatCode")))
            }
        }
    }

    private static func number(_ e: XmlElement, _ name: String) throws -> Int {
        guard let text = e.attribute(name) else {
            return 0
        }
        return try jParseInt(text)
    }

    /** An attribute of the first element of a name; nil when either is missing. */
    private static func value(_ e: XmlElement?, _ name: String, _ attribute: String) -> String? {
        return child(e, name)?.attribute(attribute)
    }

    private static func flag(_ e: XmlElement, _ name: String) -> Bool {
        guard let x = child(e, name) else {
            return false
        }
        return truth(x.attribute("val"), true)
    }

    private static func style(_ styles: Styles, _ index: Int) throws -> PyDict {
        let xf: XmlElement = try styles.cells.getChecked(index)
        let out = PyDict()
        let format: Int = try number(xf, "numFmtId")
        // PORT: of the built-in formats only the one the reports use has its name here
        out.put("number_format", styles.formats.get(format) ?? (format == 0 ? "General" : "built-in " + String(format)))
        let f: XmlElement = try styles.fonts.getChecked(number(xf, "fontId"))
        let font = PyDict()
        font.put("name", value(f, "name", "val"))
        var size: Double? = nil
        if let text = value(f, "sz", "val") {
            size = try jParseDouble(text)
        }
        font.put("size", size)
        font.put("bold", flag(f, "b"))
        font.put("italic", flag(f, "i"))
        var underline: String? = nil
        if let u = child(f, "u") {
            underline = u.attribute("val") ?? "single"
        }
        font.put("underline", underline)
        font.put("strike", flag(f, "strike"))
        font.put("color", color(child(f, "color")))
        out.put("font", font)
        let pattern: XmlElement? = child(try styles.fills.getChecked(number(xf, "fillId")), "patternFill")
        let fill = PyDict()
        let type: String? = pattern?.attribute("patternType")
        fill.put("type", type == "none" ? nil : type)
        fill.put("fg", fillColor(child(pattern, "fgColor")))
        fill.put("bg", fillColor(child(pattern, "bgColor")))
        out.put("fill", fill)
        let a: XmlElement? = child(xf, "alignment")
        let alignment = PyDict()
        alignment.put("horizontal", a?.attribute("horizontal"))
        alignment.put("vertical", a?.attribute("vertical"))
        alignment.put("wrap", truth(a?.attribute("wrapText"), false))
        alignment.put("rotation", try jParseInt(a?.attribute("textRotation") ?? "0"))
        alignment.put("indent", try jParseInt(a?.attribute("indent") ?? "0"))
        out.put("alignment", alignment)
        let border = PyList()
        let b: XmlElement = try styles.borders.getChecked(number(xf, "borderId"))
        for side in ["left", "right", "top", "bottom"] {
            border.add(value(b, side, "style"))
        }
        out.put("border", border)
        return out
    }

    /** A number as a reader of the file takes it: whole unless it is written with a point or an exponent. */
    private static func number(_ text: String) throws -> Any? {
        if text.jIndexOf(".") >= 0 || text.jIndexOf("e") >= 0 || text.jIndexOf("E") >= 0 {
            return try jParseDouble(text)
        }
        return try jParseLong(text)
    }

    /** `_x000D_` in the text of a sheet stands for the character with that number. */
    private static func unescaped(_ text: String) -> String {
        if text.jIndexOf("_x") < 0 {
            return text
        }
        let u: [UInt16] = Array(text.utf16)
        var out: [UInt16] = []
        var i = 0
        while i < u.count {
            if i + 7 <= u.count && u[i] == 95 && u[i + 1] == 120 && u[i + 6] == 95 {
                var code = 0
                for k in 2..<6 {
                    let d: Int = jDigit(Int(u[i + k]), 16)
                    code = d < 0 || code < 0 ? -1 : code * 16 + d
                }
                if code >= 0 {
                    out.append(UInt16(code))
                    i += 7
                    continue
                }
            }
            out.append(u[i])
            i += 1
        }
        return String(decoding: out, as: UTF16.self)
    }

    /** The text of a shared or inline string: its own, or that of its runs. */
    private static func richText(_ e: XmlElement) -> String {
        var text: String = ""
        for c in e.children {
            if c.localName == "t" {
                text += c.text()
            } else if c.localName == "r", let t = child(c, "t") {
                text += t.text()
            }
        }
        return unescaped(text)
    }

    /** The letters of a column (counted from 0). */
    private static func columnName(_ column: Int) -> String {
        var n: Int = column + 1
        var out: String = ""
        while n > 0 {
            let digit: Int = (n - 1) % 26
            out = jFromCodePoint(65 + digit) + out
            n = (n - 1) / 26
        }
        return out
    }

    private static func part(_ zip: ZipFile, _ name: String) throws -> XmlElement? {
        guard let entry = zip.getEntry(name) else {
            return nil
        }
        return try JXml.dom(zip.read(entry, 1 << 30))
    }

    /**
     * A workbook as a document: per sheet the title, state, frozen pane, merged ranges, column
     * widths, row heights, the distinct looks of cells and every cell that has a value or a look
     * of its own as `[address, kind, value, look]`. The same description
     * `parity/xlsx_describe.py` makes of the original's workbooks.
     */
    static func describeWorkbook(_ data: [UInt8]) throws -> PyDict {
        let zip = try ZipFile(data)
        let workbook: XmlElement = try jNeed(part(zip, "xl/workbook.xml"))
        let relations: XmlElement = try jNeed(part(zip, "xl/_rels/workbook.xml.rels"))
        let targets = JMap<String, String>()
        for r in children(relations, "Relationship") {
            targets.put(try jNeed(r.attribute("Id")), try jNeed(r.attribute("Target")))
        }
        let shared = JList<String>()
        for si in children(try part(zip, "xl/sharedStrings.xml"), "si") {
            shared.add(richText(si))
        }
        let table = try Styles(jNeed(part(zip, "xl/styles.xml")))
        let sheets = PyList()
        for s in children(child(workbook, "sheets"), "sheet") {
            let target: String = try jNeed(targets.get(jNeed(s.attribute("r:id"))))
            let path: String = target.hasPrefix("/") ? target.jSubstring(1) : "xl/" + target
            let sheet: PyDict = try describeSheet(jNeed(part(zip, path)), table, shared)
            let out: PyDict = Py.dict("title", s.attribute("name"), "state", s.attribute("state") ?? "visible")
            out.putAll(sheet)
            sheets.add(out)
        }
        return Py.dict("sheets", sheets)
    }

    private static func describeSheet(_ ws: XmlElement, _ table: Styles, _ shared: JList<String>) throws -> PyDict {
        let styles = PyList()
        // PORT: looks by the number of the cell format as well, so that each is worked out once
        let index = JMap<Int, Int>()
        let cells = PyList()
        let heights = PyDict()
        for row in children(child(ws, "sheetData"), "row") {
            if let height = row.attribute("ht") {
                heights.put(try jNeed(row.attribute("r")), try jParseDouble(height))
            }
            for c in children(row, "c") {
                let look: Int = try number(c, "s")
                var kind: String = "n"
                var value: Any? = nil
                let t: String = c.attribute("t") ?? "n"
                let v: String? = child(c, "v")?.text()
                if let f = child(c, "f") {
                    kind = "f"
                    value = "=" + f.text()
                } else if t == "s" || t == "inlineStr" || t == "str" {
                    var text: String = ""
                    if t == "s" {
                        if let at = v, !at.isEmpty {
                            text = try shared.getChecked(jParseInt(at))
                        }
                    } else if t == "inlineStr" {
                        if let inside = child(c, "is") {
                            text = richText(inside)
                        }
                    } else {
                        text = unescaped(v ?? "")
                    }
                    if !text.isEmpty {
                        kind = "s"
                        value = text
                    }
                } else if t == "b" {
                    kind = "b"
                    value = v == "1"
                } else if t == "e" {
                    kind = "e"
                    value = v
                } else if let text = v, !text.isEmpty {
                    value = try number(text)
                }
                if jValue(value) == nil && look == 0 {
                    continue
                }
                let si: Int
                if let known = index.get(look) {
                    si = known
                } else {
                    let st: PyDict = try style(table, look)
                    let at: Int = styles.indexOf(st)
                    si = at >= 0 ? at : styles.size()
                    if at < 0 {
                        styles.add(st)
                    }
                    index.put(look, si)
                }
                cells.add(Py.listOf(try jNeed(c.attribute("r")), kind, value, si))
            }
        }
        let widths = JTreeMap<Int, Double>()
        for cols in children(ws, "cols") {
            for col in children(cols, "col") {
                guard let width = col.attribute("width") else {
                    continue
                }
                let first: Int = try number(col, "min")
                let last: Int = try number(col, "max")
                var i: Int = first
                while i <= last {
                    widths.put(i, try jParseDouble(width))
                    i += 1
                }
            }
        }
        let widthsOut = PyDict()
        for e in widths.entrySet() {
            widthsOut.put(columnName(e.key - 1), e.value)
        }
        let view: XmlElement? = child(child(ws, "sheetViews"), "sheetView")
        let ranges = JList<String>()
        for m in children(child(ws, "mergeCells"), "mergeCell") {
            ranges.add(try jNeed(m.attribute("ref")))
        }
        ranges.sort { (a: String, b: String) -> Int in
            return jCompare(a, b)
        }
        let merged = PyList()
        for r in ranges {
            merged.add(r)
        }
        let sheet = PyDict()
        sheet.put("freeze", value(view, "pane", "topLeftCell"))
        sheet.put("merged", merged)
        sheet.put("widths", widthsOut)
        sheet.put("heights", heights)
        sheet.put("styles", styles)
        sheet.put("cells", cells)
        return sheet
    }

    // ------------------------------------------------------------------------------ PDF
    /** Text without any white space: what is compared between two reports. */
    static func squeeze(_ text: String) -> String {
        var out = String.UnicodeScalarView()
        for s in text.unicodeScalars {
            let c = Int(s.value)
            if (c >= 0x09 && c <= 0x0D) || (c >= 0x1C && c <= 0x1F) {
                continue
            }
            switch s.properties.generalCategory {
            case .spaceSeparator, .lineSeparator, .paragraphSeparator:
                continue
            default:
                out.append(s)
            }
        }
        return String(out)
    }

    /** What a PDF reader finds in a report: its pages with their size, their text and the number of pictures. */
    final class PdfPage {
        let width: Double
        let height: Double
        let text: String
        let images: Int

        init(_ width: Double, _ height: Double, _ text: String, _ images: Int) {
            self.width = width
            self.height = height
            self.text = text
            self.images = images
        }
    }

    // PORT: Java reads the file with OpenPDF. The reader below follows the table of positions, the
    // page tree and the contents of the pages; it gives the text in the order in which it is shown.
    static func readPdf(_ data: [UInt8]) throws -> JList<PdfPage> {
        return try PdfFile(data).pages()
    }
}

/** A value of a PDF file. */
indirect enum PdfValue {
    case null
    case bool(Bool)
    case number(Double)
    case name(String)
    case text([UInt8])
    case list([PdfValue])
    case dict([String: PdfValue])
    case ref(Int)
    /** An operator, or a word such as `obj`. */
    case word(String)
}

/** Reads the values of a PDF file or of the contents of a page, one after the other. */
final class PdfLexer {
    let b: [UInt8]
    var pos: Int
    /** Whether `5 0 R` is a reference (in a file), not three things (in the contents of a page). */
    let refs: Bool

    init(_ b: [UInt8], _ pos: Int, _ refs: Bool) {
        self.b = b
        self.pos = pos
        self.refs = refs
    }

    static func isSpace(_ c: UInt8) -> Bool {
        return c == 0 || c == 9 || c == 10 || c == 12 || c == 13 || c == 32
    }

    static func isDelimiter(_ c: UInt8) -> Bool {
        // ( ) < > [ ] { } / %
        return c == 40 || c == 41 || c == 60 || c == 62 || c == 91 || c == 93 || c == 123 || c == 125 || c == 47 || c == 37
    }

    func fail(_ what: String) -> IOException {
        return IOException("PDF: " + what + " at " + String(pos))
    }

    func skip() {
        while pos < b.count {
            if PdfLexer.isSpace(b[pos]) {
                pos += 1
            } else if b[pos] == 37 {
                while pos < b.count && b[pos] != 10 && b[pos] != 13 {
                    pos += 1
                }
            } else {
                return
            }
        }
    }

    private func regular() -> String {
        let start: Int = pos
        while pos < b.count && !PdfLexer.isSpace(b[pos]) && !PdfLexer.isDelimiter(b[pos]) {
            pos += 1
        }
        return String(decoding: b[start..<pos], as: UTF8.self)
    }

    /** The next value; nil at the end. */
    func next() throws -> PdfValue? {
        skip()
        if pos >= b.count {
            return nil
        }
        let c: UInt8 = b[pos]
        switch c {
        case 47:                                             // '/'
            pos += 1
            return .name(regular())
        case 40:                                             // '('
            return .text(try string())
        case 60:                                             // '<'
            if pos + 1 < b.count && b[pos + 1] == 60 {
                pos += 2
                return try dict()
            }
            return .text(try hex())
        case 91:                                             // '['
            pos += 1
            return try list()
        default:
            break
        }
        if (c >= 48 && c <= 57) || c == 43 || c == 45 || c == 46 {
            return try number()
        }
        let word: String = regular()
        if word.isEmpty {
            throw fail("a character that has no place here")
        }
        switch word {
        case "null":
            return .null
        case "true":
            return .bool(true)
        case "false":
            return .bool(false)
        default:
            return .word(word)
        }
    }

    private func number() throws -> PdfValue {
        let text: String = regular()
        let v: Double = try PdfLexer.parse(text)
        if refs && v >= 0 && v < 1e9 && v == v.rounded(.down) {
            // `5 0 R`
            let save: Int = pos
            skip()
            let second: String = regular()
            skip()
            let third: String = regular()
            if third == "R" && !second.isEmpty && Int(second) != nil {
                return .ref(Int(v))
            }
            pos = save
        }
        return .number(v)
    }

    static func parse(_ given: String) throws -> Double {
        var text: String = given
        var sign: Double = 1
        if text.hasPrefix("-") || text.hasPrefix("+") {
            sign = text.hasPrefix("-") ? -1 : 1
            text = String(text.dropFirst())
        }
        if text.hasPrefix(".") {
            text = "0" + text
        }
        if text.hasSuffix(".") {
            text += "0"
        }
        return sign * (try jParseDouble(text))
    }

    private func list() throws -> PdfValue {
        var out: [PdfValue] = []
        while true {
            skip()
            if pos >= b.count {
                throw fail("a list without an end")
            }
            if b[pos] == 93 {
                pos += 1
                return .list(out)
            }
            if let v = try next() {
                out.append(v)
            }
        }
    }

    private func dict() throws -> PdfValue {
        var out: [String: PdfValue] = [:]
        while true {
            skip()
            if pos + 1 >= b.count {
                throw fail("a dictionary without an end")
            }
            if b[pos] == 62 && b[pos + 1] == 62 {
                pos += 2
                return .dict(out)
            }
            guard let k = try next(), case .name(let key) = k else {
                throw fail("a key that is no name")
            }
            guard let v = try next() else {
                throw fail("a key without a value")
            }
            out[key] = v
        }
    }

    private func hex() throws -> [UInt8] {
        pos += 1
        var digits: [Int] = []
        while pos < b.count && b[pos] != 62 {
            let d: Int = jDigit(Int(b[pos]), 16)
            if d >= 0 {
                digits.append(d)
            }
            pos += 1
        }
        if pos >= b.count {
            throw fail("a text without an end")
        }
        pos += 1
        if digits.count % 2 == 1 {
            digits.append(0)
        }
        var out: [UInt8] = []
        var i = 0
        while i < digits.count {
            out.append(UInt8(digits[i] * 16 + digits[i + 1]))
            i += 2
        }
        return out
    }

    private func string() throws -> [UInt8] {
        pos += 1
        var depth = 1
        var out: [UInt8] = []
        while pos < b.count {
            let c: UInt8 = b[pos]
            pos += 1
            if c == 41 {
                depth -= 1
                if depth == 0 {
                    return out
                }
                out.append(c)
            } else if c == 40 {
                depth += 1
                out.append(c)
            } else if c == 92 {
                if pos >= b.count {
                    break
                }
                let e: UInt8 = b[pos]
                pos += 1
                switch e {
                case 110:
                    out.append(10)
                case 114:
                    out.append(13)
                case 116:
                    out.append(9)
                case 98:
                    out.append(8)
                case 102:
                    out.append(12)
                case 10:
                    break
                case 13:
                    if pos < b.count && b[pos] == 10 {
                        pos += 1
                    }
                case 48, 49, 50, 51, 52, 53, 54, 55:
                    var v: Int = Int(e) - 48
                    var n = 1
                    while n < 3 && pos < b.count && b[pos] >= 48 && b[pos] <= 55 {
                        v = v * 8 + Int(b[pos]) - 48
                        pos += 1
                        n += 1
                    }
                    out.append(UInt8(truncatingIfNeeded: v))
                default:
                    out.append(e)
                }
            } else {
                out.append(c)
            }
        }
        throw fail("a text without an end")
    }
}

/** A PDF file that is read back: as much of the format as the reports and the original's files use. */
final class PdfFile {
    private let data: [UInt8]
    private var offsets: [Int: Int] = [:]
    private var trailer: [String: PdfValue] = [:]
    /** For every built-in font: the character of each code; -1 where there is none. */
    private let characters: JMap<String, JList<Int>> = JMap<String, JList<Int>>()

    init(_ data: [UInt8]) throws {
        self.data = data
        for i in 0..<ExportsPdf.FONT_NAMES.size() {
            let byCode = JList<Int>(repeating: -1, count: 256)
            for e in ExportsPdf.CODES.get(i).entrySet() where byCode[e.value & 255] < 0 {
                byCode[e.value & 255] = e.key
            }
            characters.put(ExportsPdf.FONT_NAMES.get(i), byCode)
        }
        try readTable()
    }

    private func readTable() throws {
        let mark: [UInt8] = jUtf8("startxref")
        var at: Int = data.count - mark.count
        while at >= 0 && [UInt8](data[at..<(at + mark.count)]) != mark {
            at -= 1
        }
        if at < 0 {
            throw IOException("PDF: no startxref")
        }
        let start = PdfLexer(data, at + mark.count, false)
        let place: Int = try PdfFile.whole(start.next())
        if place < 0 || place >= data.count {
            throw IOException("PDF: the table of positions is not in the file")
        }
        let table = PdfLexer(data, place, false)
        try PdfFile.expect("xref", table.next())
        while true {
            let first: PdfValue? = try table.next()
            if let v = first, case .word("trailer") = v {
                break
            }
            let from: Int = try PdfFile.whole(first)
            let count: Int = try PdfFile.whole(table.next())
            for i in 0..<Swift.max(0, count) {
                let offset: Int = try PdfFile.whole(table.next())
                _ = try table.next()
                if let kind = try table.next(), case .word("n") = kind {
                    offsets[from + i] = offset
                }
            }
        }
        let rest = PdfLexer(data, table.pos, true)
        guard let t = try rest.next(), case .dict(let entries) = t else {
            throw IOException("PDF: no trailer")
        }
        trailer = entries
    }

    private static func expect(_ word: String, _ v: PdfValue?) throws {
        if let x = v, case .word(let w) = x, w == word {
            return
        }
        throw IOException("PDF: " + word + " is missing")
    }

    private static func whole(_ v: PdfValue?) throws -> Int {
        if let x = v, case .number(let n) = x {
            return jLong(n)
        }
        throw IOException("PDF: a number is missing")
    }

    /** The object of a number: its value, and its data when it is a stream. */
    private func object(_ number: Int) throws -> (PdfValue, [UInt8]?) {
        guard let offset = offsets[number], offset >= 0 && offset < data.count else {
            throw IOException("PDF: there is no object " + String(number))
        }
        let lexer = PdfLexer(data, offset, false)
        let found: Int = try PdfFile.whole(lexer.next())
        if found != number {
            throw IOException("PDF: object " + String(number) + " is not where the table says")
        }
        _ = try lexer.next()
        try PdfFile.expect("obj", lexer.next())
        let inside = PdfLexer(data, lexer.pos, true)
        guard let value = try inside.next() else {
            throw IOException("PDF: object " + String(number) + " is empty")
        }
        guard case .dict(let entries) = value, let after = try inside.next(), case .word("stream") = after else {
            return (value, nil)
        }
        var from: Int = inside.pos
        if from < data.count && data[from] == 13 {
            from += 1
        }
        if from < data.count && data[from] == 10 {
            from += 1
        }
        let length: Int = try PdfFile.whole(resolve(entries["Length"]))
        if length < 0 || from + length > data.count {
            throw IOException("PDF: the data of object " + String(number) + " is cut short")
        }
        let end = PdfLexer(data, from + length, false)
        try PdfFile.expect("endstream", end.next())
        return (value, [UInt8](data[from..<(from + length)]))
    }

    private func resolve(_ v: PdfValue?) throws -> PdfValue? {
        if let x = v, case .ref(let n) = x {
            return try object(n).0
        }
        return v
    }

    private func dict(_ v: PdfValue?) throws -> [String: PdfValue]? {
        if let x = try resolve(v), case .dict(let entries) = x {
            return entries
        }
        return nil
    }

    private static func base85(_ given: [UInt8]) throws -> [UInt8] {
        var out: [UInt8] = []
        var group: [Int] = []
        func flush(_ n: Int) {
            var v = 0
            for d in group {
                v = v * 85 + d
            }
            let all: [Int] = [v >> 24, v >> 16, v >> 8, v]
            for i in 0..<n {
                out.append(UInt8(all[i] & 255))
            }
            group = []
        }
        for c in given {
            if PdfLexer.isSpace(c) {
                continue
            }
            if c == 126 {                                    // '~'
                break
            }
            if c == 122 && group.isEmpty {                   // 'z'
                out.append(contentsOf: [0, 0, 0, 0])
                continue
            }
            if c < 33 || c > 117 {
                throw IOException("PDF: a character that is not of base 85")
            }
            group.append(Int(c) - 33)
            if group.count == 5 {
                flush(4)
            }
        }
        if group.count > 1 {
            let n: Int = group.count - 1
            while group.count < 5 {
                group.append(84)
            }
            flush(n)
        }
        return out
    }

    /** The data of a stream, its filters undone. */
    private func decoded(_ entries: [String: PdfValue], _ raw: [UInt8]) throws -> [UInt8] {
        var filters: [PdfValue] = []
        if let f = try resolve(entries["Filter"]) {
            if case .list(let several) = f {
                filters = several
            } else {
                filters = [f]
            }
        }
        var out: [UInt8] = raw
        for f in filters {
            guard case .name(let name) = f else {
                throw IOException("PDF: a filter that is no name")
            }
            if name == "ASCII85Decode" {
                out = try PdfFile.base85(out)
            } else if name == "FlateDecode" {
                out = try JZip.zlibInflate(out, 1 << 30)
            } else {
                throw IOException("PDF: the filter " + name + " is not known")
            }
        }
        return out
    }

    private func pageObjects() throws -> [[String: PdfValue]] {
        guard let root = try dict(trailer["Root"]) else {
            throw IOException("PDF: no catalog")
        }
        var out: [[String: PdfValue]] = []
        try walk(root["Pages"], [:], 0, &out)
        return out
    }

    private func walk(_ node: PdfValue?, _ above: [String: PdfValue], _ depth: Int, _ out: inout [[String: PdfValue]]) throws {
        guard var entries = try dict(node), depth < 50 else {
            throw IOException("PDF: a page is missing")
        }
        // what a page does not say itself holds from above
        for key in ["MediaBox", "Resources"] where entries[key] == nil {
            entries[key] = above[key]
        }
        if let kids = try resolve(entries["Kids"]), case .list(let all) = kids {
            for kid in all {
                try walk(kid, entries, depth + 1, &out)
            }
        } else {
            out.append(entries)
        }
    }

    func pages() throws -> JList<ExportsFixture.PdfPage> {
        let out = JList<ExportsFixture.PdfPage>()
        for page in try pageObjects() {
            guard let box = try resolve(page["MediaBox"]), case .list(let sides) = box, sides.count == 4 else {
                throw IOException("PDF: a page without a size")
            }
            var side: [Double] = []
            for s in sides {
                guard case .number(let n) = s else {
                    throw IOException("PDF: a page without a size")
                }
                side.append(n)
            }
            let resources: [String: PdfValue] = try dict(page["Resources"]) ?? [:]
            var images = 0
            for x in (try dict(resources["XObject"]) ?? [:]).values {
                if let entries = try dict(x), let kind = entries["Subtype"], case .name("Image") = kind {
                    images += 1
                }
            }
            let shown: String = try text(page["Contents"], resources)
            out.add(ExportsFixture.PdfPage(side[2] - side[0], side[3] - side[1], shown, images))
        }
        return out
    }

    private func contents(_ v: PdfValue?) throws -> [UInt8] {
        guard let x = v else {
            return []
        }
        if case .list(let several) = x {
            var out: [UInt8] = []
            for part in several {
                out.append(contentsOf: try contents(part))
                out.append(10)
            }
            return out
        }
        guard case .ref(let n) = x else {
            return []
        }
        let found: (PdfValue, [UInt8]?) = try object(n)
        if case .list = found.0 {
            return try contents(found.0)
        }
        guard case .dict(let entries) = found.0, let raw = found.1 else {
            throw IOException("PDF: the contents of a page are missing")
        }
        return try decoded(entries, raw)
    }

    /** The text a page shows, in the order in which it is shown. */
    private func text(_ v: PdfValue?, _ resources: [String: PdfValue]) throws -> String {
        let fonts: [String: PdfValue] = try dict(resources["Font"]) ?? [:]
        var known: [String: JList<Int>] = [:]
        for (name, value) in fonts {
            if let entries = try dict(value), let base = entries["BaseFont"], case .name(let baseName) = base {
                known[name] = characters.get(baseName)
            }
        }
        var font: JList<Int>? = nil
        var out = String.UnicodeScalarView()
        func show(_ codes: [UInt8]) throws {
            guard let table = font else {
                throw IOException("PDF: text in a font that is not known")
            }
            for code in codes {
                let c: Int = table[Int(code)]
                if c >= 0, let s = Unicode.Scalar(UInt32(c)) {
                    out.append(s)
                } else {
                    out.append("\u{FFFD}")
                }
            }
        }
        let lexer = PdfLexer(try contents(v), 0, false)
        var operands: [PdfValue] = []
        while let x = try lexer.next() {
            guard case .word(let op) = x else {
                operands.append(x)
                continue
            }
            if op == "Tf", let first = operands.first, case .name(let name) = first {
                font = known[name]
            } else if op == "Tj" || op == "'" || op == "\"" {
                if let last = operands.last, case .text(let codes) = last {
                    try show(codes)
                }
            } else if op == "TJ" {
                if let last = operands.last, case .list(let parts) = last {
                    for part in parts {
                        if case .text(let codes) = part {
                            try show(codes)
                        }
                    }
                }
            }
            operands = []
        }
        return String(out)
    }
}
