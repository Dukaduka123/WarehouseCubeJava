package com.warehousecube.scan.measure;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

/** Units, volumes, and the small mathematics under the measuring. */
class UnitsTest {
    @Test
    void lengthsInTheFourUnits() {
        assertEquals(24.5, LengthUnit.IN.fromMeters(0.6223), 1e-9);
        assertEquals(1.0, LengthUnit.FT.fromMeters(0.3048), 1e-12);
        assertEquals(62.23, LengthUnit.CM.fromMeters(0.6223), 1e-9);
        assertEquals(0.6223, LengthUnit.M.fromMeters(0.6223), 1e-12);
        for (LengthUnit u : LengthUnit.values()) {
            assertEquals(0.4321, u.toMeters(u.fromMeters(0.4321)), 1e-12);
            assertEquals(u, LengthUnit.of(u.sign));
        }
        assertEquals("24.5 in", LengthUnit.IN.format(0.6223));
        assertEquals("2.04 ft", LengthUnit.FT.format(0.6223));
        assertEquals("62.2 cm", LengthUnit.CM.format(0.6223));
        assertEquals("0.622 m", LengthUnit.M.format(0.6223));
        assertEquals(LengthUnit.IN, LengthUnit.of("furlong"));
    }

    @Test
    void theVolumeOfTheExampleBox() {
        // 24.5 × 18.2 × 16.0 in = 7,134.4 in³ = 4.13 ft³
        Measurement m = new Measurement(24.5 * 0.0254, 18.2 * 0.0254, 16.0 * 0.0254, Measurement.Quality.HIGH, null, 20);
        assertEquals(7134.4, LengthUnit.cubicInches(m.cubicMeters()), 1e-6);
        assertEquals(7134.4 / 1728, m.cubicFeet(), 1e-9);
        assertEquals(0.116912, m.cubicMeters(), 1e-6);
        assertEquals("4.13 ft\u00b3", LengthUnit.FT.formatVolume(m.cubicMeters()));
        assertEquals("7134 in\u00b3", LengthUnit.IN.formatVolume(m.cubicMeters()));
        assertEquals("0.1169 m\u00b3", LengthUnit.M.formatVolume(m.cubicMeters()));
        assertEquals("116912 cm\u00b3", LengthUnit.CM.formatVolume(m.cubicMeters()));
        assertEquals(35.3146667, LengthUnit.cubicFeet(1), 1e-6);
    }

    @Test
    void lengthIsTheLongerSideWhicheverWayRoundItWasMeasured() {
        Measurement m = new Measurement(0.3, 0.5, 0.2, Measurement.Quality.MEDIUM, new double[] {0.001, 0.002, 0.003}, 12);
        assertEquals(0.5, m.length);
        assertEquals(0.3, m.width);
        assertArrayEquals(new double[] {0.002, 0.001, 0.003}, m.spread);
        assertEquals(0.003, m.worstSpread());
        Measurement typed = m.adjusted(0.51, 0.3, 0.2);
        assertEquals(Measurement.Quality.ADJUSTED, typed.quality);
        assertNull(typed.spread);
        assertEquals("adjusted", typed.quality.key);
    }

    @Test
    void theSizeIsTheDistanceBetweenTheCorners() {
        BoxEstimate e = new BoxEstimate();
        e.cx = 1;
        e.cz = -2;
        e.theta = Math.toRadians(33);
        e.a = 0.6;
        e.b = 0.4;
        e.supportY = 0.1;
        e.topY = 0.45;
        double[] c = e.corners();
        assertEquals(0.6, BoxEstimate.cornerDistance(c, 0, 1), 1e-12);
        assertEquals(0.4, BoxEstimate.cornerDistance(c, 1, 2), 1e-12);
        assertEquals(0.35, BoxEstimate.cornerDistance(c, 0, 4), 1e-12);
        assertEquals(12, BoxEstimate.EDGES.length);
    }

