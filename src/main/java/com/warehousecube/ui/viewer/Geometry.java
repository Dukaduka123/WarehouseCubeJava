package com.warehousecube.ui.viewer;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import javafx.scene.shape.TriangleMesh;

/**
 * Builds the triangles of the 3D view: many boxes, lines or flat pieces gathered into one
 * mesh, so that a load of thousands of units is a handful of things to draw.
 *
 * <p>Everything is in the trailer's own centimetres. A box is drawn with a rim along the
 * edges of every side, which is its outline; a line is a thin bar; a line on the floor is a
 * flat strip. Colours come from a {@link Palette} (one cell per triangle) or from the
 * material the mesh is given.
 */
public final class Geometry {
    /** Corner numbers of the six sides (+x, -x, +y, -y, +z, -z), going around as seen from outside. A corner is dx + 2 dy + 4 dz. */
    static final int[][] SIDES = {{1, 3, 7, 5}, {0, 4, 6, 2}, {2, 6, 7, 3}, {0, 1, 5, 4}, {4, 5, 7, 6}, {0, 2, 3, 1}};
    /** The twelve edges of a box as pairs of corner numbers. */
    static final int[][] EDGE_PAIRS = {{0, 1}, {1, 3}, {3, 2}, {2, 0}, {4, 5}, {5, 7}, {7, 6}, {6, 4}, {0, 4}, {1, 5}, {2, 6}, {3, 7}};
    /** Triangles of a box with outlines, and of one without. */
    public static final int TRIANGLES_OUTLINED = 60;
    public static final int TRIANGLES_PLAIN = 12;
    public static final int TRIANGLES_RIMS = 48;

    private float[] points = new float[1024];
    private int np;
    private float[] tex = new float[64];
    private int nt;
    private int[] faces = new int[2048];
    private int nf;
    private final Map<Integer, Integer> cells = new HashMap<>();
    private Palette cellsOf;

    /** Number of triangles so far. */
    public int triangles() {
        return nf / 6;
    }

    /** Number of points so far. */
    public int pointCount() {
        return np / 3;
    }

    public boolean isEmpty() {
        return nf == 0;
    }

    private int point(double x, double y, double z) {
        if (np + 3 > points.length) {
            points = Arrays.copyOf(points, points.length * 2);
        }
        points[np] = (float) x;
        points[np + 1] = (float) y;
        points[np + 2] = (float) z;
        np += 3;
        return np / 3 - 1;
    }

    private int texture(float u, float v) {
        if (nt + 2 > tex.length) {
            tex = Arrays.copyOf(tex, tex.length * 2);
        }
        tex[nt] = u;
        tex[nt + 1] = v;
        nt += 2;
        return nt / 2 - 1;
    }

    private int cell(Palette palette, int row, int column) {
        if (cellsOf != palette) {
            cells.clear();
            cellsOf = palette;
        }
        return cells.computeIfAbsent(row * Palette.WIDTH + column, k -> texture(palette.u(column), palette.v(row)));
    }

    /** The one texture point of a mesh that takes its colour from its material. */
    private int flat() {
        if (nt == 0) {
            texture(0.5f, 0.5f);
        }
        return 0;
    }

    private void tri(int a, int b, int c, int t) {
        tri(a, t, b, t, c, t);
    }

    private void tri(int a, int ta, int b, int tb, int c, int tc) {
        if (nf + 6 > faces.length) {
            faces = Arrays.copyOf(faces, faces.length * 2);
        }
        faces[nf] = a;
        faces[nf + 1] = ta;
        faces[nf + 2] = b;
        faces[nf + 3] = tb;
        faces[nf + 4] = c;
        faces[nf + 5] = tc;
        nf += 6;
    }

    private void quad(int a, int b, int c, int d, int t) {
        tri(a, b, c, t);
        tri(a, c, d, t);
    }

    private int[] corners(double x, double y, double z, double l, double w, double h) {
        int[] c = new int[8];
        for (int i = 0; i < 8; i++) {
            c[i] = point(x + (i & 1) * l, y + ((i >> 1) & 1) * w, z + ((i >> 2) & 1) * h);
        }
        return c;
    }

