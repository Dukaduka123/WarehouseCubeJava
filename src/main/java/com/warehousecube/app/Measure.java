package com.warehousecube.app;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.LuminanceSource;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.ReaderException;
import com.google.zxing.Result;
import com.google.zxing.ResultPoint;
import com.google.zxing.common.GlobalHistogramBinarizer;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.multi.GenericMultipleBarcodeReader;
import com.google.zxing.multi.qrcode.QRCodeMultiReader;
import com.google.zxing.qrcode.QRCodeReader;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.imageio.ImageIO;

/**
 * The size of a face of a box, from one photo with the {@link MeasureCard} lying on that face.
 *
 * <p>How it works. The card is a square of known size. Its four corners in the photo fix the
 * projection between the plane the card lies in and the picture (a homography), so every point
 * of the picture that is on that plane has a place on it in millimetres. The face the card lies
 * on is in that plane: the distances between its corners are its size. Nothing else in the photo
 * is in that plane, and nothing else can be measured from it.
 *
 * <p>Three steps, each usable alone: {@link #card} finds the card (the code in its middle with
 * the barcode reader, then the outside of its black frame to a fraction of a pixel);
 * {@link #face} proposes the outline of the face around the card, a proposal that a person
 * checks and corrects; {@link #size} turns four corners into two lengths and says how far
 * these may be off.
 *
 * <p>Coordinates of the picture are pixels, x to the right and y down, the middle of the top
 * left pixel at (0, 0). Lengths are millimetres.
 */
public final class Measure {
    private Measure() {
    }

    /** The picture cannot be measured, and why, in words for the loader. */
    public static final class Refused extends RuntimeException {
        private static final long serialVersionUID = 1L;
        private final String code;

        Refused(String code, String why) {
            super(why);
            this.code = code;
        }

        /** "picture", "no_card", "card_small", "card_steep" or "card_unclear". */
        public String code() {
            return code;
        }
    }

    /** The card must be at least this many pixels on its shortest side. */
    public static final double MIN_CARD_PX = 60;
    /** The card may be tilted away from the camera by at most this many degrees. */
    public static final double MAX_TILT = 62;
    /** From this tilt on the result carries a warning. */
    public static final double WARN_TILT = 45;
    /** The largest picture that is looked at, on its longer side; a larger one is made smaller first. */
    public static final int MAX_SIDE = 2000;

    static final String NO_CARD = "The measuring card was not found in the photo. It must lie flat on the face, all of it in the picture, "
            + "not covered and not in a hard shadow or glare.";

    // ------------------------------------------------------------------ pictures

    /** A picture in shades of grey, 0 (black) to 255. */
    public static final class Gray {
        final int w;
        final int h;
        final float[] v;
        /** How red against blue each pixel is, around 128: tells brown board from a grey floor of the same brightness. Null when not known. */
        float[] hue;

        Gray(int w, int h) {
            this.w = w;
            this.h = h;
            this.v = new float[w * h];
        }

        public int width() {
            return w;
        }

        public int height() {
            return h;
        }

        /** The grey at a place between pixels; outside the picture, the grey of its edge. */
        float at(double x, double y) {
            return at(v, x, y);
        }

        float hueAt(double x, double y) {
            return hue == null ? 128 : at(hue, x, y);
        }

        private float at(float[] v, double x, double y) {
            if (x < 0) {
                x = 0;
            } else if (x > w - 1) {
                x = w - 1;
            }
            if (y < 0) {
                y = 0;
            } else if (y > h - 1) {
                y = h - 1;
            }
            int x0 = (int) x;
            int y0 = (int) y;
            int x1 = Math.min(x0 + 1, w - 1);
            int y1 = Math.min(y0 + 1, h - 1);
            float fx = (float) (x - x0);
            float fy = (float) (y - y0);
            float a = v[y0 * w + x0] * (1 - fx) + v[y0 * w + x1] * fx;
            float b = v[y1 * w + x0] * (1 - fx) + v[y1 * w + x1] * fx;
            return a * (1 - fy) + b * fy;
        }

        boolean inside(double x, double y) {
            return x >= 0 && y >= 0 && x <= w - 1 && y <= h - 1;
        }
    }

    /** Read a photo (JPEG or PNG). */
    public static BufferedImage read(byte[] bytes) {
        BufferedImage image;
        try {
            image = ImageIO.read(new ByteArrayInputStream(bytes));
        } catch (IOException | RuntimeException e) {
            image = null;
        }
        if (image == null || image.getWidth() < 200 || image.getHeight() < 200) {
            throw new Refused("picture", "The photo could not be read. Take it again.");
        }
        if ((long) image.getWidth() * image.getHeight() > 40_000_000L) {
            throw new Refused("picture", "The photo is too large.");
        }
        return image;
    }

    /** The picture in grey. */
    public static Gray gray(BufferedImage image) {
        int w = image.getWidth();
        int h = image.getHeight();
        Gray g = new Gray(w, h);
        g.hue = new float[w * h];
        int[] row = new int[w];
        for (int y = 0; y < h; y++) {
            image.getRGB(0, y, w, 1, row, 0, w);
            for (int x = 0; x < w; x++) {
                int p = row[x];
                g.v[y * w + x] = 0.299f * ((p >> 16) & 255) + 0.587f * ((p >> 8) & 255) + 0.114f * (p & 255);
                g.hue[y * w + x] = 128 + (((p >> 16) & 255) - (p & 255)) / 2f;
            }
        }
        return g;
    }

    /** The picture at half its size, each pixel the mean of four. */
    static Gray half(Gray g) {
        Gray out = new Gray(g.w / 2, g.h / 2);
        for (int y = 0; y < out.h; y++) {
            for (int x = 0; x < out.w; x++) {
                int i = 2 * y * g.w + 2 * x;
                out.v[y * out.w + x] = (g.v[i] + g.v[i + 1] + g.v[i + g.w] + g.v[i + g.w + 1]) / 4;
            }
        }
        return out;
    }

    /** The picture at twice its size. */
    static Gray twice(Gray g) {
        Gray out = new Gray(g.w * 2, g.h * 2);
        for (int y = 0; y < out.h; y++) {
            for (int x = 0; x < out.w; x++) {
                out.v[y * out.w + x] = g.at((x - 0.5) / 2, (y - 0.5) / 2);
            }
        }
        return out;
    }

    /** A grey picture as the barcode reader wants it. */
    private static final class Source extends LuminanceSource {
        private final byte[] data;

