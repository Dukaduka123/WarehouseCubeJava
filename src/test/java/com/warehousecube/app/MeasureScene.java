package com.warehousecube.app;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.MemoryCacheImageOutputStream;

/**
 * A made-up photo of a box with the measuring card on it, for checking {@link Measure} against
 * sizes that are known: a pinhole camera looks at boxes on a floor, every pixel is the mean of
 * nine rays, and then the picture is spoiled the way a phone spoils one (uneven light, blur,
 * noise, JPEG).
 *
 * <p>The box that is measured stands with a corner at the origin: x from 0 to its length, y from
 * 0 to its width, z from 0 (the floor) to its height, in millimetres. The card can lie on its
 * top, on its front (the face y = 0) or on its right side (the face x = length).
 */
final class MeasureScene {
    enum On { TOP, FRONT, SIDE }

    // the box and the card
    double length = 600;
    double width = 400;
    double height = 400;
    On on = On.FRONT;
    /** Where the middle of the card is on its face, as shares of the face's two sides, and how it is turned (degrees). */
    double cardS = 0.5;
    double cardT = 0.5;
    double cardTurn = 0;
    boolean card = true;
    /** The whole printed sheet instead of the cut-out card. */
    boolean sheet = false;
    /** Something lies over a corner of the card's frame. */
    boolean covered = false;
    Color box = new Color(176, 140, 96);
    boolean tape = false;
    boolean print = false;
    /** A shipping label in the lower left corner of the face, with these lines on it; null for none. */
    String[] label;
    boolean clutter = false;
    Color floor = new Color(118, 120, 124);

    // the camera
    int w = 1600;
    int h = 1200;
    /** Where it stands, seen from the middle of the card's face: degrees to the side, degrees up, and how far away. */
    double yaw = 15;
    double pitch = 10;
    double distance = 1400;
    double roll = 0;
    /** Focal length as a share of the longer side of the picture. */
    double focal = 0.8;

    // what spoils the picture
    double blur = 0.7;
    double noise = 2;
    double light = 0.15;
    float jpeg = 0.85f;
    long seed = 1;

    private double[] eye;
    private double[] right;
    private double[] up;
    private double[] forward;
    private final List<double[]> boxes = new ArrayList<>();     // x0, y0, z0, x1, y1, z1, red, green, blue
    private BufferedImage texture;

    /** The middle of the face the card lies on, and its two directions (s, t) and its outward normal. */
    private double[][] faceFrame() {
        switch (on) {
            case TOP:
                return new double[][] {{0, 0, height}, {1, 0, 0}, {0, 1, 0}, {0, 0, 1}, {length, width}};
            case FRONT:
                return new double[][] {{0, 0, height}, {1, 0, 0}, {0, 0, -1}, {0, -1, 0}, {length, height}};
            default:
                return new double[][] {{length, 0, height}, {0, 1, 0}, {0, 0, -1}, {1, 0, 0}, {width, height}};
        }
    }

    /** The two sides of the face the card lies on: along s and along t. */
    double[] faceSize() {
        return faceFrame()[4];
    }

    private void setUp() {
        double[][] f = faceFrame();
        double[] size = f[4];
        double[] middle = add(f[0], add(scale(f[1], size[0] / 2), scale(f[2], size[1] / 2)));
        // away from the face along its normal, turned to the side and upward
        double[] n = f[3];
        double[] side = f[1];
        double[] other = on == On.TOP ? new double[] {0, -1, 0} : new double[] {0, 0, 1};
        double cy = Math.cos(Math.toRadians(yaw)), sy = Math.sin(Math.toRadians(yaw));
        double cp = Math.cos(Math.toRadians(pitch)), sp = Math.sin(Math.toRadians(pitch));
        double[] direction = add(scale(n, cy * cp), add(scale(side, sy * cp), scale(other, sp)));
        eye = add(middle, scale(direction, distance));
        forward = unit(scale(direction, -1));
        double[] world = on == On.TOP ? new double[] {0, 1, 0} : new double[] {0, 0, 1};
        right = unit(cross(forward, world));
        up = cross(right, forward);
        double cr = Math.cos(Math.toRadians(roll)), sr = Math.sin(Math.toRadians(roll));
        double[] r2 = add(scale(right, cr), scale(up, sr));
        up = add(scale(up, cr), scale(right, -sr));
        right = r2;
        boxes.clear();
        boxes.add(new double[] {0, 0, 0, length, width, height, box.getRed(), box.getGreen(), box.getBlue()});
        if (clutter) {
            boxes.add(new double[] {-520, 60, 0, -40, 500, 330, 150, 118, 84});
            boxes.add(new double[] {-300, width + 80, 0, length - 60, width + 700, height * 1.2, 196, 180, 150});
        }
    }

