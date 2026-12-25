package com.warehousecube.ui.viewer;

import com.warehousecube.ui.lib.Coords;

/**
 * The camera of the 3D view and what the mouse does with it: turning around the point it
 * looks at, moving sideways, and coming closer or going away.
 *
 * <p>The camera stands at {@link #position()} and looks at {@link #target()}, both in world
 * metres (y up, see {@link Coords}). It is either a perspective camera with a vertical field
 * of view of {@link #FOV} degrees, or it shows true proportions (no perspective) at
 * {@link #zoom()} pixels per metre. The distance to the target stays between
 * {@link #MIN_DISTANCE} and {@link #MAX_DISTANCE}. No toolkit is needed: this is arithmetic only.
 */
public final class OrbitCamera {
    /** Vertical field of view of the perspective camera, in degrees. */
    public static final double FOV = 32;
    public static final double MIN_DISTANCE = 0.5;
    public static final double MAX_DISTANCE = 160;
    /** How much one notch of the wheel changes the distance: 0.95 to the power of this. */
    public static final double ZOOM_SPEED = 0.9;
    /** What the perspective camera sees: from this near to this far, in metres. */
    public static final double NEAR = 0.05;
    public static final double FAR = 800;
    /** What the camera without perspective sees, in metres before and behind where it stands. */
    public static final double FLAT_NEAR = -300;
    public static final double FLAT_FAR = 800;
    private static final double EPS = 1e-6;
    private static final double TAN = Math.tan(FOV * Math.PI / 360);

    private final double[] position = {8, 6, 10};
    private final double[] target = {0, 0, 0};
    private boolean flat;
    private double zoom = 1;
    private double width = 1;
    private double height = 1;

    // the camera's own axes in the world: right, up, and backward (it looks along -back)
    private final double[] right = new double[3];
    private final double[] up = new double[3];
    private final double[] back = new double[3];

    public OrbitCamera() {
        axes();
    }

    // ------------------------------------------------------------------ state

    public double[] position() {
        return position.clone();
    }

    public double[] target() {
        return target.clone();
    }

    /** True when the camera shows true proportions (no perspective). */
    public boolean flat() {
        return flat;
    }

    /** Pixels per metre of the camera without perspective. */
    public double zoom() {
        return zoom;
    }

    public double width() {
        return width;
    }

    public double height() {
        return height;
    }

    public double distance() {
        return Math.sqrt(sq(position[0] - target[0]) + sq(position[1] - target[1]) + sq(position[2] - target[2]));
    }

    private static double sq(double v) {
        return v * v;
    }

    /** The size of the picture in pixels. A new size keeps the camera where it is. */
    public void resize(double w, double h) {
        width = Math.max(1, w);
        height = Math.max(1, h);
    }

    /** Stand at a position and look at a target. Without perspective the scale is the one that keeps the framing. */
    public void place(double[] at, double[] lookAt) {
        System.arraycopy(at, 0, position, 0, 3);
        System.arraycopy(lookAt, 0, target, 0, 3);
        if (flat) {
            zoom = flatZoom();
        }
        axes();
    }

    /** One of the named views of a trailer (sizes in centimetres), framed for the picture's shape. */
    public void frame(String view, double length, double widthCm, double heightCm) {
        Coords.Camera c = Coords.cameraFor(view, length, widthCm, heightCm, width / Math.max(1, height), FOV);
        place(c.position(), c.target());
    }

    /** Switch between perspective and true proportions; the framing is kept. */
    public void setFlat(boolean on) {
        flat = on;
        if (on) {
            zoom = flatZoom();
        }
        axes();
    }

    /** Multiply the scale of the camera without perspective (a picture taken at another size than the screen's). */
    public void scaleFlat(double factor) {
        zoom *= factor;
    }

    /** The scale without perspective that shows what the perspective camera frames at the target. */
    private double flatZoom() {
        return height / (2 * distance() * TAN);
    }

