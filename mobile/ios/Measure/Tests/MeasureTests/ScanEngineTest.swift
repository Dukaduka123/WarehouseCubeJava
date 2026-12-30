import Foundation
import XCTest
@testable import Measure

/** Whole scans of drawn boxes: many frames from a camera that moves, through the engine and the tracker. */
final class ScanEngineTest: XCTestCase {
    static let W: Int = 160
    static let H: Int = 120
    static let CAMERA: Intrinsics = Scene.camera(160, 120, 65)

    /** A sensor like a phone's: noise that grows with distance, holes, mixed pixels at jumps. */
    static func noisy(_ s: Scene, _ seed: Int64) -> Scene {
        s.noiseBase = 0.002
        s.noiseQuad = 0.003
        s.dropout = 0.03
        s.mixed = 0.5
        s.random = JavaRandom(seed)
        return s
    }

    /** One frame of the scene from a pose, through the engine. */
    static func show(_ engine: ScanEngine, _ scene: Scene, _ pose: Pose, _ seconds: Double) {
        let w: Int = ScanEngineTest.W
        let h: Int = ScanEngineTest.H
        let f: DepthFrame = scene.render(pose, ScanEngineTest.CAMERA, true)
        let c = PointCloud(w * h)
        c.fromDepth(f, w * h, 0.3, 5)
        engine.frame(c, ScanEngineTest.CAMERA, pose, seconds, FrameInfo(), nil)
    }

    /** Walk the camera around (cx, cz) from one azimuth to another, 30 frames a second, looking at `target`. */
    static func walk(_ engine: ScanEngine, _ scene: Scene, _ target: [Double], _ fromAz: Double, _ toAz: Double, _ distance: Double, _ height: Double, _ frames: Int, _ t0: Double) {
        for i in 0..<frames {
            let step: Double = Double(i)
            let az: Double = fromAz + (toAz - fromAz) * step / Double(max(1, frames - 1))
            // a hand is never still: a little sway
            let swayedDistance: Double = distance + 0.02 * sin(step * 0.7)
            let swayedHeight: Double = height + 0.015 * cos(step * 0.5)
            let eye: [Double] = Scene.eye(target[0], target[2], az, swayedDistance, swayedHeight)
            let pose: Pose = Scene.lookAt(eye, target)
            show(engine, scene, pose, t0 + step / 30.0)
        }
    }

    static func assertSize(_ m: Measurement?, _ l: Double, _ w: Double, _ h: Double, _ tol: Double) throws {
        let size: Measurement = try XCTUnwrap(m, "a size")
        XCTAssertEqual(l, size.length, accuracy: tol, "length")
        XCTAssertEqual(w, size.width, accuracy: tol, "width")
        XCTAssertEqual(h, size.height, accuracy: tol, "height")
    }

    func testAScanAroundACornerBecomesStable() throws {
        let scene: Scene = ScanEngineTest.noisy(Scene().box(0, 0, 25, 0.622, 0.462, 0, 0.406), 1)   // 24.5 × 18.2 × 16.0 in
        let engine = ScanEngine()
        XCTAssertEqual(ScanTracker.State.searching, engine.tracker.state())
        ScanEngineTest.walk(engine, scene, [0, 0.406, 0], 30, 75, 1.0, 1.2, 60, 0)
        XCTAssertEqual(ScanTracker.State.stable, engine.tracker.state())
        XCTAssertEqual(Hint.done, engine.tracker.hint())
        XCTAssertEqual(1.0, engine.tracker.progress(), accuracy: 1e-9)
        let found: Measurement? = engine.tracker.measurement()
        // half an inch is 12.7 mm
        try ScanEngineTest.assertSize(found, 0.622, 0.462, 0.406, 0.0127)
        let m: Measurement = try XCTUnwrap(found)
        XCTAssertNotEqual(Measurement.Quality.low, m.quality)
        XCTAssertTrue(m.worstSpread() < 0.03)
        let box: BoxEstimate = try XCTUnwrap(engine.tracker.box())
        XCTAssertEqual(0, box.cx, accuracy: 0.01)
        XCTAssertEqual(0, box.cz, accuracy: 0.01)
    }

