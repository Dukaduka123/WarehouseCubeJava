import Foundation
import XCTest
@testable import WarehouseCubeKit

/** The small pieces of the reports against the recorded reference: units, percentages, pictures, barcodes. */
final class ExportsFunctionsTest: XCTestCase {

    private static func ref() throws -> PyDict {
        return try ExportsFixture.loadMap("functions.json")
    }

    // PORT: helper. A text or null, as a document value.
    private static func any(_ s: String?) -> Any? {
        return jValue(s)
    }

    func testConstants() throws {
        let c: PyDict = try Py.map(ExportsFunctionsTest.ref().get("constants"))
        Golden.assertSame(c.get("CM_PER"), Exports.CM_PER, 0.0)
        Golden.assertSame(c.get("KG_PER"), Exports.KG_PER, 0.0)
        let decimals: PyDict = try Py.map(c.get("LEN_DECIMALS"))
        XCTAssertEqual(decimals.keySet(), Exports.LEN_DECIMALS.keySet())
        for e in decimals.entrySet() {
            XCTAssertEqual(try Py.i(e.value), Exports.LEN_DECIMALS.get(e.key))
        }
        assertEquals(c.get("DISCLAIMER"), Exports.DISCLAIMER)
        assertEquals(c.get("PALLET_DISCLAIMER"), Exports.PALLET_DISCLAIMER)
        Golden.assertSame(c.get("TURN"), Exports.TURN, 0.0)
        assertEquals(c.get("STEP_HEADER"), Exports.STEP_HEADER)
        assertEquals(c.get("LOAD_HEADER"), Exports.LOAD_HEADER)
        assertEquals(c.get("version"), Exports.VERSION)
    }

    func testUnitsAndTheirTexts() throws {
        var checked = 0
        for o in try Py.list(ExportsFunctionsTest.ref().get("units")) {
            let ref: PyDict = try Py.map(o)
            let u = Exports.Units(try Py.mapN(ref.get("units")))
            let what: String = jStr(ref.get("units"))
            assertEquals(ref.get("length"), u.length, what)
            assertEquals(ref.get("weight"), u.weight, what)
            assertEquals(ref.get("imperial"), u.imperial, what)
            assertEquals(ref.get("vol_unit"), u.volUnit(), what)
            for r in try Py.list(ref.get("len")) {
                let row: PyList = try Py.list(r)
                Golden.assertSame(row.get(1), try u.len(row.get(0)), 0.0)
                assertEquals(row.get(2), try u.lenText(row.get(0)), what + " " + jStr(row.get(0)))
                checked += 1
            }
            for r in try Py.list(ref.get("wt")) {
                let row: PyList = try Py.list(r)
                Golden.assertSame(row.get(1), try u.wt(row.get(0)), 0.0)
                assertEquals(row.get(2), try u.wtText(row.get(0)), what + " " + jStr(row.get(0)))
                checked += 1
            }
            for r in try Py.list(ref.get("vol")) {
                let row: PyList = try Py.list(r)
                Golden.assertSame(row.get(1), try u.vol(row.get(0)), 0.0)
                assertEquals(row.get(2), try u.volText(row.get(0)), what + " " + jStr(row.get(0)))
                checked += 1
            }
            for r in try Py.list(ref.get("dims")) {
                let row: PyList = try Py.list(r)
                assertEquals(row.get(3), try u.dims(row.get(0), row.get(1), row.get(2)), what)
                checked += 1
            }
        }
        XCTAssertTrue(checked > 900, "cases: " + String(checked))
    }

    func testPercentages() throws {
        for r in try Py.list(ExportsFunctionsTest.ref().get("pct")) {
            let row: PyList = try Py.list(r)
            assertEquals(row.get(1), try Exports.pct(row.get(0)), jStr(row.get(0)))
        }
    }

    func testPictureData() throws {
        for r in try Py.list(ExportsFunctionsTest.ref().get("images")) {
            let row: PyList = try Py.list(r)
            let raw: [UInt8]? = try Exports.imageBytes(row.get(0))
            let what: String = jStr(row.get(0))
            if jValue(row.get(1)) == nil {
                XCTAssertNil(raw, what)
            } else {
                let expected: [UInt8] = try StorageFixture.b64(row.get(1))
                XCTAssertEqual(expected, raw, what)
            }
        }
    }

