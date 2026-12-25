package com.warehousecube.engine;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Data model of the WarehouseCube packing engine: the constants shared by its classes.
 *
 * <p>Units are fixed inside the engine: centimetres and kilograms. Callers convert at the edge
 * (the application interface does this for imperial units).
 *
 * <p>Coordinates:
 * <ul>
 * <li>x = distance from the front wall (cab end) toward the doors</li>
 * <li>y = distance from the left wall (left when standing at the doors, looking in)</li>
 * <li>z = height above the floor</li>
 * </ul>
 */
public final class Models {
    private Models() {
    }

    public static final double EPS = 1e-6;
    public static final double INF = Double.POSITIVE_INFINITY;

    public static final List<String> ROTATIONS = List.of("any", "upright", "fixed");
    /**
     * Where a unit may stand: anywhere; on the trailer floor only; or only on other freight
     * ("upper layer only": it is never set on the floor).
     */
    public static final List<String> PLACEMENTS = List.of("any", "floor", "top");
    public static final List<String> AXES = List.of("length", "width", "height");
    /** In rules: every category. */
    public static final String ANY = "*";
    public static final List<String> FREIGHT_TYPES =
            List.of("carton", "pallet", "crate", "long", "appliance", "furniture", "irregular");
    public static final List<String> MODES = List.of(
            "max_volume",
            "max_items",
            "max_priority",
            "min_length",
            "weight_balance",
            "delivery_stop",
            "max_orders",
            "fast_loading",
            "balanced");
    public static final Map<String, String> MODE_LABELS;

    static {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("max_volume", "Maximum volume utilization");
        m.put("max_items", "Maximum number of items loaded");
        m.put("max_priority", "Maximum freight priority");
        m.put("min_length", "Minimum occupied trailer length");
        m.put("weight_balance", "Balanced weight distribution");
        m.put("delivery_stop", "Delivery stop optimization");
        m.put("max_orders", "Maximum complete orders");
        m.put("fast_loading", "Fastest estimated loading");
        m.put("balanced", "Balanced overall optimization");
        MODE_LABELS = Collections.unmodifiableMap(m);
    }

    public static final List<String> OBSTACLE_KINDS = List.of(
            "wheel_well", "refrigeration_unit", "beam", "shelf", "raised_floor", "obstruction", "keep_clear");

    /** The quoted form of a text in messages: single quotes unless the text itself has one (and no double quote). */
    static String quoted(String s) {
        if (s == null) {
            return "None";
        }
        char q = s.indexOf('\'') >= 0 && s.indexOf('"') < 0 ? '"' : '\'';
        StringBuilder b = new StringBuilder().append(q);
        for (int i = 0; i < s.length(); ) {
            int c = s.codePointAt(i);
            i += Character.charCount(c);
            if (c == q || c == '\\') {
                b.append('\\').appendCodePoint(c);
            } else if (c == '\n') {
                b.append("\\n");
            } else if (c == '\r') {
                b.append("\\r");
            } else if (c == '\t') {
                b.append("\\t");
            } else if (c < 0x20 || c == 0x7f) {
                b.append(String.format(java.util.Locale.ROOT, "\\x%02x", c));
            } else {
                b.appendCodePoint(c);
            }
        }
        return b.append(q).toString();
    }

    /** A sequence of texts the way messages list them: {@code ('a', 'b')}; one element keeps a trailing comma. */
    static String quotedTuple(List<String> values) {
        StringBuilder b = new StringBuilder("(");
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) {
                b.append(", ");
            }
            b.append(quoted(values.get(i)));
        }
        if (values.size() == 1) {
            b.append(',');
        }
        return b.append(')').toString();
    }

    /** Order of texts by code point (the order texts sort in everywhere in the engine). */
    static int compareText(String a, String b) {
        int i = 0;
        int j = 0;
        while (i < a.length() && j < b.length()) {
            int ca = a.codePointAt(i);
            int cb = b.codePointAt(j);
            if (ca != cb) {
                return ca < cb ? -1 : 1;
            }
            i += Character.charCount(ca);
            j += Character.charCount(cb);
        }
        return Integer.compare(a.length() - i, b.length() - j);
    }

    /**
     * A total of floats. Every total in the engine is formed this way: the rounding error of each
     * addition is carried along and added back at the end, so a long total does not drift.
     */
    public static final class Sum {
        private double total;
        private double carry;
        private boolean started;

        public void add(double x) {
            if (!started) {
                total = 0.0 + x;
                started = true;
                return;
            }
            double t = total + x;
            if (Math.abs(total) >= Math.abs(x)) {
                carry += (total - t) + x;
            } else {
                carry += (x - t) + total;
            }
            total = t;
        }

        public double value() {
            // the carry must not turn an infinite or overflowed total into "not a number"
            if (carry != 0.0 && !Double.isInfinite(carry) && !Double.isNaN(carry)) {
                return total + carry;
            }
            return total;
        }
    }

    /** Order of two numbers where 0.0 and -0.0 are the same. */
    static int cmp(double a, double b) {
        return a < b ? -1 : a > b ? 1 : 0;
    }
}
