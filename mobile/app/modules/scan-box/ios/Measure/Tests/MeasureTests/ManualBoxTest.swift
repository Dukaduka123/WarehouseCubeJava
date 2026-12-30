import Foundation
import XCTest
@testable import Measure

final class ManualBoxTest: XCTestCase {
    /** The corners of a drawn box, and rays to them from a camera. */
    private static func corner(_ cx: Double, _ cz: Double, _ thetaDeg: Double, _ a: Double, _ b: Double, _ y: Double, _ su: Int, _ sv: Int) -> [Double] {
        let t: Double = jToRadians(thetaDeg)
        let u: Double = Double(su) * a / 2
        let v: Double = Double(sv) * b / 2
        let x: Double = cx + u * cos(t) - v * sin(t)
        let z: Double = cz + u * sin(t) + v * cos(t)
        return [x, y, z]
    }

    private static func ray(_ from: [Double], _ to: [Double]) -> [Double] {
        return [to[0] - from[0], to[1] - from[1], to[2] - from[2]]
    }

    func testThreeBaseCornersAndOneTopCorner() throws {
        for turnDeg in stride(from: -80, through: 80, by: 20) {
            let turn: Double = Double(turnDeg)
            for order in 0..<2 {
                let p0: [Double] = ManualBoxTest.corner(0.3, -0.2, turn, 0.622, 0.462, 0.1, 1, -1)
                let p1: [Double] = ManualBoxTest.corner(0.3, -0.2, turn, 0.622, 0.462, 0.1, 1, 1)
                let p2: [Double] = ManualBoxTest.corner(0.3, -0.2, turn, 0.622, 0.462, 0.1, -1, 1)
                let base: ManualBox.Result = order == 0 ? ManualBox.base(p0, p1, p2) : ManualBox.base(p2, p1, p0)
                XCTAssertNil(base.refusal)
                let eye: [Double] = [1.5, 0.9, 1.2]
                let top: [Double] = ManualBoxTest.corner(0.3, -0.2, turn, 0.622, 0.462, 0.1 + 0.406, 1, 1)
                let baseEstimate: BoxEstimate = try XCTUnwrap(base.estimate)
                let r: ManualBox.Result = ManualBox.height(baseEstimate, eye, ManualBoxTest.ray(eye, top))
                XCTAssertNil(r.refusal)
                let estimate: BoxEstimate = try XCTUnwrap(r.estimate)
                let m: Measurement = ManualBox.measurement(estimate)
                XCTAssertEqual(0.622, m.length, accuracy: 1e-9)
                XCTAssertEqual(0.462, m.width, accuracy: 1e-9)
                XCTAssertEqual(0.406, m.height, accuracy: 1e-9)
                XCTAssertEqual(Measurement.Quality.manual, m.quality)
                XCTAssertEqual(0.3, estimate.cx, accuracy: 1e-9)
                XCTAssertEqual(-0.2, estimate.cz, accuracy: 1e-9)
                // the drawn corners are the tapped ones
                let c: [Double] = estimate.corners()
                var nearest: Double = Double.greatestFiniteMagnitude
                for i in 0..<4 {
                    let apart: Double = hypot(c[3 * i] - p0[0], c[3 * i + 2] - p0[2])
                    nearest = jMin(nearest, apart)
                }
                XCTAssertEqual(0, nearest, accuracy: 1e-9)
            }
        }
    }

    func testTapsThatAreALittleOffStillGiveABox() throws {
        let p0: [Double] = [0.502, 0.004, 0.003]
        let p1: [Double] = [0, -0.003, 0]
        let p2: [Double] = [0.004, 0.002, 0.398]
        let base: ManualBox.Result = ManualBox.base(p0, p1, p2)
        let estimate: BoxEstimate = try XCTUnwrap(base.estimate)
        XCTAssertEqual(0.5, jMax(estimate.a, estimate.b), accuracy: 0.006)
        XCTAssertEqual(0.4, jMin(estimate.a, estimate.b), accuracy: 0.006)
    }

    func testRefusals() throws {
        let o: [Double] = [0, 0, 0]
        let tooClose: ManualBox.Refusal? = ManualBox.base([0.005, 0, 0], o, [0, 0, 0.4]).refusal
        XCTAssertEqual(ManualBox.Refusal.cornersTooClose, tooClose)
        let notLevel: ManualBox.Refusal? = ManualBox.base([0.5, 0.2, 0], o, [0, 0, 0.4]).refusal
        XCTAssertEqual(ManualBox.Refusal.notLevel, notLevel)
        let notSquare: ManualBox.Refusal? = ManualBox.base([0.5, 0, 0], o, [0.2, 0, 0.4]).refusal
        XCTAssertEqual(ManualBox.Refusal.notSquare, notSquare)
        let found: BoxEstimate? = ManualBox.base([0.5, 0, 0], o, [0, 0, 0.4]).estimate
        let base: BoxEstimate = try XCTUnwrap(found)
        let eye: [Double] = [1.5, 1.0, 1.5]
        let notAbove: ManualBox.Refusal? = ManualBox.height(base, eye, ManualBoxTest.ray(eye, [0.25, 0.3, 0])).refusal
        XCTAssertEqual(ManualBox.Refusal.topNotAbove, notAbove)
        let noHeight: ManualBox.Refusal? = ManualBox.height(base, eye, ManualBoxTest.ray(eye, [0.5, 0.0, 0.4])).refusal
        XCTAssertEqual(ManualBox.Refusal.noHeight, noHeight)
        let above: [Double] = [0.5, 2.0, 0.45]
        let tooSteep: ManualBox.Refusal? = ManualBox.height(base, above, ManualBoxTest.ray(above, [0.5, 0.3, 0.4])).refusal
        XCTAssertEqual(ManualBox.Refusal.tooSteep, tooSteep)
    }
}
