package com.warehousecube.scan.measure;

import java.util.ArrayList;
import java.util.List;

/**
 * Many looks at one box made into one size.
 *
 * <p>Every camera frame gives one {@link BoxEstimate} or a refusal. The tracker keeps the looks
 * that are of the same box, leaves out those that lie far from the others (a look with a hidden
 * corner, a frame taken while the phone moved), takes the median of the rest for every side, and
 * says when the looks agree well enough for the size to be shown as final. It also says what the
 * user should do next.
 *
 * <p>Not safe for use from several threads at once.
 */
public final class ScanTracker {

    /** Tolerances. Lengths in metres. */
    public static final class Params {
        /** Looks that agree before a size is final. */
        public int minLooks = 12;
        /** The most looks that are kept; older ones are dropped. */
        public int window = 90;
        /** A side is steady when its looks scatter by no more than {@code stableBase + stableShare × side} (robust standard deviation). */
        public double stableBase = 0.004;
        public double stableShare = 0.006;
        /** How far around the box the camera must have gone, degrees. */
        public double minSpanDeg = 12;
        /** A look is of another box when its centre is further than this from the others: the larger of {@code sameBase} and {@code sameShare × shorter side}. */
        public double sameBase = 0.06;
        public double sameShare = 0.35;
        /** Looks of another box in a row before the tracker starts again with that box. */
        public int switchAfter = 6;
        /** A look further than this many robust standard deviations from the median is left out. */
        public double outlierK = 3.0;
        /** Frames taken while the phone moves or turns faster than this are not used (m/s, rad/s). */
        public double maxSpeed = 0.7;
        public double maxTurn = 1.4;
        /** Below this brightness (0..1) the user is asked for more light. */
        public double minLight = 0.12;
        /** Distances between which a box is measured well. */
        public double near = 0.30;
        public double far = 2.8;
    }

    public enum State {
        /** No box yet. */
        SEARCHING,
        /** A box, but more looks are needed: drawn yellow. */
        SCANNING,
        /** The looks agree: drawn green. */
        STABLE,
        /** The looks disagree, or the phone has lost its position: drawn red. */
        UNRELIABLE
    }

    private static final class Look {
        double a, b, top, support, cx, cz, theta, azimuth, distance, confidence;
        int sides;
        boolean supportSeen;
    }

    public final Params params;
    private final List<Look> looks = new ArrayList<>();
    private double refTheta;
    private int strangers, misses, lostFrames;
    private BoxDetector.Failure lastFailure;
    private double lastDistance = Double.NaN;
    private FrameInfo info = new FrameInfo();
    private boolean latched;

    // ---- what the looks say, worked out after every look
    private int inliers, sideLooks, groundedLooks, sidesMost;
    private double a, b, top, support, cx, cz, theta, sigmaA, sigmaB, sigmaH, spanDeg, confidence, distance;
    private boolean grounded, steady, wild;

    public ScanTracker() {
        this(new Params());
    }

    public ScanTracker(Params params) {
        this.params = params;
    }

    public void reset() {
        looks.clear();
        strangers = misses = lostFrames = 0;
        lastFailure = null;
        lastDistance = Double.NaN;
        latched = false;
        inliers = 0;
        info = new FrameInfo();
    }

    /** The looks that are kept. */
    public int looks() {
        return looks.size();
    }

    /** Frames in a row without a box. */
    public int misses() {
        return misses;
    }

