package com.warehousecube.ui.freight;

import java.text.Collator;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The order texts are sorted in: the way a person reads them, with numbers inside a text
 * counted as numbers ("SKU-9" before "SKU-10"). Spaces come before punctuation, punctuation
 * before symbols, symbols before digits and digits before letters; letters follow the
 * language's alphabet, where an accent or the case of a letter only decides between texts
 * that are otherwise the same (lower case first).
 */
final class NaturalOrder {
    private static final String PUNCTUATION = "_-,;:!?.'\"()[]{}@*/\\&#%";
    private static final String SYMBOLS = "`^+<=>|~";

    private static final int SPACE = 0;
    private static final int PUNCT = 1;
    private static final int SYMBOL = 2;
    private static final int CURRENCY = 3;
    private static final int NUMBER = 4;
    private static final int LETTERS = 5;

    private record Token(int kind, String text) {
    }

    private final Collator primary;
    private final Collator secondary;
    private final Collator tertiary;

    NaturalOrder(Locale locale) {
        primary = collator(locale, Collator.PRIMARY);
        secondary = collator(locale, Collator.SECONDARY);
        tertiary = collator(locale, Collator.TERTIARY);
    }

    private static Collator collator(Locale locale, int strength) {
        Collator c = Collator.getInstance(locale);
        c.setStrength(strength);
        c.setDecomposition(Collator.CANONICAL_DECOMPOSITION);
        return c;
    }

    private static int kindOf(int cp) {
        if (Character.isDigit(cp)) {
            return NUMBER;
        }
        if (Character.isLetter(cp)) {
            return LETTERS;
        }
        if (Character.isWhitespace(cp) || Character.isSpaceChar(cp)) {
            return SPACE;
        }
        switch (Character.getType(cp)) {
            case Character.NON_SPACING_MARK, Character.COMBINING_SPACING_MARK, Character.ENCLOSING_MARK, Character.LETTER_NUMBER, Character.OTHER_NUMBER:
                return LETTERS;
            case Character.CONNECTOR_PUNCTUATION, Character.DASH_PUNCTUATION, Character.START_PUNCTUATION, Character.END_PUNCTUATION,
                    Character.INITIAL_QUOTE_PUNCTUATION, Character.FINAL_QUOTE_PUNCTUATION, Character.OTHER_PUNCTUATION:
                return PUNCT;
            case Character.CURRENCY_SYMBOL:
                return CURRENCY;
            case Character.MATH_SYMBOL, Character.MODIFIER_SYMBOL, Character.OTHER_SYMBOL:
                return SYMBOL;
            default:
                return -1;                       // control and format characters do not count
        }
    }

    private static List<Token> tokens(String s) {
        List<Token> out = new ArrayList<>();
        int i = 0;
        while (i < s.length()) {
            int cp = s.codePointAt(i);
            int kind = kindOf(cp);
            int next = i + Character.charCount(cp);
            if (kind == NUMBER || kind == LETTERS) {
                while (next < s.length() && kindOf(s.codePointAt(next)) == kind) {
                    next += Character.charCount(s.codePointAt(next));
                }
                out.add(new Token(kind, kind == NUMBER ? digits(s.substring(i, next)) : s.substring(i, next)));
            } else if (kind >= 0) {
                out.add(new Token(kind, s.substring(i, next)));
            }
            i = next;
        }
        return out;
    }

    /** The digits of a number as plain decimal digits, without leading zeros. */
    private static String digits(String run) {
        StringBuilder sb = new StringBuilder();
        run.codePoints().forEach(cp -> sb.append((char) ('0' + Character.digit(cp, 10))));
        int start = 0;
        while (start < sb.length() - 1 && sb.charAt(start) == '0') {
            start++;
        }
        return sb.substring(start);
    }

    private static int rank(String table, String ch) {
        int at = table.indexOf(ch);
        return at >= 0 ? at : table.length() + ch.codePointAt(0);
    }

    private int first(Token a, Token b) {
        if (a.kind() != b.kind()) {
            return Integer.compare(a.kind(), b.kind());
        }
        switch (a.kind()) {
            case NUMBER:
                return a.text().length() != b.text().length() ? Integer.compare(a.text().length(), b.text().length()) : a.text().compareTo(b.text());
            case LETTERS:
                return primary.compare(a.text(), b.text());
            case PUNCT:
                return Integer.compare(rank(PUNCTUATION, a.text()), rank(PUNCTUATION, b.text()));
            case SYMBOL:
                return Integer.compare(rank(SYMBOLS, a.text()), rank(SYMBOLS, b.text()));
            case SPACE:
                return 0;
            default:
                return a.text().compareTo(b.text());
        }
    }

    /** Negative when {@code a} comes first, positive when {@code b} does, 0 when they rank the same. */
    int compare(String a, String b) {
        List<Token> x = tokens(a);
        List<Token> y = tokens(b);
        int n = Math.min(x.size(), y.size());
        for (int i = 0; i < n; i++) {
            int c = first(x.get(i), y.get(i));
            if (c != 0) {
                return c;
            }
        }
        if (x.size() != y.size()) {
            return Integer.compare(x.size(), y.size());
        }
        for (Collator finer : new Collator[] {secondary, tertiary}) {
            for (int i = 0; i < n; i++) {
                if (x.get(i).kind() == LETTERS) {
                    int c = finer.compare(x.get(i).text(), y.get(i).text());
                    if (c != 0) {
                        return c;
                    }
                }
            }
        }
        return 0;
    }
}
