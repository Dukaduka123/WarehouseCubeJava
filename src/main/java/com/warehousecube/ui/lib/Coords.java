package com.warehousecube.ui.lib;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One coordinate system, shared with the packing engine.
 *
 * <pre>
 *   engine x : distance from the front wall (cab end) toward the doors
 *   engine y : distance from the left wall (left when standing at the doors, looking in)
 *   engine z : height above the floor
 * </pre>
 *
 * <p>The 3D scene is y-up, so the whole trailer lives inside one group that is rotated a
 * quarter turn about the x axis (see {@link #ENGINE_ROTATION}). Inside that group every object
 * is positioned with the engine's own numbers; nothing is re-derived for display.
 * Scene units are metres: the group is also scaled by {@link #CM} (0.01).
 *
 * <p>Views are named {@code iso, top, left, right, rear, front}.
 */
public final class Coords {
    private Coords() {
    }

    public static final double CM = 0.01;
    /** Rotation (radians, about x) that takes the engine's z-up frame to the scene's y-up frame. */
    public static final double[] ENGINE_ROTATION = {-Math.PI / 2, 0, 0};

    /** A box in engine centimetres. */
    public record Box(double x, double y, double z, double l, double w, double h) {
    }

    /** Where the camera stands and the point it looks at, in world metres. */
    public record Camera(double[] position, double[] target) {
    }

    /** A point in engine centimetres as world metres: (x, y, z) -> (x, z, -y). */
    public static double[] engineToWorld(double x, double y, double z) {
        return new double[] {x * CM, z * CM, zero(-y * CM)};
    }

    /** The inverse: world metres back to engine centimetres. */
    public static double[] worldToEngine(double wx, double wy, double wz) {
        return new double[] {wx / CM, zero(-wz / CM), wy / CM};
    }

    /** A negative zero or a non-number becomes a plain zero. */
    private static double zero(double v) {
        return v == 0 || Double.isNaN(v) ? 0.0 : v;
    }

    /** Centre of a box, in engine centimetres (where a cube of size l × w × h sits). */
    public static double[] boxCenter(Box b) {
        return new double[] {b.x + b.l / 2, b.y + b.w / 2, b.z + b.h / 2};
    }

    private static double[] sub(double[] a, double[] b) {
        return new double[] {a[0] - b[0], a[1] - b[1], a[2] - b[2]};
    }

    private static double dot(double[] a, double[] b) {
        return a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
    }

    private static double[] cross(double[] a, double[] b) {
        return new double[] {a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]};
    }

    private static double[] unit(double[] a) {
        double n = Math.sqrt(a[0] * a[0] + a[1] * a[1] + a[2] * a[2]);
        if (n == 0 || Double.isNaN(n)) {
            n = 1;
        }
        return new double[] {a[0] / n, a[1] / n, a[2] / n};
    }

    /** Direction from the trailer toward the camera for each named view (world axes). */
    public static final Map<String, double[]> VIEW_DIRECTIONS;

    static {
        Map<String, double[]> m = new LinkedHashMap<>();
        // outside the left wall, near the doors, looking in and down
        m.put("iso", unit(new double[] {0.72, 0.5, 0.9}));
        m.put("top", new double[] {0, 1, 0});
        m.put("left", new double[] {0, 0, 1});       // world +z is outside the left wall
        m.put("right", new double[] {0, 0, -1});
        m.put("rear", unit(new double[] {1, 0.16, 0}));
        m.put("front", unit(new double[] {-1, 0.16, 0}));
        VIEW_DIRECTIONS = Collections.unmodifiableMap(m);
    }

    public static Camera cameraFor(String view, double length, double width, double height) {
        return cameraFor(view, length, width, height, 1.6, 32);
    }

    /**
     * Where the camera stands for a named view, in world metres, and the point it looks at.
     * The distance is chosen so the whole trailer fits the viewport with a margin, for any
     * trailer size and any window shape. "left" looks at the left wall from outside, "rear"
     * looks in through the doors, "front" looks back from the cab end.
     */
    public static Camera cameraFor(String view, double length, double width, double height, double aspect, double fovDeg) {
        double L = length * CM;
        double W = width * CM;
        double H = height * CM;
        double[] target = {L / 2, H / 2, -W / 2};
        double[] dir = VIEW_DIRECTIONS.get(view);
        // the camera's own axes: straight down has no natural "up", so the doors go to the right
        double[] forward = {-dir[0], -dir[1], -dir[2]};
        double[] right = "top".equals(view) ? new double[] {1, 0, 0} : unit(cross(forward, new double[] {0, 1, 0}));
        double[] up = cross(right, forward);
        double hx = 0;
        double hy = 0;
        double hd = 0;
        for (double x : new double[] {0, L}) {
            for (double y : new double[] {0, H}) {
                for (double z : new double[] {0, -W}) {
                    double[] p = sub(new double[] {x, y, z}, target);
                    hx = Math.max(hx, Math.abs(dot(p, right)));
                    hy = Math.max(hy, Math.abs(dot(p, up)));
                    hd = Math.max(hd, dot(p, dir));
                }
            }
        }
        double tanV = Math.tan((fovDeg * Math.PI) / 360);
        double tanH = tanV * Math.max(aspect, 0.2);
        double distance = (Math.max(hy / tanV, hx / tanH) + hd) * 1.12;
        // a hair off the vertical for the top view, so the orbit controls keep a defined heading
        double[] nudge = "top".equals(view) ? new double[] {0, 0, 0.0005 * distance} : new double[] {0, 0, 0};
        return new Camera(
                new double[] {target[0] + dir[0] * distance + nudge[0], target[1] + dir[1] * distance + nudge[1], target[2] + dir[2] * distance + nudge[2]},
                target);
    }
}
