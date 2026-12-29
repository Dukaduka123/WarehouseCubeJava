package com.warehousecube.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.warehousecube.util.Py;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.Function;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The size of a box from one photo and the height of the camera, on drawn photos
 * ({@link ShotScene}) whose box is known exactly. What these tests show is that the geometry is
 * right and what it owes to the camera height and the corners; a drawn photo has no lens
 * distortion, and its floor is perfectly flat.
 */
class CuboidTest {
    private Function<BufferedImage, BoxText.Read> before;

    @BeforeEach
    void noTextReading() {
        before = PhotoMeasure.reader;
        PhotoMeasure.reader = image -> new BoxText.Read(true, "", List.of("GROSS WT: 35.5 LB"));
    }

    @AfterEach
    void asBefore() {
        PhotoMeasure.reader = before;
    }

    private static ShotScene scene(double l, double w, double h, double around, double distance) {
        ShotScene s = new ShotScene();
        s.length = l;
        s.width = w;
        s.height = h;
        s.around = around;
        s.distance = distance;
        return s;
    }

    private static Cuboid.Result solve(ShotScene s, double cameraCm, double cornerPx) {
        double[][] given = ShotBench.copy(s.truth()[0]);
        if (s.height >= s.camera) {
            given[6] = null;                              // the top is not seen from below it
        }
        return Cuboid.solve(s.w, s.h, s.focalPx(), cameraCm, 3, given, cornerPx);
    }

    @Test
    void theCornersAndTheCameraHeightGiveTheBox() {
        double[][] boxes = {{1219, 1016, 1270}, {600, 400, 400}, {1200, 800, 1800}, {400, 300, 250}, {2000, 1200, 900}};
        int n = 0;
        for (double[] b : boxes) {
            for (double around : new double[] {25, 40, 60, -35, 130, 215}) {
                ShotScene s = scene(b[0], b[1], b[2], around, Math.max(b[0], b[1]) * 0.6 + (b[0] > 700 ? 2200 : 1300));
                s.camera = 1450 + 60 * (n % 5);
                s.roll = n % 7 - 3;
                s.aim = n % 9 - 4;
                n++;
                String name = b[0] + "x" + b[1] + "x" + b[2] + " from " + around;
                Cuboid.Result r = solve(s, s.camera / 10, 2);
                double[] real = s.truth()[1][0];
                for (int k = 0; k < 3; k++) {
                    assertEquals(real[k] / 10, r.cm()[k], 0.05, name + ": side " + k);
                    assertTrue(r.offCm()[k] > 0.015 * r.cm()[k], name + ": the allowance is never less than what 3 cm of camera height do");
                    assertTrue(r.offCm()[k] < 0.08 * r.cm()[k] + 1.5, name + ": ± " + r.offCm()[k] + " cm on " + r.cm()[k]);
                }
                assertTrue(r.rms() < 0.01, name);
                assertEquals("exif", r.focalFrom());
                // the fitted box lies on the corners, all seven
                double[][] truth = s.truth()[0];
                for (int i = 0; i < 7; i++) {
                    assertEquals(truth[i][0], r.model()[i][0], 0.05, name + ": corner " + Cuboid.NAMES.get(i));
                    assertEquals(truth[i][1], r.model()[i][1], 0.05, name);
                }
            }
        }
    }

    @Test
    void everySizeIsOffByTheShareTheCameraHeightIsOff() {
        ShotScene s = scene(1219, 1016, 1270, 40, 2600);
        Cuboid.Result right = solve(s, 160, 2), high = solve(s, 163, 2);
        for (int k = 0; k < 3; k++) {
            assertEquals(right.cm()[k] * 163 / 160, high.cm()[k], 1e-6, "3 cm in 160 are 1.9 % of every side");
            assertTrue(Math.abs(high.cm()[k] - right.cm()[k]) <= right.offCm()[k], "and the allowance covers that");
        }
    }

    @Test
    void cornersThatAreALittleOffStayWithinTheAllowance() {
        Random random = new Random(11);
        int outside = 0, sides = 0;
        for (int round = 0; round < 60; round++) {
            ShotScene s = scene(1219, 1016, 1270, 20 + random.nextInt(50), 2300 + random.nextInt(1200));
            s.w = 2400;
            s.h = 1800;
            double[][] given = ShotBench.copy(s.truth()[0]);
            for (double[] g : given) {
                g[0] += random.nextGaussian() * 2.5;
                g[1] += random.nextGaussian() * 2.5;
            }
            Cuboid.Result r = Cuboid.solve(s.w, s.h, s.focalPx(), s.camera / 10, 0.5, given, 2.5);
            double[] real = s.truth()[1][0];
            for (int k = 0; k < 3; k++) {
                sides++;
                double off = Math.abs(r.cm()[k] - real[k] / 10);
                outside += off > r.offCm()[k] ? 1 : 0;
                assertTrue(off <= 3 * r.offCm()[k], "off by " + off + " cm, said ± " + r.offCm()[k]);
            }
        }
        // the allowance is one standard deviation and a little: about two sides in three lie within it, never far fewer
        assertTrue(outside < 0.45 * sides, outside + " of " + sides + " outside the allowance");
    }

