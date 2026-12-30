import Foundation
import XCTest
@testable import Measure

/** One look at a drawn box: what the detector finds, against what was drawn. */
final class BoxDetectorTest: XCTestCase {
    private let detector: BoxDetector = BoxDetector()

    private static func sides(_ e: BoxEstimate) -> [Double] {
        return [jMax(e.a, e.b), jMin(e.a, e.b), e.height()]
    }

    private func look(_ scene: Scene, _ eye: [Double], _ target: [Double], _ w: Int, _ h: Int) throws -> BoxDetector.Result {
        let c: PointCloud = scene.cloud(eye, target, w, h, 65)
        let dir: [Double] = [target[0] - eye[0], target[1] - eye[1], target[2] - eye[2]]
        let found: [Double]? = BoxDetector.seedOnRay(c, eye, dir, 0.03)
        let seed: [Double] = try XCTUnwrap(found, "a point where the camera aims")
        return detector.detect(c, seed, nil)
    }

    private static func assertSides(_ e: BoxEstimate?, _ l: Double, _ w: Double, _ h: Double, _ tol: Double) throws {
        let box: BoxEstimate = try XCTUnwrap(e, "a box is found")
        let s: [Double] = sides(box)
        XCTAssertEqual(l, s[0], accuracy: tol, "length")
        XCTAssertEqual(w, s[1], accuracy: tol, "width")
        XCTAssertEqual(h, s[2], accuracy: tol, "height")
    }

    func testABoxOnTheFloorSeenFromACorner() throws {
        let scene: Scene = Scene().box(0, 0, 20, 0.60, 0.40, 0, 0.30)
        let r: BoxDetector.Result = try look(scene, Scene.eye(0, 0, 50, 1.0, 1.1), [0, 0.30, 0], 320, 240)
        XCTAssertNil(r.failure)
        try BoxDetectorTest.assertSides(r.estimate, 0.60, 0.40, 0.30, 0.008)
        let e: BoxEstimate = try XCTUnwrap(r.estimate)
        XCTAssertEqual(2, e.sidesSeen)
        XCTAssertTrue(e.supportSeen)
        XCTAssertEqual(0, e.cx, accuracy: 0.006)
        XCTAssertEqual(0, e.cz, accuracy: 0.006)
    }

    func testTheSizeOfTheDepthImageOfMostPhones() throws {
        // 160 × 120: samples about 9 mm apart on the box at this distance
        let scene: Scene = Scene().box(0.1, -0.2, 35, 0.50, 0.35, 0, 0.40)
        let r: BoxDetector.Result = try look(scene, Scene.eye(0.1, -0.2, 200, 0.9, 1.2), [0.1, 0.40, -0.2], 160, 120)
        XCTAssertNil(r.failure)
        try BoxDetectorTest.assertSides(r.estimate, 0.50, 0.35, 0.40, 0.012)
    }

    func testEveryTurnOfTheBoxAndEverySideOfIt() throws {
        var worst: Double = 0
        for turn in stride(from: 0, to: 90, by: 15) {
            for az in stride(from: 10, to: 360, by: 50) {
                let scene: Scene = Scene().box(0, 0, Double(turn), 0.61, 0.46, 0, 0.41)
                let r: BoxDetector.Result = try look(scene, Scene.eye(0, 0, Double(az), 1.1, 1.25), [0, 0.41, 0], 240, 180)
                XCTAssertNil(r.failure, "turn \(turn), from \(az)")
                let e: BoxEstimate = try XCTUnwrap(r.estimate, "turn \(turn), from \(az)")
                let s: [Double] = BoxDetectorTest.sides(e)
                let errL: Double = abs(s[0] - 0.61)
                let errW: Double = abs(s[1] - 0.46)
                let errH: Double = abs(s[2] - 0.41)
                let err: Double = jMax(errL, jMax(errW, errH))
                worst = jMax(worst, err)
            }
        }
        XCTAssertTrue(worst < 0.012, "worst error \(worst)")
    }

    func testDepthWithNoiseAndHoles() throws {
        let scene: Scene = Scene().box(0, 0, 10, 0.60, 0.40, 0, 0.30)
        scene.noiseBase = 0.002
        scene.noiseQuad = 0.002
        scene.dropout = 0.05
        scene.mixed = 0.5
        let r: BoxDetector.Result = try look(scene, Scene.eye(0, 0, 40, 1.0, 1.2), [0, 0.30, 0], 240, 180)
        XCTAssertNil(r.failure)
        try BoxDetectorTest.assertSides(r.estimate, 0.60, 0.40, 0.30, 0.02)
    }

    func testABoxOnAPalletIsMeasuredWithoutThePallet() throws {
        // a pallet 1.2 × 1.0 × 0.144 with a box on its deck
        let scene: Scene = Scene().box(0, 0, 0, 1.2, 1.0, 0, 0.144).box(0.1, 0.05, 0, 0.60, 0.40, 0.144, 0.35)
        let r: BoxDetector.Result = try look(scene, Scene.eye(0.1, 0.05, 60, 1.2, 1.4), [0.1, 0.494, 0.05], 320, 240)
        XCTAssertNil(r.failure)
        try BoxDetectorTest.assertSides(r.estimate, 0.60, 0.40, 0.35, 0.01)
        let e: BoxEstimate = try XCTUnwrap(r.estimate)
        XCTAssertEqual(0.144, e.supportY, accuracy: 0.008)
    }

