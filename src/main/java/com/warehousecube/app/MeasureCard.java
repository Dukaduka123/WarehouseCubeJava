package com.warehousecube.app;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import com.lowagie.text.Document;
import com.lowagie.text.DocumentException;
import com.lowagie.text.Rectangle;
import com.lowagie.text.pdf.PdfContentByte;
import com.lowagie.text.pdf.PdfWriter;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.geom.Line2D;
import java.awt.geom.Rectangle2D;
import java.io.ByteArrayOutputStream;
import java.util.Locale;
import java.util.Map;

/**
 * The measuring card: a printed square of known size that gives a photo its scale.
 *
 * <p>A photo of a box says nothing about how large the box is. With this card lying flat on a
 * face of the box, the card's four corners say where that face is in space, and every distance
 * on the face can be read off the photo ({@link Measure}).
 *
 * <p>The card is a black square frame, {@link #SIDE_MM} on its outside, on white, with a QR code
 * in its middle that says what it is and how large ({@link #payload}). All of it is described in
 * millimetres from the middle of the card, x to the right and y down.
 */
public final class MeasureCard {
    private MeasureCard() {
    }

    /** The outside of the black frame, in millimetres. */
    public static final double SIDE_MM = 150;
    /** How thick the frame is. */
    public static final double FRAME_MM = 10;
    /** The side of the code in the middle, its own white border not counted. */
    public static final double CODE_MM = 100;
    /** The white that must stay around the frame when the card is cut out. */
    public static final double MARGIN_MM = 12;
    /** What the code of a card starts with. */
    public static final String PREFIX = "WCM1 ";

    private static final double MM_PER_POINT = 25.4 / 72;

    /** What the code in the middle of a card of this size says. */
    public static String payload(double sideMm) {
        return PREFIX + (sideMm == Math.rint(sideMm) ? String.valueOf((long) sideMm) : String.valueOf(sideMm));
    }