    /**
     * Take in what one frame gave.
     *
     * @param result what the detector found in it; null when the frame had nothing to look at
     * @param frame  the conditions of the frame
     */
    public void look(BoxDetector.Result result, FrameInfo frame) {
        info = frame == null ? new FrameInfo() : frame;
        if (!info.tracking) {
            lostFrames++;
            return;
        }
        lostFrames = 0;
        if (result == null || result.estimate == null) {
            misses++;
            lastFailure = result == null ? BoxDetector.Failure.NO_POINTS_AT_TARGET : result.failure;
            lastDistance = result == null ? Double.NaN : result.distance;
            return;
        }
        lastDistance = result.distance;
        if (tooFast()) {
            return;                                    // the box is there, but this frame is not one to measure from
        }
        misses = 0;
        lastFailure = null;
        BoxEstimate e = result.estimate;
        if (looks.isEmpty()) {
            refTheta = e.theta;
        }
        // one rectangle has four descriptions: the one whose direction is nearest to the first look's
        long quarter = Math.round((e.theta - refTheta) / (Math.PI / 2));
        Look l = new Look();
        l.theta = e.theta - quarter * Math.PI / 2;
        boolean swap = (quarter & 1) != 0;
        l.a = swap ? e.b : e.a;
        l.b = swap ? e.a : e.b;
        l.top = e.topY;
        l.support = e.supportY;
        l.cx = e.cx;
        l.cz = e.cz;
        l.azimuth = e.azimuth;
        l.distance = e.distance;
        l.confidence = e.meanConfidence;
        l.sides = e.sidesSeen;
        l.supportSeen = e.supportSeen;
        if (inliers > 0) {
            double reach = Math.max(params.sameBase, params.sameShare * Math.min(a, b));
            boolean same = Math.hypot(l.cx - cx, l.cz - cz) <= reach && Math.abs(l.top - top) <= Math.max(0.04, 0.02 + 0.02 * l.distance);
            if (!same) {
                if (++strangers >= params.switchAfter) {
                    reset();                           // the user aims at another box now
                    refTheta = e.theta;
                    l.theta = e.theta;
                    l.a = e.a;
                    l.b = e.b;
                    looks.add(l);
                    work();
                }
                return;
            }
        }
        strangers = 0;
        looks.add(l);
        if (looks.size() > params.window) {
            looks.remove(0);
        }
        work();
    }

    private boolean tooFast() {
        return info.speed > params.maxSpeed || info.turn > params.maxTurn;
    }

    private double tolerance(double side) {
        return params.stableBase + params.stableShare * side;
    }

    private void work() {
        int n = looks.size();
        double[] va = new double[n], vb = new double[n], vh = new double[n];
        for (int i = 0; i < n; i++) {
            Look l = looks.get(i);
            va[i] = l.a;
            vb[i] = l.b;
            vh[i] = l.top - l.support;
        }
        double ma = Stats.median(va, n), mb = Stats.median(vb, n), mh = Stats.median(vh, n);
        double ra = reach(va, n, ma), rb = reach(vb, n, mb), rh = reach(vh, n, mh);
        List<Look> in = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            if (Math.abs(va[i] - ma) <= ra && Math.abs(vb[i] - mb) <= rb && Math.abs(vh[i] - mh) <= rh) {
                in.add(looks.get(i));
            }
        }
        inliers = in.size();
        int m = inliers;
        double[] xa = new double[m], xb = new double[m], xt = new double[m], xs = new double[m], xh = new double[m];
        double[] xcx = new double[m], xcz = new double[m], xth = new double[m], az = new double[m], gs = new double[m], gh = new double[m];
        int g = 0;
        sideLooks = 0;
        sidesMost = 0;
        double conf = 0, dist = 0;
        int confN = 0;
        for (int i = 0; i < m; i++) {
            Look l = in.get(i);
            xa[i] = l.a;
            xb[i] = l.b;
            xt[i] = l.top;
            xs[i] = l.support;
            xh[i] = l.top - l.support;
            xcx[i] = l.cx;
            xcz[i] = l.cz;
            xth[i] = l.theta;
            az[i] = l.azimuth;
            dist += l.distance;
            if (l.supportSeen) {
                gs[g] = l.support;
                gh[g++] = l.top - l.support;
            }
            sideLooks += l.sides > 0 ? 1 : 0;
            sidesMost = Math.max(sidesMost, l.sides);
            if (!Double.isNaN(l.confidence)) {
                conf += l.confidence;
                confN++;
            }
        }
        groundedLooks = g;
        grounded = g >= Math.max(3, m * 3 / 10);
        a = Stats.median(xa, m);
        b = Stats.median(xb, m);
        top = Stats.median(xt, m);
        // where the surface under the box was seen beside it, those looks say where it ends
        support = grounded ? Stats.median(gs, g) : Stats.median(xs, m);
        cx = Stats.median(xcx, m);
        cz = Stats.median(xcz, m);
        theta = Stats.median(xth, m);
        sigmaA = Stats.robustSigma(xa, m);
        sigmaB = Stats.robustSigma(xb, m);
        sigmaH = grounded ? Stats.robustSigma(gh, g) : Stats.robustSigma(xh, m);
        spanDeg = Math.toDegrees(Stats.angularSpan(az, m));
        confidence = confN == 0 ? Double.NaN : conf / confN;
        distance = m == 0 ? Double.NaN : dist / m;

