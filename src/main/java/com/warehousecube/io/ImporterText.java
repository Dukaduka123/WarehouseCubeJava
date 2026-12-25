package com.warehousecube.io;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Text handling of the import: white space, case and cutting are done on whole characters
 * (code points) and with the Unicode notion of white space, so that names and messages come out
 * the same for every script.
 */
final class ImporterText {
    private ImporterText() {
    }

    /** White space as a regular expression character class (without the brackets). */
    static final String WS = "\\t-\\r\\x1c-\\x20\\x85\\xa0\\u1680\\u2000-\\u200a\\u2028\\u2029\\u202f\\u205f\\u3000";
    /** Characters that make up a word: letters, numbers and the underscore. */
    static final String WORD = "\\p{L}\\p{N}_";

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

    /** The text without any of the given characters at its ends. */
    static String strip(String s, String chars) {
        int start = 0;
        int end = s.length();
        while (start < end && chars.indexOf(s.charAt(start)) >= 0) {
            start++;
        }
        while (end > start && chars.indexOf(s.charAt(end - 1)) >= 0) {
            end--;
        }
        return s.substring(start, end);
    }

    /** The text without any of the given characters at its end. */
    static String stripEnd(String s, String chars) {
        int end = s.length();
        while (end > 0 && chars.indexOf(s.charAt(end - 1)) >= 0) {
            end--;
        }
        return s.substring(0, end);
    }

    static boolean isBlank(String s) {
        return strip(s).isEmpty();
    }

    static String lower(String s) {
        return s.toLowerCase(Locale.ROOT);
    }

    /** The first {@code n} characters of a text. */
    static String head(String s, int n) {
        if (s.length() <= n) {
            return s;
        }
        if (s.codePointCount(0, s.length()) <= n) {
            return s;
        }
        return s.substring(0, s.offsetByCodePoints(0, n));
    }

    /** The words of a text: the parts between runs of white space. */
    static List<String> words(String s) {
        List<String> out = new ArrayList<>();
        int i = 0;
        int n = s.length();
        while (i < n) {
            int c = s.codePointAt(i);
            if (isSpace(c)) {
                i += Character.charCount(c);
                continue;
            }
            int from = i;
            while (i < n) {
                c = s.codePointAt(i);
                if (isSpace(c)) {
                    break;
                }
                i += Character.charCount(c);
            }
            out.add(s.substring(from, i));
        }
        return out;
    }

    /** Every run of white space replaced by one space. */
    static String collapse(String s) {
        StringBuilder b = new StringBuilder(s.length());
        boolean inSpace = false;
        for (int i = 0; i < s.length(); ) {
            int c = s.codePointAt(i);
            i += Character.charCount(c);
            if (isSpace(c)) {
                if (!inSpace) {
                    b.append(' ');
                }
                inSpace = true;
            } else {
                b.appendCodePoint(c);
                inSpace = false;
            }
        }
        return b.toString();
    }

    // ------------------------------------------------------------------ comparing without case
    private static final Map<Integer, String> FOLD = loadFold();

    private static Map<Integer, String> loadFold() {
        Map<Integer, String> table = new HashMap<>(4096);
        try (InputStream in = ImporterText.class.getResourceAsStream("casefold.txt")) {
            if (in == null) {
                throw new IllegalStateException("The case folding table is missing.");
            }
            BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.US_ASCII));
            for (String line = reader.readLine(); line != null; line = reader.readLine()) {
                if (line.isEmpty() || line.startsWith("#")) {
                    continue;
                }
                String[] parts = line.split(" ");
                StringBuilder to = new StringBuilder();
                for (int i = 1; i < parts.length; i++) {
                    to.appendCodePoint(Integer.parseInt(parts[i], 16));
                }
                table.put(Integer.parseInt(parts[0], 16), to.toString());
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return table;
    }

    /**
     * The text in the form used to compare without regard to case (full Unicode case folding:
     * "Straße" and "STRASSE" give the same text).
     */
    static String casefold(String s) {
        StringBuilder b = null;
        for (int i = 0; i < s.length(); ) {
            int c = s.codePointAt(i);
            String to = FOLD.get(c);
            if (to != null && b == null) {
                b = new StringBuilder(s.length() + 8).append(s, 0, i);
            }
            i += Character.charCount(c);
            if (b != null) {
                if (to != null) {
                    b.append(to);
                } else {
                    b.appendCodePoint(c);
                }
            }
        }
        return b == null ? s : b.toString();
    }

    // ------------------------------------------------------------------ numbers written as text
    /**
     * The whole number a text spells ({@code "12"}, {@code " -3 "}, {@code "1_000"}); null when it is
     * not one or does not fit.
     */
    static Long wholeNumber(String text) {
        String s = strip(text);
        StringBuilder digits = new StringBuilder();
        int i = 0;
        if (i < s.length() && (s.charAt(i) == '+' || s.charAt(i) == '-')) {
            if (s.charAt(i) == '-') {
                digits.append('-');
            }
            i++;
        }
        boolean lastDigit = false;
        boolean any = false;
        while (i < s.length()) {
            int c = s.codePointAt(i);
            i += Character.charCount(c);
            if (c == '_') {
                if (!lastDigit) {
                    return null;
                }
                lastDigit = false;
            } else if (Character.getType(c) == Character.DECIMAL_DIGIT_NUMBER) {
                digits.append((char) ('0' + Character.digit(c, 10)));
                lastDigit = true;
                any = true;
            } else {
                return null;
            }
        }
        if (!any || !lastDigit) {
            return null;
        }
        try {
            return Long.parseLong(digits.toString());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** The digits of any script written as 0 to 9. */
    static String asciiDigits(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); ) {
            int c = s.codePointAt(i);
            i += Character.charCount(c);
            if (c >= 0x80 && Character.getType(c) == Character.DECIMAL_DIGIT_NUMBER) {
                b.append((char) ('0' + Character.digit(c, 10)));
            } else {
                b.appendCodePoint(c);
            }
        }
        return b.toString();
    }
}
