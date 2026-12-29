package com.warehousecube.app;

import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import javax.imageio.ImageIO;

/**
 * Measures made-up photos of boxes of known size and prints how far off the result is: the
 * figures the documentation quotes. Run it by hand; {@code --out DIR} also writes the photos.
 */
public final class MeasureBench {
    private MeasureBench() {
    }

    record Row(String name, MeasureScene scene) {
    }

    static List<Row> rows() {
        List<Row> rows = new ArrayList<>();
        double[][] boxes = {{300, 200, 250}, {600, 400, 400}, {800, 600, 500}, {1200, 1000, 1500}};
        double[][] views = {{0, 5}, {15, 10}, {-25, 15}, {35, 20}, {45, 30}, {10, 40}};
        int seed = 1;
        for (double[] b : boxes) {
            for (MeasureScene.On on : MeasureScene.On.values()) {
                for (double[] v : views) {
                    MeasureScene s = new MeasureScene();
                    s.length = b[0];
                    s.width = b[1];
                    s.height = b[2];
                    s.on = on;
                    s.yaw = v[0];
                    s.pitch = v[1];
                    double[] face = s.faceSize();
                    s.distance = Math.max(face[0], face[1]) * 1.45 + 250;
                    if (Math.max(face[0], face[1]) > 900) {               // a pallet: the phone sends its larger picture
                        s.w = 2400;
                        s.h = 1800;
                    }
                    s.cardS = 0.5 + 0.12 * ((seed % 3) - 1);
                    s.cardT = 0.5 - 0.1 * ((seed % 2));
                    if (Math.min(face[0], face[1]) < 260) {
                        s.cardS = 0.5;
                        s.cardT = 0.5;
                    }
                    s.cardTurn = (seed * 37 % 11) - 5;
                    s.roll = (seed * 13 % 7) - 3;
                    s.tape = seed % 4 == 0;
                    s.print = seed % 3 == 0;
                    s.clutter = seed % 2 == 0;
                    s.noise = 1 + seed % 4;
                    s.blur = 0.5 + 0.3 * (seed % 3);
                    s.light = 0.1 * (seed % 4);
                    int shade = new int[] {118, 62, 190, 150}[seed % 4];
                    s.floor = new java.awt.Color(shade, shade + 2, shade + 6);
                    s.seed = seed++;
                    rows.add(new Row(String.format(Locale.ROOT, "%.0fx%.0fx%.0f %s yaw %.0f pitch %.0f", b[0], b[1], b[2], on, v[0], v[1]), s));
                }
            }
        }
        return rows;
    }

    /** One photo measured: what was found against what is true. */
    record Outcome(String refused, double cardPx, double cornerErrPx, double tilt, double trueErrA, double trueErrB, double offA, double offB,
            double autoErrA, double autoErrB, boolean sure, boolean rough) {
    }

    static Outcome measure(MeasureScene s, BufferedImage image) {
        Measure.Gray g = Measure.gray(image);
        Measure.Card card;
        try {
            card = Measure.card(g);
        } catch (Measure.Refused e) {
            return new Outcome(e.code(), 0, 0, 0, 0, 0, 0, 0, 0, 0, false, false);
        }
        double[][] truth = s.cardCorners();
        double worst = 0;
        for (int shift = 0; shift < 4; shift++) {                  // the card's own order may start at another corner
            double sum = 0;
            for (int i = 0; i < 4; i++) {
                sum = Math.max(sum, Math.hypot(card.corners()[i][0] - truth[(i + shift) % 4][0], card.corners()[i][1] - truth[(i + shift) % 4][1]));
            }
            worst = shift == 0 ? sum : Math.min(worst, sum);
        }
        double[] face = s.faceSize();
        Measure.Size exact = Measure.size(card, s.faceCorners());
        Measure.Face found = Measure.face(g, card);
        Measure.Size auto = Measure.size(card, found.corners());
        double a = auto.aMm(), b = auto.bMm();
        // the proposal starts at the corner that is top left in the photo: its sides may be the other way round
        double direct = Math.abs(a - face[0]) + Math.abs(b - face[1]);
        double swapped = Math.abs(b - face[0]) + Math.abs(a - face[1]);
        double ea = direct <= swapped ? a - face[0] : b - face[0];
        double eb = direct <= swapped ? b - face[1] : a - face[1];
        return new Outcome(null, card.smallPx(), worst, card.tilt(), exact.aMm() - face[0], exact.bMm() - face[1], exact.aOffMm(), exact.bOffMm(),
                ea, eb, found.sure(), exact.rough());
    }

