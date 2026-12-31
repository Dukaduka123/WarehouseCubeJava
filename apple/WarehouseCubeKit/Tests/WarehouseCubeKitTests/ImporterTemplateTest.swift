import Foundation
import XCTest
@testable import WarehouseCubeKit

/**
 * The template workbook. It is written here, then read back and compared with the recorded
 * previews of the reference template, and property by property with the looks of the reference
 * template (fonts, fills, alignment, column widths, row heights, frozen panes, sheets).
 */
final class ImporterTemplateTest: XCTestCase {

    private func reference(_ name: String, _ step: Int) throws -> PyDict {
        let file: PyDict = try Golden.loadMap(ImporterCases.BASE + "suite.json")
        for c in try Py.maps(file.get("cases")) {
            if (c.get("name") as? String) == name {
                let result: PyDict = try Py.maps(c.get("results")).getChecked(step)
                return try Py.map(result.get("result"))
            }
        }
        throw IllegalStateException(name)
    }

    private func extraRows() -> JList<PyList> {
        let rows = JList<PyList>()
        rows.add(Py.listOf("X-1", "Extra", 3, 10.5, 20, 30, 4.25, "no", "", "", "no",
                "fixed", "no", "no", "K\u{f6}ln", 1, 0, "SO-9", "Misc", "crate", "", "", "", ""))
        rows.add(Py.listOf("X-2", nil, true, 1e20, -0.5))
        return rows
    }

    func testTheTemplateReadsLikeTheReference() throws {
        // the same preview as for the reference template workbooks
        for units in ["imperial", "metric"] {
            let imp: Importer.Import = try Importer.Import("t.xlsx", Importer.templateXlsx(units))
            Golden.assertSame(try reference("t_template_" + units, 1), try imp.analyse(), 0.0, ignoring: ["token"])
            let tables: Any? = try reference("t_template_" + units, 0).get("tables")
            Golden.assertSame(tables, ImporterCases.tables(imp.sheets), 0.0)
        }
        let none: Importer.Import = try Importer.Import("t.xlsx", Importer.templateXlsx("imperial", false))
        Golden.assertSame(try reference("t_template_no_examples", 1), try none.analyse(), 0.0, ignoring: ["token"])
        let extra: JList<PyList> = extraRows().subList(0, 1)
        let more: Importer.Import = try Importer.Import("t.xlsx", Importer.templateXlsx("metric", true, extra))
        Golden.assertSame(try reference("t_template_extra_rows", 1), try more.analyse(), 0.0, ignoring: ["token"])
    }

    // PORT: the Java test has the reference application's workbook library read the files back, which
    // cannot be run here. The parts are read back instead, and compared with what that test asks for.
    func testTheTemplateWorkbookEqualsTheReferenceWhenReadBack() throws {
        try checkWorkbook(Importer.templateXlsx("imperial"), Importer.templateTable("imperial"), true, nil)
        try checkWorkbook(Importer.templateXlsx("metric"), Importer.templateTable("metric"), true, nil)
        try checkWorkbook(Importer.templateXlsx("imperial", false), Importer.templateTable("imperial", false), false, nil)
        let extra: JList<PyList> = extraRows()
        try checkWorkbook(Importer.templateXlsx("metric", true, extra), Importer.templateTable("metric"), true, extra)
    }

    // No counterpart in Java, where texts are always compared unit by unit: two sheets whose names
    // look the same, with the accent written in two ways, are two sheets.
    func testSheetsAreToldApartByTheirExactNames() throws {
        let composed: String = "Caf\u{e9}"
        let apart: String = "Cafe\u{301}"
        let zip: ZipFile = try ZipFile(Importer.templateXlsx("metric"))
        let writer = ZipWriter()
        for entry in zip.entries() {
            var data: [UInt8] = try zip.read(entry, 1_000_000)
            if entry.name == "xl/workbook.xml" {
                let text: String = String(decoding: data, as: UTF8.self)
                    .replacingOccurrences(of: "\"Freight\"", with: "\"" + composed + "\"")
                    .replacingOccurrences(of: "\"Read me\"", with: "\"" + apart + "\"")
                data = [UInt8](text.utf8)
            }
            writer.add(entry.name, data)
        }
        let imp: Importer.Import = try Importer.Import("t.xlsx", writer.finish())
        let names: [[UInt8]] = imp.sheets.entrySet().map { [UInt8]($0.key.text.utf8) }
        XCTAssertEqual(names, [[UInt8](composed.utf8), [UInt8](apart.utf8)])
        XCTAssertEqual([UInt8](imp.sheet.utf8), [UInt8](composed.utf8))
        try imp.apply(Py.dict("sheet", composed))
        XCTAssertGreaterThan(try jNeed(imp.sheets.get(ExactText(composed))).columns.size(), 5)
    }

