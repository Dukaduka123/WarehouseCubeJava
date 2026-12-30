import Foundation
import XCTest
@testable import Measure

/** Units, volumes, and the small mathematics under the measuring. */
final class UnitsTest: XCTestCase {
    /** JUnit's assertArrayEquals with a delta. */
    private static func assertArray(_ expected: [Double], _ actual: [Double], _ delta: Double) {
        XCTAssertEqual(expected.count, actual.count, "array lengths")
        if expected.count != actual.count {
            return
        }
        for i in 0..<expected.count {
            XCTAssertEqual(expected[i], actual[i], accuracy: delta, "at \(i)")
        }
    }

    func testLengthsInTheFourUnits() {
        XCTAssertEqual(24.5, LengthUnit.`in`.fromMeters(0.6223), accuracy: 1e-9)
        XCTAssertEqual(1.0, LengthUnit.ft.fromMeters(0.3048), accuracy: 1e-12)
        XCTAssertEqual(62.23, LengthUnit.cm.fromMeters(0.6223), accuracy: 1e-9)
        XCTAssertEqual(0.6223, LengthUnit.m.fromMeters(0.6223), accuracy: 1e-12)
        for u in LengthUnit.allCases {
            XCTAssertEqual(0.4321, u.toMeters(u.fromMeters(0.4321)), accuracy: 1e-12)
            XCTAssertEqual(u, LengthUnit.of(u.sign))
        }
        XCTAssertEqual("24.5 in", LengthUnit.`in`.format(0.6223))
        XCTAssertEqual("2.04 ft", LengthUnit.ft.format(0.6223))
        XCTAssertEqual("62.2 cm", LengthUnit.cm.format(0.6223))
        XCTAssertEqual("0.622 m", LengthUnit.m.format(0.6223))
        XCTAssertEqual(LengthUnit.`in`, LengthUnit.of("furlong"))
    }

    func testTheVolumeOfTheExampleBox() {
        // 24.5 × 18.2 × 16.0 in = 7,134.4 in³ = 4.13 ft³
        let m = Measurement(24.5 * 0.0254, 18.2 * 0.0254, 16.0 * 0.0254, Measurement.Quality.high, nil, 20)
        XCTAssertEqual(7134.4, LengthUnit.cubicInches(m.cubicMeters()), accuracy: 1e-6)
        XCTAssertEqual(7134.4 / 1728, m.cubicFeet(), accuracy: 1e-9)
        XCTAssertEqual(0.116912, m.cubicMeters(), accuracy: 1e-6)
        XCTAssertEqual("4.13 ft\u{00b3}", LengthUnit.ft.formatVolume(m.cubicMeters()))
        XCTAssertEqual("7134 in\u{00b3}", LengthUnit.`in`.formatVolume(m.cubicMeters()))
        XCTAssertEqual("0.1169 m\u{00b3}", LengthUnit.m.formatVolume(m.cubicMeters()))
        XCTAssertEqual("116912 cm\u{00b3}", LengthUnit.cm.formatVolume(m.cubicMeters()))
        XCTAssertEqual(35.3146667, LengthUnit.cubicFeet(1), accuracy: 1e-6)
    }

    func testLengthIsTheLongerSideWhicheverWayRoundItWasMeasured() throws {
        let given: [Double] = [0.001, 0.002, 0.003]
        let m = Measurement(0.3, 0.5, 0.2, Measurement.Quality.medium, given, 12)
        XCTAssertEqual(0.5, m.length)
        XCTAssertEqual(0.3, m.width)
        let spread: [Double] = try XCTUnwrap(m.spread)
        let wanted: [Double] = [0.002, 0.001, 0.003]
        XCTAssertEqual(wanted, spread)
        XCTAssertEqual(0.003, m.worstSpread())
        let typed: Measurement = m.adjusted(0.51, 0.3, 0.2)
        XCTAssertEqual(Measurement.Quality.adjusted, typed.quality)
        XCTAssertNil(typed.spread)
        XCTAssertEqual("adjusted", typed.quality.key)
    }

    func testTheSizeIsTheDistanceBetweenTheCorners() {
        let e = BoxEstimate()
        e.cx = 1
        e.cz = -2
        e.theta = jToRadians(33)
        e.a = 0.6
        e.b = 0.4
        e.supportY = 0.1
        e.topY = 0.45
        let c: [Double] = e.corners()
        XCTAssertEqual(0.6, BoxEstimate.cornerDistance(c, 0, 1), accuracy: 1e-12)
        XCTAssertEqual(0.4, BoxEstimate.cornerDistance(c, 1, 2), accuracy: 1e-12)
        XCTAssertEqual(0.35, BoxEstimate.cornerDistance(c, 0, 4), accuracy: 1e-12)
        XCTAssertEqual(12, BoxEstimate.EDGES.count)
    }

