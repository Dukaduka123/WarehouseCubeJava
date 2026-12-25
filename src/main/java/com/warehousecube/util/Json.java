package com.warehousecube.util;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Reading and writing JSON exactly as the project files, preferences and input hashes of the
 * application are written: whole numbers stay whole ({@code Long}), floats are written with the
 * shortest text that reads back the same ({@code 1.0}, not {@code 1}), non-ASCII characters are
 * escaped, and keys keep their order unless sorting is asked for.
 */
public final class Json {
    private Json() {
    }

    /** Thrown for text that is not JSON. */
    public static final class JsonError extends RuntimeException {
        public JsonError(String message) {
            super(message);
        }
    }

    /** Thrown when a value has no JSON form (NaN or infinity with {@code allowNan} off). */
    public static final class NotRepresentable extends RuntimeException {
        public NotRepresentable(String message) {
            super(message);
        }
    }

    /** How to write: the options of the reference writer that the application uses. */
    public static final class Style {
        int indent = -1;
        String itemSep = ", ";
        String keySep = ": ";
        boolean sortKeys;
        boolean allowNan = true;
        boolean ensureAscii = true;

        public Style indent(int n) {
            indent = n;
            itemSep = ",";
            return this;
        }

        /** {@code separators=(",", ":")}. */
        public Style compact() {
            itemSep = ",";
            keySep = ":";
            return this;
        }

        public Style sortKeys() {
            sortKeys = true;
            return this;
        }

        public Style noNan() {
            allowNan = false;
            return this;
        }
    }

    public static Style style() {
        return new Style();
    }

    // ------------------------------------------------------------------------- writing

    /** Default form: {@code ", "} and {@code ": "} separators, one line. */
    public static String dumps(Object value) {
        return dumps(value, new Style());
    }

    public static String dumps(Object value, Style style) {
        StringBuilder b = new StringBuilder();
        write(b, value, style, 0);
        return b.toString();
    }

    private static void write(StringBuilder b, Object v, Style st, int depth) {
        if (v == null) {
            b.append("null");
        } else if (v instanceof Boolean x) {
            b.append(x ? "true" : "false");
        } else if (v instanceof Double || v instanceof Float) {
            double d = ((Number) v).doubleValue();
            if (Double.isNaN(d) || Double.isInfinite(d)) {
                if (!st.allowNan) {
                    throw new NotRepresentable("Out of range float values are not JSON compliant");
                }
                b.append(Double.isNaN(d) ? "NaN" : d > 0 ? "Infinity" : "-Infinity");
            } else {
                b.append(Py.repr(d));
            }
        } else if (v instanceof Number) {
            b.append(v);
        } else if (v instanceof CharSequence s) {
            quote(b, s, st.ensureAscii);
        } else if (v instanceof Map<?, ?> m) {
            writeMap(b, m, st, depth);
        } else if (v instanceof Iterable<?> l) {
            writeList(b, l, st, depth);
        } else if (v instanceof Object[] a) {
            writeList(b, java.util.Arrays.asList(a), st, depth);
        } else {
            quote(b, String.valueOf(v), st.ensureAscii);     // default=str
        }
    }

    private static void newline(StringBuilder b, Style st, int depth) {
        if (st.indent >= 0) {
            b.append('\n');
            b.append(" ".repeat(st.indent * depth));
        }
    }

    private static void writeMap(StringBuilder b, Map<?, ?> m, Style st, int depth) {
        if (m.isEmpty()) {
            b.append("{}");
            return;
        }
        Map<?, ?> source = m;
        if (st.sortKeys) {
            TreeMap<String, Object> sorted = new TreeMap<>(Json::compareCodePoints);
            for (Map.Entry<?, ?> e : m.entrySet()) {
                sorted.put(keyText(e.getKey()), e.getValue());
            }
            source = sorted;
        }
        b.append('{');
        boolean first = true;
        for (Map.Entry<?, ?> e : source.entrySet()) {
            if (!first) {
                b.append(st.itemSep);
            }
            first = false;
            newline(b, st, depth + 1);
            quote(b, keyText(e.getKey()), st.ensureAscii);
            b.append(st.keySep);
            write(b, e.getValue(), st, depth + 1);
        }
        newline(b, st, depth);
        b.append('}');
    }