    @Test
    void withoutAFocalLengthItIsFoundFromTheBoxOrRefused() {
        ShotScene s = scene(1219, 1016, 1270, 40, 2600);
        double[][] given = ShotBench.copy(s.truth()[0]);
        Cuboid.Result r = Cuboid.solve(s.w, s.h, null, 160, 3, given, 2);
        assertEquals("photo", r.focalFrom());
        assertEquals(s.focalPx(), r.focalPx(), 0.01 * s.focalPx(), "exact corners give the focal length too");
        assertEquals(121.9, r.cm()[0], 1.0);
        assertTrue(r.notes().get(0).contains("does not say its focal length"), r.notes().toString());
        assertTrue(r.offCm()[0] > solve(s, 160, 2).offCm()[0], "and the allowance is wider than with the photo's data");
        // with six corners only there is nothing to find it from
        given[6] = null;
        Measure.Refused e = assertThrows(Measure.Refused.class, () -> Cuboid.solve(s.w, s.h, null, 160, 3, given, 2));
        assertEquals("no_focal", e.code());
    }

    private static String refused(ShotScene s) {
        double[][] given = ShotBench.copy(s.truth()[0]);
        Measure.Refused e = assertThrows(Measure.Refused.class, () -> Cuboid.solve(s.w, s.h, s.focalPx(), s.camera / 10, 3, given, 2.5));
        assertFalse(e.getMessage().isEmpty());
        return e.code();
    }

    @Test
    void aPhotoThatCannotGiveASizeIsRefusedWithTheReason() {
        assertEquals("face_on", refused(scene(1219, 1016, 1270, 12.5, 2800)), "one side is seen at a grazing angle of 3 degrees");
        assertEquals("box_small", refused(scene(400, 300, 250, 40, 5000)));
        ShotScene s = scene(600, 400, 400, 40, 1800);
        double[][] given = ShotBench.copy(s.truth()[0]);
        given[1] = null;
        assertEquals("corners", assertThrows(Measure.Refused.class, () -> Cuboid.solve(s.w, s.h, s.focalPx(), 160, 3, given, 2)).code());
        // corners that are no box are said to be none
        double[][] bent = ShotBench.copy(s.truth()[0]);
        bent[4][0] += 90;
        bent[2][1] -= 60;
        try {
            Cuboid.Result r = Cuboid.solve(s.w, s.h, s.focalPx(), 160, 3, bent, 2);
            assertTrue(r.rough() && r.notes().get(0).contains("do not fit a box"), r.notes().toString());
        } catch (Measure.Refused e) {
            assertFalse(e.getMessage().isEmpty());
        }
    }

    @Test
    void theCornersOfAPlainBoxAreProposed() {
        for (ShotScene s : List.of(scene(1219, 1016, 1270, 40, 2600), scene(600, 400, 400, 30, 1600), scene(1200, 800, 1800, 130, 2900))) {
            s.texture = true;
            BufferedImage image = Measure.read(s.photo());
            Cuboid.Found found = Cuboid.find(image, s.focalPx());
            assertTrue(found.sure(), found.why());
            Cuboid.Result r = Cuboid.solve(s.w, s.h, s.focalPx(), s.camera / 10, 3, found.given(), 2.5);
            double[] real = s.truth()[1][0];
            for (int k = 0; k < 3; k++) {
                assertEquals(real[k] / 10, r.cm()[k], Math.max(1.5, 0.02 * real[k] / 10), "side " + k);
            }
            assertEquals(s.height >= s.camera, found.given()[6] == null, "the top far corner is proposed only where the top shows");
        }
    }

    @Test
    void aBoxThatDoesNotStandOutIsLeftToTheLoader() {
        ShotScene white = scene(1219, 1016, 1270, 40, 2600);
        white.box = new int[] {200, 200, 205};             // wrapped in white film, on a grey floor
        Cuboid.Found found = Cuboid.find(Measure.read(white.photo()), white.focalPx());
        assertFalse(found.sure());
        assertFalse(found.why().isEmpty());
        int marked = 0;
        for (double[] g : found.given()) {
            marked += g == null ? 0 : 1;
        }
        assertEquals(6, marked, "six corners are put in the middle all the same, for the loader to move");
        // another box of the same colour behind it, showing over its edge
        ShotScene crowded = scene(1219, 1016, 1270, 55, 3000);
        crowded.behind = true;
        assertFalse(Cuboid.find(Measure.read(crowded.photo()), crowded.focalPx()).sure());
    }

