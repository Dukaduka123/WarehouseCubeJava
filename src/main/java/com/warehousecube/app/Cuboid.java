package com.warehousecube.app;

import java.util.ArrayList;
import java.util.List;

/**
 * The size of a box from ONE photo without anything of known size in it. A photo has no scale;
 * the one length that gives it one here is the height of the camera above the floor the box
 * stands on, which the loader has set once.
 *
 * <p>The box is a cuboid standing on the floor, seen from a corner. Seven of its corners can
 * show: the near corner on the floor ({@code b0}), its neighbours on the floor to the left and
 * to the right ({@code b1}, {@code b2}), the three corners above them ({@code t0}, {@code t1},
 * {@code t2}) and the far corner of the top ({@code t3}). From six or seven of them, the focal
 * length and the height of the camera, one cuboid is fitted to all corners together: the tilt
 * and roll of the camera, where the box stands, how it is turned, and its three sizes. The
 * floor is the plane the camera's height is measured from, so the corners on the floor give
 * length and width, and the upright edges the height.
 *
 * <p>The result is exactly as good as the camera height and the corners are; {@link Result#offCm}
 * says how much each side changes when they are off by what was stated.
 */
public final class Cuboid {
    private Cuboid() {
    }

    /** The corners, in the order they are passed everywhere. */
    public static final List<String> NAMES = List.of("b0", "b1", "b2", "t0", "t1", "t2", "t3");

    /** A 35 mm frame's diagonal in millimetres: what "equivalent" focal lengths refer to. */
    public static final double FILM_DIAGONAL = 43.267;
    /** The main ("1x") camera of a phone is about this, as a 35 mm equivalent; outside it the photo was taken with another lens or zoomed. */
    public static final double MIN_F35 = 20;
    public static final double MAX_F35 = 32;
    /** No side is said to be measured when its allowance is more than this share of it. */
    public static final double MAX_OFF = 0.12;
    /** How far off a focal length from the photo's data may be: rounding of the number, and what the lens bends. */
    public static final double FOCAL_OFF = 0.03;
    /** The same when the focal length had to be found from the box in the photo itself. */
    public static final double FOCAL_OFF_SELF = 0.10;

    /**
     * @param cm length (the floor edge towards {@code b2}), width (towards {@code b1}) and height, in centimetres
     * @param offCm how far each may be off
     * @param model where the fitted box has its seven corners in the photo
     * @param rms how far the given corners are from the fitted box, pixels (root mean square)
     * @param focalPx the focal length used, in pixels
     * @param focalFrom "exif": the photo's data; "photo": found from the box in the photo
     * @param distanceCm from the point of the floor under the camera to the near corner
     * @param notes what the loader should know
     * @param rough the allowance is large: not for a tight fit
     */
    public record Result(double[] cm, double[] offCm, double[][] model, double rms, double focalPx, String focalFrom, double distanceCm,
            List<String> notes, boolean rough) {
    }

    /** The focal length in pixels of a photo of this size taken with a lens of this 35 mm equivalent. */
    public static double focalPx(double focal35, int width, int height) {
        return focal35 / FILM_DIAGONAL * Math.hypot(width, height);
    }

    /** Why a photo with this data was not taken with the main camera at 1x; null when it was, or when the data does not say. */
    public static String notOneX(Exif.Info exif) {
        if (exif.zoom() != null && exif.zoom() > 1.05) {
            return "The photo was zoomed (" + tidy(exif.zoom()) + "x). Take it again at 1x: move nearer or farther instead of zooming.";
        }
        if (exif.focal35() != null && exif.focal35() < MIN_F35) {
            return "The photo was taken with the wide-angle camera (" + tidy(exif.focal35()) + " mm). Take it again with the main camera, at 1x.";
        }
        if (exif.focal35() != null && exif.focal35() > MAX_F35) {
            return "The photo was taken zoomed in or with the tele camera (" + tidy(exif.focal35()) + " mm). Take it again with the main camera, at 1x.";
        }
        return null;
    }

    private static String tidy(double v) {
        String s = String.format(java.util.Locale.ROOT, "%.1f", v);
        return s.endsWith(".0") ? s.substring(0, s.length() - 2) : s;
    }

    // ------------------------------------------------------------------ the camera and the box

