package com.warehousecube.ui.viewer;

import javafx.scene.paint.Color;

/**
 * The light of the 3D view, worked out once per colour and face instead of per pixel.
 *
 * <p>Everything the view draws is flat-sided and lit from far away, so a face has one shade:
 * a matt surface under white ambient light (1.5), a sky-and-ground light (white above,
 * {@code #5b6472} below, 0.9) and two far lights, from (6, 12, 9) with 1.6 and from
 * (-8, 6, -6) with 0.5. The sum goes through a filmic tone curve and is written as an sRGB
 * colour. Lines and flat tints skip the lights but pass the same curve.
 *
 * <p>Normals are given in the trailer's own axes (x toward the doors, y from the left wall,
 * z up); colours are packed as {@code 0xAARRGGBB}.
 */
public final class Shade {
    private Shade() {
    }

    private static final double AMBIENT = 1.5;
    private static final double SKY = 0.9;
    private static final double[] GROUND = linear("#5b6472");
    private static final double[] KEY = unit(6, 12, 9);
    private static final double KEY_POWER = 1.6;
    private static final double[] FILL = unit(-8, 6, -6);
    private static final double FILL_POWER = 0.5;

    private static double[] unit(double x, double y, double z) {
        double n = Math.sqrt(x * x + y * y + z * z);
        return new double[] {x / n, y / n, z / n};
    }

    private static double toLinear(double c) {
        return c <= 0.04045 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
    }

    private static double toSrgb(double c) {
        return c <= 0.0031308 ? c * 12.92 : 1.055 * Math.pow(c, 1 / 2.4) - 0.055;
    }

    /** A colour as written in a style sheet ({@code #257de0}), as linear red, green, blue. */
    public static double[] linear(String css) {
        Color c = parse(css);
        return new double[] {toLinear(c.getRed()), toLinear(c.getGreen()), toLinear(c.getBlue())};
    }

    /** Reads a colour; something that is no colour is shown as mid grey rather than failing the whole view. */
    public static Color parse(String css) {
        try {
            return Color.web(css);
        } catch (RuntimeException e) {
            return Color.GRAY;
        }
    }

    private static double clamp(double v) {
        return v < 0 ? 0 : v > 1 ? 1 : v;
    }

    private static double curve(double v) {
        return (v * (v + 0.0245786) - 0.000090537) / (v * (0.983729 * v + 0.4329510) + 0.238081);
    }

    /** The filmic tone curve: linear light in, linear light for the screen out. */
    static double[] tone(double r, double g, double b) {
        r /= 0.6;
        g /= 0.6;
        b /= 0.6;
        double x = curve(0.59719 * r + 0.35458 * g + 0.04823 * b);
        double y = curve(0.07600 * r + 0.90834 * g + 0.01566 * b);
        double z = curve(0.02840 * r + 0.13383 * g + 0.83777 * b);
        return new double[] {
            clamp(1.60475 * x - 0.53108 * y - 0.07367 * z),
            clamp(-0.10208 * x + 1.10813 * y - 0.00605 * z),
            clamp(-0.00327 * x - 0.07276 * y + 1.07602 * z)};
    }

    private static int pack(double[] linear) {
        int r = (int) Math.round(toSrgb(linear[0]) * 255);
        int g = (int) Math.round(toSrgb(linear[1]) * 255);
        int b = (int) Math.round(toSrgb(linear[2]) * 255);
        return 0xff000000 | (r << 16) | (g << 8) | b;
    }

    /** The shade of a matt face of this colour whose outward normal is (nx, ny, nz) in the trailer's axes. */
    public static int lit(String css, double nx, double ny, double nz) {
        double[] c = linear(css);
        // the scene is y-up: the trailer's z is up, its y runs away from the viewer's left wall
        double wx = nx;
        double wy = nz;
        double wz = -ny;
        double weight = 0.5 * wy + 0.5;
        double key = Math.max(0, wx * KEY[0] + wy * KEY[1] + wz * KEY[2]) * KEY_POWER;
        double fill = Math.max(0, wx * FILL[0] + wy * FILL[1] + wz * FILL[2]) * FILL_POWER;
        double[] out = new double[3];
        for (int i = 0; i < 3; i++) {
            double light = AMBIENT + SKY * (GROUND[i] * (1 - weight) + weight) + key + fill;
            out[i] = c[i] * light / Math.PI;
        }
        return pack(tone(out[0], out[1], out[2]));
    }

    /** A colour that takes no light (lines, flat tints), as it comes out on screen. */
    public static int unlit(String css) {
        double[] c = linear(css);
        return pack(tone(c[0], c[1], c[2]));
    }

    /** A colour exactly as written, for what is not part of the lit scene. */
    public static int plain(String css) {
        Color c = parse(css);
        return 0xff000000 | ((int) Math.round(c.getRed() * 255) << 16) | ((int) Math.round(c.getGreen() * 255) << 8) | (int) Math.round(c.getBlue() * 255);
    }

    /** {@code top} laid over {@code bottom} with an opacity; both opaque. */
    public static int over(int top, double opacity, int bottom) {
        int r = mix((top >> 16) & 0xff, (bottom >> 16) & 0xff, opacity);
        int g = mix((top >> 8) & 0xff, (bottom >> 8) & 0xff, opacity);
        int b = mix(top & 0xff, bottom & 0xff, opacity);
        return 0xff000000 | (r << 16) | (g << 8) | b;
    }

    private static int mix(int top, int bottom, double opacity) {
        return (int) Math.round(top * opacity + bottom * (1 - opacity));
    }

    /**
     * {@code top} at {@code topOpacity} laid over {@code bottom} at {@code bottomOpacity}, as one
     * see-through colour that looks the same over any background.
     */
    public static int overGlass(int top, double topOpacity, int bottom, double bottomOpacity) {
        double alpha = 1 - (1 - topOpacity) * (1 - bottomOpacity);
        double under = bottomOpacity * (1 - topOpacity);
        int r = (int) Math.round((((top >> 16) & 0xff) * topOpacity + ((bottom >> 16) & 0xff) * under) / alpha);
        int g = (int) Math.round((((top >> 8) & 0xff) * topOpacity + ((bottom >> 8) & 0xff) * under) / alpha);
        int b = (int) Math.round(((top & 0xff) * topOpacity + (bottom & 0xff) * under) / alpha);
        return ((int) Math.round(alpha * 255) << 24) | (r << 16) | (g << 8) | b;
    }

    /** The same colour with an opacity. */
    public static int withOpacity(int argb, double opacity) {
        return ((int) Math.round(clamp(opacity) * 255) << 24) | (argb & 0xffffff);
    }

    /** A packed colour as a paint. */
    public static Color color(int argb) {
        return Color.rgb((argb >> 16) & 0xff, (argb >> 8) & 0xff, argb & 0xff, ((argb >>> 24) & 0xff) / 255.0);
    }

    /** A packed colour as a paint with another opacity. */
    public static Color color(int argb, double opacity) {
        return Color.rgb((argb >> 16) & 0xff, (argb >> 8) & 0xff, argb & 0xff, clamp(opacity));
    }
}
