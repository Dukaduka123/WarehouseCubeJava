package com.warehousecube.core;

import com.warehousecube.engine.Truck;
import com.warehousecube.util.Py;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A second, separate check of a plan's coordinates.
 *
 * <p>The engine has its own independent checker ({@code Verify.evaluate}), which every plan
 * goes through. This class checks the plainest facts again with code that shares nothing with
 * the engine, so that a fault in the engine's geometry cannot pass unnoticed:
 *
 * <ul>
 * <li>every unit is inside the loadable space,</li>
 * <li>no two units occupy the same space,</li>
 * <li>no unit reaches into a built-in structure,</li>
 * <li>every unit has the size of its freight line in an orientation the line allows,</li>
 * <li>floor-only freight stands on the floor,</li>
 * <li>no unit is assigned twice, and loaded + not loaded equals what was offered,</li>
 * <li>the known weights do not pass the payload limit.</li>
 * </ul>
 *
 * <p>Tolerance: 0.001 cm. Findings use codes that start with {@code app_}.
 */
public final class Checks {
    private Checks() {
    }

    public static final double TOL = 1e-3;

    /** A size (length, width, height) a unit may have. Sizes that are equal as numbers are the same size. */
    public record Size(double l, double w, double h) {
        public Size {
            l += 0.0;       // one zero, whatever its sign
            w += 0.0;
            h += 0.0;
        }
    }

    /** Two boxes that share volume, by their positions in the list; {@code first} is the smaller. */
    public record Pair(int first, int second) {
    }

    private static Object or(Object a, Object b) {
        return Py.truthy(a) ? a : b;
    }

    static String name(Map<String, Object> line, Map<String, Object> row) {
        return Values.str(or(or(line.get("name"), line.get("sku")), line.get("id"))) + " ("
                + Values.str(or(line.get("sku"), line.get("id"))) + " #" + Values.str(row.get("unit")) + ")";
    }

    /** The sizes a unit of this freight line may have on the truck, by its rotation rule. */
    public static Set<Size> allowedSizes(Map<String, Object> line) {
        double l = Values.dbl(line.get("length_cm"));
        double w = Values.dbl(line.get("width_cm"));
        double h = Values.dbl(line.get("height_cm"));
        Set<Size> sizes = new LinkedHashSet<>();
        if ("fixed".equals(line.get("rotation"))) {
            sizes.add(new Size(l, w, h));
            return sizes;
        }
        if ("upright".equals(line.get("rotation"))) {
            sizes.add(new Size(l, w, h));
            sizes.add(new Size(w, l, h));
            return sizes;
        }
        sizes.add(new Size(l, w, h));
        sizes.add(new Size(l, h, w));
        sizes.add(new Size(w, l, h));
        sizes.add(new Size(w, h, l));
        sizes.add(new Size(h, l, w));
        sizes.add(new Size(h, w, l));
        if (Py.truthy(line.get("allowed_up"))) {
            List<Double> up = new ArrayList<>();
            for (Object a : axes(line.get("allowed_up"))) {
                if ("length".equals(a)) {
                    up.add(l);
                } else if ("width".equals(a)) {
                    up.add(w);
                } else if ("height".equals(a)) {
                    up.add(h);
                } else {
                    throw new java.util.NoSuchElementException(Values.repr(a));
                }
            }
            Set<Size> kept = new LinkedHashSet<>();
            for (Size s : sizes) {
                for (double u : up) {
                    if (Math.abs(s.h() - u) <= TOL) {
                        kept.add(s);
                        break;
                    }
                }
            }
            sizes = kept;
        }
        return sizes;
    }

    private static List<Object> axes(Object allowedUp) {
        if (allowedUp instanceof List<?> l) {
            return new ArrayList<>(l);
        }
        if (allowedUp instanceof Map<?, ?> m) {
            return new ArrayList<>(m.keySet());
        }
        if (allowedUp instanceof CharSequence s) {
            List<Object> out = new ArrayList<>();
            s.toString().codePoints().forEach(c -> out.add(new String(Character.toChars(c))));
            return out;
        }
        throw new Values.Refused("the allowed sides are not a list: " + Values.repr(allowedUp));
    }

