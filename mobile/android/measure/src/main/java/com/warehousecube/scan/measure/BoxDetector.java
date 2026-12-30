package com.warehousecube.scan.measure;

import java.util.Arrays;

/**
 * Finds the box the user aims at in one cloud of points and fits an upright cuboid to it.
 *
 * <p>The world's Y axis is up (the AR session aligns it with gravity), so the surface a box
 * stands on and its top are levels of Y, and its footprint is a rectangle in the X–Z plane.
 *
 * <ol>
 * <li><b>Top level.</b> Among the points in a narrow column around the point aimed at, the
 * highest level that holds a good share of them.</li>
 * <li><b>Top face.</b> The points near that level that hang together with the column (a grid in
 * the X–Z plane, grown from the column). A neighbour of another height, or one with a gap, stays
 * out. A plane fitted to them must be level and flat.</li>
 * <li><b>Footprint.</b> The rectangle of least area around their hull gives a first direction.
 * Each side is then placed at the median of the outermost points of strips across it, plus half
 * the spacing of the samples (a sample lies up to one spacing inside the edge, half on average),
 * and the slope of those points along the side corrects the direction.</li>
 * <li><b>Upright faces.</b> Points below the top that lie on a side of the footprint the camera
 * faces. Where there are enough between the top and the support, their median distance moves
 * that side: depth noise along the ray does not shift a face fitted to many points.</li>
 * <li><b>Support.</b> The level where the faces end, taken from the surface seen in a ring
 * around the footprint (the level of that surface which is nearest to the lower ends of the
 * faces): the floor, a table, or the deck of a pallet that is larger than the box.</li>
 * </ol>
 *
 * No size is assumed anywhere; the thresholds are tolerances for noise, in {@link Params}.
 */
public final class BoxDetector {

    /** Tolerances. Lengths in metres. */
    public static final class Params {
        /** Half the thickness of the slab that counts as one level: {@code bandBase + bandPerMeter × distance}. */
        public double bandBase = 0.012;
        public double bandPerMeter = 0.012;
        /** The spacing assumed for points that come from no image grid (feature points). */
        public double sparseSpacing = 0.03;
        /** The smallest and the largest side that is measured. */
        public double minSide = 0.03;
        public double maxSide = 3.0;
        public int minTopPoints = 30;
        /** Points on an upright face, above the support, for the face to count as seen. */
        public int minSidePoints = 12;
        /** The largest tilt of the top from level, degrees. */
        public double maxTiltDeg = 7;
        /** The least share of its rectangle that the top's hull must fill. */
        public double minHullFill = 0.9;
        /** The largest share of the rectangle's cells without a point. */
        public double maxEmpty = 0.15;
        /** How far out the ring reaches in which the support is looked for. */
        public double ringOut = 0.25;
        public boolean refineWithSides = true;
    }

    public enum Failure {
        /** Nothing measured where the user aims. */
        NO_POINTS_AT_TARGET,
        /** Too few points on the top: too far away, or the depth is too thin. */
        TOO_FEW_POINTS,
        /** The box goes on beyond the rim of the image. */
        CUT_OFF,
        /** What is aimed at has no flat, level top. */
        TOP_NOT_FLAT,
        /** Its top is not a rectangle. */
        NOT_RECTANGULAR,
        /** Nothing is seen of what it stands on, nor of its upright faces. */
        NO_SUPPORT,
        TOO_SMALL,
        TOO_LARGE
    }

    public static final class Result {
        /** The box; null when none was found. */
        public BoxEstimate estimate;
        /** Why none was found; null when one was. */
        public Failure failure;
        /** From the camera to the point aimed at, metres; NaN when there is no such point. */
        public double distance = Double.NaN;
    }

    public final Params params;
    /** Figures behind the last refusal, for a diagnostic line; null when there are none. */
    public String note;

    public BoxDetector() {
        this(new Params());
    }

    public BoxDetector(Params params) {
        this.params = params;
    }

