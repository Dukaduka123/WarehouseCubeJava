import Foundation

/** Points in the world (metres, Y up) with where the camera stood. */
public final class PointCloud {
    public var x: [Double]
    public var y: [Double]
    public var z: [Double]
    /** 0..1 per point. */
    public var confidence: [Float]
    /** True for a point from the rim of the image: what it belongs to may go on outside the picture. */
    public var rim: [Bool]
    public var size: Int = 0
    /** The angle between neighbouring samples in radians; 0 for points that come from no image grid. */
    public var angularSpacing: Double = 0
    public var camera: [Double] = [0, 0, 0]

    public init(_ capacity: Int) {
        let n: Int = max(0, capacity)
        x = [Double](repeating: 0, count: n)
        y = [Double](repeating: 0, count: n)
        z = [Double](repeating: 0, count: n)
        confidence = [Float](repeating: 0, count: n)
        rim = [Bool](repeating: false, count: n)
    }

    public func clear() {
        size = 0
    }

    public func add(_ px: Double, _ py: Double, _ pz: Double, _ conf: Float, _ atRim: Bool) {
        if size == x.count {
            let n: Int = max(16, size * 2)
            x = jCopyOf(x, n)
            y = jCopyOf(y, n)
            z = jCopyOf(z, n)
            confidence = jCopyOf(confidence, n)
            rim = jCopyOf(rim, n)
        }
        x[size] = px
        y[size] = py
        z[size] = pz
        confidence[size] = conf
        rim[size] = atRim
        size += 1
    }

    /**
     * Fill this cloud from a depth image: every `step`-th pixel with a depth up to
     * `maxRange` metres and a confidence of at least `minConfidence` (0..1; ignored
     * without a confidence image) becomes a point of the world.
     */
    public func fromDepth(_ f: DepthFrame, _ maxPoints: Int, _ minConfidence: Double, _ maxRange: Double) {
        clear()
        let width: Int = f.width
        let height: Int = f.height
        let pixelsPerPoint: Double = Double(width) * Double(height) / Double(max(1, maxPoints))
        let step: Int = max(1, jInt(sqrt(pixelsPerPoint).rounded(.up)))
        let fx: Double = f.intrinsics.fx
        let fy: Double = f.intrinsics.fy
        let cx: Double = f.intrinsics.cx
        let cy: Double = f.intrinsics.cy
        angularSpacing = Double(step) / fx
        let r: [Double] = f.pose.r
        let t: [Double] = f.pose.t
        camera[0] = t[0]
        camera[1] = t[1]
        camera[2] = t[2]
        let depth: [Float] = f.depth
        let hasConfidence: Bool = f.confidence != nil
        let conf8: [UInt8] = f.confidence ?? []
        let start: Int = step / 2
        var v: Int = start
        while v < height {
            let rimRow: Bool = v - step < 0 || v + step >= height
            var u: Int = start
            while u < width {
                let at: Int = v * width + u
                let d: Float = depth[at]
                let dd: Double = Double(d)
                var conf: Float = 1
                var use: Bool = d > 0 && !(dd > maxRange)
                if use && hasConfidence {
                    conf = Float(conf8[at]) / 255
                    if Double(conf) < minConfidence {
                        use = false
                    }
                }
                if use {
                    // Intrinsics.unproject and Pose.toWorld, written out: the same sums in the same order
                    let px: Double = (Double(u) - cx) / fx * dd
                    let py: Double = (cy - Double(v)) / fy * dd
                    let pz: Double = -dd
                    let wx: Double = r[0] * px + r[1] * py + r[2] * pz + t[0]
                    let wy: Double = r[3] * px + r[4] * py + r[5] * pz + t[1]
                    let wz: Double = r[6] * px + r[7] * py + r[8] * pz + t[2]
                    let atRim: Bool = rimRow || u - step < 0 || u + step >= width
                    add(wx, wy, wz, conf, atRim)
                }
                u += step
            }
            v += step
        }
    }
}
