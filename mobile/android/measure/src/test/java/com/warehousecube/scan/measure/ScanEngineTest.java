package com.warehousecube.scan.measure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Whole scans of drawn boxes: many frames from a camera that moves, through the engine and the tracker. */
class ScanEngineTest {
    static final int W = 160, H = 120;
    static final Intrinsics CAMERA = Scene.camera(W, H, 65);

    /** A sensor like a phone's: noise that grows with distance, holes, mixed pixels at jumps. */
    static Scene noisy(Scene s, long seed) {
        s.noiseBase = 0.002;
        s.noiseQuad = 0.003;
        s.dropout = 0.03;
        s.mixed = 0.5;
        s.random = new java.util.Random(seed);
        return s;
    }

    /** Walk the camera around (cx, cz) from one azimuth to another, 30 frames a second, looking at {@code target}. */
    static void walk(ScanEngine engine, Scene scene, double[] target, double fromAz, double toAz, double distance, double height, int frames, double t0) {
        for (int i = 0; i < frames; i++) {
            double az = fromAz + (toAz - fromAz) * i / Math.max(1, frames - 1);
            // a hand is never still: a little sway
            double[] eye = Scene.eye(target[0], target[2], az, distance + 0.02 * Math.sin(i * 0.7), height + 0.015 * Math.cos(i * 0.5));
            Pose pose = Scene.lookAt(eye, target);
            DepthFrame f = scene.render(pose, CAMERA, true);
            PointCloud c = new PointCloud(W * H);
            c.fromDepth(f, W * H, 0.3, 5);
            engine.frame(c, CAMERA, pose, t0 + i / 30.0, new FrameInfo(), null);
        }
    }

    static void assertSize(Measurement m, double l, double w, double h, double tol) {
        assertNotNull(m, "a size");
        assertEquals(l, m.length, tol, "length");
        assertEquals(w, m.width, tol, "width");
        assertEquals(h, m.height, tol, "height");
    }

    @Test
    void aScanAroundACornerBecomesStable() {
        Scene scene = noisy(new Scene().box(0, 0, 25, 0.622, 0.462, 0, 0.406), 1);   // 24.5 × 18.2 × 16.0 in
        ScanEngine engine = new ScanEngine();
        assertEquals(ScanTracker.State.SEARCHING, engine.tracker.state());
        walk(engine, scene, new double[] {0, 0.406, 0}, 30, 75, 1.0, 1.2, 60, 0);
        assertEquals(ScanTracker.State.STABLE, engine.tracker.state());
        assertEquals(Hint.DONE, engine.tracker.hint());
        assertEquals(1.0, engine.tracker.progress(), 1e-9);
        Measurement m = engine.tracker.measurement();
        // half an inch is 12.7 mm
        assertSize(m, 0.622, 0.462, 0.406, 0.0127);
        assertNotEquals(Measurement.Quality.LOW, m.quality);
        assertTrue(m.worstSpread() < 0.03);
        BoxEstimate box = engine.tracker.box();
        assertEquals(0, box.cx, 0.01);
        assertEquals(0, box.cz, 0.01);
    }

    @Test
    void halfAnInchOverManyBoxesAndSensorsInTheDrawnWorld() {
        double[][] boxes = {{0.30, 0.20, 0.15}, {0.45, 0.35, 0.30}, {0.61, 0.46, 0.41}, {0.80, 0.60, 0.50}, {0.40, 0.40, 0.60}, {1.00, 0.50, 0.25}};
        double worst = 0;
        int n = 0;
        for (double[] b : boxes) {
            for (int seed = 0; seed < 3; seed++) {
                Scene scene = noisy(new Scene().box(0.2, -0.1, 17 * seed + 5, b[0], b[1], 0, b[2]), 10 + seed);
                ScanEngine engine = new ScanEngine();
                double d = 0.7 + Math.max(b[0], b[1]) * 0.8;
                walk(engine, scene, new double[] {0.2, b[2], -0.1}, 20 + 90 * seed, 80 + 90 * seed, d, b[2] + 0.8, 75, 0);
                Measurement m = engine.tracker.measurement();
                assertNotNull(m, "box " + b[0] + " seed " + seed + ": " + engine.tracker.hint());
                assertEquals(ScanTracker.State.STABLE, engine.tracker.state(), "box " + b[0] + " seed " + seed + ": " + engine.tracker.hint());
                double l = Math.max(b[0], b[1]), w = Math.min(b[0], b[1]);
                worst = Math.max(worst, Math.max(Math.abs(m.length - l), Math.max(Math.abs(m.width - w), Math.abs(m.height - b[2]))));
                n++;
            }
        }
        assertEquals(18, n);
        assertTrue(worst <= 0.0127, "worst error in the drawn world: " + worst + " m");
    }