    /**
     * The point of the cloud a ray from the camera hits first: {@code [x, y, z]}, or null when
     * no point lies near the ray. {@code dir} need not be of unit length.
     */
    public static double[] seedOnRay(PointCloud c, double[] origin, double[] dir, double sparseSpacing) {
        double len = Math.sqrt(dir[0] * dir[0] + dir[1] * dir[1] + dir[2] * dir[2]);
        double dx = dir[0] / len, dy = dir[1] / len, dz = dir[2] / len;
        double bestT = Double.MAX_VALUE;
        int best = -1;
        for (int i = 0; i < c.size; i++) {
            double px = c.x[i] - origin[0], py = c.y[i] - origin[1], pz = c.z[i] - origin[2];
            double t = px * dx + py * dy + pz * dz;
            if (t <= 0.05 || t >= bestT) {
                continue;
            }
            double ex = px - t * dx, ey = py - t * dy, ez = pz - t * dz;
            double tol = c.angularSpacing > 0 ? Math.max(0.004, 0.75 * c.angularSpacing * t) : sparseSpacing;
            if (ex * ex + ey * ey + ez * ez <= tol * tol) {
                bestT = t;
                best = i;
            }
        }
        return best < 0 ? null : new double[] {c.x[best], c.y[best], c.z[best]};
    }

