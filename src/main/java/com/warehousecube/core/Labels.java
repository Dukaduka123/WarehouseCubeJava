package com.warehousecube.core;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/**
 * Text rules for labels, barcodes and the keys freight records are matched by: runs of white
 * space count as one blank, and upper and lower case are the same letter in every script
 * (full case folding: "Straße" and "STRASSE" are the same).
 */
final class Labels {
    private Labels() {
    }

    /** Code point to the text it folds to, for every character that does not fold to itself. */
    private static final Map<Integer, String> FOLD = load();

    private static Map<Integer, String> load() {
        Map<Integer, String> out = new HashMap<>(2048);
        try (InputStream in = Labels.class.getResourceAsStream("casefold.txt")) {
            if (in == null) {
                throw new IllegalStateException("The case folding table is missing.");
            }
            BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.US_ASCII));
            String row;
            while ((row = r.readLine()) != null) {
                if (row.isEmpty()) {
                    continue;
                }
                int tab = row.indexOf('\t');
                StringBuilder to = new StringBuilder();
                for (String hex : row.substring(tab + 1).split(" ")) {
                    to.appendCodePoint(Integer.parseInt(hex, 16));
                }
                out.put(Integer.parseInt(row.substring(0, tab), 16), to.toString());
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out;
    }

    /** The text with every character folded, for comparing without regard to case. */
    static String casefold(String s) {
        StringBuilder b = null;
        for (int i = 0; i < s.length(); ) {
            int c = s.codePointAt(i);
            String to = FOLD.get(c);
            if (to != null && b == null) {
                b = new StringBuilder(s.length() + 8).append(s, 0, i);
            }
            if (b != null) {
                if (to != null) {
                    b.append(to);
                } else {
                    b.appendCodePoint(c);
                }
            }
            i += Character.charCount(c);
        }
        return b == null ? s : b.toString();
    }

    /** Every run of white space replaced by one blank. */
    static String collapse(String s) {
        StringBuilder b = new StringBuilder(s.length());
        boolean inRun = false;
        for (int i = 0; i < s.length(); ) {
            int c = s.codePointAt(i);
            i += Character.charCount(c);
            if (Values.isSpace(c)) {
                if (!inRun) {
                    b.append(' ');
                }
                inRun = true;
            } else {
                b.appendCodePoint(c);
                inRun = false;
            }
        }
        return b.toString();
    }

    /** The first {@code n} characters (code points) of the text. */
    static String first(String s, int n) {
        if (s.length() <= n) {
            return s;
        }
        return s.codePointCount(0, s.length()) <= n ? s : s.substring(0, s.offsetByCodePoints(0, n));
    }
}