    @Test
    void aFewLooksAreNotEnough() {
        Scene scene = noisy(new Scene().box(0, 0, 0, 0.5, 0.4, 0, 0.3), 2);
        ScanEngine engine = new ScanEngine();
        walk(engine, scene, new double[] {0, 0.3, 0}, 40, 42, 1.0, 1.1, 3, 0);
        assertEquals(ScanTracker.State.SCANNING, engine.tracker.state());
        assertNull(engine.tracker.measurement(), "no size is shown from three looks");
        assertTrue(engine.tracker.progress() < 0.9);
    }

    @Test
    void standingStillAsksToMoveAround() {
        Scene scene = noisy(new Scene().box(0, 0, 0, 0.5, 0.4, 0, 0.3), 3);
        ScanEngine engine = new ScanEngine();
        walk(engine, scene, new double[] {0, 0.3, 0}, 40, 41, 1.0, 1.1, 40, 0);
        assertEquals(ScanTracker.State.SCANNING, engine.tracker.state());
        assertEquals(Hint.AROUND, engine.tracker.hint());
        // confirmed like this the size is marked as of low quality
        assertEquals(Measurement.Quality.LOW, engine.tracker.measurement().quality);
    }

    @Test
    void looksWithAHiddenCornerAreLeftOut() {
        Scene scene = noisy(new Scene().box(0, 0, 0, 0.6, 0.4, 0, 0.3), 4);
        ScanEngine engine = new ScanEngine();
        walk(engine, scene, new double[] {0, 0.3, 0}, 30, 60, 1.0, 1.2, 40, 0);
        // a hand over a corner of the top for a few frames: a slab just above it
        Scene covered = noisy(new Scene().box(0, 0, 0, 0.6, 0.4, 0, 0.3).box(0.26, 0.16, 0, 0.14, 0.12, 0.33, 0.02), 5);
        walk(engine, covered, new double[] {0, 0.3, 0}, 60, 64, 1.0, 1.2, 6, 40 / 30.0);
        walk(engine, scene, new double[] {0, 0.3, 0}, 64, 80, 1.0, 1.2, 20, 46 / 30.0);
        assertEquals(ScanTracker.State.STABLE, engine.tracker.state());
        assertSize(engine.tracker.measurement(), 0.6, 0.4, 0.3, 0.0127);
    }

