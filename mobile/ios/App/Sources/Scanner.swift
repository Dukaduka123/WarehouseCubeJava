import ARKit
import AVFoundation
import Measure
import UIKit
import Vision

/// The measured box of the measuring library, not Foundation's type of the same name.
typealias Measurement = Measure.Measurement

/// What one frame leaves for the screen: made on the camera's queue, read on the main thread, never changed.
final class Shown {
    enum Look { case searching, scanning, stable, unreliable }

    var look = Look.searching
    var hint = ""
    var progress = 0.0
    /// The eight corners of the box in the world (x, y, z × 8), or nil.
    var corners: [Double]?
    /// The sides along corners 0–1, 1–2 and 0–4, in metres.
    var a = 0.0, b = 0.0, h = 0.0
    var measurement: Measurement?
    /// View and projection of the camera for this frame, column by column.
    var view = [Float](repeating: 0, count: 16)
    var projection = [Float](repeating: 0, count: 16)
    var tracking = false
    /// True when the phone gives a depth image (LiDAR); false when only feature points are used.
    var depth = false

    // ---- corners set by hand
    /// The corners set so far in the world, three numbers each.
    var manualPoints: [Double]?
    /// Why the last corner was not taken; nil when it was.
    var manualRefusal: String?
    var manualDone = false
    var manualBox: BoxEstimate?

    /// Text of a QR code that was read while looking for the computer; nil otherwise.
    var code: String?
}

protocol ScannerListener: AnyObject {
    /// On the camera's queue.
    func shown(_ s: Shown)

    /// The session stopped by itself; on any queue.
    func failed(_ why: String)
}

/// The camera's queue: about ten times a second a frame of the AR session is measured. Depth comes
/// from the phone's LiDAR sensor through ARKit; a phone without one is served from the session's
/// feature points. Nothing here assumes a size or a distance.
final class Scanner: NSObject, ARSessionDelegate {
    enum Mode { case scan, manual, pair, hold }

    /// The most points of one depth image that are measured from.
    private static let maxPoints = 20000
    /// Depth the session is less sure of than this (0..1) is left out.
    private static let minConfidence = 0.3
    /// Depth beyond this is too coarse to measure a box from, metres.
    private static let maxRange = 4.0
    /// The least time between two frames that are measured, seconds: ten a second spare the battery.
    private static let every = 0.095

    let queue = DispatchQueue(label: "com.warehousecube.scan.camera")
    weak var listener: ScannerListener?
    /// As the main thread last set it.
    private(set) var mode = Mode.scan
    /// Set before the session runs.
    var depthSupported = false

    // ---- only on the camera's queue
    private let engine = ScanEngine()
    private var modeNow = Mode.scan
    private var viewport = CGSize(width: 390, height: 844)
    private var taps: [CGPoint] = []
    private var cornerAsks: [Int] = []
    private var lastMeasured = -1.0, lastCodeLook = -1.0
    private let cloud = PointCloud(Scanner.maxPoints + 1024)
    private var depthMeters: [Float] = []
    private var depthConfidence: [UInt8] = []
    private let sparse = SparseMap(30000)
    private var corners: [[Double]] = []
    private var manualBase: BoxEstimate?
    private var manualBox: BoxEstimate?
    private var manualRefusal: String?

    // ------------------------------------------------------------------ from the main thread

    func setMode(_ m: Mode) {
        mode = m
        queue.async { self.modeNow = m }
    }

    func setViewport(_ size: CGSize) {
        queue.async {
            if size.width > 0 && size.height > 0 {
                self.viewport = size
            }
        }
    }

    /// Start again with nothing known of any box.
    func reset() {
        queue.async {
            self.engine.reset()
            self.cornerAsks.append(-2)
        }
    }

    /// The user tapped the view at a point: "measure this one".
    func tap(_ p: CGPoint) {
        queue.async { self.taps.append(p) }
    }

    /// Set a corner where the middle of the view points (1), or take the last one back (-1).
    func corner(_ what: Int) {
        queue.async { self.cornerAsks.append(what) }
    }

    // ------------------------------------------------------------------ every frame