    /** Where a point is in the photo: the camera is at height 1 over the floor, tilted down by p[0] and rolled by p[1]. */
    private static void project(double x, double y, double z, double[] p, double f, double cx, double cy, double[] out) {
        double ct = Math.cos(p[0]), st = Math.sin(p[0]), cr = Math.cos(p[1]), sr = Math.sin(p[1]);
        double dz = z - 1;
        double zc = y * ct - dz * st;
        double yc = -y * st - dz * ct;
        if (zc < 1e-6) {
            out[0] = 1e7;
            out[1] = 1e7;
            return;
        }
        out[0] = cx + f * (cr * x - sr * yc) / zc;
        out[1] = cy + f * (sr * x + cr * yc) / zc;
    }

    /** The seven corners of the box p = {tilt, roll, x, y, turn, length, width, height} in the photo. */
    static double[][] corners(double[] p, double f, double cx, double cy) {
        double ax = Math.cos(p[4]), ay = Math.sin(p[4]);
        double[][] base = {{p[2], p[3]}, {p[2] - p[6] * ay, p[3] + p[6] * ax}, {p[2] + p[5] * ax, p[3] + p[5] * ay},
            {p[2] + p[5] * ax - p[6] * ay, p[3] + p[5] * ay + p[6] * ax}};
        double[][] out = new double[7][2];
        for (int i = 0; i < 3; i++) {
            project(base[i][0], base[i][1], 0, p, f, cx, cy, out[i]);
            project(base[i][0], base[i][1], p[7], p, f, cx, cy, out[3 + i]);
        }
        project(base[3][0], base[3][1], p[7], p, f, cx, cy, out[6]);
        return out;
    }

    /** The direction in the world of the ray through a point of the photo. */
    private static double[] ray(double[] px, double tilt, double roll, double f, double cx, double cy) {
        double x = (px[0] - cx) / f, y = (px[1] - cy) / f;
        double cr = Math.cos(roll), sr = Math.sin(roll), ct = Math.cos(tilt), st = Math.sin(tilt);
        double xc = cr * x + sr * y, yc = -sr * x + cr * y;
        return new double[] {xc, ct - yc * st, -st - yc * ct};
    }

    /** A first guess of the box from the corners, for a focal length; null when the corners on the floor are not below the horizon. */
    private static double[] guess(double[][] given, double f, double cx, double cy) {
        // the upright edges meet in one point of the photo (or run parallel): that is where "down" is
        double[] l1 = line(given[1], given[4], f, cx, cy), l2 = line(given[2], given[5], f, cx, cy);
        double[] g = {l1[1] * l2[2] - l1[2] * l2[1], l1[2] * l2[0] - l1[0] * l2[2], l1[0] * l2[1] - l1[1] * l2[0]};
        double n = Math.sqrt(g[0] * g[0] + g[1] * g[1] + g[2] * g[2]);
        if (n < 1e-12) {
            return null;
        }
        double sign = g[1] < 0 ? -1 : 1;
        double tilt = Math.asin(Math.max(-1, Math.min(1, sign * g[2] / n)));
        double roll = Math.atan2(-sign * g[0], sign * g[1]);
        double[][] floor = new double[3][];
        for (int i = 0; i < 3; i++) {
            double[] d = ray(given[i], tilt, roll, f, cx, cy);
            if (d[2] > -1e-4) {
                return null;
            }
            double t = -1 / d[2];
            floor[i] = new double[] {t * d[0], t * d[1]};
        }
        double length = Math.hypot(floor[2][0] - floor[0][0], floor[2][1] - floor[0][1]);
        double width = Math.hypot(floor[1][0] - floor[0][0], floor[1][1] - floor[0][1]);
        double turn = Math.atan2(floor[2][1] - floor[0][1], floor[2][0] - floor[0][0]);
        double height = 0;
        int count = 0;
        for (int i = 0; i < 3; i++) {
            if (given[3 + i] == null) {
                continue;
            }
            double[] d = ray(given[3 + i], tilt, roll, f, cx, cy);
            double along = d[0] * d[0] + d[1] * d[1];
            if (along < 1e-12) {
                continue;
            }
            double t = (floor[i][0] * d[0] + floor[i][1] * d[1]) / along;
            height += 1 + t * d[2];
            count++;
        }
        if (count == 0 || length < 1e-6 || width < 1e-6) {
            return null;
        }
        return new double[] {tilt, roll, floor[0][0], floor[0][1], turn, length, width, Math.max(0.01, height / count)};
    }

