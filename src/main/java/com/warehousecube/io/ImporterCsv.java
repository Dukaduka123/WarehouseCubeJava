package com.warehousecube.io;

import com.warehousecube.engine.CsvIo;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Text tables (CSV and similar): finding the encoding, working out what separates the fields,
 * and reading the rows.
 */
final class ImporterCsv {
    private ImporterCsv() {
    }

    // ------------------------------------------------------------------ bytes to text
    private static String strict(byte[] data, int from, Charset charset) {
        try {
            return charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(data, from, data.length - from)).toString();
        } catch (CharacterCodingException e) {
            return null;
        }
    }

    /** Windows-1252 for the bytes 0x80 to 0x9F; five of them stand for no character (0 here). */
    private static final String CP1252_HIGH =
            "\u20ac\0\u201a\u0192\u201e\u2026\u2020\u2021\u02c6\u2030\u0160\u2039\u0152\0\u017d\0"
            + "\0\u2018\u2019\u201c\u201d\u2022\u2013\u2014\u02dc\u2122\u0161\u203a\u0153\0\u017e\u0178";

    private static String windows1252(byte[] data) {
        StringBuilder b = new StringBuilder(data.length);
        for (byte x : data) {
            int c = x & 0xFF;
            if (c >= 0x80 && c <= 0x9F) {
                char mapped = CP1252_HIGH.charAt(c - 0x80);
                if (mapped == 0) {
                    return null;
                }
                b.append(mapped);
            } else {
                b.append((char) c);
            }
        }
        return b.toString();
    }

    /**
     * The text of a file: UTF-8 (a byte order mark is dropped), else UTF-16 (by its byte order
     * mark, little-endian without one), else Windows-1252. Null when it is none of them.
     */
    static String decode(byte[] data) {
        boolean bom = data.length >= 3 && (data[0] & 0xFF) == 0xEF && (data[1] & 0xFF) == 0xBB && (data[2] & 0xFF) == 0xBF;
        String text = strict(data, bom ? 3 : 0, StandardCharsets.UTF_8);
        if (text != null) {
            return text;
        }
        if (data.length >= 2 && (data[0] & 0xFF) == 0xFF && (data[1] & 0xFF) == 0xFE) {
            text = strict(data, 2, StandardCharsets.UTF_16LE);
        } else if (data.length >= 2 && (data[0] & 0xFF) == 0xFE && (data[1] & 0xFF) == 0xFF) {
            text = strict(data, 2, StandardCharsets.UTF_16BE);
        } else {
            text = strict(data, 0, StandardCharsets.UTF_16LE);
        }
        if (text != null) {
            return text;
        }
        return windows1252(data);
    }

    // ------------------------------------------------------------------ the format of a table
    /** How a table is written: what separates fields and what encloses them. */
    record Dialect(int delimiter, int quotechar, boolean doublequote, boolean skipinitialspace) {
        static final Dialect EXCEL = new Dialect(',', '"', true, false);
    }

    private static final String WORD = ImporterText.WORD;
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
     * Only the characters of {@code allowed} can be the separator. Null when none can be determined.
     */
    static Dialect sniff(String sample, String allowed) {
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
                if (!key.isEmpty() && allowed.contains(key)) {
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
            Object[] guess = guessDelimiter(sample, allowed);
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
    private static Object[] guessDelimiter(String sample, String allowed) {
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
                        if (v[1] / total >= consistency && allowed.indexOf(e.getKey()) >= 0) {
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
    static final class Reader {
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
                throw new CsvIo.FormatError("field larger than field limit (" + FIELD_LIMIT + ")");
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
                        throw new CsvIo.FormatError("new-line character seen in unquoted field - do you need to open the "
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
}