    private func part(_ zip: ZipFile, _ name: String) throws -> XmlElement {
        let entry: ZipEntry = try XCTUnwrap(zip.getEntry(name), "no part " + name)
        return try JXml.dom(zip.read(entry, 1_000_000))
    }

    private func child(_ e: XmlElement, _ names: String...) throws -> XmlElement {
        var at: XmlElement = e
        for name in names {
            at = try XCTUnwrap(at.children.first(where: { $0.localName == name }), "no element " + name)
        }
        return at
    }

    private func checkWorkbook(_ data: [UInt8], _ table: Importer.TemplateTable, _ examples: Bool,
            _ extra: JList<PyList>?) throws {
        let zip: ZipFile = try ZipFile(data)
        let sheets: [XmlElement] = try child(part(zip, "xl/workbook.xml"), "sheets").children
        XCTAssertEqual(sheets.map { $0.attribute("name") ?? "" }, ["Freight", "Read me"])
        try checkStyles(part(zip, "xl/styles.xml"))
        let texts: [String] = try part(zip, "xl/sharedStrings.xml").children.map { try child($0, "t").text() }

        // ---- the freight
        let freight: XmlElement = try part(zip, "xl/worksheets/sheet1.xml")
        let pane: XmlElement = try child(freight, "sheetViews", "sheetView", "pane")
        XCTAssertEqual(pane.attribute("ySplit"), "1")
        XCTAssertNil(pane.attribute("xSplit"))
        XCTAssertEqual(pane.attribute("topLeftCell"), "A2")
        XCTAssertEqual(pane.attribute("state"), "frozen")
        let widths: [String] = try child(freight, "cols").children.map { $0.attribute("width") ?? "" }
        XCTAssertEqual(widths, table.header.a.map { String(max(12, min(34, $0.unicodeScalars.count + 4))) })
        let expected = JList<PyList>()
        let head = PyList()
        for name in table.header {
            head.add(name)
        }
        expected.add(head)
        expected.addAll(table.rows)
        if let more = extra {
            expected.addAll(more)
        }
        let rows: [XmlElement] = try child(freight, "sheetData").children
        XCTAssertEqual(rows.count, expected.size())
        XCTAssertEqual(rows.first?.attribute("ht"), "32")
        XCTAssertEqual(rows.first?.attribute("customHeight"), "1")
        for i in 0..<min(rows.count, expected.size()) {
            try checkRow(rows[i], expected.get(i), texts, i == 0 ? "1" : nil)
        }

        // ---- the notes
        let notes: XmlElement = try part(zip, "xl/worksheets/sheet2.xml")
        XCTAssertTrue(try child(notes, "sheetViews", "sheetView").children.isEmpty)
        XCTAssertEqual(try child(notes, "cols").children.map { $0.attribute("width") ?? "" }, ["110"])
        let lines: [XmlElement] = try child(notes, "sheetData").children
        XCTAssertEqual(lines.count, 23)
        if lines.count == 23 {
            try checkRow(lines[0], Py.listOf("WarehouseCubeApp freight import template"), texts, "2")
            try checkRow(lines[1], Py.listOf(""), texts, nil)
            let fourth: String = examples ? "Delete the example rows before importing your own freight." : ""
            try checkRow(lines[3], Py.listOf(fourth), texts, nil)
        }
    }

