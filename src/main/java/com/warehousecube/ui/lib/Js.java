package com.warehousecube.ui.lib;

import com.warehousecube.util.Json;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Numbers as text and documents as JSON, in the exact forms the interface shows and sends.
 *
 * <p>The interface treats every number as a double. A whole number is written without a
 * fraction ({@code 60}, never {@code 60.0}), whatever Java type carries it, so a document
 * that went through the interface reads the same to the backend as before.
 */
public final class Js {
    private Js() {
    }

    /** The shortest text that reads back as the same double: {@code 48}, {@code 47.5}, {@code 1e+21}. */
    public static String str(double x) {
        if (Double.isNaN(x)) {
            return "NaN";
        }
        if (x == 0) {
            return "0";
        }
        if (Double.isInfinite(x)) {
            return x > 0 ? "Infinity" : "-Infinity";
        }
        if (x < 0) {
            return "-" + str(-x);
        }
        // shortest digits and decimal exponent
        BigDecimal bd = new BigDecimal(Double.toString(x)).stripTrailingZeros();
        String digits = bd.unscaledValue().toString();
        int k = digits.length();
        int n = k - bd.scale();                 // value = 0.digits * 10^n
        StringBuilder sb = new StringBuilder();
        if (k <= n && n <= 21) {
            sb.append(digits);
            sb.append("0".repeat(n - k));
        } else if (0 < n && n <= 21) {
            sb.append(digits, 0, n).append('.').append(digits, n, k);
        } else if (-6 < n && n <= 0) {
            sb.append("0.").append("0".repeat(-n)).append(digits);
        } else {
            int e = n - 1;
            sb.append(digits.charAt(0));
            if (k > 1) {
                sb.append('.').append(digits, 1, k);
            }
            sb.append('e').append(e < 0 ? '-' : '+').append(Math.abs(e));
        }
        return sb.toString();
    }

    /** A number with exactly {@code digits} decimals, the exact value rounded half up. */
    public static String toFixed(double x, int digits) {
        if (Double.isNaN(x)) {
            return "NaN";
        }
        if (Double.isInfinite(x) || Math.abs(x) >= 1e21) {
            return str(x);
        }
        if (x < 0) {
            return "-" + toFixed(-x, digits);
        }
        return new BigDecimal(x).setScale(digits, RoundingMode.HALF_UP).toPlainString();
    }

    /** What {@link #toFixed} wrote, read back as a number. */
    public static double number(String text) {
        return Double.parseDouble(text);
    }

