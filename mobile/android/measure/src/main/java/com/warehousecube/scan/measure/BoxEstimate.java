package com.warehousecube.scan.measure;

/**
 * A box as one look at it found it: an upright cuboid in the world (metres, Y up). Its footprint
 * is a rectangle with its centre at ({@link #cx}, {@link #cz}), the side {@link #a} along the
 * direction (cos θ, sin θ) of the X–Z plane and the side {@link #b} across it; it stands on the
 * level {@link #supportY} and ends at {@link #topY}.
 */
public final class BoxEstimate {
    public double cx, cz, theta, a, b, topY, supportY;
    /** Points of the top face this rests on. */
    public int topPoints;
    /** How many of its upright faces were seen in this look (0 to 2; a camera sees no more). */
    public int sidesSeen;
    /** True when the surface it stands on was seen beside it; false when only the lower ends of its faces say where it ends. */
    public boolean supportSeen;
    /** Root mean square distance of the top's points from their plane, metres. */
    public double topRms;
    /** From the camera to the point aimed at, metres. */
    public double distance;
    /** The direction from the box to the camera in the X–Z plane, radians. */
    public double azimuth;
    /** Mean confidence of the top's points, 0..1; NaN when the device gives none. */
    public double meanConfidence = Double.NaN;

    public double height() {
        return topY - supportY;
    }

    public BoxEstimate copy() {
        BoxEstimate e = new BoxEstimate();
        e.cx = cx; e.cz = cz; e.theta = theta; e.a = a; e.b = b; e.topY = topY; e.supportY = supportY;
        e.topPoints = topPoints; e.sidesSeen = sidesSeen; e.supportSeen = supportSeen; e.topRms = topRms;
        e.distance = distance; e.azimuth = azimuth; e.meanConfidence = meanConfidence;
        return e;
    }

    /**
     * The eight corners as {@code [x, y, z] × 8}: four of the base (0..3, around the footprint),
     * then the four above them (4..7).
     */
    public double[] corners() {
        double c = Math.cos(theta), s = Math.sin(theta);
        double[] out = new double[24];
        double[][] sign = {{-1, -1}, {1, -1}, {1, 1}, {-1, 1}};
        for (int i = 0; i < 4; i++) {
            double u = sign[i][0] * a / 2, v = sign[i][1] * b / 2;
            double x = cx + u * c - v * s;
            double z = cz + u * s + v * c;
            out[3 * i] = x;
            out[3 * i + 1] = supportY;
            out[3 * i + 2] = z;
            out[12 + 3 * i] = x;
            out[12 + 3 * i + 1] = topY;
            out[12 + 3 * i + 2] = z;
        }
        return out;
    }

    /** The twelve edges as pairs of corner numbers of {@link #corners()}. */
    public static final int[][] EDGES = {{0, 1}, {1, 2}, {2, 3}, {3, 0}, {4, 5}, {5, 6}, {6, 7}, {7, 4}, {0, 4}, {1, 5}, {2, 6}, {3, 7}};

    /** The distance between two corners of {@link #corners()}: what the size of the box is worked out from. */
    public static double cornerDistance(double[] corners, int i, int j) {
        double dx = corners[3 * i] - corners[3 * j], dy = corners[3 * i + 1] - corners[3 * j + 1], dz = corners[3 * i + 2] - corners[3 * j + 2];
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }
}
