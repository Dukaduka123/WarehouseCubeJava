import Foundation

/**
 * The order texts are sorted in: the way a person reads them, with numbers inside a text
 * counted as numbers ("SKU-9" before "SKU-10"). Spaces come before punctuation, punctuation
 * before symbols, symbols before digits and digits before letters; letters follow the
 * language's alphabet, where an accent or the case of a letter only decides between texts
 * that are otherwise the same (lower case first).
 */
public final class NaturalOrder {
    private static let PUNCTUATION: String = "_-,;:!?.'\"()[]{}@*/\\&#%"
    private static let SYMBOLS: String = "`^+<=>|~"

    private static let SPACE: Int = 0
    private static let PUNCT: Int = 1
    private static let SYMBOL: Int = 2
    private static let CURRENCY: Int = 3
    private static let NUMBER: Int = 4
    private static let LETTERS: Int = 5

    private final class Token {
        let kind: Int
        let text: String

        init(_ kind: Int, _ text: String) {
            self.kind = kind
            self.text = text
        }
    }

    private let primary: Collator
    private let secondary: Collator
    private let tertiary: Collator

    public init(_ locale: Locale) {
        primary = Collator(locale, Collator.PRIMARY)
        secondary = Collator(locale, Collator.SECONDARY)
        tertiary = Collator(locale, Collator.TERTIARY)
    }

    private static func kindOf(_ cp: Int) -> Int {
        let type: Unicode.GeneralCategory = jCharType(cp)
        // the white space among the control characters
        if (cp >= 0x09 && cp <= 0x0D) || (cp >= 0x1C && cp <= 0x1F) {
            return SPACE
        }
        switch type {
        case .decimalNumber:
            return NUMBER
        case .uppercaseLetter, .lowercaseLetter, .titlecaseLetter, .modifierLetter, .otherLetter:
            return LETTERS
        case .spaceSeparator, .lineSeparator, .paragraphSeparator:
            return SPACE
        case .nonspacingMark, .spacingMark, .enclosingMark, .letterNumber, .otherNumber:
            return LETTERS
        case .connectorPunctuation, .dashPunctuation, .openPunctuation, .closePunctuation,
             .initialPunctuation, .finalPunctuation, .otherPunctuation:
            return PUNCT
        case .currencySymbol:
            return CURRENCY
        case .mathSymbol, .modifierSymbol, .otherSymbol:
            return SYMBOL
        default:
            return -1                       // control and format characters do not count
        }
    }

    private static func tokens(_ s: String) -> JList<Token> {
        let out = JList<Token>()
        let cps = JList<Int>(jCodePoints(s))
        var i: Int = 0
        while i < cps.size() {
            let kind: Int = kindOf(cps.get(i))
            var next: Int = i + 1
            if kind == NUMBER || kind == LETTERS {
                while next < cps.size() && kindOf(cps.get(next)) == kind {
                    next += 1
                }
                let run: JList<Int> = cps.subList(i, next)
                out.add(Token(kind, kind == NUMBER ? digits(run) : textOf(run)))
            } else if kind >= 0 {
                out.add(Token(kind, textOf(cps.subList(i, next))))
            }
            i = next
        }
        return out
    }

    private static func textOf(_ run: JList<Int>) -> String {
        let sb = StringBuilder()
        for cp in run {
            sb.appendCodePoint(cp)
        }
        return sb.toString()
    }

    /** The digits of a number as plain decimal digits, without leading zeros. */
    private static func digits(_ run: JList<Int>) -> String {
        let sb = StringBuilder()
        for cp in run {
            sb.append(jDigit(cp, 10))
        }
        var start: Int = 0
        while start < sb.length() - 1 && sb.charAt(start) == 48 {       // '0'
            start += 1
        }
        return sb.toString().jSubstring(start)
    }

    private static func rank(_ table: String, _ ch: String) -> Int {
        let at: Int = table.jIndexOf(ch)
        if at >= 0 {
            return at
        }
        return table.jLength() + (jCodePoints(ch).first ?? 0)
    }

    private func first(_ a: Token, _ b: Token) -> Int {
        if a.kind != b.kind {
            return jCompare(a.kind, b.kind)
        }
        switch a.kind {
        case NaturalOrder.NUMBER:
            let la: Int = a.text.jLength()
            let lb: Int = b.text.jLength()
            return la != lb ? jCompare(la, lb) : jCompare(a.text, b.text)
        case NaturalOrder.LETTERS:
            return primary.compare(a.text, b.text)
        case NaturalOrder.PUNCT:
            return jCompare(NaturalOrder.rank(NaturalOrder.PUNCTUATION, a.text), NaturalOrder.rank(NaturalOrder.PUNCTUATION, b.text))
        case NaturalOrder.SYMBOL:
            return jCompare(NaturalOrder.rank(NaturalOrder.SYMBOLS, a.text), NaturalOrder.rank(NaturalOrder.SYMBOLS, b.text))
        case NaturalOrder.SPACE:
            return 0
        default:
            return jCompare(a.text, b.text)
        }
    }

    /** Negative when `a` comes first, positive when `b` does, 0 when they rank the same. */
    public func compare(_ a: String, _ b: String) -> Int {
        let x: JList<Token> = NaturalOrder.tokens(a)
        let y: JList<Token> = NaturalOrder.tokens(b)
        let n: Int = Swift.min(x.size(), y.size())
        for i in 0..<n {
            let c: Int = first(x.get(i), y.get(i))
            if c != 0 {
                return c
            }
        }
        if x.size() != y.size() {
            return jCompare(x.size(), y.size())
        }
        for finer in JList<Collator>.of(secondary, tertiary) {
            for i in 0..<n {
                if x.get(i).kind == NaturalOrder.LETTERS {
                    let c: Int = finer.compare(x.get(i).text, y.get(i).text)
                    if c != 0 {
                        return c
                    }
                }
            }
        }
        return 0
    }