    func testBarcodes() throws {
        let ref: PyDict = try ExportsFunctionsTest.ref()
        var withBars = 0
        for r in try Py.list(ref.get("codes")) {
            let row: PyDict = try Py.map(r)
            let text: Any? = row.get("text")
            let shown: String = jStr(text)
            assertEquals(row.get("svg"), try Exports.code39Svg(text), "barcode of " + shown)
            let value: String = Exports.code39Value(text)
            if row.containsKey("bars") {
                assertEquals(row.get("encoded"), "*" + value + "*", "characters of " + shown)
                assertEquals(row.get("bars"), ExportsFunctionsTest.any(Exports.code39Bars(value)), "bars of " + shown)
                withBars += 1
            } else {
                XCTAssertNil(Exports.code39Bars(value), "bars of " + shown)
            }
        }
        XCTAssertTrue(withBars > 500, "barcodes: " + String(withBars))
        let patterns: PyDict = try Py.map(Py.map(ref.get("code39")).get("patterns"))
        XCTAssertEqual(patterns.size(), Exports.CODE39.size())
        for e in patterns.entrySet() {
            assertEquals(e.value, ExportsFunctionsTest.any(Exports.CODE39.get(e.key.jCharAt(0))), e.key)
        }
    }

    func testKindsAndReasons() throws {
        let ref: PyDict = try ExportsFunctionsTest.ref()
        for r in try Py.list(ref.get("kinds")) {
            let row: PyList = try Py.list(r)
            assertEquals(row.get(1), try Exports.kindText(Py.map(row.get(0))), jStr(row.get(0)))
        }
        for r in try Py.list(ref.get("reasons")) {
            let row: PyList = try Py.list(r)
            Golden.assertSame(row.get(1), Exports.reason(try Py.map(row.get(0))), 0.0)
        }
        XCTAssertTrue(Planner.UNPLACED_REASONS.size() > 0)
    }

    private static func look(_ name: String) -> ExportsPdf.Look {
        switch name {
        case "small":
            return ExportsPdf.SMALL
        case "body":
            return ExportsPdf.BODY
        case "h1":
            return ExportsPdf.H1
        case "h2":
            return ExportsPdf.H2
        default:
            return ExportsPdf.Look(ExportsPdf.BOLD, 7.5, 9, 6, 0, "1 1 1")
        }
    }

    /** Lines of the PDF report: the same words on every line, the same spare width, the same height. */
    func testLinesOfParagraphs() throws {
        let ref: PyDict = try ExportsFixture.loadMap("paragraphs.json.gz")
        let failures = JList<String>()
        for r in try Py.list(ref.get("widths")) {
            let row: PyList = try Py.list(r)
            let font: Int = jEquals(row.get(1), "Helvetica") ? ExportsPdf.HELVETICA : ExportsPdf.BOLD
            let expected: Double = try Py.f(row.get(3))
            let width: Double = ExportsPdf.stringWidth(try Py.s(row.get(0)), font, try Py.f(row.get(2)))
            if expected != width {
                failures.add("width of " + jStr(row.get(0)) + ": expected " + jStr(expected) + " but was " + jStr(width))
            }
        }
        var checked = 0
        for r in try Py.list(ref.get("paragraphs")) {
            let p: PyDict = try Py.map(r)
            let look: ExportsPdf.Look = ExportsFunctionsTest.look(try Py.s(p.get("look")))
            let width: Double = try Py.f(p.get("width"))
            let what: String = jStr(p.get("look")) + " " + jStr(width) + " [" + jStr(p.get("text")) + "]"
            let lines: JList<ExportsPdf.Line> = ExportsPdf.breakLines(try Py.s(p.get("text")), look, width)
            let expected: PyList = try Py.list(p.get("lines"))
            let texts = PyList()
            for l in lines {
                texts.add(l.text)
            }
            let expectedTexts = PyList()
            for l in expected {
                expectedTexts.add(try Py.list(l).get(1))
            }
            checked += 1
            if !jEquals(expectedTexts, texts) {
                failures.add(what + ": expected " + jStr(expectedTexts) + " but was " + jStr(texts))
                continue
            }
            for i in 0..<lines.size() {
                let extra: Double = try Py.f(Py.list(expected.get(i)).get(0))
                if extra != lines.get(i).extra {
                    failures.add(what + " line " + String(i) + ": expected " + jStr(extra) + " but was " + jStr(lines.get(i).extra))
                }
            }
            let height: Double = Double(lines.size()) * look.leading
            if try Py.f(p.get("height")) != height {
                failures.add(what + ": height " + jStr(height))
            }
        }
        XCTAssertTrue(checked > 2000, "paragraphs: " + String(checked))
        if !failures.isEmpty() {
            let first: JList<String> = failures.subList(0, Swift.min(6, failures.size()))
            XCTFail(String(failures.size()) + " differences:\n" + jJoin("\n", first))
        }
    }
}
