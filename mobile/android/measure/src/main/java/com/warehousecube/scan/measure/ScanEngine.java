package com.warehousecube.scan.measure;

/**
 * What happens to every camera frame while a box is scanned: choose where to look, find the box
 * there, hand the result to the tracker. The app gives it the points of the frame and the
 * camera; it knows nothing of Android.
 *
 * <p>Where to look: the box found before, as long as it is found again; the place the user
 * tapped; otherwise the middle of the image and, when nothing is there, eight places around it.
 */
public final class ScanEngine {
    public final BoxDetector detector;
    public final ScanTracker tracker;

    private double[] tapped;       // a point of the world the user chose
    private double[] pick;         // a tap not yet turned into a point: [x, y] as shares of the image
    private int pickAge;
    private final Pose lastPose = new Pose();
    private double lastTime = Double.NaN;

    /** The places looked at when nothing is chosen, as shares of the image: the middle first. */
    private static final double[][] AIMS = {{0.5, 0.5}, {0.5, 0.36}, {0.5, 0.64}, {0.36, 0.5}, {0.64, 0.5}, {0.36, 0.36}, {0.64, 0.36}, {0.36, 0.64}, {0.64, 0.64}};

    public ScanEngine() {
        this(new BoxDetector(), new ScanTracker());
    }

    public ScanEngine(BoxDetector detector, ScanTracker tracker) {
        this.detector = detector;
        this.tracker = tracker;
    }

    /** Start again: forget the box and what was tapped. */
    public synchronized void reset() {
        tracker.reset();
        tapped = null;
        pick = null;
        lastTime = Double.NaN;
    }

    /** The user tapped the image at (x, y), given as shares of its width and height: measure what is there. */
    public synchronized void select(double x, double y) {
        pick = new double[] {x, y};
        pickAge = 0;
    }

    /**
     * One frame.
     *
     * @param cloud      the points of the frame in the world; may be null when the frame has none
     * @param in         the camera's calibration for the image the shares of {@link #select} refer to
     * @param pose       where the camera is
     * @param seconds    the time of the frame
     * @param info       its conditions; speed and turn are filled in here
     * @param levelHints heights of level surfaces the AR session knows; may be null
     */
    public synchronized void frame(PointCloud cloud, Intrinsics in, Pose pose, double seconds, FrameInfo info, double[] levelHints) {
        motion(pose, seconds, info);
        if (!info.tracking || cloud == null || cloud.size == 0) {
            tracker.look(null, info);
            return;
        }
        BoxDetector.Result result = null;
        if (pick != null) {
            double[] seed = BoxDetector.seedOnRay(cloud, pose.t, ray(in, pose, pick[0], pick[1]), detector.params.sparseSpacing);
            if (seed != null) {
                tracker.reset();
                tapped = seed;
                pick = null;
            } else if (++pickAge > 20) {
                pick = null;                           // nothing was measured where the user tapped
            }
        }
        BoxEstimate known = tracker.box();
        if (known != null) {
            result = detector.detect(cloud, new double[] {known.cx, known.topY, known.cz}, levelHints);
        } else if (tapped != null) {
            result = detector.detect(cloud, tapped, levelHints);
        }
        if (known == null && tapped == null || known != null && result.estimate == null && tapped == null && tracker.misses() >= 30) {
            // nothing chosen, or the box has been out of sight for a while: what is in the middle of the image
            BoxDetector.Result first = result;
            for (double[] aim : AIMS) {
                double[] seed = BoxDetector.seedOnRay(cloud, pose.t, ray(in, pose, aim[0], aim[1]), detector.params.sparseSpacing);
                if (seed == null) {
                    continue;
                }
                BoxDetector.Result r = detector.detect(cloud, seed, levelHints);
                if (first == null) {
                    first = r;                         // what the middle says is what the user is told
                }
                if (r.estimate != null) {
                    first = r;
                    break;
                }
            }
            result = first;
        }
        tracker.look(result, info);
    }

    private static double[] ray(Intrinsics in, Pose pose, double x, double y) {
        double[] c = new double[3], w = new double[3];
        in.ray(x * in.width, y * in.height, c);
        pose.rotate(c, w);
        return w;
    }

    /** How fast the camera moved and turned since the frame before. */
    private void motion(Pose pose, double seconds, FrameInfo info) {
        if (!Double.isNaN(lastTime) && seconds > lastTime && seconds - lastTime < 1) {
            double dt = seconds - lastTime;
            double dx = pose.t[0] - lastPose.t[0], dy = pose.t[1] - lastPose.t[1], dz = pose.t[2] - lastPose.t[2];
            info.speed = Math.sqrt(dx * dx + dy * dy + dz * dz) / dt;
            // the angle of the rotation between the two: from the trace of R_now · R_before^T
            double trace = 0;
            for (int i = 0; i < 9; i++) {
                trace += pose.r[i] * lastPose.r[i];
            }
            info.turn = Math.acos(Math.max(-1, Math.min(1, (trace - 1) / 2))) / dt;
        }
        System.arraycopy(pose.r, 0, lastPose.r, 0, 9);
        System.arraycopy(pose.t, 0, lastPose.t, 0, 3);
        lastTime = seconds;
    }
}