    // PORT: helper. Java's `java.text.Collator` for runs of letters. Foundation's comparison by a
    // locale cannot be asked for one strength alone, and is not the same on every system, so the
    // order is worked out here: by the letters without accents and case (PRIMARY), then by the
    // accents (SECONDARY), then lower case before upper case (TERTIARY). The letters that count as
    // letters of their own in a language are in `ALPHABETS`; pairs of letters that are one letter
    // (the Croatian "nj", the Czech "ch") are sorted as two.
    private final class Collator {
        static let PRIMARY: Int = 0
        static let SECONDARY: Int = 1
        static let TERTIARY: Int = 2

        /** By language: a plain letter, and after the colon the letters that follow it as letters of their own. */
        private static let ALPHABETS: JMap<String, String> = {
            let m = JMap<String, String>()
            for language in ["hr", "bs", "sr", "sl", "sh"] {
                m.put(language, "c:čć d:đ s:š z:ž")
            }
            for language in ["sv", "fi"] {
                m.put(language, "z:åäö")
            }
            for language in ["da", "nb", "nn", "no"] {
                m.put(language, "z:æøå")
            }
            m.put("is", "a:á d:ð e:é i:í o:ó u:ú y:ý z:þæöå")
            m.put("es", "n:ñ")
            m.put("pl", "a:ą c:ć e:ę l:ł n:ń o:ó s:ś z:źż")
            m.put("cs", "c:č r:ř s:š z:ž")
            m.put("sk", "a:ä c:č o:ô s:š z:ž")
            m.put("hu", "o:ö u:ü")
            m.put("ro", "a:ăâ i:î s:șş t:țţ")
            m.put("tr", "c:ç g:ğ h:ı o:ö s:ş u:ü")
            m.put("et", "s:š z:ž w:õäöü")
            m.put("lv", "c:č g:ģ k:ķ l:ļ n:ņ s:š z:ž")
            m.put("lt", "c:č s:š z:ž")
            m.put("sq", "c:ç e:ë")
            return m
        }()

        /** Letters that are written as others with something added: what they are sorted as. */
        private static let WRITTEN_AS: JMap<String, String> = {
            let m = JMap<String, String>()
            m.put("ß", "ss")
            m.put("æ", "ae")
            m.put("œ", "oe")
            m.put("ø", "o")
            m.put("đ", "d")
            m.put("ð", "d")
            m.put("ł", "l")
            m.put("ħ", "h")
            m.put("ı", "i")
            m.put("þ", "th")
            return m
        }()

        /** The commonest accents in their order: acute, grave, breve, circumflex, caron, ring, diaeresis, double acute, tilde, dot. */
        private static let ACCENTS: JList<Int> =
            JList<Int>.of(0x301, 0x300, 0x306, 0x302, 0x30C, 0x30A, 0x308, 0x30B, 0x303, 0x307)

        private let strength: Int
        /** The letters of their own of the language, with their places in the alphabet. */
        private let own = JMap<String, Int>()

        init(_ locale: Locale, _ strength: Int) {
            self.strength = strength
            let language: String = locale.identifier.jReplace("-", "_").jSplit("_").a.first ?? ""
            let alphabet: String = Collator.ALPHABETS.getOrDefault(language, "")
            for group in alphabet.jSplit(" ") {
                let parts: JList<Int> = JList<Int>(jCodePoints(group.precomposedStringWithCanonicalMapping))
                if parts.size() < 3 {
                    continue
                }
                for k in 2..<parts.size() {
                    own.put(jFromCodePoint(parts.get(k)), parts.get(0) * 64 + k - 1)
                }
            }
        }

        private static func isMark(_ cp: Int) -> Bool {
            let type: Unicode.GeneralCategory = jCharType(cp)
            return type == .nonspacingMark || type == .spacingMark || type == .enclosingMark
        }

        /** What a text is compared by at the strength of this collator. */
        private func key(_ text: String) -> JList<Int> {
            let out = JList<Int>()
            for character in text {
                let letter: String = String(character).precomposedStringWithCanonicalMapping
                let lower: String = letter.jToLowerCase()
                if strength == Collator.TERTIARY {
                    out.add(lower == letter ? 0 : 1)
                    continue
                }
                if let place = own.get(lower) {
                    out.add(strength == Collator.PRIMARY ? place : 0)
                    continue
                }
                let other: String? = Collator.WRITTEN_AS.get(lower)
                let plain: String = other ?? lower.decomposedStringWithCanonicalMapping
                for cp in jCodePoints(plain) {
                    let mark: Bool = Collator.isMark(cp)
                    if strength == Collator.PRIMARY {
                        if !mark {
                            out.add(cp * 64)
                        }
                    } else if mark {
                        let at: Int = Collator.ACCENTS.indexOf(cp)
                        out.add(at >= 0 ? at + 1 : cp + 100)
                    } else {
                        out.add(0)
                    }
                }
                if other != nil && strength == Collator.SECONDARY {
                    out.add(99)
                }
            }
            return out
        }

        func compare(_ a: String, _ b: String) -> Int {
            if a == b {
                return 0
            }
            let x: JList<Int> = key(a)
            let y: JList<Int> = key(b)
            let n: Int = Swift.min(x.size(), y.size())
            for i in 0..<n {
                if x.get(i) != y.get(i) {
                    return jCompare(x.get(i), y.get(i))
                }
            }
            return jCompare(x.size(), y.size())
        }
    }
}
