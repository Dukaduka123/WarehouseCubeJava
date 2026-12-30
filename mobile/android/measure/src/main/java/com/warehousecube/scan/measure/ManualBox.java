package com.warehousecube.scan.measure;

/**
 * A box from corners the user set by hand in the live camera image, for when it is not found
 * automatically. Still nothing is typed: three corners of the base are points of the world the
 * AR session gives for the taps (on the surface the box stands on), and the height comes from a
 * tap on a top corner, as the point of the upright line through a base corner that the ray of
 * the tap passes closest to.
 */
public final class ManualBox {
    private ManualBox() {
    }

    public enum Refusal {
        /** Two corners are (nearly) the same point. */
        CORNERS_TOO_CLOSE("Two corners are in the same place. Set them again"),
        /** The three base corners do not lie on one level. */
        NOT_LEVEL("The three corners are not on one level. Tap the corners where the box meets the floor"),
        /** The sides through the middle corner are not at a right angle. */
        NOT_SQUARE("The corners do not make a right angle. Tap three corners of the base, one after the other"),
        /** The tap for the height is not above a corner of the base. */
        TOP_NOT_ABOVE("Tap the top corner straight above one of the base corners"),
        /** The camera looks down too steeply for the height to be told. */
        TOO_STEEP("Hold the phone lower and look at the top corner from the side"),
        /** The top corner would be below the base. */
        NO_HEIGHT("The top corner is not above the base. Set the corners again");

        public final String text;

        Refusal(String text) {
            this.text = text;
        }
    }

    public static final class Result {
        public BoxEstimate estimate;
        public Refusal refusal;
    }

    /** The largest angle the two base sides may be off a right angle, degrees. */
    public static final double MAX_SKEW_DEG = 10;

    /**
     * The footprint from three corners of the base, {@code p1} being the corner between the other
     * two; each {@code [x, y, z]}. The estimate has no height yet (top and support are the level of
     * the corners).
     */
    public static Result base(double[] p0, double[] p1, double[] p2) {
        Result r = new Result();
        double ax = p0[0] - p1[0], az = p0[2] - p1[2], bx = p2[0] - p1[0], bz = p2[2] - p1[2];
        double la = Math.hypot(ax, az), lb = Math.hypot(bx, bz);
        if (la < 0.02 || lb < 0.02) {
            r.refusal = Refusal.CORNERS_TOO_CLOSE;
            return r;
        }
        double level = (p0[1] + p1[1] + p2[1]) / 3;
        double off = Math.max(Math.abs(p0[1] - level), Math.max(Math.abs(p1[1] - level), Math.abs(p2[1] - level)));
        if (off > Math.max(0.03, 0.04 * Math.max(la, lb))) {
            r.refusal = Refusal.NOT_LEVEL;
            return r;
        }
        double skew = Math.toDegrees(Math.asin(Math.max(-1, Math.min(1, (ax * bx + az * bz) / (la * lb)))));
        if (Math.abs(skew) > MAX_SKEW_DEG) {
            r.refusal = Refusal.NOT_SQUARE;
            return r;
        }
        // the direction of side a: between where p0 lies and where p2 says it should lie, weighted by the lengths
        double sign = ax * bz - az * bx >= 0 ? 1 : -1;           // which way round the corners go
        double ux = ax / la * la + sign * (bz / lb) * lb, uz = az / la * la - sign * (bx / lb) * lb;
        double ul = Math.hypot(ux, uz);
        ux /= ul;
        uz /= ul;
        double vx = -sign * uz, vz = sign * ux;                 // side b, at a right angle to it
        double a = ax * ux + az * uz, b = bx * vx + bz * vz;
        BoxEstimate e = new BoxEstimate();
        e.theta = Math.atan2(uz, ux);
        e.a = Math.abs(a);
        e.b = Math.abs(b);
        e.cx = p1[0] + (a * ux + b * vx) / 2;
        e.cz = p1[2] + (a * uz + b * vz) / 2;
        // BoxEstimate has its side b a quarter turn on from side a; here it may be a quarter turn back
        if (sign < 0) {
            e.theta += Math.PI / 2;
            double t = e.a;
            e.a = e.b;
            e.b = t;
        }
        e.supportY = level;
        e.topY = level;
        e.supportSeen = true;
        r.estimate = e;
        return r;
    }

    /**
     * The height from the ray of a tap on a top corner: the estimate of {@link #base} with its top set.
     *
     * @param origin where the camera was
     * @param dir    the direction of the tap's ray; need not be of unit length
     */
    public static Result height(BoxEstimate base, double[] origin, double[] dir) {
        Result r = new Result();
        double horizontal = Math.hypot(dir[0], dir[2]);
        double steep = Math.toDegrees(Math.atan2(Math.abs(dir[1]), horizontal));
        if (steep > 65) {
            r.refusal = Refusal.TOO_STEEP;
            return r;
        }
        double[] corners = base.corners();
        double best = Double.MAX_VALUE, y = Double.NaN, along = 0;
        for (int i = 0; i < 4; i++) {
            double[] hit = Geometry.rayToVertical(origin, dir, corners[3 * i], corners[3 * i + 2]);
            if (!Double.isNaN(hit[1]) && hit[2] > 0 && hit[1] < best) {
                best = hit[1];
                y = hit[0];
                along = hit[2] * Math.sqrt(dir[0] * dir[0] + dir[1] * dir[1] + dir[2] * dir[2]);
            }
        }
        if (Double.isNaN(y) || best > Math.max(0.04, 0.03 * along)) {
            r.refusal = Refusal.TOP_NOT_ABOVE;
            return r;
        }
        if (y - base.supportY < 0.02) {
            r.refusal = Refusal.NO_HEIGHT;
            return r;
        }
        BoxEstimate e = base.copy();
        e.topY = y;
        r.estimate = e;
        return r;
    }

    public static Measurement measurement(BoxEstimate e) {
        return new Measurement(e.a, e.b, e.height(), Measurement.Quality.MANUAL, null, 1);
    }
}
