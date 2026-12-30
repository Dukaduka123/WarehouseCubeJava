import Foundation
import XCTest
@testable import WarehouseCubeKit

/**
 * Loading plans, stacking checks, loading confirmations and rechecks of stored plans against the
 * reference results in `golden/core/loadplan_*.json` (written by
 * `parity/make_core_loadplan_golden.py`). Documents are compared exactly: order of keys, whole
 * numbers versus floats, every text, every coordinate; the bulky parts of large documents by their
 * SHA-1 fingerprints. Clock, plan ids and run times are fixed on both sides.
 *
 * The searches have time limits. Here, as in the reference script, the search for floor
 * positions and the pallet builder get a thousand times the limit, so every search ends by itself
 * and not by the clock; the script refuses to write reference results when a search of the
 * original was cut short, and these tests fail when one is cut short here.
 */
final class LoadPlanReferenceTest: XCTestCase {
    override func tearDown() {
        LoadPlanCases.unfix()
        super.tearDown()
    }

    private static func replay(_ file: String) throws {
        let cases: JList<PyDict> = try Py.maps(Golden.load("core/loadplan_" + file + ".json"))
        let failures = JList<String>()
        LoadPlanCases.cut = 0
        for c in cases {
            var problem: String? = nil
            do {
                problem = try LoadPlanCases.run(c)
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
            return
        }
        XCTAssertEqual(0, LoadPlanCases.cut, "searches for floor positions cut short by the clock")
    }

    func testConstants() throws {
        let real = PyList(LoadPlan.REAL.anyItems())
        let kindLabels = JMap<String, String>(LoadPlan.KIND_LABELS)
        let actions = PyList()
        for k in LoadPlan.ACTIONS.keySet() {
            actions.add(k)
        }
        let actual: PyDict = Py.dict("FIT_TOL", LoadPlan.FIT_TOL, "REAL", real, "KIND_LABELS", kindLabels, "ACTIONS", actions)
        let expected: Any? = try Golden.load("core/loadplan_constants.json")
        Golden.assertSame(expected, actual, 0.0)
    }

    func testNewPlanIdsAreTenHexDigits() throws {
        let id: String = LoadPlan.randomHex()
        assertEquals(true, id.jMatches("[0-9a-f]{10}"), id)
    }

    func testHelpers() throws {
        try LoadPlanReferenceTest.replay("helpers")
    }

    func testPlans() throws {
        try LoadPlanReferenceTest.replay("plans")
    }

    func testApprovalsConfirmationsAndReviews() throws {
        try LoadPlanReferenceTest.replay("flows")
    }

    func testStoredPlansCheckedAgain() throws {
        try LoadPlanReferenceTest.replay("recheck")
    }

    func testTrailerFitAndStackingForConsolidation() throws {
        try LoadPlanReferenceTest.replay("fit")
    }
}
