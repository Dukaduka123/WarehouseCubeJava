package com.warehousecube.scan.measure;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * A drawn world for the tests: a level floor and upright cuboids on it, and a depth camera that
 * looks at them. The depth images it makes are what a phone's depth sensor would give of such a
 * scene, with noise and missing pixels when asked for. No size found by the measuring comes from
 * here: the tests compare what is measured with what was drawn.
 */
final class Scene {
    /** An upright cuboid: footprint a × b around (cx, cz), turned by theta, from y0 up to y1. */
    static final class Solid {
        final double cx, cz, theta, a, b, y0, y1;

        Solid(double cx, double cz, double thetaDeg, double a, double b, double y0, double y1) {
            this.cx = cx;
            this.cz = cz;
            this.theta = Math.toRadians(thetaDeg);
            this.a = a;
            this.b = b;
            this.y0 = y0;
            this.y1 = y1;
        }
    }

    final List<Solid> solids = new ArrayList<>();
    boolean floor = true;
    double floorY = 0;
    /** Standard deviation of the depth: {@code noiseBase + noiseQuad × depth²} metres. */
    double noiseBase, noiseQuad;
    /** The share of pixels without depth. */
    double dropout;
    /** The share of pixels at a jump in depth that come out somewhere between the two depths. */
    double mixed;
    Random random = new Random(7);

    Scene add(Solid s) {
        solids.add(s);
        return this;
    }

    /** A box standing on the level {@code on}. */
    Scene box(double cx, double cz, double thetaDeg, double a, double b, double on, double height) {
        return add(new Solid(cx, cz, thetaDeg, a, b, on, on + height));
    }

    static Pose lookAt(double[] eye, double[] target) {
        double fx = target[0] - eye[0], fy = target[1] - eye[1], fz = target[2] - eye[2];
        double fl = Math.sqrt(fx * fx + fy * fy + fz * fz);
        fx /= fl;
        fy /= fl;
        fz /= fl;
        // right = forward × up(0, 1, 0)
        double rx = -fz, ry = 0, rz = fx;
        double rl = Math.sqrt(rx * rx + rz * rz);
        rx /= rl;
        rz /= rl;
        // up of the camera = right × forward
        double ux = ry * fz - rz * fy, uy = rz * fx - rx * fz, uz = rx * fy - ry * fx;
        Pose p = new Pose();
        p.r[0] = rx; p.r[1] = ux; p.r[2] = -fx;
        p.r[3] = ry; p.r[4] = uy; p.r[5] = -fy;
        p.r[6] = rz; p.r[7] = uz; p.r[8] = -fz;
        p.t[0] = eye[0]; p.t[1] = eye[1]; p.t[2] = eye[2];
        return p;
    }

    /** A camera on a circle around (cx, cz): {@code azimuthDeg} around, {@code distance} away on the ground, {@code height} up, looking at {@code target}. */
    static double[] eye(double cx, double cz, double azimuthDeg, double distance, double height) {
        double az = Math.toRadians(azimuthDeg);
        return new double[] {cx + distance * Math.cos(az), height, cz + distance * Math.sin(az)};
    }

    static Intrinsics camera(int w, int h, double hfovDeg) {
        double f = w / 2.0 / Math.tan(Math.toRadians(hfovDeg) / 2);
        return new Intrinsics(f, f, w / 2.0, h / 2.0, w, h);
    }

    /** The distance along a ray to what it hits first; NaN when it hits nothing. */
    double cast(double[] o, double[] d) {
        double best = Double.NaN;
        if (floor && d[1] < -1e-9) {
            best = (floorY - o[1]) / d[1];
        }
        for (Solid s : solids) {
            double c = Math.cos(s.theta), sn = Math.sin(s.theta);
            double ox = (o[0] - s.cx) * c + (o[2] - s.cz) * sn, oz = -(o[0] - s.cx) * sn + (o[2] - s.cz) * c;
            double dx = d[0] * c + d[2] * sn, dz = -d[0] * sn + d[2] * c;
            double[] lo = {-s.a / 2, s.y0, -s.b / 2}, hi = {s.a / 2, s.y1, s.b / 2};
            double[] ro = {ox, o[1], oz}, rd = {dx, d[1], dz};
            double t0 = 1e-6, t1 = Double.MAX_VALUE;
            boolean hit = true;
            for (int k = 0; k < 3 && hit; k++) {
                if (Math.abs(rd[k]) < 1e-12) {
                    hit = ro[k] >= lo[k] && ro[k] <= hi[k];
                } else {
                    double a = (lo[k] - ro[k]) / rd[k], b = (hi[k] - ro[k]) / rd[k];
                    t0 = Math.max(t0, Math.min(a, b));
                    t1 = Math.min(t1, Math.max(a, b));
                    hit = t0 <= t1;
                }
            }
            if (hit && (Double.isNaN(best) || t0 < best)) {
                best = t0;
            }
        }
        return best;
    }

    DepthFrame render(double[] eye, double[] target, int w, int h, double hfovDeg) {
        return render(lookAt(eye, target), camera(w, h, hfovDeg), true);
    }

    DepthFrame render(Pose pose, Intrinsics in, boolean withConfidence) {
        int w = in.width, h = in.height;
        float[] depth = new float[w * h];
        byte[] conf = withConfidence ? new byte[w * h] : null;
        double[] ray = new double[3], dir = new double[3];
        for (int v = 0; v < h; v++) {
            for (int u = 0; u < w; u++) {
                in.ray(u, v, ray);
                pose.rotate(ray, dir);
                double t = cast(pose.t, dir);          // the ray has −1 along the optical axis, so t is the depth
                if (Double.isNaN(t) || random.nextDouble() < dropout) {
                    continue;
                }
                depth[v * w + u] = (float) t;
            }
        }
        if (mixed > 0) {
            float[] clean = depth.clone();
            for (int v = 0; v < h; v++) {
                for (int u = 1; u < w; u++) {
                    float a = clean[v * w + u - 1], b = clean[v * w + u];
                    if (a > 0 && b > 0 && Math.abs(a - b) > 0.05 && random.nextDouble() < mixed) {
                        depth[v * w + u] = (float) (a + (b - a) * random.nextDouble());
                        if (conf != null) {
                            conf[v * w + u] = 1;       // marked: a sensor gives such pixels a low confidence
                        }
                    }
                }
            }
        }
        for (int i = 0; i < depth.length; i++) {
            if (depth[i] > 0) {
                double d = depth[i];
                depth[i] = (float) (d + random.nextGaussian() * (noiseBase + noiseQuad * d * d));
                if (conf != null) {
                    conf[i] = conf[i] == 1 ? (byte) 40 : (byte) 255;
                }
            }
        }
        return new DepthFrame(w, h, depth, conf, in, pose);
    }

    PointCloud cloud(double[] eye, double[] target, int w, int h, double hfovDeg) {
        PointCloud c = new PointCloud(w * h);
        c.fromDepth(render(eye, target, w, h, hfovDeg), w * h, 0.3, 6);
        return c;
    }
}