    func session(_ session: ARSession, didUpdate frame: ARFrame) {
        let shown = look(session, frame)
        listener?.shown(shown)
    }

    func session(_ session: ARSession, didFailWithError error: Error) {
        listener?.failed(error.localizedDescription)
    }

    private static func floats(_ m: simd_float4x4) -> [Float] {
        let c0 = m.columns.0, c1 = m.columns.1, c2 = m.columns.2, c3 = m.columns.3
        return [c0.x, c0.y, c0.z, c0.w, c1.x, c1.y, c1.z, c1.w, c2.x, c2.y, c2.z, c2.w, c3.x, c3.y, c3.z, c3.w]
    }

    private static func tracking(_ camera: ARCamera) -> Bool {
        if case .normal = camera.trackingState {
            return true
        }
        return false
    }

    private func look(_ session: ARSession, _ frame: ARFrame) -> Shown {
        let camera = frame.camera
        let now = frame.timestamp
        let shown = Shown()
        shown.tracking = Scanner.tracking(camera)
        let view = camera.viewMatrix(for: .portrait)
        let projection = camera.projectionMatrix(for: .portrait, viewportSize: viewport, zNear: 0.05, zFar: 60)
        shown.view = Scanner.floats(view)
        shown.projection = Scanner.floats(projection)
        shown.depth = depthSupported

        let mode = modeNow
        let asks = cornerAsks
        cornerAsks.removeAll()
        for ask in asks {
            if ask == -2 {
                corners.removeAll()
                manualBase = nil
                manualBox = nil
                manualRefusal = nil
                sparse.clear()
            } else if mode == .manual {
                corner(session, frame, projection * view, ask)
            }
        }
        if mode == .scan {
            if !taps.isEmpty {
                // from the place on the screen to the share of the camera's image it shows
                let toImage = frame.displayTransform(for: .portrait, viewportSize: viewport).inverted()
                for tap in taps {
                    let p = CGPoint(x: tap.x / viewport.width, y: tap.y / viewport.height).applying(toImage)
                    engine.select(Double(p.x), Double(p.y))
                }
                taps.removeAll()
            }
            if now - lastMeasured >= Scanner.every {
                lastMeasured = now
                measure(session, frame, camera, now)
            }
            let t = engine.tracker
            let state = t.state()
            let box = t.box()
            if box == nil {
                shown.look = .searching
            } else if state == .stable {
                shown.look = .stable
            } else if state == .unreliable {
                shown.look = .unreliable
            } else {
                shown.look = .scanning
            }
            shown.hint = t.hint().text
            shown.progress = t.progress()
            shown.measurement = t.measurement()
            Scanner.box(shown, box)
        } else {
            taps.removeAll()
            if mode == .manual {
                var points: [Double] = []
                for c in corners {
                    points.append(contentsOf: c)
                }
                shown.manualPoints = points
                shown.manualRefusal = manualRefusal
                shown.manualDone = manualBox != nil
                shown.manualBox = manualBox
                Scanner.box(shown, manualBox != nil ? manualBox : manualBase)
                shown.look = manualBox != nil ? .stable : .scanning
            } else if mode == .pair && now - lastCodeLook >= 0.3 {
                lastCodeLook = now
                shown.code = Scanner.code(frame)
            }
        }
        return shown
    }

    private static func box(_ shown: Shown, _ e: BoxEstimate?) {
        if let e = e {
            shown.corners = e.corners()
            shown.a = e.a
            shown.b = e.b
            shown.h = e.height()
        }
    }

    // ------------------------------------------------------------------ measuring one frame

    private func conditions(_ frame: ARFrame, _ camera: ARCamera) -> FrameInfo {
        let info = FrameInfo()
        info.tracking = Scanner.tracking(camera)
        if !info.tracking {
            info.trouble = .other
            if case .limited(let reason) = camera.trackingState {
                switch reason {
                case .excessiveMotion:
                    info.trouble = .fast
                case .insufficientFeatures:
                    info.trouble = .featureless
                default:
                    info.trouble = .other
                }
            }
        }
        if let light = frame.lightEstimate {
            // ARKit gives lumens, about 1000 in a well-lit room; the measuring asks for a brightness of 0..1
            info.light = min(1.0, max(0.0, Double(light.ambientIntensity) / 2000.0))
        }
        return info
    }

