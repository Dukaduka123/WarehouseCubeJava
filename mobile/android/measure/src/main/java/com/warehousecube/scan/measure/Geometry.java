package com.warehousecube.scan.measure;

import java.util.Arrays;

/** The small amount of plane geometry and linear algebra the measuring needs. */
public final class Geometry {
    private Geometry() {
    }

    // ------------------------------------------------------------------ convex hull and rectangles

    /**
     * The convex hull of the first {@code n} points (Andrew's monotone chain), counter-clockwise,
     * as {@code [x0, y0, x1, y1, ...]} without a repeated first point.
     */
    public static double[] convexHull(double[] xs, double[] ys, int n) {
        if (n == 0) {
            return new double[0];
        }
        Integer[] order = new Integer[n];
        for (int i = 0; i < n; i++) {
            order[i] = i;
        }
        Arrays.sort(order, (a, b) -> xs[a] != xs[b] ? Double.compare(xs[a], xs[b]) : Double.compare(ys[a], ys[b]));
        int[] hull = new int[2 * n + 2];
        int k = 0;
        for (int i = 0; i < n; i++) {
            int p = order[i];
            while (k >= 2 && cross(xs, ys, hull[k - 2], hull[k - 1], p) <= 0) {
                k--;
            }
            hull[k++] = p;
        }
        for (int i = n - 2, t = k + 1; i >= 0; i--) {
            int p = order[i];
            while (k >= t && cross(xs, ys, hull[k - 2], hull[k - 1], p) <= 0) {
                k--;
            }
            hull[k++] = p;
        }
        int m = Math.max(1, k - 1);
        double[] out = new double[2 * m];
        for (int i = 0; i < m; i++) {
            out[2 * i] = xs[hull[i]];
            out[2 * i + 1] = ys[hull[i]];
        }
        return out;
    }

    private static double cross(double[] xs, double[] ys, int o, int a, int b) {
        return (xs[a] - xs[o]) * (ys[b] - ys[o]) - (ys[a] - ys[o]) * (xs[b] - xs[o]);
    }

    /** The area of a polygon given as {@code [x0, y0, x1, y1, ...]}. */
    public static double polygonArea(double[] poly) {
        int m = poly.length / 2;
        double sum = 0;
        for (int i = 0; i < m; i++) {
            int j = (i + 1) % m;
            sum += poly[2 * i] * poly[2 * j + 1] - poly[2 * j] * poly[2 * i + 1];
        }
        return Math.abs(sum) / 2;
    }