    private static double[] line(double[] a, double[] b, double f, double cx, double cy) {
        double ax = (a[0] - cx) / f, ay = (a[1] - cy) / f, bx = (b[0] - cx) / f, by = (b[1] - cy) / f;
        return new double[] {ay - by, bx - ax, ax * by - ay * bx};
    }

    /** Sum of the squared distances of the given corners from the box q (q[8], when there, is the logarithm of the focal length). */
    private static double error(double[] q, double f, double[][] given, double cx, double cy, double[] residual) {
        double focal = q.length > 8 ? Math.exp(q[8]) : f;
        double[][] c = corners(q, focal, cx, cy);
        double sum = 0;
        int k = 0;
        for (int i = 0; i < 7; i++) {
            if (given[i] == null) {
                continue;
            }
            double dx = c[i][0] - given[i][0], dy = c[i][1] - given[i][1];
            if (residual != null) {
                residual[k++] = dx;
                residual[k++] = dy;
            }
            sum += dx * dx + dy * dy;
        }
        return sum;
    }

    /** Fit q to the given corners (Levenberg-Marquardt); the sum of squares that is left. */
    private static double fit(double[] q, double f, double[][] given, double cx, double cy, int rounds) {
        int n = q.length;
        int m = 0;
        for (double[] g : given) {
            m += g == null ? 0 : 2;
        }
        double[] r = new double[m], r2 = new double[m];
        double[][] jac = new double[m][n];
        double lambda = 1e-3;
        double now = error(q, f, given, cx, cy, r);
        for (int round = 0; round < rounds; round++) {
            for (int j = 0; j < n; j++) {
                double keep = q[j];
                double step = 1e-6 * Math.max(1, Math.abs(keep));
                q[j] = keep + step;
                error(q, f, given, cx, cy, r2);
                double[] up = r2.clone();
                q[j] = keep - step;
                error(q, f, given, cx, cy, r2);
                q[j] = keep;
                for (int i = 0; i < m; i++) {
                    jac[i][j] = (up[i] - r2[i]) / (2 * step);
                }
            }
            double[][] a = new double[n][n];
            double[] b = new double[n];
            for (int i = 0; i < m; i++) {
                for (int j = 0; j < n; j++) {
                    b[j] -= jac[i][j] * r[i];
                    for (int k = 0; k < n; k++) {
                        a[j][k] += jac[i][j] * jac[i][k];
                    }
                }
            }
            boolean better = false;
            for (int attempt = 0; attempt < 8 && !better; attempt++) {
                double[][] damped = new double[n][];
                for (int j = 0; j < n; j++) {
                    damped[j] = a[j].clone();
                    damped[j][j] += lambda * (a[j][j] + 1e-9);
                }
                double[] step = solve(damped, b.clone());
                if (step == null) {
                    lambda *= 10;
                    continue;
                }
                double[] tried = q.clone();
                for (int j = 0; j < n; j++) {
                    tried[j] += step[j];
                }
                double then = tried[5] > 0 && tried[6] > 0 && tried[7] > 0 ? error(tried, f, given, cx, cy, r2) : Double.MAX_VALUE;
                if (then < now) {
                    System.arraycopy(tried, 0, q, 0, n);
                    boolean done = now - then < 1e-10 * (1 + now);
                    now = then;
                    System.arraycopy(r2, 0, r, 0, m);
                    lambda = Math.max(1e-9, lambda / 5);
                    better = true;
                    if (done) {
                        return now;
                    }
                } else {
                    lambda *= 10;
                }
            }
            if (!better) {
                break;
            }
        }
        return now;
    }