    /**
     * A number for reading in the en-US manner: thousands separated by commas, at most
     * {@code maxDecimals} decimals, no trailing zeros.
     */
    public static String grouped(double value, int maxDecimals) {
        if (Double.isNaN(value)) {
            return "NaN";
        }
        if (Double.isInfinite(value)) {
            return value > 0 ? "∞" : "-∞";
        }
        boolean negative = value < 0 || (value == 0 && 1 / value < 0);
        BigDecimal bd = new BigDecimal(Math.abs(value)).setScale(maxDecimals, RoundingMode.HALF_UP);
        String plain = bd.toPlainString();
        String whole = plain;
        String fraction = "";
        int dot = plain.indexOf('.');
        if (dot >= 0) {
            whole = plain.substring(0, dot);
            fraction = plain.substring(dot + 1);
            int end = fraction.length();
            while (end > 0 && fraction.charAt(end - 1) == '0') {
                end--;
            }
            fraction = fraction.substring(0, end);
        }
        StringBuilder sb = new StringBuilder();
        if (negative) {
            sb.append('-');
        }
        int first = whole.length() % 3;
        if (first > 0) {
            sb.append(whole, 0, first);
        }
        for (int i = first; i < whole.length(); i += 3) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(whole, i, i + 3);
        }
        if (!fraction.isEmpty()) {
            sb.append('.').append(fraction);
        }
        return sb.toString();
    }

    /** Is the number a whole one (and finite)? */
    public static boolean isInteger(double x) {
        return !Double.isNaN(x) && !Double.isInfinite(x) && Math.floor(x) == x;
    }

    /** Rounding to the nearest whole number, halves toward positive infinity. */
    public static double round(double x) {
        if (Double.isNaN(x) || Double.isInfinite(x)) {
            return x;
        }
        double r = Math.floor(x);
        return x - r >= 0.5 ? r + 1 : r;
    }

    /** The characters that count as white space when text is trimmed or split. */
    public static final String WS = "[\\s\\u00a0\\u1680\\u2000-\\u200a\\u2028\\u2029\\u202f\\u205f\\u3000\\ufeff]";

    private static boolean isSpace(char c) {
        return c == 0x20 || (c >= 0x09 && c <= 0x0d) || c == 0xa0 || c == 0x1680 || (c >= 0x2000 && c <= 0x200a)
                || c == 0x2028 || c == 0x2029 || c == 0x202f || c == 0x205f || c == 0x3000 || c == 0xfeff;
    }

    /** Text without the white space at its ends (no-break spaces included). Null is the empty text. */
    public static String trim(String s) {
        if (s == null) {
            return "";
        }
        int a = 0;
        int b = s.length();
        while (a < b && isSpace(s.charAt(a))) {
            a++;
        }
        while (b > a && isSpace(s.charAt(b - 1))) {
            b--;
        }
        return s.substring(a, b);
    }

    // ------------------------------------------------------------------ JSON

    /**
     * A document as compact JSON: keys in their order, whole numbers without a fraction, text
     * outside ASCII as it is. Two documents are the same record exactly when this text is equal.
     */
    public static String stringify(Object value) {
        StringBuilder sb = new StringBuilder();
        write(sb, value);
        return sb.toString();
    }

    private static void write(StringBuilder sb, Object v) {
        if (v == null) {
            sb.append("null");
        } else if (v instanceof Boolean b) {
            sb.append(b ? "true" : "false");
        } else if (v instanceof Double || v instanceof Float) {
            double d = ((Number) v).doubleValue();
            sb.append(Double.isNaN(d) || Double.isInfinite(d) ? "null" : str(d));
        } else if (v instanceof Number n) {
            sb.append(n.toString());
        } else if (v instanceof CharSequence s) {
            quote(sb, s);
        } else if (v instanceof Map<?, ?> m) {
            sb.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> e : m.entrySet()) {
                if (!first) {
                    sb.append(',');
                }
                first = false;
                quote(sb, String.valueOf(e.getKey()));
                sb.append(':');
                write(sb, e.getValue());
            }
            sb.append('}');
        } else if (v instanceof Iterable<?> l) {
            sb.append('[');
            boolean first = true;
            for (Object x : l) {
                if (!first) {
                    sb.append(',');
                }
                first = false;
                write(sb, x);
            }
            sb.append(']');
        } else {
            quote(sb, v.toString());
        }
    }

    private static void quote(StringBuilder sb, CharSequence s) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    boolean lone = Character.isSurrogate(c) && !(Character.isHighSurrogate(c) && i + 1 < s.length()
                            && Character.isLowSurrogate(s.charAt(i + 1)))
                            && !(Character.isLowSurrogate(c) && i > 0 && Character.isHighSurrogate(s.charAt(i - 1)));
                    if (c < 0x20 || lone) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        sb.append('"');
    }

    /**
     * JSON text as a document: objects are ordered maps, arrays are lists, whole numbers are
     * {@code Long} and the others {@code Double}. Keys that are whole numbers come first, in
     * ascending order, then the others as written.
     */
    public static Object parse(String text) {
        return order(Json.loads(text));
    }

    private static Object order(Object v) {
        if (v instanceof Map<?, ?> m) {
            Map<String, Object> out = new LinkedHashMap<>();
            List<String> numeric = null;
            for (Object k : m.keySet()) {
                if (isIndex((String) k)) {
                    if (numeric == null) {
                        numeric = new ArrayList<>();
                    }
                    numeric.add((String) k);
                }
            }
            if (numeric != null) {
                numeric.sort((a, b) -> Long.compare(Long.parseLong(a), Long.parseLong(b)));
                for (String k : numeric) {
                    out.put(k, order(m.get(k)));
                }
            }
            for (Map.Entry<?, ?> e : m.entrySet()) {
                if (numeric == null || !isIndex((String) e.getKey())) {
                    out.put((String) e.getKey(), order(e.getValue()));
                }
            }
            return out;
        }
        if (v instanceof List<?> l) {
            List<Object> out = new ArrayList<>(l.size());
            for (Object x : l) {
                out.add(order(x));
            }
            return out;
        }
        return v;
    }

    private static boolean isIndex(String k) {
        int n = k.length();
        if (n == 0 || n > 10 || (n > 1 && k.charAt(0) == '0')) {
            return false;
        }
        for (int i = 0; i < n; i++) {
            char c = k.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return Long.parseLong(k) < 4294967295L;
    }
}
