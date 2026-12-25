package com.warehousecube.core;

import com.warehousecube.engine.Models;
import com.warehousecube.util.Py;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.List;
import java.util.Map;

/**
 * Reading document values that may be anything a project file or a request can hold: text
 * where a number is expected, a float where a whole number is expected, and so on. The rules
 * here decide what is accepted, and they are the same everywhere in the application.
 *
 * <p>Whole numbers are {@code Long}, or {@code BigInteger} when they do not fit; floats are
 * {@code Double}. A truth value counts as the whole number 1 or 0 wherever a number is read.
 */
public final class Values {
    private Values() {
    }

    /** The value cannot be read as what was asked for (wrong type, or text that is not a number). */
    public static final class Refused extends RuntimeException {
        private static final long serialVersionUID = 1L;

        public Refused(String message) {
            super(message);
        }
    }

    // ------------------------------------------------------------------ text
    /** White space as text is stripped of it: the Unicode spaces and the ASCII separators 0x1C to 0x1F. */
    public static boolean isSpace(int c) {
        return (c >= 0x09 && c <= 0x0D) || (c >= 0x1C && c <= 0x20) || c == 0x85 || c == 0xA0 || c == 0x1680
                || (c >= 0x2000 && c <= 0x200A) || c == 0x2028 || c == 0x2029 || c == 0x202F || c == 0x205F
                || c == 0x3000;
    }

    /** The text without the white space at its ends. */
    public static String strip(String s) {
        int start = 0;
        int end = s.length();
        while (start < end) {
            int c = s.codePointAt(start);
            if (!isSpace(c)) {
                break;
            }
            start += Character.charCount(c);
        }
        while (end > start) {
            int c = s.codePointBefore(end);
            if (!isSpace(c)) {
                break;
            }
            end -= Character.charCount(c);
        }
        return s.substring(start, end);
    }

    /** A value as it appears inside a message: text as it is, everything else as {@link #repr}. */
    public static String str(Object v) {
        return v instanceof CharSequence ? v.toString() : repr(v);
    }

    /**
     * A value written out: {@code None}, {@code True}, numbers, text in quotes, lists in square
     * brackets and maps in braces.
     */
    public static String repr(Object v) {
        StringBuilder b = new StringBuilder();
        repr(b, v);
        return b.toString();
    }