    private static String keyText(Object k) {
        if (k == null) {
            return "null";
        }
        if (k instanceof Boolean x) {
            return x ? "true" : "false";
        }
        if (k instanceof Double || k instanceof Float) {
            return Py.repr(((Number) k).doubleValue());
        }
        return String.valueOf(k);
    }

    /** Orders text by code point, as sorted keys are ordered. */
    public static int compareCodePoints(String a, String b) {
        int i = 0;
        int j = 0;
        while (i < a.length() && j < b.length()) {
            int x = a.codePointAt(i);
            int y = b.codePointAt(j);
            if (x != y) {
                return Integer.compare(x, y);
            }
            i += Character.charCount(x);
            j += Character.charCount(y);
        }
        return Integer.compare(a.length() - i, b.length() - j);
    }

    private static void writeList(StringBuilder b, Iterable<?> l, Style st, int depth) {
        b.append('[');
        boolean first = true;
        for (Object x : l) {
            if (!first) {
                b.append(st.itemSep);
            }
            first = false;
            newline(b, st, depth + 1);
            write(b, x, st, depth + 1);
        }
        if (first) {
            b.append(']');
            return;
        }
        newline(b, st, depth);
        b.append(']');
    }

    private static void quote(StringBuilder b, CharSequence s, boolean ascii) {
        b.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> b.append("\\\"");
                case '\\' -> b.append("\\\\");
                case '\n' -> b.append("\\n");
                case '\r' -> b.append("\\r");
                case '\t' -> b.append("\\t");
                case '\b' -> b.append("\\b");
                case '\f' -> b.append("\\f");
                default -> {
                    if (c < 0x20 || (ascii && c > 0x7e)) {
                        b.append(String.format("\\u%04x", (int) c));
                    } else {
                        b.append(c);
                    }
                }
            }
        }
        b.append('"');
    }

    // ------------------------------------------------------------------------- reading

    /** Parses JSON text into ordered maps, lists, {@code Long}/{@code BigInteger}, {@code Double}, text, booleans and null. */
    public static Object loads(String text) {
        Parser p = new Parser(text);
        p.ws();
        Object v = p.value();
        p.ws();
        if (p.pos < p.s.length()) {
            throw new JsonError("Extra data at position " + p.pos);
        }
        return v;
    }

    private static final class Parser {
        final String s;
        int pos;

        Parser(String s) {
            this.s = s;
        }

        void ws() {
            while (pos < s.length()) {
                char c = s.charAt(pos);
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') {
                    pos++;
                } else {
                    break;
                }
            }
        }

        JsonError fail(String what) {
            return new JsonError(what + " at position " + pos);
        }

        Object value() {
            if (pos >= s.length()) {
                throw fail("Expecting value");
            }
            char c = s.charAt(pos);
            switch (c) {
                case '{':
                    return object();
                case '[':
                    return array();
                case '"':
                    return string();
                case 't':
                    return word("true", Boolean.TRUE);
                case 'f':
                    return word("false", Boolean.FALSE);
                case 'n':
                    return word("null", null);
                case 'N':
                    return word("NaN", Double.NaN);
                case 'I':
                    return word("Infinity", Double.POSITIVE_INFINITY);
                default:
                    if (c == '-' && s.startsWith("-Infinity", pos)) {
                        pos += 9;
                        return Double.NEGATIVE_INFINITY;
                    }
                    return number();
            }
        }

        Object word(String w, Object v) {
            if (!s.startsWith(w, pos)) {
                throw fail("Expecting value");
            }
            pos += w.length();
            return v;
        }

        Object number() {
            int start = pos;
            if (pos < s.length() && s.charAt(pos) == '-') {
                pos++;
            }
            int digits = pos;
            while (pos < s.length() && Character.isDigit(s.charAt(pos))) {
                pos++;
            }
            if (pos == digits) {
                pos = start;
                throw fail("Expecting value");
            }
            boolean isFloat = false;
            if (pos + 1 < s.length() && s.charAt(pos) == '.' && Character.isDigit(s.charAt(pos + 1))) {
                isFloat = true;
                pos++;
                while (pos < s.length() && Character.isDigit(s.charAt(pos))) {
                    pos++;
                }
            }
            if (pos < s.length() && (s.charAt(pos) == 'e' || s.charAt(pos) == 'E')) {
                int save = pos;
                pos++;
                if (pos < s.length() && (s.charAt(pos) == '+' || s.charAt(pos) == '-')) {
                    pos++;
                }
                if (pos < s.length() && Character.isDigit(s.charAt(pos))) {
                    isFloat = true;
                    while (pos < s.length() && Character.isDigit(s.charAt(pos))) {
                        pos++;
                    }
                } else {
                    pos = save;
                }
            }
            String t = s.substring(start, pos);
            if (isFloat) {
                return Double.parseDouble(t);
            }
            if (t.length() <= 18) {
                return Long.parseLong(t);
            }
            BigInteger big = new BigInteger(t);
            return big.bitLength() < 64 ? (Object) big.longValue() : big;
        }

        String string() {
            pos++;
            StringBuilder b = new StringBuilder();
            while (true) {
                if (pos >= s.length()) {
                    throw fail("Unterminated string");
                }
                char c = s.charAt(pos++);
                if (c == '"') {
                    return b.toString();
                }
                if (c != '\\') {
                    b.append(c);
                    continue;
                }
                if (pos >= s.length()) {
                    throw fail("Unterminated string");
                }
                char e = s.charAt(pos++);
                switch (e) {
                    case '"' -> b.append('"');
                    case '\\' -> b.append('\\');
                    case '/' -> b.append('/');
                    case 'b' -> b.append('\b');
                    case 'f' -> b.append('\f');
                    case 'n' -> b.append('\n');
                    case 'r' -> b.append('\r');
                    case 't' -> b.append('\t');
                    case 'u' -> {
                        if (pos + 4 > s.length()) {
                            throw fail("Invalid \\u escape");
                        }
                        try {
                            b.append((char) Integer.parseInt(s.substring(pos, pos + 4), 16));
                        } catch (NumberFormatException x) {
                            throw fail("Invalid \\u escape");
                        }
                        pos += 4;
                    }
                    default -> throw fail("Invalid escape");
                }
            }
        }

        Map<String, Object> object() {
            pos++;
            Map<String, Object> m = new LinkedHashMap<>();
            ws();
            if (pos < s.length() && s.charAt(pos) == '}') {
                pos++;
                return m;
            }
            while (true) {
                ws();
                if (pos >= s.length() || s.charAt(pos) != '"') {
                    throw fail("Expecting property name enclosed in double quotes");
                }
                String k = string();
                ws();
                if (pos >= s.length() || s.charAt(pos) != ':') {
                    throw fail("Expecting ':' delimiter");
                }
                pos++;
                ws();
                m.put(k, value());
                ws();
                if (pos < s.length() && s.charAt(pos) == ',') {
                    pos++;
                    continue;
                }
                if (pos < s.length() && s.charAt(pos) == '}') {
                    pos++;
                    return m;
                }
                throw fail("Expecting ',' delimiter");
            }
        }

        List<Object> array() {
            pos++;
            List<Object> l = new ArrayList<>();
            ws();
            if (pos < s.length() && s.charAt(pos) == ']') {
                pos++;
                return l;
            }
            while (true) {
                ws();
                l.add(value());
                ws();
                if (pos < s.length() && s.charAt(pos) == ',') {
                    pos++;
                    continue;
                }
                if (pos < s.length() && s.charAt(pos) == ']') {
                    pos++;
                    return l;
                }
                throw fail("Expecting ',' delimiter");
            }
        }
    }
}
