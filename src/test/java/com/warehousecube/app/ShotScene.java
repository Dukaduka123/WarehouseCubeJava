package com.warehousecube.app;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * A drawn photo of a box standing on a floor, taken from a corner by a camera at a known height
 * with the view of a phone's main camera (26 mm as a 35 mm equivalent, 4:3). The size of the box
 * and where its corners are in the photo are known exactly. Millimetres; z is up, the floor is z = 0.
 */
final class ShotScene {
    double length = 1219, width = 1016, height = 1270;        // a pallet of 48 x 40 x 50 in
    /** The camera: its height, how far it is from the middle of the box along the floor, from which side, and how it is rolled. */
    double camera = 1600, distance = 2600, around = 40, roll = 0;
    /** How far below (+) or above the middle of the box the camera aims, degrees. */
    double aim = 0;
    double focal35 = 26;
    int w = 1600, h = 1200;
    int[] box = {176, 140, 96};
    int[] floor = {120, 122, 126};
    /** Other boxes: beside it, and behind it so that they show over its edges. */
    boolean beside = false, behind = false;
    /** Joints and stains on the floor. */
    boolean texture = false;
    double blur = 0.8, noise = 2, light = 0.1;
    float jpeg = 0.85f;
    long seed = 1;

    private double[] eye, right, up, forward;
    private final List<double[]> boxes = new ArrayList<>();

    double focalPx() {
        return Cuboid.focalPx(focal35, w, h);
    }

    private void setUp() {
        double a = Math.toRadians(around);
        double mx = length / 2, my = width / 2;
        eye = new double[] {mx - distance * Math.cos(a), my - distance * Math.sin(a), camera};
        double[] target = {mx, my, height * 0.45};
        double[] d = {target[0] - eye[0], target[1] - eye[1], target[2] - eye[2]};
        double flat = Math.hypot(d[0], d[1]);
        double pitch = Math.atan2(d[2], flat) - Math.toRadians(aim);
        forward = new double[] {d[0] / flat * Math.cos(pitch), d[1] / flat * Math.cos(pitch), Math.sin(pitch)};
        right = unit(cross(forward, new double[] {0, 0, 1}));
        up = cross(right, forward);
        double cr = Math.cos(Math.toRadians(roll)), sr = Math.sin(Math.toRadians(roll));
        double[] r2 = {right[0] * cr + up[0] * sr, right[1] * cr + up[1] * sr, right[2] * cr + up[2] * sr};
        up = new double[] {up[0] * cr - right[0] * sr, up[1] * cr - right[1] * sr, up[2] * cr - right[2] * sr};
        right = r2;
        boxes.clear();
        boxes.add(new double[] {0, 0, 0, length, width, height, box[0], box[1], box[2]});
        if (beside) {
            boxes.add(new double[] {length + 900, -1500, 0, length + 1500, -900, 500, 150, 118, 84});
            boxes.add(new double[] {-1900, width + 700, 0, -1300, width + 1500, 900, 90, 110, 150});
        }
        if (behind) {
            boxes.add(new double[] {length + 300, width * 0.3, 0, length + 1300, width + 1100, height * 1.25, 186, 150, 104});
        }
    }

    /** Where a point is in the photo. */
    double[] photoOf(double x, double y, double z) {
        setUp();
        double[] d = {x - eye[0], y - eye[1], z - eye[2]};
        double zc = dot(d, forward);
        return new double[] {w / 2.0 + focalPx() * dot(d, right) / zc - 0.5, h / 2.0 - focalPx() * dot(d, up) / zc - 0.5};
    }

    /**
     * The seven corners as {@link Cuboid} names them, and what is true: {corners, {length towards b2, width towards b1, height}}.
     */
    double[][][] truth() {
        setUp();
        double[][] base = {{0, 0}, {length, 0}, {length, width}, {0, width}};
        int near = 0;
        for (int i = 1; i < 4; i++) {
            near = Math.hypot(base[i][0] - eye[0], base[i][1] - eye[1]) < Math.hypot(base[near][0] - eye[0], base[near][1] - eye[1]) ? i : near;
        }
        int one = (near + 1) % 4, other = (near + 3) % 4, far = (near + 2) % 4;
        boolean oneRight = photoOf(base[one][0], base[one][1], 0)[0] > photoOf(base[other][0], base[other][1], 0)[0];
        int b2 = oneRight ? one : other, b1 = oneRight ? other : one;
        double[][] c = new double[7][];
        int[] order = {near, b1, b2};
        for (int i = 0; i < 3; i++) {
            c[i] = photoOf(base[order[i]][0], base[order[i]][1], 0);
            c[3 + i] = photoOf(base[order[i]][0], base[order[i]][1], height);
        }
        c[6] = photoOf(base[far][0], base[far][1], height);
        double toB2 = Math.hypot(base[b2][0] - base[near][0], base[b2][1] - base[near][1]);
        double toB1 = Math.hypot(base[b1][0] - base[near][0], base[b1][1] - base[near][1]);
        return new double[][][] {c, {{toB2, toB1, height}}};
    }