    func testABoxOnATable() throws {
        let scene: Scene = Scene().box(0, 0, 0, 1.6, 0.8, 0.70, 0.03).box(0, 0, 25, 0.40, 0.30, 0.73, 0.25)
        let r: BoxDetector.Result = try look(scene, Scene.eye(0, 0, 100, 0.8, 1.6), [0, 0.98, 0], 320, 240)
        XCTAssertNil(r.failure)
        try BoxDetectorTest.assertSides(r.estimate, 0.40, 0.30, 0.25, 0.01)
        let e: BoxEstimate = try XCTUnwrap(r.estimate)
        XCTAssertEqual(0.73, e.supportY, accuracy: 0.008)
    }

    func testNeighbouringBoxesAreLeftOut() throws {
        // a lower box 4 cm beside it, a higher one behind it, a box of the same height 6 cm away
        let scene: Scene = Scene().box(0, 0, 0, 0.50, 0.40, 0, 0.30)
        scene.box(0.52, 0, 0, 0.46, 0.40, 0, 0.22)
        scene.box(0, -0.55, 0, 0.60, 0.50, 0, 0.60)
        scene.box(-0.56, 0, 0, 0.50, 0.40, 0, 0.30)
        let r: BoxDetector.Result = try look(scene, Scene.eye(0, 0, 70, 1.0, 1.3), [0, 0.30, 0], 320, 240)
        XCTAssertNil(r.failure)
        try BoxDetectorTest.assertSides(r.estimate, 0.50, 0.40, 0.30, 0.012)
    }

    func testABoxThatRunsOutOfTheImageIsRefused() throws {
        let scene: Scene = Scene().box(0, 0, 0, 1.2, 0.8, 0, 0.5)
        let r: BoxDetector.Result = try look(scene, Scene.eye(0, 0, 45, 0.5, 1.0), [0, 0.5, 0], 160, 120)
        let failure: BoxDetector.Failure? = r.failure
        XCTAssertEqual(BoxDetector.Failure.cutOff, failure)
    }

    func testTheFloorAloneIsNoBox() throws {
        let scene: Scene = Scene()
        let r: BoxDetector.Result = try look(scene, [0, 1.2, 1.0], [0, 0, 0], 160, 120)
        XCTAssertNotNil(r.failure)
        XCTAssertNil(r.estimate)
    }

    func testATopThatIsNotARectangleIsRefused() throws {
        // an L of two boxes of one height pushed together
        let scene: Scene = Scene().box(0, 0, 0, 0.60, 0.30, 0, 0.30).box(-0.15, 0.30, 0, 0.30, 0.30, 0, 0.30)
        let r: BoxDetector.Result = try look(scene, Scene.eye(0, 0.1, 80, 1.0, 1.4), [0, 0.30, 0], 320, 240)
        let failure: BoxDetector.Failure? = r.failure
        XCTAssertEqual(BoxDetector.Failure.notRectangular, failure)
    }

    func testASmallAndALargeBox() throws {
        let small: Scene = Scene().box(0, 0, 30, 0.15, 0.10, 0, 0.08)
        var r: BoxDetector.Result = try look(small, Scene.eye(0, 0, 30, 0.35, 0.50), [0, 0.08, 0], 320, 240)
        XCTAssertNil(r.failure)
        try BoxDetectorTest.assertSides(r.estimate, 0.15, 0.10, 0.08, 0.006)
        let large: Scene = Scene().box(0, 0, 5, 1.20, 1.00, 0, 1.00)
        r = try look(large, Scene.eye(0, 0, 40, 2.0, 2.0), [0, 1.0, 0], 320, 240)
        XCTAssertNil(r.failure)
        try BoxDetectorTest.assertSides(r.estimate, 1.20, 1.00, 1.00, 0.02)
    }

    func testAimedAtTheSideOfTheBoxItIsStillThatBox() throws {
        let scene: Scene = Scene().box(0, 0, 0, 0.60, 0.40, 0, 0.50)
        // the ray meets the upright face 20 cm above the floor
        let eye: [Double] = [0, 0.9, 1.3]
        let c: PointCloud = scene.cloud(eye, [0, 0.35, 0], 320, 240, 65)
        let dir: [Double] = [0, 0.2 - 0.9, 0.2 - 1.3]
        let found: [Double]? = BoxDetector.seedOnRay(c, eye, dir, 0.03)
        let seed: [Double] = try XCTUnwrap(found)
        let r: BoxDetector.Result = detector.detect(c, seed, nil)
        XCTAssertNil(r.failure)
        try BoxDetectorTest.assertSides(r.estimate, 0.60, 0.40, 0.50, 0.01)
    }
}
