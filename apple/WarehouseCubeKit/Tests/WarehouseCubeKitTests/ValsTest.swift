import Foundation
import XCTest
@testable import WarehouseCubeKit

final class ValsTest: XCTestCase {
    func testWhatCountsAsSet() throws {
        try WhT.no(Vals.truthy(nil as Any?))
        try WhT.no(Vals.truthy(""))
        try WhT.no(Vals.truthy(0))
        try WhT.no(Vals.truthy(0.0))
        try WhT.no(Vals.truthy(Double.nan))
        try WhT.no(Vals.truthy(false))
        try WhT.yes(Vals.truthy("0"))
        try WhT.yes(Vals.truthy(3))
        try WhT.yes(Vals.truthy(Py.listOf()))
        try WhT.yes(Vals.truthy(Py.dict()))
        try WhT.no(Vals.truthy(nil, "anything"))
        try WhT.yes(Vals.truthy(Py.dict("a", 1), "a"))
    }

    func testTextOfValues() throws {
        try WhT.text("12", Vals.text(12))
        try WhT.text("12", Vals.text(12.0))
        try WhT.text("12.5", Vals.text(12.5))
        try WhT.text("null", Vals.text(nil))
        try WhT.text("", Vals.str(Py.dict("a", nil), "a"))
        try WhT.text("", Vals.str(nil, "a"))
        try WhT.text("x", Vals.str(Py.dict("a", "x"), "a"))
        try WhT.number(0, Vals.num(Py.dict(), "missing"))
        try WhT.texts(["a", "b"], Vals.texts(Py.dict("n", Py.listOf("a", "b")), "n"))
        try WhT.texts([], Vals.texts(Py.dict(), "n"))
    }

    func testLabelsAreComparedWithoutCaseAndBlanks() throws {
        try WhT.text("plt-002", Vals.key("  PLT-002 "))
        try WhT.text("abc", Vals.lower("ABC"))
    }

    func testNumbersAsTyped() throws {
        try WhT.number(12, Vals.toNumber("12"))
        try WhT.number(12.5, Vals.toNumber(" 12.5 "))
        try WhT.number(0, Vals.toNumber(""))
        try WhT.number(0, Vals.toNumber("   "))
        try WhT.number(1000, Vals.toNumber("1e3"))
        try WhT.number(255, Vals.toNumber("0xff"))
        try WhT.yes(Vals.toNumber("12 boxes").isNaN)
        try WhT.yes(Vals.toNumber("1,5").isNaN)
        try WhT.number(Double.infinity, Vals.toNumber("Infinity"))
        try assertEquals(7, Vals.number(7.0))
        try assertEquals(7.5, Vals.number(7.5))
    }

    func testANumberOfBoxesIsWholeAndAtLeastOne() throws {
        try WhT.whole(20, Vals.boxCount("20"))
        try WhT.whole(1, Vals.boxCount(" 1 "))
        try WhT.null(Vals.boxCount("0"))
        try WhT.null(Vals.boxCount("-3"))
        try WhT.null(Vals.boxCount("2.5"))
        try WhT.null(Vals.boxCount(""))
        try WhT.null(Vals.boxCount("many"))
    }
}