    /** The cells of a row: their places, their looks, and their values with the types of these. */
    private func checkRow(_ row: XmlElement, _ values: PyList, _ texts: [String], _ style: String?) throws {
        let number: String = row.attribute("r") ?? ""
        let wanted = JList<Int>()
        for i in 0..<values.size() {
            if jValue(values.get(i)) != nil {
                wanted.add(i)
            }
        }
        XCTAssertEqual(row.children.count, wanted.size(), "cells of row " + number)
        for k in 0..<min(row.children.count, wanted.size()) {
            let cell: XmlElement = row.children[k]
            let column: Int = wanted.get(k)
            let place: String = jFromCodePoint(65 + column) + number
            XCTAssertEqual(cell.attribute("r"), place)
            XCTAssertEqual(cell.attribute("s"), style, place)
            let type: String = cell.attribute("t") ?? "n"
            let value: Any? = jValue(values.get(column))
            if let text = value as? String {
                if text.isEmpty {
                    XCTAssertEqual(type, "inlineStr", place)
                    XCTAssertTrue(cell.children.isEmpty, place)
                } else {
                    XCTAssertEqual(type, "s", place)
                    let at: Int = try jParseInt(child(cell, "v").text())
                    XCTAssertTrue(at >= 0 && at < texts.count, place)
                    if at >= 0 && at < texts.count {
                        XCTAssertEqual(texts[at], text, place)
                    }
                }
            } else if let flag = value as? Bool {
                XCTAssertEqual(type, "b", place)
                XCTAssertEqual(try child(cell, "v").text(), flag ? "1" : "0", place)
            } else {
                XCTAssertEqual(type, "n", place)
                let written: String = try child(cell, "v").text()
                XCTAssertEqual(try jParseDouble(written), try Py.f(value), place)
                if Py.isInt(value) {
                    XCTAssertEqual(written, jStr(value), place)
                }
            }
        }
    }

    private func checkStyles(_ styles: XmlElement) throws {
        let fonts: [XmlElement] = try child(styles, "fonts").children
        let fills: [XmlElement] = try child(styles, "fills").children
        let formats: [XmlElement] = try child(styles, "cellXfs").children
        XCTAssertEqual(fonts.count, 3)
        XCTAssertEqual(fills.count, 3)
        XCTAssertEqual(formats.count, 3)
        if fonts.count != 3 || fills.count != 3 || formats.count != 3 {
            return
        }
        XCTAssertEqual(formats.map { $0.attribute("fontId") ?? "" }, ["0", "1", "2"])
        XCTAssertEqual(formats.map { $0.attribute("fillId") ?? "" }, ["0", "2", "0"])
        XCTAssertEqual(formats.map { $0.attribute("numFmtId") ?? "" }, ["0", "0", "0"])
        XCTAssertEqual(try child(fonts[0], "sz").attribute("val"), "11")
        XCTAssertEqual(try child(fonts[0], "name").attribute("val"), "Calibri")
        XCTAssertEqual(fonts[1].children.map { $0.localName }, ["b", "color"])
        XCTAssertEqual(try child(fonts[1], "color").attribute("rgb"), "00FFFFFF")
        XCTAssertEqual(fonts[2].children.map { $0.localName }, ["b", "sz"])
        XCTAssertEqual(try child(fonts[2], "sz").attribute("val"), "13")
        let fill: XmlElement = try child(fills[2], "patternFill")
        XCTAssertEqual(fill.attribute("patternType"), "solid")
        XCTAssertEqual(try child(fill, "fgColor").attribute("rgb"), "001C64D0")
        let alignment: XmlElement = try child(formats[1], "alignment")
        XCTAssertEqual(alignment.attribute("wrapText"), "1")
        XCTAssertEqual(alignment.attribute("vertical"), "center")
        XCTAssertTrue(formats[0].children.isEmpty)
        XCTAssertTrue(formats[2].children.isEmpty)
    }

    func testATruncatedLegacyWorkbookIsRefusedWithAReason() throws {
        // the detail of the reason comes from the workbook library; its frame is the application's
        let whole: [UInt8] = try ImporterCases.file("t_old_xls.xls")
        let cut: [UInt8] = Array(whole.prefix(700))
        do {
            _ = try Importer.Import("book.xls", cut)
            XCTFail("a truncated workbook was opened")
        } catch let e as Importer.ImportFailure {
            let message: String = e.getMessage() ?? ""
            XCTAssertTrue(message.jStartsWith("The .xls workbook could not be opened: "), message)
            XCTAssertTrue(message.jEndsWith(". Save it as .xlsx and try again."), message)
        }
    }
}
