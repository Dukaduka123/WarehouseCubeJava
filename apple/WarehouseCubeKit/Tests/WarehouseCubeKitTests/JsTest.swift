import Foundation
import XCTest
@testable import WarehouseCubeKit

final class JsTest: UiTestCase {
    func testWritesNumbersTheShortestWay() throws {
        assertEquals("48", Js.str(48))
        assertEquals("47.5", Js.str(47.5))
        assertEquals("0", Js.str(-0.0))
        assertEquals("-1.5", Js.str(-1.5))
        assertEquals("0.1", Js.str(0.1))
        assertEquals("0.30000000000000004", Js.str(0.1 + 0.2))
        assertEquals("0.000001", Js.str(1e-6))
        assertEquals("1e-7", Js.str(1e-7))
        assertEquals("1.5e-7", Js.str(1.5e-7))
        assertEquals("100000000000000000000", Js.str(1e20))
        assertEquals("1e+21", Js.str(1e21))
        assertEquals("1.2345e+25", Js.str(1.2345e25))
        assertEquals("123456789.125", Js.str(123456789.125))
        assertEquals("NaN", Js.str(Double.nan))
        assertEquals("-Infinity", Js.str(-Double.infinity))
    }

    func testWritesFixedDecimals() throws {
        assertEquals("23.622", Js.toFixed(23.62204724409449, 3))
        assertEquals("1.00", Js.toFixed(1, 2))
        assertEquals("0", Js.toFixed(0.4, 0))
        assertEquals("1", Js.toFixed(0.5, 0))
        assertEquals("3", Js.toFixed(2.5, 0))
        assertEquals("1.0", Js.toFixed(1.005, 1))
        assertEquals("1.00", Js.toFixed(1.005, 2))
        assertEquals("-1.4", Js.toFixed(-1.45, 1))
        assertEquals("-0.00", Js.toFixed(-0.0001, 2))
        assertEquals("0.00", Js.toFixed(-0.0, 2))
        assertEquals("1e+21", Js.toFixed(1e21, 2))
        assertEquals(47.5, try Js.number("47.50"))
    }

    func testGroupsThousands() throws {
        assertEquals("45,000", Js.grouped(45000.00001, 0))
        assertEquals("1,234,567.9", Js.grouped(1234567.89, 1))
        assertEquals("999", Js.grouped(999, 2))
        assertEquals("1,000", Js.grouped(999.5, 0))
        assertEquals("52.5", Js.grouped(52.5, 2))
        assertEquals("-1,234.5", Js.grouped(-1234.5, 1))
        assertEquals("0.1", Js.grouped(0.05, 1))
        assertEquals("-0", Js.grouped(-0.04, 1))
        assertEquals("0", Js.grouped(0, 3))
    }

    func testRoundsHalvesUp() throws {
        assertEquals(3.0, Js.round(2.5))
        assertEquals(-2.0, Js.round(-2.5))
        assertEquals(-3.0, Js.round(-2.6))
        assertEquals(2.0, Js.round(2.4999))
        assertEquals(0.0, Js.round(0.49999999999999994))
        assertTrue(Js.isInteger(4))
        assertFalse(Js.isInteger(4.5))
        assertFalse(Js.isInteger(Double.nan))
    }

    func testTrimsEveryKindOfSpace() throws {
        assertEquals("a b", Js.trim(" \u{a0}\ta b\u{feff}\n"))
        assertEquals("", Js.trim(nil))
    }

    func testWritesAndReadsJson() throws {
        let doc: PyDict = Docs.of("a", 60, "b", 60.0, "c", 0.75, "d", nil, "e", true, "f", "é\"\\\n\u{1}",
                "g", Docs.listOf(1, 2.5, "x"), "h", Docs.of(), "i", Double.nan)
        let text: String = "{\"a\":60,\"b\":60,\"c\":0.75,\"d\":null,\"e\":true,\"f\":\"é\\\"\\\\\\n\\u0001\",\"g\":[1,2.5,\"x\"],\"h\":{},\"i\":null}"
        assertEquals(text, Js.stringify(doc))
        let back: Any? = try Js.parse("{\"b\":1,\"10\":2,\"a\":[1.0,2,{\"z\":null}],\"2\":\"x\",\"01\":3}")
        assertEquals("{\"2\":\"x\",\"10\":2,\"b\":1,\"a\":[1,2,{\"z\":null}],\"01\":3}", Js.stringify(back))
        assertEquals(1, try Docs.map(back)?.get("b"))
        assertEquals(1.0, try Docs.list(Docs.map(back), "a").get(0))
        assertEquals(Js.stringify(Docs.of("x", 12)), Js.stringify(Docs.of("x", 12.0)))
    }

