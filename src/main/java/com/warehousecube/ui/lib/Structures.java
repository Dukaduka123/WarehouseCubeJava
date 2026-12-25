package com.warehousecube.ui.lib;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Structures built into a trailer (wheel wells, a refrigeration unit, raised floors, areas
 * to keep clear): what each kind is, and the checks the form makes before the backend does.
 *
 * <p>A structure while it is being entered is the same document with its size
 * ({@code length_cm, width_cm, height_cm}) empty (null) until somebody types it.
 */
public final class Structures {
    private Structures() {
    }

    /** A kind of structure: whether it usually carries freight and whether it is a floor. */
    public record Kind(String key, String label, boolean bears, boolean floor, String note) {
    }

    public static final List<Kind> STRUCTURE_KINDS = List.of(
            new Kind("wheel_well", "Wheel well", true, false, "A box over a wheel, at the floor along a side wall."),
            new Kind("refrigeration_unit", "Refrigeration unit", false, false, "What reaches into the body from the front wall."),
            new Kind("beam", "Support beam", false, false, "A beam or post inside the body."),
            new Kind("shelf", "Shelf", true, false, "Freight goes on it and under it. Enter what it carries."),
            new Kind("raised_floor", "Raised floor", true, true, "A step in the floor: the upper deck of a step deck, a platform."),
            new Kind("obstruction", "Other obstruction", false, false, "Anything else that is fixed in the body."),
            new Kind("keep_clear", "Area to keep clear", false, false, "No freight is placed here. It can be carried through."));

    public static final Map<String, String> STRUCTURE_LABELS;

    static {
        Map<String, String> m = new LinkedHashMap<>();
        for (Kind k : STRUCTURE_KINDS) {
            m.put(k.key(), k.label());
        }
        STRUCTURE_LABELS = Collections.unmodifiableMap(m);
    }

    private static Kind kind(String key) {
        for (Kind k : STRUCTURE_KINDS) {
            if (k.key().equals(key)) {
                return k;
            }
        }
        throw new IllegalArgumentException("Unknown kind of structure: " + key);
    }

    public static String structureName(Map<String, Object> s) {
        String name = Js.trim(Docs.str(s, "name"));
        return name.isEmpty() ? STRUCTURE_LABELS.get(Docs.str(s, "kind")) : name;
    }

    /** A new structure of a kind: no size yet, standing in the front left corner on the floor. */
    public static Map<String, Object> newStructure(String kind) {
        Kind k = kind(kind);
        return Docs.of(
                "name", "", "kind", kind, "x_cm", 0L, "y_cm", 0L, "z_cm", 0L, "length_cm", null, "width_cm", null, "height_cm", null,
                "bears_load", k.bears(), "max_load_kg", null, "is_floor", k.floor());
    }

    /** Changing the kind sets what that kind usually is; position, size and name stay. */
    public static Map<String, Object> withKind(Map<String, Object> s, String kind) {
        Kind k = kind(kind);
        return Docs.with(s, "kind", kind, "bears_load", k.bears(), "is_floor", k.floor(), "max_load_kg", k.bears() ? s.get("max_load_kg") : null);
    }

    private static final double TOL = 1e-6;

    private static boolean positive(Double v) {
        return v != null && v > 0;
    }

    private static boolean given(Double v) {
        return v != null && v != 0 && !v.isNaN();
    }

    /** The first thing wrong with the structures of a trailer, in words, or null. The same rules as the backend. */
    public static String structureProblems(List<Map<String, Object>> list, Double L, Double W, Double H) {
        List<Map<String, Object>> all = list == null ? List.of() : list;
        for (Map<String, Object> s : all) {
            String name = structureName(s);
            Double l = Docs.num(s, "length_cm");
            Double w = Docs.num(s, "width_cm");
            Double h = Docs.num(s, "height_cm");
            if (!positive(l) || !positive(w) || !positive(h)) {
                return name + ": enter its length, width and height.";
            }
            double x = Docs.num(s, "x_cm", 0);
            double y = Docs.num(s, "y_cm", 0);
            double z = Docs.num(s, "z_cm", 0);
            if (x < 0 || y < 0 || z < 0) {
                return name + ": its position cannot be negative.";
            }
            if (given(L) && given(W) && given(H) && (x + l > L + TOL || y + w > W + TOL || z + h > H + TOL)) {
                return name + " reaches outside the trailer.";
            }
        }
        for (int i = 0; i < all.size(); i++) {
            for (int j = i + 1; j < all.size(); j++) {
                Map<String, Object> a = all.get(i);
                Map<String, Object> b = all.get(j);
                double ax = Docs.num(a, "x_cm", 0);
                double ay = Docs.num(a, "y_cm", 0);
                double az = Docs.num(a, "z_cm", 0);
                double bx = Docs.num(b, "x_cm", 0);
                double by = Docs.num(b, "y_cm", 0);
                double bz = Docs.num(b, "z_cm", 0);
                if (ax < bx + Docs.num(b, "length_cm", 0) - TOL && bx < ax + Docs.num(a, "length_cm", 0) - TOL
                        && ay < by + Docs.num(b, "width_cm", 0) - TOL && by < ay + Docs.num(a, "width_cm", 0) - TOL
                        && az < bz + Docs.num(b, "height_cm", 0) - TOL && bz < az + Docs.num(a, "height_cm", 0) - TOL) {
                    return structureName(a) + " and " + structureName(b) + " reach into each other.";
                }
            }
        }
        return null;
    }

    /** Volume the structures take, in cubic metres (they never overlap, so it is a plain sum). */
    public static double structureVolumeM3(List<Map<String, Object>> list) {
        double sum = 0;
        if (list != null) {
            for (Map<String, Object> s : list) {
                sum = sum + (Docs.num(s, "length_cm", Double.NaN) * Docs.num(s, "width_cm", Double.NaN) * Docs.num(s, "height_cm", Double.NaN)) / 1e6;
            }
        }
        return sum;
    }
}