    @Test
    void aTapChoosesAmongSeveralBoxes() {
        // two boxes side by side; the camera looks between them
        Scene scene = noisy(new Scene().box(-0.4, 0, 0, 0.5, 0.4, 0, 0.3).box(0.4, 0, 10, 0.35, 0.25, 0, 0.45), 6);
        ScanEngine engine = new ScanEngine();
        double[] eye = {0, 1.5, 1.4};
        Pose pose = Scene.lookAt(eye, new double[] {0, 0.3, 0});
        // where the middle of the right box's top is in the image
        double[] cam = new double[3], px = new double[2];
        pose.toCamera(new double[] {0.4, 0.45, 0}, cam);
        assertTrue(CAMERA.project(cam[0], cam[1], cam[2], px));
        engine.select(px[0] / W, px[1] / H);
        for (int i = 0; i < 50; i++) {
            double[] e = {0.3 * Math.sin(i * 0.1), 1.5, 1.4 + 0.1 * Math.cos(i * 0.1)};
            Pose p = Scene.lookAt(e, new double[] {0, 0.3, 0});
            PointCloud c = new PointCloud(W * H);
            c.fromDepth(scene.render(p, CAMERA, true), W * H, 0.3, 5);
            engine.frame(c, CAMERA, p, i / 30.0, new FrameInfo(), null);
        }
        Measurement m = engine.tracker.measurement();
        assertSize(m, 0.35, 0.25, 0.45, 0.0127);
        assertEquals(0.4, engine.tracker.box().cx, 0.02);
        // a tap on the other one starts again with that one
        pose.toCamera(new double[] {-0.4, 0.3, 0}, cam);
        CAMERA.project(cam[0], cam[1], cam[2], px);
        engine.select(px[0] / W, px[1] / H);
        for (int i = 0; i < 50; i++) {
            double[] e = {0.3 * Math.sin(i * 0.1), 1.5, 1.4 + 0.1 * Math.cos(i * 0.1)};
            Pose p = Scene.lookAt(e, new double[] {0, 0.3, 0});
            PointCloud c = new PointCloud(W * H);
            c.fromDepth(scene.render(p, CAMERA, true), W * H, 0.3, 5);
            engine.frame(c, CAMERA, p, 2 + i / 30.0, new FrameInfo(), null);
        }
        assertSize(engine.tracker.measurement(), 0.5, 0.4, 0.3, 0.0127);
        assertEquals(-0.4, engine.tracker.box().cx, 0.02);
    }

    @Test
    void lostTrackingIsUnreliableAndGivesNoSize() {
        Scene scene = noisy(new Scene().box(0, 0, 0, 0.5, 0.4, 0, 0.3), 7);
        ScanEngine engine = new ScanEngine();
        walk(engine, scene, new double[] {0, 0.3, 0}, 30, 70, 1.0, 1.2, 50, 0);
        assertNotNull(engine.tracker.measurement());
        FrameInfo lost = new FrameInfo();
        lost.tracking = false;
        lost.trouble = FrameInfo.Trouble.DARK;
        engine.frame(null, CAMERA, new Pose(), 3, lost, null);
        assertEquals(ScanTracker.State.UNRELIABLE, engine.tracker.state());
        assertEquals(Hint.LIGHT, engine.tracker.hint());
        assertNull(engine.tracker.measurement());
        // tracking comes back: the looks are still there
        walk(engine, scene, new double[] {0, 0.3, 0}, 70, 75, 1.0, 1.2, 5, 4);
        assertEquals(ScanTracker.State.STABLE, engine.tracker.state());
    }

    @Test
    void framesTakenWhileThePhoneIsSwungAreNotUsed() {
        Scene scene = new Scene().box(0, 0, 0, 0.5, 0.4, 0, 0.3);
        ScanEngine engine = new ScanEngine();
        // 300° in one second
        walk(engine, scene, new double[] {0, 0.3, 0}, 0, 300, 1.0, 1.2, 30, 0);
        assertTrue(engine.tracker.looks() <= 1, "looks: " + engine.tracker.looks());
        assertEquals(Hint.SLOWER, engine.tracker.hint());
    }

    @Test
    void hintsForWhatIsInTheWay() {
        ScanEngine engine = new ScanEngine();
        // only floor
        walk(engine, new Scene(), new double[] {0, 0, 0}, 0, 5, 1.0, 1.2, 6, 0);
        assertEquals(ScanTracker.State.SEARCHING, engine.tracker.state());
        assertNotNull(engine.tracker.hint());
        // a box that runs out of the image
        engine.reset();
        walk(engine, new Scene().box(0, 0, 0, 1.2, 0.8, 0, 0.5), new double[] {0, 0.5, 0}, 45, 47, 0.5, 1.0, 6, 0);
        assertEquals(Hint.FARTHER, engine.tracker.hint());
        // darkness reported by the session
        FrameInfo dark = new FrameInfo();
        dark.light = 0.03;
        engine.tracker.look(null, dark);
        assertEquals(Hint.LIGHT, engine.tracker.hint());
    }