    /**
     * @param c          the points of one look
     * @param seed       a point on the box: where the user aims, or the middle of the top found before
     * @param levelHints heights of level surfaces the AR session knows (planes), may be null or empty
     */
    public Result detect(PointCloud c, double[] seed, double[] levelHints) {
        Result result = new Result();
        Params p = params;
        double dist = Math.sqrt(sq(seed[0] - c.camera[0]) + sq(seed[1] - c.camera[1]) + sq(seed[2] - c.camera[2]));
        result.distance = dist;
        double band = p.bandBase + p.bandPerMeter * dist;
        double spacing = c.angularSpacing > 0 ? c.angularSpacing * dist : p.sparseSpacing;
        double rho = Math.max(0.05, 4 * spacing);

        // ---- 1. the top level in the column around the seed
        double[] col = new double[256];
        int nCol = 0;
        for (int i = 0; i < c.size; i++) {
            if (sq(c.x[i] - seed[0]) + sq(c.z[i] - seed[2]) < rho * rho && c.y[i] > seed[1] - band) {
                if (nCol == col.length) {
                    col = Arrays.copyOf(col, nCol * 2);
                }
                col[nCol++] = c.y[i];
            }
        }
        if (nCol < 6) {
            return fail(result, Failure.NO_POINTS_AT_TARGET);
        }
        Arrays.sort(col, 0, nCol);
        int[] within = new int[nCol];
        int most = 0;
        for (int i = 0, lo = 0; i < nCol; i++) {
            while (col[i] - col[lo] > 2 * band) {
                lo++;
            }
            within[i] = i - lo + 1;
            most = Math.max(most, within[i]);
        }
        int at = nCol - 1;
        while (at > 0 && within[at] < 0.4 * most) {
            at--;
        }
        double top = col[at - within[at] / 2];

        // ---- 2. the top face: what hangs together with the column at that level
        int[] region = null;
        int n = 0;
        for (int pass = 0; pass < 2; pass++) {
            // seen at a low angle the samples on the top lie further apart towards the far side: by distance ÷ height above it
            double over = c.camera[1] - top;
            double stretch = c.angularSpacing > 0 && over > 0.02 ? Math.min(4, dist / over) : 1;
            region = grow(c, seed, top, band, rho, Math.max(0.008, spacing * Math.max(2.5, 1.6 * stretch)));
            n = region.length;
            if (n < 6) {
                return fail(result, n == 0 ? Failure.NO_POINTS_AT_TARGET : Failure.TOO_FEW_POINTS);
            }
            double[] ys = new double[n];
            for (int i = 0; i < n; i++) {
                ys[i] = c.y[region[i]];
            }
            double median = Stats.median(ys, n);
            boolean settled = Math.abs(median - top) < band / 4;
            top = median;
            if (settled) {
                break;
            }
        }
        if (n < p.minTopPoints) {
            return fail(result, Failure.TOO_FEW_POINTS);
        }
        double[] px = new double[n], py = new double[n], pz = new double[n];
        double conf = 0;
        boolean cut = false;
        for (int i = 0; i < n; i++) {
            int k = region[i];
            px[i] = c.x[k];
            py[i] = c.y[k];
            pz[i] = c.z[k];
            conf += c.confidence[k];
            cut |= c.rim[k];
        }
        if (cut) {
            return fail(result, Failure.CUT_OFF);
        }

        // ---- 3. the footprint
        double[] hull = Geometry.convexHull(px, pz, n);
        double hullArea = Geometry.polygonArea(hull);
        if (hullArea <= 0) {
            return fail(result, Failure.TOO_SMALL);
        }
        double s = Math.sqrt(hullArea / n);            // the spacing of the samples on the top
        double theta = Geometry.minAreaRect(hull)[2];
        double[] edges = new double[4];                // +u, −u, +v, −v
        double[] u = new double[n], v = new double[n];
        // How far inside the edge the outermost sample of a strip lies on average. A strip one mean
        // spacing wide holds one sample per (area of a sample's patch ÷ s) across it, and the
        // outermost is half of that inside. The patch of a pixel on a level surface grows with the
        // cube of the distance (δ²·d³ ÷ the camera's height above the surface), so the far side of
        // the top is sampled more thinly than the near side.
        double[] inset = new double[n];
        double camAbove = c.camera[1] - top;
        for (int i = 0; i < n; i++) {
            double half = s / 2;
            if (c.angularSpacing > 0 && camAbove > 0.05) {
                double d2 = sq(px[i] - c.camera[0]) + sq(py[i] - c.camera[1]) + sq(pz[i] - c.camera[2]);
                half = Math.min(1.5 * s, c.angularSpacing * c.angularSpacing * d2 * Math.sqrt(d2) / camAbove / (2 * s));
            }
            inset[i] = half;
        }
        for (int round = 0; round < 4; round++) {
            double cs = Math.cos(theta), sn = Math.sin(theta);
            for (int i = 0; i < n; i++) {
                u[i] = px[i] * cs + pz[i] * sn;
                v[i] = -px[i] * sn + pz[i] * cs;
            }
            double[] slope = new double[1];
            double weight = 0, turn = 0;
            for (int side = 0; side < 4; side++) {
                boolean alongU = side < 2;
                double w = edge(alongU ? u : v, alongU ? v : u, n, side % 2 == 0, s, inset, slope, edges, side);
                if (w > 0) {
                    // a rectangle turned by δ from the assumed direction: its ±u sides slope by −tan δ, its ±v sides by +tan δ
                    turn += w * Math.atan(alongU ? -slope[0] : slope[0]);
                    weight += w;
                }
            }
            double delta = weight > 0 ? turn / weight : 0;
            if (round == 3 || Math.abs(delta) < Math.toRadians(0.05) || Math.abs(delta) > Math.toRadians(20)) {
                break;
            }
            theta += delta;
        }
        double cs = Math.cos(theta), sn = Math.sin(theta);
        double a = edges[0] - edges[1], b = edges[2] - edges[3];
        if (a < p.minSide || b < p.minSide) {
            return fail(result, Failure.TOO_SMALL);
        }
        if (a > p.maxSide || b > p.maxSide) {
            return fail(result, Failure.TOO_LARGE);
        }
        if (hullArea < p.minHullFill * Math.max(1e-9, (a - s) * (b - s))) {
            return fail(result, Failure.NOT_RECTANGULAR);
        }
        // ---- 4. flat and level. The slab of the top also holds the uppermost strip of every upright
        // face the camera sees, at the rim of the footprint: only what lies inside the rim is asked.
        double rim = Math.max(1.5 * s, band / 2);
        double[] ix = new double[n], iy = new double[n], iz = new double[n];
        int inner = 0;
        for (int i = 0; i < n; i++) {
            if (u[i] < edges[0] - rim && u[i] > edges[1] + rim && v[i] < edges[2] - rim && v[i] > edges[3] + rim) {
                ix[inner] = px[i];
                iy[inner] = py[i];
                iz[inner++] = pz[i];
            }
        }
        if (inner < Math.max(12, n / 10)) {
            inner = n;
            ix = px;
            iy = py;
            iz = pz;
        } else {
            top = Stats.median(iy, inner);
        }
        double[] plane = Geometry.fitPlane(ix, iy, iz, inner);
        double tilt = Math.toDegrees(Math.acos(Math.min(1, Math.abs(plane[1]))));
        if (tilt > p.maxTiltDeg || plane[4] > 0.6 * band) {
            note = String.format(java.util.Locale.US, "tilt %.1f deg, rms %.4f, band %.4f, n %d", tilt, plane[4], band, inner);
            return fail(result, Failure.TOP_NOT_FLAT);
        }
        // holes: an L or a U has a hull like a rectangle's but empty cells inside it
        double g = 2.5 * s;
        int gu = Math.max(1, (int) Math.floor(a / g)), gv = Math.max(1, (int) Math.floor(b / g));
        boolean[] filled = new boolean[gu * gv];
        for (int i = 0; i < n; i++) {
            int iu = (int) ((u[i] - edges[1]) / a * gu), iv = (int) ((v[i] - edges[3]) / b * gv);
            if (iu >= 0 && iu < gu && iv >= 0 && iv < gv) {
                filled[iv * gu + iu] = true;
            }
        }
        int empty = 0;
        for (boolean f : filled) {
            empty += f ? 0 : 1;
        }
        if (empty > p.maxEmpty * filled.length) {
            return fail(result, Failure.NOT_RECTANGULAR);
        }

        // ---- 5. the upright faces and what the box stands on
        double camU = c.camera[0] * cs + c.camera[2] * sn, camV = -c.camera[0] * sn + c.camera[2] * cs;
        double tolSide = Math.max(0.02, band);
        double lowest = top - p.maxSide;
        double[][] sideY = new double[4][64];
        double[][] sideD = new double[4][64];
        int[] sideN = new int[4];
        double[] ring = new double[256];
        int nRing = 0;
        double ringIn = Math.max(0.015, s);
        for (int i = 0; i < c.size; i++) {
            double y = c.y[i];
            if (y >= top - band || y < lowest) {
                continue;
            }
            double pu = c.x[i] * cs + c.z[i] * sn, pv = -c.x[i] * sn + c.z[i] * cs;
            double[] out = {pu - edges[0], edges[1] - pu, pv - edges[2], edges[3] - pv};
            double outside = Math.max(Math.max(out[0], out[1]), Math.max(out[2], out[3]));
            if (outside > p.ringOut) {
                continue;
            }
            if (outside > ringIn && y < top - 2 * band) {
                if (nRing == ring.length) {
                    ring = Arrays.copyOf(ring, nRing * 2);
                }
                ring[nRing++] = y;
            }
            for (int side = 0; side < 4; side++) {
                double camOut = side == 0 ? camU - edges[0] : side == 1 ? edges[1] - camU : side == 2 ? camV - edges[2] : edges[3] - camV;
                if (camOut < 0.03 || Math.abs(out[side]) > tolSide) {
                    continue;                          // a face the camera does not look at, or a point off it
                }
                double along = side < 2 ? (pv - edges[3]) / b : (pu - edges[1]) / a;
                if (along < 0.1 || along > 0.9) {
                    continue;                          // the ends belong to the neighbouring face as well
                }
                if (sideN[side] == sideY[side].length) {
                    sideY[side] = Arrays.copyOf(sideY[side], sideN[side] * 2);
                    sideD[side] = Arrays.copyOf(sideD[side], sideN[side] * 2);
                }
                sideY[side][sideN[side]] = y;
                sideD[side][sideN[side]++] = out[side];
            }
        }
        int seen = 0;
        double ends = Double.MAX_VALUE;
        boolean[] sideSeen = new boolean[4];
        for (int side = 0; side < 4; side++) {
            if (sideN[side] < p.minSidePoints) {
                continue;
            }
            double low = Stats.percentile(sideY[side], sideN[side], 0.05);
            int above = 0;
            for (int i = 0; i < sideN[side]; i++) {
                above += sideY[side][i] > low + band ? 1 : 0;
            }
            if (above >= p.minSidePoints) {
                sideSeen[side] = true;
                seen++;
                ends = Math.min(ends, low);        // a neighbour in front of a face hides its foot: the face seen furthest down says where the box ends
            }
        }
        double[] peaks = levels(ring, nRing, band);
        double support = Double.NaN;
        boolean supportSeen = false;
        double tolSupport = Math.max(0.03, 2 * band);
        if (seen > 0) {
            double nearest = nearest(peaks, ends, tolSupport);
            if (!Double.isNaN(nearest)) {
                support = aroundLevel(ring, nRing, nearest, band);
                supportSeen = true;
            } else if (levelHints != null && !Double.isNaN(nearest(levelHints, ends, tolSupport))) {
                support = nearest(levelHints, ends, tolSupport);
                supportSeen = true;
            } else {
                support = ends;
            }
        } else if (peaks.length > 0) {
            // no face seen: the surface beside the box that most of the ring lies on, until a face shows where the box ends
            support = aroundLevel(ring, nRing, peaks[0], band);
            supportSeen = true;
        } else {
            return fail(result, Failure.NO_SUPPORT);
        }
        if (top - support < p.minSide) {
            return fail(result, Failure.TOO_SMALL);
        }
        if (p.refineWithSides) {
            for (int side = 0; side < 4; side++) {
                if (!sideSeen[side]) {
                    continue;
                }
                double[] d = new double[sideN[side]];
                int m = 0;
                for (int i = 0; i < sideN[side]; i++) {
                    if (sideY[side][i] > support + 2 * band && sideY[side][i] < top - 2 * band) {
                        d[m++] = sideD[side][i];
                    }
                }
                if (m >= 20) {
                    double shift = Stats.median(d, m);
                    if (Math.abs(shift) < 0.75 * tolSide) {
                        edges[side] += side % 2 == 0 ? shift : -shift;
                    }
                }
            }
            a = edges[0] - edges[1];
            b = edges[2] - edges[3];
        }

        BoxEstimate e = new BoxEstimate();
        double cu = (edges[0] + edges[1]) / 2, cv = (edges[2] + edges[3]) / 2;
        e.cx = cu * cs - cv * sn;
        e.cz = cu * sn + cv * cs;
        e.theta = theta;
        e.a = a;
        e.b = b;
        e.topY = top;
        e.supportY = support;
        e.topPoints = n;
        e.sidesSeen = seen;
        e.supportSeen = supportSeen;
        e.topRms = plane[4];
        e.distance = dist;
        e.azimuth = Math.atan2(c.camera[2] - e.cz, c.camera[0] - e.cx);
        e.meanConfidence = c.angularSpacing > 0 ? conf / n : Double.NaN;
        result.estimate = e;
        return result;
    }

