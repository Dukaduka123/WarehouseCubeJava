import Foundation
import XCTest
@testable import WarehouseCubeKit

/**
 * Handling units (pallets, crates, cartons) against reference results
 * (parity/make_engine_rest_golden.py).
 *
 * Units of mixed products are found by the search over packing variants. Each such search has
 * a time limit of 600 seconds, and the reference results were only written after checking that
 * every one of them ran all its variants.
 */
final class PalletsReferenceTest: XCTestCase {

    // PORT: `try!` because a `static let` cannot throw; a reference file that cannot be read stops
    // the tests, as it does in Java (where the class then cannot be loaded).
    private static let DATA: PyDict = try! Golden.loadMap("engine/pallets.json")
    private static let TIME_LIMIT: Double = 600.0

    static func packaging(_ d: PyDict) throws -> Pallets.Packaging {
        var inner: Pallets.Inner? = nil
        if d.get("inner") != nil {
            let i = try Py.list(d.get("inner"))
            let innerLength: Double = try RestCases.need(EngineCases.num(i.get(0)))
            let innerWidth: Double = try RestCases.need(EngineCases.num(i.get(1)))
            let innerHeight: Double = try RestCases.need(EngineCases.num(i.get(2)))
            inner = Pallets.Inner(innerLength, innerWidth, innerHeight)
        }
        let name: String = try Py.s(d.get("name"))
        let kind: String = try Py.s(d.get("kind"))
        let length: Double = try RestCases.need(EngineCases.num(d.get("length")))
        let width: Double = try RestCases.need(EngineCases.num(d.get("width")))
        let height: Double = try RestCases.need(EngineCases.num(d.get("height")))
        let tare: Double = try RestCases.need(EngineCases.num(d.get("tare")))
        let maxHeight: Double? = try EngineCases.num(d.get("max_height"))
        let maxGross: Double? = try EngineCases.num(d.get("max_gross"))
        let overhang: Double = try RestCases.need(EngineCases.num(d.get("overhang")))
        let pattern: String = try Py.s(d.get("pattern"))
        return Pallets.Packaging(name, kind, length, width, height, inner, tare, maxHeight, maxGross, overhang, pattern)
    }

    private static func unitDoc(_ u: Pallets.Unit, _ expected: Any?) throws -> PyDict {
        let rows = PyList()
        for p in u.placements {
            let row: PyList = try EngineCases.prow(p)
            rows.add(row)
        }
        let cleanRows: Any? = try EngineCases.clean(rows)
        let d = PyDict()
        let counts = PyList()
        for e in u.counts.entrySet() {
            counts.add(Py.listOf(e.key, e.value))
        }
        d.put("counts", counts)
        d.put("length", u.length)
        d.put("width", u.width)
        d.put("height", u.height)
        d.put("weight", u.weight)
        d.put("pattern", u.pattern)
        d.put("layers", RestCases.boxed(u.layers))
        d.put("copies", u.copies)
        d.put("notes", RestCases.texts(u.notes))
        d.put("metrics", u.metrics)
        let placementsSha1: String = try EngineCases.digest(cleanRows)
        d.put("placements_sha1", placementsSha1)
        var wanted = PyDict()
        if jValue(expected) != nil {
            wanted = try Py.map(expected)
        }
        let result: PyDict = try RestCases.resultDoc(u.result, wanted.get("result"))
        d.put("result", result)
        if wanted.containsKey("placements") {
            d.put("placements", cleanRows)
        }
        return try Py.map(EngineCases.clean(d))
    }

    private static func buildDoc(_ b: Pallets.Build, _ expected: PyDict) throws -> PyDict {
        let d = PyDict()
        let truck: PyDict = try RestCases.truckDoc(b.truck)
        d.put("truck", truck)
        let wanted: PyList = try Py.list(expected.get("units"))
        let units = PyList()
        for i in 0..<b.units.size() {
            let want: Any? = i < wanted.size() ? wanted.get(i) : nil
            let unit: PyDict = try unitDoc(b.units.get(i), want)
            units.add(unit)
        }
        d.put("units", units)
        let left = PyList()
        for x in b.left {
            left.add(Py.listOf(x.line, x.count, x.reason))
        }
        d.put("left", left)
        return d
    }

