package com.warehousecube.util;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Number and text helpers with exactly the arithmetic and formatting the stored project files,
 * reports and plans were produced with. Every rounding in the application goes through here,
 * so that the same inputs give the same figures.
 *
 * <p>Documents (projects, plans, freight lines) are kept as ordered maps and lists, the shape
 * they have in a project file: {@code Map<String, Object>} with values {@code null},
 * {@code Boolean}, {@code Long} (whole numbers), {@code Double}, {@code String},
 * {@code List<Object>} or another such map. The typed accessors below read them.
 */
public final class Py {
    private Py() {
    }

    // ------------------------------------------------------------------ rounding and division

    /** Rounds to {@code digits} decimals, ties to even on the exact binary value. */
    public static double round(double x, int digits) {
        if (Double.isNaN(x) || Double.isInfinite(x)) {
            return x;
        }
        double r = new BigDecimal(x).setScale(digits, RoundingMode.HALF_EVEN).doubleValue();
        return r == 0.0 && (x < 0 || 1 / x < 0) ? -0.0 : r;
    }

    /**
     * Rounds to a whole number, ties to even. A value that is not a number has no whole number
     * and is refused; an infinite one overflows.
     */
    public static long round(double x) {
        if (Double.isNaN(x)) {
            throw new NumberFormatException("cannot convert float NaN to integer");
        }
        if (Double.isInfinite(x)) {
            throw new ArithmeticException("cannot convert float infinity to integer");
        }
        return (long) Math.rint(x);
    }

    /** Floor division for whole numbers (rounds toward minus infinity). */
    public static long floorDiv(long a, long b) {
        return Math.floorDiv(a, b);
    }

    /**
     * Floor division for floats: the float result of {@code a // b}, computed from the exact
     * remainder so that it agrees with {@link #mod(double, double)} ({@code 1.0 // 0.1} is 9.0).
     */
    public static double floorDiv(double a, double b) {
        double mod = a % b;
        double div = (a - mod) / b;
        if (mod != 0 && (b < 0) != (mod < 0)) {
            div -= 1.0;
        }
        if (div == 0) {
            return Math.copySign(0.0, a / b);
        }
        double whole = Math.floor(div);
        return div - whole > 0.5 ? whole + 1.0 : whole;
    }

    /** Modulo with the sign of the divisor. */
    public static long mod(long a, long b) {
        return Math.floorMod(a, b);
    }

    public static double mod(double a, double b) {
        double r = a % b;
        return r != 0 && (r < 0) != (b < 0) ? r + b : r;
    }

    // ------------------------------------------------------------------ text of numbers

    /** The shortest text that reads back as the same float: {@code 1.0}, {@code 0.1}, {@code 1e+16}, {@code 1.5e-05}. */
    public static String repr(double x) {
        if (Double.isNaN(x)) {
            return "nan";
        }
        if (Double.isInfinite(x)) {
            return x > 0 ? "inf" : "-inf";
        }
        if (x == 0) {
            return 1 / x < 0 ? "-0.0" : "0.0";
        }
        if (Math.abs(x) == Double.MIN_VALUE) {
            return x < 0 ? "-5e-324" : "5e-324";        // the platform text of the smallest float has a digit too many
        }
        BigDecimal d = new BigDecimal(Double.toString(x)).stripTrailingZeros();
        String digits = d.unscaledValue().abs().toString();
        int exp10 = digits.length() - d.scale() - 1;       // decimal exponent of the first digit
        String sign = x < 0 ? "-" : "";
        if (exp10 < -4 || exp10 >= 16) {
            String mant = digits.length() == 1 ? digits : digits.charAt(0) + "." + digits.substring(1);
            String e = Integer.toString(Math.abs(exp10));
            return sign + mant + "e" + (exp10 < 0 ? "-" : "+") + (e.length() < 2 ? "0" + e : e);
        }
        if (exp10 < 0) {
            return sign + "0." + "0".repeat(-exp10 - 1) + digits;
        }
        if (digits.length() <= exp10 + 1) {
            return sign + digits + "0".repeat(exp10 + 1 - digits.length()) + ".0";
        }
        return sign + digits.substring(0, exp10 + 1) + "." + digits.substring(exp10 + 1);
    }