    private static Result fail(Result r, Failure why) {
        r.failure = why;
        return r;
    }

    private static double sq(double v) {
        return v * v;
    }

    /** The points within {@code band} of the level {@code top} that are joined to the column around the seed through cells of a grid. */
    private int[] grow(PointCloud c, double[] seed, double top, double band, double rho, double cell) {
        double reach = params.maxSide;
        int[] cand = new int[1024];
        int n = 0;
        double minX = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, minZ = Double.MAX_VALUE, maxZ = -Double.MAX_VALUE;
        for (int i = 0; i < c.size; i++) {
            if (Math.abs(c.y[i] - top) < band && Math.abs(c.x[i] - seed[0]) < reach && Math.abs(c.z[i] - seed[2]) < reach) {
                if (n == cand.length) {
                    cand = Arrays.copyOf(cand, n * 2);
                }
                cand[n++] = i;
                minX = Math.min(minX, c.x[i]);
                maxX = Math.max(maxX, c.x[i]);
                minZ = Math.min(minZ, c.z[i]);
                maxZ = Math.max(maxZ, c.z[i]);
            }
        }
        if (n == 0) {
            return new int[0];
        }
        cell = Math.max(cell, Math.max(maxX - minX, maxZ - minZ) / 600);
        int nx = (int) ((maxX - minX) / cell) + 1, nz = (int) ((maxZ - minZ) / cell) + 1;
        byte[] state = new byte[nx * nz];              // 0 empty, 1 holds points, 2 reached
        int[] cellOf = new int[n];
        int[] queue = new int[nx * nz];
        int head = 0, tail = 0;
        for (int i = 0; i < n; i++) {
            int k = cand[i];
            int id = (int) ((c.z[k] - minZ) / cell) * nx + (int) ((c.x[k] - minX) / cell);
            cellOf[i] = id;
            if (state[id] == 0) {
                state[id] = 1;
            }
            if (state[id] == 1 && sq(c.x[k] - seed[0]) + sq(c.z[k] - seed[2]) < rho * rho) {
                state[id] = 2;
                queue[tail++] = id;
            }
        }
        while (head < tail) {
            int id = queue[head++];
            int ix = id % nx, iz = id / nx;
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) {
                    int jx = ix + dx, jz = iz + dz;
                    if (jx < 0 || jz < 0 || jx >= nx || jz >= nz) {
                        continue;
                    }
                    int j = jz * nx + jx;
                    if (state[j] == 1) {
                        state[j] = 2;
                        queue[tail++] = j;
                    }
                }
            }
        }
        int m = 0;
        int[] out = new int[n];
        for (int i = 0; i < n; i++) {
            if (state[cellOf[i]] == 2) {
                out[m++] = cand[i];
            }
        }
        return Arrays.copyOf(out, m);
    }

    /**
     * Where one side of the footprint lies. {@code across} is the coordinate that grows towards
     * the side (when {@code upper}) and {@code along} the one that runs along it. The points are
     * cut into strips of one sample spacing along the side; the outermost point of each strip is
     * a sample of the edge that lies a little inside it: by {@code inset} on average. The side is
     * put at the median of those samples moved out by that, and their slope along the side is returned in
     * {@code slope}. The result is the weight of that slope (the number of strips used), 0 when
     * the side has too few strips for one.
     */
    private static double edge(double[] across, double[] along, int n, boolean upper, double s, double[] inset, double[] slope, double[] edges, int side) {
        double lo = Double.MAX_VALUE, hi = -Double.MAX_VALUE;
        for (int i = 0; i < n; i++) {
            lo = Math.min(lo, along[i]);
            hi = Math.max(hi, along[i]);
        }
        int bins = Math.max(1, (int) Math.ceil((hi - lo) / s));
        double[] outer = new double[bins];
        double[] moved = new double[bins];
        Arrays.fill(outer, Double.NaN);
        for (int i = 0; i < n; i++) {
            int k = Math.min(bins - 1, (int) ((along[i] - lo) / s));
            double val = across[i];
            if (Double.isNaN(outer[k]) || (upper ? val > outer[k] : val < outer[k])) {
                outer[k] = val;
                moved[k] = val + (upper ? inset[i] : -inset[i]);
            }
        }
        // the strips at both ends see the corners, where the neighbouring sides cut in
        int skip = bins >= 10 ? Math.max(1, bins / 10) : 0;
        double[] xs = new double[bins], ys = new double[bins];
        int m = 0;
        for (int k = skip; k < bins - skip; k++) {
            if (!Double.isNaN(outer[k])) {
                xs[m] = lo + (k + 0.5) * s;
                ys[m++] = moved[k];
            }
        }
        if (m == 0) {
            edges[side] = upper ? -Double.MAX_VALUE : Double.MAX_VALUE;
            for (int i = 0; i < n; i++) {
                edges[side] = upper ? Math.max(edges[side], across[i]) : Math.min(edges[side], across[i]);
            }
            return 0;
        }
        double median = Stats.median(ys, m);
        edges[side] = median;
        if (m < 6) {
            return 0;
        }
        // the slope by least squares over the strips that are not far off (a dent from missing depth, a stray point)
        double tol = Math.max(1.5 * s, 3 * Stats.MAD_TO_SIGMA * Stats.mad(ys, m, median));
        double sx = 0, sy = 0, sxx = 0, sxy = 0;
        int k = 0;
        for (int i = 0; i < m; i++) {
            if (Math.abs(ys[i] - median) <= tol) {
                sx += xs[i];
                sy += ys[i];
                sxx += xs[i] * xs[i];
                sxy += xs[i] * ys[i];
                k++;
            }
        }
        double den = k * sxx - sx * sx;
        if (k < 6 || Math.abs(den) < 1e-12) {
            return 0;
        }
        slope[0] = (k * sxy - sx * sy) / den;
        return k;
    }

    /** The levels that hold many of the heights, the one with the most first: a histogram of 5 mm smoothed over the band. */
    static double[] levels(double[] ys, int n, double band) {
        if (n < 8) {
            return new double[0];
        }
        double lo = Double.MAX_VALUE, hi = -Double.MAX_VALUE;
        for (int i = 0; i < n; i++) {
            lo = Math.min(lo, ys[i]);
            hi = Math.max(hi, ys[i]);
        }
        double bin = 0.005;
        int bins = (int) ((hi - lo) / bin) + 1;
        if (bins > 4000) {
            return new double[0];
        }
        int[] hist = new int[bins];
        for (int i = 0; i < n; i++) {
            hist[(int) ((ys[i] - lo) / bin)]++;
        }
        // smoothed over a third of the band: a level surface is a narrow heap, an upright face beside it a low plain
        int half = Math.max(1, (int) Math.round(band / bin / 3));
        int apart = Math.max(2, (int) Math.round(band / bin));
        int[] smooth = new int[bins];
        for (int i = 0; i < bins; i++) {
            for (int j = Math.max(0, i - half); j <= Math.min(bins - 1, i + half); j++) {
                smooth[i] += hist[j];
            }
        }
        int least = Math.max(8, n / 10);
        double[] found = new double[8];
        int[] counts = new int[8];
        int m = 0;
        for (int i = 0; i < bins && m < found.length; i++) {
            if (smooth[i] < least) {
                continue;
            }
            boolean peak = true;
            for (int j = Math.max(0, i - apart); j <= Math.min(bins - 1, i + apart) && peak; j++) {
                peak = smooth[j] < smooth[i] || (smooth[j] == smooth[i] && j >= i);
            }
            if (peak) {
                // one level fills a run of equal counts as wide as the smoothing: the level is in its middle
                int end = i;
                while (end + 1 < bins && smooth[end + 1] == smooth[i]) {
                    end++;
                }
                found[m] = aroundLevel(ys, n, lo + ((i + end) / 2.0 + 0.5) * bin, band / 2);
                counts[m++] = smooth[i];
            }
        }
        for (int i = 0; i < m; i++) {                  // the fullest first
            for (int j = i + 1; j < m; j++) {
                if (counts[j] > counts[i]) {
                    int t = counts[i]; counts[i] = counts[j]; counts[j] = t;
                    double d = found[i]; found[i] = found[j]; found[j] = d;
                }
            }
        }
        return Arrays.copyOf(found, m);
    }

    private static double nearest(double[] levels, double to, double tol) {
        double best = Double.NaN;
        for (double l : levels) {
            if (Math.abs(l - to) <= tol && (Double.isNaN(best) || Math.abs(l - to) < Math.abs(best - to))) {
                best = l;
            }
        }
        return best;
    }

    private static double aroundLevel(double[] ys, int n, double level, double band) {
        double[] near = new double[n];
        int m = 0;
        for (int i = 0; i < n; i++) {
            if (Math.abs(ys[i] - level) <= band) {
                near[m++] = ys[i];
            }
        }
        return m == 0 ? level : Stats.median(near, m);
    }
}
