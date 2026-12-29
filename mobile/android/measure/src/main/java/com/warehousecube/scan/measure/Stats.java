package com.warehousecube.scan.measure;

import java.util.Arrays;

/** Robust statistics on small arrays. */
public final class Stats {
    private Stats() {
    }

    /** MAD of a normal distribution times this is its standard deviation. */
    public static final double MAD_TO_SIGMA = 1.4826;

    /** The value at fraction {@code p} (0..1) of the first {@code n} values, linearly interpolated; the array is not changed. */
    public static double percentile(double[] values, int n, double p) {
        if (n <= 0) {
            return Double.NaN;
        }
        double[] s = Arrays.copyOf(values, n);
        Arrays.sort(s);
        return sortedPercentile(s, n, p);
    }

    public static double sortedPercentile(double[] sorted, int n, double p) {
        if (n <= 0) {
            return Double.NaN;
        }
        double at = Math.max(0, Math.min(1, p)) * (n - 1);
        int lo = (int) Math.floor(at);
        int hi = Math.min(n - 1, lo + 1);
        return sorted[lo] + (sorted[hi] - sorted[lo]) * (at - lo);
    }

    public static double median(double[] values, int n) {
        return percentile(values, n, 0.5);
    }

    /** The median absolute deviation from {@code center}. */
    public static double mad(double[] values, int n, double center) {
        double[] d = new double[n];
        for (int i = 0; i < n; i++) {
            d[i] = Math.abs(values[i] - center);
        }
        return median(d, n);
    }

    /** A robust standard deviation: 1.4826 times the MAD around the median. */
    public static double robustSigma(double[] values, int n) {
        return n == 0 ? Double.NaN : MAD_TO_SIGMA * mad(values, n, median(values, n));
    }

    /**
     * The angle the given angles (radians) span on the circle: 2π minus their largest gap.
     * Zero for fewer than two angles.
     */
    public static double angularSpan(double[] angles, int n) {
        if (n < 2) {
            return 0;
        }
        double[] s = new double[n];
        for (int i = 0; i < n; i++) {
            double a = angles[i] % (2 * Math.PI);
            s[i] = a < 0 ? a + 2 * Math.PI : a;
        }
        Arrays.sort(s);
        double gap = s[0] + 2 * Math.PI - s[n - 1];
        for (int i = 1; i < n; i++) {
            gap = Math.max(gap, s[i] - s[i - 1]);
        }
        return 2 * Math.PI - gap;
    }
}