        Source(Gray g, boolean stretch) {
            super(g.w, g.h);
            data = new byte[g.w * g.h];
            float lo = 0;
            float scale = 1;
            if (stretch) {
                float[] sorted = new float[Math.max(1, g.v.length / 16)];
                for (int i = 0; i < sorted.length; i++) {
                    sorted[i] = g.v[i * 16];
                }
                Arrays.sort(sorted);
                lo = sorted[(int) (sorted.length * 0.02)];
                float hi = sorted[(int) (sorted.length * 0.98)];
                scale = hi - lo > 20 ? 255 / (hi - lo) : 1;
            }
            for (int i = 0; i < data.length; i++) {
                data[i] = (byte) Math.max(0, Math.min(255, Math.round((g.v[i] - lo) * scale)));
            }
        }

        @Override
        public byte[] getRow(int y, byte[] row) {
            int w = getWidth();
            if (row == null || row.length < w) {
                row = new byte[w];
            }
            System.arraycopy(data, y * w, row, 0, w);
            return row;
        }

        @Override
        public byte[] getMatrix() {
            return data;
        }
    }

    // ------------------------------------------------------------------ projections

    /** The projection that takes four points to four points: nine numbers, row by row. Null when the points allow none. */
    static double[] projection(double[][] from, double[][] to) {
        double[][] m = new double[8][9];
        for (int i = 0; i < 4; i++) {
            double x = from[i][0];
            double y = from[i][1];
            double u = to[i][0];
            double v = to[i][1];
            m[2 * i] = new double[] {x, y, 1, 0, 0, 0, -u * x, -u * y, u};
            m[2 * i + 1] = new double[] {0, 0, 0, x, y, 1, -v * x, -v * y, v};
        }
        for (int c = 0; c < 8; c++) {
            int best = c;
            for (int r = c + 1; r < 8; r++) {
                if (Math.abs(m[r][c]) > Math.abs(m[best][c])) {
                    best = r;
                }
            }
            if (Math.abs(m[best][c]) < 1e-12) {
                return null;
            }
            double[] swap = m[c];
            m[c] = m[best];
            m[best] = swap;
            for (int r = 0; r < 8; r++) {
                if (r != c) {
                    double f = m[r][c] / m[c][c];
                    for (int k = c; k < 9; k++) {
                        m[r][k] -= f * m[c][k];
                    }
                }
            }
        }
        double[] p = new double[9];
        for (int i = 0; i < 8; i++) {
            p[i] = m[i][8] / m[i][i];
        }
        p[8] = 1;
        return p;
    }

    static double[] apply(double[] p, double x, double y) {
        double w = p[6] * x + p[7] * y + p[8];
        return new double[] {(p[0] * x + p[1] * y + p[2]) / w, (p[3] * x + p[4] * y + p[5]) / w};
    }

    /** The third number of a projected point: its sign says on which side of the horizon the point is. */
    private static double depth(double[] p, double x, double y) {
        return p[6] * x + p[7] * y + p[8];
    }

    static double[] inverse(double[] p) {
        double a = p[0], b = p[1], c = p[2], d = p[3], e = p[4], f = p[5], g = p[6], h = p[7], i = p[8];
        double det = a * (e * i - f * h) - b * (d * i - f * g) + c * (d * h - e * g);
        if (Math.abs(det) < 1e-18) {
            return null;
        }
        double[] q = {(e * i - f * h), (c * h - b * i), (b * f - c * e), (f * g - d * i), (a * i - c * g), (c * d - a * f),
            (d * h - e * g), (b * g - a * h), (a * e - b * d)};
        for (int k = 0; k < 9; k++) {
            q[k] /= det;
        }
        return q;
    }

    private static double dist(double[] a, double[] b) {
        return Math.hypot(a[0] - b[0], a[1] - b[1]);
    }

    // ------------------------------------------------------------------ the card

    /**
     * The card as it was found in a picture.
     *
     * @param sideMm   the outside of its frame, as its code says
     * @param corners  the four outer corners of the frame in the picture, in the order of the card's own top left, top right,
     *                 bottom right, bottom left
     * @param toImage  the projection from the card's plane (millimetres from its middle) to the picture
     * @param smallPx  its shortest side in the picture, in pixels
     * @param tilt     how far its plane is turned away from the camera, in degrees (0: seen straight on)
     */
    public record Card(double sideMm, double[][] corners, double[] toImage, double smallPx, double tilt) {
        /** The projection from the picture to the card's plane. */
        public double[] toPlane() {
            return inverse(toImage);
        }
    }

    /** The card of four corners someone gives (a card found before): the same checks, nothing looked for. */
    public static Card cardOf(double sideMm, double[][] corners) {
        double half = sideMm / 2;
        double[] toImage = projection(new double[][] {{-half, -half}, {half, -half}, {half, half}, {-half, half}}, corners);
        if (toImage == null || inverse(toImage) == null) {
            throw new Refused("card_unclear", "The corners of the card do not make a square seen in space.");
        }
        double small = Double.MAX_VALUE;
        for (int i = 0; i < 4; i++) {
            small = Math.min(small, dist(corners[i], corners[(i + 1) % 4]));
        }
        // how a small square in the middle of the card is squeezed: the cosine of the tilt
        double[] o = apply(toImage, 0, 0);
        double[] ex = apply(toImage, 1, 0);
        double[] ey = apply(toImage, 0, 1);
        double a = ex[0] - o[0], c = ex[1] - o[1], b = ey[0] - o[0], d = ey[1] - o[1];
        double s1 = a * a + b * b + c * c + d * d;
        double s2 = Math.sqrt(Math.max(0, s1 * s1 - 4 * (a * d - b * c) * (a * d - b * c)));
        double large = Math.sqrt((s1 + s2) / 2);
        double little = Math.sqrt(Math.max(0, (s1 - s2) / 2));
        double tilt = Math.toDegrees(Math.acos(Math.max(0, Math.min(1, large > 0 ? little / large : 0))));
        return new Card(sideMm, corners, toImage, small, tilt);
    }