    private func measure(_ session: ARSession, _ frame: ARFrame, _ camera: ARCamera, _ now: TimeInterval) {
        let info = conditions(frame, camera)
        let pose = Pose().setColumnMajor(Scanner.floats(camera.transform))
        let k = camera.intrinsics
        let size = camera.imageResolution
        let texture = Intrinsics(Double(k.columns.0.x), Double(k.columns.1.y), Double(k.columns.2.x), Double(k.columns.2.y), Int(size.width), Int(size.height))
        if !info.tracking {
            engine.frame(nil, texture, pose, now, info, nil)
            return
        }
        let levels = Scanner.levels(frame)
        if !depthSupported {
            // no depth image on this phone: the feature points the session has gathered
            if let raw = frame.rawFeaturePoints {
                let n = min(raw.points.count, raw.identifiers.count)
                var xyzc = [Float](repeating: 1, count: 4 * n)
                var ids = [Int](repeating: 0, count: n)
                for i in 0..<n {
                    let p = raw.points[i]
                    xyzc[4 * i] = p.x
                    xyzc[4 * i + 1] = p.y
                    xyzc[4 * i + 2] = p.z
                    ids[i] = Int(truncatingIfNeeded: raw.identifiers[i])
                }
                sparse.update(ids, xyzc, n)
            }
            sparse.fill(cloud, pose.t, 0.2)
            info.waiting = cloud.size < 60
            engine.frame(cloud, texture, pose, now, info, levels)
            return
        }
        guard let depth = depthFrame(frame, texture, pose) else {
            info.waiting = true
            engine.frame(nil, texture, pose, now, info, levels)
            return
        }
        cloud.fromDepth(depth, Scanner.maxPoints, Scanner.minConfidence, Scanner.maxRange)
        engine.frame(cloud, depth.intrinsics, depth.pose, now, info, levels)
    }

    /// The heights of the level surfaces the session has found.
    private static func levels(_ frame: ARFrame) -> [Double] {
        var ys: [Double] = []
        for anchor in frame.anchors {
            if let plane = anchor as? ARPlaneAnchor, plane.alignment == .horizontal {
                ys.append(Double(plane.transform.columns.3.y + plane.center.y))
            }
        }
        return ys
    }

    /// The depth image of the frame, taken at the same moment as its picture, with the camera's pose; nil when there is none.
    private func depthFrame(_ frame: ARFrame, _ texture: Intrinsics, _ pose: Pose) -> DepthFrame? {
        guard let scene = frame.sceneDepth else {
            return nil
        }
        let map = scene.depthMap
        guard CVPixelBufferGetPixelFormatType(map) == kCVPixelFormatType_DepthFloat32 else {
            return nil
        }
        CVPixelBufferLockBaseAddress(map, .readOnly)
        defer { CVPixelBufferUnlockBaseAddress(map, .readOnly) }
        guard let base = CVPixelBufferGetBaseAddress(map) else {
            return nil
        }
        let w = CVPixelBufferGetWidth(map), h = CVPixelBufferGetHeight(map), row = CVPixelBufferGetBytesPerRow(map)
        if depthMeters.count != w * h {
            depthMeters = [Float](repeating: 0, count: w * h)
            depthConfidence = [UInt8](repeating: 255, count: w * h)
        }
        for v in 0..<h {
            let line = (base + v * row).assumingMemoryBound(to: Float32.self)
            for u in 0..<w {
                let d = line[u]
                depthMeters[v * w + u] = d > 0 ? d : 0     // not a number where the sensor saw nothing: no depth
            }
        }
        var sure = false
        if let confidence = scene.confidenceMap, CVPixelBufferGetWidth(confidence) == w, CVPixelBufferGetHeight(confidence) == h,
           CVPixelBufferGetPixelFormatType(confidence) == kCVPixelFormatType_OneComponent8 {
            CVPixelBufferLockBaseAddress(confidence, .readOnly)
            if let sureBase = CVPixelBufferGetBaseAddress(confidence) {
                let sureRow = CVPixelBufferGetBytesPerRow(confidence)
                for v in 0..<h {
                    let line = (sureBase + v * sureRow).assumingMemoryBound(to: UInt8.self)
                    for u in 0..<w {
                        // ARKit says low, medium or high (0, 1, 2); the measuring asks for 0..255
                        let c = line[u]
                        depthConfidence[v * w + u] = c >= 2 ? 255 : c == 1 ? 128 : 0
                    }
                }
                sure = true
            }
            CVPixelBufferUnlockBaseAddress(confidence, .readOnly)
        }
        if !sure {
            for i in 0..<(w * h) {
                depthConfidence[i] = 255
            }
        }
        return DepthFrame(w, h, depthMeters, depthConfidence, texture.scaledTo(w, h), pose)
    }