    /** Four photos for trying the page by hand: two faces of one box with a label, one without the card, one too near. */
    static void demo(Path out) throws Exception {
        Files.createDirectories(out);
        MeasureScene front = new MeasureScene();
        front.yaw = 14;
        front.pitch = 12;
        front.cardS = 0.64;
        front.cardT = 0.42;
        front.cardTurn = 3;
        front.w = 2400;
        front.h = 1800;
        front.distance = 1150;
        front.label = new String[] {"ACME FLOORING CO.", "GROSS WT: 35.5 LB", "NET WT: 31.3 LB"};
        Files.write(out.resolve("front.jpg"), front.photo());
        MeasureScene side = new MeasureScene();
        side.on = MeasureScene.On.SIDE;
        side.yaw = -12;
        side.pitch = 10;
        side.w = 2400;
        side.h = 1800;
        side.distance = 1000;
        Files.write(out.resolve("side.jpg"), side.photo());
        MeasureScene none = new MeasureScene();
        none.card = false;
        Files.write(out.resolve("nocard.jpg"), none.photo());
        MeasureScene near = new MeasureScene();
        near.length = 1200;
        near.height = 1500;
        near.width = 1000;
        near.distance = 900;
        Files.write(out.resolve("near.jpg"), near.photo());
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 2 && args[0].equals("--demo")) {
            demo(Path.of(args[1]));
            return;
        }
        File out = null;
        for (int i = 0; i + 1 < args.length; i++) {
            if (args[i].equals("--out")) {
                out = new File(args[i + 1]);
                out.mkdirs();
            }
        }
        List<Double> exactShare = new ArrayList<>();
        List<Double> autoShare = new ArrayList<>();
        int refused = 0;
        int n = 0;
        int autoGood = 0;
        int sureWrong = 0;
        int withinOff = 0;
        String only = System.getProperty("measure.only");
        int index = -1;
        for (Row row : rows()) {
            index++;
            if (only != null && !row.name().contains(only)) {
                continue;
            }
            File kept = out == null ? null : new File(out, String.format("%03d.jpg", index));
            BufferedImage image;
            if (kept != null && kept.exists() && System.getProperty("measure.reuse") != null) {
                image = ImageIO.read(kept);
            } else {
                byte[] photo = row.scene().photo();
                image = ImageIO.read(new java.io.ByteArrayInputStream(photo));
                if (kept != null) {
                    java.nio.file.Files.write(kept.toPath(), photo);
                }
            }
            Outcome o = measure(row.scene(), image);
            n++;
            if (o.refused() != null) {
                refused++;
                System.out.printf(Locale.ROOT, "%-44s refused: %s%n", row.name(), o.refused());
                continue;
            }
            double[] face = row.scene().faceSize();
            double ex = Math.max(Math.abs(o.trueErrA()) / face[0], Math.abs(o.trueErrB()) / face[1]);
            double au = Math.max(Math.abs(o.autoErrA()) / face[0], Math.abs(o.autoErrB()) / face[1]);
            exactShare.add(ex);
            autoShare.add(au);
            boolean good = Math.abs(o.autoErrA()) <= Math.max(10, 0.02 * face[0]) && Math.abs(o.autoErrB()) <= Math.max(10, 0.02 * face[1]);
            autoGood += good ? 1 : 0;
            sureWrong += !good && o.sure() ? 1 : 0;
            withinOff += Math.abs(o.trueErrA()) <= o.offA() && Math.abs(o.trueErrB()) <= o.offB() ? 1 : 0;
            System.out.printf(Locale.ROOT, "%-44s card %4.0f px, corners %.2f px, tilt %2.0f | true corners: %+6.1f %+6.1f mm (said ±%.0f ±%.0f)%s | outline: %+7.1f %+7.1f mm %s%s%n",
                    row.name(), o.cardPx(), o.cornerErrPx(), o.tilt(), o.trueErrA(), o.trueErrB(), o.offA(), o.offB(), o.rough() ? " ROUGH" : "",
                    o.autoErrA(), o.autoErrB(), good ? "ok" : "WRONG", o.sure() ? "" : " (doubtful)");
        }
        exactShare.sort(null);
        autoShare.sort(null);
        System.out.printf(Locale.ROOT, "%n%d photos, %d refused.%n", n, refused);
        if (!exactShare.isEmpty()) {
            System.out.printf(Locale.ROOT, "With the true corners of the face: error of the worse side, median %.2f %%, 90th percentile %.2f %%, worst %.2f %%; within the stated ± in %d of %d.%n",
                    100 * exactShare.get(exactShare.size() / 2), 100 * exactShare.get((int) (exactShare.size() * 0.9)), 100 * exactShare.get(exactShare.size() - 1),
                    withinOff, exactShare.size());
            System.out.printf(Locale.ROOT, "With the proposed outline: right (within 10 mm or 2 %%) in %d of %d; wrong and not marked doubtful: %d; median %.2f %%.%n",
                    autoGood, autoShare.size(), sureWrong, 100 * autoShare.get(autoShare.size() / 2));
        }
    }
}