    /** The codes of measuring cards in the picture: side and the middles of the three corner marks (top left, top right, bottom left). */
    private static List<double[]> cardCodes(Gray g) {
        List<double[]> found = new ArrayList<>();
        Map<DecodeHintType, Object> hints = new EnumMap<>(DecodeHintType.class);
        hints.put(DecodeHintType.TRY_HARDER, Boolean.TRUE);
        Gray small = g;
        double scale = 1;
        // the picture as it is, at half and a quarter of its size, and at twice its size for a card that is small in it;
        // each of them three ways of telling black from white: one of them usually reads
        for (int attempt = 0; attempt < 12 && found.isEmpty(); attempt++) {
            if (attempt == 3 || attempt == 6) {
                if (small.w < 400 || small.h < 400) {
                    attempt = 8;
                } else {
                    small = half(small);
                    scale *= 2;
                }
            }
            if (attempt == 9) {
                if ((long) g.w * g.h > 6_000_000L) {
                    break;
                }
                small = twice(g);
                scale = 0.5;
            }
            Source source = new Source(small, attempt % 3 == 1);
            BinaryBitmap bitmap = new BinaryBitmap(attempt % 3 == 2 ? new GlobalHistogramBinarizer(source) : new HybridBinarizer(source));
            List<Result> results = new ArrayList<>();
            try {
                results.addAll(Arrays.asList(new QRCodeMultiReader().decodeMultiple(bitmap, hints)));
            } catch (ReaderException | RuntimeException e) {
                // none this way
            }
            if (results.isEmpty()) {
                try {
                    results.add(new QRCodeReader().decode(bitmap, hints));
                } catch (ReaderException | RuntimeException e) {
                    // none this way either
                }
            }
            for (Result r : results) {
                Double side = MeasureCard.sideOf(r.getText());
                ResultPoint[] p = r.getResultPoints();
                if (side != null && p != null && p.length >= 3) {
                    // the reader names them bottom left, top left, top right; half a pixel: it counts from the pixel's corner
                    found.add(new double[] {side, p[1].getX() * scale - 0.5, p[1].getY() * scale - 0.5, p[2].getX() * scale - 0.5,
                        p[2].getY() * scale - 0.5, p[0].getX() * scale - 0.5, p[0].getY() * scale - 0.5});
                }
            }
        }
        return found;
    }

    /** Find the measuring card. Throws {@link Refused} when there is none or it cannot be used. */
    public static Card card(Gray g) {
        List<double[]> codes = cardCodes(g);
        if (codes.isEmpty()) {
            throw new Refused("no_card", NO_CARD);
        }
        Refused last = null;
        for (double[] code : codes) {
            try {
                return frame(g, code);
            } catch (Refused e) {
                last = e;
            }
        }
        throw last;
    }

    /** From the code in the middle to the outside of the frame. */
    private static Card frame(Gray g, double[] code) {
        double side = code[0];
        double k = side / MeasureCard.SIDE_MM;                 // a card printed at another size keeps its proportions
        double[][] marks = MeasureCard.marks();
        // the three marks give the card as a parallelogram: good enough to know where to look for the frame
        double[] tl = {code[1], code[2]};
        double[] tr = {code[3], code[4]};
        double[] bl = {code[5], code[6]};
        double mx = marks[1][0] * k;
        double[] br = {tr[0] + bl[0] - tl[0], tr[1] + bl[1] - tl[1]};
        double[] first = projection(new double[][] {{-mx, -mx}, {mx, -mx}, {mx, mx}, {-mx, mx}}, new double[][] {tl, tr, br, bl});
        if (first == null) {
            throw new Refused("card_unclear", NO_CARD);
        }
        double half = side / 2;
        double frame = MeasureCard.FRAME_MM * k;
        double[][] corners = edges(g, first, half, 0.69 * half, 1.3 * half, frame, 28, 0.78);
        if (corners == null) {
            throw new Refused("card_unclear", "The measuring card is in the photo, but its black frame is not clear all the way round. "
                    + "Nothing may cover it, and it must lie flat.");
        }
        double[][] plane = {{-half, -half}, {half, -half}, {half, half}, {-half, half}};
        for (int pass = 0; pass < 2; pass++) {
            double[] better = projection(plane, corners);
            double[][] again = better == null ? null : edges(g, better, half, half - 0.7 * frame, half + 0.7 * frame, 0, 72, 0.9);
            if (again == null) {
                break;
            }
            corners = again;
        }
        Card card = cardOf(side, corners);
        // the code must sit where the frame says it does: otherwise the frame is something else
        for (int i = 0; i < 3; i++) {
            double[] at = apply(card.toImage(), marks[i][0] * k, marks[i][1] * k);
            if (Math.hypot(at[0] - code[1 + 2 * i], at[1] - code[2 + 2 * i]) > 0.09 * card.smallPx() + 3) {
                throw new Refused("card_unclear", "The measuring card is in the photo, but its black frame is not clear all the way round. "
                        + "Nothing may cover it, and it must lie flat.");
            }
        }
        if (card.smallPx() < MIN_CARD_PX) {
            throw new Refused("card_small", "The measuring card is too small in the photo to measure with (" + Math.round(card.smallPx())
                    + " pixels; it needs " + Math.round(MIN_CARD_PX) + "). Go closer, or use a larger card for a face this large.");
        }
        if (card.tilt() > MAX_TILT) {
            throw new Refused("card_steep", "The face is seen at too steep an angle (" + Math.round(card.tilt())
                    + "° away from straight on). Photograph it more from the front.");
        }
        return card;
    }

