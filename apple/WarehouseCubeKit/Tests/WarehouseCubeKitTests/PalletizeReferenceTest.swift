import Foundation
import XCTest
@testable import WarehouseCubeKit

/**
 * Pallet arrangements, estimates, proposals and consolidations against the reference results in
 * `golden/core/palletize_*.json` (written by `parity/make_core_palletize_golden.py`).
 * Whole documents are compared, exactly: order of keys, whole numbers versus floats, every text,
 * every coordinate. Clock, plan ids and run times are fixed on both sides.
 *
 * The arrangement searches have time limits. Here, as in the reference script, the pallet
 * builder gets a thousand times the limit, so every search ends by itself and not by the clock;
 * the script refuses to write reference results when a search of the original was cut short.
 */
final class PalletizeReferenceTest: XCTestCase {
    override func tearDown() {
        PalletizeCases.unfix()
        super.tearDown()
    }

    private static func replay(_ file: String) throws {
        let cases: JList<PyDict> = try Py.maps(Golden.load("core/palletize_" + file + ".json"))
        let failures = JList<String>()
        for c in cases {
            var problem: String? = nil
            do {
                problem = try PalletizeCases.run(c)
            } catch let e as JException where !(e is AssertionError) {
                // PORT: Java's `catch (RuntimeException e)`, which an AssertionError passes
                problem = jStr(c.get("name")) + ": broke down outside a step: " + e.description
            }
            if let p = problem {
                failures.add(p)
            }
        }
        if !failures.isEmpty() {
            let b = StringBuilder(String(failures.size()) + " of " + String(cases.size()) + " cases differ:")
            for f in failures.subList(0, Swift.min(12, failures.size())) {
                let shown: String = f.jLength() > 3000 ? f.jSubstring(0, 3000) + "..." : f
                b.append("\n* ").append(shown)
            }
            XCTFail(b.toString())
        }
    }

    func testConstants() throws {
        let actions = PyList()
        for k in Palletize.ACTIONS.keySet() {
            actions.add(k)
        }
        let actual: PyDict = Py.dict("TOP_TOL", Palletize.TOP_TOL, "SECONDS_PER_BOX", Palletize.SECONDS_PER_BOX,
                "MAX_BEARER_GAP_CM", Palletize.MAX_BEARER_GAP_CM, "MIN_BEARER_COVERAGE", Palletize.MIN_BEARER_COVERAGE,
                "ACTIONS", actions)
        Golden.assertSame(try Golden.load("core/palletize_constants.json"), actual, 0.0)
    }

    func testNewPlanIdsAreTenHexDigits() throws {
        let id: String = Palletize.randomHex()
        assertEquals(true, id.jMatches("[0-9a-f]{10}"), id)
    }

    func testGeometry() throws {
        try PalletizeReferenceTest.replay("geometry")
    }

    func testArrangements() throws {
        try PalletizeReferenceTest.replay("arrange")
    }

    func testEstimates() throws {
        try PalletizeReferenceTest.replay("refresh")
    }

    func testSinglePalletProposals() throws {
        try PalletizeReferenceTest.replay("optimize")
    }

    func testConsolidations() throws {
        try PalletizeReferenceTest.replay("consolidate")
    }

    func testDecisionsOnStoredPlans() throws {
        try PalletizeReferenceTest.replay("flows")
    }
}