    private static double[] solve(double[][] a, double[] b) {
        int n = b.length;
        for (int i = 0; i < n; i++) {
            int pivot = i;
            for (int j = i + 1; j < n; j++) {
                pivot = Math.abs(a[j][i]) > Math.abs(a[pivot][i]) ? j : pivot;
            }
            if (Math.abs(a[pivot][i]) < 1e-14) {
                return null;
            }
            double[] row = a[i];
            a[i] = a[pivot];
            a[pivot] = row;
            double keep = b[i];
            b[i] = b[pivot];
            b[pivot] = keep;
            for (int j = i + 1; j < n; j++) {
                double k = a[j][i] / a[i][i];
                b[j] -= k * b[i];
                for (int c = i; c < n; c++) {
                    a[j][c] -= k * a[i][c];
                }
            }
        }
        double[] x = new double[n];
        for (int i = n - 1; i >= 0; i--) {
            double sum = b[i];
            for (int j = i + 1; j < n; j++) {
                sum -= a[i][j] * x[j];
            }
            x[i] = sum / a[i][i];
        }
        return x;
    }

    /** The best box for these corners and this focal length: {the eight numbers, the sum of squares}; null when there is none. */
    static double[][] best(double[][] given, double f, double cx, double cy) {
        double[] q = guess(given, f, cx, cy);
        if (q == null) {
            return null;
        }
        double left = fit(q, f, given, cx, cy, 80);
        return new double[][] {q, {left}};
    }

    private static int count(double[][] given) {
        int n = 0;
        for (double[] g : given) {
            n += g == null ? 0 : 1;
        }
        return n;
    }

    // ------------------------------------------------------------------ the measurement