    /**
     * The four outer corners of the frame. Along each side, lines are laid across the frame from
     * {@code from} to {@code to} millimetres out of the middle; on each the place is found where
     * black turns to white going outward; a straight line is put through these places; the
     * corners are where the lines meet. With {@code band} (the thickness of the frame) the place
     * looked for is the outer end of a black band of that thickness, which tells the frame from
     * the code inside it.
     */
    private static double[][] edges(Gray g, double[] toImage, double half, double from, double to, double band, int samples, double along) {
        double[][] normals = {{0, -1}, {1, 0}, {0, 1}, {-1, 0}};
        double[][] lines = new double[4][];
        for (int s = 0; s < 4; s++) {
            double nx = normals[s][0];
            double ny = normals[s][1];
            List<double[]> points = new ArrayList<>();
            for (int i = 0; i < samples; i++) {
                double t = (-1 + 2 * (i + 0.5) / samples) * along * half;
                double ax = -ny * t + nx * from, ay = nx * t + ny * from;
                double bx = -ny * t + nx * to, by = nx * t + ny * to;
                double[] a = apply(toImage, ax, ay);
                double[] b = apply(toImage, bx, by);
                double length = dist(a, b);
                int n = (int) Math.ceil(length / 0.5);
                if (n < 8 || n > 4000) {
                    continue;
                }
                float[] line = new float[n + 1];
                boolean outside = false;
                for (int j = 0; j <= n; j++) {
                    double x = a[0] + (b[0] - a[0]) * j / n;
                    double y = a[1] + (b[1] - a[1]) * j / n;
                    outside |= !g.inside(x, y);
                    line[j] = g.at(x, y);
                }
                if (outside) {
                    continue;
                }
                float lo = Float.MAX_VALUE;
                float hi = -Float.MAX_VALUE;
                for (float value : line) {
                    lo = Math.min(lo, value);
                    hi = Math.max(hi, value);
                }
                if (hi - lo < 24) {
                    continue;                                   // no black and white here
                }
                int reach = Math.max(2, Math.min(6, n / 16));
                float[] rise = new float[n + 1];                // how much lighter it gets going outward
                for (int j = reach; j <= n - reach; j++) {
                    float sum = 0;
                    for (int r = 1; r <= reach; r++) {
                        sum += line[j + r] - line[j - r];
                    }
                    rise[j] = sum / reach;
                }
                int back = band > 0 ? (int) Math.round(band / (to - from) * n) : 0;
                int best = -1;
                float bestScore = 0;
                for (int j = reach + back; j <= n - reach; j++) {
                    float score = back > 0 ? Math.min(rise[j], -rise[j - back]) : rise[j];
                    if (score > bestScore) {
                        bestScore = score;
                        best = j;
                    }
                }
                if (best < 1 || best >= n || bestScore < 0.25f * (hi - lo)) {
                    continue;
                }
                if (back > 0) {                                 // the exact place: the steepest rise nearby
                    int top = best;
                    for (int j = Math.max(reach, best - back / 3); j <= Math.min(n - reach, best + back / 3); j++) {
                        if (rise[j] > rise[top]) {
                            top = j;
                        }
                    }
                    best = top;
                }
                if (best < 1 || best >= n) {
                    continue;
                }
                double denominator = rise[best - 1] - 2 * rise[best] + rise[best + 1];
                double shift = Math.abs(denominator) > 1e-6 ? 0.5 * (rise[best - 1] - rise[best + 1]) / denominator : 0;
                double at = (best + Math.max(-0.5, Math.min(0.5, shift))) / n;
                points.add(new double[] {a[0] + (b[0] - a[0]) * at, a[1] + (b[1] - a[1]) * at});
            }
            lines[s] = line(points, samples);
            if (lines[s] == null) {
                return null;
            }
        }
        double[][] corners = new double[4][];
        int[][] meet = {{3, 0}, {0, 1}, {1, 2}, {2, 3}};
        for (int c = 0; c < 4; c++) {
            corners[c] = cross(lines[meet[c][0]], lines[meet[c][1]]);
            if (corners[c] == null) {
                return null;
            }
        }
        return corners;
    }

    /** The straight line through points, the ones that lie off it left out: a, b, c of ax + by = c with a² + b² = 1. Null when too few agree. */
    private static double[] line(List<double[]> points, int asked) {
        List<double[]> kept = new ArrayList<>(points);
        double[] fit = null;
        for (int round = 0; round < 5; round++) {
            if (kept.size() < Math.max(6, asked * 0.45)) {
                return null;
            }
            double mx = 0, my = 0;
            for (double[] p : kept) {
                mx += p[0];
                my += p[1];
            }
            mx /= kept.size();
            my /= kept.size();
            double sxx = 0, sxy = 0, syy = 0;
            for (double[] p : kept) {
                sxx += (p[0] - mx) * (p[0] - mx);
                sxy += (p[0] - mx) * (p[1] - my);
                syy += (p[1] - my) * (p[1] - my);
            }
            double angle = 0.5 * Math.atan2(2 * sxy, sxx - syy);           // the direction of the line
            double a = -Math.sin(angle), b = Math.cos(angle);
            fit = new double[] {a, b, a * mx + b * my};
            double[] off = new double[kept.size()];
            for (int i = 0; i < off.length; i++) {
                off[i] = Math.abs(a * kept.get(i)[0] + b * kept.get(i)[1] - fit[2]);
            }
            double[] sorted = off.clone();
            Arrays.sort(sorted);
            double limit = Math.max(0.6, 3 * sorted[sorted.length / 2]);
            List<double[]> next = new ArrayList<>();
            for (int i = 0; i < off.length; i++) {
                if (off[i] <= limit) {
                    next.add(kept.get(i));
                }
            }
            if (next.size() == kept.size()) {
                break;
            }
            kept = next;
        }
        return fit;
    }

    private static double[] cross(double[] l, double[] m) {
        double det = l[0] * m[1] - l[1] * m[0];
        if (Math.abs(det) < 1e-9) {
            return null;
        }
        return new double[] {(l[2] * m[1] - l[1] * m[2]) / det, (l[0] * m[2] - l[2] * m[0]) / det};
    }

    // ------------------------------------------------------------------ the size

    /**
     * Two lengths of a face.
     *
     * @param aMm     the side from the first corner to the second (and its opposite), in millimetres
     * @param bMm     the side from the second corner to the third (and its opposite)
     * @param aOffMm  how far {@code aMm} may be off, by this picture alone
     * @param bOffMm  the same for {@code bMm}
     * @param notes   what the loader should know before trusting it; empty when nothing stands out
     * @param rough   true when the measurement is too uncertain to be offered without a clear warning
     */
    public record Size(double aMm, double bMm, double aOffMm, double bOffMm, List<String> notes, boolean rough) {
    }

    /** How exactly a corner of the card is found, and how exactly a person or the outline places a corner of the face, in pixels. */
    static final double CARD_PX = 0.4;
    static final double CORNER_PX = 2.0;

    /**
     * The size of the face whose four corners are these points of the picture, in order round
     * the face. The corners must be on the plane the card lies on.
     */
    public static Size size(Card card, double[][] corners) {
        return size(card, corners, CARD_PX);
    }

