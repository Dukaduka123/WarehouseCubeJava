package com.warehousecube.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Weights in the text of a box, and the text recognition of Windows where there is one. */
class BoxTextTest {

    private static BoxText.Weight only(String line) {
        List<BoxText.Weight> found = BoxText.weights(List.of(line));
        assertEquals(1, found.size(), line + " -> " + found);
        return found.get(0);
    }

    @Test
    void aWeightIsANumberWithItsUnit() {
        BoxText.Weight w = only("GROSS WT: 35.5 LB");
        assertEquals("gross", w.kind());
        assertEquals("lb", w.unit());
        assertEquals("35.5", w.value());
        assertEquals(35.5 * 0.45359237, w.kg(), 1e-9);
        assertEquals("GROSS WT: 35.5 LB", w.snippet());

        assertEquals(16.1, only("G.W. 16.1 kg").kg(), 1e-9);
        assertEquals("gross", only("G.W. 16.1 kg").kind());
        assertEquals("gross", only("GW: 12kg").kind());
        assertEquals("gross", only("Brutto 18,5 kg").kind());
        assertEquals(18.5, only("Brutto 18,5 kg").kg(), 1e-9, "a comma for the decimals");
        assertEquals(1250 * 0.45359237, only("Gross weight 1,250 lbs").kg(), 1e-6, "a comma for the thousands");
        assertEquals("net", only("NET WT 14.2 KG").kind());
        assertEquals("net", only("N.W.: 30 lb").kind());
        assertEquals("", only("Weight: 42 lbs").kind(), "the text does not say which weight");
        assertEquals("", only("42 pounds").kind());
        assertEquals(7.0, only("7 kilograms").kg(), 1e-9);
    }

    @Test
    void nothingIsGuessed() {
        // a number without a unit is not a weight, and neither is a size, a count or a part number
        for (String line : List.of("Weight: 35", "GROSS WT 35.5", "QTY 12 PCS", "SKU 48213-B", "600 x 400 x 400 mm", "Oak plank 7mm", "LOT 2024 KGB 7",
                "12 lbsx", "", "kg", "1.2.3 kg")) {
            assertTrue(BoxText.weights(List.of(line)).isEmpty(), line + " -> " + BoxText.weights(List.of(line)));
        }
        assertTrue(BoxText.weights(List.of("0 kg", "99999 kg")).isEmpty(), "no weight at all, and no weight of a box");
    }

    @Test
    void grossComesFirstAndTheSameWeightOnce() {
        List<BoxText.Weight> found = BoxText.weights(List.of("N.W. 14.2 kg G.W. 16.1 kg", "GROSS WT: 35.5 LB / 16.1 KG", "Weight 20 lb"));
        assertEquals(List.of("gross", "", "net"), found.stream().map(BoxText.Weight::kind).toList(), found.toString());
        assertEquals(16.1, found.get(0).kg(), 0.01, "16.1 kg and 35.5 lb are one weight, written twice");
        assertEquals(20 * 0.45359237, found.get(1).kg(), 1e-9);
        assertEquals(14.2, found.get(2).kg(), 1e-9);
        // on one line the nearer word decides
        List<BoxText.Weight> pair = BoxText.weights(List.of("NET 10 kg GROSS 12 kg"));
        assertEquals("gross", pair.get(0).kind());
        assertEquals(12.0, pair.get(0).kg(), 1e-9);
        assertEquals(10.0, pair.get(1).kg(), 1e-9);
    }

    @Test
    void whatTheHelperPrintsIsRead() {
        BoxText.Read read = BoxText.parse("LINE ACME FLOORING\r\nLINE GROSS WT: 35.5 LB\r\nDONE\r\n");
        assertTrue(read.available());
        assertEquals(List.of("ACME FLOORING", "GROSS WT: 35.5 LB"), read.lines());
        BoxText.Read none = BoxText.parse("NOENGINE\n");
        assertFalse(none.available());
        assertEquals(BoxText.NO_LANGUAGE, none.why());
        assertFalse(BoxText.parse("FAILED something\n").available());
        assertFalse(BoxText.parse("").available(), "a helper that said nothing has not read anything");
        assertTrue(BoxText.parse("DONE").available(), "a photo without text is read, and has none");
        assertTrue(BoxText.parse("DONE").lines().isEmpty());
    }