    func testHalfAnInchOverManyBoxesAndSensorsInTheDrawnWorld() throws {
        let boxes: [[Double]] = [[0.30, 0.20, 0.15], [0.45, 0.35, 0.30], [0.61, 0.46, 0.41], [0.80, 0.60, 0.50], [0.40, 0.40, 0.60], [1.00, 0.50, 0.25]]
        var worst: Double = 0
        var n: Int = 0
        for b in boxes {
            for seed in 0..<3 {
                let turned: Double = Double(17 * seed + 5)
                let scene: Scene = ScanEngineTest.noisy(Scene().box(0.2, -0.1, turned, b[0], b[1], 0, b[2]), Int64(10 + seed))
                let engine = ScanEngine()
                let d: Double = 0.7 + jMax(b[0], b[1]) * 0.8
                let fromAz: Double = Double(20 + 90 * seed)
                let toAz: Double = Double(80 + 90 * seed)
                ScanEngineTest.walk(engine, scene, [0.2, b[2], -0.1], fromAz, toAz, d, b[2] + 0.8, 75, 0)
                let found: Measurement? = engine.tracker.measurement()
                let words: String = "box \(b[0]) seed \(seed): \(engine.tracker.hint())"
                let m: Measurement = try XCTUnwrap(found, words)
                XCTAssertEqual(ScanTracker.State.stable, engine.tracker.state(), words)
                let l: Double = jMax(b[0], b[1])
                let w: Double = jMin(b[0], b[1])
                let errL: Double = abs(m.length - l)
                let errW: Double = abs(m.width - w)
                let errH: Double = abs(m.height - b[2])
                let err: Double = jMax(errL, jMax(errW, errH))
                worst = jMax(worst, err)
                n += 1
            }
        }
        XCTAssertEqual(18, n)
        XCTAssertTrue(worst <= 0.0127, "worst error in the drawn world: \(worst) m")
    }

    func testAFewLooksAreNotEnough() throws {
        let scene: Scene = ScanEngineTest.noisy(Scene().box(0, 0, 0, 0.5, 0.4, 0, 0.3), 2)
        let engine = ScanEngine()
        ScanEngineTest.walk(engine, scene, [0, 0.3, 0], 40, 42, 1.0, 1.1, 3, 0)
        XCTAssertEqual(ScanTracker.State.scanning, engine.tracker.state())
        XCTAssertNil(engine.tracker.measurement(), "no size is shown from three looks")
        XCTAssertTrue(engine.tracker.progress() < 0.9)
    }

    func testStandingStillAsksToMoveAround() throws {
        let scene: Scene = ScanEngineTest.noisy(Scene().box(0, 0, 0, 0.5, 0.4, 0, 0.3), 3)
        let engine = ScanEngine()
        ScanEngineTest.walk(engine, scene, [0, 0.3, 0], 40, 41, 1.0, 1.1, 40, 0)
        XCTAssertEqual(ScanTracker.State.scanning, engine.tracker.state())
        XCTAssertEqual(Hint.around, engine.tracker.hint())
        // confirmed like this the size is marked as of low quality
        let m: Measurement = try XCTUnwrap(engine.tracker.measurement())
        XCTAssertEqual(Measurement.Quality.low, m.quality)
    }

    func testLooksWithAHiddenCornerAreLeftOut() throws {
        let scene: Scene = ScanEngineTest.noisy(Scene().box(0, 0, 0, 0.6, 0.4, 0, 0.3), 4)
        let engine = ScanEngine()
        ScanEngineTest.walk(engine, scene, [0, 0.3, 0], 30, 60, 1.0, 1.2, 40, 0)
        // a hand over a corner of the top for a few frames: a slab just above it
        let drawn: Scene = Scene().box(0, 0, 0, 0.6, 0.4, 0, 0.3).box(0.26, 0.16, 0, 0.14, 0.12, 0.33, 0.02)
        let covered: Scene = ScanEngineTest.noisy(drawn, 5)
        ScanEngineTest.walk(engine, covered, [0, 0.3, 0], 60, 64, 1.0, 1.2, 6, 40 / 30.0)
        ScanEngineTest.walk(engine, scene, [0, 0.3, 0], 64, 80, 1.0, 1.2, 20, 46 / 30.0)
        XCTAssertEqual(ScanTracker.State.stable, engine.tracker.state())
        try ScanEngineTest.assertSize(engine.tracker.measurement(), 0.6, 0.4, 0.3, 0.0127)
    }