    /** {@code cardPx}: how exactly the corners of the card are known, in pixels (a card marked by hand is known less exactly). */
    public static Size size(Card card, double[][] corners, double cardPx) {
        double[] sides = sides(card.toImage(), corners);
        if (sides == null) {
            throw new Refused("corners", "These corners cannot be measured: one of them is beyond where the face's plane ends in the photo.");
        }
        // what moving each corner of the card and of the face by its uncertainty does to the two lengths
        double va = 0;
        double vb = 0;
        double half = card.sideMm() / 2;
        double[][] plane = {{-half, -half}, {half, -half}, {half, half}, {-half, half}};
        for (int which = 0; which < 2; which++) {
            double step = which == 0 ? cardPx : CORNER_PX;
            for (int i = 0; i < 8; i++) {
                double[][] cardCorners = copy(card.corners());
                double[][] faceCorners = copy(corners);
                (which == 0 ? cardCorners : faceCorners)[i / 2][i % 2] += step;
                double[] moved = which == 0 ? projection(plane, cardCorners) : card.toImage();
                double[] s = moved == null ? null : sides(moved, faceCorners);
                if (s == null) {
                    va += sides[0] * sides[0];
                    vb += sides[1] * sides[1];
                } else {
                    va += (s[0] - sides[0]) * (s[0] - sides[0]);
                    vb += (s[1] - sides[1]) * (s[1] - sides[1]);
                }
            }
        }
        // and what no picture can see: the print being a hair off, the card not lying perfectly flat
        double aOff = Math.sqrt(va) + 0.004 * sides[0] + 1;
        double bOff = Math.sqrt(vb) + 0.004 * sides[1] + 1;
        List<String> notes = new ArrayList<>();
        boolean rough = false;
        if (Math.max(aOff / sides[0], bOff / sides[1]) > 0.06) {
            rough = true;
            notes.add("This is a rough measurement: the card is small in the photo for a face this large, or seen at an angle. "
                    + "Go closer, photograph straighter, or use a tape measure.");
        } else if (card.tilt() > WARN_TILT) {
            notes.add("The face is seen at an angle of " + Math.round(card.tilt()) + "°. A photo taken more from the front measures better.");
        }
        if (sides[2] > 0.035 || sides[3] > 4) {
            notes.add("These four corners do not make a rectangle on the card's plane. Check the corners, and that the card lies flat on this face.");
        }
        return new Size(sides[0], sides[1], aOff, bOff, notes, rough);
    }

    private static double[][] copy(double[][] p) {
        double[][] out = new double[p.length][];
        for (int i = 0; i < p.length; i++) {
            out[i] = p[i].clone();
        }
        return out;
    }

