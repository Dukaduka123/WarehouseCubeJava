import Foundation
import XCTest
@testable import WarehouseCubeKit

final class ImportModelTest: XCTestCase {
    private typealias Choices = ImportModel.Choices
    private typealias Status = ImportModel.Status

    private let fields: JList<PyDict> = JList<PyDict>.of(
            Docs.of("key", "sku", "label", "SKU / item ID", "group", "Identity", "required", false),
            Docs.of("key", "length", "label", "Length", "group", "Size and weight", "required", true),
            Docs.of("key", "weight", "label", "Weight per unit", "group", "Size and weight", "required", false))

    private func preview(_ lengthUnit: String?, _ weightUnit: String?, _ needs: PyList, _ missing: PyList, _ valid: Int, _ invalid: Int) -> PyDict {
        let mapping: PyDict = Docs.of("sku", "Item", "length", "Length", "weight", "Weight")
        let summary: PyDict = Docs.of("valid", Double(valid), "invalid", Double(invalid), "records", Double(valid + invalid))
        return Docs.of("token", "t1", "length_unit", lengthUnit, "weight_unit", weightUnit, "needs", needs, "missing_required", missing,
                "mapping", mapping, "summary", summary)
    }

    private func status(_ preview: PyDict, _ existing: Int, _ append: Bool?, _ skip: Bool) throws -> Status {
        return try ImportModel.status(preview, fields, existing, append, skip, false, false)
    }

    func testNamesTheUnits() throws {
        assertEquals("Inches (in)", ImportModel.unitName("in"))
        assertEquals("Kilograms (kg)", ImportModel.unitName("kg"))
        assertEquals("furlong", ImportModel.unitName("furlong"))
    }

    func testSendsOnlyWhatWasChosen() throws {
        let c = Choices()
        assertEquals(Docs.of("token", "t1"), ImportModel.options("t1", c))
        c.lengthUnit = "in"
        c.weightUnit = "lb"
        try ImportModel.override(c, 6, "length", "20")
        try ImportModel.override(c, 6, "width", "21")
        try ImportModel.override(c, 9, "length", "5")
        let sent: PyDict = ImportModel.options("t1", c)
        assertEquals("in", sent.get("length_unit"))
        assertEquals("lb", sent.get("weight_unit"))
        assertEquals(Docs.of("6", Docs.of("length", "20", "width", "21"), "9", Docs.of("length", "5")), sent.get("overrides"))
        XCTAssertFalse(sent.containsKey("sheet"))
        XCTAssertFalse(sent.containsKey("mapping"))
    }

    func testAColumnChoiceKeepsTheSuggestedColumnsOfTheOtherFields() throws {
        let c = Choices()
        let p: PyDict = preview("in", "lb", PyList(), PyList(), 5, 0)
        try ImportModel.chooseColumn(c, p, "sku", "Code")
        assertEquals("Code", c.mapping?.get("sku"))
        assertEquals("Length", c.mapping?.get("length"))
        try ImportModel.chooseColumn(c, p, "weight", "")
        XCTAssertEqual(true, c.mapping?.containsKey("weight"))
        assertEquals(nil, c.mapping?.get("weight"))
        assertEquals("Code", c.mapping?.get("sku"))
    }

    func testAnotherSheetDropsColumnsAndCorrections() throws {
        let c = Choices()
        c.lengthUnit = "in"
        try ImportModel.chooseColumn(c, preview("in", "lb", PyList(), PyList(), 5, 0), "sku", "Code")
        try ImportModel.override(c, 2, "length", "1")
        ImportModel.chooseSheet(c, "Second")
        assertEquals("Second", c.sheet)
        XCTAssertNil(c.mapping)
        XCTAssertTrue(c.overrides.isEmpty())
        assertEquals("in", c.lengthUnit)
    }

    func testUnitsAreAskedForFirst() throws {
        let s: Status = try status(preview(nil, nil, Docs.listOf("length_unit", "weight_unit"), PyList(), 0, 0), 0, nil, false)
        XCTAssertTrue(s.needsLength)
        XCTAssertTrue(s.needsWeight)
        XCTAssertFalse(s.ready)
        XCTAssertFalse(s.canImport)
        assertEquals("Choose the unit of the size columns.", s.why)
        let w: Status = try status(preview("in", nil, Docs.listOf("weight_unit"), PyList(), 0, 0), 0, nil, false)
        XCTAssertFalse(w.needsLength)
        assertEquals("Choose the unit of the weight column.", w.why)
    }

    func testMissingColumnsAreNamedByTheirLabels() throws {
        let s: Status = try status(preview("in", "lb", Docs.listOf("mapping"), Docs.listOf("length", "height"), 0, 0), 0, nil, false)
        XCTAssertTrue(s.needMapping)
        assertEquals("Choose a column for: Length, height.", s.why)
        let none: Status = try status(preview("in", "lb", Docs.listOf("mapping"), PyList(), 0, 0), 0, nil, false)
        assertEquals("Choose a column for: the required fields.", none.why)
    }

