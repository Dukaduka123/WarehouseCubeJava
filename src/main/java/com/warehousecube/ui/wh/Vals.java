package com.warehousecube.ui.wh;

import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.lib.Js;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Reading values of documents the way the pallet screens need them: what counts as "there", what a number reads as. */
public final class Vals {
    private Vals() {
    }

    /** Is a value there: not null, not false, not zero, not an empty text. */
    public static boolean truthy(Object v) {
        if (v == null || Boolean.FALSE.equals(v)) {
            return false;
        }
        if (v instanceof Number n) {
            return n.doubleValue() != 0 && !Double.isNaN(n.doubleValue());
        }
        return !(v instanceof CharSequence s) || s.length() > 0;
    }

    public static boolean truthy(Map<String, Object> doc, String key) {
        return doc != null && truthy(doc.get(key));
    }

    /** A text of a document; empty when it is not there. */
    public static String str(Map<String, Object> doc, String key) {
        Object v = doc == null ? null : doc.get(key);
        return v == null ? "" : text(v);
    }

    /** A value as it reads inside a sentence: whole numbers without a decimal point. */
    public static String text(Object v) {
        if (v == null) {
            return "null";
        }
        if (v instanceof Number n) {
            return Js.str(n.doubleValue());
        }
        return String.valueOf(v);
    }

    /** A number of a document, 0 when it is not there. */
    public static double num(Map<String, Object> doc, String key) {
        return doc == null ? 0 : Docs.num(doc, key, 0);
    }

    /** A whole number of a document, 0 when it is not there. */
    public static long whole(Map<String, Object> doc, String key) {
        return (long) num(doc, key);
    }

    /** A text in small letters, for comparing without regard to case. */
    public static String lower(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT);
    }

    /** The key a pallet is found by when its label is typed or scanned. */
    public static String key(String label) {
        return lower(Js.trim(label == null ? "" : label));
    }

    /** The texts of a list of a document, each as it reads. */
    public static List<String> texts(Map<String, Object> doc, String key) {
        return Docs.list(doc, key).stream().map(Vals::text).toList();
    }

    /**
     * A typed number of boxes: a whole number of at least one, or null. Empty text is no
     * number; text with anything but a number in it is none either.
     */
    public static Long boxCount(String typed) {
        double k = toNumber(typed);
        if (Double.isNaN(k) || !Js.isInteger(k) || k < 1) {
            return null;
        }
        return (long) k;
    }

    private static final java.util.regex.Pattern DECIMAL = java.util.regex.Pattern.compile(
            "[+-]?(?:(?:\\d+\\.?\\d*|\\.\\d+)(?:[eE][+-]?\\d+)?|Infinity)");

    /**
     * A typed text as a number: empty text is 0, a decimal number (with an exponent or not) or a
     * whole number written as 0x…, 0o… or 0b… is that number, anything else is no number (NaN).
     */
    public static double toNumber(String typed) {
        String t = Js.trim(typed == null ? "" : typed);
        if (t.isEmpty()) {
            return 0;
        }
        if (DECIMAL.matcher(t).matches()) {
            if (t.endsWith("Infinity")) {
                return t.startsWith("-") ? Double.NEGATIVE_INFINITY : Double.POSITIVE_INFINITY;
            }
            return Double.parseDouble(t);
        }
        if (t.length() > 2 && t.charAt(0) == '0') {
            int radix = switch (t.charAt(1)) {
                case 'x', 'X' -> 16;
                case 'o', 'O' -> 8;
                case 'b', 'B' -> 2;
                default -> 0;
            };
            if (radix > 0 && t.charAt(2) != '-' && t.charAt(2) != '+') {
                try {
                    return new java.math.BigInteger(t.substring(2), radix).doubleValue();
                } catch (NumberFormatException e) {
                    return Double.NaN;
                }
            }
        }
        return Double.NaN;
    }

    /** A number as a document holds it: whole numbers as {@code Long}, others as {@code Double}. */
    public static Number number(double v) {
        if (Js.isInteger(v) && Math.abs(v) < 9.0e15) {
            return (long) v;
        }
        return v;
    }
}