    BufferedImage render() {
        setUp();
        double fpx = focalPx();
        float[][] rgb = new float[3][w * h];
        double[] color = new double[3];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                double r = 0, g = 0, b = 0;
                for (int s = 0; s < 4; s++) {
                    double px = x + (s % 2 + 0.5) / 2 - w / 2.0;
                    double py = h / 2.0 - (y + (s / 2 + 0.5) / 2);
                    double[] d = {forward[0] * fpx + right[0] * px + up[0] * py, forward[1] * fpx + right[1] * px + up[1] * py,
                        forward[2] * fpx + right[2] * px + up[2] * py};
                    ray(d, color);
                    r += color[0];
                    g += color[1];
                    b += color[2];
                }
                rgb[0][y * w + x] = (float) (r / 4);
                rgb[1][y * w + x] = (float) (g / 4);
                rgb[2][y * w + x] = (float) (b / 4);
            }
        }
        Random random = new Random(seed);
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        for (int c = 0; c < 3; c++) {
            rgb[c] = blurred(rgb[c], w, h, blur);
        }
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                double shade = 1 + light * ((double) x / w - 0.5) * 2 - light * 0.5 * ((double) y / h - 0.5);
                int p = 0;
                for (int c = 0; c < 3; c++) {
                    double v = rgb[c][y * w + x] * shade + random.nextGaussian() * noise;
                    p = (p << 8) | (int) Math.max(0, Math.min(255, Math.round(v)));
                }
                out.setRGB(x, y, p);
            }
        }
        return out;
    }

    byte[] photo() {
        return MeasureScene.jpeg(render(), jpeg);
    }

    private void ray(double[] d, double[] color) {
        double best = Double.MAX_VALUE;
        int hit = -1, hitAxis = 0;
        for (int i = 0; i < boxes.size(); i++) {
            double[] b = boxes.get(i);
            double t0 = 0, t1 = Double.MAX_VALUE;
            int axis = -1;
            boolean miss = false;
            for (int a = 0; a < 3 && !miss; a++) {
                if (Math.abs(d[a]) < 1e-12) {
                    miss = eye[a] < b[a] || eye[a] > b[a + 3];
                    continue;
                }
                double ta = (b[a] - eye[a]) / d[a], tb = (b[a + 3] - eye[a]) / d[a];
                double near = Math.min(ta, tb), far = Math.max(ta, tb);
                if (near > t0) {
                    t0 = near;
                    axis = a;
                }
                t1 = Math.min(t1, far);
                miss = t0 > t1;
            }
            if (!miss && axis >= 0 && t0 < best) {
                best = t0;
                hit = i;
                hitAxis = axis;
            }
        }
        if (hit >= 0) {
            double[] b = boxes.get(hit);
            double shade = hitAxis == 2 ? 1.0 : hitAxis == 1 ? 0.84 : 0.68;
            color[0] = b[6] * shade;
            color[1] = b[7] * shade;
            color[2] = b[8] * shade;
            return;
        }
        if (d[2] < -1e-9) {
            double t = -eye[2] / d[2];
            double fx = eye[0] + t * d[0], fy = eye[1] + t * d[1];
            double k = 1;
            if (texture) {
                double jx = Math.abs(((fx % 1500) + 1500) % 1500 - 750), jy = Math.abs(((fy % 1500) + 1500) % 1500 - 750);
                k = jx > 742 || jy > 742 ? 0.7 : 1;
                k *= 0.9 + 0.1 * Math.sin(fx / 310) * Math.cos(fy / 270);      // worn patches
            }
            // the box keeps some light off the floor right beside it
            double near = Math.max(Math.max(-fx, fx - length), Math.max(-fy, fy - width));
            if (near > 0 && near < 120) {
                k *= 0.8 + 0.2 * near / 120;
            }
            color[0] = floor[0] * k;
            color[1] = floor[1] * k;
            color[2] = floor[2] * k;
        } else {
            color[0] = 205;
            color[1] = 207;
            color[2] = 210;
        }
    }

    private static float[] blurred(float[] v, int w, int h, double sigma) {
        if (sigma <= 0) {
            return v;
        }
        int r = (int) Math.ceil(sigma * 3);
        double[] k = new double[2 * r + 1];
        double sum = 0;
        for (int i = -r; i <= r; i++) {
            k[i + r] = Math.exp(-i * i / (2 * sigma * sigma));
            sum += k[i + r];
        }
        float[] t = new float[w * h], out = new float[w * h];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                double s = 0;
                for (int i = -r; i <= r; i++) {
                    s += v[y * w + Math.max(0, Math.min(w - 1, x + i))] * k[i + r];
                }
                t[y * w + x] = (float) (s / sum);
            }
        }
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                double s = 0;
                for (int i = -r; i <= r; i++) {
                    s += t[Math.max(0, Math.min(h - 1, y + i)) * w + x] * k[i + r];
                }
                out[y * w + x] = (float) (s / sum);
            }
        }
        return out;
    }

    private static double dot(double[] a, double[] b) {
        return a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
    }

    private static double[] cross(double[] a, double[] b) {
        return new double[] {a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]};
    }

    private static double[] unit(double[] a) {
        double n = Math.sqrt(dot(a, a));
        return new double[] {a[0] / n, a[1] / n, a[2] / n};
    }
}
