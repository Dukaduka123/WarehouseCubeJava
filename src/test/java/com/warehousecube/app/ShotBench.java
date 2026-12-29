package com.warehousecube.app;

import java.awt.image.BufferedImage;
import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import javax.imageio.ImageIO;

/**
 * A trial of measuring from one photo on drawn photos ({@link ShotScene}): what a wrong camera
 * height and wrongly placed corners do to the sizes, and how often the corners that are proposed
 * are right. {@code ShotBench --out DIR}; {@code -Dshot.only=text} for some scenes only.
 */
final class ShotBench {
    record Row(String name, ShotScene scene) {
    }

    static List<Row> rows() {
        List<Row> rows = new ArrayList<>();
        double[][] sizes = {{1219, 1016, 1270}, {600, 400, 400}, {1200, 800, 1800}, {400, 300, 250}};
        double[][] views = {{40, 1.9}, {25, 2.4}, {55, 2.4}, {-35, 3.0}, {130, 2.1}, {45, 3.6}};      // from where, how far (times the larger floor side + 1 m)
        int seed = 1;
        for (double[] size : sizes) {
            for (double[] v : views) {
                ShotScene s = new ShotScene();
                s.length = size[0];
                s.width = size[1];
                s.height = size[2];
                s.around = v[0];
                s.distance = Math.max(size[0], size[1]) * 0.5 + v[1] * 1000 * (size[0] > 700 ? 1 : 0.6);
                s.camera = 1500 + 50 * (seed % 4);
                s.roll = (seed * 7 % 5) - 2;
                s.aim = (seed * 3 % 7) - 3;
                s.beside = seed % 2 == 0;
                s.behind = seed % 3 == 0;
                s.texture = seed % 2 == 1;
                s.noise = 1 + seed % 4;
                s.blur = 0.6 + 0.3 * (seed % 3);
                s.light = 0.08 * (seed % 4);
                int shade = new int[] {120, 70, 185, 150}[seed % 4];
                s.floor = new int[] {shade, shade + 2, shade + 5};
                if (seed % 5 == 0) {
                    s.box = new int[] {200, 200, 205};         // wrapped in white film
                }
                s.seed = seed++;
                rows.add(new Row(String.format(Locale.ROOT, "%.0fx%.0fx%.0f from %.0f at %.1f m, camera %.0f", size[0], size[1], size[2], v[0],
                        s.distance / 1000, s.camera), s));
            }
        }
        return rows;
    }

    private static String inches(double mm) {
        return String.format(Locale.ROOT, "%.2f", mm / 25.4);
    }

