import Foundation

/**
 * The pinhole model of an image as the camera's calibration gives it: focal lengths and principal
 * point in pixels of an image `width` × `height`. Nothing here is assumed: the app
 * takes the numbers from the AR session for every frame.
 */
public final class Intrinsics {
    public let fx: Double
    public let fy: Double
    public let cx: Double
    public let cy: Double
    public let width: Int
    public let height: Int

    public init(_ fx: Double, _ fy: Double, _ cx: Double, _ cy: Double, _ width: Int, _ height: Int) {
        self.fx = fx
        self.fy = fy
        self.cx = cx
        self.cy = cy
        self.width = width
        self.height = height
    }

    /** The same camera for an image of another size (a depth image is smaller than the colour image). */
    public func scaledTo(_ w: Int, _ h: Int) -> Intrinsics {
        let sx: Double = Double(w) / Double(width)
        let sy: Double = Double(h) / Double(height)
        return Intrinsics(fx * sx, fy * sy, cx * sx, cy * sy, w, h)
    }

    /**
     * The point in the camera's frame (X right, Y up, looking along −Z) that pixel (u, v) shows at
     * `depth` metres along the optical axis.
     */
    public func unproject(_ u: Double, _ v: Double, _ depth: Double, _ out: inout [Double]) {
        out[0] = (u - cx) / fx * depth
        out[1] = (cy - v) / fy * depth
        out[2] = -depth
    }

    /** The direction of the ray through pixel (u, v) in the camera's frame; not of unit length. */
    public func ray(_ u: Double, _ v: Double, _ out: inout [Double]) {
        unproject(u, v, 1, &out)
    }

    /** The pixel a point of the camera's frame is seen at: `[u, v]`; false when it lies behind the camera. */
    public func project(_ x: Double, _ y: Double, _ z: Double, _ out: inout [Double]) -> Bool {
        if z >= -1e-9 {
            return false
        }
        out[0] = cx + fx * x / -z
        out[1] = cy - fy * y / -z
        return true
    }
}
