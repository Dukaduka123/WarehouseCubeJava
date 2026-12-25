package com.warehousecube.engine;

import com.warehousecube.util.Py;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * CSV helpers of the engine: read an item list, write a loading plan.
 *
 * <p>The item format of the first version ({@code id,name,length,width,height,quantity,rotatable})
 * is read unchanged. Sizes are centimetres and weights kilograms here; the application has its
 * own importer with column mapping and unit conversion.
 */
public final class CsvIo {
    private CsvIo() {
    }

    public static final Set<String> TRUE_WORDS = Set.of("1", "y", "yes", "true", "t", "x", "on");
    public static final Set<String> FALSE_WORDS = Set.of("0", "n", "no", "false", "f", "", "off");

    public static final Map<String, List<String>> ALIASES;

    static {
        Map<String, List<String>> a = new LinkedHashMap<>();
        a.put("item_id", List.of("id", "item_id", "sku", "code", "item id", "item no", "item number", "part",
                "part number"));
        a.put("name", List.of("name", "product", "product name", "item", "item name", "title"));
        a.put("length", List.of("length", "length_cm", "l", "len", "length (cm)", "length_in", "length (in)", "depth"));
        a.put("width", List.of("width", "width_cm", "w", "width (cm)", "width_in", "width (in)"));
        a.put("height", List.of("height", "height_cm", "h", "height (cm)", "height_in", "height (in)"));
        a.put("weight", List.of("weight", "weight_kg", "kg", "mass", "weight (kg)", "weight_lb", "weight (lb)", "lb",
                "lbs", "unit weight", "weight per unit"));
        a.put("quantity", List.of("quantity", "qty", "count", "available", "units", "pieces", "pcs"));
        a.put("rotatable", List.of("rotatable", "can_rotate", "rotate"));
        a.put("stackable", List.of("stackable", "can_stack", "stack"));
        a.put("priority", List.of("priority", "prio", "loading priority"));
        a.put("rotation", List.of("rotation", "orientation", "rotation rule"));
        a.put("freight_type", List.of("type", "freight_type", "freight type", "shape", "category"));
        a.put("fragile", List.of("fragile"));
        a.put("max_stack", List.of("max_stack", "max stack", "stack height", "max stacking height", "max tiers",
                "stack limit"));
        a.put("max_load", List.of("max_load", "max load", "max supported weight", "max_load_kg", "top load",
                "load bearing"));
        a.put("stop", List.of("stop", "delivery stop", "delivery_stop", "drop", "stop number"));
        a.put("destination", List.of("destination", "dest", "consignee", "ship to"));
        ALIASES = Collections.unmodifiableMap(a);
    }

    /** The file could not be used. {@code errors} lists every problem as {row, field, message}. */
    public static final class CsvError extends IllegalArgumentException {
        private static final long serialVersionUID = 1L;

        public final transient List<Map<String, Object>> errors;

        public CsvError(List<Map<String, Object>> errors) {
            super(summary(errors));
            this.errors = errors;
        }

        private static String summary(List<Map<String, Object>> errors) {
            Map<String, Object> first = errors.get(0);
            String where = Py.truthy(first.get("row")) ? "row " + Py.str(first.get("row")) + ", " : "";
            String more = errors.size() > 1 ? " (and " + (errors.size() - 1) + " more)" : "";
            return where + first.get("field") + ": " + first.get("message") + more;
        }
    }

    /** The text is not a table that can be read: a line break inside a field that is not quoted, or a field too long. */
    public static final class FormatError extends RuntimeException {
        private static final long serialVersionUID = 1L;

        public FormatError(String message) {
            super(message);
        }
    }

    /** Long freight: the longest side is at least 150 cm and three times the next. */
    public static boolean guessLong(double length, double width, double height) {
        double[] d = {length, width, height};
        java.util.Arrays.sort(d);
        return d[2] >= 150 && d[2] >= 3 * d[1];
    }

    // ------------------------------------------------------------------ text
    static boolean isSpace(int c) {
        return (c >= 0x09 && c <= 0x0D) || (c >= 0x1C && c <= 0x20) || c == 0x85 || c == 0xA0 || c == 0x1680
                || (c >= 0x2000 && c <= 0x200A) || c == 0x2028 || c == 0x2029 || c == 0x202F || c == 0x205F
                || c == 0x3000;
    }

