package com.warehousecube.scan.measure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** One look at a drawn box: what the detector finds, against what was drawn. */
class BoxDetectorTest {
    private final BoxDetector detector = new BoxDetector();

    private static double[] sides(BoxEstimate e) {
        return new double[] {Math.max(e.a, e.b), Math.min(e.a, e.b), e.height()};
    }

    private BoxDetector.Result look(Scene scene, double[] eye, double[] target, int w, int h) {
        PointCloud c = scene.cloud(eye, target, w, h, 65);
        double[] seed = BoxDetector.seedOnRay(c, eye, new double[] {target[0] - eye[0], target[1] - eye[1], target[2] - eye[2]}, 0.03);
        assertNotNull(seed, "a point where the camera aims");
        return detector.detect(c, seed, null);
    }

    private static void assertSides(BoxEstimate e, double l, double w, double h, double tol) {
        assertNotNull(e, "a box is found");
        double[] s = sides(e);
        assertEquals(l, s[0], tol, "length");
        assertEquals(w, s[1], tol, "width");
        assertEquals(h, s[2], tol, "height");
    }

    @Test
    void aBoxOnTheFloorSeenFromACorner() {
        Scene scene = new Scene().box(0, 0, 20, 0.60, 0.40, 0, 0.30);
        BoxDetector.Result r = look(scene, Scene.eye(0, 0, 50, 1.0, 1.1), new double[] {0, 0.30, 0}, 320, 240);
        assertNull(r.failure);
        assertSides(r.estimate, 0.60, 0.40, 0.30, 0.008);
        assertEquals(2, r.estimate.sidesSeen);
        assertTrue(r.estimate.supportSeen);
        assertEquals(0, r.estimate.cx, 0.006);
        assertEquals(0, r.estimate.cz, 0.006);
    }

    @Test
    void theSizeOfTheDepthImageOfMostPhones() {
        // 160 × 120: samples about 9 mm apart on the box at this distance
        Scene scene = new Scene().box(0.1, -0.2, 35, 0.50, 0.35, 0, 0.40);
        BoxDetector.Result r = look(scene, Scene.eye(0.1, -0.2, 200, 0.9, 1.2), new double[] {0.1, 0.40, -0.2}, 160, 120);
        assertNull(r.failure);
        assertSides(r.estimate, 0.50, 0.35, 0.40, 0.012);
    }

    @Test
    void everyTurnOfTheBoxAndEverySideOfIt() {
        double worst = 0;
        for (int turn = 0; turn < 90; turn += 15) {
            for (int az = 10; az < 360; az += 50) {
                Scene scene = new Scene().box(0, 0, turn, 0.61, 0.46, 0, 0.41);
                BoxDetector.Result r = look(scene, Scene.eye(0, 0, az, 1.1, 1.25), new double[] {0, 0.41, 0}, 240, 180);
                assertNull(r.failure, "turn " + turn + ", from " + az);
                double[] s = sides(r.estimate);
                worst = Math.max(worst, Math.max(Math.abs(s[0] - 0.61), Math.max(Math.abs(s[1] - 0.46), Math.abs(s[2] - 0.41))));
            }
        }
        assertTrue(worst < 0.012, "worst error " + worst);
    }

    @Test
    void depthWithNoiseAndHoles() {
        Scene scene = new Scene().box(0, 0, 10, 0.60, 0.40, 0, 0.30);
        scene.noiseBase = 0.002;
        scene.noiseQuad = 0.002;
        scene.dropout = 0.05;
        scene.mixed = 0.5;
        BoxDetector.Result r = look(scene, Scene.eye(0, 0, 40, 1.0, 1.2), new double[] {0, 0.30, 0}, 240, 180);
        assertNull(r.failure);
        assertSides(r.estimate, 0.60, 0.40, 0.30, 0.02);
    }

    @Test
    void aBoxOnAPalletIsMeasuredWithoutThePallet() {
        // a pallet 1.2 × 1.0 × 0.144 with a box on its deck
        Scene scene = new Scene().box(0, 0, 0, 1.2, 1.0, 0, 0.144).box(0.1, 0.05, 0, 0.60, 0.40, 0.144, 0.35);
        BoxDetector.Result r = look(scene, Scene.eye(0.1, 0.05, 60, 1.2, 1.4), new double[] {0.1, 0.494, 0.05}, 320, 240);
        assertNull(r.failure);
        assertSides(r.estimate, 0.60, 0.40, 0.35, 0.01);
        assertEquals(0.144, r.estimate.supportY, 0.008);
    }

