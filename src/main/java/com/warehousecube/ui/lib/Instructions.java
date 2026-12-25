package com.warehousecube.ui.lib;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.LongFunction;

/**
 * The text of one loading step in the units the user reads.
 *
 * <p>The backend writes each step in centimetres ({@code instruction}) and in inches
 * ({@code instruction_in}). Those are shown as they are. For feet, metres and millimetres the
 * same sentences are built here from the plan's own coordinates.
 */
public final class Instructions {
    private Instructions() {
    }

    private static final double EPS = 1e-4;

    private static String text(Map<String, Object> doc, String key) {
        String s = Docs.str(doc, key);
        return s == null ? "" : s;
    }

    private static String number(Object v) {
        return v instanceof Number n ? Js.str(n.doubleValue()) : String.valueOf(v);
    }

    private static Map<String, Object> lineAt(List<Map<String, Object>> lines, Map<String, Object> placement) {
        Double i = Docs.num(placement, "line");
        if (i == null || i < 0 || i >= lines.size() || !Js.isInteger(i)) {
            return null;
        }
        return lines.get((int) i.doubleValue());
    }

    /** "on the floor, against the front wall, 12 in from the left wall" from the placement's coordinates. */
    public static String positionText(Map<String, Object> p, List<Map<String, Object>> lines, Map<String, Object> truck,
            LongFunction<Map<String, Object>> byStep, String unit) {
        double x = Docs.num(p, "x", 0);
        double y = Docs.num(p, "y", 0);
        double z = Docs.num(p, "z", 0);
        List<Object> on = Docs.list(p, "on");
        String height;
        if (z < EPS) {
            height = "on the floor";
        } else if (!on.isEmpty()) {
            List<String> below = new ArrayList<>();
            for (Object step : on.subList(0, Math.min(2, on.size()))) {
                Map<String, Object> q = byStep.apply(((Number) step).longValue());
                Map<String, Object> l = q != null ? lineAt(lines, q) : null;
                if (l != null) {
                    String name = text(l, "name");
                    below.add((name.isEmpty() ? text(l, "sku") : name) + " #" + number(q.get("unit")));
                } else {
                    below.add("step " + number(step));
                }
            }
            String more = on.size() > 2 ? " and " + (on.size() - 2) + " more" : "";
            height = "on top of " + String.join(" and ", below) + more + ", " + Units.formatLength(z, unit) + " up";
        } else {
            height = Units.formatLength(z, unit) + " above the floor";
        }
        String front = x < EPS ? "against the front wall" : Units.formatLength(x, unit) + " from the front wall";
        String side = y < EPS
                ? "against the left wall"
                : Math.abs(y + Docs.num(p, "w", 0) - Docs.num(truck, "width_cm", Double.NaN)) < EPS
                        ? "against the right wall"
                        : Units.formatLength(y, unit) + " from the left wall";
        return height + ", " + front + ", " + side;
    }

    public static String instructionText(Map<String, Object> p, List<Map<String, Object>> lines, Map<String, Object> truck,
            LongFunction<Map<String, Object>> byStep, String unit) {
        if ("in".equals(unit) && !text(p, "instruction_in").isEmpty()) {
            return text(p, "instruction_in");
        }
        if ("cm".equals(unit) && !text(p, "instruction").isEmpty()) {
            return text(p, "instruction");
        }
        Map<String, Object> line = lineAt(lines, p);
        int decimals = "mm".equals(unit) ? 0 : 2;
        String name = "the unit";
        String sku = "";
        if (line != null) {
            sku = text(line, "sku");
            String n = text(line, "name");
            name = !n.isEmpty() ? n : !sku.isEmpty() ? sku : "the unit";
        }
        String num = number(p.get("unit"));
        String tag = !sku.isEmpty() && !sku.equals(name) ? sku + ", #" + num : "#" + num;
        return "Load " + name + " (" + tag + ").\n"
                + "Place it " + positionText(p, lines, truck, byStep, unit) + ".\n"
                + "It is " + size(p, "l", unit, decimals) + " long x " + size(p, "w", unit, decimals) + " wide x " + size(p, "h", unit, decimals)
                + " high (" + unit + ").";
    }

    private static String size(Map<String, Object> p, String key, String unit, int decimals) {
        return Units.tidy(Units.fromCm(Docs.num(p, key, Double.NaN), unit), decimals);
    }
}