    @Test
    @SuppressWarnings("unchecked")
    void aPhotoIsAnsweredWithCornersSizeAndWhatIsPrinted() {
        ShotScene s = scene(1219, 1016, 1270, 40, 2600);
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        byte[] exif = ExifTest.segment(true, 6, 26, 1, 1);
        body.writeBytes(new byte[] {'W', 'C', 'X', '1', 0, 0, (byte) (exif.length >> 8), (byte) exif.length});
        body.writeBytes(exif);
        body.writeBytes(s.photo());
        Map<String, Object> a = PhotoMeasure.shot(body.toByteArray(), "h=160&dh=3");
        assertEquals(true, a.get("ok"), String.valueOf(a));
        assertEquals(26.0, a.get("focal_35"));
        assertEquals(s.focalPx(), (Double) a.get("focal_px"), 0.1);
        assertEquals(true, a.get("sure"), String.valueOf(a.get("why")));
        Map<String, Object> size = (Map<String, Object>) a.get("size");
        assertEquals(121.9, (Double) size.get("l_cm") + (Double) size.get("w_cm") - 101.6, 2.5);
        assertEquals(127.0, (Double) size.get("h_cm"), 2.0);
        assertEquals("exif", size.get("focal_from"));
        assertEquals(7, ((Map<String, Object>) size.get("model")).size());
        assertEquals("GROSS WT: 35.5 LB", ((List<Map<String, Object>>) ((Map<String, Object>) a.get("text")).get("weights")).get(0).get("snippet"));

        // the loader moves corners: the same question, without the photo
        Map<String, Object> again = PhotoMeasure.fit(Py.dict("width", (double) s.w, "height", (double) s.h, "focal_px", a.get("focal_px"), "h_cm", 160.0,
                "dh_cm", 3.0, "corners", a.get("corners")));
        assertEquals((Double) size.get("l_cm"), (Double) ((Map<String, Object>) again.get("size")).get("l_cm"), 0.05);
        Map<String, Object> higher = PhotoMeasure.fit(Py.dict("width", (double) s.w, "height", (double) s.h, "focal_px", a.get("focal_px"), "h_cm", 100.0,
                "corners", a.get("corners")));
        assertEquals((Double) size.get("l_cm") * 100 / 160, (Double) ((Map<String, Object>) higher.get("size")).get("l_cm"), 0.02,
                "a known size in the photo gives the camera height the other way round");
        Map<String, Object> corners = new java.util.LinkedHashMap<>((Map<String, Object>) a.get("corners"));
        corners.remove("b1");
        Map<String, Object> short1 = PhotoMeasure.fit(Py.dict("width", (double) s.w, "height", (double) s.h, "focal_px", a.get("focal_px"), "h_cm", 160.0, "corners", corners));
        assertEquals(true, short1.get("ok"));
        assertNull(short1.get("size"));
        assertEquals("corners", ((Map<String, Object>) short1.get("problem")).get("code"));
        assertEquals(false, PhotoMeasure.fit(Py.dict("width", 2400.0)).get("ok"));
        assertEquals(false, PhotoMeasure.fit(Py.dict("width", 2400.0, "height", 1800.0, "h_cm", 20.0, "corners", corners)).get("ok"), "no camera is held that low");

        // zoomed: sent back before anything is measured
        ByteArrayOutputStream zoomed = new ByteArrayOutputStream();
        byte[] tele = ExifTest.segment(false, 1, 52, 2, 1);
        zoomed.writeBytes(new byte[] {'W', 'C', 'X', '1', 0, 0, (byte) (tele.length >> 8), (byte) tele.length});
        zoomed.writeBytes(tele);
        zoomed.writeBytes(s.photo());
        Map<String, Object> no = PhotoMeasure.shot(zoomed.toByteArray(), "h=160");
        assertEquals("not_1x", ((Map<String, Object>) no.get("refused")).get("code"));
        assertNull(no.get("size"));
        assertNull(no.get("corners"));

        // without the height of the camera nothing is measured, and what is no photo is said to be none
        assertEquals(false, PhotoMeasure.shot(body.toByteArray(), "").get("ok"));
        assertEquals(false, PhotoMeasure.shot(body.toByteArray(), "h=abc").get("ok"));
        assertEquals(false, PhotoMeasure.shot(body.toByteArray(), "h=20").get("ok"));
        assertEquals(false, PhotoMeasure.shot("WCX1 and nothing".getBytes(), "h=160").get("ok"));
        assertEquals(false, PhotoMeasure.shot("no photo".getBytes(), "h=160").get("ok"));
        // a photo without data and with six corners found: no focal length, said so
        Map<String, Object> bare = PhotoMeasure.shot(s.photo(), "h=160");
        assertEquals(true, bare.get("ok"));
        assertNull(bare.get("focal_px"));
        assertNotNull(bare.get("corners"));
    }
}