    /**
     * The two lengths of a four-cornered outline on the card's plane, how much opposite sides
     * differ (as a share), and how far its angles are from square (degrees). Null when a corner
     * is not on the visible side of the plane.
     */
    private static double[] sides(double[] toImage, double[][] corners) {
        double[] toPlane = inverse(toImage);
        if (toPlane == null) {
            return null;
        }
        double sign = Math.signum(depth(toPlane, apply(toImage, 0, 0)[0], apply(toImage, 0, 0)[1]));
        double[][] p = new double[4][];
        for (int i = 0; i < 4; i++) {
            if (Math.signum(depth(toPlane, corners[i][0], corners[i][1])) != sign) {
                return null;
            }
            p[i] = apply(toPlane, corners[i][0], corners[i][1]);
        }
        double a1 = dist(p[0], p[1]), a2 = dist(p[3], p[2]), b1 = dist(p[1], p[2]), b2 = dist(p[0], p[3]);
        double uneven = Math.max(Math.abs(a1 - a2) / Math.max(a1, a2), Math.abs(b1 - b2) / Math.max(b1, b2));
        double askew = 0;
        for (int i = 0; i < 4; i++) {
            double[] o = p[i], q = p[(i + 1) % 4], r = p[(i + 3) % 4];
            double cos = ((q[0] - o[0]) * (r[0] - o[0]) + (q[1] - o[1]) * (r[1] - o[1])) / (dist(o, q) * dist(o, r));
            askew = Math.max(askew, Math.abs(90 - Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, cos))))));
        }
        return new double[] {(a1 + a2) / 2, (b1 + b2) / 2, uneven, askew};
    }

    // ------------------------------------------------------------------ the outline of the face

    /**
     * A proposal for the outline of the face.
     *
     * @param corners   four corners in the picture, in order round the face, starting with the one that is top left in the photo
     * @param sure      false when a side was not found clearly: the loader must place the corners
     * @param why       what was doubtful, in words; empty when nothing was
     */
    public record Face(double[][] corners, boolean sure, String why) {
    }

    /**
     * Look for the rectangle around the card that is the face it lies on. The photo is laid flat
     * onto the card's plane first (there the face is a true rectangle and its sides are parallel),
     * turned so that the strongest lines run along the axes, and from the card outward the first
     * line that runs along most of the face is taken for each side.
     */
    public static Face face(Gray g, Card card) {
        double[] toImage = card.toImage();
        double[] toPlane = card.toPlane();
        double half = card.sideMm() / 2;
        double white = half + MeasureCard.MARGIN_MM * card.sideMm() / MeasureCard.SIDE_MM;
        double sign = Math.signum(depth(toPlane, apply(toImage, 0, 0)[0], apply(toImage, 0, 0)[1]));
        // how much of the plane the photo shows, no farther than 2.2 m from the card
        double reach = 2200;
        double far = white + 60;
        for (int i = 0; i <= 16; i++) {
            for (int j = 0; j <= 16; j++) {
                if (i == 0 || j == 0 || i == 16 || j == 16) {
                    double x = (g.w - 1) * i / 16.0;
                    double y = (g.h - 1) * j / 16.0;
                    if (Math.signum(depth(toPlane, x, y)) == sign) {
                        double[] p = apply(toPlane, x, y);
                        far = Math.max(far, Math.min(reach, Math.max(Math.abs(p[0]), Math.abs(p[1]))));
                    }
                }
            }
        }
        far = Math.min(reach, far * 1.45);                      // turned by up to 45°, a corner reaches farther
        double mm = Math.max(1.5, far / 330);                   // millimetres to a pixel of the flat picture
        int n = 2 * (int) Math.ceil(far / mm) + 1;
        Flat flat = flat(g, toImage, sign, n, mm, 0);
        double turn = turn(flat, white / mm + 3);
        if (Math.abs(turn) > 0.2) {
            flat = flat(g, toImage, sign, n, mm, turn);
        }
        double cos = Math.cos(Math.toRadians(turn));
        double sin = Math.sin(Math.toRadians(turn));
        int mid = n / 2;
        // the card in the flat picture: its corners turned, and the white around it
        double cardReach = (Math.abs(cos) + Math.abs(sin)) * white / mm;
        float paper = 0;                                        // the white of the card: between its frame and its code
        for (int c = 0; c < 4; c++) {
            double[] at = apply(toImage, (c % 2 == 0 ? -1 : 1) * 0.77 * half, (c < 2 ? -1 : 1) * 0.77 * half);
            paper += g.at(at[0], at[1]) / 4;
        }
        float[] limit = flat.limit();
        int start = (int) Math.ceil(cardReach) + 5;            // beyond the edge of the cut-out card and what it does to the pixels beside it
        // left, right, top, bottom: first along the card's own height and width, then along what was found
        int[] found = {mid - start, mid + start, mid - start, mid + start};
        double[] cover = new double[4];
        boolean[] atEnd = new boolean[4];
        for (int round = 0; round < 3; round++) {
            for (int s = 0; s < 4; s++) {
                boolean horizontal = s < 2;                    // looking along u for a line that runs along v
                int lo = found[horizontal ? 2 : 0];
                int hi = found[horizontal ? 3 : 1];
                if (round > 0) {
                    int trim = (int) Math.round((hi - lo) * 0.08);
                    lo += trim;
                    hi -= trim;
                }
                Side side = flat.side(horizontal, s % 2 == 1 ? 1 : -1, mid, start, lo, hi, limit[0], paper, (int) Math.round(185 / mm), mm);
                found[s] = side.at;
                cover[s] = side.cover;
                atEnd[s] = side.atEnd;
            }
        }
        // the flat picture is coarse: each side is now found exactly, in the photo itself
        double[] place = new double[4];
        for (int s = 0; s < 4; s++) {
            boolean horizontal = s < 2;
            double lo = (found[horizontal ? 2 : 0] - mid) * mm;
            double hi = (found[horizontal ? 3 : 1] - mid) * mm;
            place[s] = exact(g, toImage, cos, sin, horizontal, (found[s] - mid) * mm, lo + 0.1 * (hi - lo), hi - 0.1 * (hi - lo), Math.max(4.5 * mm, 6));
        }
        double[][] corners = new double[4][];
        int[][] order = {{0, 2}, {1, 2}, {1, 3}, {0, 3}};
        for (int c = 0; c < 4; c++) {
            double u = place[order[c][0]];
            double v = place[order[c][1]];
            corners[c] = apply(toImage, cos * u - sin * v, sin * u + cos * v);
        }
        corners = fromTopLeft(corners);
        List<String> doubts = new ArrayList<>();
        boolean cut = false;
        double least = 1;
        for (int s = 0; s < 4; s++) {
            cut |= atEnd[s];
            least = Math.min(least, cover[s]);
        }
        for (double[] corner : corners) {
            cut |= !g.inside(corner[0], corner[1]);
        }
        if (cut) {
            doubts.add("The face does not seem to be in the photo completely.");
        }
        if (least < 0.75) {
            doubts.add("Not every edge of the face shows clearly.");
        }
        return new Face(corners, doubts.isEmpty(), String.join(" ", doubts));
    }

    /**
     * Where exactly a side of the face is: across the place found in the flat picture, at many
     * places along it, the steepest change of grey in the photo; the middle one of them counts.
     * Millimetres on the card's plane, in the turned frame; {@code near} when too few agree.
     */
    private static double exact(Gray g, double[] toImage, double cos, double sin, boolean horizontal, double near, double lo, double hi, double reach) {
        List<Double> offsets = new ArrayList<>();
        for (int i = 0; i < 48; i++) {
            double along = lo + (hi - lo) * (i + 0.5) / 48;
            double[] a = turned(toImage, cos, sin, horizontal ? near - reach : along, horizontal ? along : near - reach);
            double[] b = turned(toImage, cos, sin, horizontal ? near + reach : along, horizontal ? along : near + reach);
            int n = (int) Math.ceil(dist(a, b) / 0.5);
            if (n < 8 || n > 2000 || !g.inside(a[0], a[1]) || !g.inside(b[0], b[1])) {
                continue;
            }
            float[] line = new float[n + 1];
            for (int j = 0; j <= n; j++) {
                line[j] = g.at(a[0] + (b[0] - a[0]) * j / n, a[1] + (b[1] - a[1]) * j / n);
            }
            int span = Math.max(2, Math.min(5, n / 10));
            int best = -1;
            float top = 0;
            float[] rise = new float[n + 1];
            for (int j = span; j <= n - span; j++) {
                float sum = 0;
                for (int r = 1; r <= span; r++) {
                    sum += line[j + r] - line[j - r];
                }
                rise[j] = Math.abs(sum / span);
                if (rise[j] > top) {
                    top = rise[j];
                    best = j;
                }
            }
            if (best <= span || best >= n - span || top < 5) {
                continue;
            }
            double denominator = rise[best - 1] - 2 * rise[best] + rise[best + 1];
            double shift = Math.abs(denominator) > 1e-6 ? 0.5 * (rise[best - 1] - rise[best + 1]) / denominator : 0;
            offsets.add(((best + Math.max(-0.5, Math.min(0.5, shift))) / n * 2 - 1) * reach);
        }
        if (offsets.size() < 16) {
            return near;
        }
        offsets.sort(null);
        return near + offsets.get(offsets.size() / 2);
    }

    private static double[] turned(double[] toImage, double cos, double sin, double u, double v) {
        return apply(toImage, cos * u - sin * v, sin * u + cos * v);
    }

    /** The same corners, starting with the one nearest the top left of the photo, going round clockwise as seen in the photo. */
    static double[][] fromTopLeft(double[][] corners) {
        double area = 0;
        for (int i = 0; i < 4; i++) {
            double[] p = corners[i], q = corners[(i + 1) % 4];
            area += p[0] * q[1] - q[0] * p[1];
        }
        double[][] round = corners;
        if (area < 0) {                                         // counter-clockwise on the screen: turn it round
            round = new double[][] {corners[0], corners[3], corners[2], corners[1]};
        }
        double minX = Double.MAX_VALUE, minY = Double.MAX_VALUE;
        for (double[] p : round) {
            minX = Math.min(minX, p[0]);
            minY = Math.min(minY, p[1]);
        }
        int first = 0;
        for (int i = 1; i < 4; i++) {
            if (Math.hypot(round[i][0] - minX, round[i][1] - minY) < Math.hypot(round[first][0] - minX, round[first][1] - minY)) {
                first = i;
            }
        }
        double[][] out = new double[4][];
        for (int i = 0; i < 4; i++) {
            out[i] = round[(first + i) % 4];
        }
        return out;
    }

    private record Side(int at, double cover, boolean atEnd) {
    }

    /** The photo laid flat on the card's plane: n × n pixels, the card's middle in the middle. NaN where the photo shows nothing. */
    private static final class Flat {
        final int n;
        final float[] v;
        final float[] hue;

        Flat(int n) {
            this.n = n;
            this.v = new float[n * n];
            this.hue = new float[n * n];
        }

        float hue(int u, int w) {
            return u < 0 || w < 0 || u >= n || w >= n ? Float.NaN : hue[w * n + u];
        }

        float get(int u, int w) {
            return u < 0 || w < 0 || u >= n || w >= n ? Float.NaN : v[w * n + u];
        }

        /** The mean grey around a place. */
        float mean(int u, int w, int r) {
            float sum = 0;
            int count = 0;
            for (int j = -r; j <= r; j++) {
                for (int i = -r; i <= r; i++) {
                    float value = get(u + i, w + j);
                    if (!Float.isNaN(value)) {
                        sum += value;
                        count++;
                    }
                }
            }
            return count == 0 ? Float.NaN : sum / count;
        }

        /** How strong a change of grey counts as an edge here: a share of the strong ones, never less than a little. */
        float[] limit() {
            float[] sample = new float[n * n / 4 + 1];
            int count = 0;
            for (int w = 2; w < n - 2; w += 2) {
                for (int u = 2; u < n - 2; u += 2) {
                    float a = get(u - 1, w), b = get(u + 1, w), c = get(u, w - 1), d = get(u, w + 1);
                    if (!Float.isNaN(a) && !Float.isNaN(b) && !Float.isNaN(c) && !Float.isNaN(d)) {
                        sample[count++] = Math.max(Math.abs(b - a), Math.abs(d - c));
                    }
                }
            }
            if (count < 50) {
                return new float[] {8};
            }
            Arrays.sort(sample, 0, count);
            return new float[] {Math.max(6, 0.3f * sample[(int) (count * 0.97)])};
        }

        /** The change of grey across a line at {@code at}, at the place {@code along} on it; NaN where the photo shows nothing. */
        float across(boolean horizontal, int at, int along) {
            float a = horizontal ? get(at - 2, along) : get(along, at - 2);
            float b = horizontal ? get(at + 2, along) : get(along, at + 2);
            float grey = b - a;
            float c = horizontal ? hue(at - 2, along) : hue(along, at - 2);
            float d = horizontal ? hue(at + 2, along) : hue(along, at + 2);
            float colour = 1.5f * (d - c);                      // a change of colour counts as much as one of brightness
            return Math.abs(colour) > Math.abs(grey) ? colour : grey;
        }

        /**
         * One side of the face: going from the card in direction {@code dir}, the first line that
         * runs along most of the stretch {@code lo..hi}. A strip (a tape, a printed band: the same
         * surface on both of its sides) is passed over, and so is the edge of the card's own sheet
         * of paper while it can still be one ({@code sheet} pixels from the middle).
         */
        Side side(boolean horizontal, int dir, int mid, int start, int lo, int hi, float limit, float paper, int sheet, double mm) {
            int length = Math.max(1, hi - lo + 1);
            int last = dir > 0 ? n - 3 : 2;
            int steps = Math.abs(last - (mid + dir * start));
            double[] cover = new double[steps + 1];
            double[] tone = new double[steps + 1];              // the mean change, with its sign: lighter or darker going outward
            int[] way = new int[steps + 1];                     // which of the two most of the line is
            int end = steps;
            for (int k = 0; k <= steps; k++) {
                int at = mid + dir * (start + k);
                int hit = 0;
                int lighter = 0;
                int seen = 0;
                double sum = 0;
                for (int along = lo; along <= hi; along++) {
                    float best = 0;
                    boolean any = false;
                    for (int d = -1; d <= 1; d++) {
                        float c = across(horizontal, at + d, along);
                        if (!Float.isNaN(c)) {
                            any = true;
                            if (Math.abs(c) > Math.abs(best)) {
                                best = c;
                            }
                        }
                    }
                    if (any) {
                        seen++;
                        if (Math.abs(best) >= limit) {
                            hit++;
                            lighter += best * dir > 0 ? 1 : 0;
                            sum += best * dir;
                        }
                    }
                }
                if (seen < 0.5 * length) {
                    end = k;                                    // from here on the photo shows too little of this stretch
                    break;
                }
                cover[k] = (double) hit / length;
                tone[k] = hit == 0 ? 0 : sum / hit;
                way[k] = 2 * lighter >= hit ? 1 : -1;
            }
            // the places where the cover peaks
            // the lines: stretches where the cover is high and the change goes one way; of each, the middle of its best part
            List<Integer> peaks = new ArrayList<>();
            for (int k = 0; k < end; ) {
                if (cover[k] < 0.3) {
                    k++;
                    continue;
                }
                int to = k;
                double best = cover[k];
                while (to + 1 < end && cover[to + 1] >= 0.3 && way[to + 1] == way[k] && to - k < 12) {
                    to++;
                    best = Math.max(best, cover[to]);
                }
                int head = -1;
                int tail = -1;
                for (int j = k; j <= to; j++) {
                    if (cover[j] >= best - 0.04) {
                        head = head < 0 ? j : head;
                        tail = j;
                    }
                }
                peaks.add((head + tail + 1) / 2);
                k = to + 1;
            }
            int strip = (int) Math.round(110 / mm);
            Integer weak = null;
            Integer passed = null;
            for (int i = 0; i < peaks.size(); i++) {
                int k = peaks.get(i);
                if (cover[k] < 0.75) {
                    if (weak == null || cover[k] > cover[weak]) {
                        weak = k;
                    }
                    continue;
                }
                int at = mid + dir * (start + k);
                float inside = band(horizontal, at - dir * (int) Math.round(14 / mm), lo, hi);
                // the edge of the card's own sheet: white as the card on the inside, and near enough to be the sheet
                if (start + k <= sheet && !Float.isNaN(inside) && Math.abs(inside - paper) < 0.1f * Math.max(60, paper) && tone[k] < 0) {
                    if (passed == null) {
                        passed = k;
                    }
                    continue;
                }
                // a strip: soon after it a line the other way, and beyond that the surface as before
                boolean isStrip = false;
                for (int j = i + 1; j < peaks.size() && peaks.get(j) - k <= strip; j++) {
                    int k2 = peaks.get(j);
                    if (cover[k2] >= 0.55 && tone[k2] * tone[k] < 0) {
                        float beyond = band(horizontal, mid + dir * (start + k2) + dir * (int) Math.round(14 / mm), lo, hi);
                        if (!Float.isNaN(beyond) && !Float.isNaN(inside) && Math.abs(beyond - inside) < 0.4 * Math.abs(tone[k])) {
                            isStrip = true;
                            i = j;                              // go on beyond the strip
                        }
                        break;
                    }
                }
                if (isStrip) {
                    continue;
                }
                return new Side(at, cover[k], false);
            }
            if (passed != null) {
                return new Side(mid + dir * (start + passed), cover[passed], false);
            }
            if (weak != null) {
                return new Side(mid + dir * (start + weak), cover[weak], false);
            }
            return new Side(mid + dir * (start + Math.max(0, end - 1)), 0, true);
        }

        /** The mean grey along a line. */
        private float band(boolean horizontal, int at, int lo, int hi) {
            float sum = 0;
            int count = 0;
            for (int along = lo; along <= hi; along++) {
                float value = horizontal ? get(at, along) : get(along, at);
                if (!Float.isNaN(value)) {
                    sum += value;
                    count++;
                }
            }
            return count < 0.3 * (hi - lo + 1) ? Float.NaN : sum / count;
        }
    }

    private static Flat flat(Gray g, double[] toImage, double sign, int n, double mm, double turn) {
        Flat flat = new Flat(n);
        double cos = Math.cos(Math.toRadians(turn));
        double sin = Math.sin(Math.toRadians(turn));
        int mid = n / 2;
        // a little of the neighbourhood goes into every pixel, so that fine print does not make edges
        double[] o = apply(toImage, 0, 0);
        double[] e = apply(toImage, mm, 0);
        double step = Math.max(0.75, Math.min(4, dist(o, e) / 2));
        for (int w = 0; w < n; w++) {
            for (int u = 0; u < n; u++) {
                double pu = (u - mid) * mm;
                double pw = (w - mid) * mm;
                double x = cos * pu - sin * pw;
                double y = sin * pu + cos * pw;
                double depth = toImage[6] * x + toImage[7] * y + toImage[8];
                if (Math.signum(depth) != Math.signum(toImage[8]) || Math.abs(depth) < 1e-9) {
                    flat.v[w * n + u] = Float.NaN;
                    continue;
                }
                double ix = (toImage[0] * x + toImage[1] * y + toImage[2]) / depth;
                double iy = (toImage[3] * x + toImage[4] * y + toImage[5]) / depth;
                if (!g.inside(ix, iy)) {
                    flat.v[w * n + u] = Float.NaN;
                    continue;
                }
                flat.v[w * n + u] = (g.at(ix, iy) * 2 + g.at(ix - step, iy) + g.at(ix + step, iy) + g.at(ix, iy - step) + g.at(ix, iy + step)) / 6;
                flat.hue[w * n + u] = (g.hueAt(ix, iy) * 2 + g.hueAt(ix - step, iy) + g.hueAt(ix + step, iy) + g.hueAt(ix, iy - step) + g.hueAt(ix, iy + step)) / 6;
            }
        }
        return flat;
    }

    /** By how many degrees (−45 to 45) the strongest straight lines of the flat picture are turned against its axes, the card left out. */
    private static double turn(Flat flat, double cardReach) {
        int n = flat.n;
        int mid = n / 2;
        double[] bins = new double[90];
        for (int w = 1; w < n - 1; w++) {
            for (int u = 1; u < n - 1; u++) {
                if (Math.abs(u - mid) <= cardReach * 1.45 && Math.abs(w - mid) <= cardReach * 1.45) {
                    continue;
                }
                float a = flat.get(u - 1, w), b = flat.get(u + 1, w), c = flat.get(u, w - 1), d = flat.get(u, w + 1);
                if (Float.isNaN(a) || Float.isNaN(b) || Float.isNaN(c) || Float.isNaN(d)) {
                    continue;
                }
                double gx = b - a, gy = d - c;
                double strength = gx * gx + gy * gy;
                if (strength < 64) {
                    continue;
                }
                double angle = Math.toDegrees(Math.atan2(gy, gx));        // across the edge
                double folded = ((angle % 90) + 90) % 90;
                int bin = (int) folded;
                double part = folded - bin;
                bins[bin % 90] += strength * (1 - part);
                bins[(bin + 1) % 90] += strength * part;
            }
        }
        double[] smooth = new double[90];
        double total = 0;
        for (int i = 0; i < 90; i++) {
            smooth[i] = bins[(i + 89) % 90] * 0.25 + bins[i] * 0.5 + bins[(i + 1) % 90] * 0.25;
            total += smooth[i];
        }
        int best = 0;
        for (int i = 1; i < 90; i++) {
            if (smooth[i] > smooth[best]) {
                best = i;
            }
        }
        if (total <= 0 || smooth[best] < 2.5 * total / 90) {
            return 0;                                           // no direction stands out: the card's own
        }
        double l = smooth[(best + 89) % 90], c = smooth[best], r = smooth[(best + 1) % 90];
        double denominator = l - 2 * c + r;
        double peak = best + (Math.abs(denominator) > 1e-9 ? 0.5 * (l - r) / denominator : 0);
        return peak > 45 ? peak - 90 : peak;
    }

    // ------------------------------------------------------------------ other codes on the box

    /** The texts of the barcodes and codes in the photo that are not a measuring card; at most five. */
    public static List<String> codes(Gray g) {
        Set<String> out = new LinkedHashSet<>();
        Map<DecodeHintType, Object> hints = new EnumMap<>(DecodeHintType.class);
        hints.put(DecodeHintType.TRY_HARDER, Boolean.TRUE);
        Gray small = g;
        for (int attempt = 0; attempt < 2 && out.isEmpty(); attempt++) {
            if (attempt == 1) {
                if (small.w < 800) {
                    break;
                }
                small = half(small);
            }
            try {
                BinaryBitmap bitmap = new BinaryBitmap(new HybridBinarizer(new Source(small, false)));
                for (Result r : new GenericMultipleBarcodeReader(new MultiFormatReader()).decodeMultiple(bitmap, hints)) {
                    String text = r.getText() == null ? "" : r.getText().strip();
                    if (!text.isEmpty() && text.length() <= 120 && MeasureCard.sideOf(text) == null) {
                        out.add(text);
                    }
                }
            } catch (ReaderException | RuntimeException e) {
                // none
            }
        }
        return new ArrayList<>(out).subList(0, Math.min(5, out.size()));
    }
}