    /**
     * Pairs of boxes (x1, y1, z1, x2, y2, z2) that share volume. A sweep along x, so that
     * ten thousand boxes do not need fifty million comparisons.
     */
    public static List<Pair> overlaps(List<double[]> boxes) {
        List<Integer> order = new ArrayList<>(boxes.size());
        for (int i = 0; i < boxes.size(); i++) {
            order.add(i);
        }
        order.sort((p, q) -> {
            double a = boxes.get(p)[0];
            double b = boxes.get(q)[0];
            return a < b ? -1 : a > b ? 1 : 0;
        });
        List<Integer> active = new ArrayList<>();
        List<Pair> found = new ArrayList<>();
        for (int i : order) {
            double[] a = boxes.get(i);
            List<Integer> still = new ArrayList<>(active.size() + 1);
            for (int j : active) {
                if (boxes.get(j)[3] > a[0] + TOL) {
                    still.add(j);
                }
            }
            active = still;
            for (int j : active) {
                double[] b = boxes.get(j);
                if (a[1] < b[4] - TOL && a[4] > b[1] + TOL && a[2] < b[5] - TOL && a[5] > b[2] + TOL
                        && a[0] < b[3] - TOL && a[3] > b[0] + TOL) {
                    found.add(new Pair(Math.min(i, j), Math.max(i, j)));
                    if (found.size() >= 1000) {
                        return found;
                    }
                }
            }
            active.add(i);
        }
        return found;
    }

    private static Map<String, Object> finding(Object step, String code, String message) {
        return Py.dict("step", step, "code", code, "message", message);
    }

    private static int lineOf(Map<String, Object> row) {
        return Values.clampInt(Values.toInt(row.get("line")));
    }

    private static String structureLabel(Map<String, Object> s) {
        return Py.truthy(s.get("name")) ? Values.str(s.get("name")) : ((String) s.get("kind")).replace("_", " ");
    }