    /** The face the card lies on, one pixel to the millimetre: the box, what is printed or taped on it, the card. */
    private BufferedImage paintFace(double fw, double fh) {
        BufferedImage image = new BufferedImage((int) Math.round(fw * 2), (int) Math.round(fh * 2), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.scale(2, 2);
        g.setColor(box);
        g.fill(new Rectangle2D.Double(0, 0, fw, fh));
        if (tape) {
            g.setColor(new Color(214, 196, 160));
            g.fill(new Rectangle2D.Double(0, fh * 0.16, fw, 50));
        }
        if (print) {
            g.setColor(new Color(40, 36, 30));
            g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 1).deriveFont((float) Math.min(46, fh * 0.09)));
            g.drawString("FRAGILE", (float) (fw * 0.05), (float) (fh * 0.93));
            g.setStroke(new BasicStroke(2.5f));
            g.draw(new Rectangle2D.Double(fw * 0.7, fh * 0.78, fw * 0.24, fh * 0.16));
            g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 1).deriveFont((float) Math.min(20, fh * 0.04)));
            g.drawString("THIS SIDE UP", (float) (fw * 0.72), (float) (fh * 0.88));
        }
        if (label != null) {
            double lw = Math.min(250, fw * 0.42);
            double lh = 22 * label.length + 14;
            g.setColor(Color.WHITE);
            g.fill(new Rectangle2D.Double(fw * 0.03, fh * 0.97 - lh, lw, lh));
            g.setColor(Color.BLACK);
            g.setFont(new Font("Arial", Font.BOLD, 1).deriveFont(17f));
            for (int i = 0; i < label.length; i++) {
                g.drawString(label[i], (float) (fw * 0.03 + 8), (float) (fh * 0.97 - lh + 24 + 22 * i));
            }
        }
        if (card) {
            AffineTransform before = g.getTransform();
            g.translate(fw * cardS, fh * cardT);
            g.rotate(Math.toRadians(cardTurn));
            if (sheet) {
                g.setColor(Color.WHITE);
                double[] middle = MeasureCard.middle(MeasureCard.Paper.LETTER);
                g.fill(new Rectangle2D.Double(-middle[0], -middle[1], 215.9, 279.4));
            }
            MeasureCard.paint(g);
            if (covered) {
                g.setColor(new Color(90, 60, 50));
                g.fill(new Rectangle2D.Double(-95, -95, 80, 210));      // a hand over the whole left of the frame
            }
            g.setTransform(before);
        }
        g.dispose();
        return image;
    }

    /** Where a point of the card's face is in the photo, in {@link Measure}'s coordinates: s and t in millimetres along the face. */
    double[] photoOf(double s, double t) {
        setUp();
        double[][] f = faceFrame();
        double[] p = add(f[0], add(scale(f[1], s), scale(f[2], t)));
        double[] d = {p[0] - eye[0], p[1] - eye[1], p[2] - eye[2]};
        double z = dot(d, forward);
        double fpx = focal * Math.max(w, h);
        return new double[] {w / 2.0 + fpx * dot(d, right) / z - 0.5, h / 2.0 - fpx * dot(d, up) / z - 0.5};
    }

    /** The four corners of the card's face in the photo, round the face. */
    double[][] faceCorners() {
        double[] size = faceSize();
        return new double[][] {photoOf(0, 0), photoOf(size[0], 0), photoOf(size[0], size[1]), photoOf(0, size[1])};
    }

    /** The four outer corners of the card's frame in the photo, in the card's own order. */
    double[][] cardCorners() {
        double[] size = faceSize();
        double half = MeasureCard.SIDE_MM / 2;
        double c = Math.cos(Math.toRadians(cardTurn)), s = Math.sin(Math.toRadians(cardTurn));
        double[][] out = new double[4][];
        double[][] local = {{-half, -half}, {half, -half}, {half, half}, {-half, half}};
        for (int i = 0; i < 4; i++) {
            out[i] = photoOf(size[0] * cardS + c * local[i][0] - s * local[i][1], size[1] * cardT + s * local[i][0] + c * local[i][1]);
        }
        return out;
    }

    /** The photo. */
    BufferedImage render() {
        setUp();
        texture = paintFace(faceSize()[0], faceSize()[1]);
        double fpx = focal * Math.max(w, h);
        float[][] rgb = new float[3][w * h];
        double[][] f = faceFrame();
        int tw = texture.getWidth();
        int th = texture.getHeight();
        int[] pixels = texture.getRGB(0, 0, tw, th, null, 0, tw);
        double[] color = new double[3];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                double r = 0, g = 0, b = 0;
                for (int sy = 0; sy < 3; sy++) {
                    for (int sx = 0; sx < 3; sx++) {
                        double px = x + (sx + 0.5) / 3 - w / 2.0;
                        double py = h / 2.0 - (y + (sy + 0.5) / 3);
                        double[] d = {forward[0] * fpx + right[0] * px + up[0] * py, forward[1] * fpx + right[1] * px + up[1] * py,
                            forward[2] * fpx + right[2] * px + up[2] * py};
                        ray(d, f, pixels, tw, th, color);
                        r += color[0];
                        g += color[1];
                        b += color[2];
                    }
                }
                rgb[0][y * w + x] = (float) (r / 9);
                rgb[1][y * w + x] = (float) (g / 9);
                rgb[2][y * w + x] = (float) (b / 9);
            }
        }
        Random random = new Random(seed);
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        for (int c = 0; c < 3; c++) {
            if (blur > 0) {
                rgb[c] = blurred(rgb[c], w, h, blur);
            }
        }
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                double shade = 1 + light * ((double) x / w - 0.5) * 2 - light * 0.5 * ((double) y / h - 0.5);
                int p = 0;
                for (int c = 0; c < 3; c++) {
                    double v = rgb[c][y * w + x] * shade + random.nextGaussian() * noise;
                    p = (p << 8) | (int) Math.max(0, Math.min(255, Math.round(v)));
                }
                out.setRGB(x, y, p);
            }
        }
        return out;
    }

    /** The photo as the phone sends it. */
    byte[] photo() {
        return jpeg(render(), jpeg);
    }

    static byte[] jpeg(BufferedImage image, float quality) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(quality);
            writer.setOutput(new MemoryCacheImageOutputStream(bytes));
            writer.write(null, new IIOImage(image, null, null), param);
            writer.dispose();
            return bytes.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void ray(double[] d, double[][] f, int[] pixels, int tw, int th, double[] color) {
        double best = Double.MAX_VALUE;
        int hitBox = -1;
        int hitAxis = 0;
        double hitSign = 0;
        for (int i = 0; i < boxes.size(); i++) {
            double[] b = boxes.get(i);
            double t0 = 0, t1 = Double.MAX_VALUE;
            int axis = -1;
            double sign = 0;
            boolean miss = false;
            for (int a = 0; a < 3 && !miss; a++) {
                if (Math.abs(d[a]) < 1e-12) {
                    miss = eye[a] < b[a] || eye[a] > b[a + 3];
                    continue;
                }
                double ta = (b[a] - eye[a]) / d[a], tb = (b[a + 3] - eye[a]) / d[a];
                double near = Math.min(ta, tb), far = Math.max(ta, tb);
                if (near > t0) {
                    t0 = near;
                    axis = a;
                    sign = d[a] > 0 ? -1 : 1;
                }
                t1 = Math.min(t1, far);
                miss = t0 > t1;
            }
            if (!miss && axis >= 0 && t0 < best) {
                best = t0;
                hitBox = i;
                hitAxis = axis;
                hitSign = sign;
            }
        }
        if (hitBox < 0) {
            if (d[2] < -1e-9) {                                 // the floor, with joints every 400 mm
                double t = -eye[2] / d[2];
                double fx = eye[0] + t * d[0], fy = eye[1] + t * d[1];
                double jx = Math.abs(((fx % 400) + 400) % 400 - 200), jy = Math.abs(((fy % 400) + 400) % 400 - 200);
                double k = clutter && (jx > 197 || jy > 197) ? 0.72 : 1;
                color[0] = floor.getRed() * k;
                color[1] = floor.getGreen() * k;
                color[2] = floor.getBlue() * k;
            } else {
                color[0] = 208;
                color[1] = 210;
                color[2] = 214;
            }
            return;
        }
        double[] b = boxes.get(hitBox);
        double[] p = {eye[0] + best * d[0], eye[1] + best * d[1], eye[2] + best * d[2]};
        double shade = hitAxis == 2 ? 1.0 : hitAxis == 1 ? 0.86 : 0.72;
        double[] n = f[3];
        boolean cardFace = hitBox == 0 && Math.abs(n[hitAxis]) > 0.5 && Math.signum(n[hitAxis]) == hitSign;
        if (!cardFace) {
            color[0] = b[6] * shade;
            color[1] = b[7] * shade;
            color[2] = b[8] * shade;
            return;
        }
        double[] rel = {p[0] - f[0][0], p[1] - f[0][1], p[2] - f[0][2]};
        double s = dot(rel, f[1]) * 2 - 0.5, t = dot(rel, f[2]) * 2 - 0.5;
        int x0 = (int) Math.floor(s), y0 = (int) Math.floor(t);
        double fx = s - x0, fy = t - y0;
        double r = 0, g = 0, bl = 0;
        for (int j = 0; j < 2; j++) {
            for (int i = 0; i < 2; i++) {
                int px = pixels[Math.max(0, Math.min(th - 1, y0 + j)) * tw + Math.max(0, Math.min(tw - 1, x0 + i))];
                double weight = (i == 0 ? 1 - fx : fx) * (j == 0 ? 1 - fy : fy);
                r += ((px >> 16) & 255) * weight;
                g += ((px >> 8) & 255) * weight;
                bl += (px & 255) * weight;
            }
        }
        color[0] = r * shade;
        color[1] = g * shade;
        color[2] = bl * shade;
    }

    private static float[] blurred(float[] v, int w, int h, double sigma) {
        int r = (int) Math.ceil(sigma * 3);
        double[] k = new double[2 * r + 1];
        double sum = 0;
        for (int i = -r; i <= r; i++) {
            k[i + r] = Math.exp(-i * i / (2 * sigma * sigma));
            sum += k[i + r];
        }
        float[] a = new float[w * h];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                double s = 0;
                for (int i = -r; i <= r; i++) {
                    s += v[y * w + Math.max(0, Math.min(w - 1, x + i))] * k[i + r];
                }
                a[y * w + x] = (float) (s / sum);
            }
        }
        float[] b = new float[w * h];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                double s = 0;
                for (int i = -r; i <= r; i++) {
                    s += a[Math.max(0, Math.min(h - 1, y + i)) * w + x] * k[i + r];
                }
                b[y * w + x] = (float) (s / sum);
            }
        }
        return b;
    }

    private static double[] add(double[] a, double[] b) {
        return new double[] {a[0] + b[0], a[1] + b[1], a[2] + b[2]};
    }

    private static double[] scale(double[] a, double k) {
        return new double[] {a[0] * k, a[1] * k, a[2] * k};
    }

    private static double dot(double[] a, double[] b) {
        return a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
    }

    private static double[] cross(double[] a, double[] b) {
        return new double[] {a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]};
    }

    private static double[] unit(double[] a) {
        double n = Math.sqrt(dot(a, a));
        return new double[] {a[0] / n, a[1] / n, a[2] / n};
    }
}
