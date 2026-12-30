import Foundation
import XCTest
@testable import WarehouseCubeKit

/**
 * The application's own checker of coordinates against reference results
 * (parity/make_core_planner_golden.py, part "checks"): the overlap sweep on generated boxes, and
 * the findings on good and bad arrangements, message for message.
 */
final class ChecksReferenceTest: XCTestCase {

    // PORT: a constant in Java, read when the class is loaded. Reading a file can fail, which a
    // `static let` cannot say, so it is a function here.
    private static func DATA() throws -> PyDict {
        return try Golden.loadMap("core/planner_checks.json")
    }

    // PORT: helper. Java's `java.util.Random`, as far as this test uses it: the same numbers for
    // the same seed.
    private final class JavaRandom {
        private var seed: UInt64

        init(_ seed: Int) {
            self.seed = (UInt64(bitPattern: Int64(seed)) ^ 0x5DEECE66D) & ((UInt64(1) << 48) - 1)
        }

        private func next(_ bits: Int) -> Int {
            seed = (seed &* 0x5DEECE66D &+ 0xB) & ((UInt64(1) << 48) - 1)
            return Int(Int32(truncatingIfNeeded: seed >> UInt64(48 - bits)))
        }

        func nextDouble() -> Double {
            let high: Int = next(26)
            let low: Int = next(27)
            return Double((high << 27) + low) * (1.0 / 9007199254740992.0)
        }
    }

    private static func boxes(_ doc: Any?) throws -> JList<JList<Double>> {
        let out = JList<JList<Double>>()
        for b in try Py.list(doc) {
            let v: PyList = try Py.list(b)
            let box = JList<Double>(repeating: 0.0, count: 6)
            for k in 0..<6 {
                box[k] = try Py.f(v.get(k))
            }
            out.add(box)
        }
        return out
    }

    func testOverlapSweep() throws {
        let data: PyDict = try ChecksReferenceTest.DATA()
        var n = 0
        for c in try Py.maps(data.get("overlaps")) {
            let pairs = PyList()
            let bs: JList<JList<Double>> = try ChecksReferenceTest.boxes(c.get("boxes"))
            for p in Checks.overlaps(bs) {
                pairs.add(Py.listOf(p.first, p.second))
            }
            Golden.assertSame(c.get("pairs"), pairs, 0.0)
            n += 1
        }
        XCTAssertTrue(n >= 8, "cases: " + String(n))
    }

    func testFindings() throws {
        let data: PyDict = try ChecksReferenceTest.DATA()
        var n = 0
        for c in try Py.maps(data.get("inspect")) {
            let truck: PyDict = try Py.map(c.get("truck"))
            let effective: PyDict = try CoreCases.truckDoc(Planner.effectiveTruck(truck))
            Golden.assertSame(c.get("effective"), effective, 0.0)
            let out: PyDict = try CoreCases.outcome({ () throws -> Any? in
                return try Checks.inspect(truck, Planner.effectiveTruck(truck), Py.list(c.get("lines")),
                        Py.list(c.get("rows")), Py.list(c.get("unplaced")))
            })
            try CoreCases.assertOutcome("arrangement " + String(n), c.get("out"), out)
            n += 1
        }
        XCTAssertTrue(n >= 19, "cases: " + String(n))
    }

    func testOwnCheckerFindsOverlapBoundsAndDuplicates() throws {
        let t: PyDict = try Planner.normalizeTruck(PlannerTest.truck("dry_van_53"))
        let lines: PyList = Py.listOf(try Planner.normalizeLine(PlannerTest.line("A", 100, 100, 100, 3, 10.0)))
        let rows: PyList = Py.listOf(
                Py.dict("line", 0, "unit", 1, "x", 0, "y", 0, "z", 0, "l", 100, "w", 100, "h", 100),
                Py.dict("line", 0, "unit", 1, "x", 50, "y", 0, "z", 0, "l", 100, "w", 100, "h", 100),
                Py.dict("line", 0, "unit", 2, "x", 1550, "y", 0, "z", 0, "l", 100, "w", 100, "h", 100))
        let codes = PyList()
        let found: PyList = try Checks.inspect(t, Planner.effectiveTruck(t), lines, rows, PyList())
        for v in try Py.maps(found) {
            codes.add(v.get("code"))
        }
        let all: Bool = codes.contains("app_overlap") && codes.contains("app_duplicate") && codes.contains("app_bounds")
        XCTAssertTrue(all, jStr(codes as Any?))
    }

    func testOverlapSweepAgreesWithBruteForce() throws {
        let rng = JavaRandom(3)
        let bs = JList<JList<Double>>()
        for _ in 0..<300 {
            let x: Double = rng.nextDouble() * 900.0
            let y: Double = rng.nextDouble() * 200.0
            let z: Double = rng.nextDouble() * 200.0
            let x2: Double = x + 5.0 + rng.nextDouble() * 75.0
            let y2: Double = y + 5.0 + rng.nextDouble() * 75.0
            let z2: Double = z + 5.0 + rng.nextDouble() * 75.0
            bs.add(JList<Double>.of(x, y, z, x2, y2, z2))
        }
        let tol: Double = Checks.TOL
        let brute = JTreeSet<String>()
        for i in 0..<bs.size() {
            for j in (i + 1)..<bs.size() {
                var all = true
                for k in 0..<3 {
                    let apart: Bool = bs.get(i)[k] < bs.get(j)[k + 3] - tol && bs.get(i)[k + 3] > bs.get(j)[k] + tol
                    all = all && apart
                }
                if all {
                    brute.add(String(i) + "," + String(j))
                }
            }
        }
        let swept = JTreeSet<String>()
        for p in Checks.overlaps(bs) {
            swept.add(String(p.first) + "," + String(p.second))
        }
        // two sorted sets with the same members list them in the same order
        XCTAssertTrue(!brute.isEmpty() && brute.items() == swept.items())
    }
}