    private void axes() {
        double bx = position[0] - target[0];
        double by = position[1] - target[1];
        double bz = position[2] - target[2];
        double n = Math.sqrt(bx * bx + by * by + bz * bz);
        if (n == 0) {
            bx = 0;
            by = 0;
            bz = 1;
            n = 1;
        }
        bx /= n;
        by /= n;
        bz /= n;
        // right = worldUp x back
        double rx = bz;
        double rz = -bx;
        double rn = Math.sqrt(rx * rx + rz * rz);
        if (rn == 0) {
            // looking straight down or up: lean a hair so that the heading stays defined
            bz += 0.0001;
            n =Math.sqrt(bx * bx + by * by + bz * bz);
            bx /= n;
            by /= n;
            bz /= n;
            rx = bz;
            rz = -bx;
            rn = Math.sqrt(rx * rx + rz * rz);
        }
        rx /= rn;
        rz /= rn;
        back[0] = bx;
        back[1] = by;
        back[2] = bz;
        right[0] = rx;
        right[1] = 0;
        right[2] = rz;
        // up = back x right
        up[0] = by * rz - bz * 0;
        up[1] = bz * rx - bx * rz;
        up[2] = bx * 0 - by * rx;
    }

    // ------------------------------------------------------------------ the mouse

    /** Turn around the target: the pointer moved by (dx, dy) pixels. A full picture height is one full turn. */
    public void rotate(double dx, double dy) {
        double ox = position[0] - target[0];
        double oy = position[1] - target[1];
        double oz = position[2] - target[2];
        double radius = Math.sqrt(ox * ox + oy * oy + oz * oz);
        double theta = radius == 0 ? 0 : Math.atan2(ox, oz);
        double phi = radius == 0 ? 0 : Math.acos(Math.max(-1, Math.min(1, oy / radius)));
        theta -= 2 * Math.PI * dx / height;
        phi -= 2 * Math.PI * dy / height;
        phi = Math.max(EPS, Math.min(Math.PI - EPS, phi));
        radius = clampDistance(radius);
        orbit(theta, phi, radius);
    }

    private void orbit(double theta, double phi, double radius) {
        double s = Math.sin(phi) * radius;
        position[0] = target[0] + s * Math.sin(theta);
        position[1] = target[1] + Math.cos(phi) * radius;
        position[2] = target[2] + s * Math.cos(theta);
        axes();
    }

    /** Move sideways and up or down: the pointer moved by (dx, dy) pixels and the scene follows it. */
    public void pan(double dx, double dy) {
        double left;
        double upward;
        if (flat) {
            left = dx / zoom;
            upward = dy / zoom;
        } else {
            double reach = distance() * TAN;
            left = 2 * dx * reach / height;
            upward = 2 * dy * reach / height;
        }
        for (int i = 0; i < 3; i++) {
            double move = -left * right[i] + upward * up[i];
            target[i] += move;
            position[i] += move;
        }
        // the distance is held inside its limits after every movement of the mouse
        double radius = distance();
        double clamped = clampDistance(radius);
        if (clamped != radius && radius > 0) {
            for (int i = 0; i < 3; i++) {
                position[i] = target[i] + (position[i] - target[i]) * clamped / radius;
            }
        }
        axes();
    }

    /** Come closer ({@code steps} above 0) or go away (below 0); one step is one notch of the wheel. */
    public void dolly(int steps) {
        if (steps == 0) {
            return;
        }
        double scale = Math.pow(Math.pow(0.95, ZOOM_SPEED), steps);
        if (flat) {
            zoom = Math.max(0, zoom / scale);
            return;
        }
        double radius = distance();
        double next = clampDistance(radius * scale);
        if (radius > 0) {
            for (int i = 0; i < 3; i++) {
                position[i] = target[i] + (position[i] - target[i]) * next / radius;
            }
        }
        axes();
    }

    private static double clampDistance(double d) {
        return Math.max(MIN_DISTANCE, Math.min(MAX_DISTANCE, d));
    }

    // ------------------------------------------------------------------ projecting

    /** A point of the picture. {@code visible} is false when the point is behind the camera, too far, or well outside the picture. */
    public record Spot(double x, double y, boolean visible) {
    }

    /** Where a world point (metres) falls in the picture, in pixels from the top left. */
    public Spot project(double wx, double wy, double wz) {
        double px = wx - position[0];
        double py = wy - position[1];
        double pz = wz - position[2];
        double cx = px * right[0] + py * right[1] + pz * right[2];
        double cy = px * up[0] + py * up[1] + pz * up[2];
        double depth = -(px * back[0] + py * back[1] + pz * back[2]);
        double nx;
        double ny;
        boolean inDepth;
        if (flat) {
            nx = cx * zoom / (width / 2);
            ny = cy * zoom / (height / 2);
            inDepth = depth > FLAT_NEAR && depth < FLAT_FAR;
        } else {
            double aspect = width / height;
            nx = cx / (depth * TAN * aspect);
            ny = cy / (depth * TAN);
            inDepth = depth > NEAR && depth < FAR;
        }
        boolean visible = inDepth && Math.abs(nx) < 1.15 && Math.abs(ny) < 1.15;
        return new Spot((nx + 1) / 2 * width, (1 - ny) / 2 * height, visible);
    }