        double h = top - support;
        double ta = tolerance(a), tb = tolerance(b), th = tolerance(h);
        // steady: the looks scatter little, there are enough of them for their median to stand, and the newest third says the same as all
        boolean scatter = sigmaA <= 2 * ta && sigmaB <= 2 * tb && sigmaH <= 2 * th;
        double root = Math.sqrt(Math.max(1, m));
        boolean known = 1.25 * sigmaA / root <= ta / 2 && 1.25 * sigmaB / root <= tb / 2 && 1.25 * sigmaH / root <= th / 2;
        boolean still = true;
        if (m >= 9) {
            int from = m - m / 3;
            still = Math.abs(Stats.median(tail(xa, from, m), m - from) - a) <= ta
                    && Math.abs(Stats.median(tail(xb, from, m), m - from) - b) <= tb
                    && Math.abs(Stats.median(tail(xh, from, m), m - from) - Stats.median(xh, m)) <= th;
        }
        steady = m >= params.minLooks && scatter && known && still;
        wild = m >= params.minLooks && (sigmaA > 4 * ta || sigmaB > 4 * tb || sigmaH > 4 * th || m * 2 < n);
        if (steady && complete()) {
            latched = true;
        }
        if (wild) {
            latched = false;
        }
    }

    private static double[] tail(double[] v, int from, int to) {
        return java.util.Arrays.copyOfRange(v, from, to);
    }

    /** How far from the median a look may lie to be kept. */
    private double reach(double[] v, int n, double median) {
        double sigma = Stats.MAD_TO_SIGMA * Stats.mad(v, n, median);
        return Math.max(params.outlierK * sigma, 1.5 * tolerance(median));
    }

    /** Seen enough of it: the sides in a good share of the looks, and from more than one place. */
    private boolean complete() {
        return sideLooks >= Math.max(3, inliers * 3 / 10) && spanDeg >= params.minSpanDeg;
    }

    // ------------------------------------------------------------------ what is shown

    public State state() {
        if (looks.isEmpty() || inliers == 0) {
            return State.SEARCHING;
        }
        if (!info.tracking || wild) {
            return State.UNRELIABLE;
        }
        return latched ? State.STABLE : State.SCANNING;
    }

    /** 0..1: how far the scan has come. 1 only when the size is final. */
    public double progress() {
        if (inliers == 0) {
            return 0;
        }
        if (latched) {
            return 1;
        }
        double h = top - support;
        double root = Math.sqrt(inliers);
        double worst = Math.max(1.25 * sigmaA / root / (tolerance(a) / 2), Math.max(1.25 * sigmaB / root / (tolerance(b) / 2), 1.25 * sigmaH / root / (tolerance(h) / 2)));
        double p = 0.45 * Math.min(1, (double) inliers / params.minLooks)
                + 0.2 * Math.min(1, spanDeg / params.minSpanDeg)
                + 0.15 * Math.min(1, sideLooks / (double) Math.max(3, inliers * 3 / 10))
                + 0.2 * Math.min(1, worst <= 0 ? 1 : 1 / worst);
        return Math.min(0.97, p);
    }

    public Hint hint() {
        Params p = params;
        if (!info.tracking) {
            switch (info.trouble) {
                case DARK:
                    return Hint.LIGHT;
                case FAST:
                    return Hint.SLOWER;
                default:
                    return Hint.START;
            }
        }
        if (!Double.isNaN(info.light) && info.light < p.minLight) {
            return Hint.LIGHT;
        }
        if (info.waiting && (looks.isEmpty() || misses >= 4)) {
            return Hint.START;
        }
        if (tooFast()) {
            return Hint.SLOWER;
        }
        boolean none = looks.isEmpty() || inliers == 0;
        if (none || misses >= 4) {
            if (lastFailure == null) {
                return Hint.AIM;
            }
            switch (lastFailure) {
                case TOO_FEW_POINTS:
                    return !Double.isNaN(lastDistance) && lastDistance < 0.8 ? Hint.TOP_AND_SIDES : Hint.CLOSER;
                case CUT_OFF:
                    return Hint.FARTHER;
                case TOP_NOT_FLAT:
                    return Hint.NOT_A_BOX;
                case NOT_RECTANGULAR:
                    return Hint.WHOLE_TOP;
                case NO_SUPPORT:
                    return Hint.TOP_AND_SIDES;
                case TOO_SMALL:
                    return Hint.TOO_SMALL;
                case TOO_LARGE:
                    return Hint.TOO_LARGE;
                default:
                    return !Double.isNaN(lastDistance) && lastDistance > p.far ? Hint.CLOSER : Hint.AIM;
            }
        }
        if (wild) {
            return Hint.UNRELIABLE;
        }
        if (latched) {
            return Hint.DONE;
        }
        if (distance < p.near) {
            return Hint.FARTHER;
        }
        if (distance > p.far) {
            return Hint.CLOSER;
        }
        if (sideLooks < Math.max(3, inliers * 3 / 10)) {
            return Hint.TOP_AND_SIDES;
        }
        if (spanDeg < p.minSpanDeg) {
            return Hint.AROUND;
        }
        return Hint.STEADY;
    }

    /** The box as the looks so far give it, for drawing; null while there is none. */
    public BoxEstimate box() {
        if (inliers == 0) {
            return null;
        }
        BoxEstimate e = new BoxEstimate();
        e.cx = cx;
        e.cz = cz;
        e.theta = theta;
        e.a = a;
        e.b = b;
        e.topY = top;
        e.supportY = support;
        e.sidesSeen = sidesMost;
        e.supportSeen = grounded;
        e.distance = distance;
        e.meanConfidence = confidence;
        return e;
    }

    /**
     * The size, once there are enough looks for one that are not wild: with {@link
     * Measurement.Quality#LOW} while the looks do not agree well yet. Null before that, and
     * whenever the measurement is unreliable.
     */
    public Measurement measurement() {
        if (inliers < Math.max(4, params.minLooks / 2) || wild || !info.tracking) {
            return null;
        }
        double h = top - support;
        Measurement.Quality q = Measurement.Quality.LOW;
        if (latched) {
            boolean tight = sigmaA <= tolerance(a) && sigmaB <= tolerance(b) && sigmaH <= tolerance(h);
            boolean sure = Double.isNaN(confidence) || confidence >= 0.6;
            q = grounded && sidesMost >= 2 && spanDeg >= 2 * params.minSpanDeg && tight && sure ? Measurement.Quality.HIGH : Measurement.Quality.MEDIUM;
        }
        return new Measurement(a, b, h, q, new double[] {2 * sigmaA, 2 * sigmaB, 2 * sigmaH}, inliers);
    }

    /** How far around the box the camera went, degrees. */
    public double spanDegrees() {
        return inliers == 0 ? 0 : spanDeg;
    }

    /** True when the surface under the box was seen beside it in enough looks. */
    public boolean grounded() {
        return grounded;
    }
}