    // ------------------------------------------------------------------ corners by hand

    private func corner(_ session: ARSession, _ frame: ARFrame, _ viewProjection: simd_float4x4, _ ask: Int) {
        manualRefusal = nil
        if ask < 0 {
            if manualBox != nil {
                manualBox = nil
            } else if !corners.isEmpty {
                corners.removeLast()
                manualBase = nil
            }
            return
        }
        if manualBox != nil {
            return
        }
        if !Scanner.tracking(frame.camera) {
            manualRefusal = "The phone has lost its position. Move it slowly until the picture is steady"
            return
        }
        if corners.count < 3 {
            guard let hit = Scanner.hit(session, frame) else {
                manualRefusal = "No surface is known there yet. Move the phone a little and try again"
                return
            }
            corners.append(hit)
            if corners.count == 3 {
                let r = ManualBox.base(corners[0], corners[1], corners[2])
                if let refusal = r.refusal {
                    manualRefusal = refusal.text
                    corners.removeLast()
                } else {
                    manualBase = r.estimate
                }
            }
            return
        }
        guard let base = manualBase else {
            return
        }
        // the ray through the middle of the view
        let inverse = viewProjection.inverse
        let near = inverse * simd_float4(0, 0, -1, 1)
        let far = inverse * simd_float4(0, 0, 1, 1)
        if abs(near.w) < 1e-12 || abs(far.w) < 1e-12 {
            return
        }
        let origin = [Double(near.x / near.w), Double(near.y / near.w), Double(near.z / near.w)]
        let dir = [Double(far.x / far.w) - origin[0], Double(far.y / far.w) - origin[1], Double(far.z / far.w) - origin[2]]
        let r = ManualBox.height(base, origin, dir)
        if let refusal = r.refusal {
            manualRefusal = refusal.text
        } else {
            manualBox = r.estimate
        }
    }

    /// The point of the world the session finds under the middle of the view: on a surface it knows, or from depth.
    private static func hit(_ session: ARSession, _ frame: ARFrame) -> [Double]? {
        let middle = CGPoint(x: 0.5, y: 0.5)             // the view shows the middle of the camera's image in its middle
        let query = frame.raycastQuery(from: middle, allowing: .estimatedPlane, alignment: .any)
        guard let first = session.raycast(query).first else {
            return nil
        }
        let p = first.worldTransform.columns.3
        return [Double(p.x), Double(p.y), Double(p.z)]
    }

    // ------------------------------------------------------------------ the code of the computer's address

    private static func code(_ frame: ARFrame) -> String? {
        let request = VNDetectBarcodesRequest()
        request.symbologies = [.qr]
        let handler = VNImageRequestHandler(cvPixelBuffer: frame.capturedImage, orientation: .right, options: [:])
        do {
            try handler.perform([request])
        } catch {
            return nil
        }
        guard let results = request.results else {
            return nil
        }
        for r in results {
            if let text = r.payloadStringValue {
                return text
            }
        }
        return nil
    }
}

/// The lamp beside the camera.
enum Torch {
    static func set(_ on: Bool) {
        guard let device = AVCaptureDevice.default(for: .video), device.hasTorch else {
            return
        }
        do {
            try device.lockForConfiguration()
            device.torchMode = on ? .on : .off
            device.unlockForConfiguration()
        } catch {
            // the lamp is not to be had right now: the scan goes on without it
        }
    }
}