    /**
     * The rectangle of least area around a convex polygon (rotating calipers: one side of the
     * rectangle lies along a side of the hull). Returns {@code [centerX, centerY, angle, sizeAlong,
     * sizeAcross]}: the angle of the first axis in radians, in [0, π/2).
     */
    public static double[] minAreaRect(double[] hull) {
        int m = hull.length / 2;
        if (m == 0) {
            return new double[] {0, 0, 0, 0, 0};
        }
        double best = Double.MAX_VALUE;
        double[] out = {hull[0], hull[1], 0, 0, 0};
        for (int i = 0; i < m; i++) {
            int j = (i + 1) % m;
            double ex = hull[2 * j] - hull[2 * i];
            double ey = hull[2 * j + 1] - hull[2 * i + 1];
            double len = Math.hypot(ex, ey);
            if (len < 1e-12) {
                continue;
            }
            double c = ex / len;
            double s = ey / len;
            double minU = Double.MAX_VALUE, maxU = -Double.MAX_VALUE, minV = Double.MAX_VALUE, maxV = -Double.MAX_VALUE;
            for (int k = 0; k < m; k++) {
                double u = hull[2 * k] * c + hull[2 * k + 1] * s;
                double v = -hull[2 * k] * s + hull[2 * k + 1] * c;
                minU = Math.min(minU, u);
                maxU = Math.max(maxU, u);
                minV = Math.min(minV, v);
                maxV = Math.max(maxV, v);
            }
            double area = (maxU - minU) * (maxV - minV);
            if (area < best) {
                best = area;
                double cu = (minU + maxU) / 2;
                double cv = (minV + maxV) / 2;
                double angle = Math.atan2(s, c);
                double a = maxU - minU;
                double b = maxV - minV;
                // one of four equal descriptions: the one with its angle in [0, 90°)
                while (angle < 0) {
                    angle += Math.PI / 2;
                    double t = a; a = b; b = t;
                }
                while (angle >= Math.PI / 2) {
                    angle -= Math.PI / 2;
                    double t = a; a = b; b = t;
                }
                out = new double[] {cu * c - cv * s, cu * s + cv * c, angle, a, b};
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ planes

    /**
     * The plane of least squares through points: {@code [nx, ny, nz, d, rms]} with the unit normal
     * n, the plane n·p = d, and the root mean square distance of the points from it. The normal
     * points to the side where its largest component is positive.
     */
    public static double[] fitPlane(double[] xs, double[] ys, double[] zs, int n) {
        double mx = 0, my = 0, mz = 0;
        for (int i = 0; i < n; i++) {
            mx += xs[i];
            my += ys[i];
            mz += zs[i];
        }
        mx /= n;
        my /= n;
        mz /= n;
        double[][] c = new double[3][3];
        for (int i = 0; i < n; i++) {
            double dx = xs[i] - mx, dy = ys[i] - my, dz = zs[i] - mz;
            c[0][0] += dx * dx;
            c[0][1] += dx * dy;
            c[0][2] += dx * dz;
            c[1][1] += dy * dy;
            c[1][2] += dy * dz;
            c[2][2] += dz * dz;
        }
        c[1][0] = c[0][1];
        c[2][0] = c[0][2];
        c[2][1] = c[1][2];
        double[][] v = new double[3][3];
        double[] w = eigenSymmetric(c, v);
        int least = w[0] <= w[1] && w[0] <= w[2] ? 0 : w[1] <= w[2] ? 1 : 2;
        double nx = v[0][least], ny = v[1][least], nz = v[2][least];
        double ax = Math.abs(nx), ay = Math.abs(ny), az = Math.abs(nz);
        double lead = ay >= ax && ay >= az ? ny : ax >= az ? nx : nz;
        if (lead < 0) {
            nx = -nx;
            ny = -ny;
            nz = -nz;
        }
        return new double[] {nx, ny, nz, nx * mx + ny * my + nz * mz, Math.sqrt(Math.max(0, w[least]) / n)};
    }

    /**
     * Eigenvalues of a symmetric 3×3 matrix by Jacobi rotations; the columns of {@code vectors}
     * become the eigenvectors. The matrix is changed.
     */
    public static double[] eigenSymmetric(double[][] a, double[][] vectors) {
        for (int i = 0; i < 3; i++) {
            for (int j = 0; j < 3; j++) {
                vectors[i][j] = i == j ? 1 : 0;
            }
        }
        for (int sweep = 0; sweep < 50; sweep++) {
            double off = Math.abs(a[0][1]) + Math.abs(a[0][2]) + Math.abs(a[1][2]);
            if (off < 1e-18) {
                break;
            }
            for (int p = 0; p < 2; p++) {
                for (int q = p + 1; q < 3; q++) {
                    if (Math.abs(a[p][q]) < 1e-300) {
                        continue;
                    }
                    double theta = (a[q][q] - a[p][p]) / (2 * a[p][q]);
                    double t = Math.signum(theta) / (Math.abs(theta) + Math.sqrt(theta * theta + 1));
                    if (theta == 0) {
                        t = 1;
                    }
                    double cs = 1 / Math.sqrt(t * t + 1);
                    double sn = t * cs;
                    for (int k = 0; k < 3; k++) {
                        double akp = a[k][p], akq = a[k][q];
                        a[k][p] = cs * akp - sn * akq;
                        a[k][q] = sn * akp + cs * akq;
                    }
                    for (int k = 0; k < 3; k++) {
                        double apk = a[p][k], aqk = a[q][k];
                        a[p][k] = cs * apk - sn * aqk;
                        a[q][k] = sn * apk + cs * aqk;
                    }
                    for (int k = 0; k < 3; k++) {
                        double vkp = vectors[k][p], vkq = vectors[k][q];
                        vectors[k][p] = cs * vkp - sn * vkq;
                        vectors[k][q] = sn * vkp + cs * vkq;
                    }
                }
            }
        }
        return new double[] {a[0][0], a[1][1], a[2][2]};
    }

    // ------------------------------------------------------------------ rays

    /**
     * Where a ray meets the horizontal plane at height {@code level} (the world's Y is up): the
     * distance along the ray, or NaN when the ray runs along the plane or away from it.
     */
    public static double rayToLevel(double[] origin, double[] dir, double level) {
        if (Math.abs(dir[1]) < 1e-9) {
            return Double.NaN;
        }
        double t = (level - origin[1]) / dir[1];
        return t > 0 ? t : Double.NaN;
    }

    /**
     * The point of a vertical line through (x, z) that is closest to a ray: {@code [height y,
     * distance between line and ray there, distance along the ray]}.
     */
    public static double[] rayToVertical(double[] origin, double[] dir, double x, double z) {
        // minimise |origin + t·dir − (x, y, z)| over t and y: in the horizontal plane only
        double dx = dir[0], dz = dir[2];
        double h2 = dx * dx + dz * dz;
        if (h2 < 1e-12) {
            return new double[] {Double.NaN, Double.NaN, Double.NaN};
        }
        double t = ((x - origin[0]) * dx + (z - origin[2]) * dz) / h2;
        double px = origin[0] + t * dir[0], pz = origin[2] + t * dir[2];
        return new double[] {origin[1] + t * dir[1], Math.hypot(px - x, pz - z), t};
    }
}