    /** The side of the card a code speaks of, in millimetres; null when it is not the code of a card. */
    public static Double sideOf(String text) {
        if (text == null || !text.startsWith(PREFIX)) {
            return null;
        }
        try {
            double side = Double.parseDouble(text.substring(PREFIX.length()).trim());
            return side >= 20 && side <= 1000 ? side : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** The squares of the card's code, without a border: {@code true} is black. */
    static BitMatrix code() {
        try {
            return new QRCodeWriter().encode(payload(SIDE_MM), BarcodeFormat.QR_CODE, 0, 0,
                    // version 2 and not the smallest: it has the fourth mark a reader needs to read a code seen at an angle
                    Map.of(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.H, EncodeHintType.MARGIN, 0, EncodeHintType.QR_VERSION, 2));
        } catch (WriterException e) {
            throw new IllegalStateException("The code of the measuring card could not be made.", e);
        }
    }

    /**
     * Where the middles of the code's three corner marks are on the card, in millimetres from its
     * middle: top left, top right, bottom left.
     */
    static double[][] marks() {
        double module = CODE_MM / code().getWidth();
        double at = CODE_MM / 2 - 3.5 * module;
        return new double[][] {{-at, -at}, {at, -at}, {-at, at}};
    }

    /**
     * Draw the card: one unit of the graphics is one millimetre, its middle is at the origin.
     * Frame, code and the white around them ({@link #MARGIN_MM}); nothing else.
     */
    public static void paint(Graphics2D g) {
        double half = SIDE_MM / 2;
        double white = half + MARGIN_MM;
        g.setColor(Color.WHITE);
        g.fill(new Rectangle2D.Double(-white, -white, 2 * white, 2 * white));
        g.setColor(Color.BLACK);
        g.fill(new Rectangle2D.Double(-half, -half, SIDE_MM, SIDE_MM));
        g.setColor(Color.WHITE);
        double inner = half - FRAME_MM;
        g.fill(new Rectangle2D.Double(-inner, -inner, 2 * inner, 2 * inner));
        g.setColor(Color.BLACK);
        BitMatrix m = code();
        double module = CODE_MM / m.getWidth();
        for (int y = 0; y < m.getHeight(); y++) {
            for (int x = 0; x < m.getWidth(); x++) {
                if (m.get(x, y)) {
                    // a hair wider than a square, so that no white line shows between two black ones
                    g.fill(new Rectangle2D.Double(-CODE_MM / 2 + x * module, -CODE_MM / 2 + y * module, module * 1.01, module * 1.01));
                }
            }
        }
    }

    /** The paper a card is printed on: its name and size in points. */
    public enum Paper {
        LETTER("Letter", 612, 792), A4("A4", 595.276f, 841.89f);

        final String title;
        final float width;
        final float height;

        Paper(String title, float width, float height) {
            this.title = title;
            this.width = width;
            this.height = height;
        }

        public static Paper of(Object name) {
            return name != null && "a4".equals(String.valueOf(name).toLowerCase(Locale.ROOT)) ? A4 : LETTER;
        }
    }

    /** Where the middle of the card is on the page, in millimetres from its top left corner. */
    static double[] middle(Paper paper) {
        return new double[] {paper.width * MM_PER_POINT / 2, 16 + MARGIN_MM + SIDE_MM / 2};
    }

    /** The length of the check line on the page, in millimetres, and of the one in inches. */
    static final double RULER_MM = 100;
    static final double RULER_IN = 4;

    /**
     * The page to print: the card, a line of exactly 100 mm and one of exactly 4 in to check the
     * print against a ruler, and how to use it. One page of a PDF.
     */
    public static byte[] pdf(Paper paper) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Document doc = new Document(new Rectangle(paper.width, paper.height), 0, 0, 0, 0);
        try {
            PdfWriter writer = PdfWriter.getInstance(doc, out);
            doc.addTitle("WarehouseCube measuring card");
            doc.open();
            PdfContentByte cb = writer.getDirectContent();
            Graphics2D g = cb.createGraphics(paper.width, paper.height);
            try {
                g.scale(1 / MM_PER_POINT, 1 / MM_PER_POINT);          // from here on: millimetres, from the top left corner
                page(g, paper);
            } finally {
                g.dispose();
            }
            doc.close();
        } catch (DocumentException e) {
            throw new IllegalStateException("The measuring card could not be written.", e);
        }
        return out.toByteArray();
    }

    static void page(Graphics2D g, Paper paper) {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        double w = paper.width * MM_PER_POINT;
        double[] mid = middle(paper);
        AffineTransform before = g.getTransform();
        g.translate(mid[0], mid[1]);
        paint(g);
        // where to cut, for whoever wants a card and not a sheet
        g.setColor(new Color(150, 150, 150));
        g.setStroke(new BasicStroke(0.2f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10, new float[] {2, 2}, 0));
        double cut = SIDE_MM / 2 + MARGIN_MM;
        g.draw(new Rectangle2D.Double(-cut, -cut, 2 * cut, 2 * cut));
        g.setTransform(before);

        double left = 20;
        double y = mid[1] + cut + 9;
        g.setColor(Color.BLACK);
        text(g, "WarehouseCube measuring card · " + tidy(SIDE_MM) + " mm (" + tidy(SIDE_MM / 25.4) + " in)", left, y, 4.6f, true);
        y += 7;
        text(g, "Print at 100 % (\"actual size\", not \"fit to page\"). Then check the print with a ruler:", left, y, 3.4f, false);
        y += 9;
        ruler(g, left, y, RULER_MM, 10, "this line must be exactly 100 mm long");
        y += 12;
        ruler(g, left, y, RULER_IN * 25.4, 25.4, "this line must be exactly 4 in long");
        y += 11;
        String[] lines = {
            "If a line is longer or shorter than it says, every size measured with this card is wrong by as much: print it again.",
            "1. Lay the card flat on a face of the box or pallet: no fold, no bend, the black frame not covered. Tape or hold it.",
            "2. Photograph the whole face with the card on it, as straight on as you can. All four corners of the face must show.",
            "3. Move the card to a face beside it and photograph that face the same way. Two faces give length, width and height.",
            "The card may be cut out along the dotted line; the white around the black frame must stay.",
            "A size from a photo is a measurement with an error of its own. Check what the page shows before you use it."};
        for (String line : lines) {
            if (y < paper.height * MM_PER_POINT - 8) {
                text(g, line, left, y, 3.0f, false);
            }
            y += 5;
        }
        g.setColor(new Color(120, 120, 120));
        text(g, paper.title, w - 20 - 12, mid[1] + cut + 9, 3.0f, false);
    }

    private static void ruler(Graphics2D g, double x, double y, double length, double tick, String says) {
        g.setColor(Color.BLACK);
        g.setStroke(new BasicStroke(0.3f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER));
        g.draw(new Line2D.Double(x, y, x + length, y));
        for (int i = 0; i * tick <= length + 1e-6; i++) {
            boolean end = i == 0 || Math.abs(i * tick - length) < 1e-6;
            g.draw(new Line2D.Double(x + i * tick, y - (end ? 3 : 1.5), x + i * tick, y + (end ? 3 : 1.5)));
        }
        text(g, says, x + length + 4, y + 1.1, 3.2f, false);
    }

    private static void text(Graphics2D g, String words, double x, double y, float sizeMm, boolean bold) {
        g.setFont(new Font(Font.SANS_SERIF, bold ? Font.BOLD : Font.PLAIN, 1).deriveFont(sizeMm));
        g.drawString(words, (float) x, (float) y);
    }

    private static String tidy(double v) {
        String s = String.format(Locale.ROOT, "%.2f", v);
        return s.contains(".") ? s.replaceAll("0+$", "").replaceAll("\\.$", "") : s;
    }
}