    @Test
    void aBoxSeenOnlyFromAboveAsksForItsSides() {
        Scene scene = noisy(new Scene().box(0, 0, 0, 0.5, 0.4, 0, 0.3), 8);
        ScanEngine engine = new ScanEngine();
        for (int i = 0; i < 30; i++) {
            double[] eye = {0.02 * Math.sin(i * 0.1), 1.5, 0.12 + 0.02 * Math.cos(i * 0.1)};
            Pose pose = Scene.lookAt(eye, new double[] {0, 0.3, 0});
            PointCloud c = new PointCloud(W * H);
            c.fromDepth(scene.render(pose, CAMERA, true), W * H, 0.3, 5);
            engine.frame(c, CAMERA, pose, i / 30.0, new FrameInfo(), null);
        }
        assertEquals(ScanTracker.State.SCANNING, engine.tracker.state());
        assertEquals(Hint.TOP_AND_SIDES, engine.tracker.hint());
    }

    @Test
    void aBoxOnAPalletAmongOtherFreight() {
        Scene scene = noisy(new Scene().box(0, 0, 0, 1.2, 1.0, 0, 0.144).box(0.05, 0.1, 8, 0.55, 0.38, 0.144, 0.33)
                .box(1.1, -0.2, 0, 0.6, 0.6, 0, 0.9).box(-0.2, -1.2, 30, 0.8, 0.5, 0, 0.5), 9);
        ScanEngine engine = new ScanEngine();
        walk(engine, scene, new double[] {0.05, 0.474, 0.1}, 40, 110, 1.2, 1.5, 70, 0);
        assertEquals(ScanTracker.State.STABLE, engine.tracker.state(), engine.tracker.hint().text);
        assertSize(engine.tracker.measurement(), 0.55, 0.38, 0.33, 0.0127);
    }

    @Test
    void featurePointsOnlyForAPhoneWithoutDepth() {
        // points scattered on the surfaces, as a session without a depth image gathers them
        java.util.Random rnd = new java.util.Random(11);
        SparseMap map = new SparseMap(20000);
        int n = 0;
        int[] ids = new int[6000];
        float[] pts = new float[4 * 6000];
        double a = 0.6, b = 0.4, h = 0.35;
        for (int i = 0; i < 2500; i++, n++) {              // the top
            put(pts, ids, n, (rnd.nextDouble() - 0.5) * a, h + rnd.nextGaussian() * 0.003, (rnd.nextDouble() - 0.5) * b);
        }
        for (int i = 0; i < 1500; i++, n++) {              // two faces
            boolean first = i % 2 == 0;
            put(pts, ids, n, first ? a / 2 + rnd.nextGaussian() * 0.003 : (rnd.nextDouble() - 0.5) * a, rnd.nextDouble() * h,
                    first ? (rnd.nextDouble() - 0.5) * b : b / 2 + rnd.nextGaussian() * 0.003);
        }
        for (int i = 0; i < 2000; i++, n++) {              // the floor around it
            double x = (rnd.nextDouble() - 0.5) * 2, z = (rnd.nextDouble() - 0.5) * 2;
            if (Math.abs(x) < a / 2 && Math.abs(z) < b / 2) {
                x += a;
            }
            put(pts, ids, n, x, rnd.nextGaussian() * 0.003, z);
        }
        map.update(ids, pts, n);
        map.update(ids, pts, n);                           // seen again: still each point once
        assertEquals(n, map.size());
        ScanEngine engine = new ScanEngine();
        PointCloud c = new PointCloud(n);
        for (int i = 0; i < 40; i++) {
            double[] eye = Scene.eye(0, 0, 20 + i, 1.0, 1.2);
            Pose pose = Scene.lookAt(eye, new double[] {0, h, 0});
            map.fill(c, eye, 0.2);
            engine.frame(c, CAMERA, pose, i / 30.0, new FrameInfo(), null);
        }
        Measurement m = engine.tracker.measurement();
        assertSize(m, 0.6, 0.4, 0.35, 0.03);
    }

    private static void put(float[] pts, int[] ids, int i, double x, double y, double z) {
        ids[i] = i + 1;
        pts[4 * i] = (float) x;
        pts[4 * i + 1] = (float) y;
        pts[4 * i + 2] = (float) z;
        pts[4 * i + 3] = 0.8f;
    }
}