    private static void repr(StringBuilder b, Object v) {
        if (v instanceof CharSequence s) {
            quote(b, s.toString());
        } else if (v instanceof Map<?, ?> m) {
            b.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> e : m.entrySet()) {
                if (!first) {
                    b.append(", ");
                }
                first = false;
                repr(b, e.getKey());
                b.append(": ");
                repr(b, e.getValue());
            }
            b.append('}');
        } else if (v instanceof List<?> l) {
            b.append('[');
            for (int i = 0; i < l.size(); i++) {
                if (i > 0) {
                    b.append(", ");
                }
                repr(b, l.get(i));
            }
            b.append(']');
        } else {
            b.append(Py.str(v));
        }
    }

    private static boolean printable(int c) {
        if (c == ' ') {
            return true;
        }
        switch (Character.getType(c)) {
            case Character.CONTROL, Character.FORMAT, Character.SURROGATE, Character.PRIVATE_USE, Character.UNASSIGNED,
                    Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR, Character.SPACE_SEPARATOR:
                return false;
            default:
                return true;
        }
    }

    private static void quote(StringBuilder b, String s) {
        char q = s.indexOf('\'') >= 0 && s.indexOf('"') < 0 ? '"' : '\'';
        b.append(q);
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
            } else if (c < 0x7f || printable(c)) {
                b.appendCodePoint(c);
            } else if (c <= 0xff) {
                b.append(String.format(java.util.Locale.ROOT, "\\x%02x", c));
            } else if (c <= 0xffff) {
                b.append(String.format(java.util.Locale.ROOT, "\\u%04x", c));
            } else {
                b.append(String.format(java.util.Locale.ROOT, "\\U%08x", c));
            }
        }
        b.append(q);
    }

    // ------------------------------------------------------------------ numbers
    /** A whole number: {@code Long}, {@code Integer} and the like, {@code BigInteger}, or a truth value. */
    public static boolean isWholeType(Object v) {
        return v instanceof Boolean || Py.isInt(v);
    }

    /** A number of any kind, truth values included. */
    public static boolean isNumeric(Object v) {
        return v instanceof Boolean || v instanceof Number;
    }

    /** The float value of a number or truth value. */
    public static double dbl(Object v) {
        if (v instanceof Boolean b) {
            return b ? 1.0 : 0.0;
        }
        if (v instanceof BigInteger big) {
            return bigToDouble(big);
        }
        if (v instanceof Number n) {
            return n.doubleValue();
        }
        throw new Refused("a number was expected, not " + repr(v));
    }

    private static double bigToDouble(BigInteger big) {
        double d = big.doubleValue();
        if (Double.isInfinite(d)) {
            throw new ArithmeticException("int too large to convert to float");
        }
        return d;
    }

    /** The whole number a float stands for, its fraction dropped; refuses infinity and "not a number". */
    public static Number whole(double f) {
        if (Double.isNaN(f)) {
            throw new Refused("cannot convert float NaN to integer");
        }
        if (Double.isInfinite(f)) {
            throw new ArithmeticException("cannot convert float infinity to integer");
        }
        if (f > -9.2e18 && f < 9.2e18) {
            return (long) f;
        }
        return narrow(new BigDecimal(f).toBigInteger());
    }

    private static Number narrow(BigInteger big) {
        return big.bitLength() < 64 ? (Number) big.longValue() : big;
    }

    private static BigInteger big(Object v) {
        if (v instanceof Boolean b) {
            return b ? BigInteger.ONE : BigInteger.ZERO;
        }
        if (v instanceof BigInteger x) {
            return x;
        }
        return BigInteger.valueOf(((Number) v).longValue());
    }

    private static BigDecimal exact(Object v) {
        if (isWholeType(v)) {
            return new BigDecimal(big(v));
        }
        return new BigDecimal(((Number) v).doubleValue());
    }

    /**
     * Order of two numbers of any kind by value. With "not a number" on either side nothing is
     * smaller, larger or equal: use {@link #lt}, {@link #gt}, {@link #le}, {@link #ge}, {@link #eq}.
     */
    private static Integer order(Object a, Object b) {
        if (!isNumeric(a) || !isNumeric(b)) {
            throw new Refused("cannot compare " + repr(a) + " with " + repr(b));
        }
        boolean wa = isWholeType(a);
        boolean wb = isWholeType(b);
        if (!wa) {
            double x = ((Number) a).doubleValue();
            if (Double.isNaN(x)) {
                return null;
            }
            if (Double.isInfinite(x)) {
                if (!wb && ((Number) b).doubleValue() == x) {
                    return 0;
                }
                if (!wb && Double.isNaN(((Number) b).doubleValue())) {
                    return null;
                }
                return x > 0 ? 1 : -1;
            }
        }
        if (!wb) {
            double y = ((Number) b).doubleValue();
            if (Double.isNaN(y)) {
                return null;
            }
            if (Double.isInfinite(y)) {
                return y > 0 ? -1 : 1;
            }
        }
        if (!wa && !wb) {
            double x = ((Number) a).doubleValue();
            double y = ((Number) b).doubleValue();
            return x < y ? -1 : x > y ? 1 : 0;
        }
        if (wa && wb && !(a instanceof BigInteger) && !(b instanceof BigInteger)) {
            return Long.compare(big(a).longValue(), big(b).longValue());
        }
        return exact(a).compareTo(exact(b));
    }

    public static boolean lt(Object a, Object b) {
        Integer c = order(a, b);
        return c != null && c < 0;
    }

    public static boolean le(Object a, Object b) {
        Integer c = order(a, b);
        return c != null && c <= 0;
    }

    public static boolean gt(Object a, Object b) {
        Integer c = order(a, b);
        return c != null && c > 0;
    }

    public static boolean ge(Object a, Object b) {
        Integer c = order(a, b);
        return c != null && c >= 0;
    }

    /** Equal by value: 2 and 2.0 are equal, a number and anything that is not a number are not. */
    public static boolean eq(Object a, Object b) {
        if (isNumeric(a) && isNumeric(b)) {
            Integer c = order(a, b);
            return c != null && c == 0;
        }
        return Py.eq(a, b);
    }

    /** Is this number a whole value (3, 3.0, but not 3.5)? Refuses infinity as {@link #whole} does. */
    public static boolean isWholeValue(Object v) {
        if (isWholeType(v)) {
            return true;
        }
        double d = dbl(v);
        if (Double.isNaN(d)) {
            throw new Refused("cannot convert float NaN to integer");
        }
        if (Double.isInfinite(d)) {
            throw new ArithmeticException("cannot convert float infinity to integer");
        }
        return d == Math.rint(d) || Math.abs(d) >= 4503599627370496.0;
    }

    /** The sum of two numbers: whole when both are whole, a float otherwise. */
    public static Number add(Object a, Object b) {
        if (isWholeType(a) && isWholeType(b)) {
            return narrow(big(a).add(big(b)));
        }
        return dbl(a) + dbl(b);
    }

    /** The difference of two numbers: whole when both are whole, a float otherwise. */
    public static Number sub(Object a, Object b) {
        if (isWholeType(a) && isWholeType(b)) {
            return narrow(big(a).subtract(big(b)));
        }
        return dbl(a) - dbl(b);
    }

    /** The product of two numbers: whole when both are whole, a float otherwise. */
    public static Number mul(Object a, Object b) {
        if (isWholeType(a) && isWholeType(b)) {
            return narrow(big(a).multiply(big(b)));
        }
        return dbl(a) * dbl(b);
    }

    /**
     * The total of numbers. Whole numbers add up exactly to a whole number; from the first float
     * on the total is a float, and the rounding error of each addition of a float is carried
     * along and added back at the end.
     */
    public static Number sum(Iterable<?> values) {
        BigInteger whole = BigInteger.ZERO;
        boolean floating = false;
        double total = 0.0;
        double carry = 0.0;
        for (Object v : values) {
            if (!floating) {
                if (isWholeType(v)) {
                    whole = whole.add(big(v));
                    continue;
                }
                floating = true;
                total = bigToDouble(whole);
            }
            if (isWholeType(v)) {
                total += dbl(v);
                continue;
            }
            double x = dbl(v);
            double t = total + x;
            if (Math.abs(total) >= Math.abs(x)) {
                carry += (total - t) + x;
            } else {
                carry += (x - t) + total;
            }
            total = t;
        }
        if (!floating) {
            return narrow(whole);
        }
        if (carry != 0.0 && !Double.isInfinite(carry) && !Double.isNaN(carry)) {
            return total + carry;
        }
        return total;
    }

    /** The total of floats, with the rounding errors carried along (see {@link Models.Sum}). */
    public static double sum(double[] values) {
        Models.Sum s = new Models.Sum();
        for (double v : values) {
            s.add(v);
        }
        return values.length == 0 ? 0.0 : s.value();
    }

    /** Rounded to {@code digits} decimals; a whole number stays the whole number it is. */
    public static Object round(Object v, int digits) {
        if (v instanceof Boolean b) {
            return b ? 1L : 0L;
        }
        if (isWholeType(v)) {
            return v;
        }
        return Py.round(dbl(v), digits);
    }

    // ------------------------------------------------------------------ conversions
    private static String asciiDigits(String s) {
        StringBuilder b = null;
        for (int i = 0; i < s.length(); ) {
            int c = s.codePointAt(i);
            if (c > 0x7f) {
                if (b == null) {
                    b = new StringBuilder(s.length()).append(s, 0, i);
                }
                if (Character.getType(c) == Character.DECIMAL_DIGIT_NUMBER) {
                    b.append((char) ('0' + Character.digit(c, 10)));
                } else if (isSpace(c)) {
                    b.append(' ');
                } else {
                    b.append('?');
                }
            } else if (b != null) {
                b.append((char) c);
            }
            i += Character.charCount(c);
        }
        return b == null ? s : b.toString();
    }

    /** The text without the blanks, tabs and line ends around it: what may surround a number. */
    private static String trimmed(String s) {
        int start = 0;
        int end = s.length();
        while (start < end && blank(s.charAt(start))) {
            start++;
        }
        while (end > start && blank(s.charAt(end - 1))) {
            end--;
        }
        return s.substring(start, end);
    }

    private static boolean blank(char c) {
        return c == ' ' || (c >= 0x09 && c <= 0x0D);
    }

    private static boolean digit(char c) {
        return c >= '0' && c <= '9';
    }

    /** Reads digits with single underscores between them from {@code pos}; returns the end, or -1 when malformed. */
    private static int digits(String s, int pos, StringBuilder out) {
        int i = pos;
        boolean lastDigit = false;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (digit(c)) {
                out.append(c);
                lastDigit = true;
            } else if (c == '_' && lastDigit && i + 1 < s.length() && digit(s.charAt(i + 1))) {
                lastDigit = false;
            } else {
                break;
            }
            i++;
        }
        return i;
    }

    /**
     * The float a value stands for: a number as it is, text as a decimal number ("12", " 1.5 ",
     * "1e3", "1_000", "inf", "nan"). Anything else is {@link Refused}.
     */
    public static double toFloat(Object v) {
        if (v instanceof Boolean || v instanceof Number) {
            return dbl(v);
        }
        if (v instanceof CharSequence cs) {
            return parseFloat(cs.toString());
        }
        throw new Refused("a number was expected, not " + repr(v));
    }

    private static double parseFloat(String text) {
        String s = trimmed(asciiDigits(text));
        Refused bad = new Refused("could not convert text to a number: " + repr(text));
        if (s.isEmpty()) {
            throw bad;
        }
        int i = 0;
        boolean neg = false;
        if (s.charAt(0) == '+' || s.charAt(0) == '-') {
            neg = s.charAt(0) == '-';
            i = 1;
        }
        String rest = s.substring(i).toLowerCase(java.util.Locale.ROOT);
        if (rest.equals("inf") || rest.equals("infinity")) {
            return neg ? Double.NEGATIVE_INFINITY : Double.POSITIVE_INFINITY;
        }
        if (rest.equals("nan")) {
            return Double.NaN;
        }
        StringBuilder num = new StringBuilder();
        int start = i;
        int end = digits(s, i, num);
        boolean any = end > start;
        if (any && s.charAt(end - 1) == '_') {
            throw bad;
        }
        i = end;
        if (i < s.length() && s.charAt(i) == '.') {
            num.append('.');
            i++;
            int fracStart = i;
            i = digits(s, i, num);
            any = any || i > fracStart;
        }
        if (!any) {
            throw bad;
        }
        if (i < s.length() && (s.charAt(i) == 'e' || s.charAt(i) == 'E')) {
            num.append('e');
            i++;
            if (i < s.length() && (s.charAt(i) == '+' || s.charAt(i) == '-')) {
                num.append(s.charAt(i));
                i++;
            }
            int expStart = i;
            i = digits(s, i, num);
            if (i == expStart) {
                throw bad;
            }
        }
        if (i != s.length()) {
            throw bad;
        }
        String t = num.toString();
        if (t.startsWith(".")) {
            t = "0" + t;
        }
        double d = Double.parseDouble(t);
        return neg ? -d : d;
    }

    /**
     * The whole number a value stands for: a whole number as it is, a float without its
     * fraction, text of digits ("12", " -3 ", "1_000"). Anything else is {@link Refused}.
     */
    public static Number toInt(Object v) {
        if (v instanceof Boolean b) {
            return b ? 1L : 0L;
        }
        if (v instanceof BigInteger big) {
            return narrow(big);
        }
        if (Py.isInt(v)) {
            return ((Number) v).longValue();
        }
        if (v instanceof Number n) {
            return whole(n.doubleValue());
        }
        if (v instanceof CharSequence cs) {
            String s = trimmed(asciiDigits(cs.toString()));
            Refused bad = new Refused("not a whole number: " + repr(cs.toString()));
            int i = 0;
            if (!s.isEmpty() && (s.charAt(0) == '+' || s.charAt(0) == '-')) {
                i = 1;
            }
            StringBuilder num = new StringBuilder();
            int end = digits(s, i, num);
            if (num.length() == 0 || end != s.length() || num.length() > 4300) {
                throw bad;
            }
            BigInteger big = new BigInteger(num.toString());
            return narrow(s.charAt(0) == '-' ? big.negate() : big);
        }
        throw new Refused("a whole number was expected, not " + repr(v));
    }

    /** A whole number as an {@code int} for the packing engine; values beyond its range stop at the ends. */
    public static int clampInt(Number n) {
        if (n instanceof BigInteger big) {
            return big.signum() < 0 ? Integer.MIN_VALUE : Integer.MAX_VALUE;
        }
        long v = n.longValue();
        return v > Integer.MAX_VALUE ? Integer.MAX_VALUE : v < Integer.MIN_VALUE ? Integer.MIN_VALUE : (int) v;
    }
}
