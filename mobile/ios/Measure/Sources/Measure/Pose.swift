import Foundation

/** Where the camera is in the world: p_world = R · p_camera + t. The world's Y axis points up (against gravity). */
public final class Pose {
    /** The rotation, row by row. */
    public var r: [Double] = [1, 0, 0, 0, 1, 0, 0, 0, 1]
    public var t: [Double] = [0, 0, 0]

    public init() {
    }

    /** From a 4×4 matrix stored column by column, as OpenGL and the AR session give it. */
    @discardableResult
    public func setColumnMajor(_ m: [Float]) -> Pose {
        r[0] = Double(m[0]); r[1] = Double(m[4]); r[2] = Double(m[8])
        r[3] = Double(m[1]); r[4] = Double(m[5]); r[5] = Double(m[9])
        r[6] = Double(m[2]); r[7] = Double(m[6]); r[8] = Double(m[10])
        t[0] = Double(m[12]); t[1] = Double(m[13]); t[2] = Double(m[14])
        return self
    }

    public func toWorld(_ p: [Double], _ out: inout [Double]) {
        let x: Double = p[0]
        let y: Double = p[1]
        let z: Double = p[2]
        out[0] = r[0] * x + r[1] * y + r[2] * z + t[0]
        out[1] = r[3] * x + r[4] * y + r[5] * z + t[1]
        out[2] = r[6] * x + r[7] * y + r[8] * z + t[2]
    }

    /** A direction of the camera's frame in the world. */
    public func rotate(_ d: [Double], _ out: inout [Double]) {
        let x: Double = d[0]
        let y: Double = d[1]
        let z: Double = d[2]
        out[0] = r[0] * x + r[1] * y + r[2] * z
        out[1] = r[3] * x + r[4] * y + r[5] * z
        out[2] = r[6] * x + r[7] * y + r[8] * z
    }

    public func toCamera(_ p: [Double], _ out: inout [Double]) {
        let x: Double = p[0] - t[0]
        let y: Double = p[1] - t[1]
        let z: Double = p[2] - t[2]
        out[0] = r[0] * x + r[3] * y + r[6] * z
        out[1] = r[1] * x + r[4] * y + r[7] * z
        out[2] = r[2] * x + r[5] * y + r[8] * z
    }
}