    /** What a wrong camera height and wrongly placed corners do, for a pallet of 48 x 40 x 50 in. */
    static void sensitivity() {
        System.out.println("A pallet of 48 x 40 x 50 in, camera at 160 cm, photo of 2400 x 1800 px, seen from a corner:");
        for (double metres : new double[] {2, 3}) {
            ShotScene s = new ShotScene();
            s.w = 2400;
            s.h = 1800;
            s.around = 40;
            s.distance = metres * 1000 + 600;                  // from the middle of the pallet; the near corner is about this many metres away
            double[][][] truth = s.truth();
            Cuboid.Result exact = Cuboid.solve(s.w, s.h, s.focalPx(), 160, 0, copy(truth[0]), 0);
            Cuboid.Result high = Cuboid.solve(s.w, s.h, s.focalPx(), 163, 0, copy(truth[0]), 0);
            Cuboid.Result corners = Cuboid.solve(s.w, s.h, s.focalPx(), 160, 0, copy(truth[0]), 3);
            Cuboid.Result focal = Cuboid.solve(s.w, s.h, s.focalPx() * 1.03, 160, 0, copy(truth[0]), 0);
            Cuboid.Result all = Cuboid.solve(s.w, s.h, s.focalPx(), 160, 3, copy(truth[0]), 3);
            System.out.printf(Locale.ROOT, "  near corner %.1f m from the camera's foot point; found %s x %s x %s in with everything exact%n", exact.distanceCm() / 100,
                    inches(exact.cm()[0] * 10), inches(exact.cm()[1] * 10), inches(exact.cm()[2] * 10));
            System.out.printf(Locale.ROOT, "    camera height 3 cm too high:        L %+.2f  W %+.2f  H %+.2f in%n", (high.cm()[0] - exact.cm()[0]) / 2.54,
                    (high.cm()[1] - exact.cm()[1]) / 2.54, (high.cm()[2] - exact.cm()[2]) / 2.54);
            System.out.printf(Locale.ROOT, "    every corner 3 px off (combined):   L ±%.2f  W ±%.2f  H ±%.2f in%n", (corners.offCm()[0] - 0.3) / 2.54,
                    (corners.offCm()[1] - 0.3) / 2.54, (corners.offCm()[2] - 0.3) / 2.54);
            System.out.printf(Locale.ROOT, "    focal length 3 %% too long:          L %+.2f  W %+.2f  H %+.2f in%n", (focal.cm()[0] - exact.cm()[0]) / 2.54,
                    (focal.cm()[1] - exact.cm()[1]) / 2.54, (focal.cm()[2] - exact.cm()[2]) / 2.54);
            System.out.printf(Locale.ROOT, "    allowance stated (3 cm, 3 px, 3 %%): L ±%.2f  W ±%.2f  H ±%.2f in%n", all.offCm()[0] / 2.54, all.offCm()[1] / 2.54,
                    all.offCm()[2] / 2.54);
        }
    }

    static double[][] copy(double[][] c) {
        double[][] out = new double[c.length][];
        for (int i = 0; i < c.length; i++) {
            out[i] = c[i] == null ? null : c[i].clone();
        }
        return out;
    }