    func testATapChoosesAmongSeveralBoxes() throws {
        let w: Double = Double(ScanEngineTest.W)
        let h: Double = Double(ScanEngineTest.H)
        // two boxes side by side; the camera looks between them
        let drawn: Scene = Scene().box(-0.4, 0, 0, 0.5, 0.4, 0, 0.3).box(0.4, 0, 10, 0.35, 0.25, 0, 0.45)
        let scene: Scene = ScanEngineTest.noisy(drawn, 6)
        let engine = ScanEngine()
        let eye: [Double] = [0, 1.5, 1.4]
        let pose: Pose = Scene.lookAt(eye, [0, 0.3, 0])
        // where the middle of the right box's top is in the image
        var cam: [Double] = [0, 0, 0]
        var px: [Double] = [0, 0]
        pose.toCamera([0.4, 0.45, 0], &cam)
        let inFront: Bool = ScanEngineTest.CAMERA.project(cam[0], cam[1], cam[2], &px)
        XCTAssertTrue(inFront)
        engine.select(px[0] / w, px[1] / h)
        for i in 0..<50 {
            let step: Double = Double(i)
            let ex: Double = 0.3 * sin(step * 0.1)
            let ez: Double = 1.4 + 0.1 * cos(step * 0.1)
            let e: [Double] = [ex, 1.5, ez]
            let p: Pose = Scene.lookAt(e, [0, 0.3, 0])
            ScanEngineTest.show(engine, scene, p, step / 30.0)
        }
        let m: Measurement? = engine.tracker.measurement()
        try ScanEngineTest.assertSize(m, 0.35, 0.25, 0.45, 0.0127)
        let right: BoxEstimate = try XCTUnwrap(engine.tracker.box())
        XCTAssertEqual(0.4, right.cx, accuracy: 0.02)
        // a tap on the other one starts again with that one
        pose.toCamera([-0.4, 0.3, 0], &cam)
        let again: Bool = ScanEngineTest.CAMERA.project(cam[0], cam[1], cam[2], &px)
        _ = again
        engine.select(px[0] / w, px[1] / h)
        for i in 0..<50 {
            let step: Double = Double(i)
            let ex: Double = 0.3 * sin(step * 0.1)
            let ez: Double = 1.4 + 0.1 * cos(step * 0.1)
            let e: [Double] = [ex, 1.5, ez]
            let p: Pose = Scene.lookAt(e, [0, 0.3, 0])
            ScanEngineTest.show(engine, scene, p, 2 + step / 30.0)
        }
        try ScanEngineTest.assertSize(engine.tracker.measurement(), 0.5, 0.4, 0.3, 0.0127)
        let left: BoxEstimate = try XCTUnwrap(engine.tracker.box())
        XCTAssertEqual(-0.4, left.cx, accuracy: 0.02)
    }

    func testLostTrackingIsUnreliableAndGivesNoSize() throws {
        let scene: Scene = ScanEngineTest.noisy(Scene().box(0, 0, 0, 0.5, 0.4, 0, 0.3), 7)
        let engine = ScanEngine()
        ScanEngineTest.walk(engine, scene, [0, 0.3, 0], 30, 70, 1.0, 1.2, 50, 0)
        XCTAssertNotNil(engine.tracker.measurement())
        let lost = FrameInfo()
        lost.tracking = false
        lost.trouble = FrameInfo.Trouble.dark
        engine.frame(nil, ScanEngineTest.CAMERA, Pose(), 3, lost, nil)
        XCTAssertEqual(ScanTracker.State.unreliable, engine.tracker.state())
        XCTAssertEqual(Hint.light, engine.tracker.hint())
        XCTAssertNil(engine.tracker.measurement())
        // tracking comes back: the looks are still there
        ScanEngineTest.walk(engine, scene, [0, 0.3, 0], 70, 75, 1.0, 1.2, 5, 4)
        XCTAssertEqual(ScanTracker.State.stable, engine.tracker.state())
    }

    func testFramesTakenWhileThePhoneIsSwungAreNotUsed() throws {
        let scene: Scene = Scene().box(0, 0, 0, 0.5, 0.4, 0, 0.3)
        let engine = ScanEngine()
        // 300° in one second
        ScanEngineTest.walk(engine, scene, [0, 0.3, 0], 0, 300, 1.0, 1.2, 30, 0)
        XCTAssertTrue(engine.tracker.looks() <= 1, "looks: \(engine.tracker.looks())")
        XCTAssertEqual(Hint.slower, engine.tracker.hint())
    }

    func testHintsForWhatIsInTheWay() throws {
        let engine = ScanEngine()
        // only floor
        ScanEngineTest.walk(engine, Scene(), [0, 0, 0], 0, 5, 1.0, 1.2, 6, 0)
        XCTAssertEqual(ScanTracker.State.searching, engine.tracker.state())
        let shown: Hint? = engine.tracker.hint()
        XCTAssertNotNil(shown)
        // a box that runs out of the image
        engine.reset()
        ScanEngineTest.walk(engine, Scene().box(0, 0, 0, 1.2, 0.8, 0, 0.5), [0, 0.5, 0], 45, 47, 0.5, 1.0, 6, 0)
        XCTAssertEqual(Hint.farther, engine.tracker.hint())
        // darkness reported by the session
        let dark = FrameInfo()
        dark.light = 0.03
        engine.tracker.look(nil, dark)
        XCTAssertEqual(Hint.light, engine.tracker.hint())
    }

