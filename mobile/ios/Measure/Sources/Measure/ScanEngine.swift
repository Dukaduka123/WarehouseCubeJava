import Foundation

/**
 * What happens to every camera frame while a box is scanned: choose where to look, find the box
 * there, hand the result to the tracker. The app gives it the points of the frame and the
 * camera; it knows nothing of the phone's system.
 *
 * Where to look: the box found before, as long as it is found again; the place the user
 * tapped; otherwise the middle of the image and, when nothing is there, eight places around it.
 */
public final class ScanEngine {
    public let detector: BoxDetector
    public let tracker: ScanTracker

    private var tapped: [Double]? = nil       // a point of the world the user chose
    private var pick: [Double]? = nil         // a tap not yet turned into a point: [x, y] as shares of the image
    private var pickAge: Int = 0
    private let lastPose: Pose = Pose()
    private var lastTime: Double = Double.nan
    /** Java's `synchronized`: one caller at a time. */
    private let lock: NSLock = NSLock()

    /** The places looked at when nothing is chosen, as shares of the image: the middle first. */
    private static let AIMS: [[Double]] = [[0.5, 0.5], [0.5, 0.36], [0.5, 0.64], [0.36, 0.5], [0.64, 0.5], [0.36, 0.36], [0.64, 0.36], [0.36, 0.64], [0.64, 0.64]]

    public convenience init() {
        self.init(BoxDetector(), ScanTracker())
    }

    public init(_ detector: BoxDetector, _ tracker: ScanTracker) {
        self.detector = detector
        self.tracker = tracker
    }

    /** Start again: forget the box and what was tapped. */
    public func reset() {
        lock.lock()
        defer {
            lock.unlock()
        }
        tracker.reset()
        tapped = nil
        pick = nil
        lastTime = Double.nan
    }

    /** The user tapped the image at (x, y), given as shares of its width and height: measure what is there. */
    public func select(_ x: Double, _ y: Double) {
        lock.lock()
        defer {
            lock.unlock()
        }
        pick = [x, y]
        pickAge = 0
    }

    /**
     * One frame.
     *
     * - Parameters:
     *   - cloud: the points of the frame in the world; may be nil when the frame has none
     *   - intr: the camera's calibration for the image the shares of `select` refer to
     *   - pose: where the camera is
     *   - seconds: the time of the frame
     *   - info: its conditions; speed and turn are filled in here
     *   - levelHints: heights of level surfaces the AR session knows; may be nil
     */
    public func frame(_ cloud: PointCloud?, _ intr: Intrinsics, _ pose: Pose, _ seconds: Double, _ info: FrameInfo, _ levelHints: [Double]?) {
        lock.lock()
        defer {
            lock.unlock()
        }
        motion(pose, seconds, info)
        guard let points = cloud, info.tracking, points.size != 0 else {
            tracker.look(nil, info)
            return
        }
        let sparse: Double = detector.params.sparseSpacing
        var result: BoxDetector.Result? = nil
        if let chosen = pick {
            let dir: [Double] = ScanEngine.ray(intr, pose, chosen[0], chosen[1])
            if let seed = BoxDetector.seedOnRay(points, pose.t, dir, sparse) {
                tracker.reset()
                tapped = seed
                pick = nil
            } else {
                pickAge += 1
                if pickAge > 20 {
                    pick = nil                         // nothing was measured where the user tapped
                }
            }
        }
        let known: BoxEstimate? = tracker.box()
        if let box = known {
            result = detector.detect(points, [box.cx, box.topY, box.cz], levelHints)
        } else if let point = tapped {
            result = detector.detect(points, point, levelHints)
        }
        var lookAround = false
        if known == nil && tapped == nil {
            lookAround = true
        } else if known != nil && tapped == nil {
            if let r = result {
                if r.estimate == nil && tracker.misses() >= 30 {
                    lookAround = true
                }
            }
        }
        if lookAround {
            // nothing chosen, or the box has been out of sight for a while: what is in the middle of the image
            var first: BoxDetector.Result? = result
            for aim in ScanEngine.AIMS {
                let dir: [Double] = ScanEngine.ray(intr, pose, aim[0], aim[1])
                guard let seed = BoxDetector.seedOnRay(points, pose.t, dir, sparse) else {
                    continue
                }
                let r: BoxDetector.Result = detector.detect(points, seed, levelHints)
                if first == nil {
                    first = r                          // what the middle says is what the user is told
                }
                if r.estimate != nil {
                    first = r
                    break
                }
            }
            result = first
        }
        tracker.look(result, info)
    }

    private static func ray(_ intr: Intrinsics, _ pose: Pose, _ x: Double, _ y: Double) -> [Double] {
        var c: [Double] = [0, 0, 0]
        var w: [Double] = [0, 0, 0]
        intr.ray(x * Double(intr.width), y * Double(intr.height), &c)
        pose.rotate(c, &w)
        return w
    }

    /** How fast the camera moved and turned since the frame before. */
    private func motion(_ pose: Pose, _ seconds: Double, _ info: FrameInfo) {
        if !lastTime.isNaN && seconds > lastTime && seconds - lastTime < 1 {
            let dt: Double = seconds - lastTime
            let dx: Double = pose.t[0] - lastPose.t[0]
            let dy: Double = pose.t[1] - lastPose.t[1]
            let dz: Double = pose.t[2] - lastPose.t[2]
            info.speed = sqrt(dx * dx + dy * dy + dz * dz) / dt
            // the angle of the rotation between the two: from the trace of R_now · R_before^T
            var trace: Double = 0
            for i in 0..<9 {
                trace += pose.r[i] * lastPose.r[i]
            }
            info.turn = acos(jMax(-1, jMin(1, (trace - 1) / 2))) / dt
        }
        for i in 0..<9 {
            lastPose.r[i] = pose.r[i]
        }
        for i in 0..<3 {
            lastPose.t[i] = pose.t[i]
        }
        lastTime = seconds
    }
}