    @Test
    void hullRectangleAndPlane() {
        double[] xs = {0, 2, 2, 0, 1, 0.5}, ys = {0, 0, 1, 1, 0.5, 0.2};
        double[] hull = Geometry.convexHull(xs, ys, 6);
        assertEquals(8, hull.length);
        assertEquals(2, Geometry.polygonArea(hull), 1e-12);
        // a rectangle 3 × 1 turned by 30°
        double c = Math.cos(Math.toRadians(30)), s = Math.sin(Math.toRadians(30));
        double[][] p = {{-1.5, -0.5}, {1.5, -0.5}, {1.5, 0.5}, {-1.5, 0.5}};
        double[] rx = new double[4], ry = new double[4];
        for (int i = 0; i < 4; i++) {
            rx[i] = 5 + p[i][0] * c - p[i][1] * s;
            ry[i] = 7 + p[i][0] * s + p[i][1] * c;
        }
        double[] rect = Geometry.minAreaRect(Geometry.convexHull(rx, ry, 4));
        assertEquals(5, rect[0], 1e-9);
        assertEquals(7, rect[1], 1e-9);
        assertEquals(Math.toRadians(30), rect[2], 1e-9);
        assertEquals(3, rect[3], 1e-9);
        assertEquals(1, rect[4], 1e-9);
        // the plane y = 0.5 + 0.1 x
        double[] px = {0, 1, 0, 1, 0.5}, pz = {0, 0, 1, 1, 0.5}, py = {0.5, 0.6, 0.5, 0.6, 0.55};
        double[] plane = Geometry.fitPlane(px, py, pz, 5);
        assertEquals(Math.toDegrees(Math.atan(0.1)), Math.toDegrees(Math.acos(plane[1])), 1e-6);
        assertEquals(0, plane[4], 1e-9);
    }

    @Test
    void raysAndRobustStatistics() {
        assertEquals(2, Geometry.rayToLevel(new double[] {0, 1, 0}, new double[] {0, -0.5, 1}, 0), 1e-12);
        assertEquals(Double.NaN, Geometry.rayToLevel(new double[] {0, 1, 0}, new double[] {0, 0.5, 1}, 0));
        double[] hit = Geometry.rayToVertical(new double[] {0, 1, 0}, new double[] {1, -0.25, 0}, 2, 0);
        assertEquals(0.5, hit[0], 1e-12);
        assertEquals(0, hit[1], 1e-12);
        double[] v = {1, 2, 3, 4, 100};
        assertEquals(3, Stats.median(v, 5));
        assertEquals(1, Stats.mad(v, 5, 3));
        assertEquals(1.4826, Stats.robustSigma(v, 5), 1e-12);
        assertEquals(Math.toRadians(40), Stats.angularSpan(new double[] {Math.toRadians(350), Math.toRadians(10), Math.toRadians(30)}, 3), 1e-9);
    }

    @Test
    void theCameraModelGoesThereAndBack() {
        Intrinsics in = new Intrinsics(500, 510, 320, 240, 640, 480);
        double[] p = new double[3], px = new double[2];
        in.unproject(100, 50, 2.5, p);
        assertEquals(-2.5, p[2]);
        in.project(p[0], p[1], p[2], px);
        assertArrayEquals(new double[] {100, 50}, px, 1e-9);
        Intrinsics small = in.scaledTo(160, 120);
        assertEquals(125, small.fx, 1e-12);
        assertEquals(80, small.cx, 1e-12);
        Pose pose = Scene.lookAt(new double[] {1, 2, 3}, new double[] {0, 0, 0});
        double[] w = new double[3], back = new double[3];
        pose.toWorld(p, w);
        pose.toCamera(w, back);
        assertArrayEquals(p, back, 1e-9);
        // from the session's matrix, stored column by column
        float[] m = {0, 0, -1, 0, 0, 1, 0, 0, 1, 0, 0, 0, 4, 5, 6, 1};
        Pose q = new Pose().setColumnMajor(m);
        q.toWorld(new double[] {1, 0, 0}, w);
        assertArrayEquals(new double[] {4, 5, 5}, w, 1e-12);
    }
}