    /** The text without the white space at its ends. */
    static String strip(String s) {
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

    static String lower(String s) {
        return s.toLowerCase(Locale.ROOT);
    }

    private static boolean printable(int c) {
        switch (Character.getType(c)) {
            case Character.CONTROL:
            case Character.FORMAT:
            case Character.SURROGATE:
            case Character.PRIVATE_USE:
            case Character.UNASSIGNED:
            case Character.LINE_SEPARATOR:
            case Character.PARAGRAPH_SEPARATOR:
                return false;
            case Character.SPACE_SEPARATOR:
                return c == ' ';
            default:
                return true;
        }
    }

    /** A text in quotes, the way messages show it: characters that cannot be seen are written as escapes. */
    static String quoted(String s) {
        char q = s.indexOf('\'') >= 0 && s.indexOf('"') < 0 ? '"' : '\'';
        StringBuilder b = new StringBuilder().append(q);
        for (int i = 0; i < s.length(); ) {
            int c = s.codePointAt(i);
            i += Character.charCount(c);
            if (c == q || c == '\\') {
                b.append('\\').appendCodePoint(c);
            } else if (c == '\t') {
                b.append("\\t");
            } else if (c == '\n') {
                b.append("\\n");
            } else if (c == '\r') {
                b.append("\\r");
            } else if (c < ' ' || c == 0x7F) {
                b.append(String.format(Locale.ROOT, "\\x%02x", c));
            } else if (c < 0x7F || printable(c)) {
                b.appendCodePoint(c);
            } else if (c <= 0xFF) {
                b.append(String.format(Locale.ROOT, "\\x%02x", c));
            } else if (c <= 0xFFFF) {
                b.append(String.format(Locale.ROOT, "\\u%04x", c));
            } else {
                b.append(String.format(Locale.ROOT, "\\U%08x", c));
            }
        }
        return b.append(q).toString();
    }

    private static String quotedList(Iterable<String> values) {
        List<String> parts = new ArrayList<>();
        for (String v : values) {
            parts.add(quoted(v));
        }
        return "[" + String.join(", ", parts) + "]";
    }

    // ------------------------------------------------------------------ numbers and flags
    private static NumberFormatException notAFloat(String s) {
        return new NumberFormatException("could not convert string to float: " + quoted(s));
    }

    /** The number a text spells in plain decimal notation ({@code 12}, {@code -1.5}, {@code 2e3}, {@code 1_000}). */
    static double toFloat(String s) {
        StringBuilder ascii = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); ) {
            int c = s.codePointAt(i);
            i += Character.charCount(c);
            if (c < 0x80) {
                ascii.append((char) c);
            } else if (Character.getType(c) == Character.DECIMAL_DIGIT_NUMBER) {
                ascii.append((char) ('0' + Character.digit(c, 10)));
            } else {
                throw notAFloat(s);
            }
        }
        // a single underscore may stand between two digits
        StringBuilder plain = new StringBuilder(ascii.length());
        char prev = '\0';
        for (int i = 0; i < ascii.length(); i++) {
            char c = ascii.charAt(i);
            if (c == '_') {
                if (!(prev >= '0' && prev <= '9')) {
                    throw notAFloat(s);
                }
            } else {
                plain.append(c);
                if (prev == '_' && !(c >= '0' && c <= '9')) {
                    throw notAFloat(s);
                }
            }
            prev = c;
        }
        if (prev == '_') {
            throw notAFloat(s);
        }
        String t = plain.toString();
        int i = 0;
        int n = t.length();
        boolean negative = false;
        if (i < n && (t.charAt(i) == '+' || t.charAt(i) == '-')) {
            negative = t.charAt(i) == '-';
            i++;
        }
        String word = t.substring(i).toLowerCase(Locale.ROOT);
        if (word.equals("inf") || word.equals("infinity")) {
            return negative ? Double.NEGATIVE_INFINITY : Double.POSITIVE_INFINITY;
        }
        if (word.equals("nan")) {
            return Double.NaN;
        }
        int digits = 0;
        while (i < n && Character.isDigit(t.charAt(i))) {
            i++;
            digits++;
        }
        if (i < n && t.charAt(i) == '.') {
            i++;
            while (i < n && Character.isDigit(t.charAt(i))) {
                i++;
                digits++;
            }
        }
        if (digits == 0) {
            throw notAFloat(s);
        }
        if (i < n && (t.charAt(i) == 'e' || t.charAt(i) == 'E')) {
            i++;
            if (i < n && (t.charAt(i) == '+' || t.charAt(i) == '-')) {
                i++;
            }
            int exp = 0;
            while (i < n && Character.isDigit(t.charAt(i))) {
                i++;
                exp++;
            }
            if (exp == 0) {
                throw notAFloat(s);
            }
        }
        if (i != n) {
            throw notAFloat(s);
        }
        return Double.parseDouble(t);
    }

    /** '1.5', '1,5' and '1 234,5' all work. Throws {@link NumberFormatException} otherwise. */
    public static double parseNumber(String text) {
        String s = strip(text).replace(" ", "").replace("\u00a0", "");
        if (s.contains(",") && s.contains(".")) {
            // the last separator is the decimal mark
            if (s.lastIndexOf(',') > s.lastIndexOf('.')) {
                s = s.replace(".", "").replace(",", ".");
            } else {
                s = s.replace(",", "");
            }
        } else if (s.contains(",")) {
            s = s.replace(",", ".");
        }
        double v = toFloat(s);
        if (v != v || v == Double.POSITIVE_INFINITY || v == Double.NEGATIVE_INFINITY) {
            throw new NumberFormatException("not a finite number");
        }
        return v;
    }

    public static boolean parseBool(String text, boolean otherwise) {
        String s = lower(strip(text));
        if (s.isEmpty()) {
            return otherwise;
        }
        if (TRUE_WORDS.contains(s)) {
            return true;
        }
        if (FALSE_WORDS.contains(s)) {
            return false;
        }
        throw new IllegalArgumentException("expected yes or no");
    }

    // ------------------------------------------------------------------ the format of a table
    /** How a table is written: what separates fields and what encloses them. */
    private record Dialect(int delimiter, int quotechar, boolean doublequote, boolean skipinitialspace) {
        static final Dialect EXCEL = new Dialect(',', '"', true, false);
    }

    private static final String WORD = "\\p{L}\\p{N}_";
    private static final int SCAN = Pattern.DOTALL | Pattern.MULTILINE | Pattern.UNIX_LINES;
    private static final String DELIM = "(?<delim>[^" + WORD + "\\n\"'])";
    private static final String SPACE = "(?<space> ?)";
    private static final String QUOTE = "(?<quote>[\"'])";
    /** Text between two identical quotes, with the same character before and after: ,"...", then at an end of a line. */
    private static final Pattern[] QUOTED = {
        Pattern.compile(DELIM + SPACE + QUOTE + ".*?\\k<quote>\\k<delim>", SCAN),
        Pattern.compile("(?:^|\\n)" + QUOTE + ".*?\\k<quote>" + DELIM + SPACE, SCAN),
        Pattern.compile(DELIM + SPACE + QUOTE + ".*?\\k<quote>(?:$|\\n)", SCAN),
        Pattern.compile("(?:^|\\n)" + QUOTE + ".*?\\k<quote>(?:$|\\n)", SCAN)};
    private static final String ALLOWED = ",;\t";
    private static final int[] PREFERRED = {',', '\t', ';', ' ', ':'};

    private static <K> K mostFrequent(Map<K, Integer> counts) {
        K best = null;
        int most = 0;
        for (Map.Entry<K, Integer> e : counts.entrySet()) {
            if (best == null || e.getValue() > most) {
                best = e.getKey();
                most = e.getValue();
            }
        }
        return best;
    }

    private static int count(String line, String what) {
        int n = 0;
        for (int at = line.indexOf(what); at >= 0; at = line.indexOf(what, at + what.length())) {
            n++;
        }
        return n;
    }

    private static boolean spaceAfterEvery(String firstLine, int delim) {
        String d = new String(Character.toChars(delim));
        return count(firstLine, d) == count(firstLine, d + " ");
    }

    /**
     * Works out the format of a table from its first part. Looks for text enclosed between two
     * identical quotes which are preceded and followed by the same character (the probable
     * separator); the quote with the most wins, same with the separator. Without quoted text, the
     * separator is the character that occurs the same number of times on (nearly) every line.
     * Null when no separator can be determined.
     */
    private static Dialect sniff(String sample) {
        String quotechar = "";
        boolean doublequote = false;
        String delimiter = null;
        boolean skipinitialspace = false;

        Pattern used = null;
        List<String[]> matches = new ArrayList<>();
        for (int k = 0; k < QUOTED.length; k++) {
            Matcher m = QUOTED[k].matcher(sample);
            while (m.find()) {
                matches.add(new String[] {m.group("quote"), k < 3 ? m.group("delim") : null,
                    k < 3 ? m.group("space") : null});
            }
            if (!matches.isEmpty()) {
                used = QUOTED[k];
                break;
            }
        }
        if (used != null) {
            Map<String, Integer> quotes = new LinkedHashMap<>();
            Map<String, Integer> delims = new LinkedHashMap<>();
            int spaces = 0;
            for (String[] m : matches) {
                String key = m[0];
                if (!key.isEmpty()) {
                    quotes.merge(key, 1, Integer::sum);
                }
                if (m[1] == null) {
                    continue;
                }
                key = m[1];
                if (!key.isEmpty() && ALLOWED.contains(key)) {
                    delims.merge(key, 1, Integer::sum);
                }
                if (!m[2].isEmpty()) {
                    spaces++;
                }
            }
            quotechar = mostFrequent(quotes);
            String delim;
            if (!delims.isEmpty()) {
                delim = mostFrequent(delims);
                skipinitialspace = delims.get(delim) == spaces;
                if (delim.equals("\n")) {       // most likely a file with a single column
                    delim = "";
                }
            } else {
                // there is no separator: it is a single column of quoted data
                delim = "";
                skipinitialspace = false;
            }
            // an extra quote between separators means quotes are written twice inside quoted text
            String d = delim.isEmpty() ? "" : String.format(Locale.ROOT, "\\x{%x}", delim.codePointAt(0));
            String q = String.format(Locale.ROOT, "\\x{%x}", quotechar.codePointAt(0));
            Pattern twice = Pattern.compile("((" + d + ")|^)[^" + WORD + "]*" + q + "[^" + d + "\\n]*" + q + "[^" + d
                    + "\\n]*" + q + "[^" + WORD + "]*((" + d + ")|$)", Pattern.MULTILINE | Pattern.UNIX_LINES);
            doublequote = twice.matcher(sample).find();
            delimiter = delim;
        }
        if (delimiter == null || delimiter.isEmpty()) {
            Object[] guess = guessDelimiter(sample);
            delimiter = (String) guess[0];
            skipinitialspace = (Boolean) guess[1];
        }
        if (delimiter.isEmpty()) {
            return null;
        }
        return new Dialect(delimiter.codePointAt(0), quotechar.isEmpty() ? '"' : quotechar.codePointAt(0), doublequote,
                skipinitialspace);
    }

    /**
     * The separator should occur the same number of times on each row. Because of malformed data
     * it may not, so small variations are allowed: for every character, how often it occurs on
     * each line is tabulated, the most common count is its expected count, and the character
     * that best meets its expectation is the separator. The data is looked at ten lines at a time.
     */
    private static Object[] guessDelimiter(String sample) {
        List<String> data = new ArrayList<>();
        for (String line : sample.split("\n", -1)) {
            if (!line.isEmpty()) {
                data.add(line);
            }
        }
        int chunkLength = Math.min(10, data.size());
        int iteration = 0;
        Map<Integer, Map<Integer, Integer>> charFrequency = new LinkedHashMap<>();
        Map<Integer, int[]> modes = new LinkedHashMap<>();
        Map<Integer, int[]> delims = new LinkedHashMap<>();
        int start = 0;
        int end = chunkLength;
        while (start < data.size()) {
            iteration++;
            for (String line : data.subList(start, Math.min(end, data.size()))) {
                for (int c = 0; c < 127; c++) {
                    Map<Integer, Integer> metaFrequency = charFrequency.computeIfAbsent(c, k -> new LinkedHashMap<>());
                    // must count even if frequency is 0
                    int freq = 0;
                    for (int i = 0; i < line.length(); i++) {
                        if (line.charAt(i) == c) {
                            freq++;
                        }
                    }
                    metaFrequency.merge(freq, 1, Integer::sum);
                }
            }
            for (Map.Entry<Integer, Map<Integer, Integer>> e : charFrequency.entrySet()) {
                Map<Integer, Integer> items = e.getValue();
                if (items.size() == 1 && items.containsKey(0)) {
                    continue;
                }
                // the most common count, less how often any other count was seen
                Integer mode = mostFrequent(items);
                int others = 0;
                for (Map.Entry<Integer, Integer> item : items.entrySet()) {
                    if (!item.getKey().equals(mode)) {
                        others += item.getValue();
                    }
                }
                modes.put(e.getKey(), new int[] {mode, items.get(mode) - others});
            }
            // the possible separators
            double total = Math.min(chunkLength * iteration, data.size());
            // (rows of consistent data) / (number of rows) = 100%
            double consistency = 1.0;
            // minimum consistency threshold
            double threshold = 0.9;
            while (delims.isEmpty() && consistency >= threshold) {
                for (Map.Entry<Integer, int[]> e : modes.entrySet()) {
                    int[] v = e.getValue();
                    if (v[0] > 0 && v[1] > 0) {
                        if (v[1] / total >= consistency && ALLOWED.indexOf(e.getKey()) >= 0) {
                            delims.put(e.getKey(), v);
                        }
                    }
                }
                consistency -= 0.01;
            }
            if (delims.size() == 1) {
                int delim = delims.keySet().iterator().next();
                return new Object[] {new String(Character.toChars(delim)), spaceAfterEvery(data.get(0), delim)};
            }
            // look at the next lines as well
            start = end;
            end += chunkLength;
        }
        if (delims.isEmpty()) {
            return new Object[] {"", false};
        }
        // if there is more than one, fall back to a list of preferred separators
        if (delims.size() > 1) {
            for (int d : PREFERRED) {
                if (delims.containsKey(d)) {
                    return new Object[] {new String(Character.toChars(d)), spaceAfterEvery(data.get(0), d)};
                }
            }
        }
        // nothing else indicates a preference: the character that dominates
        int delim = -1;
        int[] top = null;
        for (Map.Entry<Integer, int[]> e : delims.entrySet()) {
            int[] v = e.getValue();
            if (top == null || v[0] > top[0] || (v[0] == top[0] && (v[1] > top[1]
                    || (v[1] == top[1] && e.getKey() > delim)))) {
                top = v;
                delim = e.getKey();
            }
        }
        return new Object[] {new String(Character.toChars(delim)), spaceAfterEvery(data.get(0), delim)};
    }

    // ------------------------------------------------------------------ reading a table
    private static final int FIELD_LIMIT = 131072;
    private static final int EOL = -2;

    private enum State {
        START_RECORD, START_FIELD, IN_FIELD, IN_QUOTED_FIELD, QUOTE_IN_QUOTED_FIELD, EAT_CRNL
    }

    /** Reads the rows of a table, one at a time. Quoted fields may run over several lines. */
    private static final class Reader {
        private final List<String> lines = new ArrayList<>();
        private final Dialect dialect;
        private int next;
        private State state = State.START_RECORD;
        private List<String> fields;
        private final StringBuilder field = new StringBuilder();
        private int fieldLen;

        Reader(String text, Dialect dialect) {
            this.dialect = dialect;
            int from = 0;
            while (from < text.length()) {
                int nl = text.indexOf('\n', from);
                int to = nl < 0 ? text.length() : nl + 1;
                lines.add(text.substring(from, to));
                from = to;
            }
        }

        private void saveField() {
            fields.add(field.toString());
            field.setLength(0);
            fieldLen = 0;
        }

        private void addChar(int c) {
            if (fieldLen >= FIELD_LIMIT) {
                throw new FormatError("field larger than field limit (" + FIELD_LIMIT + ")");
            }
            field.appendCodePoint(c);
            fieldLen++;
        }

        private void process(int c) {
            switch (state) {
                case START_RECORD:
                    // start of record
                    if (c == EOL) {
                        // empty line: an empty row
                        break;
                    } else if (c == '\n' || c == '\r') {
                        state = State.EAT_CRNL;
                        break;
                    }
                    // normal character: handle as the start of a field
                    state = State.START_FIELD;
                    // fall through
                case START_FIELD:
                    // expecting field
                    if (c == '\n' || c == '\r' || c == EOL) {
                        // save empty field
                        saveField();
                        state = c == EOL ? State.START_RECORD : State.EAT_CRNL;
                    } else if (c == dialect.quotechar()) {
                        // start quoted field
                        state = State.IN_QUOTED_FIELD;
                    } else if (c == ' ' && dialect.skipinitialspace()) {
                        // ignore spaces at start of field
                        break;
                    } else if (c == dialect.delimiter()) {
                        // save empty field
                        saveField();
                    } else {
                        // begin new unquoted field
                        addChar(c);
                        state = State.IN_FIELD;
                    }
                    break;
                case IN_FIELD:
                    // in unquoted field
                    if (c == '\n' || c == '\r' || c == EOL) {
                        // end of line
                        saveField();
                        state = c == EOL ? State.START_RECORD : State.EAT_CRNL;
                    } else if (c == dialect.delimiter()) {
                        // save field, wait for new field
                        saveField();
                        state = State.START_FIELD;
                    } else {
                        // normal character: save in field
                        addChar(c);
                    }
                    break;
                case IN_QUOTED_FIELD:
                    // in quoted field
                    if (c == EOL) {
                        break;
                    } else if (c == dialect.quotechar()) {
                        if (dialect.doublequote()) {
                            // a quote is written as two quotes
                            state = State.QUOTE_IN_QUOTED_FIELD;
                        } else {
                            // end of quote part of field
                            state = State.IN_FIELD;
                        }
                    } else {
                        // normal character: save in field
                        addChar(c);
                    }
                    break;
                case QUOTE_IN_QUOTED_FIELD:
                    // seen a quote in a quoted field
                    if (c == dialect.quotechar()) {
                        // two quotes are one quote
                        addChar(c);
                        state = State.IN_QUOTED_FIELD;
                    } else if (c == dialect.delimiter()) {
                        // save field, wait for new field
                        saveField();
                        state = State.START_FIELD;
                    } else if (c == '\n' || c == '\r' || c == EOL) {
                        // end of line
                        saveField();
                        state = c == EOL ? State.START_RECORD : State.EAT_CRNL;
                    } else {
                        addChar(c);
                        state = State.IN_FIELD;
                    }
                    break;
                case EAT_CRNL:
                    if (c == '\n' || c == '\r') {
                        break;
                    } else if (c == EOL) {
                        state = State.START_RECORD;
                    } else {
                        throw new FormatError("new-line character seen in unquoted field - do you need to open the "
                                + "file in universal-newline mode?");
                    }
                    break;
                default:
                    throw new IllegalStateException();
            }
        }

        /** The next row; null when there are no more. */
        List<String> nextRow() {
            fields = new ArrayList<>();
            field.setLength(0);
            fieldLen = 0;
            state = State.START_RECORD;
            do {
                if (next >= lines.size()) {
                    // end of input
                    if (fieldLen != 0 || state == State.IN_QUOTED_FIELD) {
                        saveField();
                        break;
                    }
                    return null;
                }
                String line = lines.get(next++);
                for (int i = 0; i < line.length(); ) {
                    int c = line.codePointAt(i);
                    i += Character.charCount(c);
                    process(c);
                }
                process(EOL);
            } while (state != State.START_RECORD);
            return fields;
        }
    }

    /** One data row: its number as a spreadsheet shows it, and its cells by column name. */
    private static final class Row {
        final long rowNo;
        final Map<String, String> cells;
        final Map<String, String> mapping;
        final List<Map<String, Object>> errors;

        Row(long rowNo, Map<String, String> cells, Map<String, String> mapping, List<Map<String, Object>> errors) {
            this.rowNo = rowNo;
            this.cells = cells;
            this.mapping = mapping;
            this.errors = errors;
        }

        void error(String field, String message) {
            errors.add(Py.dict("row", rowNo, "field", field, "message", message));
        }

        String get(String key) {
            return get(key, "");
        }

        String get(String key, String otherwise) {
            String c = mapping.get(key);
            String v = c != null && !c.isEmpty() ? cells.get(c) : null;
            return v != null && !strip(v).isEmpty() ? strip(v) : otherwise;
        }

        double number(String key, Double otherwise, boolean positive, Double minimum) {
            String raw = get(key);
            if (raw.isEmpty()) {
                if (otherwise == null) {
                    error(key, "is missing");
                    return 0.0;
                }
                return otherwise;
            }
            double v;
            try {
                v = parseNumber(raw);
            } catch (NumberFormatException e) {
                error(key, "'" + raw + "' is not a number");
                return 0.0;
            }
            if (positive && v <= 0) {
                error(key, "must be greater than 0");
            }
            if (minimum != null && v < minimum) {
                error(key, "cannot be less than " + Py.general(minimum));
            }
            return v;
        }

        boolean flag(String key, boolean otherwise) {
            try {
                return parseBool(get(key), otherwise);
            } catch (IllegalArgumentException e) {
                error(key, "'" + get(key) + "' is not yes or no");
                return otherwise;
            }
        }

        int whole(String key, int otherwise, Integer minimum) {
            double v = number(key, (double) otherwise, false, minimum == null ? null : (double) minimum);
            if (v != (v < 0 ? Math.ceil(v) : Math.floor(v))) {
                error(key, "must be a whole number");
            }
            return (int) v;
        }
    }

    /** The items of a table given as text: a header line, then one item per line. */
    public static List<ItemType> readItemsText(String text) {
        String sample = text.substring(0, text.offsetByCodePoints(0, Math.min(4096, text.codePointCount(0, text.length()))));
        Dialect dialect = sniff(sample);
        if (dialect == null) {
            dialect = Dialect.EXCEL;
        }
        Reader reader = new Reader(text, dialect);
        List<String> fieldnames = reader.nextRow();
        Map<String, String> cols = new LinkedHashMap<>();
        if (fieldnames != null) {
            for (String c : fieldnames) {
                if (!c.isEmpty()) {
                    cols.put(lower(strip(c)), c);
                }
            }
        }

        Map<String, String> mapping = new LinkedHashMap<>();
        for (Map.Entry<String, List<String>> e : ALIASES.entrySet()) {
            String found = null;
            for (String alias : e.getValue()) {
                if (cols.containsKey(alias)) {
                    found = cols.get(alias);
                    break;
                }
            }
            mapping.put(e.getKey(), found);
        }
        List<Map<String, Object>> errors = new ArrayList<>();
        for (String required : List.of("length", "width", "height")) {
            if (mapping.get(required) == null) {
                errors.add(Py.dict("row", null, "field", required,
                        "message", "the file has no '" + required + "' column. Found: " + quotedList(cols.keySet())));
            }
        }
        if (!errors.isEmpty()) {
            throw new CsvError(errors);
        }

        List<ItemType> items = new ArrayList<>();
        // row 1 is the header, so the first data row is row 2 (as a spreadsheet shows it)
        long rowNo = 1;
        while (true) {
            List<String> cells = reader.nextRow();
            // lines with nothing on them are not rows
            while (cells != null && cells.isEmpty()) {
                cells = reader.nextRow();
            }
            if (cells == null) {
                break;
            }
            rowNo++;
            Map<String, String> byName = new LinkedHashMap<>();
            for (int k = 0; k < fieldnames.size(); k++) {
                byName.put(fieldnames.get(k), k < cells.size() ? cells.get(k) : null);
            }
            boolean blank = true;
            for (String v : byName.values()) {
                if (v != null && !strip(v).isEmpty()) {
                    blank = false;
                    break;
                }
            }
            if (blank) {
                continue;
            }
            Row row = new Row(rowNo, byName, mapping, errors);

            String itemId = row.get("item_id", "ITEM" + (rowNo - 1));
            double length = row.number("length", null, true, null);
            double width = row.number("width", null, true, null);
            double height = row.number("height", null, true, null);
            String ftype = lower(row.get("freight_type"));
            if (ftype.equals("box") || ftype.isEmpty()) {
                ftype = guessLong(length, width, height) ? "long" : "carton";
            } else if (ftype.equals("roll")) {
                ftype = "irregular";
            } else if (!Models.FREIGHT_TYPES.contains(ftype)) {
                row.error("freight_type", "'" + ftype + "' is not one of " + String.join(", ", Models.FREIGHT_TYPES));
                ftype = "carton";
            }
            String rotation = lower(row.get("rotation"));
            if (rotation.isEmpty()) {
                rotation = null;
            }
            if (rotation != null && !Models.ROTATIONS.contains(rotation)) {
                row.error("rotation", "'" + rotation + "' is not one of " + String.join(", ", Models.ROTATIONS));
                rotation = null;
            }
            String maxStack = row.get("max_stack");
            String maxLoad = row.get("max_load");
            String stop = row.get("stop");
            ItemType it = new ItemType(itemId, row.get("name", itemId), length, width, height);
            it.weight = row.number("weight", 0.0, false, 0.0);
            it.quantity = row.whole("quantity", 1, 0);
            it.rotatable = row.flag("rotatable", true);
            it.stackable = row.flag("stackable", true);
            it.priority = row.whole("priority", 0, null);
            it.rotation = rotation;
            it.freightType = ftype;
            it.fragile = row.flag("fragile", false);
            it.maxStack = !maxStack.isEmpty() ? (Integer) row.whole("max_stack", 0, 1) : null;
            it.maxLoad = !maxLoad.isEmpty() ? (Double) row.number("max_load", null, false, 0.0) : null;
            it.stop = !stop.isEmpty() ? (Integer) row.whole("stop", 0, 1) : null;
            it.destination = row.get("destination");
            items.add(it);
        }
        if (!errors.isEmpty()) {
            throw new CsvError(errors);
        }
        return items;
    }

    /** The items of a CSV file (UTF-8, with or without a byte order mark). */
    public static List<ItemType> readItemsCsv(String path) {
        String text;
        try {
            byte[] bytes = Files.readAllBytes(Paths.get(path));
            text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        if (text.startsWith("\ufeff")) {
            text = text.substring(1);
        }
        return readItemsText(text);
    }

    // ------------------------------------------------------------------ writing a plan
    public static final List<String> PLAN_COLUMNS = List.of("step", "item_id", "name", "unit", "from_front_cm",
            "from_left_cm", "height_above_floor_cm", "length_cm", "width_cm", "height_cm", "turned",
            // added in the second version
            "weight_kg", "stop", "rests_on_steps", "support_share", "path_from_doors", "instruction");

    /** The rows of a plan file: one per step, then one per freight line that was left behind. */
    public static List<List<Object>> planRows(PackResult result) {
        List<List<Object>> rows = new ArrayList<>();
        for (Placement p : result.placements) {
            List<String> on = new ArrayList<>();
            for (int s : p.on) {
                on.add(Integer.toString(s));
            }
            rows.add(Py.listOf((long) p.step, p.item.itemId, p.item.name, (long) p.unit,
                    Py.round(p.x, 1), Py.round(p.y, 1), Py.round(p.z, 1),
                    Py.round(p.l, 2), Py.round(p.w, 2), Py.round(p.h, 2), p.rotated() ? "yes" : "no",
                    p.item.weight, p.item.stop == null ? (Object) "" : (Object) (long) p.item.stop,
                    String.join(" ", on), Analysis.percent(p.support), p.access,
                    Instructions.describe(p, result.truck, result.placements).replace("\n", " ")));
        }
        for (PackResult.Left left : result.unplaced) {
            List<Object> row = Py.listOf("NOT LOADED", left.item().itemId, left.item().name, (long) left.count());
            for (int k = 4; k < PLAN_COLUMNS.size(); k++) {
                row.add("");
            }
            rows.add(row);
        }
        return rows;
    }

    private static void writeRow(StringBuilder out, List<?> row) {
        int start = out.length();
        boolean firstField = true;
        for (Object value : row) {
            String text = value == null ? "" : value instanceof String s ? s : Py.str(value);
            boolean quote = false;
            StringBuilder cell = new StringBuilder();
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                if (c == ',' || c == '"' || c == '\r' || c == '\n') {
                    if (c == '"') {
                        cell.append('"');
                    }
                    quote = true;
                }
                cell.append(c);
            }
            if (!firstField) {
                out.append(',');
            }
            firstField = false;
            if (quote) {
                out.append('"').append(cell).append('"');
            } else {
                out.append(cell);
            }
        }
        if (row.size() > 0 && out.length() == start) {
            out.append("\"\"");         // a row of one empty field is written in quotes
        }
        out.append("\r\n");
    }

    /** The plan file as text: a header row, then {@link #planRows}. */
    public static String planText(PackResult result) {
        StringBuilder out = new StringBuilder();
        writeRow(out, PLAN_COLUMNS);
        for (List<Object> row : planRows(result)) {
            writeRow(out, row);
        }
        return out.toString();
    }

    /** Writes the plan as a CSV file (UTF-8). */
    public static void writePlanCsv(PackResult result, String path) {
        try {
            Files.write(Paths.get(path), planText(result).getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