    /** Where a point of the trailer (engine centimetres) falls in the picture. */
    public Spot projectEngine(double x, double y, double z) {
        return project(x * Coords.CM, z * Coords.CM, -y * Coords.CM);
    }

    /** A line of sight in the trailer's own axes and centimetres. */
    public record Ray(double ox, double oy, double oz, double dx, double dy, double dz) {
    }

    /** The line of sight through a pixel of the picture, in engine centimetres. */
    public Ray rayThrough(double px, double py) {
        double nx = px / width * 2 - 1;
        double ny = 1 - py / height * 2;
        double[] o = new double[3];
        double[] d = new double[3];
        if (flat) {
            double sx = nx * (width / 2) / zoom;
            double sy = ny * (height / 2) / zoom;
            for (int i = 0; i < 3; i++) {
                d[i] = -back[i];
                o[i] = position[i] + sx * right[i] + sy * up[i] - d[i] * -FLAT_NEAR;
            }
        } else {
            double aspect = width / height;
            double sx = nx * TAN * aspect;
            double sy = ny * TAN;
            double n = Math.sqrt(sx * sx + sy * sy + 1);
            for (int i = 0; i < 3; i++) {
                d[i] = (sx * right[i] + sy * up[i] - back[i]) / n;
                o[i] = position[i];
            }
        }
        return new Ray(o[0] / Coords.CM, -o[2] / Coords.CM, o[1] / Coords.CM, d[0], -d[2], d[1]);
    }

    /** How many centimetres one pixel covers at the distance of the target. */
    public double cmPerPixel() {
        double metres = flat ? 1 / Math.max(zoom, 1e-9) : 2 * distance() * TAN / height;
        return metres / Coords.CM;
    }

    /** How many centimetres one pixel covers at a point of the trailer (engine centimetres). */
    public double cmPerPixelAt(double x, double y, double z) {
        if (flat) {
            return cmPerPixel();
        }
        return 2 * Math.max(NEAR, depthOf(x, y, z)) * TAN / height / Coords.CM;
    }

    /** How far a point of the trailer (engine centimetres) is in front of the camera, in metres. */
    public double depthOf(double x, double y, double z) {
        double px = x * Coords.CM - position[0];
        double py = z * Coords.CM - position[1];
        double pz = -y * Coords.CM - position[2];
        return -(px * back[0] + py * back[1] + pz * back[2]);
    }

    /**
     * The transform that takes the trailer's own centimetres to the space of a camera that sits
     * at the origin and looks along +z with y down (x right): twelve numbers, row by row
     * (xx xy xz tx, yx yy yz ty, zx zy zz tz). With perspective the unit is the metre; without,
     * x and y are pixels of the picture and z runs from -1 (nearest) to 1 (farthest seen).
     */
    public double[] engineToEye() {
        double c = Coords.CM;
        double tx = -(right[0] * position[0] + right[1] * position[1] + right[2] * position[2]);
        double ty = -(up[0] * position[0] + up[1] * position[1] + up[2] * position[2]);
        double tz = -(back[0] * position[0] + back[1] * position[1] + back[2] * position[2]);
        // world = (ex, ez, -ey) * c
        double[] m = {
            c * right[0], -c * right[2], c * right[1], tx,
            -c * up[0], c * up[2], -c * up[1], -ty,
            -c * back[0], c * back[2], -c * back[1], -tz,
        };
        if (flat) {
            double mid = (FLAT_NEAR + FLAT_FAR) / 2;
            double half = (FLAT_FAR - FLAT_NEAR) / 2;
            for (int i = 0; i < 4; i++) {
                m[i] *= zoom;
                m[4 + i] *= zoom;
                m[8 + i] /= half;
            }
            m[3] += width / 2;
            m[7] += height / 2;
            m[11] -= mid / half;
        }
        return m;
    }
}