    /** The four points of a side moved inward by the width of the rim. */
    private int[] inner(int[] c, int[] side, double rim) {
        float[] p = points;
        double[][] q = new double[4][3];
        for (int k = 0; k < 4; k++) {
            for (int a = 0; a < 3; a++) {
                q[k][a] = p[c[side[k]] * 3 + a];
            }
        }
        double la = dist(q[0], q[1]);
        double lb = dist(q[0], q[3]);
        double e = Math.min(rim, Math.min(la, lb) * 0.45);
        double fa = la > 0 ? e / la : 0;
        double fb = lb > 0 ? e / lb : 0;
        int[] in = new int[4];
        // each corner moves along both sides that meet in it
        int[][] along = {{1, 3}, {0, 2}, {3, 1}, {2, 0}};
        for (int k = 0; k < 4; k++) {
            double[] to = q[along[k][0]];
            double[] up = q[along[k][1]];
            in[k] = point(q[k][0] + fa * (to[0] - q[k][0]) + fb * (up[0] - q[k][0]),
                    q[k][1] + fa * (to[1] - q[k][1]) + fb * (up[1] - q[k][1]),
                    q[k][2] + fa * (to[2] - q[k][2]) + fb * (up[2] - q[k][2]));
        }
        return in;
    }

    private static double dist(double[] a, double[] b) {
        return Math.sqrt((a[0] - b[0]) * (a[0] - b[0]) + (a[1] - b[1]) * (a[1] - b[1]) + (a[2] - b[2]) * (a[2] - b[2]));
    }

    /**
     * A box in the colours of a palette row.
     *
     * @param faceColumn first of the six columns for the sides ({@link Palette#FACE} or {@link Palette#GLASS})
     * @param edgeColumn first of the six columns for the outline
     * @param rim        width of the outline in centimetres; 0 or less draws no outline
     */
    public void box(double x, double y, double z, double l, double w, double h, Palette palette, int row, int faceColumn, int edgeColumn, double rim) {
        int[] c = corners(x, y, z, l, w, h);
        for (int s = 0; s < 6; s++) {
            int[] side = SIDES[s];
            int face = cell(palette, row, faceColumn + s);
            if (rim <= 0) {
                quad(c[side[0]], c[side[1]], c[side[2]], c[side[3]], face);
                continue;
            }
            int edge = cell(palette, row, edgeColumn + s);
            int[] in = inner(c, side, rim);
            for (int k = 0; k < 4; k++) {
                int n = (k + 1) % 4;
                quad(c[side[k]], c[side[n]], in[n], in[k], edge);
            }
            quad(in[0], in[1], in[2], in[3], face);
        }
    }

    /** The outline of a box alone: a rim along the edges of every side, nothing in between. */
    public void boxRims(double x, double y, double z, double l, double w, double h, double rim) {
        int t = flat();
        int[] c = corners(x, y, z, l, w, h);
        for (int[] side : SIDES) {
            int[] in = inner(c, side, rim);
            for (int k = 0; k < 4; k++) {
                int n = (k + 1) % 4;
                quad(c[side[k]], c[side[n]], in[n], in[k], t);
            }
        }
    }

    /** A box in the colour of its material. */
    public void solid(double x, double y, double z, double l, double w, double h) {
        int t = flat();
        int[] c = corners(x, y, z, l, w, h);
        for (int[] side : SIDES) {
            quad(c[side[0]], c[side[1]], c[side[2]], c[side[3]], t);
        }
    }

    /** One side of a box in the colour of its material: 0..5 for +x, -x, +y, -y, +z, -z. */
    public void side(double x, double y, double z, double l, double w, double h, int which) {
        int t = flat();
        int[] c = corners(x, y, z, l, w, h);
        int[] side = SIDES[which];
        quad(c[side[0]], c[side[1]], c[side[2]], c[side[3]], t);
    }

    /** A flat piece with four corners, seen from the side on which they go around counter-clockwise. */
    public void sheet(double[] a, double[] b, double[] c, double[] d) {
        int t = flat();
        quad(point(a[0], a[1], a[2]), point(b[0], b[1], b[2]), point(c[0], c[1], c[2]), point(d[0], d[1], d[2]), t);
    }

