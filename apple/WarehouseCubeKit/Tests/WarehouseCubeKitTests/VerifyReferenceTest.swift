import Foundation
import XCTest
@testable import WarehouseCubeKit

/**
 * The independent checker, the sequencer and the instruction texts on plans with faults: plans
 * loaded in another order, mirrored, with units moved, turned, lifted or missing, and boxes
 * dropped at random (parity/make_engine_core_golden.py).
 */
final class VerifyReferenceTest: XCTestCase {

    func testPlansWithFaults() throws {
        let cases = try Py.list(Golden.load("engine/verify_faults.json"))
        let failures = JList<String>()
        var failed = 0
        for o in cases {
            let c = try Py.map(o)
            let expected = try Py.map(c.get("expected"))
            do {
                let truck = try EngineCases.truck(Py.map(c.get("truck")))
                let items = try EngineCases.items(c.get("items"))
                let opts = try EngineCases.options(Py.map(c.get("options")))
                let placements = try EngineCases.placements(c.get("placements"), items)
                let got: Any? = try EngineCases.clean(EngineCases.checkOutputs(truck, placements, opts,
                        Py.b(c.get("with_items")) ? items : nil, expected))
                // PORT: Golden.assertSame, thrown (see PackerReferenceTest.assertSameOrThrow)
                try PackerReferenceTest.assertSameOrThrow(expected, got, 0.0)
            } catch let e as JException {
                failed += 1
                if failures.size() < 4 {
                    failures.add(jStr(c.get("name")) + ": " + e.description)
                }
            }
        }
        if failed > 0 {
            XCTFail(String(failed) + " of " + String(cases.size()) + " cases differ:\n" + jJoin("\n", failures))
        }
        XCTAssertTrue(cases.size() > 400)
    }

    func testAnEmptyPlan() throws {
        let truck = Truck(600, 240, 240)
        let ev = try Verify.evaluate(truck, JList<Placement>(), PackOptions())
        assertEquals(Py.dict("ok", true, "geometric_ok", true, "access_checked", true, "access_enforced", true,
                "access_ok", true, "blocked_steps", 0, "reach_exceeded", 0, "max_reach", 0.0,
                "violations", PyList(), "counts", Py.dict()), ev)
        assertEquals(JList<Placement>(), try Verify.sequence(JList<Placement>()))
        assertEquals(JList<Int>(), try Verify.unloadBlocked(JList<Placement>()))
        XCTAssertEqual(100.0, Verify.slabFor(JList<Placement>()))
    }
}
