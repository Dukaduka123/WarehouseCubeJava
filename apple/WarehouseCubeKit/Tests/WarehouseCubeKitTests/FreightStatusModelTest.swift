import Foundation
import XCTest
@testable import WarehouseCubeKit

final class FreightStatusModelTest: XCTestCase {
    private static let LINES: JList<PyDict> = JList<PyDict>.of(
            Docs.of("id", "a", "sku", "A-100", "name", "Carton A", "order_number", "SO-1", "order_line", "1", "destination", "Columbus, OH",
                    "quantity", 24.0, "qty_packed", 24.0),
            Docs.of("id", "c", "sku", "C-300", "name", "Carton C", "order_number", "SO-2", "order_line", "1", "destination", "Dayton, OH",
                    "quantity", 20.0, "qty_packed", 0.0))

    private static let PALLETS: JList<PyDict> = JList<PyDict>.of(
            Docs.of("label", "PLT-001", "contents", Docs.listOf(Docs.of("line_id", "a", "count", 8.0))),
            Docs.of("label", "PLT-002", "contents", Docs.listOf(Docs.of("line_id", "a", "count", 16.0), Docs.of("line_id", "b", "count", 3.0))))

    private static let WH: PyDict = Docs.of("orders", Docs.listOf(
            Docs.of("order_number", "SO-1", "status", "packed", "destinations", Docs.listOf("Columbus, OH")),
            Docs.of("order_number", "SO-2", "status", "in_packing", "destinations", Docs.listOf("Dayton, OH"))))

    private let lines: JList<PyDict> = FreightStatusModelTest.LINES
    private let pallets: JList<PyDict> = FreightStatusModelTest.PALLETS
    private let wh: PyDict = FreightStatusModelTest.WH

    func testCountsWhatStandsOnPallets() throws {
        let on: JMap<String?, Double> = try FreightStatusModel.onPallets(pallets)
        XCTAssertEqual(2, on.size())
        XCTAssertEqual(24.0, on.get("a"))
        XCTAssertEqual(3.0, on.get("b"))
        let of: JMap<String?, JList<String>> = try FreightStatusModel.palletsOf(pallets)
        assertEquals(JList<String>.of("PLT-001", "PLT-002"), of.get("a"))
        assertEquals(JList<String>.of("PLT-002"), of.get("b"))
        assertEquals("PLT-001, PLT-002", FreightStatusModel.joined(of.get("a") ?? JList<String>()))
        assertEquals("–", FreightStatusModel.joined(JList<String>()))
        assertEquals("–", FreightStatusModel.orDash(nil))
        assertEquals("–", FreightStatusModel.orDash(""))
        assertEquals("SO-1", FreightStatusModel.orDash("SO-1"))
    }

    func testALineIsPackedWhenAllItsBoxesAre() throws {
        XCTAssertTrue(FreightStatusModel.isPacked(lines.get(0)))
        XCTAssertFalse(FreightStatusModel.isPacked(lines.get(1)))
    }

    func testFiltersAndSearchesOrderLines() throws {
        let first = JList<PyDict>.of(lines.get(0))
        let second = JList<PyDict>.of(lines.get(1))
        XCTAssertEqual(2, FreightStatusModel.shownLines(lines, "all", "").size())
        assertEquals(first, FreightStatusModel.shownLines(lines, "packed", ""))
        assertEquals(second, FreightStatusModel.shownLines(lines, "in_packing", ""))
        assertEquals("so-2", FreightStatusModel.needle("  SO-2 "))
        assertEquals(second, FreightStatusModel.shownLines(lines, "all", "so-2"))
        assertEquals(first, FreightStatusModel.shownLines(lines, "all", "a-100"))
        assertEquals(second, FreightStatusModel.shownLines(lines, "all", "dayton"))
        assertEquals(second, FreightStatusModel.shownLines(lines, "all", "carton c"))
        XCTAssertTrue(FreightStatusModel.shownLines(lines, "packed", "so-2").isEmpty())
    }

    func testFiltersAndSearchesOrders() throws {
        XCTAssertEqual(2, try FreightStatusModel.shownOrders(wh, "all", "").size())
        assertEquals("SO-1", try FreightStatusModel.shownOrders(wh, "packed", "").getChecked(0).get("order_number"))
        assertEquals("SO-2", try FreightStatusModel.shownOrders(wh, "all", "dayton").getChecked(0).get("order_number"))
        XCTAssertEqual(1, try FreightStatusModel.shownOrders(wh, "all", "so-1").size())
        XCTAssertEqual(0, try FreightStatusModel.shownOrders(wh, "packed", "so-2").size())
        XCTAssertEqual(0, try FreightStatusModel.shownOrders(nil, "all", "").size())
    }