    func testReadsAndChangesDocumentsWithoutTouchingThem() throws {
        let lines = PyList()
        let doc: PyDict = Docs.of("name", "X", "n", 3, "x", 1.5, "on", true, "lines", lines, "inner", Docs.of("k", "v"))
        assertEquals("X", Docs.str(doc, "name"))
        assertEquals("-", Docs.str(doc, "missing", "-"))
        assertEquals(3.0, Docs.num(doc, "n"))
        assertNull(Docs.num(doc, "name"))
        assertEquals(7.0, Docs.num(doc, "missing", 7))
        assertEquals(3, Docs.integer(doc, "n", 0))
        assertTrue(Docs.bool(doc, "on"))
        assertFalse(Docs.bool(doc, "n"))
        assertTrue(Docs.bool(doc, "missing", true))
        assertEquals("v", try Docs.map(doc, "inner")?.get("k"))
        assertEquals(0, try Docs.list(doc, "missing").size())
        assertNull(Docs.str(nil, "x"))

        let changed: PyDict = Docs.with(doc, "name", "Y", "new", 1)
        assertEquals("X", doc.get("name"))
        assertEquals("Y", changed.get("name"))
        assertSame(lines, changed.get("lines"))
        assertEquals(names("name", "n", "x", "on", "lines", "inner", "new"), JList<String>(changed.keySet()))
        assertFalse(Docs.without(doc, "n").containsKey("n"))
        assertTrue(doc.containsKey("n"))
        assertEquals(Docs.of("a", 1, "b", 3, "c", 4), Docs.merge(Docs.of("a", 1, "b", 2), nil, Docs.of("b", 3, "c", 4)))

        let list: JList<PyDict> = docs(Docs.of("id", "a", "v", 1), Docs.of("id", "b", "v", 2))
        assertSame(list.get(1), Docs.byKey(list, "id", "b"))
        assertNull(Docs.byKey(list, "id", "c"))
        let one: PyDict? = Docs.find(list) { m in Docs.integer(m, "v", 0) == 1 }
        assertSame(list.get(0), one)
        let other: PyDict = Docs.of("id", "b", "v", 9)
        let replaced: JList<PyDict> = Docs.replaceByKey(list, "id", "b", other)
        assertSame(list.get(0), replaced.get(0))
        assertSame(other, replaced.get(1))
        assertNotSame(list, replaced)
        assertEquals(3, Docs.append(list, other).size())
        assertEquals(2, list.size())
        let kept: JList<PyDict> = Docs.filter(list) { m in Docs.str(m, "id") == "a" }
        assertEquals(1, kept.size())

        assertTrue(Docs.same(1, 1.0))
        assertTrue(Docs.same("a", "a"))
        assertFalse(Docs.same(Docs.of(), Docs.of()))
        assertFalse(Docs.same(nil, 0))
        assertTrue(Docs.same(nil, nil))
    }

    /** Not in the Java: a list of records read twice is one object there without further ado. */
    func testAListOfRecordsReadTwiceIsOneObject() throws {
        let doc: PyDict = Docs.of("lines", Docs.listOf(Docs.of("id", "a")))
        let first: JList<PyDict> = try Docs.maps(doc, "lines")
        assertSame(first, try Docs.maps(doc, "lines"))
        assertNotSame(first, try Docs.maps(Docs.of("lines", Docs.listOf(Docs.of("id", "a"))), "lines"))
        try Docs.list(doc, "lines").add(Docs.of("id", "b"))
        assertEquals(2, try Docs.maps(doc, "lines").size())
    }
}
