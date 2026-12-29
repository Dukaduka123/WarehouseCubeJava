package com.warehousecube.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import com.lowagie.text.pdf.PdfReader;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import org.junit.jupiter.api.Test;

/** The measuring card: its size on paper, and that a reader reads what it says. */
class MeasureCardTest {

    @Test
    void theCodeSaysWhatTheCardIsAndHowLarge() {
        assertEquals("WCM1 150", MeasureCard.payload(MeasureCard.SIDE_MM));
        assertEquals(150.0, MeasureCard.sideOf("WCM1 150"));
        assertEquals(87.5, MeasureCard.sideOf("WCM1 87.5"));
        assertNull(MeasureCard.sideOf("WCM1 abc"));
        assertNull(MeasureCard.sideOf("WCM1 5"), "no card is that small");
        assertNull(MeasureCard.sideOf("PLT-001"));
        assertNull(MeasureCard.sideOf(null));
        // a code with the fourth mark, which a reader needs to read it at an angle: 25 squares
        assertEquals(25, MeasureCard.code().getWidth());
        // the frame leaves the code its white border
        assertTrue(MeasureCard.SIDE_MM / 2 - MeasureCard.FRAME_MM - MeasureCard.CODE_MM / 2 >= 3.5 * MeasureCard.CODE_MM / 25);
    }

    @Test
    void thePageIsOneSheetOfThePaperAskedFor() throws Exception {
        for (MeasureCard.Paper paper : MeasureCard.Paper.values()) {
            byte[] pdf = MeasureCard.pdf(paper);
            assertEquals("%PDF", new String(pdf, 0, 4, java.nio.charset.StandardCharsets.US_ASCII));
            PdfReader reader = new PdfReader(pdf);
            try {
                assertEquals(1, reader.getNumberOfPages());
                // points to millimetres: 72 points are an inch
                double widthMm = reader.getPageSize(1).getWidth() * 25.4 / 72;
                double heightMm = reader.getPageSize(1).getHeight() * 25.4 / 72;
                assertEquals(paper == MeasureCard.Paper.LETTER ? 215.9 : 210.0, widthMm, 0.05);
                assertEquals(paper == MeasureCard.Paper.LETTER ? 279.4 : 297.0, heightMm, 0.05);
                // the card and the white around it are on the sheet, with room for a printer's margins
                double[] middle = MeasureCard.middle(paper);
                double reach = MeasureCard.SIDE_MM / 2 + MeasureCard.MARGIN_MM;
                assertTrue(middle[0] - reach >= 6 && middle[0] + reach <= widthMm - 6, "left and right");
                assertTrue(middle[1] - reach >= 6 && middle[1] + reach <= heightMm - 6, "top and bottom");
                // the frame of the card as the page has it: the first black shape, a square, in points
                String content = new String(reader.getPageContent(1), java.nio.charset.StandardCharsets.ISO_8859_1);
                java.util.regex.Matcher black = java.util.regex.Pattern.compile(
                        "0 0 0 rg\\s+([\\d.]+) ([\\d.]+) m\\s+([\\d.]+) ([\\d.]+) l\\s+([\\d.]+) ([\\d.]+) l\\s+([\\d.]+) ([\\d.]+) l").matcher(content);
                assertTrue(black.find(), "the frame");
                double left = Double.parseDouble(black.group(1)), top = Double.parseDouble(black.group(2));
                double right = Double.parseDouble(black.group(3)), bottom = Double.parseDouble(black.group(6));
                assertEquals(150.0, (right - left) * 25.4 / 72, 0.02, paper + ": the card is 150 mm wide on paper");
                assertEquals(150.0, (top - bottom) * 25.4 / 72, 0.02, paper + ": and 150 mm high");
                assertEquals(middle[0], (left + right) / 2 * 25.4 / 72, 0.02, "in the middle of the sheet");
                assertEquals(middle[1], heightMm - (top + bottom) / 2 * 25.4 / 72, 0.02, "where the page says");
            } finally {
                reader.close();
            }
        }
        assertEquals(MeasureCard.Paper.A4, MeasureCard.Paper.of("A4"));
        assertEquals(MeasureCard.Paper.LETTER, MeasureCard.Paper.of("letter"));
        assertEquals(MeasureCard.Paper.LETTER, MeasureCard.Paper.of(null));
    }

    /** The page as a printer would put it on paper, at {@code perMm} pixels to the millimetre. */
    static BufferedImage printed(MeasureCard.Paper paper, double perMm) {
        BufferedImage image = new BufferedImage((int) Math.round(paper.width * 25.4 / 72 * perMm), (int) Math.round(paper.height * 25.4 / 72 * perMm),
                BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, image.getWidth(), image.getHeight());
        g.scale(perMm, perMm);
        MeasureCard.page(g, paper);
        g.dispose();
        return image;
    }

    @Test
    void thePrintedCardIsAsLargeAsItSaysAndReads() throws Exception {
        for (MeasureCard.Paper paper : MeasureCard.Paper.values()) {
            double perMm = 6;
            BufferedImage image = printed(paper, perMm);
            // a reader reads the code
            int[] pixels = image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth());
            String text = new QRCodeReader().decode(new BinaryBitmap(new HybridBinarizer(new RGBLuminanceSource(image.getWidth(), image.getHeight(), pixels)))).getText();
            assertEquals("WCM1 150", text);
            // the frame is found, where the page puts it and as large as the code says
            Measure.Card card = Measure.card(Measure.gray(image));
            assertNotNull(card);
            assertEquals(150.0, card.sideMm());
            double[] middle = MeasureCard.middle(paper);
            for (int i = 0; i < 4; i++) {
                double[] a = card.corners()[i];
                double[] b = card.corners()[(i + 1) % 4];
                assertEquals(150.0, Math.hypot(a[0] - b[0], a[1] - b[1]) / perMm, 0.05, paper + ": side " + i + " in millimetres");
                assertEquals(75.0, Math.abs((a[0] + 0.5) / perMm - middle[0]), 0.05, paper + ": corner " + i + " across");
                assertEquals(75.0, Math.abs((a[1] + 0.5) / perMm - middle[1]), 0.05, paper + ": corner " + i + " down");
            }
            assertEquals(0.0, card.tilt(), 2.0);
            // the check lines are as long as they say: black from their first tick to their last
            double y = middle[1] + MeasureCard.SIDE_MM / 2 + MeasureCard.MARGIN_MM + 9 + 7 + 9;
            assertEquals(MeasureCard.RULER_MM, blackRun(image, 20, y, perMm), 0.4, "the line of 100 mm");
            assertEquals(MeasureCard.RULER_IN * 25.4, blackRun(image, 20, y + 12, perMm), 0.4, "the line of 4 in");
        }
    }

    /** How long the dark line is that starts at x millimetres on the row y millimetres down. */
    private static double blackRun(BufferedImage image, double xMm, double yMm, double perMm) {
        int row = (int) Math.round(yMm * perMm);
        int start = (int) Math.round(xMm * perMm) - 3;
        int first = -1;
        int last = -1;
        for (int x = start; x < image.getWidth(); x++) {
            boolean dark = false;
            for (int dy = -1; dy <= 1; dy++) {
                dark |= (image.getRGB(x, row + dy) & 255) < 140;
            }
            if (dark) {
                first = first < 0 ? x : first;
                last = x;
            } else if (first >= 0 && x - last > 3) {
                break;
            }
        }
        return (last - first + 1) / perMm;
    }
}
