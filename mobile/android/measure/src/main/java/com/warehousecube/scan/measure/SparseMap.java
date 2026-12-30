package com.warehousecube.scan.measure;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The feature points of an AR session gathered over many frames: for a phone that gives no
 * depth image. The session numbers its points, and a point seen again replaces what was known of
 * it, so the map holds each point once, at its latest and best position.
 */
public final class SparseMap {
    private final int capacity;
    private final LinkedHashMap<Integer, float[]> points = new LinkedHashMap<>(1024, 0.75f, true);

    public SparseMap(int capacity) {
        this.capacity = capacity;
    }

    public void clear() {
        points.clear();
    }

    public int size() {
        return points.size();
    }

    /** {@code xyzc}: x, y, z and confidence (0..1) of {@code count} points, four numbers each; {@code ids}: their numbers. */
    public void update(int[] ids, float[] xyzc, int count) {
        for (int i = 0; i < count; i++) {
            float[] p = points.get(ids[i]);
            if (p == null) {
                p = new float[4];
                points.put(ids[i], p);
            }
            System.arraycopy(xyzc, 4 * i, p, 0, 4);
        }
        Iterator<Map.Entry<Integer, float[]>> eldest = points.entrySet().iterator();
        while (points.size() > capacity && eldest.hasNext()) {
            eldest.next();
            eldest.remove();
        }
    }

    /** The points with at least {@code minConfidence} as a cloud seen from {@code camera}. */
    public void fill(PointCloud out, double[] camera, double minConfidence) {
        out.clear();
        out.angularSpacing = 0;
        out.camera[0] = camera[0];
        out.camera[1] = camera[1];
        out.camera[2] = camera[2];
        for (float[] p : points.values()) {
            if (p[3] >= minConfidence) {
                out.add(p[0], p[1], p[2], p[3], false);
            }
        }
    }
}
