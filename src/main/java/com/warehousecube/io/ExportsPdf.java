package com.warehousecube.io;

import com.lowagie.text.Document;
import com.lowagie.text.DocumentException;
import com.lowagie.text.Image;
import com.lowagie.text.Rectangle;
import com.lowagie.text.pdf.BaseFont;
import com.lowagie.text.pdf.PdfContentByte;
import com.lowagie.text.pdf.PdfWriter;
import com.warehousecube.core.Values;
import com.warehousecube.util.Py;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.zip.CRC32;

/**
 * The loading report as a PDF. The pages are laid out here, line by line and row by row, so that
 * a report has the same lines, the same rows on every page and the same number of pages wherever
 * it is made: text is measured with the widths of the built-in Helvetica fonts, lines break at
 * the last word that fits (the spaces of a line may shrink by a twentieth), a word wider than its
 * column is cut, tables break between rows and repeat their header, and a block that does not fit
 * the rest of a page moves to the next.
 */
final class ExportsPdf {
    private ExportsPdf() {
    }

    // ------------------------------------------------------------------- fonts and widths
    static final int HELVETICA = 0;
    static final int BOLD = 1;
    static final int SYMBOL = 2;
    static final int DINGBATS = 3;
    private static final String[] FONT_NAMES = {"Helvetica", "Helvetica-Bold", "Symbol", "ZapfDingbats"};
    private static final int[][] WIDTHS = new int[4][];
    /** For every font: the code of each character it can write. */
    private static final List<Map<Integer, Integer>> CODES = new ArrayList<>();