    func testABoxSeenOnlyFromAboveAsksForItsSides() throws {
        let scene: Scene = ScanEngineTest.noisy(Scene().box(0, 0, 0, 0.5, 0.4, 0, 0.3), 8)
        let engine = ScanEngine()
        for i in 0..<30 {
            let step: Double = Double(i)
            let ex: Double = 0.02 * sin(step * 0.1)
            let ez: Double = 0.12 + 0.02 * cos(step * 0.1)
            let eye: [Double] = [ex, 1.5, ez]
            let pose: Pose = Scene.lookAt(eye, [0, 0.3, 0])
            ScanEngineTest.show(engine, scene, pose, step / 30.0)
        }
        XCTAssertEqual(ScanTracker.State.scanning, engine.tracker.state())
        XCTAssertEqual(Hint.topAndSides, engine.tracker.hint())
    }

    func testABoxOnAPalletAmongOtherFreight() throws {
        let drawn: Scene = Scene().box(0, 0, 0, 1.2, 1.0, 0, 0.144).box(0.05, 0.1, 8, 0.55, 0.38, 0.144, 0.33)
        drawn.box(1.1, -0.2, 0, 0.6, 0.6, 0, 0.9)
        drawn.box(-0.2, -1.2, 30, 0.8, 0.5, 0, 0.5)
        let scene: Scene = ScanEngineTest.noisy(drawn, 9)
        let engine = ScanEngine()
        ScanEngineTest.walk(engine, scene, [0.05, 0.474, 0.1], 40, 110, 1.2, 1.5, 70, 0)
        XCTAssertEqual(ScanTracker.State.stable, engine.tracker.state(), engine.tracker.hint().text)
        try ScanEngineTest.assertSize(engine.tracker.measurement(), 0.55, 0.38, 0.33, 0.0127)
    }

    func testFeaturePointsOnlyForAPhoneWithoutDepth() throws {
        // points scattered on the surfaces, as a session without a depth image gathers them
        let rnd = JavaRandom(11)
        let map = SparseMap(20000)
        var n: Int = 0
        var ids = [Int](repeating: 0, count: 6000)
        var pts = [Float](repeating: 0, count: 4 * 6000)
        let a: Double = 0.6
        let b: Double = 0.4
        let h: Double = 0.35
        for _ in 0..<2500 {                                // the top
            let x: Double = (rnd.nextDouble() - 0.5) * a
            let y: Double = h + rnd.nextGaussian() * 0.003
            let z: Double = (rnd.nextDouble() - 0.5) * b
            ScanEngineTest.put(&pts, &ids, n, x, y, z)
            n += 1
        }
        for i in 0..<1500 {                                // two faces
            let first: Bool = i % 2 == 0
            var x: Double = 0
            if first {
                x = a / 2 + rnd.nextGaussian() * 0.003
            } else {
                x = (rnd.nextDouble() - 0.5) * a
            }
            let y: Double = rnd.nextDouble() * h
            var z: Double = 0
            if first {
                z = (rnd.nextDouble() - 0.5) * b
            } else {
                z = b / 2 + rnd.nextGaussian() * 0.003
            }
            ScanEngineTest.put(&pts, &ids, n, x, y, z)
            n += 1
        }
        for _ in 0..<2000 {                                // the floor around it
            var x: Double = (rnd.nextDouble() - 0.5) * 2
            let z: Double = (rnd.nextDouble() - 0.5) * 2
            if abs(x) < a / 2 && abs(z) < b / 2 {
                x += a
            }
            let y: Double = rnd.nextGaussian() * 0.003
            ScanEngineTest.put(&pts, &ids, n, x, y, z)
            n += 1
        }
        map.update(ids, pts, n)
        map.update(ids, pts, n)                            // seen again: still each point once
        XCTAssertEqual(n, map.size())
        let engine = ScanEngine()
        let c = PointCloud(n)
        for i in 0..<40 {
            let eye: [Double] = Scene.eye(0, 0, Double(20 + i), 1.0, 1.2)
            let pose: Pose = Scene.lookAt(eye, [0, h, 0])
            map.fill(c, eye, 0.2)
            engine.frame(c, ScanEngineTest.CAMERA, pose, Double(i) / 30.0, FrameInfo(), nil)
        }
        let m: Measurement? = engine.tracker.measurement()
        try ScanEngineTest.assertSize(m, 0.6, 0.4, 0.35, 0.03)
    }

    private static func put(_ pts: inout [Float], _ ids: inout [Int], _ i: Int, _ x: Double, _ y: Double, _ z: Double) {
        ids[i] = i + 1
        pts[4 * i] = Float(x)
        pts[4 * i + 1] = Float(y)
        pts[4 * i + 2] = Float(z)
        pts[4 * i + 3] = 0.8
    }
}