    /**
     * Violations found in {@code rows} (placements in loading order). {@code truck} is the loadable
     * space (after clearances); {@code truckDict} is the truck as the user entered it.
     */
    public static List<Map<String, Object>> inspect(Map<String, Object> truckDict, Truck truck,
                                                    List<Map<String, Object>> lines, List<Map<String, Object>> rows,
                                                    List<Map<String, Object>> unplaced) {
        List<Map<String, Object>> out = new ArrayList<>();
        final double L = truck.length;
        final double W = truck.width;
        final double H = truck.height;
        List<Map<String, Object>> structures = Py.maps(truckDict.get("structures"));
        List<double[]> boxes = new ArrayList<>();
        Set<List<Object>> seen = new java.util.HashSet<>();
        Map<Integer, Long> count = new LinkedHashMap<>();
        double weight = 0.0;
        long step = 0;
        for (Map<String, Object> r : rows) {
            step++;
            int li = lineOf(r);
            Map<String, Object> line = lines.get(li);
            String name = name(line, r);
            double x = Values.dbl(r.get("x"));
            double y = Values.dbl(r.get("y"));
            double z = Values.dbl(r.get("z"));
            double l = Values.dbl(r.get("l"));
            double w = Values.dbl(r.get("w"));
            double h = Values.dbl(r.get("h"));
            boxes.add(new double[] {x, y, z, x + l, y + w, z + h});
            if (x < -TOL || y < -TOL || z < -TOL || x + l > L + TOL || y + w > W + TOL || z + h > H + TOL) {
                List<String> where = new ArrayList<>();
                if (x + l > L + TOL && x + l <= Values.dbl(truckDict.get("length_cm")) + TOL) {
                    where.add("into the rear clearance");
                }
                if (z + h > H + TOL && z + h <= Values.dbl(truckDict.get("height_cm")) + TOL) {
                    where.add("into the top clearance");
                }
                out.add(finding(step, "app_bounds", name + " reaches "
                        + (!where.isEmpty() ? String.join(" and ", where) : "outside the trailer") + "."));
            }
            boolean sized = false;
            for (Size s : allowedSizes(line)) {
                if (Math.abs(l - s.l()) <= TOL && Math.abs(w - s.w()) <= TOL && Math.abs(h - s.h()) <= TOL) {
                    sized = true;
                    break;
                }
            }
            if (!sized) {
                out.add(finding(step, "app_orientation",
                        name + " does not have the size of its freight line in an allowed orientation."));
            }
            if (Py.truthy(line.get("floor_only")) && z > TOL) {
                boolean onDeck = false;
                for (Map<String, Object> s : structures) {
                    if (Py.truthy(s.get("is_floor"))
                            && Math.abs(Values.dbl(s.get("z_cm")) + Values.dbl(s.get("height_cm")) - z) <= TOL) {
                        onDeck = true;
                        break;
                    }
                }
                if (!onDeck) {
                    out.add(finding(step, "app_floor_only", name + " must stand on the trailer floor."));
                }
            }
            Object unit = r.get("unit");
            List<Object> key = new ArrayList<>(2);
            key.add(li);
            key.add(Values.isNumeric(unit) ? (Object) (Values.dbl(unit) + 0.0) : unit);
            if (seen.contains(key)) {
                out.add(finding(step, "app_duplicate", name + " is assigned more than once."));
            }
            seen.add(key);
            count.merge(li, 1L, Long::sum);
            if (line.get("weight_kg") != null) {
                weight += Values.dbl(line.get("weight_kg"));
            }
            for (Map<String, Object> s : structures) {
                double sx = Values.dbl(s.get("x_cm"));
                double sy = Values.dbl(s.get("y_cm"));
                double sz = Values.dbl(s.get("z_cm"));
                if (x < sx + Values.dbl(s.get("length_cm")) - TOL && x + l > sx + TOL
                        && y < sy + Values.dbl(s.get("width_cm")) - TOL && y + w > sy + TOL
                        && z < sz + Values.dbl(s.get("height_cm")) - TOL && z + h > sz + TOL) {
                    out.add(finding(step, "app_obstacle", name + " reaches into " + structureLabel(s) + "."));
                }
            }
        }
        for (Pair p : overlaps(boxes)) {
            Map<String, Object> rj = rows.get(p.second());
            Map<String, Object> ri = rows.get(p.first());
            out.add(finding((long) (p.second() + 1), "app_overlap",
                    name(lines.get(lineOf(rj)), rj) + " overlaps " + name(lines.get(lineOf(ri)), ri) + "."));
        }
        Map<Integer, Number> left = new LinkedHashMap<>();
        for (Map<String, Object> u : unplaced) {
            int li = lineOf(u);
            left.put(li, Values.add(left.getOrDefault(li, 0L), Values.toInt(u.get("count"))));
        }
        for (int i = 0; i < lines.size(); i++) {
            Map<String, Object> line = lines.get(i);
            Object q = line.get("quantity");
            Number offered = Values.isNumeric(q) ? Values.toInt(Py.truthy(q) ? q : (Object) 0L) : (Number) 0L;
            long loaded = count.getOrDefault(i, 0L);
            Number notLoaded = left.getOrDefault(i, 0L);
            Number have = Values.add(loaded, notLoaded);
            String label = Values.str(or(line.get("sku"), line.get("id")));
            if (Values.gt(loaded, offered)) {
                out.add(finding(null, "app_count", label + ": " + loaded + " units are on the plan, but only "
                        + offered + " were offered."));
            } else if (!Values.eq(have, offered) && (loaded != 0 || Py.truthy(notLoaded) || Py.truthy(offered))) {
                boolean measured = true;
                for (String k : new String[] {"length_cm", "width_cm", "height_cm"}) {
                    Object v = line.get(k);
                    if (!Py.truthy(v)) {
                        measured = false;
                        break;
                    }
                    if (!Values.gt(v, 0L)) {
                        measured = false;
                        break;
                    }
                }
                if (measured) {
                    out.add(finding(null, "app_count", label + ": " + offered + " units were offered, but "
                            + loaded + " loaded + " + notLoaded + " not loaded = " + have + "."));
                }
            }
        }
        Object limit = truckDict.get("max_payload_kg");
        if (Py.truthy(limit) && weight > Values.dbl(limit) + 1e-6) {
            out.add(finding(null, "app_payload", "The known weight on the plan (" + Py.grouped(weight, 1)
                    + " kg) passes the payload limit (" + limit(limit) + " kg)."));
        }
        return out;
    }

    private static String limit(Object limit) {
        return Py.grouped(Values.dbl(limit), 1);
    }
}
