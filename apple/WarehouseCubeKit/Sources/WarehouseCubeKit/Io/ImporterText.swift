import Foundation

/**
 * Text handling of the import: white space, case and cutting are done on whole characters
 * (code points) and with the Unicode notion of white space, so that names and messages come out
 * the same for every script.
 */
enum ImporterText {

    /** White space as a regular expression character class (without the brackets). */
    static let WS = "\\t-\\r\\x1c-\\x20\\x85\\xa0\\u1680\\u2000-\\u200a\\u2028\\u2029\\u202f\\u205f\\u3000"
    /** Characters that make up a word: letters, numbers and the underscore. */
    static let WORD = "\\p{L}\\p{N}_"

    static func isSpace(_ c: Int) -> Bool {
        if (c >= 0x09 && c <= 0x0D) || (c >= 0x1C && c <= 0x20) || c == 0x85 || c == 0xA0 || c == 0x1680 {
            return true
        }
        if (c >= 0x2000 && c <= 0x200A) || c == 0x2028 || c == 0x2029 || c == 0x202F || c == 0x205F {
            return true
        }
        return c == 0x3000
    }

    // PORT: the Java walks the text a code point at a time. Every character that is white space is
    // a single UTF-16 unit, and no half of a surrogate pair is one, so `strip` and `words` look at
    // the units and cut at the same places.

    /** The text without the white space at its ends. */
    static func strip(_ s: String) -> String {
        let u = Array(s.utf16)
        var start = 0
        var end = u.count
        while start < end {
            if !isSpace(Int(u[start])) {
                break
            }
            start += 1
        }
        while end > start {
            if !isSpace(Int(u[end - 1])) {
                break
            }
            end -= 1
        }
        if start == 0 && end == u.count {
            return s
        }
        return String(decoding: u[start..<end], as: UTF16.self)
    }

    /** The text without any of the given characters at its ends. */
    static func strip(_ s: String, _ chars: String) -> String {
        let u = Array(s.utf16)
        let given = Array(chars.utf16)
        var start = 0
        var end = u.count
        while start < end && given.contains(u[start]) {
            start += 1
        }
        while end > start && given.contains(u[end - 1]) {
            end -= 1
        }
        return String(decoding: u[start..<end], as: UTF16.self)
    }

    /** The text without any of the given characters at its end. */
    static func stripEnd(_ s: String, _ chars: String) -> String {
        let u = Array(s.utf16)
        let given = Array(chars.utf16)
        var end = u.count
        while end > 0 && given.contains(u[end - 1]) {
            end -= 1
        }
        return String(decoding: u[0..<end], as: UTF16.self)
    }

    static func isBlank(_ s: String) -> Bool {
        return strip(s).isEmpty
    }

    static func lower(_ s: String) -> String {
        return s.jToLowerCase()
    }

    /** The first `n` characters of a text. */
    static func head(_ s: String, _ n: Int) -> String {
        if s.jLength() <= n {
            return s
        }
        let points = s.unicodeScalars
        guard let to = points.index(points.startIndex, offsetBy: n, limitedBy: points.endIndex) else {
            return s
        }
        if to == points.endIndex {
            return s
        }
        var view = String.UnicodeScalarView()
        view.append(contentsOf: points[points.startIndex..<to])
        return String(view)
    }

    /** The words of a text: the parts between runs of white space. */
    static func words(_ s: String) -> JList<String> {
        let out = JList<String>()
        let u = Array(s.utf16)
        var i = 0
        let n = u.count
        while i < n {
            if isSpace(Int(u[i])) {
                i += 1
                continue
            }
            let from = i
            while i < n {
                if isSpace(Int(u[i])) {
                    break
                }
                i += 1
            }
            out.add(String(decoding: u[from..<i], as: UTF16.self))
        }
        return out
    }

    /** Every run of white space replaced by one space. */
    static func collapse(_ s: String) -> String {
        let b = StringBuilder()
        var inSpace = false
        for c in jCodePoints(s) {
            if isSpace(c) {
                if !inSpace {
                    b.append(UInt16(32))                     // ' '
                }
                inSpace = true
            } else {
                b.appendCodePoint(c)
                inSpace = false
            }
        }
        return b.toString()
    }

    // ------------------------------------------------------------------ comparing without case
    /**
     * The text in the form used to compare without regard to case (full Unicode case folding:
     * "Straße" and "STRASSE" give the same text).
     */
    // PORT: the Java class reads its own copy of the folding table (`io/casefold.txt`). It has the
    // same rows as the one of `core`, which `Labels` holds, and the folding is the same.
    static func casefold(_ s: String) throws -> String {
        return try Labels.casefold(s)
    }

    // ------------------------------------------------------------------ numbers written as text
    /**
     * The whole number a text spells (`"12"`, `" -3 "`, `"1_000"`); null when it is
     * not one or does not fit.
     */
    static func wholeNumber(_ text: String) throws -> Int? {
        let s = jCodePoints(strip(text))
        let digits = StringBuilder()
        var i = 0
        if i < s.count && (s[i] == 43 || s[i] == 45) {       // '+', '-'
            if s[i] == 45 {
                digits.append(UInt16(45))
            }
            i += 1
        }
        var lastDigit = false
        var anyDigit = false
        while i < s.count {
            let c = s[i]
            i += 1
            if c == 95 {                                     // '_'
                if !lastDigit {
                    return nil
                }
                lastDigit = false
            } else if jCharType(c) == .decimalNumber {
                digits.append(UInt16(48 + jDigit(c, 10)))    // '0'
                lastDigit = true
                anyDigit = true
            } else {
                return nil
            }
        }
        if !anyDigit || !lastDigit {
            return nil
        }
        do {
            return try jParseLong(digits.toString())
        } catch is NumberFormatException {
            return nil
        }
    }

    /** The digits of any script written as 0 to 9. */
    static func asciiDigits(_ s: String) -> String {
        let b = StringBuilder()
        for c in jCodePoints(s) {
            if c >= 0x80 && jCharType(c) == .decimalNumber {
                b.append(UInt16(48 + jDigit(c, 10)))         // '0'
            } else {
                b.appendCodePoint(c)
            }
        }
        return b.toString()
    }
}
