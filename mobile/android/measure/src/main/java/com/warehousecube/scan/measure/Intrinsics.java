package com.warehousecube.scan.measure;

/**
 * The pinhole model of an image as the camera's calibration gives it: focal lengths and principal
 * point in pixels of an image {@code width} × {@code height}. Nothing here is assumed: the app
 * takes the numbers from the AR session for every frame.
 */
public final class Intrinsics {
    public final double fx, fy, cx, cy;
    public final int width, height;

    public Intrinsics(double fx, double fy, double cx, double cy, int width, int height) {
        this.fx = fx;
        this.fy = fy;
        this.cx = cx;
        this.cy = cy;
        this.width = width;
        this.height = height;
    }

    /** The same camera for an image of another size (a depth image is smaller than the colour image). */
    public Intrinsics scaledTo(int w, int h) {
        double sx = (double) w / width;
        double sy = (double) h / height;
        return new Intrinsics(fx * sx, fy * sy, cx * sx, cy * sy, w, h);
    }

    /**
     * The point in the camera's frame (X right, Y up, looking along −Z) that pixel (u, v) shows at
     * {@code depth} metres along the optical axis.
     */
    public void unproject(double u, double v, double depth, double[] out) {
        out[0] = (u - cx) / fx * depth;
        out[1] = (cy - v) / fy * depth;
        out[2] = -depth;
    }

    /** The direction of the ray through pixel (u, v) in the camera's frame; not of unit length. */
    public void ray(double u, double v, double[] out) {
        unproject(u, v, 1, out);
    }

    /** The pixel a point of the camera's frame is seen at: {@code [u, v]}; false when it lies behind the camera. */
    public boolean project(double x, double y, double z, double[] out) {
        if (z >= -1e-9) {
            return false;
        }
        out[0] = cx + fx * x / -z;
        out[1] = cy - fy * y / -z;
        return true;
    }
}