    func testSelection() throws {
        let ids: JList<String> = FreightStatusModel.ids(true, lines)
        assertEquals(JList<String>.of("a", "c"), ids)
        assertEquals(JList<String>.of("SO-1", "SO-2"), FreightStatusModel.ids(false, try Docs.maps(wh, "orders")))
        assertEquals(JList<String>.of("c"), FreightStatusModel.chosen(ids, JSet<String>.of("c", "gone")))
        XCTAssertFalse(FreightStatusModel.allPicked(ids, JSet<String>.of("c")))
        XCTAssertTrue(FreightStatusModel.allPicked(ids, JSet<String>.of("a", "c", "x")))
        XCTAssertFalse(FreightStatusModel.allPicked(JList<String>(), JSet<String>()))
        assertEquals("Select rows to update them together", FreightStatusModel.pickedText(0))
        assertEquals("3 selected", FreightStatusModel.pickedText(3))
    }

    func testActions() throws {
        assertEquals(Docs.of("type", "set_packed", "line_ids", Docs.listOf("a", "c"), "status", "packed"),
                FreightStatusModel.markAction(true, JList<String>.of("a", "c"), "packed"))
        assertEquals(Docs.of("type", "order_status", "orders", Docs.listOf("SO-1"), "status", "in_packing"),
                FreightStatusModel.markAction(false, JList<String>.of("SO-1"), "in_packing"))
        assertEquals(Docs.of("type", "set_packed", "line_ids", Docs.listOf("c"), "qty", 8), FreightStatusModel.packedAction("c", 8))
    }

    func testReadsNumbersTheWayTheFieldAlwaysDid() throws {
        XCTAssertEqual(0.0, try FreightStatusModel.number(""))
        XCTAssertEqual(0.0, try FreightStatusModel.number("   "))
        XCTAssertEqual(12.0, try FreightStatusModel.number(" 12 "))
        XCTAssertEqual(1200.0, try FreightStatusModel.number("1.2e3"))
        XCTAssertEqual(16.0, try FreightStatusModel.number("0x10"))
        XCTAssertEqual(5.0, try FreightStatusModel.number("0b101"))
        XCTAssertEqual(8.0, try FreightStatusModel.number("0o10"))
        XCTAssertEqual(0.5, try FreightStatusModel.number(".5"))
        XCTAssertEqual(5.0, try FreightStatusModel.number("5."))
        XCTAssertEqual(-3.0, try FreightStatusModel.number("-3"))
        for text in ["12 boxes", "1,5", "NaN", "12d"] {
            let n: Double = try FreightStatusModel.number(text)
            XCTAssertTrue(n.isNaN, text)
        }
        let infinite: Double = try FreightStatusModel.number("Infinity")
        XCTAssertTrue(infinite.isInfinite)
    }

    func testAPackedQuantityIsAWholeNumberThatDiffers() throws {
        XCTAssertEqual(8, try FreightStatusModel.packedEdit("8", 0.0))
        XCTAssertEqual(8, try FreightStatusModel.packedEdit(" 8.0 ", 0.0))
        XCTAssertEqual(-1, try FreightStatusModel.packedEdit("-1", 0.0))
        for text in ["", "  ", "2.5", "four", "4", "Infinity"] {
            let n: Int? = try FreightStatusModel.packedEdit(text, 4.0)
            XCTAssertNil(n, text)
        }
    }

    func testWords() throws {
        assertEquals("24 on pallets: the packed quantity cannot be lower", FreightStatusModel.packedTip(24.0))
        XCTAssertNil(FreightStatusModel.packedTip(0.0))
        assertEquals("Showing the first 400 of 10,000 rows. Search or filter to narrow the list; the buttons act on every selected row.",
                FreightStatusModel.cutText(10000))
        XCTAssertEqual(400, FreightStatusModel.MAX_ROWS)
    }

    func testShareOfBoxesPacked() throws {
        XCTAssertEqual(0.75, FreightStatusModel.packedShare(Docs.of("boxes", 80.0, "packed", 60.0)))
        XCTAssertNil(FreightStatusModel.packedShare(Docs.of("boxes", 0.0, "packed", 0.0)))
        XCTAssertNil(FreightStatusModel.packedShare(nil))
    }
}
