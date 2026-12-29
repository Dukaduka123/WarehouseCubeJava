package com.warehousecube.scan.measure;

import java.util.Locale;

/** The four units a measured size is shown in. Everything is measured and kept in metres. */
public enum LengthUnit {
    IN("in", 0.0254, 1),
    FT("ft", 0.3048, 2),
    CM("cm", 0.01, 1),
    M("m", 1.0, 3);

    /** The sign written after a number. */
    public final String sign;
    /** One of this unit in metres. */
    public final double meters;
    /** Decimal places a length is written with. */
    public final int places;

    LengthUnit(String sign, double meters, int places) {
        this.sign = sign;
        this.meters = meters;
        this.places = places;
    }

    public double fromMeters(double m) {
        return m / meters;
    }

    public double toMeters(double value) {
        return value * meters;
    }

    /** A length in this unit with its sign, e.g. {@code 23.6 in}. */
    public String format(double m) {
        return number(fromMeters(m), places) + " " + sign;
    }

    /** The volume of a box in this unit cubed with its sign, e.g. {@code 1,234 in³}. */
    public String formatVolume(double cubicMeters) {
        double v = cubicMeters / (meters * meters * meters);
        int p = v >= 1000 ? 0 : v >= 100 ? 1 : v >= 1 ? 2 : 4;
        return number(v, p) + " " + sign + "\u00b3";
    }

    public static LengthUnit of(String sign) {
        for (LengthUnit u : values()) {
            if (u.sign.equalsIgnoreCase(sign)) {
                return u;
            }
        }
        return IN;
    }

    public static String number(double value, int places) {
        return String.format(Locale.US, "%." + places + "f", value);
    }

    // ---- volume

    public static final double CUBIC_FEET_PER_CUBIC_METER = 1.0 / (0.3048 * 0.3048 * 0.3048);

    public static double cubicMeters(double lengthM, double widthM, double heightM) {
        return lengthM * widthM * heightM;
    }

    public static double cubicFeet(double cubicMeters) {
        return cubicMeters * CUBIC_FEET_PER_CUBIC_METER;
    }

    public static double cubicInches(double cubicMeters) {
        return cubicMeters / (0.0254 * 0.0254 * 0.0254);
    }
}
