import Foundation
import XCTest
@testable import WarehouseCubeKit

final class NaturalOrderTest: XCTestCase {
    private let order = NaturalOrder(Locale(identifier: "en_US"))

    /** The expected order is what a browser gives for the same texts with numeric collation in en-US. */
    func testSortsTextsAsABrowserDoes() throws {
        let texts = JList<String>.of("item10", "item2", "Item2", "item 2", "a", "B", "b", "A", "", "10", "9", "1e3", "x-1", "x_1", "x1",
                "x 1", "é", "e", "f", "E", "SKU-0100", "SKU-99", "sku-100", "$5", "#3", "001", "1", "01", "a1b10", "a1b9", "Z", "z", "ä", "1.5", "1,5",
                "abc", "ABC", "aBc", "-", "_", " a", "a b", "ab", "a-b", "a.b", "100", "20")
        texts.sort({ (a: String, b: String) -> Int in self.order.compare(a, b) })
        let expected = JList<String>.of("", " a", "_", "-", "#3", "$5", "001", "1", "01", "1,5", "1.5", "1e3", "9", "10", "20", "100", "a", "A", "ä",
                "a b", "a-b", "a.b", "a1b9", "a1b10", "ab", "abc", "aBc", "ABC", "b", "B", "e", "E", "é", "f", "item 2", "item2", "Item2", "item10",
                "SKU-99", "sku-100", "SKU-0100", "x 1", "x_1", "x-1", "x1", "z", "Z")
        assertEquals(expected, texts)
    }

    func testNumbersCompareByValue() throws {
        XCTAssertTrue(order.compare("SKU-9", "SKU-10") < 0)
        XCTAssertTrue(order.compare("SKU-10", "SKU-9") > 0)
        XCTAssertEqual(0, order.compare("007", "7"))
        XCTAssertTrue(order.compare("box 2 of 12", "box 10 of 12") < 0)
        XCTAssertTrue(order.compare("99999999999999999999998", "99999999999999999999999") < 0)
    }

    func testLowerCaseComesBeforeUpperCaseOfTheSameWord() throws {
        XCTAssertTrue(order.compare("pallet", "Pallet") < 0)
        XCTAssertTrue(order.compare("Pallet", "pallets") < 0)
        XCTAssertEqual(0, order.compare("same", "same"))
    }
}
