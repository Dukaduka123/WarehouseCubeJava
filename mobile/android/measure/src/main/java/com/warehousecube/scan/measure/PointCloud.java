package com.warehousecube.scan.measure;

/** Points in the world (metres, Y up) with where the camera stood. */
public final class PointCloud {
    public double[] x, y, z;
    /** 0..1 per point; null when nothing is known. */
    public float[] confidence;
    /** True for a point from the rim of the image: what it belongs to may go on outside the picture. */
    public boolean[] rim;
    public int size;
    /** The angle between neighbouring samples in radians; 0 for points that come from no image grid. */
    public double angularSpacing;
    public final double[] camera = new double[3];

    public PointCloud(int capacity) {
        x = new double[capacity];
        y = new double[capacity];
        z = new double[capacity];
        confidence = new float[capacity];
        rim = new boolean[capacity];
    }

    public void clear() {
        size = 0;
    }

    public void add(double px, double py, double pz, float conf, boolean atRim) {
        if (size == x.length) {
            int n = Math.max(16, size * 2);
            x = java.util.Arrays.copyOf(x, n);
            y = java.util.Arrays.copyOf(y, n);
            z = java.util.Arrays.copyOf(z, n);
            confidence = java.util.Arrays.copyOf(confidence, n);
            rim = java.util.Arrays.copyOf(rim, n);
        }
        x[size] = px;
        y[size] = py;
        z[size] = pz;
        confidence[size] = conf;
        rim[size] = atRim;
        size++;
    }

    /**
     * Fill this cloud from a depth image: every {@code step}-th pixel with a depth up to
     * {@code maxRange} metres and a confidence of at least {@code minConfidence} (0..1; ignored
     * without a confidence image) becomes a point of the world.
     */
    public void fromDepth(DepthFrame f, int maxPoints, double minConfidence, double maxRange) {
        clear();
        int step = Math.max(1, (int) Math.ceil(Math.sqrt((double) f.width * f.height / Math.max(1, maxPoints))));
        angularSpacing = step / f.intrinsics.fx;
        camera[0] = f.pose.t[0];
        camera[1] = f.pose.t[1];
        camera[2] = f.pose.t[2];
        double[] p = new double[3];
        int start = step / 2;
        for (int v = start; v < f.height; v += step) {
            boolean rimRow = v - step < 0 || v + step >= f.height;
            for (int u = start; u < f.width; u += step) {
                float d = f.depth[v * f.width + u];
                if (!(d > 0) || d > maxRange) {
                    continue;
                }
                float conf = 1f;
                if (f.confidence != null) {
                    conf = (f.confidence[v * f.width + u] & 0xff) / 255f;
                    if (conf < minConfidence) {
                        continue;
                    }
                }
                f.intrinsics.unproject(u, v, d, p);
                f.pose.toWorld(p, p);
                add(p[0], p[1], p[2], conf, rimRow || u - step < 0 || u + step >= f.width);
            }
        }
    }
}