    func testRowsWithErrorsBlockTheImportUntilTheyAreSkipped() throws {
        let p: PyDict = preview("in", "lb", PyList(), PyList(), 5, 1)
        let s: Status = try status(p, 0, nil, false)
        XCTAssertTrue(s.ready)
        XCTAssertFalse(s.canImport)
        assertEquals("1 row has errors: correct it below, or import the valid rows only.", s.why)
        assertEquals("Import 6 records", try ImportModel.commitText(p, s, false))
        let skipping: Status = try status(p, 0, nil, true)
        XCTAssertTrue(skipping.canImport)
        XCTAssertNil(skipping.why)
        assertEquals("Import 5 records", try ImportModel.commitText(p, skipping, true))
        let three: PyDict = preview("in", "lb", PyList(), PyList(), 5, 3)
        assertEquals("3 rows have errors: correct them below, or import the valid rows only.", try status(three, 0, nil, false).why)
        assertEquals("Import valid rows only (5 of 8)", try ImportModel.skipText(try Docs.map(three, "summary")))
    }

    func testExistingFreightNeedsAnAnswer() throws {
        let p: PyDict = preview("in", "lb", PyList(), PyList(), 5, 0)
        let s: Status = try status(p, 6, nil, false)
        XCTAssertTrue(s.mustChooseAppend)
        XCTAssertFalse(s.canImport)
        assertEquals("Choose whether to replace the current freight or add to it.", s.why)
        XCTAssertTrue(try status(p, 6, true, false).canImport)
        XCTAssertTrue(try status(p, 6, false, false).canImport)
        XCTAssertTrue(try status(p, 0, nil, false).canImport)
        assertEquals("Current freight (6 records):", ImportModel.existingText(6))
        assertEquals("Current freight (1 record):", ImportModel.existingText(1))
    }

    func testNothingIsImportedWhileReadingOrWithoutValidRows() throws {
        let p: PyDict = preview("in", "lb", PyList(), PyList(), 5, 0)
        XCTAssertFalse(try ImportModel.status(p, fields, 0, nil, false, true, false).canImport)
        XCTAssertFalse(try ImportModel.status(p, fields, 0, nil, false, false, true).canImport)
        let empty: PyDict = preview("in", "lb", PyList(), PyList(), 0, 0)
        let s: Status = try status(empty, 0, nil, false)
        assertEquals("No row can be imported yet.", s.why)
        assertEquals("Import", try ImportModel.commitText(empty, s, false))
        let waiting: PyDict = preview(nil, nil, Docs.listOf("length_unit"), PyList(), 0, 0)
        assertEquals("Import", try ImportModel.commitText(waiting, try status(waiting, 0, nil, false), false))
    }

    func testGroupsFieldsInTheOrderGiven() throws {
        let groups: JList<ImportModel.Group> = ImportModel.groups(fields)
        let names = JList<String>()
        for g in groups {
            names.add(g.name)
        }
        assertEquals(JList<String>.of("Identity", "Size and weight"), names)
        XCTAssertEqual(2, try groups.getChecked(1).fields.size())
    }

    func testRowsAndTheirCells() throws {
        let noWeight: PyDict = Docs.of("field", "weight", "message", "No weight.")
        let firstError: PyDict = Docs.of("field", "length", "message", "First.", "value", "abc")
        let lastError: PyDict = Docs.of("field", "length", "message", "Last.")
        let ok: PyDict = Docs.of("row", 2.0, "status", "ok", "raw", Docs.of("length", "48"), "errors", PyList(), "warnings", PyList())
        let warn: PyDict = Docs.of("row", 4.0, "status", "warning", "raw", Docs.of("length", "16"), "errors", PyList(), "warnings", Docs.listOf(noWeight))
        let bad: PyDict = Docs.of("row", 6.0, "status", "error", "raw", Docs.of("length", "abc"), "errors", Docs.listOf(firstError, lastError),
                "warnings", Docs.listOf(noWeight))
        let p: PyDict = Docs.of("rows", Docs.listOf(ok, warn, bad), "needs", PyList(), "missing_required", PyList())
        XCTAssertEqual(3, try ImportModel.rows(p, false).size())
        assertEquals(JList<PyDict>.of(warn, bad), try ImportModel.rows(p, true))
        assertEquals("Last.", try ImportModel.errorOf(bad, "length")?.get("message"))
        XCTAssertNil(try ImportModel.errorOf(bad, "width"))
        XCTAssertNil(try ImportModel.errorOf(ok, "length"))
        assertEquals("abc", try ImportModel.raw(bad, "length"))
        assertEquals("", try ImportModel.raw(bad, "width"))
        assertEquals(JList<String>.of("First.", "Last.", "No weight."), try ImportModel.notes(bad))
        assertEquals("Error", ImportModel.statusWord("error"))
        assertEquals("Waiting", ImportModel.statusWord("pending"))
        assertEquals("Check", ImportModel.statusWord("warning"))
        assertEquals("OK", ImportModel.statusWord("ok"))
    }