    @Test
    void aBoxOnATable() {
        Scene scene = new Scene().box(0, 0, 0, 1.6, 0.8, 0.70, 0.03).box(0, 0, 25, 0.40, 0.30, 0.73, 0.25);
        BoxDetector.Result r = look(scene, Scene.eye(0, 0, 100, 0.8, 1.6), new double[] {0, 0.98, 0}, 320, 240);
        assertNull(r.failure);
        assertSides(r.estimate, 0.40, 0.30, 0.25, 0.01);
        assertEquals(0.73, r.estimate.supportY, 0.008);
    }

    @Test
    void neighbouringBoxesAreLeftOut() {
        // a lower box 4 cm beside it, a higher one behind it, a box of the same height 6 cm away
        Scene scene = new Scene().box(0, 0, 0, 0.50, 0.40, 0, 0.30)
                .box(0.52, 0, 0, 0.46, 0.40, 0, 0.22)
                .box(0, -0.55, 0, 0.60, 0.50, 0, 0.60)
                .box(-0.56, 0, 0, 0.50, 0.40, 0, 0.30);
        BoxDetector.Result r = look(scene, Scene.eye(0, 0, 70, 1.0, 1.3), new double[] {0, 0.30, 0}, 320, 240);
        assertNull(r.failure);
        assertSides(r.estimate, 0.50, 0.40, 0.30, 0.012);
    }

    @Test
    void aBoxThatRunsOutOfTheImageIsRefused() {
        Scene scene = new Scene().box(0, 0, 0, 1.2, 0.8, 0, 0.5);
        BoxDetector.Result r = look(scene, Scene.eye(0, 0, 45, 0.5, 1.0), new double[] {0, 0.5, 0}, 160, 120);
        assertEquals(BoxDetector.Failure.CUT_OFF, r.failure);
    }

    @Test
    void theFloorAloneIsNoBox() {
        Scene scene = new Scene();
        BoxDetector.Result r = look(scene, new double[] {0, 1.2, 1.0}, new double[] {0, 0, 0}, 160, 120);
        assertNotNull(r.failure);
        assertNull(r.estimate);
    }

    @Test
    void aTopThatIsNotARectangleIsRefused() {
        // an L of two boxes of one height pushed together
        Scene scene = new Scene().box(0, 0, 0, 0.60, 0.30, 0, 0.30).box(-0.15, 0.30, 0, 0.30, 0.30, 0, 0.30);
        BoxDetector.Result r = look(scene, Scene.eye(0, 0.1, 80, 1.0, 1.4), new double[] {0, 0.30, 0}, 320, 240);
        assertEquals(BoxDetector.Failure.NOT_RECTANGULAR, r.failure);
    }

    @Test
    void aSmallAndALargeBox() {
        Scene small = new Scene().box(0, 0, 30, 0.15, 0.10, 0, 0.08);
        BoxDetector.Result r = look(small, Scene.eye(0, 0, 30, 0.35, 0.50), new double[] {0, 0.08, 0}, 320, 240);
        assertNull(r.failure);
        assertSides(r.estimate, 0.15, 0.10, 0.08, 0.006);
        Scene large = new Scene().box(0, 0, 5, 1.20, 1.00, 0, 1.00);
        r = look(large, Scene.eye(0, 0, 40, 2.0, 2.0), new double[] {0, 1.0, 0}, 320, 240);
        assertNull(r.failure);
        assertSides(r.estimate, 1.20, 1.00, 1.00, 0.02);
    }

    @Test
    void aimedAtTheSideOfTheBoxItIsStillThatBox() {
        Scene scene = new Scene().box(0, 0, 0, 0.60, 0.40, 0, 0.50);
        // the ray meets the upright face 20 cm above the floor
        double[] eye = {0, 0.9, 1.3};
        PointCloud c = scene.cloud(eye, new double[] {0, 0.35, 0}, 320, 240, 65);
        double[] seed = BoxDetector.seedOnRay(c, eye, new double[] {0, 0.2 - 0.9, 0.2 - 1.3}, 0.03);
        assertNotNull(seed);
        BoxDetector.Result r = detector.detect(c, seed, null);
        assertNull(r.failure);
        assertSides(r.estimate, 0.60, 0.40, 0.50, 0.01);
    }
}
