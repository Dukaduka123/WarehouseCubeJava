package com.warehousecube.scan.measure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

class ManualBoxTest {
    /** The corners of a drawn box, and rays to them from a camera. */
    private static double[] corner(double cx, double cz, double thetaDeg, double a, double b, double y, int su, int sv) {
        double t = Math.toRadians(thetaDeg);
        double u = su * a / 2, v = sv * b / 2;
        return new double[] {cx + u * Math.cos(t) - v * Math.sin(t), y, cz + u * Math.sin(t) + v * Math.cos(t)};
    }

    private static double[] ray(double[] from, double[] to) {
        return new double[] {to[0] - from[0], to[1] - from[1], to[2] - from[2]};
    }

    @Test
    void threeBaseCornersAndOneTopCorner() {
        for (int turn = -80; turn <= 80; turn += 20) {
            for (int order = 0; order < 2; order++) {
                double[] p0 = corner(0.3, -0.2, turn, 0.622, 0.462, 0.1, 1, -1);
                double[] p1 = corner(0.3, -0.2, turn, 0.622, 0.462, 0.1, 1, 1);
                double[] p2 = corner(0.3, -0.2, turn, 0.622, 0.462, 0.1, -1, 1);
                ManualBox.Result base = order == 0 ? ManualBox.base(p0, p1, p2) : ManualBox.base(p2, p1, p0);
                assertNull(base.refusal);
                double[] eye = {1.5, 0.9, 1.2};
                double[] top = corner(0.3, -0.2, turn, 0.622, 0.462, 0.1 + 0.406, 1, 1);
                ManualBox.Result r = ManualBox.height(base.estimate, eye, ray(eye, top));
                assertNull(r.refusal);
                Measurement m = ManualBox.measurement(r.estimate);
                assertEquals(0.622, m.length, 1e-9);
                assertEquals(0.462, m.width, 1e-9);
                assertEquals(0.406, m.height, 1e-9);
                assertEquals(Measurement.Quality.MANUAL, m.quality);
                assertEquals(0.3, r.estimate.cx, 1e-9);
                assertEquals(-0.2, r.estimate.cz, 1e-9);
                // the drawn corners are the tapped ones
                double[] c = r.estimate.corners();
                double nearest = Double.MAX_VALUE;
                for (int i = 0; i < 4; i++) {
                    nearest = Math.min(nearest, Math.hypot(c[3 * i] - p0[0], c[3 * i + 2] - p0[2]));
                }
                assertEquals(0, nearest, 1e-9);
            }
        }
    }

    @Test
    void tapsThatAreALittleOffStillGiveABox() {
        double[] p0 = {0.502, 0.004, 0.003}, p1 = {0, -0.003, 0}, p2 = {0.004, 0.002, 0.398};
        ManualBox.Result base = ManualBox.base(p0, p1, p2);
        assertNotNull(base.estimate);
        assertEquals(0.5, Math.max(base.estimate.a, base.estimate.b), 0.006);
        assertEquals(0.4, Math.min(base.estimate.a, base.estimate.b), 0.006);
    }

    @Test
    void refusals() {
        double[] o = {0, 0, 0};
        assertEquals(ManualBox.Refusal.CORNERS_TOO_CLOSE, ManualBox.base(new double[] {0.005, 0, 0}, o, new double[] {0, 0, 0.4}).refusal);
        assertEquals(ManualBox.Refusal.NOT_LEVEL, ManualBox.base(new double[] {0.5, 0.2, 0}, o, new double[] {0, 0, 0.4}).refusal);
        assertEquals(ManualBox.Refusal.NOT_SQUARE, ManualBox.base(new double[] {0.5, 0, 0}, o, new double[] {0.2, 0, 0.4}).refusal);
        BoxEstimate base = ManualBox.base(new double[] {0.5, 0, 0}, o, new double[] {0, 0, 0.4}).estimate;
        double[] eye = {1.5, 1.0, 1.5};
        assertEquals(ManualBox.Refusal.TOP_NOT_ABOVE, ManualBox.height(base, eye, ray(eye, new double[] {0.25, 0.3, 0})).refusal);
        assertEquals(ManualBox.Refusal.NO_HEIGHT, ManualBox.height(base, eye, ray(eye, new double[] {0.5, 0.0, 0.4})).refusal);
        double[] above = {0.5, 2.0, 0.45};
        assertEquals(ManualBox.Refusal.TOO_STEEP, ManualBox.height(base, above, ray(above, new double[] {0.5, 0.3, 0.4})).refusal);
    }
}