    func testSaysWhyThePreviewIsEmpty() throws {
        let waiting: PyDict = Docs.of("needs", Docs.listOf("length_unit"), "missing_required", PyList())
        let ready: PyDict = Docs.of("needs", PyList(), "missing_required", PyList())
        assertEquals("The rows appear here once the units and the required columns are chosen.", try ImportModel.emptyText(waiting, false))
        assertEquals("No row has a problem.", try ImportModel.emptyText(ready, true))
        assertEquals("The file has no data rows.", try ImportModel.emptyText(ready, false))
    }

    func testPreviewColumnsAreAtLeastTheirMinimumWide() throws {
        XCTAssertEqual(1232.0, ImportModel.minWidth(10))
        let tracks: JList<Tracks.Track> = try ImportModel.tracks(JList<PyDict>.of(Docs.of("key", "name"), Docs.of("key", "quantity")))
        XCTAssertEqual(5, tracks.size())
        XCTAssertEqual(56.0, tracks.get(0).min)
        XCTAssertEqual(72.0, tracks.get(1).min)
        XCTAssertEqual(112.0, tracks.get(2).min)
        XCTAssertEqual(1.6, tracks.get(2).weight)
        XCTAssertEqual(72.0, tracks.get(3).min)
        XCTAssertEqual(192.0, tracks.get(4).min)
    }

    func testFileIssuesAreThoseWithoutARowAndAtMostThree() throws {
        let issues: PyList = Docs.listOf(Docs.of("row", 3.0, "message", "row"), Docs.of("row", nil, "message", "a"),
                Docs.of("row", nil, "message", "b"), Docs.of("row", nil, "message", "c"), Docs.of("row", nil, "message", "d"))
        assertEquals(JList<String>.of("a", "b", "c"), try ImportModel.fileIssues(Docs.of("issues", issues)))
    }

    func testAfterTheImport() throws {
        XCTAssertNil(try ImportModel.skippedText(nil))
        XCTAssertNil(try ImportModel.skippedText(PyList()))
        assertEquals("2 rows with errors left out: 3, 9", try ImportModel.skippedText(Docs.listOf(3.0, 9.0)))
        let many = PyList()
        for i in 1...14 {
            many.add(Double(i))
        }
        assertEquals("14 rows with errors left out: 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12…", try ImportModel.skippedText(many))
        let imported = JList<PyDict>.of(Docs.of("quantity", 160.0), Docs.of("quantity", 5.0))
        assertEquals("2 records imported (165 units)", ImportModel.importedText(imported))
        assertEquals("1 record imported (1 unit)", ImportModel.importedText(JList<PyDict>.of(Docs.of("quantity", 1.0))))
        let current = JList<PyDict>.of(Docs.of("quantity", 1.0))
        XCTAssertEqual(3, ImportModel.merged(true, current, imported).size())
        assertEquals(imported, ImportModel.merged(false, current, imported))
        assertEquals(imported, ImportModel.merged(nil, current, imported))
        assertEquals(imported, ImportModel.merged(true, JList<PyDict>(), imported))
        assertEquals("update", ImportModel.mode(true, 3))
        assertEquals("replace", ImportModel.mode(true, 0))
        assertEquals("replace", ImportModel.mode(false, 3))
        assertEquals("replace", ImportModel.mode(nil, 3))
    }

    func testPackingAndPalletDataGoThroughTheBackend() throws {
        let plain: PyDict = Docs.of("lines", Docs.listOf(Docs.of("quantity", 4.0, "qty_packed", 0.0)), "pallets", PyList())
        let packed: PyDict = Docs.of("lines", Docs.listOf(Docs.of("quantity", 4.0, "qty_packed", 2.0)), "pallets", PyList())
        let labelled: PyDict = Docs.of("lines", PyList(), "pallets", Docs.listOf(Docs.of("label", "PLT-1")))
        let empty: PyDict = Docs.of("pallets", PyList())
        XCTAssertFalse(try ImportModel.isWarehouse(plain, empty))
        XCTAssertTrue(try ImportModel.isWarehouse(packed, empty))
        XCTAssertTrue(try ImportModel.isWarehouse(labelled, empty))
        XCTAssertTrue(try ImportModel.isWarehouse(plain, Docs.of("pallets", Docs.listOf(Docs.of("label", "PLT-1")))))
    }
}
