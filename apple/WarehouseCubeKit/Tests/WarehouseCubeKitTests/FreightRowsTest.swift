import Foundation
import XCTest
@testable import WarehouseCubeKit

final class FreightRowsTest: XCTestCase {
    private typealias Sort = FreightRows.Sort

    private static let LINES: JList<PyDict> = JList<PyDict>.of(
            Docs.of("id", "a", "sku", "PAL-A", "name", "Pallet of cans", "quantity", 10.0, "weight_kg", 408.0, "stackable", true, "fragile", false,
                    "floor_only", false, "destination", "Columbus", "order_number", "SO-1", "category", "food"),
            Docs.of("id", "b", "sku", "BOX-S", "name", "Small carton", "quantity", 80.0, "weight_kg", nil, "stackable", true, "fragile", true,
                    "floor_only", false, "destination", "Dayton", "order_number", "SO-2", "category", "general"),
            Docs.of("id", "c", "sku", "DRUM", "name", "Cleaning chemical", "quantity", 4.0, "weight_kg", 190.0, "stackable", false, "fragile", false,
                    "floor_only", true, "destination", "Columbus", "order_number", "SO-10", "category", "chemicals"))

    private static let PROBLEMS: JList<PyDict> = JList<PyDict>.of(
            Docs.of("line_id", "b", "severity", "warning", "field", "weight", "message", "The weight is not known."),
            Docs.of("line_id", "c", "severity", "error", "field", "length_cm", "message", "Length is missing."),
            Docs.of("line_id", "c", "severity", "warning", "field", nil, "message", "Check the rotation."))

    /** The ids of the rows shown, one after the other. */
    private func ids(_ query: String, _ filter: String, _ sort: Sort?) throws -> String {
        let by: JMap<String?, JList<PyDict>> = FreightRows.byLine(FreightRowsTest.PROBLEMS)
        let rows: JList<PyDict> = try FreightRows.rows(FreightRowsTest.LINES, query, filter, sort, by, Locale(identifier: "en_US"))
        let out = JList<String>()
        for l in rows {
            out.add(Docs.str(l, "id", ""))
        }
        return jJoin(",", out)
    }

    private func assertSort(_ key: String, _ dir: Int, _ sort: Sort?, file: StaticString = #filePath, line: UInt = #line) {
        XCTAssertTrue(Sort(key, dir).equals(sort), file: file, line: line)
    }

    func testAHeaderSortsAscendingThenDescendingThenNotAtAll() throws {
        let up: Sort? = FreightRows.toggle(nil, "quantity")
        assertSort("quantity", 1, up)
        let down: Sort? = FreightRows.toggle(up, "quantity")
        assertSort("quantity", -1, down)
        XCTAssertNil(FreightRows.toggle(down, "quantity"))
        assertSort("sku", 1, FreightRows.toggle(down, "sku"))
    }

    func testSearchesSeveralFieldsWhateverTheCase() throws {
        XCTAssertEqual("c", try ids("drum", "all", nil))
        XCTAssertEqual("c", try ids("  CHEMICAL ", "all", nil))
        XCTAssertEqual("a,c", try ids("columbus", "all", nil))
        XCTAssertEqual("b", try ids("so-2", "all", nil))
        XCTAssertEqual("a", try ids("food", "all", nil))
        XCTAssertEqual("", try ids("nothing", "all", nil))
        XCTAssertEqual("a,b,c", try ids("", "all", nil))
    }

    func testFilters() throws {
        XCTAssertEqual("b,c", try ids("", "attention", nil))
        XCTAssertEqual("c", try ids("", "errors", nil))
        XCTAssertEqual("b", try ids("", "no_weight", nil))
        XCTAssertEqual("c", try ids("", "not_stackable", nil))
        XCTAssertEqual("b", try ids("", "fragile", nil))
        XCTAssertEqual("c", try ids("", "floor_only", nil))
        XCTAssertEqual("", try ids("drum", "fragile", nil))
    }

