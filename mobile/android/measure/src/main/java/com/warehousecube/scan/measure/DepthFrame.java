package com.warehousecube.scan.measure;

/**
 * One depth image with what is needed to place it in the world: the depth of every pixel in
 * metres along the optical axis (0 where there is none), how far each value is to be trusted
 * when the device says so, the calibration for this image size, and the camera's pose.
 */
public final class DepthFrame {
    public final int width, height;
    /** Metres; 0 for a pixel without depth. */
    public final float[] depth;
    /** 0..255 per pixel, or null when the device gives no confidence. */
    public final byte[] confidence;
    public final Intrinsics intrinsics;
    public final Pose pose;

    public DepthFrame(int width, int height, float[] depth, byte[] confidence, Intrinsics intrinsics, Pose pose) {
        if (intrinsics.width != width || intrinsics.height != height) {
            throw new IllegalArgumentException("The calibration is for another image size.");
        }
        this.width = width;
        this.height = height;
        this.depth = depth;
        this.confidence = confidence;
        this.intrinsics = intrinsics;
        this.pose = pose;
    }
}