    /** {@code str()} of a document value: whole numbers without a point, floats as {@link #repr}. */
    public static String str(Object v) {
        if (v == null) {
            return "None";
        }
        if (v instanceof Boolean b) {
            return b ? "True" : "False";
        }
        if (v instanceof Double || v instanceof Float) {
            return repr(((Number) v).doubleValue());
        }
        return String.valueOf(v);
    }

    /** Fixed decimals, ties to even on the exact value: the {@code f"{x:.2f}"} form. */
    public static String fixed(double x, int digits) {
        if (Double.isNaN(x)) {
            return "nan";
        }
        if (Double.isInfinite(x)) {
            return x > 0 ? "inf" : "-inf";
        }
        String s = new BigDecimal(x).setScale(digits, RoundingMode.HALF_EVEN).toPlainString();
        if (x < 0 || (x == 0 && 1 / x < 0)) {
            return s.startsWith("-") ? s : "-" + s;      // "-0.00" keeps its sign
        }
        return s;
    }

    /** Fixed decimals with thousands separators: the {@code f"{x:,.1f}"} form. */
    public static String grouped(double x, int digits) {
        String s = fixed(x, digits);
        boolean neg = s.startsWith("-");
        if (neg) {
            s = s.substring(1);
        }
        int dot = s.indexOf('.');
        String whole = dot < 0 ? s : s.substring(0, dot);
        String frac = dot < 0 ? "" : s.substring(dot);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < whole.length(); i++) {
            if (i > 0 && (whole.length() - i) % 3 == 0) {
                b.append(',');
            }
            b.append(whole.charAt(i));
        }
        return (neg ? "-" : "") + b + frac;
    }

    /** A whole number with thousands separators: the {@code f"{n:,}"} form. */
    public static String grouped(long n) {
        DecimalFormat f = new DecimalFormat("#,##0", DecimalFormatSymbols.getInstance(Locale.ROOT));
        return f.format(n);
    }

    /** The general format {@code f"{x:g}"} / {@code "%g"}: six significant digits, no trailing zeros. */
    public static String general(double x) {
        if (Double.isNaN(x)) {
            return "nan";
        }
        if (Double.isInfinite(x)) {
            return x > 0 ? "inf" : "-inf";
        }
        if (x == 0) {
            return 1 / x < 0 ? "-0" : "0";
        }
        BigDecimal d = new BigDecimal(x).round(new java.math.MathContext(6, RoundingMode.HALF_EVEN));
        int exp10 = d.precision() - d.scale() - 1;
        if (exp10 < -4 || exp10 >= 6) {
            BigDecimal m = d.movePointLeft(exp10).stripTrailingZeros();
            String e = Integer.toString(Math.abs(exp10));
            return m.toPlainString() + "e" + (exp10 < 0 ? "-" : "+") + (e.length() < 2 ? "0" + e : e);
        }
        String s = d.stripTrailingZeros().toPlainString();
        return s;
    }

    // ------------------------------------------------------------------ truth and typed access

    /** Truth of a document value: null, false, 0, 0.0, "" and empty collections are false. */
    public static boolean truthy(Object v) {
        if (v == null) {
            return false;
        }
        if (v instanceof Boolean b) {
            return b;
        }
        if (v instanceof Number n) {
            return n.doubleValue() != 0;
        }
        if (v instanceof CharSequence s) {
            return s.length() > 0;
        }
        if (v instanceof java.util.Collection<?> c) {
            return !c.isEmpty();
        }
        if (v instanceof Map<?, ?> m) {
            return !m.isEmpty();
        }
        return true;
    }

    /** {@code a or b}: the first if it is truthy, else the second. */
    @SuppressWarnings("unchecked")
    public static <T> T or(T a, T b) {
        return truthy(a) ? a : b;
    }

    public static boolean isNumber(Object v) {
        return v instanceof Number && !(v instanceof Boolean);
    }

    public static boolean isInt(Object v) {
        return v instanceof Long || v instanceof Integer || v instanceof Short || v instanceof Byte
                || v instanceof java.math.BigInteger;
    }

    public static boolean isFloat(Object v) {
        return v instanceof Double || v instanceof Float;
    }

    /** Float value of a number; null stays null. */
    public static Double f(Object v) {
        return v == null ? null : ((Number) v).doubleValue();
    }

    public static double f(Object v, double otherwise) {
        return v == null ? otherwise : ((Number) v).doubleValue();
    }

    public static Long i(Object v) {
        return v == null ? null : ((Number) v).longValue();
    }

    public static long i(Object v, long otherwise) {
        return v == null ? otherwise : ((Number) v).longValue();
    }

    public static String s(Object v) {
        return (String) v;
    }

    public static boolean b(Object v) {
        return Boolean.TRUE.equals(v);
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> map(Object v) {
        return (Map<String, Object>) v;
    }

    @SuppressWarnings("unchecked")
    public static List<Object> list(Object v) {
        return (List<Object>) v;
    }

    @SuppressWarnings("unchecked")
    public static List<Map<String, Object>> maps(Object v) {
        return (List<Map<String, Object>>) v;
    }

    /** A new ordered map from alternating keys and values. */
    public static Map<String, Object> dict(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int k = 0; k < kv.length; k += 2) {
            m.put((String) kv[k], kv[k + 1]);
        }
        return m;
    }

    /** A new mutable list of the given values. */
    public static List<Object> listOf(Object... values) {
        List<Object> out = new ArrayList<>(values.length);
        for (Object v : values) {
            out.add(v);
        }
        return out;
    }

    /** A deep copy of a document value: maps and lists are copied, everything else is shared (immutable). */
    public static Object deepCopy(Object v) {
        if (v instanceof Map<?, ?> m) {
            Map<String, Object> out = new LinkedHashMap<>();
            for (Map.Entry<?, ?> e : m.entrySet()) {
                out.put((String) e.getKey(), deepCopy(e.getValue()));
            }
            return out;
        }
        if (v instanceof List<?> l) {
            List<Object> out = new ArrayList<>(l.size());
            for (Object x : l) {
                out.add(deepCopy(x));
            }
            return out;
        }
        return v;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> copyMap(Object v) {
        return (Map<String, Object>) deepCopy(v);
    }

    /**
     * Equality of document values: numbers compare by value whatever their type (1 == 1.0),
     * maps by content whatever their order, lists element by element.
     */
    public static boolean eq(Object a, Object b) {
        if (a == b) {
            return true;
        }
        if (a == null || b == null) {
            return false;
        }
        if (a instanceof Boolean || b instanceof Boolean) {
            if (a instanceof Boolean x && b instanceof Number n) {
                return n.doubleValue() == (x ? 1 : 0);
            }
            if (b instanceof Boolean y && a instanceof Number n) {
                return n.doubleValue() == (y ? 1 : 0);
            }
            return a.equals(b);
        }
        if (a instanceof Number x && b instanceof Number y) {
            if (isInt(x) && isInt(y)) {
                return x.longValue() == y.longValue();
            }
            return x.doubleValue() == y.doubleValue();
        }
        if (a instanceof Map<?, ?> x && b instanceof Map<?, ?> y) {
            if (x.size() != y.size()) {
                return false;
            }
            for (Map.Entry<?, ?> e : x.entrySet()) {
                if (!y.containsKey(e.getKey()) || !eq(e.getValue(), y.get(e.getKey()))) {
                    return false;
                }
            }
            return true;
        }
        if (a instanceof List<?> x && b instanceof List<?> y) {
            if (x.size() != y.size()) {
                return false;
            }
            for (int k = 0; k < x.size(); k++) {
                if (!eq(x.get(k), y.get(k))) {
                    return false;
                }
            }
            return true;
        }
        return a.equals(b);
    }

    /**
     * Seconds on a clock that only moves forward, for time limits and run times.
     *
     * <p>Every search looks at this clock while it works. A search running on a {@link Stoppable}
     * thread that has been told to stop ends here, with {@link Stopped}.
     */
    public static double perfCounter() {
        if (Thread.currentThread() instanceof Stoppable s && s.stopped) {
            throw new Stopped();
        }
        return System.nanoTime() / 1e9;
    }

    /** A thread whose work can be ended from outside: the work stops where it next looks at the clock. */
    public static class Stoppable extends Thread {
        private volatile boolean stopped;

        public Stoppable(Runnable work, String name) {
            super(null, work, name, 64L << 20);
        }

        /** Ask the work to end. It ends at its next look at {@link Py#perfCounter()}. */
        public void stopWork() {
            stopped = true;
        }

        public boolean stopRequested() {
            return stopped;
        }
    }

    /** Thrown inside work that was told to stop. Not an exception that code in between should handle. */
    public static final class Stopped extends Error {
        private static final long serialVersionUID = 1L;

        public Stopped() {
            super("stopped", null, false, false);
        }
    }
}
