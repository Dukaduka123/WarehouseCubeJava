package com.warehousecube.scan.measure;

/** Where the camera is in the world: p_world = R · p_camera + t. The world's Y axis points up (against gravity). */
public final class Pose {
    /** The rotation, row by row. */
    public final double[] r = new double[9];
    public final double[] t = new double[3];

    public Pose() {
        r[0] = r[4] = r[8] = 1;
    }

    /** From a 4×4 matrix stored column by column, as OpenGL and the AR session give it. */
    public Pose setColumnMajor(float[] m) {
        r[0] = m[0]; r[1] = m[4]; r[2] = m[8];
        r[3] = m[1]; r[4] = m[5]; r[5] = m[9];
        r[6] = m[2]; r[7] = m[6]; r[8] = m[10];
        t[0] = m[12]; t[1] = m[13]; t[2] = m[14];
        return this;
    }

    public void toWorld(double[] p, double[] out) {
        double x = p[0], y = p[1], z = p[2];
        out[0] = r[0] * x + r[1] * y + r[2] * z + t[0];
        out[1] = r[3] * x + r[4] * y + r[5] * z + t[1];
        out[2] = r[6] * x + r[7] * y + r[8] * z + t[2];
    }

    /** A direction of the camera's frame in the world. */
    public void rotate(double[] d, double[] out) {
        double x = d[0], y = d[1], z = d[2];
        out[0] = r[0] * x + r[1] * y + r[2] * z;
        out[1] = r[3] * x + r[4] * y + r[5] * z;
        out[2] = r[6] * x + r[7] * y + r[8] * z;
    }

    public void toCamera(double[] p, double[] out) {
        double x = p[0] - t[0], y = p[1] - t[1], z = p[2] - t[2];
        out[0] = r[0] * x + r[3] * y + r[6] * z;
        out[1] = r[1] * x + r[4] * y + r[7] * z;
        out[2] = r[2] * x + r[5] * y + r[8] * z;
    }
}