    /**
     * Measure the box.
     *
     * @param width the photo's width in pixels
     * @param height its height
     * @param focal the focal length in pixels from the photo's data; null when the data does not say
     * @param cameraCm the height of the camera over the floor
     * @param cameraOffCm how far that may be off
     * @param given the seven corners in the order of {@link #NAMES}; null for one that is not marked. b0, b1, b2, t1, t2
     *        and one of t0 and t3 are needed
     * @param cornerPx how exactly a corner is marked, pixels
     * @throws Measure.Refused when these corners cannot be measured, with the reason
     */
    public static Result solve(int width, int height, Double focal, double cameraCm, double cameraOffCm, double[][] given, double cornerPx) {
        if (given == null || given.length != 7 || given[0] == null || given[1] == null || given[2] == null || given[4] == null || given[5] == null
                || (given[3] == null && given[6] == null)) {
            throw new Measure.Refused("corners", "Six corners of the box are needed: three on the floor and the three above them.");
        }
        double cx = (width - 1) / 2.0, cy = (height - 1) / 2.0;
        double longer = Math.max(width, height);
        double minX = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, minY = Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
        for (double[] g : given) {
            if (g != null) {
                minX = Math.min(minX, g[0]);
                maxX = Math.max(maxX, g[0]);
                minY = Math.min(minY, g[1]);
                maxY = Math.max(maxY, g[1]);
            }
        }
        if (Math.max(maxX - minX, maxY - minY) < 0.15 * longer) {
            throw new Measure.Refused("box_small", "The box is too small in the photo to measure. Go nearer: it should fill about half of the picture.");
        }
        String from = "exif";
        double f;
        double[][] found;
        if (focal != null) {
            f = focal;
            found = best(given, f, cx, cy);
        } else {
            // no focal length in the photo's data: it is found with the box, which needs all seven corners and a clear corner view
            from = "photo";
            found = null;
            f = 0;
            if (count(given) == 7) {
                double least = Double.MAX_VALUE;
                for (double start : new double[] {0.6, 0.75, 0.95, 1.2}) {
                    double[][] first = best(given, start * longer, cx, cy);
                    if (first == null) {
                        continue;
                    }
                    double[] q = java.util.Arrays.copyOf(first[0], 9);
                    q[8] = Math.log(start * longer);
                    double left = fit(q, 0, given, cx, cy, 120);
                    double got = Math.exp(q[8]);
                    if (left < least && got > 0.5 * longer && got < 1.5 * longer) {
                        least = left;
                        f = got;
                        found = new double[][] {java.util.Arrays.copyOf(q, 8), {left}};
                    }
                }
            }
            if (found == null) {
                throw new Measure.Refused("no_focal", "This photo does not say with which focal length it was taken, so it cannot be measured "
                        + "without the measuring card. Take the photo with the phone's own camera app, at 1x.");
            }
        }
        if (found == null) {
            throw new Measure.Refused("no_floor", "The corners on the floor are not below the horizon of the photo. The three lower corners must be "
                    + "where the box stands on the floor; hold the phone upright and take the photo from above the floor, looking slightly down.");
        }
        double[] q = found[0];
        int n = count(given);
        double rms = Math.sqrt(found[1][0] / n);
        double[][] model = corners(q, f, cx, cy);
        List<String> notes = new ArrayList<>();
        if (rms > Math.max(12, 0.012 * longer)) {
            throw new Measure.Refused("no_box", "These corners do not fit a box standing on the floor (they are " + Math.round(rms) + " pixels off on average), "
                    + "so no size is given. Put the lower three where the box meets the floor and the upper ones straight above them.");
        }

        // seen from a corner? each of the two floor edges must be seen clearly from the side
        double view = Math.atan2(q[3], q[2]);
        for (int side = 0; side < 2; side++) {
            double across = Math.abs(Math.sin(view - (q[4] + side * Math.PI / 2)));
            if (across < Math.sin(Math.toRadians(6))) {
                throw new Measure.Refused("face_on", "The box is seen nearly straight on one face, so the side that runs away from the camera "
                        + "cannot be measured. Stand at a corner of the box, so that two sides and the edge between them show.");
            }
        }
        double distance = Math.hypot(q[2], q[3]);
        if (q[7] > 3 || q[5] > 12 || q[6] > 12 || distance > 12) {
            throw new Measure.Refused("far", "These corners give a box far larger or farther away than a phone held in the hand can measure. "
                    + "Check the corners, and that the lower three are on the floor.");
        }

        // what the sides owe to each thing that may be off
        double[] off2 = new double[3];
        double share = cameraOffCm / cameraCm;
        for (int i = 0; i < 3; i++) {
            off2[i] = Math.pow(q[5 + i] * share, 2);              // every length is in units of the camera's height
        }
        for (int i = 0; i < 7; i++) {
            if (given[i] == null) {
                continue;
            }
            for (int c = 0; c < 2; c++) {
                double keep = given[i][c];
                given[i][c] = keep + cornerPx;
                double[] moved = q.clone();
                fit(moved, f, given, cx, cy, 12);
                given[i][c] = keep;
                for (int k = 0; k < 3; k++) {
                    off2[k] += Math.pow(moved[5 + k] - q[5 + k], 2);
                }
            }
        }
        double focalOff = "exif".equals(from) ? FOCAL_OFF : FOCAL_OFF_SELF;
        double[] wide = q.clone(), narrow = q.clone();
        fit(wide, f * (1 + focalOff), given, cx, cy, 40);
        fit(narrow, f * (1 - focalOff), given, cx, cy, 40);
        double[] cm = new double[3];
        double[] offCm = new double[3];
        boolean rough = false;
        boolean poor = false;
        for (int k = 0; k < 3; k++) {
            off2[k] += Math.pow((wide[5 + k] - narrow[5 + k]) / 2, 2);
            cm[k] = q[5 + k] * cameraCm;
            offCm[k] = Math.sqrt(off2[k]) * cameraCm + 0.3;
            rough |= offCm[k] > 0.05 * cm[k];
            poor |= offCm[k] > MAX_OFF * cm[k];
        }
        if (rms > Math.max(4, 0.004 * longer)) {
            notes.add("These corners do not fit a box standing on the floor (they are " + Math.round(rms) + " pixels off on average). "
                    + "Check every corner: the lower three where the box meets the floor, the upper ones straight above them.");
            rough = true;
        }
        if (poor) {
            throw new Measure.Refused("poor", "From this photo the size could be off by more than " + Math.round(MAX_OFF * 100)
                    + " % of a side. Go nearer, stand at a corner of the box, and hold the phone higher than the box if you can.");
        }
        if ("photo".equals(from)) {
            notes.add("The photo does not say its focal length, so it was worked out from the box itself. That is less exact.");
        }
        if (q[7] > 0.97) {
            notes.add("The box is as high as the camera or higher: its top is seen on edge, and the height is less exact than the floor sizes.");
        }
        if (rough && notes.isEmpty()) {
            notes.add("The allowance is large here. For a tight fit use the measuring card or a tape measure.");
        }
        return new Result(cm, offCm, model, rms, f, from, distance * cameraCm, notes, rough);
    }

