package com.warehousecube.ui.viewer;

import com.warehousecube.ui.lib.Colors;
import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.lib.Js;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What the 3D view draws of a plan at one moment: which units stand in the trailer, which are
 * only outlined, and the colour of each. Nothing here touches the screen.
 */
public final class Drawing {
    private Drawing() {
    }

    /** The placed units of a plan as plain numbers, in the order of the plan's list. */
    public static final class Boxes {
        public final int count;
        public final double[] x;
        public final double[] y;
        public final double[] z;
        public final double[] l;
        public final double[] w;
        public final double[] h;
        /** The loading step of each unit. */
        public final double[] step;
        /** The index of each unit's freight line, or -1. */
        public final int[] line;

        private Boxes(int n) {
            count = n;
            x = new double[n];
            y = new double[n];
            z = new double[n];
            l = new double[n];
            w = new double[n];
            h = new double[n];
            step = new double[n];
            line = new int[n];
        }

        public static Boxes of(List<Map<String, Object>> placements) {
            Boxes b = new Boxes(placements.size());
            for (int i = 0; i < b.count; i++) {
                Map<String, Object> p = placements.get(i);
                b.x[i] = Docs.num(p, "x", 0);
                b.y[i] = Docs.num(p, "y", 0);
                b.z[i] = Docs.num(p, "z", 0);
                b.l[i] = Docs.num(p, "l", 0);
                b.w[i] = Docs.num(p, "w", 0);
                b.h[i] = Docs.num(p, "h", 0);
                b.step[i] = Docs.num(p, "step", Double.NaN);
                Double line = Docs.num(p, "line");
                b.line[i] = line == null || line < 0 || !Js.isInteger(line) ? -1 : (int) line.doubleValue();
            }
            return b;
        }

        /**
         * The unit a line of sight meets first, among those marked in {@code shown}; -1 when it
         * meets none.
         */
        public int pick(OrbitCamera.Ray ray, boolean[] shown) {
            int best = -1;
            double bestT = Double.POSITIVE_INFINITY;
            for (int i = 0; i < count; i++) {
                if (!shown[i]) {
                    continue;
                }
                double t0 = 0;
                double t1 = bestT;
                double lo = x[i];
                double hi = lo + l[i];
                double o = ray.ox();
                double d = ray.dx();
                boolean miss = false;
                for (int axis = 0; axis < 3 && !miss; axis++) {
                    if (axis == 1) {
                        lo = y[i];
                        hi = lo + w[i];
                        o = ray.oy();
                        d = ray.dy();
                    } else if (axis == 2) {
                        lo = z[i];
                        hi = lo + h[i];
                        o = ray.oz();
                        d = ray.dz();
                    }
                    if (Math.abs(d) < 1e-12) {
                        miss = o < lo || o > hi;
                    } else {
                        double a = (lo - o) / d;
                        double b = (hi - o) / d;
                        if (a > b) {
                            double s = a;
                            a = b;
                            b = s;
                        }
                        t0 = Math.max(t0, a);
                        t1 = Math.min(t1, b);
                        miss = t0 > t1;
                    }
                }
                if (!miss && t0 < bestT) {
                    bestT = t0;
                    best = i;
                }
            }
            return best;
        }
    }

    /**
     * The view of a plan at one moment.
     *
     * @param shown      drawn as a box
     * @param ghost      drawn as an outline only: still to load
     * @param colors     the colour of every unit
     * @param glass      drawn see-through
     * @param shownCount how many are drawn as a box
     */
    public record State(boolean[] shown, boolean[] ghost, String[] colors, boolean[] glass, int shownCount) {
    }

    /**
     * Decide what is drawn.
     *
     * @param upTo           steps 1..upTo are in the trailer
     * @param current        the step being loaded now (yellow), or null
     * @param hidden         legend keys the user switched off
     * @param scheme         the colours the user picked
     * @param ghostRemaining outline the units of later steps
     * @param cutZ           units standing higher than this are left out (layer by layer)
     * @param paint          colours given by the caller instead of the scheme, or null
     */
    public static State compute(List<Map<String, Object>> placements, List<Map<String, Object>> lines, double upTo, Number current,
            Set<String> hidden, Colors.ColorScheme scheme, boolean ghostRemaining, double cutZ, ViewerPaint paint) {
        int n = placements.size();
        boolean[] shown = new boolean[n];
        boolean[] ghost = new boolean[n];
        String[] colors = new String[n];
        boolean[] glass = new boolean[n];
        int count = 0;
        for (int i = 0; i < n; i++) {
            Map<String, Object> p = placements.get(i);
            double step = Docs.num(p, "step", Double.NaN);
            boolean loaded = step <= upTo;
            boolean visible = !hidden.contains(scheme.keyOf(p)) && Docs.num(p, "z", Double.NaN) <= cutZ;
            if (visible && loaded) {
                shown[i] = true;
                count++;
            } else if (visible && ghostRemaining && !loaded) {
                ghost[i] = true;
            }
            boolean now = current != null && step == current.doubleValue();
            colors[i] = now ? Colors.HIGHLIGHT : paint != null ? paint.colorOf().apply(p) : scheme.colorOf(p);
            if (paint != null) {
                glass[i] = paint.glass() != null && paint.glass().test(p) && !now;
            } else {
                glass[i] = "irregular".equals(Docs.str(lineOf(lines, p), "freight_type"));
            }
        }
        return new State(shown, ghost, colors, glass, count);
    }

    /** The freight line of a placement, or null. */
    public static Map<String, Object> lineOf(List<Map<String, Object>> lines, Map<String, Object> placement) {
        Double i = placement == null ? null : Docs.num(placement, "line");
        if (i == null || i < 0 || i >= lines.size() || !Js.isInteger(i)) {
            return null;
        }
        return lines.get((int) i.doubleValue());
    }

    /** The placements by their step. Of two with the same step the later one counts. */
    public static Map<Long, Map<String, Object>> byStep(List<Map<String, Object>> placements) {
        Map<Long, Map<String, Object>> m = new LinkedHashMap<>();
        for (Map<String, Object> p : placements) {
            Double step = Docs.num(p, "step");
            if (step != null) {
                m.put((long) step.doubleValue(), p);
            }
        }
        return m;
    }

    /**
     * Layer by layer: the level the view shows, given what the user picked. A pick made for
     * another load does not count: everything is shown.
     */
    public static int tier(List<Double> levels, List<Double> pickedFor, int picked) {
        return pickedFor != null && pickedFor == levels ? Math.min(picked, levels.size()) : levels.size();
    }

    /** The height above which units are left out when the load is shown up to a level. */
    public static double cutZ(List<Double> levels, int tier) {
        return tier >= levels.size() ? Double.POSITIVE_INFINITY : levels.get(tier - 1) + 0.05;
    }
}