    func testSortsNumbersTextsAndFlagsWithUnknownValuesLast() throws {
        XCTAssertEqual("c,a,b", try ids("", "all", Sort("quantity", 1)))
        XCTAssertEqual("b,a,c", try ids("", "all", Sort("quantity", -1)))
        XCTAssertEqual("c,a,b", try ids("", "all", Sort("weight_kg", 1)))
        XCTAssertEqual("a,c,b", try ids("", "all", Sort("weight_kg", -1)))
        XCTAssertEqual("a,b,c", try ids("", "all", Sort("order_number", 1)))
        XCTAssertEqual("c,b,a", try ids("", "all", Sort("order_number", -1)))
        XCTAssertEqual("c,a,b", try ids("", "all", Sort("stackable", 1)))
        XCTAssertEqual("a,c,b", try ids("", "all", Sort("destination", 1)))
    }

    func testFindsTheProblemsOfARecordAndOfACell() throws {
        let by: JMap<String?, JList<PyDict>> = FreightRows.byLine(FreightRowsTest.PROBLEMS)
        XCTAssertEqual(2, by.size())
        XCTAssertFalse(FreightRows.hasError(by.get("b")))
        XCTAssertTrue(FreightRows.hasError(by.get("c")))
        XCTAssertFalse(FreightRows.hasError(nil))
        assertEquals("The weight is not known.", FreightRows.fieldProblem(by.get("b"), "weight_kg")?.get("message"))
        XCTAssertNil(FreightRows.fieldProblem(by.get("b"), "width_cm"))
        assertEquals("Length is missing.", FreightRows.fieldProblem(by.get("c"), "length_cm")?.get("message"))
        XCTAssertNil(FreightRows.fieldProblem(nil, "sku"))
        assertEquals("Length is missing.\nCheck the rotation.", FreightRows.messages(by.get("c")))
        assertEquals("", FreightRows.messages(nil))
    }

    func testWords() throws {
        let quantity: FreightColumns.Column = try XCTUnwrap(FreightColumns.column("quantity"))
        assertEquals(" Sizes in in, weights in lb. Click a cell to change it.", FreightRows.unitsNote("in", "lb"))
        assertEquals("1 record needs attention", FreightRows.attentionText(1))
        assertEquals("3 records need attention", FreightRows.attentionText(3))
        assertEquals("", FreightRows.shownText(340, 340))
        assertEquals("12 of 10,000 shown", FreightRows.shownText(12, 10000))
        assertEquals("6 records will be removed from this project.", FreightRows.clearQuestion(6, false))
        assertEquals("1 record will be removed from this project. The plan will be outdated.", FreightRows.clearQuestion(1, true))
        assertEquals("Remove PAL-A", FreightRows.removeLabel(FreightRowsTest.LINES.get(0)))
        assertEquals("Remove Drum", FreightRows.removeLabel(Docs.of("sku", "", "name", "Drum")))
        assertEquals("Remove this record", FreightRows.removeLabel(Docs.of("sku", "", "name", "")))
        assertEquals("Qty. Click to sort", FreightRows.sortLabel(quantity, nil))
        assertEquals("Qty, sorted ascending. Click to sort", FreightRows.sortLabel(quantity, Sort("quantity", 1)))
        assertEquals("Qty, sorted descending. Click to sort", FreightRows.sortLabel(quantity, Sort("quantity", -1)))
        assertEquals("Qty. Click to sort", FreightRows.sortLabel(quantity, Sort("sku", 1)))
    }

    func testSummaryCountsRecordsUnitsVolumeAndWeight() throws {
        let lines = JList<PyDict>.of(
                Docs.of("quantity", 2.0, "length_cm", 100.0, "width_cm", 100.0, "height_cm", 100.0, "weight_kg", 10.0),
                Docs.of("quantity", 1.0, "length_cm", 100.0, "width_cm", 100.0, "height_cm", 100.0, "weight_kg", nil))
        assertEquals("2 records · 3 units · 3 m³ · known weight 20 kg · 1 record without weight", try FreightRows.summary(lines, "m", "kg"))
        let unknown: String = try FreightRows.summary(lines.subList(1, 2), "m", "kg")
        XCTAssertTrue(unknown.jContains("known weight unknown"))
    }
}