    // ------------------------------------------------------------------ finding the box in the photo

    /**
     * @param given the corners proposed, as for {@link #solve}; never null: when nothing was found, a hexagon in the middle for the loader to move
     * @param sure false: the loader must place the corners
     * @param why the reason when not sure
     */
    public record Found(double[][] given, boolean sure, String why) {
    }

    /**
     * Propose the corners of the box in the middle of the photo: the box is told from what is
     * around it by its colour, the outline of that area is a six-cornered shape when a box is
     * seen from a corner, and its six corners are named by where they lie. It is a proposal for
     * the loader to check, and it says when it doubts itself.
     */
    public static Found find(java.awt.image.BufferedImage image, double focal) {
        int w0 = image.getWidth(), h0 = image.getHeight();
        double scale = Math.min(1, 1000.0 / Math.max(w0, h0));
        int w = (int) Math.round(w0 * scale), h = (int) Math.round(h0 * scale);
        java.awt.image.BufferedImage small = new java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_RGB);
        java.awt.Graphics2D g2 = small.createGraphics();
        g2.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g2.drawImage(image, 0, 0, w, h, null);
        g2.dispose();
        int[] rgb = small.getRGB(0, 0, w, h, null, 0, w);
        float[][] ch = new float[3][w * h];
        for (int i = 0; i < w * h; i++) {
            ch[0][i] = (rgb[i] >> 16) & 255;
            ch[1][i] = (rgb[i] >> 8) & 255;
            ch[2][i] = rgb[i] & 255;
        }
        for (int c = 0; c < 3; c++) {
            ch[c] = smooth(ch[c], w, h, 2);
        }
        float[] cr = new float[w * h], cg = new float[w * h];
        for (int i = 0; i < w * h; i++) {
            float sum = ch[0][i] + ch[1][i] + ch[2][i] + 3;
            cr[i] = ch[0][i] / sum;
            cg[i] = ch[1][i] / sum;
        }
        // the colour of the box: the middle of the photo
        int span = Math.max(3, Math.min(w, h) / 25);
        float[] sr = new float[(2 * span + 1) * (2 * span + 1)], sg = new float[sr.length];
        int k = 0;
        for (int y = h / 2 - span; y <= h / 2 + span; y++) {
            for (int x = w / 2 - span; x <= w / 2 + span; x++) {
                sr[k] = cr[y * w + x];
                sg[k++] = cg[y * w + x];
            }
        }
        java.util.Arrays.sort(sr);
        java.util.Arrays.sort(sg);
        float mr = sr[sr.length / 2], mg = sg[sg.length / 2];
        double[][] fallback = hexagon(w0, h0);
        // and what is around it: the rim of the photo
        double rim = 0;
        int rimCount = 0;
        for (int x = 0; x < w; x += 3) {
            for (int y : new int[] {2, h - 3}) {
                rim += Math.hypot(cr[y * w + x] - mr, cg[y * w + x] - mg) < 0.03 ? 1 : 0;
                rimCount++;
            }
        }
        if (rim / rimCount > 0.5) {
            return new Found(fallback, false, "The box does not stand out from what is around it by its colour.");
        }
        boolean[] mask = new boolean[w * h];
        int[] queue = new int[w * h];
        int head = 0, tail = 0;
        for (int y = h / 2 - span; y <= h / 2 + span; y++) {
            for (int x = w / 2 - span; x <= w / 2 + span; x++) {
                int i = y * w + x;
                if (Math.hypot(cr[i] - mr, cg[i] - mg) < 0.03) {
                    mask[i] = true;
                    queue[tail++] = i;
                }
            }
        }
        boolean edge = false;
        while (head < tail) {
            int i = queue[head++];
            int x = i % w, y = i / w;
            edge |= x < 2 || y < 2 || x > w - 3 || y > h - 3;
            for (int d = 0; d < 4; d++) {
                int nx = x + (d == 0 ? 1 : d == 1 ? -1 : 0), ny = y + (d == 2 ? 1 : d == 3 ? -1 : 0);
                if (nx < 0 || ny < 0 || nx >= w || ny >= h) {
                    continue;
                }
                int j = ny * w + nx;
                if (!mask[j] && Math.hypot(cr[j] - mr, cg[j] - mg) < 0.03 && ch[0][j] + ch[1][j] + ch[2][j] > 60) {
                    mask[j] = true;
                    queue[tail++] = j;
                }
            }
        }
        int area = tail;
        if (area < 0.01 * w * h) {
            return new Found(fallback, false, "No box was found in the middle of the photo.");
        }
        // its rim, and the six-cornered shape around it
        List<double[]> border = new ArrayList<>();
        for (int n = 0; n < tail; n++) {
            int i = queue[n];
            int x = i % w, y = i / w;
            if (x == 0 || y == 0 || x == w - 1 || y == h - 1 || !mask[i - 1] || !mask[i + 1] || !mask[i - w] || !mask[i + w]) {
                border.add(new double[] {x, y});
            }
        }
        List<double[]> hull = hull(border);
        while (hull.size() > 6) {
            int least = 0;
            double leastArea = Double.MAX_VALUE;
            for (int i = 0; i < hull.size(); i++) {
                double[] a = hull.get((i + hull.size() - 1) % hull.size()), b = hull.get(i), c = hull.get((i + 1) % hull.size());
                double tri = Math.abs((b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0]));
                if (tri < leastArea) {
                    leastArea = tri;
                    least = i;
                }
            }
            hull.remove(least);
        }
        if (hull.size() < 6) {
            return new Found(fallback, false, "The outline found is not that of a box seen from a corner.");
        }
        // each side again, as the straight line through the rim along it; the corners are where the lines meet
        double mx = 0, my = 0;
        for (double[] p : hull) {
            mx += p[0] / 6;
            my += p[1] / 6;
        }
        double[][] lines = new double[6][];
        double reach = Math.max(2.5, 0.004 * Math.max(w, h));
        for (int i = 0; i < 6; i++) {
            double[] a = hull.get(i), b = hull.get((i + 1) % 6);
            double len = Math.hypot(b[0] - a[0], b[1] - a[1]);
            double ux = (b[0] - a[0]) / len, uy = (b[1] - a[1]) / len;
            double sx = 0, sy = 0, sxx = 0, sxy = 0, syy = 0;
            int count = 0;
            for (double[] p : border) {
                double t = ((p[0] - a[0]) * ux + (p[1] - a[1]) * uy) / len;
                double d = Math.abs((p[0] - a[0]) * uy - (p[1] - a[1]) * ux);
                if (t > 0.12 && t < 0.88 && d < reach) {
                    sx += p[0];
                    sy += p[1];
                    sxx += p[0] * p[0];
                    sxy += p[0] * p[1];
                    syy += p[1] * p[1];
                    count++;
                }
            }
            double nx = uy, ny = -ux, at;
            if (count >= 8) {
                double ax = sx / count, ay = sy / count;
                double vxx = sxx / count - ax * ax, vxy = sxy / count - ax * ay, vyy = syy / count - ay * ay;
                double angle = 0.5 * Math.atan2(2 * vxy, vxx - vyy);
                nx = -Math.sin(angle);
                ny = Math.cos(angle);
                at = nx * ax + ny * ay;
            } else {
                at = nx * a[0] + ny * a[1];
            }
            // outward by half a pixel: the rim is the middle of the last pixels of the box
            double out = nx * mx + ny * my - at < 0 ? 0.5 : -0.5;
            lines[i] = new double[] {nx, ny, at + out};
        }
        double[][] six = new double[6][];
        for (int i = 0; i < 6; i++) {
            double[] l1 = lines[(i + 5) % 6], l2 = lines[i];
            double det = l1[0] * l2[1] - l1[1] * l2[0];
            double[] p = Math.abs(det) < 1e-9 ? hull.get(i)
                    : new double[] {(l1[2] * l2[1] - l1[1] * l2[2]) / det, (l1[0] * l2[2] - l1[2] * l2[0]) / det};
            if (Math.hypot(p[0] - hull.get(i)[0], p[1] - hull.get(i)[1]) > 0.05 * Math.max(w, h)) {
                p = hull.get(i);
            }
            six[i] = new double[] {(p[0] + 0.5) / scale - 0.5, (p[1] + 0.5) / scale - 0.5};
        }
        double shape = 0;
        for (int i = 0; i < 6; i++) {
            double[] a = hull.get(i), b = hull.get((i + 1) % 6);
            shape += (a[0] * b[1] - a[1] * b[0]) / 2;
        }
        shape = Math.abs(shape);
        // name them: the lowest is the near corner on the floor; from it round both ways
        int low = 0;
        for (int i = 1; i < 6; i++) {
            low = six[i][1] > six[low][1] ? i : low;
        }
        double[] next = six[(low + 1) % 6], before = six[(low + 5) % 6];
        int step = next[0] > before[0] ? 1 : 5;                  // towards the right
        double[] b0 = six[low], b2 = six[(low + step) % 6], t2 = six[(low + 2 * step) % 6], apex = six[(low + 3 * step) % 6],
                t1 = six[(low + 4 * step) % 6], b1 = six[(low + 5 * step) % 6];
        double cx = (w0 - 1) / 2.0, cy = (h0 - 1) / 2.0;
        double[][] far = {b0, b1, b2, null, t1, t2, apex};
        double[][] near = {b0, b1, b2, apex, t1, t2, null};
        double[][] asFar = best(far, focal, cx, cy), asNear = best(near, focal, cx, cy);
        double[][] given = asNear != null && (asFar == null || asNear[1][0] < asFar[1][0]) ? near : far;
        double[][] fitted = given == near ? asNear : asFar;
        String why = "";
        if (edge) {
            why = "The box does not seem to be in the photo completely.";
        } else if (area < 0.9 * shape || area > 1.04 * shape) {
            why = "The outline found is not clearly that of a box seen from a corner.";
        } else if (fitted == null || Math.sqrt(fitted[1][0] / 6) > Math.max(3, 0.003 * Math.max(w0, h0))) {
            why = "The outline found does not fit a box standing on the floor.";
        }
        return new Found(given, why.isEmpty(), why);
    }

    /** Six corners in the middle of a photo, for the loader to move where nothing was found. */
    static double[][] hexagon(int w, int h) {
        double cx = w / 2.0, cy = h / 2.0, r = 0.22 * Math.min(w, h);
        return new double[][] {{cx, cy + 1.3 * r}, {cx - r, cy + 0.7 * r}, {cx + r, cy + 0.7 * r}, null, {cx - r, cy - 0.7 * r}, {cx + r, cy - 0.7 * r},
            {cx, cy - 1.3 * r}};
    }

    private static float[] smooth(float[] v, int w, int h, int r) {
        float[] t = new float[w * h], out = new float[w * h];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                float sum = 0;
                int n = 0;
                for (int d = -r; d <= r; d++) {
                    if (x + d >= 0 && x + d < w) {
                        sum += v[y * w + x + d];
                        n++;
                    }
                }
                t[y * w + x] = sum / n;
            }
        }
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                float sum = 0;
                int n = 0;
                for (int d = -r; d <= r; d++) {
                    if (y + d >= 0 && y + d < h) {
                        sum += t[(y + d) * w + x];
                        n++;
                    }
                }
                out[y * w + x] = sum / n;
            }
        }
        return out;
    }

    /** The convex hull of points, round once. */
    private static List<double[]> hull(List<double[]> points) {
        List<double[]> p = new ArrayList<>(points);
        p.sort((a, b) -> a[0] != b[0] ? Double.compare(a[0], b[0]) : Double.compare(a[1], b[1]));
        int n = p.size();
        if (n < 3) {
            return p;
        }
        double[][] out = new double[2 * n][];
        int k = 0;
        for (int i = 0; i < n; i++) {
            while (k >= 2 && turn(out[k - 2], out[k - 1], p.get(i)) <= 0) {
                k--;
            }
            out[k++] = p.get(i);
        }
        for (int i = n - 2, lower = k + 1; i >= 0; i--) {
            while (k >= lower && turn(out[k - 2], out[k - 1], p.get(i)) <= 0) {
                k--;
            }
            out[k++] = p.get(i);
        }
        return new ArrayList<>(java.util.Arrays.asList(out).subList(0, k - 1));
    }

    private static double turn(double[] a, double[] b, double[] c) {
        return (b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0]);
    }
}
