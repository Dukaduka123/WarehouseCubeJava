import Foundation

/**
 * One depth image with what is needed to place it in the world: the depth of every pixel in
 * metres along the optical axis (0 where there is none), how far each value is to be trusted
 * when the device says so, the calibration for this image size, and the camera's pose.
 */
public final class DepthFrame {
    public let width: Int
    public let height: Int
    /** Metres; 0 for a pixel without depth. */
    public let depth: [Float]
    /** 0..255 per pixel, or nil when the device gives no confidence. */
    public let confidence: [UInt8]?
    public let intrinsics: Intrinsics
    public let pose: Pose

    public init(_ width: Int, _ height: Int, _ depth: [Float], _ confidence: [UInt8]?, _ intrinsics: Intrinsics, _ pose: Pose) {
        // Java throws an IllegalArgumentException here
        precondition(intrinsics.width == width && intrinsics.height == height, "The calibration is for another image size.")
        self.width = width
        self.height = height
        self.depth = depth
        self.confidence = confidence
        self.intrinsics = intrinsics
        self.pose = pose
    }
}