    func testHullRectangleAndPlane() {
        let xs: [Double] = [0, 2, 2, 0, 1, 0.5]
        let ys: [Double] = [0, 0, 1, 1, 0.5, 0.2]
        let hull: [Double] = Geometry.convexHull(xs, ys, 6)
        XCTAssertEqual(8, hull.count)
        XCTAssertEqual(2, Geometry.polygonArea(hull), accuracy: 1e-12)
        // a rectangle 3 × 1 turned by 30°
        let c: Double = cos(jToRadians(30))
        let s: Double = sin(jToRadians(30))
        let p: [[Double]] = [[-1.5, -0.5], [1.5, -0.5], [1.5, 0.5], [-1.5, 0.5]]
        var rx: [Double] = [0, 0, 0, 0]
        var ry: [Double] = [0, 0, 0, 0]
        for i in 0..<4 {
            rx[i] = 5 + p[i][0] * c - p[i][1] * s
            ry[i] = 7 + p[i][0] * s + p[i][1] * c
        }
        let rect: [Double] = Geometry.minAreaRect(Geometry.convexHull(rx, ry, 4))
        XCTAssertEqual(5, rect[0], accuracy: 1e-9)
        XCTAssertEqual(7, rect[1], accuracy: 1e-9)
        XCTAssertEqual(jToRadians(30), rect[2], accuracy: 1e-9)
        XCTAssertEqual(3, rect[3], accuracy: 1e-9)
        XCTAssertEqual(1, rect[4], accuracy: 1e-9)
        // the plane y = 0.5 + 0.1 x
        let px: [Double] = [0, 1, 0, 1, 0.5]
        let pz: [Double] = [0, 0, 1, 1, 0.5]
        let py: [Double] = [0.5, 0.6, 0.5, 0.6, 0.55]
        let plane: [Double] = Geometry.fitPlane(px, py, pz, 5)
        let wantedTilt: Double = jToDegrees(atan(0.1))
        let tilt: Double = jToDegrees(acos(plane[1]))
        XCTAssertEqual(wantedTilt, tilt, accuracy: 1e-6)
        XCTAssertEqual(0, plane[4], accuracy: 1e-9)
    }

    func testRaysAndRobustStatistics() {
        XCTAssertEqual(2, Geometry.rayToLevel([0, 1, 0], [0, -0.5, 1], 0), accuracy: 1e-12)
        let away: Double = Geometry.rayToLevel([0, 1, 0], [0, 0.5, 1], 0)
        XCTAssertTrue(away.isNaN, "expected NaN but was \(away)")
        let hit: [Double] = Geometry.rayToVertical([0, 1, 0], [1, -0.25, 0], 2, 0)
        XCTAssertEqual(0.5, hit[0], accuracy: 1e-12)
        XCTAssertEqual(0, hit[1], accuracy: 1e-12)
        let v: [Double] = [1, 2, 3, 4, 100]
        XCTAssertEqual(3, Stats.median(v, 5))
        XCTAssertEqual(1, Stats.mad(v, 5, 3))
        XCTAssertEqual(1.4826, Stats.robustSigma(v, 5), accuracy: 1e-12)
        let angles: [Double] = [jToRadians(350), jToRadians(10), jToRadians(30)]
        XCTAssertEqual(jToRadians(40), Stats.angularSpan(angles, 3), accuracy: 1e-9)
    }

    func testTheCameraModelGoesThereAndBack() {
        let intr = Intrinsics(500, 510, 320, 240, 640, 480)
        var p: [Double] = [0, 0, 0]
        var px: [Double] = [0, 0]
        intr.unproject(100, 50, 2.5, &p)
        XCTAssertEqual(-2.5, p[2])
        let inFront: Bool = intr.project(p[0], p[1], p[2], &px)
        _ = inFront
        UnitsTest.assertArray([100, 50], px, 1e-9)
        let small: Intrinsics = intr.scaledTo(160, 120)
        XCTAssertEqual(125, small.fx, accuracy: 1e-12)
        XCTAssertEqual(80, small.cx, accuracy: 1e-12)
        let pose: Pose = Scene.lookAt([1, 2, 3], [0, 0, 0])
        var w: [Double] = [0, 0, 0]
        var back: [Double] = [0, 0, 0]
        pose.toWorld(p, &w)
        pose.toCamera(w, &back)
        UnitsTest.assertArray(p, back, 1e-9)
        // from the session's matrix, stored column by column
        let m: [Float] = [0, 0, -1, 0, 0, 1, 0, 0, 1, 0, 0, 0, 4, 5, 6, 1]
        let q: Pose = Pose().setColumnMajor(m)
        q.toWorld([1, 0, 0], &w)
        UnitsTest.assertArray([4, 5, 5], w, 1e-12)
    }
}
