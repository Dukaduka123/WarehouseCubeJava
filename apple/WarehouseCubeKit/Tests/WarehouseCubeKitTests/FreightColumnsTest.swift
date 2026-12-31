import Foundation
import XCTest
@testable import WarehouseCubeKit

final class FreightColumnsTest: XCTestCase {
    private typealias Column = FreightColumns.Column
    private typealias Edit = FreightColumns.Edit
    private typealias Outcome = FreightColumns.Outcome

    private func col(_ key: String) throws -> Column {
        return try XCTUnwrap(FreightColumns.column(key))
    }

    private func edit(_ key: String, _ text: String, _ stored: String) throws -> Edit {
        return try FreightColumns.edit(try col(key), text, stored, "in", "lb")
    }

    private func show(_ line: PyDict, _ key: String, _ lengthUnit: String, _ weightUnit: String) throws -> String {
        return try FreightColumns.show(line, try col(key), lengthUnit, weightUnit)
    }

    func testHasEveryColumnInOrder() throws {
        let keys = JList<String>()
        let labels = JList<String>()
        for c in FreightColumns.COLUMNS {
            keys.add(c.key)
            labels.add(c.label)
        }
        assertEquals(JList<String>.of("sku", "name", "quantity", "length_cm", "width_cm", "height_cm", "weight_kg", "freight_type", "rotation", "stackable",
                "floor_only", "fragile", "max_stack", "max_load_kg", "priority", "delivery_stop", "destination", "order_number", "category"), keys)
        assertEquals(JList<String>.of("SKU", "Description", "Qty", "Length", "Width", "Height", "Weight", "Type", "Rotation", "Stackable", "Floor only",
                "Fragile", "Max stack", "Max load", "Priority", "Stop", "Destination", "Order", "Category"), labels)
    }

    func testTracksAreTheStatusIconTheColumnsAndTheRemoveButton() throws {
        let tracks: JList<Tracks.Track> = try FreightColumns.template()
        XCTAssertEqual(21, tracks.size())
        XCTAssertEqual(36.0, tracks.get(0).min)
        XCTAssertEqual(0.0, tracks.get(0).weight)
        XCTAssertEqual(128.0, tracks.get(1).min)
        XCTAssertEqual(72.0, tracks.get(3).min)
        XCTAssertEqual(40.0, tracks.get(20).min)
    }

    func testHeadersCarryTheUnits() throws {
        assertEquals("Length (in)", FreightColumns.headerText(try col("length_cm"), "in", "lb"))
        assertEquals("Weight (kg)", FreightColumns.headerText(try col("weight_kg"), "cm", "kg"))
        assertEquals("Max load (lb)", FreightColumns.headerText(try col("max_load_kg"), "in", "lb"))
        assertEquals("Qty", FreightColumns.headerText(try col("quantity"), "in", "lb"))
    }

    func testShowsValuesInTheChosenUnits() throws {
        let line: PyDict = Docs.of("sku", "A", "quantity", 4.0, "length_cm", 60.96, "width_cm", 0.0, "weight_kg", nil, "stackable", true,
                "max_load_kg", 45.359237)
        assertEquals("A", try show(line, "sku", "in", "lb"))
        assertEquals("4", try show(line, "quantity", "in", "lb"))
        assertEquals("24", try show(line, "length_cm", "in", "lb"))
        assertEquals("60.96", try show(line, "length_cm", "cm", "kg"))
        assertEquals("", try show(line, "width_cm", "in", "lb"))
        assertEquals("", try show(line, "height_cm", "in", "lb"))
        assertEquals("", try show(line, "weight_kg", "in", "lb"))
        assertEquals("100", try show(line, "max_load_kg", "in", "lb"))
        assertEquals("true", try show(line, "stackable", "in", "lb"))
    }