    /** A label as it is printed on a box. */
    static BufferedImage label() {
        BufferedImage image = new BufferedImage(1000, 600, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(new Color(196, 160, 112));
        g.fillRect(0, 0, 1000, 600);
        g.setColor(Color.WHITE);
        g.fillRect(100, 80, 800, 440);
        g.setColor(Color.BLACK);
        g.setFont(new Font("Arial", Font.BOLD, 44));
        g.drawString("ACME FLOORING CO.", 140, 150);
        g.setFont(new Font("Arial", Font.PLAIN, 36));
        g.drawString("Oak plank 7mm  SKU 48213-B", 140, 220);
        g.drawString("GROSS WT: 35.5 LB", 140, 290);
        g.drawString("NET WT: 31.3 LB", 140, 360);
        g.drawString("QTY 12 PCS   MADE IN USA", 140, 430);
        g.dispose();
        return image;
    }

    @Test
    void windowsReadsALabel() {
        BoxText.Read read = BoxText.read(label());
        assumeTrue(read.available(), "no text recognition on this computer: " + read.why());
        List<BoxText.Weight> found = BoxText.weights(read.lines());
        assertFalse(found.isEmpty(), "read: " + read.lines());
        assertEquals("gross", found.get(0).kind(), read.lines().toString());
        assertEquals(35.5 * 0.45359237, found.get(0).kg(), 1e-6, read.lines().toString());
    }

    /** The label as a phone sees it: from the side and from above, not quite sharp, grainy. */
    static BufferedImage photographed(BufferedImage flat) {
        int w = 1200;
        int h = 900;
        double[][] to = {{170, 150}, {1040, 90}, {1090, 700}, {120, 790}};
        double[][] from = {{0, 0}, {flat.getWidth(), 0}, {flat.getWidth(), flat.getHeight()}, {0, flat.getHeight()}};
        double[] back = Measure.projection(to, from);
        java.util.Random random = new java.util.Random(7);
        float[] v = new float[w * h * 3];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                double[] p = Measure.apply(back, x, y);
                int rgb = 0x6e7074;
                if (p[0] >= 0 && p[1] >= 0 && p[0] < flat.getWidth() - 1 && p[1] < flat.getHeight() - 1) {
                    rgb = flat.getRGB((int) p[0], (int) p[1]);
                }
                double shade = 0.8 + 0.2 * x / w;
                for (int c = 0; c < 3; c++) {
                    v[(y * w + x) * 3 + c] = (float) (((rgb >> (16 - 8 * c)) & 255) * shade);
                }
            }
        }
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        for (int y = 1; y < h - 1; y++) {
            for (int x = 1; x < w - 1; x++) {
                int rgb = 0;
                for (int c = 0; c < 3; c++) {
                    double sum = 0;
                    for (int dy = -1; dy <= 1; dy++) {
                        for (int dx = -1; dx <= 1; dx++) {
                            sum += v[((y + dy) * w + x + dx) * 3 + c] * (dx == 0 && dy == 0 ? 4 : dx == 0 || dy == 0 ? 2 : 1);
                        }
                    }
                    int value = (int) Math.max(0, Math.min(255, sum / 16 + random.nextGaussian() * 4));
                    rgb = rgb << 8 | value;
                }
                out.setRGB(x, y, rgb);
            }
        }
        return out;
    }

    @Test
    void windowsReadsALabelInAPhotoTakenAtAnAngle() {
        BoxText.Read read = BoxText.read(photographed(label()));
        assumeTrue(read.available(), "no text recognition on this computer: " + read.why());
        System.out.println("read at an angle: " + read.lines());
        // The text is found, and the line with the gross weight in it. Its figures are not to be relied on: in this
        // picture the recognition of Windows has been seen to lose the decimal point ("355 LB" for "35.5 LB"), also when the picture is enlarged first. That is
        // why a weight that was read is only ever offered, with the text it was read from, and never entered.
        List<BoxText.Weight> found = BoxText.weights(read.lines());
        assertFalse(found.isEmpty(), "read: " + read.lines());
        assertEquals("gross", found.get(0).kind(), read.lines().toString());
        assertTrue(found.get(0).snippet().toUpperCase(java.util.Locale.ROOT).contains("GROSS"), found.get(0).snippet());
        assertEquals("lb", found.get(0).unit());
    }
}
