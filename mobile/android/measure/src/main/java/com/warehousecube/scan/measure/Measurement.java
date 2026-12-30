package com.warehousecube.scan.measure;

/**
 * The size of a box as it is shown for confirmation: three sides in metres, and how the scan
 * that gave them went. Nothing in it is a guess of accuracy: {@link #spread} is how far the
 * single looks of this scan lay apart, which says how repeatable the scan was and nothing about
 * an error all looks share.
 */
public final class Measurement {
    /** How a size came about, in a word. Never a percentage. */
    public enum Quality {
        /** Steady, seen from several sides, the surface under the box seen. */
        HIGH("high", "High"),
        /** Steady. */
        MEDIUM("medium", "Medium"),
        /** Confirmed before the looks agreed well. */
        LOW("low", "Low"),
        /** From corners the user set by hand. */
        MANUAL("manual", "Corners set by hand"),
        /** The numbers were changed by hand after the scan. */
        ADJUSTED("adjusted", "Adjusted by hand");

        /** The word sent to the desktop. */
        public final String key;
        public final String label;

        Quality(String key, String label) {
            this.key = key;
            this.label = label;
        }
    }

    /** The longer side of the footprint, the shorter one, and the height, in metres. */
    public final double length, width, height;
    public final Quality quality;
    /** Twice the robust standard deviation of the looks for length, width, height, metres; null when there were no repeated looks. */
    public final double[] spread;
    /** The looks the size rests on. */
    public final int looks;

    public Measurement(double sideA, double sideB, double height, Quality quality, double[] spreadAbH, int looks) {
        boolean swap = sideB > sideA;
        this.length = swap ? sideB : sideA;
        this.width = swap ? sideA : sideB;
        this.height = height;
        this.quality = quality;
        this.spread = spreadAbH == null ? null : new double[] {spreadAbH[swap ? 1 : 0], spreadAbH[swap ? 0 : 1], spreadAbH[2]};
        this.looks = looks;
    }

    public double cubicMeters() {
        return LengthUnit.cubicMeters(length, width, height);
    }

    public double cubicFeet() {
        return LengthUnit.cubicFeet(cubicMeters());
    }

    /** The largest of the three spreads in metres; NaN when there is none. */
    public double worstSpread() {
        return spread == null ? Double.NaN : Math.max(spread[0], Math.max(spread[1], spread[2]));
    }

    /** The same box with other numbers, typed by the user. */
    public Measurement adjusted(double l, double w, double h) {
        return new Measurement(l, w, h, Quality.ADJUSTED, null, looks);
    }
}