    static {
        Map<String, Map<Integer, Integer>> encodings = new HashMap<>();
        String[] encodingOf = new String[4];
        try (InputStream in = ExportsPdf.class.getResourceAsStream("pdf-metrics.txt")) {
            if (in == null) {
                throw new IllegalStateException("pdf-metrics.txt is missing");
            }
            BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.US_ASCII));
            int font = -1;
            String line;
            String encoding = null;
            while ((line = reader.readLine()) != null) {
                if (line.startsWith("#") || line.isEmpty()) {
                    continue;
                }
                String[] parts = line.split(" ");
                if (parts[0].equals("font")) {
                    font = List.of(FONT_NAMES).indexOf(parts[1]);
                    encodingOf[font] = parts[2];
                } else if (parts[0].equals("widths")) {
                    int[] w = new int[256];
                    for (int i = 0; i < 256; i++) {
                        w[i] = Integer.parseInt(parts[i + 1]);
                    }
                    WIDTHS[font] = w;
                } else if (parts[0].equals("encoding")) {
                    encoding = parts[1];
                } else {
                    Map<Integer, Integer> codes = new HashMap<>();
                    for (String pair : parts) {
                        int colon = pair.indexOf(':');
                        codes.put(Integer.parseInt(pair.substring(0, colon), 16), Integer.parseInt(pair.substring(colon + 1), 16));
                    }
                    encodings.put(encoding, codes);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        for (int i = 0; i < 4; i++) {
            CODES.add(encodings.get(encodingOf[i]));
        }
    }

    /** A piece of text in one font, as the codes of that font. */
    record Run(int font, byte[] codes) {
    }

    /**
     * Text as runs of codes: in the font asked for where it has the character, otherwise in
     * Symbol, otherwise in ZapfDingbats; a character none of them has is a filled square.
     */
    static List<Run> runs(String text, int font) {
        List<Run> out = new ArrayList<>();
        ByteArrayOutputStream current = new ByteArrayOutputStream();
        int currentFont = -1;
        for (int i = 0; i < text.length(); ) {
            int c = text.codePointAt(i);
            i += Character.charCount(c);
            int f = font;
            Integer code = CODES.get(font).get(c);
            if (code == null && font < SYMBOL) {
                f = SYMBOL;
                code = CODES.get(SYMBOL).get(c);
                if (code == null) {
                    f = DINGBATS;
                    code = CODES.get(DINGBATS).get(c);
                }
            }
            if (code == null) {
                f = DINGBATS;
                code = (int) 'n';
            }
            if (f != currentFont && current.size() > 0) {
                out.add(new Run(currentFont, current.toByteArray()));
                current.reset();
            }
            currentFont = f;
            current.write(code);
        }
        if (current.size() > 0) {
            out.add(new Run(currentFont, current.toByteArray()));
        }
        return out;
    }

    /** The width of a text in points. */
    static double stringWidth(String text, int font, double size) {
        long total = 0;
        for (Run r : runs(text, font)) {
            int[] w = WIDTHS[r.font()];
            for (byte b : r.codes()) {
                total += w[b & 0xFF];
            }
        }
        return total * 0.001 * size;
    }

    // ------------------------------------------------------------------------- white space
    private static boolean wsc(int c) {
        return c == 0x09 || c == 0x0A || c == 0x0B || c == 0x0C || c == 0x0D || (c >= 0x1C && c <= 0x20) || c == 0x85
                || c == 0x1680 || (c >= 0x2000 && c <= 0x200B) || c == 0x2028 || c == 0x2029 || c == 0x202F || c == 0x205F
                || c == 0x3000;
    }

    private static String strip(String s, boolean left, boolean right) {
        int start = 0;
        int end = s.length();
        while (left && start < end && wsc(s.codePointAt(start))) {
            start += Character.charCount(s.codePointAt(start));
        }
        while (right && end > start && wsc(s.codePointBefore(end))) {
            end -= Character.charCount(s.codePointBefore(end));
        }
        return s.substring(start, end);
    }

    /**
     * The words of a text. Text with a no-break space is cut at runs of white space other than the
     * no-break space (an empty piece stands before a leading and after a trailing run); any other
     * text is cut at white space of every kind.
     */
    static List<String> split(String text) {
        List<String> out = new ArrayList<>();
        boolean nbsp = text.indexOf('\u00a0') >= 0;
        StringBuilder word = new StringBuilder();
        boolean inSpace = false;
        for (int i = 0; i < text.length(); ) {
            int c = text.codePointAt(i);
            i += Character.charCount(c);
            boolean space = nbsp ? wsc(c) : Values.isSpace(c);
            if (space) {
                if (!inSpace && (nbsp || word.length() > 0)) {
                    out.add(word.toString());
                    word.setLength(0);
                }
                inSpace = true;
            } else {
                inSpace = false;
                word.appendCodePoint(c);
            }
        }
        if (nbsp || word.length() > 0) {
            out.add(word.toString());
        }
        return out;
    }

    /** The text with every run of white space as one blank and none at the ends, line by line. */
    static String clean(String text) {
        StringBuilder out = new StringBuilder();
        for (String line : text.split("\n", -1)) {
            StringBuilder cleaned = new StringBuilder();
            for (String word : split(strip(line, true, true))) {
                if (!word.isEmpty()) {
                    if (cleaned.length() > 0) {
                        cleaned.append(' ');
                    }
                    cleaned.append(word);
                }
            }
            if (cleaned.length() > 0) {
                if (out.length() > 0) {
                    out.append(' ');
                }
                out.append(cleaned);
            }
        }
        return out.toString();
    }

    // -------------------------------------------------------------------------- paragraphs
    /** The look of a paragraph: font, size, line height, space above and below, colour. */
    record Look(int font, double size, double leading, double before, double after, String color) {
    }

    static final Look SMALL = new Look(HELVETICA, 7.5, 9, 6, 0, "0 0 0");
    static final Look BODY = new Look(HELVETICA, 9, 11.5, 6, 0, "0 0 0");
    static final Look H1 = new Look(BOLD, 18, 22, 0, 4, "0 0 0");
    static final Look H2 = new Look(BOLD, 12.5, 18, 10, 4, "0 0 0");
    /** The titles of the columns of a list are set like its other cells. */
    static final Look TH = SMALL;
    static final Look BAD = new Look(BOLD, 9, 11.5, 6, 0, "1 0 0");

    /** A line of a paragraph: its text, the width left over, and the number its blanks are counted as. */
    record Line(String text, double extra, int blanks) {
    }

    private static int count(String s, char c) {
        int n = 0;
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) == c) {
                n++;
            }
        }
        return n;
    }

    private static boolean special(int c) {
        return c == '&' || c == '<' || c == '>' || c == '"' || c == '\'';
    }

    /** The stretches of a text between the characters {@code & < > " '}, and each of those by itself. */
    static List<String> pieces(String text) {
        List<String> out = new ArrayList<>();
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (special(c)) {
                if (b.length() > 0) {
                    out.add(b.toString());
                    b.setLength(0);
                }
                out.add(String.valueOf(c));
            } else {
                b.append(c);
            }
        }
        if (b.length() > 0) {
            out.add(b.toString());
        }
        return out;
    }

    private static String dropSoftHyphens(String word) {
        return word.indexOf('\u00ad') >= 0 ? word.replace("\u00ad", "") : word;
    }

    /** Breaks a text into the lines of a column {@code maxWidth} wide. */
    static List<Line> breakLines(String raw, Look look, double maxWidth) {
        String text = clean(raw);
        List<String> pieces = pieces(text);
        if (pieces.isEmpty()) {
            return new ArrayList<>();
        }
        return pieces.size() == 1 ? breakPlain(text, look, maxWidth) : breakPieces(pieces, look, maxWidth);
    }

    private static final int WHOLE = 0;
    private static final int CUT = 1;
    private static final int CUT_END = 2;

    /**
     * A word of a line. {@code breaks} are the places where a soft hyphen allows it to be divided
     * (null for a word without any).
     */
    private record Word(String s, int kind, List<Integer> breaks) {
        Word(String s, int kind) {
            this(s, kind, null);
        }
    }

    /** A word with soft hyphens: its text without them, and where they stood. */
    private static Word hyphenated(String word) {
        String[] parts = word.split("\u00ad", -1);
        if (parts.length == 1) {
            return new Word(word, WHOLE, new ArrayList<>());
        }
        List<Integer> breaks = new ArrayList<>();
        int at = 0;
        for (int i = 0; i < parts.length - 1; i++) {
            at += parts[i].length();
            breaks.add(at);
        }
        return new Word(String.join("", parts), WHOLE, breaks);
    }

    /** The width of the part of a word before its first soft hyphen, as the last division attempt found it. */
    private static double firstPartWidth;

    /**
     * Divides a word at the last soft hyphen before which it still fits ({@code base} is taken
     * already, {@code limit} is the room): the part before it with a hyphen, and the rest. Null
     * when it fits at none.
     */
    private static List<Word> divide(Word word, double base, double limit, int font, double size) {
        firstPartWidth = Integer.MAX_VALUE;
        List<Integer> breaks = word.breaks();
        String s = word.s();
        for (int i = breaks.size() - 1; i >= 0; i--) {
            String head = s.substring(0, breaks.get(i));
            double width = stringWidth(head, font, size);
            if (i == 0) {
                firstPartWidth = width;
            }
            if (base + width <= limit) {
                StringBuilder rest = new StringBuilder();
                for (int j = i; j < breaks.size(); j++) {
                    if (j > i) {
                        rest.append('\u00ad');
                    }
                    rest.append(s, breaks.get(j), j + 1 < breaks.size() ? breaks.get(j + 1) : s.length());
                }
                List<Word> out = new ArrayList<>();
                out.add(new Word(head + "-", WHOLE, new ArrayList<>(breaks.subList(0, i))));
                out.add(hyphenated(rest.toString()));
                return out;
            }
        }
        return null;
    }

    /** A word wider than a line, cut into parts that fit; the first part goes on a line {@code lineWidth} full. */
    private static List<Word> cutWord(String w, double lineWidth, double maxWidth, int font, double size) {
        List<Word> out = new ArrayList<>();
        StringBuilder part = new StringBuilder();
        for (int i = 0; i < w.length(); ) {
            int c = w.codePointAt(i);
            i += Character.charCount(c);
            double cw = stringWidth(new String(Character.toChars(c)), font, size);
            double newLineWidth = lineWidth + cw;
            if (newLineWidth > maxWidth && (part.length() > 0 || cw <= maxWidth)) {
                out.add(new Word(part.toString(), CUT));
                newLineWidth = cw;
                part.setLength(0);
            }
            part.appendCodePoint(c);
            lineWidth = newLineWidth;
        }
        out.add(new Word(part.toString(), CUT_END));
        return out;
    }

    private static Line plainLine(double extra, List<String> words) {
        String text = String.join(" ", words);
        return new Line(text, extra, words.size() + count(text, '\u00a0') - 1);
    }

    /** Text without any of {@code & < > " '}: words are measured whole. */
    private static List<Line> breakPlain(String text, Look look, double maxWidth) {
        List<Line> lines = new ArrayList<>();
        text = strip(text, true, true);
        if (text.isEmpty()) {
            return lines;
        }
        int font = look.font();
        double size = look.size();
        LinkedList<Word> words = new LinkedList<>();
        for (String w : split(text)) {
            words.add(new Word(w, WHOLE));
        }
        double spaceWidth = stringWidth(" ", font, size);
        double shrink = 0.05 * spaceWidth;
        double hyphenWidth = stringWidth("-", font, size);
        List<String> line = new ArrayList<>();
        double currentWidth = -spaceWidth;
        boolean forced = false;
        while (!words.isEmpty()) {
            Word word = words.removeFirst();
            if (word.s().isEmpty() && word.kind() != WHOLE) {
                forced = true;
            } else if (word.s().indexOf('\u00ad') >= 0) {
                word = hyphenated(word.s());
            }
            double wordWidth = stringWidth(word.s(), font, size);
            double newWidth = currentWidth + spaceWidth + wordWidth;
            double limit = maxWidth + shrink * line.size();
            boolean skip = false;
            if (newWidth > limit && !forced && word.kind() != CUT) {
                if (word.breaks() != null) {
                    List<Word> divided = divide(word, currentWidth + spaceWidth + hyphenWidth - 1e-8, limit, font, size);
                    if (divided != null) {
                        words.addAll(0, divided);
                        forced = true;
                        continue;
                    }
                    if (!line.isEmpty() && firstPartWidth + hyphenWidth + 1e-8 <= maxWidth
                            && divide(word, 0 + hyphenWidth - 1e-8, maxWidth, font, size) != null) {
                        words.addFirst(word);
                        forced = true;
                        skip = true;
                        newWidth = currentWidth;
                    }
                }
                if (word.kind() == WHOLE && !forced && wordWidth > maxWidth) {
                    words.addAll(0, cutWord(word.s(), currentWidth + spaceWidth, maxWidth, font, size));
                    forced = true;
                    continue;
                }
            }
            if (newWidth <= limit || line.isEmpty() || forced) {
                if (!skip && !word.s().isEmpty()) {
                    line.add(word.s());
                }
                if (forced) {
                    forced = false;
                    lines.add(plainLine(maxWidth - newWidth, line));
                    line = new ArrayList<>();
                    currentWidth = -spaceWidth;
                } else {
                    currentWidth = newWidth;
                }
            } else {
                lines.add(plainLine(maxWidth - currentWidth, line));
                line = new ArrayList<>();
                line.add(word.s());
                currentWidth = wordWidth;
            }
        }
        if (!line.isEmpty()) {
            lines.add(plainLine(maxWidth - currentWidth, line));
        }
        return lines;
    }

    private static final int PART = 1;
    private static final int LAST = 2;
    private static final int LAST_SPACED = 3;

    /** A word made of pieces of text: its width, whether a blank follows, and whether it is part of a cut word. */
    private static final class Parts {
        double width;
        final List<String> parts = new ArrayList<>();
        boolean spaced;
        int cut;
        boolean lineEnd;
    }

    private static boolean plainSpace(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == 0x0B || c == 0x0C;
    }

    private static List<Parts> partWords(List<String> pieces, int font, double size) {
        List<Parts> out = new ArrayList<>();
        Parts w = new Parts();
        boolean atStart = true;
        for (String text : pieces) {
            if (atStart) {
                text = strip(text, true, false);
                if (text.isEmpty()) {
                    continue;
                }
                atStart = false;
            }
            List<String> s = split(text);
            if (plainSpace(text.charAt(0)) || s.isEmpty()) {
                boolean spacedBefore;
                if (!w.parts.isEmpty()) {
                    out.add(w);
                    w = new Parts();
                    spacedBefore = false;
                } else {
                    spacedBefore = !out.isEmpty() && out.get(out.size() - 1).spaced;
                }
                if (!spacedBefore) {
                    s.add(0, "");
                } else if (s.isEmpty()) {
                    continue;
                }
            }
            for (String part : s.subList(0, s.size() - 1)) {
                part = dropSoftHyphens(part);
                w.parts.add(part);
                w.width += stringWidth(part, font, size);
                w.spaced = true;
                out.add(w);
                w = new Parts();
            }
            String part = dropSoftHyphens(s.get(s.size() - 1));
            w.parts.add(part);
            w.width += stringWidth(part, font, size);
            if (plainSpace(text.charAt(text.length() - 1))) {
                w.spaced = true;
                out.add(w);
                w = new Parts();
            }
        }
        if (!w.parts.isEmpty()) {
            out.add(w);
        }
        if (out.isEmpty()) {
            Parts empty = new Parts();
            empty.parts.add("");
            out.add(empty);
        }
        return out;
    }

    private static List<Parts> cutParts(Parts w, double maxWidth, double maxWidthNext, int font, double size) {
        List<Parts> out = new ArrayList<>();
        Parts current = new Parts();
        double lineWidth = 0;
        StringBuilder text = new StringBuilder();
        double wordWidth = 0;
        int from = 0;
        for (int p = 0; p < w.parts.size(); p++) {
            String part = w.parts.get(p);
            int steps = part.isEmpty() ? 1 : part.codePointCount(0, part.length());
            int at = 0;
            for (int k = 0; k < steps; k++) {
                String c = "";
                double cw = 0;
                if (!part.isEmpty()) {
                    int cp = part.codePointAt(at);
                    at += Character.charCount(cp);
                    c = new String(Character.toChars(cp));
                    cw = stringWidth(c, font, size);
                }
                double newLineWidth = lineWidth + cw;
                boolean tooLong = newLineWidth > maxWidth && (wordWidth != 0 || cw <= maxWidthNext);
                if (p != from || tooLong) {
                    current.parts.add(text.toString());
                    if (tooLong) {
                        current.width = wordWidth;
                        current.cut = PART;
                        out.add(current);
                        maxWidth = maxWidthNext;
                        current = new Parts();
                        newLineWidth = cw;
                        wordWidth = 0;
                    }
                    text.setLength(0);
                    from = p;
                }
                wordWidth += cw;
                text.append(c);
                lineWidth = newLineWidth;
            }
        }
        current.parts.add(text.toString());
        current.width = wordWidth;
        current.cut = w.spaced ? LAST_SPACED : LAST;
        current.spaced = w.spaced;
        out.add(current);
        return out;
    }

    private static Line partsLine(double extra, int words, List<StringBuilder> texts) {
        StringBuilder all = new StringBuilder();
        int nbsp = 0;
        for (StringBuilder t : texts) {
            all.append(t);
            nbsp += count(t.toString(), '\u00a0');
        }
        return new Line(all.toString(), extra, words + nbsp - 1);
    }

    private static boolean endsWithBlank(StringBuilder b) {
        return b.length() > 0 && b.charAt(b.length() - 1) == ' ';
    }

    /** Text with some of {@code & < > " '}: it is measured in the pieces around those characters. */
    private static List<Line> breakPieces(List<String> pieces, Look look, double maxWidth) {
        int font = look.font();
        double size = look.size();
        List<Line> lines = new ArrayList<>();
        LinkedList<Parts> queue = new LinkedList<>(partWords(pieces, font, size));
        double blank = stringWidth(" ", font, size);
        List<StringBuilder> words = new ArrayList<>();
        StringBuilder g = null;
        int n = 0;
        double spaceWidth = 0;
        double currentWidth = 0;
        while (!queue.isEmpty()) {
            Parts w = queue.removeFirst();
            if (words.isEmpty()) {
                n = 0;
                spaceWidth = 0;
                currentWidth = 0;
            }
            double wordWidth = w.width;
            double newWidth = wordWidth > 0 ? currentWidth + spaceWidth + wordWidth : currentWidth;
            boolean lineBreak = w.lineEnd;
            double limit = maxWidth;
            double spaceShrink = spaceWidth;
            for (StringBuilder wi : words) {
                int ns = count(wi.toString(), ' ');
                if (ns != 0) {
                    spaceShrink += ns * blank;
                }
            }
            spaceShrink *= 0.05;
            limit += spaceShrink;
            if (!lineBreak && newWidth > limit && w.cut != LAST && w.cut == 0 && wordWidth > maxWidth) {
                List<Parts> cut = cutParts(w, maxWidth - spaceWidth - currentWidth, maxWidth, font, size);
                Parts end = new Parts();
                end.parts.add("");
                end.lineEnd = true;
                queue.addAll(0, cut);
                queue.add(1, end);
                continue;
            }
            boolean endLine = (newWidth > limit && n > 0) || lineBreak;
            if (!endLine) {
                String first = w.parts.get(0);
                if (!first.isEmpty()) {
                    n++;
                }
                if (words.isEmpty()) {
                    g = new StringBuilder(first);
                    words.add(g);
                } else if (spaceWidth != 0) {
                    if (!endsWithBlank(g)) {
                        g.append(' ').append(first);
                    } else {
                        g.append(first);
                    }
                } else {
                    g.append(first);
                }
                spaceWidth = w.spaced ? blank : 0;
                boolean more = false;
                for (String part : w.parts.subList(1, w.parts.size())) {
                    g = new StringBuilder(part);
                    if (!part.isEmpty()) {
                        more = true;
                    }
                    words.add(g);
                }
                if (first.isEmpty() && more) {
                    n++;
                }
                currentWidth = newWidth;
            } else {
                if (lineBreak) {
                    words.add(new StringBuilder());
                }
                lines.add(partsLine(maxWidth - currentWidth, n, words));
                words = new ArrayList<>();
                if (lineBreak) {
                    continue;
                }
                spaceWidth = w.spaced ? blank : 0;
                currentWidth = wordWidth;
                n = 1;
                for (String part : w.parts) {
                    g = new StringBuilder(part);
                    words.add(g);
                }
            }
        }
        if (!words.isEmpty()) {
            lines.add(partsLine(maxWidth - currentWidth, n, words));
        }
        return lines;
    }

    // ------------------------------------------------------------------------------ drawing
    /** A number as it is written into the page: at most six decimals, none that are not needed. */
    static String num(double x) {
        String s = new BigDecimal(x).setScale(6, RoundingMode.HALF_EVEN).stripTrailingZeros().toPlainString();
        return s.equals("-0") ? "0" : s;
    }

    /** The page being written. */
    private static final class Canvas {
        final PdfContentByte cb;
        final BaseFont[] fonts;

        Canvas(PdfContentByte cb, BaseFont[] fonts) {
            this.cb = cb;
            this.fonts = fonts;
        }

        void op(String s) {
            cb.setLiteral(s + "\n");
        }

        void save() {
            op("q");
        }

        void restore() {
            op("Q");
        }

        void translate(double x, double y) {
            op("1 0 0 1 " + num(x) + " " + num(y) + " cm");
        }

        void font(int font, double size) {
            cb.setFontAndSize(fonts[font], (float) size);
        }

        /** Shows a text at the current text position, changing the font for characters the font lacks. */
        void show(String text, int font, double size) {
            int current = font;
            for (Run r : runs(text, font)) {
                if (r.font() != current) {
                    font(r.font(), size);
                    current = r.font();
                }
                StringBuilder b = new StringBuilder("(");
                for (byte code : r.codes()) {
                    int c = code & 0xFF;
                    if (c == '\\' || c == '(' || c == ')') {
                        b.append('\\').append((char) c);
                    } else if (c < 32 || c > 126) {
                        b.append('\\').append(String.format("%03o", c));
                    } else {
                        b.append((char) c);
                    }
                }
                cb.setLiteral(b.append(") Tj ").toString());
            }
            if (current != font) {
                font(font, size);
            }
        }
    }

    // ---------------------------------------------------------------------------- flowables
    /** Something that takes a place in the column of a page. */
    private abstract static class Flow {
        boolean postponed;

        double before() {
            return 0;
        }

        double after() {
            return 0;
        }

        /** {width, height} in a column {@code width} wide. */
        abstract double[] wrap(double width, double height);

        /** The parts when cut to the height that is left, or nothing when it cannot be cut there. */
        List<Flow> split(double width, double height) {
            return List.of();
        }

        /** Draws it with its lower left corner at the origin. */
        abstract void draw(Canvas c);

        /** How far it is moved to the right when the column is {@code spare} wider than it. */
        double shift(double spare) {
            return 0;
        }
    }

    private static final class PageBreak extends Flow {
        @Override
        double[] wrap(double width, double height) {
            return new double[] {width, height};
        }

        @Override
        void draw(Canvas c) {
        }
    }

    private static final class Spacer extends Flow {
        final double height;

        Spacer(double height) {
            this.height = height;
        }

        @Override
        double[] wrap(double width, double h) {
            return new double[] {1, height};
        }

        @Override
        void draw(Canvas c) {
        }
    }

    private static final class Para extends Flow {
        final String text;
        final Look look;
        List<Line> lines;
        double height;
        double width;

        Para(String text, Look look) {
            this.text = text;
            this.look = look;
        }

        @Override
        double before() {
            return look.before();
        }

        @Override
        double after() {
            return look.after();
        }

        @Override
        double[] wrap(double w, double h) {
            if (lines == null || w != width) {
                lines = breakLines(text, look, w);
            }
            width = w;
            height = lines.size() * look.leading();
            return new double[] {w, height};
        }

        @Override
        List<Flow> split(double w, double availHeight) {
            if (pieces(clean(text)).isEmpty() || w < 1e-6 || availHeight < 1e-6) {
                return List.of();
            }
            wrap(w, availHeight);
            int s = (int) (availHeight / look.leading());
            if (s <= 1) {
                return List.of();
            }
            if (lines.size() <= s) {
                return List.of(this);
            }
            Para first = new Para(text, look);
            first.lines = new ArrayList<>(lines.subList(0, s));
            first.width = w;
            Para rest = new Para(text, new Look(look.font(), look.size(), look.leading(), look.before(), look.after(), look.color()));
            rest.lines = new ArrayList<>(lines.subList(s, lines.size()));
            rest.width = w;
            return List.of(first, rest);
        }

        @Override
        void draw(Canvas c) {
            if (lines.isEmpty()) {
                return;
            }
            c.save();
            c.op(look.color() + " rg");
            c.op("BT 1 0 0 1 0 " + num(height - look.size()) + " Tm");
            c.font(look.font(), look.size());
            c.op(num(look.leading()) + " TL");
            for (Line line : lines) {
                boolean simple = line.extra() > -1e-8 || line.blanks() <= 0;
                if (!simple) {
                    c.op(num(line.extra() / (double) line.blanks()) + " Tw");
                }
                c.show(line.text(), look.font(), look.size());
                c.op("T*");
                if (!simple) {
                    c.op("0 Tw");
                }
            }
            c.op("ET");
            c.restore();
        }
    }

    private static final class Picture extends Flow {
        final Image image;
        final double width;
        final double height;

        Picture(Image image, double width, double height) {
            this.image = image;
            this.width = width;
            this.height = height;
        }

        @Override
        double[] wrap(double w, double h) {
            return new double[] {width, height};
        }

        @Override
        double shift(double spare) {
            return 0.5 * spare;
        }

        @Override
        void draw(Canvas c) {
            try {
                c.save();
                c.op(num(width) + " 0 0 " + num(height) + " 0 0 cm");
                c.cb.addImage(image, 1, 0, 0, 1, 0, 0);
                c.restore();
            } catch (DocumentException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    private static final String GRID = ".788235 .803922 .827451";
    private static final double PAD_X = 6;
    private static final double PAD_Y = 2;

    /**
     * A table of paragraphs. A list table has a blue header row that is repeated on every page, a
     * grid and rows shaded in turn; a table of facts has a shaded first column and a line under
     * every row.
     */
    private static final class Table extends Flow {
        final double[] colWidths;
        final List<Para[]> rows;
        final boolean list;
        /** Whether this is the rest of a table that began on an earlier page. */
        boolean continued;
        double[] rowHeights;
        double[] rowTops;
        double height;
        double width;

        Table(double[] colWidths, List<Para[]> rows, boolean list) {
            this.colWidths = colWidths;
            this.rows = rows;
            this.list = list;
        }

        @Override
        double[] wrap(double w, double h) {
            if (rowHeights == null) {
                rowHeights = new double[rows.size()];
                for (int i = 0; i < rows.size(); i++) {
                    double tallest = 0;
                    Para[] row = rows.get(i);
                    for (int j = 0; j < row.length; j++) {
                        double t = row[j].wrap(colWidths[j] - PAD_X - PAD_X, 72000)[1];
                        t += PAD_Y + PAD_Y;
                        if (t > tallest) {
                            tallest = t;
                        }
                    }
                    rowHeights[i] = tallest;
                }
                rowTops = new double[rows.size() + 1];
                double total = 0;
                double c = 0;
                for (int i = rows.size() - 1; i >= 0; i--) {
                    rowTops[i + 1] = total;
                    double y = rowHeights[i] - c;
                    double t = total + y;
                    c = (t - total) - y;
                    total = t;
                }
                rowTops[0] = total;
                height = total;
                width = 0;
                for (double cw : colWidths) {
                    width = width + cw;
                }
            }
            return new double[] {width, height};
        }

        @Override
        double shift(double spare) {
            return 0.5 * spare;
        }

        @Override
        List<Flow> split(double w, double availHeight) {
            wrap(w, availHeight);
            double h = 0;
            int n = 0;
            for (double rh : rowHeights) {
                if (h + rh > availHeight) {
                    break;
                }
                h = h + rh;
                n++;
            }
            int repeat = list ? 1 : 0;
            if (n <= repeat) {
                return List.of();
            }
            if (n == rows.size()) {
                return List.of(this);
            }
            Table first = new Table(colWidths, new ArrayList<>(rows.subList(0, n)), list);
            List<Para[]> rest = new ArrayList<>(rows.subList(0, repeat));
            rest.addAll(rows.subList(n, rows.size()));
            Table second = new Table(colWidths, rest, list);
            second.continued = true;
            return List.of(first, second);
        }

        @Override
        void draw(Canvas c) {
            int nRows = rows.size();
            c.save();
            if (list) {
                c.op(".109804 .392157 .815686 rg");
                c.op("n 0 " + num(rowTops[0]) + " " + num(width) + " " + num(rowTops[1] - rowTops[0]) + " re f*");
                double y0 = rowTops[1];
                for (int i = 1; i < nRows; i++) {
                    double h = rowHeights[i];
                    c.op((i % 2 == 1 ? "1 1 1" : ".964706 .968627 .972549") + " rg");
                    c.op("n 0 " + num(y0) + " " + num(width) + " " + num(-h) + " re f*");
                    y0 = y0 - h;
                }
            } else {
                c.op(".941176 .945098 .952941 rg");
                c.op("n 0 " + num(rowTops[0]) + " " + num(colWidths[0]) + " " + num(rowTops[nRows] - rowTops[0]) + " re f*");
            }
            c.op("0 0 0 rg");
            c.op("BT");
            c.font(HELVETICA, 10);
            c.op("12 TL ET");
            for (int i = 0; i < nRows; i++) {
                Para[] row = rows.get(i);
                double x = 0;
                for (int j = 0; j < row.length; j++) {
                    Para p = row[j];
                    double y = rowTops[i + 1] + rowHeights[i] - PAD_Y;
                    y += p.before();
                    y -= p.before();
                    y -= p.height;
                    c.save();
                    c.translate(x + PAD_X, y);
                    p.draw(c);
                    c.restore();
                    x = x + colWidths[j];
                }
            }
            c.save();
            c.op("1 J");
            c.op("1 j");
            c.op(GRID + " RG");
            c.op(".25 w");
            if (list) {
                line(c, 0, height, width, height);
                line(c, 0, 0, width, 0);
                line(c, 0, 0, 0, height);
                line(c, width, 0, width, height);
                for (int i = 1; i < nRows; i++) {
                    line(c, 0, rowTops[i], width, rowTops[i]);
                }
                double x = 0;
                for (int j = 0; j < colWidths.length - 1; j++) {
                    x = x + colWidths[j];
                    line(c, x, 0, x, height);
                }
            } else {
                if (continued) {
                    line(c, 0, height, width, height);
                }
                for (int i = 1; i <= nRows; i++) {
                    line(c, 0, rowTops[i], width, rowTops[i]);
                }
            }
            c.restore();
            c.restore();
        }

        private static void line(Canvas c, double x0, double y0, double x1, double y1) {
            c.op("n " + num(x0) + " " + num(y0) + " m " + num(x1) + " " + num(y1) + " l S");
        }
    }

    // ------------------------------------------------------------------------------- pages
    private static final double INCH = 72.0;
    private static final double PAGE_WIDTH = 11 * INCH;
    private static final double PAGE_HEIGHT = 8.5 * INCH;

    /** Lays the blocks out down the pages and writes the document. */
    private static byte[] build(List<Flow> story, String title, String footer) {
        double leftMargin = 0.6 * INCH;
        double rightMargin = 0.6 * INCH;
        double topMargin = 0.5 * INCH;
        double bottomMargin = 0.6 * INCH;
        double frameWidth = PAGE_WIDTH - leftMargin - rightMargin;
        double frameHeight = PAGE_HEIGHT - topMargin - bottomMargin;
        double x2 = leftMargin + frameWidth;
        double y2 = bottomMargin + frameHeight;
        double bottom = bottomMargin + 6;
        double availWidth = x2 - leftMargin - 6 - 6;
        double left = leftMargin + 6;
        double top = y2 - 6;

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Document document = new Document(new Rectangle((float) PAGE_WIDTH, (float) PAGE_HEIGHT), 0, 0, 0, 0);
        PdfWriter writer = PdfWriter.getInstance(document, out);
        document.addTitle(title);
        document.addAuthor(Exports.APPLICATION);
        document.open();
        BaseFont[] fonts = new BaseFont[4];
        try {
            for (int i = 0; i < 4; i++) {
                fonts[i] = BaseFont.createFont(FONT_NAMES[i], BaseFont.WINANSI, BaseFont.NOT_EMBEDDED);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        Canvas canvas = new Canvas(writer.getDirectContent(), fonts);
        int page = 1;
        footer(canvas, footer, page);
        double y = top;
        boolean atTop = true;
        double prevAfter = 0;

        Deque<Flow> queue = new ArrayDeque<>(story);
        while (!queue.isEmpty()) {
            Flow f = queue.removeFirst();
            boolean newPage = false;
            if (f instanceof PageBreak) {
                newPage = true;
            } else {
                double s = atTop ? 0 : Math.max(f.before() - prevAfter, 0);
                double[] placed = place(f, canvas, y, bottom, s, left, availWidth);
                if (placed == null) {
                    List<Flow> parts = f.split(availWidth, y - bottom - s);
                    if (!parts.isEmpty()) {
                        Flow first = parts.get(0);
                        placed = place(first, canvas, y, bottom, s, left, availWidth);
                        if (placed == null) {
                            throw new IllegalStateException("A block of the report could not be divided on page " + page + ".");
                        }
                        for (int i = parts.size() - 1; i >= 1; i--) {
                            queue.addFirst(parts.get(i));
                        }
                        f = first;
                    } else {
                        if (f.postponed) {
                            throw new IllegalStateException("A block of the report is too large for page " + page + ".");
                        }
                        f.postponed = true;
                        queue.addFirst(f);
                        newPage = true;
                    }
                }
                if (placed != null) {
                    double ny = placed[0] - f.after();
                    prevAfter = f.after();
                    if (ny != y) {
                        atTop = false;
                    }
                    y = ny;
                }
            }
            if (newPage) {
                document.newPage();
                page++;
                footer(canvas, footer, page);
                y = top;
                atTop = true;
                prevAfter = 0;
            }
        }
        document.close();
        return out.toByteArray();
    }

    /** Draws a block under what is on the page already; null when there is no room for it. */
    private static double[] place(Flow f, Canvas canvas, double y, double bottom, double s, double left, double availWidth) {
        double h = y - bottom - s;
        if (!(h > 0)) {
            return null;
        }
        double[] size = f.wrap(availWidth, h);
        h = size[1] + s;
        y -= h;
        if (y < bottom - 1e-6) {
            return null;
        }
        canvas.save();
        canvas.translate(left + f.shift(availWidth - size[0]), y);
        f.draw(canvas);
        canvas.restore();
        return new double[] {y};
    }

    private static void footer(Canvas c, String text, int page) {
        c.save();
        c.op("BT");
        c.font(HELVETICA, 7);
        c.op("8.4 TL ET");
        c.op(".352941 .376471 .411765 rg");
        c.op("BT 1 0 0 1 " + num(0.6 * INCH) + " " + num(0.35 * INCH) + " Tm");
        c.show(text, HELVETICA, 7);
        c.op("T* ET");
        String number = "Page " + page;
        double x = PAGE_WIDTH - 0.6 * INCH - stringWidth(number, HELVETICA, 7);
        c.op("BT 1 0 0 1 " + num(x) + " " + num(0.35 * INCH) + " Tm");
        c.show(number, HELVETICA, 7);
        c.op("T* ET");
        c.restore();
    }

    // ------------------------------------------------------------------------------ pictures
    private static int be32(byte[] b, int at) {
        return ((b[at] & 0xFF) << 24) | ((b[at + 1] & 0xFF) << 16) | ((b[at + 2] & 0xFF) << 8) | (b[at + 3] & 0xFF);
    }

    /**
     * Whether data that cannot be shown still begins like a picture: a PNG whose parts are sound up
     * to the picture data, or the opening of a GIF or BMP file. Such a picture is damaged further
     * on, which nothing can be printed from.
     */
    static boolean startsAsPicture(byte[] raw) {
        byte[] png = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};
        if (raw.length >= 8 && java.util.Arrays.equals(java.util.Arrays.copyOf(raw, 8), png)) {
            int at = 8;
            boolean header = false;
            while (true) {
                if (at + 8 > raw.length) {
                    return false;
                }
                int length = be32(raw, at);
                String type = new String(raw, at + 4, 4, StandardCharsets.ISO_8859_1);
                if (type.equals("IDAT")) {
                    return header;
                }
                if (length < 0 || at + 12L + length > raw.length) {
                    return false;
                }
                CRC32 crc = new CRC32();
                crc.update(raw, at + 4, 4 + length);
                boolean critical = (raw[at + 4] & 0x20) == 0;
                if (critical && (int) crc.getValue() != be32(raw, at + 8 + length)) {
                    return false;
                }
                if (type.equals("IHDR")) {
                    header = true;
                } else if (type.equals("IEND")) {
                    return false;
                }
                at += 12 + length;
            }
        }
        if (raw.length >= 13 && raw[0] == 'G' && raw[1] == 'I' && raw[2] == 'F' && raw[3] == '8'
                && (raw[4] == '7' || raw[4] == '9') && raw[5] == 'a') {
            return true;
        }
        return raw.length >= 26 && raw[0] == 'B' && raw[1] == 'M';
    }

    // -------------------------------------------------------------------------------- report
    private static Para para(Object text, Look look) {
        return new Para(Exports.str(text != null ? text : ""), look);
    }

    private static Table keyTable(List<List<Object>> rows) {
        List<Para[]> cells = new ArrayList<>();
        for (List<Object> r : rows) {
            cells.add(new Para[] {para(r.get(0), BODY), para(r.get(1), BODY)});
        }
        return new Table(new double[] {2.4 * INCH, 7.2 * INCH}, cells, false);
    }

    private static Table dataTable(List<String> header, List<? extends List<?>> rows, double[] widths) {
        List<Para[]> cells = new ArrayList<>();
        Para[] head = new Para[header.size()];
        for (int i = 0; i < head.length; i++) {
            head[i] = para(header.get(i), TH);
        }
        cells.add(head);
        for (List<?> r : rows) {
            Para[] row = new Para[r.size()];
            for (int i = 0; i < row.length; i++) {
                row[i] = para(r.get(i), SMALL);
            }
            cells.add(row);
        }
        double[] cols = new double[widths.length];
        for (int i = 0; i < cols.length; i++) {
            cols[i] = widths[i] * INCH;
        }
        return new Table(cols, cells, true);
    }

    static byte[] report(Map<String, Object> project, Object planIds, Map<String, Object> units, Map<String, Object> images) {
        Exports.Units u = new Exports.Units(units);
        List<Map<String, Object>> plans = Exports.selectedPlans(project, planIds);
        if (images == null || images.isEmpty()) {
            images = Map.of();
        }
        Object name = Py.or(project.get("name"), "Loading plan");
        List<Flow> story = new ArrayList<>();
        story.add(new Para((String) name, H1));
        story.add(para("Loading report - created " + Exports.stamp() + " with " + Exports.APPLICATION + " " + Exports.VERSION,
                BODY));
        story.add(para(Exports.DISCLAIMER, SMALL));
        story.add(new Spacer(6));
        if (plans.size() > 1) {
            List<Object> loaded = new ArrayList<>();
            List<Object> usable = new ArrayList<>();
            List<List<Object>> rows = new ArrayList<>();
            for (Map<String, Object> p : plans) {
                Map<String, Object> s = Exports.mapAt(p, "summary");
                loaded.add(Exports.at(s, "loaded_volume_m3"));
                usable.add(Exports.at(s, "usable_volume_m3"));
            }
            Number total = Values.sum(loaded);
            Number space = Values.sum(usable);
            story.add(new Para("All truck loads", H2));
            for (Map<String, Object> p : plans) {
                Map<String, Object> s = Exports.mapAt(p, "summary");
                rows.add(Py.listOf(Exports.at(p, "load_number"), Exports.at(Exports.mapAt(p, "truck"), "name"),
                        Exports.pct(Exports.at(s, "cube_utilization")), Exports.at(s, "loaded_units"),
                        u.volText(Exports.at(s, "loaded_volume_m3")),
                        Py.eq(Exports.at(s, "weight_status"), "known") ? u.wtText(Exports.at(s, "loaded_weight_kg")) : "not verified",
                        Py.truthy(Exports.at(p, "valid")) ? "passed" : "FAILED"));
            }
            story.add(dataTable(List.of("Load", "Truck", "Cube utilization", "Units loaded", "Loaded volume", "Loaded weight",
                    "Validation"), rows, new double[] {0.6, 2.6, 1.3, 1.1, 1.4, 1.4, 1.2}));
            story.add(para(plans.size() + " truck loads, overall cube utilization "
                    + Exports.pct(Py.truthy(space) ? Values.dbl(total) / Values.dbl(space) : null)
                    + ". The number of loads is not the number of vehicles needed.", BODY));
        }
        for (int n = 0; n < plans.size(); n++) {
            Map<String, Object> plan = plans.get(n);
            Map<String, Object> truck = Exports.mapAt(plan, "truck");
            if (n != 0 || plans.size() > 1) {
                story.add(new PageBreak());
            }
            story.add(new Para("Load " + Exports.str(Exports.at(plan, "load_number")) + ": " + Exports.str(Exports.at(truck, "name")), H2));
            if (!Py.truthy(Exports.at(plan, "valid"))) {
                story.add(new Para("THIS PLAN FAILED VALIDATION. Do not load from it.", BAD));
            }
            story.add(new Para("Truck information", H2));
            story.add(keyTable(Exports.truckRows(plan, u)));
            story.add(new Para("Utilization", H2));
            story.add(keyTable(Exports.summaryRows(plan, u)));
            Object id = Exports.at(plan, "id");
            byte[] raw = Exports.imageBytes(id instanceof String key ? images.get(key) : null);
            if (raw != null && raw.length > 0) {
                Image image = null;
                try {
                    image = Image.getInstance(raw);
                } catch (IOException | RuntimeException e) {
                    if (startsAsPicture(raw)) {
                        throw new IllegalStateException("The trailer picture is damaged.", e);
                    }
                }
                if (image != null && image.getWidth() > 0 && image.getHeight() > 0) {
                    long w = (long) image.getWidth();
                    long h = (long) image.getHeight();
                    double scale = Math.min(9.4 * INCH / w, 4.6 * INCH / h);
                    story.add(new Para("Trailer view", H2));
                    story.add(new Picture(image, w * scale, h * scale));
                } else {
                    story.add(para("(The trailer picture could not be read.)", BODY));
                }
            }
            story.add(new Para("Validation and warnings", H2));
            List<List<Object>> rows = new ArrayList<>();
            for (Map<String, Object> c : Exports.mapsAt(Exports.mapAt(plan, "validation"), "checks")) {
                boolean ok = Py.truthy(Exports.at(c, "ok"));
                String state = Py.truthy(Exports.at(c, "applies")) ? (ok ? "passed" : "FAILED") : (ok ? "not verified" : "FAILED");
                rows.add(Py.listOf(state, Exports.at(c, "label"), Exports.checkNote(c)));
            }
            story.add(dataTable(List.of("Result", "Check", "Details"), rows, new double[] {1.1, 3.2, 5.3}));
            List<Map<String, Object>> warnings = Exports.mapsAt(plan, "warnings");
            if (!warnings.isEmpty()) {
                story.add(new Spacer(5));
                rows = new ArrayList<>();
                for (Map<String, Object> w : warnings.subList(0, Math.min(120, warnings.size()))) {
                    rows.add(Py.listOf(Exports.at(w, "severity"), Exports.at(w, "message"), Py.or(Exports.at(w, "step"), "")));
                }
                story.add(dataTable(List.of("Severity", "Warning", "Step"), rows, new double[] {0.9, 8.1, 0.6}));
            }
            story.add(new PageBreak());
            story.add(new Para("Loading instructions - load " + Exports.str(Exports.at(plan, "load_number")) + ": "
                    + Exports.str(Exports.at(truck, "name")), H2));
            story.add(para("Load in the order of the steps. Positions are measured from the front wall (cab end), from "
                    + "the left wall (left when standing at the doors, looking in) and from the floor.", BODY));
            story.add(new Spacer(4));
            story.add(dataTable(Exports.STEP_HEADER, Exports.stepRows(plan, u),
                    new double[] {0.4, 0.9, 1.5, 1.2, 0.7, 0.9, 1.5, 1.6, 0.9}));
        }
        List<List<Object>> left = Exports.unplacedRows(project, plans, u);
        story.add(new PageBreak());
        story.add(new Para("Freight not loaded", H2));
        if (!left.isEmpty()) {
            story.add(dataTable(List.of("SKU", "Description", "Remaining quantity", "Dimensions", "Weight", "Reason"), left,
                    new double[] {1.1, 2.3, 0.8, 1.6, 0.9, 2.9}));
        } else {
            story.add(para("Every freight unit is on a truck.", BODY));
        }
        return build(story, Exports.str(name), Exports.str(name) + " - " + Exports.APPLICATION + " " + Exports.VERSION);
    }
}
