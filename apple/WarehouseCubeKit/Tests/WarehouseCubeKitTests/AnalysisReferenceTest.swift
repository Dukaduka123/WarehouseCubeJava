import Foundation
import XCTest
@testable import WarehouseCubeKit

/**
 * The weight, stability and unloading reports, the loading-time estimate, the free space and the
 * whole assessment of an arrangement, against reference results
 * (parity/make_engine_rest_golden.py). Nothing here depends on the clock; every number is
 * compared exactly.
 */
final class AnalysisReferenceTest: XCTestCase {

    // PORT: `try!` because a `static let` cannot throw; a reference file that cannot be read stops
    // the tests, as it does in Java (where the class then cannot be loaded).
    private static let DATA: PyDict = try! Golden.loadMap("engine/analysis.json")

    /** Everything that is made of one arrangement, in the parts the reference has. */
    private static func reportsOf(_ c: PyDict, _ freight: PyList) throws -> Any? {
        let expected: PyDict = try Py.map(c.get("expected"))
        let truck: Truck = try EngineCases.truck(Py.map(c.get("truck")))
        // ((Number) x).intValue()
        let index: Int = try Py.i(c.get("items"))
        let items: JList<ItemType> = try EngineCases.items(freight.get(index))
        let opts: PackOptions = try RestCases.options(Py.map(c.get("options")))
        let out = PyDict()
        do {
            let fresh: JList<Placement> = try EngineCases.placements(c.get("placements"), items)
            let weight: PyDict = try Analysis.weightReport(truck, fresh, opts)
            let weightSha1: String = try EngineCases.digest(EngineCases.clean(weight))
            out.put("weight_sha1", weightSha1)
            let unloading: PyDict = try Analysis.unloadingReport(fresh, opts)
            out.put("unloading", unloading)
            let free: PyDict = try Optimizer.freeSpace(truck, fresh)
            out.put("free_space", free)
            let res = PackResult(truck, fresh, "", opts.mode)
            res.totalUnits = fresh.size() + 3
            res.totalVolume = res.usedVolume() * 1.25
            let timing: PyDict = try Analysis.loadingTime(res, opts)
            let measured: PyDict = try Analysis.measure(res, opts)
            if expected.containsKey("loading_time") {
                out.put("loading_time", timing)
                out.put("measure", measured)
            }
            let timingSha1: String = try EngineCases.digest(EngineCases.clean(timing))
            out.put("loading_time_sha1", timingSha1)
            let measuredSha1: String = try EngineCases.digest(EngineCases.clean(measured))
            out.put("measure_sha1", measuredSha1)
            let stability: PyDict = try Analysis.stabilityReport(truck, fresh, opts)
            out.put("stability", stability)
            let flags = PyList()
            for p in fresh {
                flags.add(RestCases.texts(p.flags))
            }
            let flagsSha1: String = try EngineCases.digest(flags)
            out.put("flags", flagsSha1)
            let again: JList<Placement> = try EngineCases.placements(c.get("placements"), items)
            let left: JList<Unplaced> = try RestCases.unplaced(c.get("unplaced"), items)
            let strategy: String = try Py.s(c.get("strategy"))
            let assessed: PackResult = try Optimizer.assess(truck, again, opts, left, strategy)
            let assessDoc: PyDict = try RestCases.resultDoc(assessed, expected.get("assess"))
            out.put("assess", assessDoc)
        } catch let e as IndexOutOfBoundsException {
            return try RestCases.errorDoc(e)
        }
        return try EngineCases.clean(out)
    }

    func testReportsOnManyArrangements() throws {
        let freight: PyList = try Py.list(AnalysisReferenceTest.DATA.get("freight"))
        let cases: PyList = try Py.list(AnalysisReferenceTest.DATA.get("cases"))
        let n = try RestCases.replay("analysis.json", cases) { (c: PyDict) throws -> Any? in
            return try AnalysisReferenceTest.reportsOf(c, freight)
        }
        XCTAssertTrue(n >= 600, "cases: " + String(n))
    }

    func testWeightClasses() throws {
        let rows: PyList = try Py.list(AnalysisReferenceTest.DATA.get("weight_class"))
        XCTAssertTrue(rows.size() >= 70)
        for row in rows {
            let r = try Py.list(row)
            let total: Double = try RestCases.need(EngineCases.num(r.get(0)))
            let limit: Double? = try EngineCases.num(r.get(1))
            let got: String = try Analysis.weightClass(total, limit)
            assertEquals(r.get(2), got, "weight " + jStr(r.get(0)) + " of " + jStr(r.get(1)))
        }
    }

    func testBalanceScores() throws {
        let rows: PyList = try Py.list(AnalysisReferenceTest.DATA.get("balance_score"))
        XCTAssertTrue(rows.size() >= 60)
        for row in rows {
            let r = try Py.list(row)
            let weight: PyDict? = try Py.mapN(r.get(0))
            let got: Double = try Analysis.balanceScore(weight)
            Golden.assertSame(r.get(1), got, 0.0)
        }
    }

    func testConstants() throws {
        let weights = PyDict()
        for e in Analysis.SCORE_WEIGHTS.entrySet() {
            weights.put(e.key, e.value)
        }
        Golden.assertSame(AnalysisReferenceTest.DATA.get("score_weights"), weights, 0.0)
        Golden.assertSame(AnalysisReferenceTest.DATA.get("constants"), Py.listOf(Analysis.LATERAL_WARN, Analysis.LATERAL_DANGER,
                Analysis.LONGITUDINAL_WARN, Analysis.LONGITUDINAL_DANGER, Analysis.HIGH_COG_SHARE, Analysis.LIGHT_SHARE,
                Analysis.MEDIUM_SHARE, Analysis.LIGHT_KG, Analysis.MEDIUM_KG), 0.0)
    }
}
