import Foundation
import XCTest
@testable import WarehouseCubeKit

/**
 * One constructive pass, the check of its plan, the loading order and the instruction texts,
 * against reference results (parity/make_engine_core_golden.py).
 *
 * Every pass runs without a deadline, in the reference and here, so the search always finishes
 * on its own and the results do not depend on speed. Coordinates are compared exactly.
 */
final class PackerReferenceTest: XCTestCase {

    // PORT: helper. Java's `Golden.assertSame` throws an AssertionError, which the loops over the
    // cases catch to name the case. Swift's reports through XCTFail and goes on, so the loops call
    // this one: the same comparison, the same text, thrown.
    static func assertSameOrThrow(_ expected: Any?, _ actual: Any?, _ relTol: Double) throws {
        let diffs = Golden.differences(expected, actual, relTol)
        if !diffs.isEmpty {
            throw AssertionError(String(diffs.count) + (diffs.count >= 40 ? "+" : "") + " difference(s) from the reference:\n  "
                    + diffs.joined(separator: "\n  "))
        }
    }

    /** Runs every case of a reference file; reports the first cases that differ. */
    static func replay(_ file: String) throws -> Int {
        let cases = try Py.list(Golden.load("engine/" + file))
        let failures = JList<String>()
        var failed = 0
        for o in cases {
            let c = try Py.map(o)
            do {
                try assertSameOrThrow(c.get("expected"), EngineCases.runPackCase(c), 0.0)
            } catch let e as JException {
                failed += 1
                if failures.size() < 4 {
                    failures.add(jStr(c.get("name")) + ": " + e.description)
                }
            }
        }
        if failed > 0 {
            XCTFail(String(failed) + " of " + String(cases.size()) + " cases of " + file + " differ:\n" + jJoin("\n", failures))
        }
        return cases.size()
    }

    func testScenariosOfTheParityTests() throws {
        XCTAssertTrue(try PackerReferenceTest.replay("packer_named.json") > 200)
    }

    func testRuleScenarios() throws {
        XCTAssertTrue(try PackerReferenceTest.replay("packer_rules.json") > 200)
    }

    func testGeneratedScenarios() throws {
        XCTAssertTrue(try PackerReferenceTest.replay("packer_generated.json") >= 260)
    }

    func testLargeLoads() throws {
        XCTAssertTrue(try PackerReferenceTest.replay("packer_large.json") >= 10)
    }

    func testADeadlineInThePastLeavesEverythingBehindAsTime() throws {
        let truck = Truck(600, 240, 240)
        let items = JList<ItemType>.of(ItemType("A", "Box", 60, 40, 40, 5.0, 100),
                ItemType("B", "Crate", 100, 80, 60, 40.0, 3))
        for fill in JList<String>.of("points", "items") {
            let res = try Packer.runVariant(truck, items, PackOptions(), Variant().withFill(fill), nil,
                    Py.perfCounter() - 1.0)
            XCTAssertEqual(0, res.placements.size())
            XCTAssertEqual(2, res.unplacedDetail.size())
            XCTAssertEqual("time", res.unplacedDetail.get(0).reason)
            XCTAssertEqual(100, res.unplacedDetail.get(0).count)
            XCTAssertEqual("time", res.unplacedDetail.get(1).reason)
            XCTAssertEqual(103, res.totalUnits)
        }
    }

    func testADeadlineFarAheadChangesNothing() throws {
        let truck = Truck(600, 240, 240)
        let items = JList<ItemType>.of(ItemType("A", "Box", 60, 40, 40, 5.0, 100),
                ItemType("B", "Crate", 100, 80, 60, 40.0, 3))
        for fill in JList<String>.of("points", "items") {
            let v = Variant().withFill(fill)
            let free = try Packer.runVariant(truck, items, PackOptions(), v)
            let timed = try Packer.runVariant(truck, items, PackOptions(), v, nil, Py.perfCounter() + 3600.0)
            assertEquals(free.signature(), timed.signature())
            XCTAssertEqual(103, free.placements.size())
        }
    }

    func testStrategiesAreListedInOrder() throws {
        assertEquals(JList<String>.of("largest volume first", "largest base first", "tallest first", "longest side first",
                "heaviest first", "densest first", "smallest volume first"), JList<String>(Packer.STRATEGIES.keySet()))
        assertEquals(JList<String>.of("largest volume first", "largest base first", "tallest first", "longest side first"),
                Packer.LEGACY_STRATEGIES)
        XCTAssertEqual(0.75, Packer.MIN_SUPPORT)
    }
}