    /** A straight line from a to b as a bar of the given thickness. */
    public void line(double ax, double ay, double az, double bx, double by, double bz, double thickness) {
        double dx = bx - ax;
        double dy = by - ay;
        double dz = bz - az;
        double n = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (n == 0) {
            return;
        }
        dx /= n;
        dy /= n;
        dz /= n;
        // two directions across the line
        double ux;
        double uy;
        double uz;
        if (Math.abs(dz) < 0.9) {
            ux = dy;
            uy = -dx;
            uz = 0;
        } else {
            ux = 0;
            uy = dz;
            uz = -dy;
        }
        double un = Math.sqrt(ux * ux + uy * uy + uz * uz);
        ux /= un;
        uy /= un;
        uz /= un;
        double vx = dy * uz - dz * uy;
        double vy = dz * ux - dx * uz;
        double vz = dx * uy - dy * ux;
        double r = thickness / 2;
        int t = flat();
        int[] start = new int[4];
        int[] end = new int[4];
        double[][] ring = {{1, 1}, {-1, 1}, {-1, -1}, {1, -1}};
        for (int k = 0; k < 4; k++) {
            double ox = (ring[k][0] * ux + ring[k][1] * vx) * r;
            double oy = (ring[k][0] * uy + ring[k][1] * vy) * r;
            double oz = (ring[k][0] * uz + ring[k][1] * vz) * r;
            start[k] = point(ax + ox, ay + oy, az + oz);
            end[k] = point(bx + ox, by + oy, bz + oz);
        }
        for (int k = 0; k < 4; k++) {
            int m = (k + 1) % 4;
            quad(start[k], start[m], end[m], end[k], t);
        }
    }

    /** A line of dashes from a to b: {@code dash} long with {@code gap} between them. */
    public void dashed(double ax, double ay, double az, double bx, double by, double bz, double thickness, double dash, double gap) {
        double dx = bx - ax;
        double dy = by - ay;
        double dz = bz - az;
        double n = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (n == 0) {
            return;
        }
        for (double at = 0; at < n; at += dash + gap) {
            double to = Math.min(n, at + dash);
            line(ax + dx * at / n, ay + dy * at / n, az + dz * at / n, ax + dx * to / n, ay + dy * to / n, az + dz * to / n, thickness);
        }
    }

    /** A line lying flat at one height, as a strip of the given width. */
    public void strip(double ax, double ay, double bx, double by, double z, double width) {
        double dx = bx - ax;
        double dy = by - ay;
        double n = Math.sqrt(dx * dx + dy * dy);
        if (n == 0) {
            return;
        }
        double ox = -dy / n * width / 2;
        double oy = dx / n * width / 2;
        int t = flat();
        quad(point(ax - ox, ay - oy, z), point(bx - ox, by - oy, z), point(bx + ox, by + oy, z), point(ax + ox, ay + oy, z), t);
    }

    /** The twelve edges of a box as bars. */
    public void boxEdges(double x, double y, double z, double l, double w, double h, double thickness) {
        double[][] c = new double[8][];
        for (int i = 0; i < 8; i++) {
            c[i] = new double[] {x + (i & 1) * l, y + ((i >> 1) & 1) * w, z + ((i >> 2) & 1) * h};
        }
        for (int[] e : EDGE_PAIRS) {
            line(c[e[0]][0], c[e[0]][1], c[e[0]][2], c[e[1]][0], c[e[1]][1], c[e[1]][2], thickness);
        }
    }

    /**
     * A flat piece that shows a part of a picture: the corners go around counter-clockwise
     * starting at the lower left of the picture part, which runs from (u0, v0) at its top left
     * to (u1, v1) at its bottom right.
     */
    public void picture(double[] a, double[] b, double[] c, double[] d, float u0, float v0, float u1, float v1) {
        int pa = point(a[0], a[1], a[2]);
        int pb = point(b[0], b[1], b[2]);
        int pc = point(c[0], c[1], c[2]);
        int pd = point(d[0], d[1], d[2]);
        int ta = texture(u0, v1);
        int tb = texture(u1, v1);
        int tc = texture(u1, v0);
        int td = texture(u0, v0);
        tri(pa, ta, pb, tb, pc, tc);
        tri(pa, ta, pc, tc, pd, td);
    }

    /** The points gathered so far: x, y, z of each. */
    public float[] points() {
        return Arrays.copyOf(points, np);
    }

    /** The triangles gathered so far: point and texture number of each of the three corners. */
    public int[] faces() {
        return Arrays.copyOf(faces, nf);
    }

    /** The mesh of everything gathered so far. */
    public TriangleMesh mesh() {
        TriangleMesh mesh = new TriangleMesh();
        fill(mesh);
        return mesh;
    }

    /** Put everything gathered so far into an existing mesh, replacing what it held. */
    public void fill(TriangleMesh mesh) {
        if (nt == 0) {
            texture(0.5f, 0.5f);
        }
        mesh.getFaces().clear();
        mesh.getPoints().setAll(points, 0, np);
        mesh.getTexCoords().setAll(tex, 0, nt);
        mesh.getFaces().setAll(faces, 0, nf);
    }
}