    func testUnitsForManyKindsOfPackagingAndFreight() throws {
        let cases: PyList = try Py.list(PalletsReferenceTest.DATA.get("build"))
        let n = try RestCases.replay("pallets.json build", cases) { (c: PyDict) throws -> Any? in
            let p: Pallets.Packaging = try PalletsReferenceTest.packaging(Py.map(c.get("packaging")))
            let items: JList<ItemType> = try EngineCases.items(c.get("items"))
            let options: PackOptions? = try RestCases.optionsOrNull(c.get("options"))
            let b: Pallets.Build = try Pallets.build(p, items, Py.b(c.get("mixed")), options, PalletsReferenceTest.TIME_LIMIT)
            return try PalletsReferenceTest.buildDoc(b, Py.map(c.get("expected")))
        }
        XCTAssertTrue(n >= 300, "cases: " + String(n))
    }

    func testTheSpaceAUnitIsPlannedIn() throws {
        let cases: PyList = try Py.list(PalletsReferenceTest.DATA.get("space"))
        let n = try RestCases.replay("pallets.json space", cases) { (c: PyDict) throws -> Any? in
            let s: Pallets.Space = try Pallets.space(PalletsReferenceTest.packaging(Py.map(c.get("packaging"))))
            let r: Pallets.Region = s.region
            let d = PyDict()
            let truck: PyDict = try RestCases.truckDoc(s.truck)
            d.put("truck", truck)
            d.put("region", Py.listOf(r.xFrom, r.xTo, r.yFrom, r.yTo, r.floor))
            return d
        }
        XCTAssertTrue(n >= 17, "cases: " + String(n))
    }

    func testPackagingThatIsRefused() throws {
        let cases: PyList = try Py.list(PalletsReferenceTest.DATA.get("errors"))
        let n = try RestCases.replay("pallets.json errors", cases) { (c: PyDict) throws -> Any? in
            do {
                try Pallets.checkPackaging(PalletsReferenceTest.packaging(Py.map(c.get("packaging"))))
                return "accepted"
            } catch let e as IllegalArgumentException {
                return try RestCases.errorDoc(e)
            }
        }
        XCTAssertTrue(n >= 18, "cases: " + String(n))
    }

    func testOptionsForBuildingAUnit() throws {
        let cases: PyList = try Py.list(PalletsReferenceTest.DATA.get("unit_options"))
        XCTAssertTrue(cases.size() >= 5)
        for o in cases {
            let c = try Py.map(o)
            let options: PackOptions? = try RestCases.optionsOrNull(c.get("options"))
            let limit: Double = try RestCases.need(EngineCases.num(c.get("time_limit")))
            let got: PackOptions = try Pallets.unitOptions(options, limit)
            let doc: PyDict = try RestCases.optionsDoc(got)
            Golden.assertSame(c.get("expected"), doc, 0.0)
        }
        let timed: PyDict = try RestCases.optionsDoc(Pallets.unitOptions(nil, 2.0))
        let plain: PyDict = try RestCases.optionsDoc(Pallets.unitOptions(nil))
        Golden.assertSame(timed, plain, 0.0)
    }

    func testConstants() throws {
        let k: PyDict = try Py.map(PalletsReferenceTest.DATA.get("constants"))
        assertEquals(k.get("kinds"), RestCases.texts(Pallets.KINDS), "kinds")
        assertEquals(k.get("patterns"), RestCases.texts(Pallets.PATTERNS), "patterns")
        assertEquals(k.get("eps"), Pallets.EPS, "eps")
        // ((Number) x).intValue()
        let maxUnits: Int = try Py.i(k.get("max_units"))
        XCTAssertEqual(maxUnits, Pallets.MAX_UNITS)
    }
}