    func testAnUnchangedCellStoresNothing() throws {
        XCTAssertEqual(Outcome.SAME, try edit("quantity", " 4 ", "4").outcome)
        XCTAssertEqual(Outcome.SAME, try edit("sku", "A-1", "A-1").outcome)
        XCTAssertEqual(Outcome.SAME, try edit("weight_kg", "", "").outcome)
    }

    func testTextIsStoredTrimmed() throws {
        let e: Edit = try edit("sku", "  DRUM-2 ", "DRUM")
        XCTAssertEqual(Outcome.STORE, e.outcome)
        assertEquals("DRUM-2", e.value)
        assertEquals("", try edit("name", "   ", "Drum").value)
    }

    func testSizesAreReadInTheShownUnitAndStoredInCentimetres() throws {
        let e: Edit = try edit("length_cm", "30", "24")
        XCTAssertEqual(Outcome.STORE, e.outcome)
        XCTAssertEqual(76.2, try XCTUnwrap(e.value as? Double), accuracy: 1e-9)
        let cm: Edit = try FreightColumns.edit(try col("length_cm"), "30", "24", "cm", "kg")
        XCTAssertEqual(30.0, try XCTUnwrap(cm.value as? Double), accuracy: 1e-9)
        XCTAssertEqual(Outcome.REFUSED, try edit("length_cm", "0", "24").outcome)
        XCTAssertEqual(Outcome.REFUSED, try edit("length_cm", "-3", "24").outcome)
        XCTAssertEqual(Outcome.REFUSED, try edit("length_cm", "abc", "24").outcome)
        XCTAssertEqual(Outcome.RESTORE, try edit("length_cm", "", "24").outcome)
    }

    func testAWeightIsStoredInKilogramsAndCanBeUnknown() throws {
        let e: Edit = try edit("weight_kg", "100", "")
        XCTAssertEqual(Outcome.STORE, e.outcome)
        XCTAssertEqual(45.359237, try XCTUnwrap(e.value as? Double), accuracy: 1e-6)
        let none: Edit = try edit("weight_kg", "", "100")
        XCTAssertEqual(Outcome.STORE, none.outcome)
        XCTAssertNil(none.value)
        XCTAssertEqual(Outcome.REFUSED, try edit("weight_kg", "0", "100").outcome)
        XCTAssertEqual(Outcome.REFUSED, try edit("weight_kg", "-1", "100").outcome)
        XCTAssertEqual(Outcome.STORE, try edit("max_load_kg", "0", "100").outcome)
    }

    func testWholeNumberColumnsTakeWholeNumbersOnly() throws {
        let e: Edit = try edit("quantity", "12", "4")
        XCTAssertEqual(Outcome.STORE, e.outcome)
        assertEquals(12, e.value)
        XCTAssertEqual(Outcome.REFUSED, try edit("quantity", "2.5", "4").outcome)
        XCTAssertEqual(Outcome.REFUSED, try edit("quantity", "0", "4").outcome)
        XCTAssertEqual(Outcome.REFUSED, try edit("quantity", "many", "4").outcome)
        XCTAssertEqual(Outcome.RESTORE, try edit("quantity", "", "4").outcome)
        assertEquals(-2, try edit("priority", "-2", "0").value)
        XCTAssertEqual(Outcome.REFUSED, try edit("max_stack", "0", "").outcome)
        XCTAssertNil(try edit("max_stack", "", "3").value)
        XCTAssertEqual(Outcome.STORE, try edit("delivery_stop", "", "2").outcome)
    }

    func testSaysWhyAValueIsRefused() throws {
        assertEquals("Enter a weight above 0, or leave it empty when it is not known", FreightColumns.refusal(try col("weight_kg")))
        assertEquals("Not a valid value", FreightColumns.refusal(try col("quantity")))
    }

    func testOffersTheFilters() throws {
        let keys = JList<String>()
        for f in FreightColumns.FILTERS {
            keys.add(f.key)
        }
        assertEquals(JList<String>.of("all", "attention", "errors", "no_weight", "not_stackable", "fragile", "floor_only"), keys)
    }
}