    /** Photos for trying the page by hand, with the data a phone's camera writes into them. */
    static void demo(File out) throws Exception {
        out.mkdirs();
        ShotScene pallet = new ShotScene();
        pallet.w = 2400;
        pallet.h = 1800;
        pallet.texture = true;
        pallet.beside = true;
        java.nio.file.Files.write(new File(out, "corner.jpg").toPath(), ExifTest.with(pallet.photo(), ExifTest.segment(true, 1, 26, 1, 1)));
        java.nio.file.Files.write(new File(out, "zoomed.jpg").toPath(), ExifTest.with(pallet.photo(), ExifTest.segment(true, 1, 52, 2, 1)));
        ShotScene crowded = new ShotScene();
        crowded.around = 55;
        crowded.distance = 3000;
        crowded.behind = true;
        crowded.w = 2400;
        crowded.h = 1800;
        java.nio.file.Files.write(new File(out, "crowded.jpg").toPath(), ExifTest.with(crowded.photo(), ExifTest.segment(true, 1, 26, 1, 1)));
        ShotScene known = new ShotScene();                 // an empty pallet, for finding the height the phone is held at
        known.height = 144;
        known.camera = 1570;
        known.distance = 2300;
        known.box = new int[] {190, 160, 110};
        known.w = 2400;
        known.h = 1800;
        java.nio.file.Files.write(new File(out, "known.jpg").toPath(), ExifTest.with(known.photo(), ExifTest.segment(true, 1, 26, 1, 1)));
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 2 && args[0].equals("--demo")) {
            demo(new File(args[1]));
            return;
        }
        sensitivity();
        File out = args.length == 2 && args[0].equals("--out") ? new File(args[1]) : null;
        if (out == null) {
            return;
        }
        out.mkdirs();
        String only = System.getProperty("shot.only");
        int index = -1, photos = 0, refusedTrue = 0, right = 0, wrongFlagged = 0, wrongSilent = 0, rightFlagged = 0;
        List<Double> errors = new ArrayList<>();
        int within = 0, sides = 0;
        for (Row row : rows()) {
            index++;
            if (only != null && !row.name().contains(only)) {
                continue;
            }
            ShotScene s = row.scene();
            File kept = new File(out, String.format("%03d.jpg", index));
            BufferedImage image;
            if (kept.exists() && System.getProperty("shot.reuse") != null) {
                image = ImageIO.read(kept);
            } else {
                byte[] jpeg = s.photo();
                java.nio.file.Files.write(kept.toPath(), jpeg);
                image = Measure.read(jpeg);
            }
            photos++;
            double[][][] truth = s.truth();
            double[] real = truth[1][0];
            StringBuilder line = new StringBuilder(String.format(Locale.ROOT, "%-52s", row.name()));
            // (i) the true corners, with their top far corner left out where the top cannot be seen
            double[][] given = copy(truth[0]);
            if (s.height >= s.camera) {
                given[6] = null;
            }
            try {
                Cuboid.Result r = Cuboid.solve(s.w, s.h, s.focalPx(), s.camera / 10, 3, given, 2);
                double worst = 0;
                for (int k = 0; k < 3; k++) {
                    double off = Math.abs(r.cm()[k] * 10 - real[k]);
                    worst = Math.max(worst, off / real[k]);
                    sides++;
                    within += off <= r.offCm()[k] * 10 ? 1 : 0;
                }
                errors.add(worst * 100);
                line.append(String.format(Locale.ROOT, "| true corners: worst side %.2f %% (said ±%.1f ±%.1f ±%.1f cm) ", worst * 100, r.offCm()[0], r.offCm()[1],
                        r.offCm()[2]));
            } catch (Measure.Refused e) {
                refusedTrue++;
                line.append("| true corners: REFUSED ").append(e.code()).append(' ');
            }
            // (ii) the corners proposed
            Cuboid.Found found = Cuboid.find(image, s.focalPx());
            String verdict;
            try {
                Cuboid.Result r = Cuboid.solve(s.w, s.h, s.focalPx(), s.camera / 10, 3, copy(found.given()), 2);
                // the proposal may name length and width the other way round only if it took the corners the other way round: it does not
                boolean ok = true;
                StringBuilder offs = new StringBuilder();
                for (int k = 0; k < 3; k++) {
                    double off = r.cm()[k] * 10 - real[k];
                    ok &= Math.abs(off) <= Math.max(15, 0.03 * real[k]);
                    offs.append(String.format(Locale.ROOT, " %+.0f", off));
                }
                verdict = (ok ? "ok" : "WRONG") + offs + " mm";
                if (ok && found.sure()) {
                    right++;
                } else if (ok) {
                    rightFlagged++;
                } else if (found.sure()) {
                    wrongSilent++;
                } else {
                    wrongFlagged++;
                }
            } catch (Measure.Refused e) {
                verdict = "no size (" + e.code() + ")";
                wrongFlagged++;
            }
            line.append("| proposed: ").append(verdict).append(found.sure() ? "" : " (doubtful: " + found.why() + ")");
            System.out.println(line);
        }
        double[] sorted = errors.stream().mapToDouble(Double::doubleValue).sorted().toArray();
        System.out.println();
        System.out.printf(Locale.ROOT, "%d photos. With the true corners and the true camera height: %d refused; error of the worst side, median %.2f %%, "
                + "90th percentile %.2f %%, worst %.2f %%; within the stated allowance: %d of %d sides.%n", photos, refusedTrue,
                sorted.length == 0 ? 0 : sorted[sorted.length / 2], sorted.length == 0 ? 0 : sorted[(int) (sorted.length * 0.9)],
                sorted.length == 0 ? 0 : sorted[sorted.length - 1], within, sides);
        System.out.printf(Locale.ROOT, "Corners proposed (right: every side within 15 mm or 3 %%): right %d, right but marked doubtful %d, wrong and marked doubtful %d, "
                + "wrong and NOT marked %d, of %d.%n", right, rightFlagged, wrongFlagged, wrongSilent, photos);
        System.out.println(Arrays.toString(new int[0]).isEmpty() ? "" : "");
    }
}
