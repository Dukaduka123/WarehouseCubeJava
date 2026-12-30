import Foundation

/**
 * The loading report as a PDF. The pages are laid out here, line by line and row by row, so that
 * a report has the same lines, the same rows on every page and the same number of pages wherever
 * it is made: text is measured with the widths of the built-in Helvetica fonts, lines break at
 * the last word that fits (the spaces of a line may shrink by a twentieth), a word wider than its
 * column is cut, tables break between rows and repeat their header, and a block that does not fit
 * the rest of a page moves to the next.
 */
enum ExportsPdf {

    // ------------------------------------------------------------------- fonts and widths
    static let HELVETICA: Int = 0
    static let BOLD: Int = 1
    static let SYMBOL: Int = 2
    static let DINGBATS: Int = 3
    static let FONT_NAMES: JList<String> = JList<String>.of("Helvetica", "Helvetica-Bold", "Symbol", "ZapfDingbats")

    // PORT: helper. What Java's static block reads: the widths and the codes together.
    private final class Tables {
        let widths: JList<JList<Int>> = JList<JList<Int>>()
        let codes: JList<JMap<Int, Int>> = JList<JMap<Int, Int>>()
    }

    // PORT: `try!`, because a `static let` cannot throw; the table is part of the program and every
    // row of it is a row of numbers.
    private static let TABLES: Tables = try! load()

    private static let WIDTHS: JList<JList<Int>> = TABLES.widths
    /** For every font: the code of each character it can write. */
    static let CODES: JList<JMap<Int, Int>> = TABLES.codes

    // PORT: Java reads the table from the resource file `pdf-metrics.txt` that lies beside the class
    // (and stops with "pdf-metrics.txt is missing" when it is not there). The package has no resource
    // files, so the rows of that file are here, in `METRICS` at the end of this file, row for row;
    // they are read the same way.
    private static func load() throws -> Tables {
        let tables = Tables()
        let encodings = JMap<String, JMap<Int, Int>>()
        let encodingOf = JList<String>(repeating: "", count: 4)
        let widths = JMap<Int, JList<Int>>()
        var font = -1
        var encoding: String = ""
        for line in METRICS.jSplit("\n") {
            if line.hasPrefix("#") || line.isEmpty {
                continue
            }
            let parts: JList<String> = line.jSplit(" ")
            if parts[0] == "font" {
                font = FONT_NAMES.indexOf(try parts.getChecked(1))
                encodingOf[font] = try parts.getChecked(2)
            } else if parts[0] == "widths" {
                let w = JList<Int>(repeating: 0, count: 256)
                for i in 0..<256 {
                    w[i] = try jParseInt(parts.getChecked(i + 1))
                }
                widths.put(font, w)
            } else if parts[0] == "encoding" {
                encoding = try parts.getChecked(1)
            } else {
                let codes = JMap<Int, Int>()
                for pair in parts {
                    let colon: Int = pair.jIndexOf(":")
                    let character: Int = try jParseInt(pair.jSubstring(0, colon), 16)
                    let code: Int = try jParseInt(pair.jSubstring(colon + 1), 16)
                    codes.put(character, code)
                }
                encodings.put(encoding, codes)
            }
        }
        for i in 0..<4 {
            tables.widths.add(try jNeed(widths.get(i)))
            tables.codes.add(try jNeed(encodings.get(encodingOf[i])))
        }
        return tables
    }

    /** A piece of text in one font, as the codes of that font. */
    final class Run {
        let font: Int
        let codes: [UInt8]

        init(_ font: Int, _ codes: [UInt8]) {
            self.font = font
            self.codes = codes
        }
    }

    /**
     * Text as runs of codes: in the font asked for where it has the character, otherwise in
     * Symbol, otherwise in ZapfDingbats; a character none of them has is a filled square.
     */
    static func runs(_ text: String, _ font: Int) -> JList<Run> {
        let out = JList<Run>()
        var current: [UInt8] = []
        var currentFont = -1
        for c in jCodePoints(text) {
            var f: Int = font
            var code: Int? = CODES.get(font).get(c)
            if code == nil && font < SYMBOL {
                f = SYMBOL
                code = CODES.get(SYMBOL).get(c)
                if code == nil {
                    f = DINGBATS
                    code = CODES.get(DINGBATS).get(c)
                }
            }
            if code == nil {
                f = DINGBATS
                code = 110                                   // 'n'
            }
            if f != currentFont && current.count > 0 {
                out.add(Run(currentFont, current))
                current = []
            }
            currentFont = f
            current.append(UInt8(truncatingIfNeeded: code ?? 110))
        }
        if current.count > 0 {
            out.add(Run(currentFont, current))
        }
        return out
    }

    /** The width of a text in points. */
    static func stringWidth(_ text: String, _ font: Int, _ size: Double) -> Double {
        var total = 0
        for r in runs(text, font) {
            let w: JList<Int> = WIDTHS.get(r.font)
            for b in r.codes {
                total += w[Int(b)]
            }
        }
        return Double(total) * 0.001 * size
    }

    // ------------------------------------------------------------------------- white space
    private static func wsc(_ c: Int) -> Bool {
        if (c >= 0x09 && c <= 0x0D) || (c >= 0x1C && c <= 0x20) || c == 0x85 {
            return true
        }
        if c == 0x1680 || (c >= 0x2000 && c <= 0x200B) || c == 0x2028 || c == 0x2029 {
            return true
        }
        return c == 0x202F || c == 0x205F || c == 0x3000
    }

    private static func strip(_ s: String, _ left: Bool, _ right: Bool) -> String {
        let points: [Int] = jCodePoints(s)
        var start = 0
        var end: Int = points.count
        while left && start < end && wsc(points[start]) {
            start += 1
        }
        while right && end > start && wsc(points[end - 1]) {
            end -= 1
        }
        if start == 0 && end == points.count {
            return s
        }
        let b = StringBuilder()
        for i in start..<end {
            b.appendCodePoint(points[i])
        }
        return b.toString()
    }

    /**
     * The words of a text. Text with a no-break space is cut at runs of white space other than the
     * no-break space (an empty piece stands before a leading and after a trailing run); any other
     * text is cut at white space of every kind.
     */
    static func split(_ text: String) -> JList<String> {
        let out = JList<String>()
        let nbsp: Bool = text.jIndexOf(UInt16(0xA0)) >= 0
        let word = StringBuilder()
        var inSpace = false
        for c in jCodePoints(text) {
            let space: Bool = nbsp ? wsc(c) : Values.isSpace(c)
            if space {
                if !inSpace && (nbsp || word.length() > 0) {
                    out.add(word.toString())
                    word.setLength(0)
                }
                inSpace = true
            } else {
                inSpace = false
                word.appendCodePoint(c)
            }
        }
        if nbsp || word.length() > 0 {
            out.add(word.toString())
        }
        return out
    }

    /** The text with every run of white space as one blank and none at the ends, line by line. */
    static func clean(_ text: String) -> String {
        let out = StringBuilder()
        for line in text.jSplit("\n", -1) {
            let cleaned = StringBuilder()
            for word in split(strip(line, true, true)) {
                if !word.isEmpty {
                    if cleaned.length() > 0 {
                        cleaned.append(" ")
                    }
                    cleaned.append(word)
                }
            }
            if cleaned.length() > 0 {
                if out.length() > 0 {
                    out.append(" ")
                }
                out.append(cleaned)
            }
        }
        return out.toString()
    }

    // -------------------------------------------------------------------------- paragraphs
    /** The look of a paragraph: font, size, line height, space above and below, colour. */
    final class Look {
        let font: Int
        let size: Double
        let leading: Double
        let before: Double
        let after: Double
        let color: String

        init(_ font: Int, _ size: Double, _ leading: Double, _ before: Double, _ after: Double, _ color: String) {
            self.font = font
            self.size = size
            self.leading = leading
            self.before = before
            self.after = after
            self.color = color
        }
    }

    static let SMALL: Look = Look(HELVETICA, 7.5, 9, 6, 0, "0 0 0")
    static let BODY: Look = Look(HELVETICA, 9, 11.5, 6, 0, "0 0 0")
    static let H1: Look = Look(BOLD, 18, 22, 0, 4, "0 0 0")
    static let H2: Look = Look(BOLD, 12.5, 18, 10, 4, "0 0 0")
    /** The titles of the columns of a list are set like its other cells. */
    static let TH: Look = SMALL
    static let BAD: Look = Look(BOLD, 9, 11.5, 6, 0, "1 0 0")

    /** A line of a paragraph: its text, the width left over, and the number its blanks are counted as. */
    final class Line {
        let text: String
        let extra: Double
        let blanks: Int

        init(_ text: String, _ extra: Double, _ blanks: Int) {
            self.text = text
            self.extra = extra
            self.blanks = blanks
        }
    }

    private static func count(_ s: String, _ c: UInt16) -> Int {
        var n = 0
        for u in s.utf16 {
            if u == c {
                n += 1
            }
        }
        return n
    }

    private static func special(_ c: UInt16) -> Bool {
        return c == 38 || c == 60 || c == 62 || c == 34 || c == 39        // '&' '<' '>' '"' '\''
    }

    /** The stretches of a text between the characters `& < > " '`, and each of those by itself. */
    static func pieces(_ text: String) -> JList<String> {
        let out = JList<String>()
        let b = StringBuilder()
        for c in text.utf16 {
            if special(c) {
                if b.length() > 0 {
                    out.add(b.toString())
                    b.setLength(0)
                }
                out.add(jChar(c))
            } else {
                b.append(c)
            }
        }
        if b.length() > 0 {
            out.add(b.toString())
        }
        return out
    }

    private static func dropSoftHyphens(_ word: String) -> String {
        return word.jIndexOf(UInt16(0xAD)) >= 0 ? word.jReplace("\u{00ad}", "") : word
    }

    /** Breaks a text into the lines of a column `maxWidth` wide. */
    static func breakLines(_ raw: String, _ look: Look, _ maxWidth: Double) -> JList<Line> {
        let text: String = clean(raw)
        let pieces: JList<String> = ExportsPdf.pieces(text)
        if pieces.isEmpty() {
            return JList<Line>()
        }
        return pieces.size() == 1 ? breakPlain(text, look, maxWidth) : breakPieces(pieces, look, maxWidth)
    }

    private static let WHOLE: Int = 0
    private static let CUT: Int = 1
    private static let CUT_END: Int = 2

    /**
     * A word of a line. `breaks` are the places where a soft hyphen allows it to be divided
     * (null for a word without any).
     */
    private final class Word {
        let s: String
        let kind: Int
        let breaks: JList<Int>?

        init(_ s: String, _ kind: Int, _ breaks: JList<Int>?) {
            self.s = s
            self.kind = kind
            self.breaks = breaks
        }

        convenience init(_ s: String, _ kind: Int) {
            self.init(s, kind, nil)
        }
    }

    /** A word with soft hyphens: its text without them, and where they stood. */
    private static func hyphenated(_ word: String) -> Word {
        let parts: JList<String> = word.jSplit("\u{00ad}", -1)
        if parts.length == 1 {
            return Word(word, WHOLE, JList<Int>())
        }
        let breaks = JList<Int>()
        var at = 0
        for i in 0..<(parts.length - 1) {
            at += parts[i].jLength()
            breaks.add(at)
        }
        return Word(jJoin("", parts), WHOLE, breaks)
    }

    /** The width of the part of a word before its first soft hyphen, as the last division attempt found it. */
    private static var firstPartWidth: Double = 0

    /**
     * Divides a word at the last soft hyphen before which it still fits (`base` is taken
     * already, `limit` is the room): the part before it with a hyphen, and the rest. Null
     * when it fits at none.
     */
    private static func divide(_ word: Word, _ base: Double, _ limit: Double, _ font: Int, _ size: Double) -> JList<Word>? {
        firstPartWidth = Double(jIntMax)
        let breaks: JList<Int> = word.breaks ?? JList<Int>()
        let s: String = word.s
        var i: Int = breaks.size() - 1
        while i >= 0 {
            let head: String = s.jSubstring(0, breaks.get(i))
            let width: Double = stringWidth(head, font, size)
            if i == 0 {
                firstPartWidth = width
            }
            if base + width <= limit {
                let rest = StringBuilder()
                for j in i..<breaks.size() {
                    if j > i {
                        rest.append(UInt16(0xAD))
                    }
                    let to: Int = j + 1 < breaks.size() ? breaks.get(j + 1) : s.jLength()
                    rest.append(s.jSubstring(breaks.get(j), to))
                }
                let out = JList<Word>()
                out.add(Word(head + "-", WHOLE, breaks.subList(0, i)))
                out.add(hyphenated(rest.toString()))
                return out
            }
            i -= 1
        }
        return nil
    }

    /** A word wider than a line, cut into parts that fit; the first part goes on a line `lineWidth` full. */
    private static func cutWord(_ w: String, _ lineWidthGiven: Double, _ maxWidth: Double, _ font: Int, _ size: Double) -> JList<Word> {
        var lineWidth: Double = lineWidthGiven
        let out = JList<Word>()
        let part = StringBuilder()
        for c in jCodePoints(w) {
            let cw: Double = stringWidth(jFromCodePoint(c), font, size)
            var newLineWidth: Double = lineWidth + cw
            if newLineWidth > maxWidth && (part.length() > 0 || cw <= maxWidth) {
                out.add(Word(part.toString(), CUT))
                newLineWidth = cw
                part.setLength(0)
            }
            part.appendCodePoint(c)
            lineWidth = newLineWidth
        }
        out.add(Word(part.toString(), CUT_END))
        return out
    }

    // PORT: helper. Java's `list.addAll(0, others)`.
    private static func addAllFirst<T>(_ list: JList<T>, _ others: JList<T>) {
        list.a.insert(contentsOf: others.a, at: 0)
    }

    private static func plainLine(_ extra: Double, _ words: JList<String>) -> Line {
        let text: String = jJoin(" ", words)
        return Line(text, extra, words.size() + count(text, 0xA0) - 1)
    }

    /** Text without any of `& < > " '`: words are measured whole. */
    private static func breakPlain(_ given: String, _ look: Look, _ maxWidth: Double) -> JList<Line> {
        let lines = JList<Line>()
        let text: String = strip(given, true, true)
        if text.isEmpty {
            return lines
        }
        let font: Int = look.font
        let size: Double = look.size
        let words = JList<Word>()
        for w in split(text) {
            words.add(Word(w, WHOLE))
        }
        let spaceWidth: Double = stringWidth(" ", font, size)
        let shrink: Double = 0.05 * spaceWidth
        let hyphenWidth: Double = stringWidth("-", font, size)
        var line = JList<String>()
        var currentWidth: Double = -spaceWidth
        var forced = false
        while !words.isEmpty() {
            var word: Word = words.removeAt(0)
            if word.s.isEmpty && word.kind != WHOLE {
                forced = true
            } else if word.s.jIndexOf(UInt16(0xAD)) >= 0 {
                word = hyphenated(word.s)
            }
            let wordWidth: Double = stringWidth(word.s, font, size)
            var newWidth: Double = currentWidth + spaceWidth + wordWidth
            let limit: Double = maxWidth + shrink * Double(line.size())
            var skip = false
            if newWidth > limit && !forced && word.kind != CUT {
                if word.breaks != nil {
                    let base: Double = currentWidth + spaceWidth + hyphenWidth - 1e-8
                    if let divided = divide(word, base, limit, font, size) {
                        addAllFirst(words, divided)
                        forced = true
                        continue
                    }
                    if !line.isEmpty() && firstPartWidth + hyphenWidth + 1e-8 <= maxWidth
                            && divide(word, 0 + hyphenWidth - 1e-8, maxWidth, font, size) != nil {
                        words.insert(0, word)
                        forced = true
                        skip = true
                        newWidth = currentWidth
                    }
                }
                if word.kind == WHOLE && !forced && wordWidth > maxWidth {
                    addAllFirst(words, cutWord(word.s, currentWidth + spaceWidth, maxWidth, font, size))
                    forced = true
                    continue
                }
            }
            if newWidth <= limit || line.isEmpty() || forced {
                if !skip && !word.s.isEmpty {
                    line.add(word.s)
                }
                if forced {
                    forced = false
                    lines.add(plainLine(maxWidth - newWidth, line))
                    line = JList<String>()
                    currentWidth = -spaceWidth
                } else {
                    currentWidth = newWidth
                }
            } else {
                lines.add(plainLine(maxWidth - currentWidth, line))
                line = JList<String>()
                line.add(word.s)
                currentWidth = wordWidth
            }
        }
        if !line.isEmpty() {
            lines.add(plainLine(maxWidth - currentWidth, line))
        }
        return lines
    }

    private static let PART: Int = 1
    private static let LAST: Int = 2
    private static let LAST_SPACED: Int = 3

    /** A word made of pieces of text: its width, whether a blank follows, and whether it is part of a cut word. */
    private final class Parts {
        var width: Double = 0
        let parts: JList<String> = JList<String>()
        var spaced: Bool = false
        var cut: Int = 0
        var lineEnd: Bool = false
    }

    private static func plainSpace(_ c: UInt16) -> Bool {
        return c == 32 || (c >= 9 && c <= 13)
    }

    private static func partWords(_ pieces: JList<String>, _ font: Int, _ size: Double) -> JList<Parts> {
        let out = JList<Parts>()
        var w = Parts()
        var atStart = true
        for piece in pieces {
            var text: String = piece
            if atStart {
                text = strip(text, true, false)
                if text.isEmpty {
                    continue
                }
                atStart = false
            }
            let s: JList<String> = split(text)
            if plainSpace(text.jCharAt(0)) || s.isEmpty() {
                var spacedBefore = false
                if !w.parts.isEmpty() {
                    out.add(w)
                    w = Parts()
                    spacedBefore = false
                } else {
                    spacedBefore = !out.isEmpty() && out.get(out.size() - 1).spaced
                }
                if !spacedBefore {
                    s.insert(0, "")
                } else if s.isEmpty() {
                    continue
                }
            }
            for word in s.subList(0, s.size() - 1) {
                let part: String = dropSoftHyphens(word)
                w.parts.add(part)
                w.width += stringWidth(part, font, size)
                w.spaced = true
                out.add(w)
                w = Parts()
            }
            let part: String = dropSoftHyphens(s.get(s.size() - 1))
            w.parts.add(part)
            w.width += stringWidth(part, font, size)
            if plainSpace(text.jCharAt(text.jLength() - 1)) {
                w.spaced = true
                out.add(w)
                w = Parts()
            }
        }
        if !w.parts.isEmpty() {
            out.add(w)
        }
        if out.isEmpty() {
            let empty = Parts()
            empty.parts.add("")
            out.add(empty)
        }
        return out
    }

    private static func cutParts(_ w: Parts, _ firstWidth: Double, _ maxWidthNext: Double, _ font: Int, _ size: Double) -> JList<Parts> {
        var maxWidth: Double = firstWidth
        let out = JList<Parts>()
        var current = Parts()
        var lineWidth: Double = 0
        let text = StringBuilder()
        var wordWidth: Double = 0
        var from = 0
        for p in 0..<w.parts.size() {
            let points: [Int] = jCodePoints(w.parts.get(p))
            let steps: Int = points.isEmpty ? 1 : points.count
            for k in 0..<steps {
                var c: String = ""
                var cw: Double = 0
                if !points.isEmpty {
                    c = jFromCodePoint(points[k])
                    cw = stringWidth(c, font, size)
                }
                var newLineWidth: Double = lineWidth + cw
                let tooLong: Bool = newLineWidth > maxWidth && (wordWidth != 0 || cw <= maxWidthNext)
                if p != from || tooLong {
                    current.parts.add(text.toString())
                    if tooLong {
                        current.width = wordWidth
                        current.cut = PART
                        out.add(current)
                        maxWidth = maxWidthNext
                        current = Parts()
                        newLineWidth = cw
                        wordWidth = 0
                    }
                    text.setLength(0)
                    from = p
                }
                wordWidth += cw
                text.append(c)
                lineWidth = newLineWidth
            }
        }
        current.parts.add(text.toString())
        current.width = wordWidth
        current.cut = w.spaced ? LAST_SPACED : LAST
        current.spaced = w.spaced
        out.add(current)
        return out
    }

    private static func partsLine(_ extra: Double, _ words: Int, _ texts: JList<StringBuilder>) -> Line {
        let all = StringBuilder()
        var nbsp = 0
        for t in texts {
            all.append(t)
            nbsp += count(t.toString(), 0xA0)
        }
        return Line(all.toString(), extra, words + nbsp - 1)
    }

    private static func endsWithBlank(_ b: StringBuilder) -> Bool {
        return b.length() > 0 && b.charAt(b.length() - 1) == 32
    }

    /** Text with some of `& < > " '`: it is measured in the pieces around those characters. */
    private static func breakPieces(_ pieces: JList<String>, _ look: Look, _ maxWidth: Double) -> JList<Line> {
        let font: Int = look.font
        let size: Double = look.size
        let lines = JList<Line>()
        let queue: JList<Parts> = partWords(pieces, font, size)
        let blank: Double = stringWidth(" ", font, size)
        var words = JList<StringBuilder>()
        var g = StringBuilder()
        var n = 0
        var spaceWidth: Double = 0
        var currentWidth: Double = 0
        while !queue.isEmpty() {
            let w: Parts = queue.removeAt(0)
            if words.isEmpty() {
                n = 0
                spaceWidth = 0
                currentWidth = 0
            }
            let wordWidth: Double = w.width
            let newWidth: Double = wordWidth > 0 ? currentWidth + spaceWidth + wordWidth : currentWidth
            let lineBreak: Bool = w.lineEnd
            var limit: Double = maxWidth
            var spaceShrink: Double = spaceWidth
            for wi in words {
                let ns: Int = count(wi.toString(), 32)
                if ns != 0 {
                    spaceShrink += Double(ns) * blank
                }
            }
            spaceShrink *= 0.05
            limit += spaceShrink
            if !lineBreak && newWidth > limit && w.cut != LAST && w.cut == 0 && wordWidth > maxWidth {
                let cut: JList<Parts> = cutParts(w, maxWidth - spaceWidth - currentWidth, maxWidth, font, size)
                let end = Parts()
                end.parts.add("")
                end.lineEnd = true
                addAllFirst(queue, cut)
                queue.insert(1, end)
                continue
            }
            let endLine: Bool = (newWidth > limit && n > 0) || lineBreak
            if !endLine {
                let first: String = w.parts.get(0)
                if !first.isEmpty {
                    n += 1
                }
                if words.isEmpty() {
                    g = StringBuilder(first)
                    words.add(g)
                } else if spaceWidth != 0 {
                    if !endsWithBlank(g) {
                        g.append(" ").append(first)
                    } else {
                        g.append(first)
                    }
                } else {
                    g.append(first)
                }
                spaceWidth = w.spaced ? blank : 0
                var more = false
                for part in w.parts.subList(1, w.parts.size()) {
                    g = StringBuilder(part)
                    if !part.isEmpty {
                        more = true
                    }
                    words.add(g)
                }
                if first.isEmpty && more {
                    n += 1
                }
                currentWidth = newWidth
            } else {
                if lineBreak {
                    words.add(StringBuilder())
                }
                lines.add(partsLine(maxWidth - currentWidth, n, words))
                words = JList<StringBuilder>()
                if lineBreak {
                    continue
                }
                spaceWidth = w.spaced ? blank : 0
                currentWidth = wordWidth
                n = 1
                for part in w.parts {
                    g = StringBuilder(part)
                    words.add(g)
                }
            }
        }
        if !words.isEmpty() {
            lines.add(partsLine(maxWidth - currentWidth, n, words))
        }
        return lines
    }

    // ------------------------------------------------------------------------------ drawing
    /** A number as it is written into the page: at most six decimals, none that are not needed. */
    static func num(_ x: Double) -> String {
        if x == x.rounded(.towardZero) && abs(x) < 1e15 {
            // PORT: a whole number needs none of the exact decimals below, and most are whole
            return String(Int(x))
        }
        let s: String = JDecimal(x).setScale(6, .halfEven).stripTrailingZeros().plain()
        // `JDecimal` keeps no sign
        return x < 0 && s != "0" ? "-" + s : s
    }

    /** The page being written. */
    private final class Canvas {
        let cb: PdfWriter

        init(_ cb: PdfWriter) {
            self.cb = cb
        }

        func op(_ s: String) {
            cb.setLiteral(s + "\n")
        }

        func save() {
            op("q")
        }

        func restore() {
            op("Q")
        }

        func translate(_ x: Double, _ y: Double) {
            op("1 0 0 1 " + ExportsPdf.num(x) + " " + ExportsPdf.num(y) + " cm")
        }

        func font(_ number: Int, _ size: Double) {
            cb.setFontAndSize(number, size)
        }

        // PORT: helper. Java's `String.format("%03o", c)`.
        private func octal(_ c: UInt8) -> String {
            return String(c >> 6) + String((c >> 3) & 7) + String(c & 7)
        }

        /** Shows a text at the current text position, changing the font for characters the font lacks. */
        func show(_ text: String, _ number: Int, _ size: Double) {
            var current: Int = number
            for r in ExportsPdf.runs(text, number) {
                if r.font != current {
                    font(r.font, size)
                    current = r.font
                }
                let b = StringBuilder("(")
                for c in r.codes {
                    if c == 92 || c == 40 || c == 41 {       // '\\' '(' ')'
                        b.append("\\").append(UInt16(c))
                    } else if c < 32 || c > 126 {
                        b.append("\\").append(octal(c))
                    } else {
                        b.append(UInt16(c))
                    }
                }
                cb.setLiteral(b.append(") Tj ").toString())
            }
            if current != number {
                font(number, size)
            }
        }
    }

    // ---------------------------------------------------------------------------- flowables
    /** Something that takes a place in the column of a page. */
    // PORT: an abstract class in Java; `wrap` and `draw` are overridden by every kind.
    private class Flow {
        var postponed: Bool = false

        func before() -> Double {
            return 0
        }

        func after() -> Double {
            return 0
        }

        /** {width, height} in a column `width` wide. */
        func wrap(_ width: Double, _ height: Double) -> JList<Double> {
            return JList<Double>.of(width, height)
        }

        /** The parts when cut to the height that is left, or nothing when it cannot be cut there. */
        func split(_ width: Double, _ height: Double) -> JList<Flow> {
            return JList<Flow>()
        }

        /** Draws it with its lower left corner at the origin. */
        func draw(_ c: Canvas) {
        }

        /** How far it is moved to the right when the column is `spare` wider than it. */
        func shift(_ spare: Double) -> Double {
            return 0
        }
    }

    private final class PageBreak: Flow {
        override func wrap(_ width: Double, _ height: Double) -> JList<Double> {
            return JList<Double>.of(width, height)
        }

        override func draw(_ c: Canvas) {
        }
    }

    private final class Spacer: Flow {
        let height: Double

        init(_ height: Double) {
            self.height = height
        }

        override func wrap(_ width: Double, _ h: Double) -> JList<Double> {
            return JList<Double>.of(1, height)
        }

        override func draw(_ c: Canvas) {
        }
    }

    private final class Para: Flow {
        let text: String
        let look: Look
        var lines: JList<Line>? = nil
        var height: Double = 0
        var width: Double = 0

        init(_ text: String, _ look: Look) {
            self.text = text
            self.look = look
        }

        override func before() -> Double {
            return look.before
        }

        override func after() -> Double {
            return look.after
        }

        /** The lines in a column `w` wide. */
        private func broken(_ w: Double) -> JList<Line> {
            if let known = lines, w == width {
                return known
            }
            let made: JList<Line> = ExportsPdf.breakLines(text, look, w)
            lines = made
            return made
        }

        override func wrap(_ w: Double, _ h: Double) -> JList<Double> {
            let all: JList<Line> = broken(w)
            width = w
            height = Double(all.size()) * look.leading
            return JList<Double>.of(w, height)
        }

        override func split(_ w: Double, _ availHeight: Double) -> JList<Flow> {
            if ExportsPdf.pieces(ExportsPdf.clean(text)).isEmpty() || w < 1e-6 || availHeight < 1e-6 {
                return JList<Flow>()
            }
            _ = wrap(w, availHeight)
            let all: JList<Line> = broken(w)
            let s: Int = jInt(availHeight / look.leading)
            if s <= 1 {
                return JList<Flow>()
            }
            if all.size() <= s {
                return JList<Flow>.of(self)
            }
            let first = Para(text, look)
            first.lines = all.subList(0, s)
            first.width = w
            let rest = Para(text, Look(look.font, look.size, look.leading, look.before, look.after, look.color))
            rest.lines = all.subList(s, all.size())
            rest.width = w
            return JList<Flow>.of(first, rest)
        }

        override func draw(_ c: Canvas) {
            guard let all = lines, !all.isEmpty() else {
                return
            }
            c.save()
            c.op(look.color + " rg")
            c.op("BT 1 0 0 1 0 " + ExportsPdf.num(height - look.size) + " Tm")
            c.font(look.font, look.size)
            c.op(ExportsPdf.num(look.leading) + " TL")
            for line in all {
                let simple: Bool = line.extra > -1e-8 || line.blanks <= 0
                if !simple {
                    c.op(ExportsPdf.num(line.extra / Double(line.blanks)) + " Tw")
                }
                c.show(line.text, look.font, look.size)
                c.op("T*")
                if !simple {
                    c.op("0 Tw")
                }
            }
            c.op("ET")
            c.restore()
        }
    }

    private final class Picture: Flow {
        let image: PdfImage
        let width: Double
        let height: Double

        init(_ image: PdfImage, _ width: Double, _ height: Double) {
            self.image = image
            self.width = width
            self.height = height
        }

        override func wrap(_ w: Double, _ h: Double) -> JList<Double> {
            return JList<Double>.of(width, height)
        }

        override func shift(_ spare: Double) -> Double {
            return 0.5 * spare
        }

        override func draw(_ c: Canvas) {
            c.save()
            c.op(ExportsPdf.num(width) + " 0 0 " + ExportsPdf.num(height) + " 0 0 cm")
            c.cb.addImage(image)
            c.restore()
        }
    }

    private static let GRID: String = ".788235 .803922 .827451"
    private static let PAD_X: Double = 6
    private static let PAD_Y: Double = 2

    /**
     * A table of paragraphs. A list table has a blue header row that is repeated on every page, a
     * grid and rows shaded in turn; a table of facts has a shaded first column and a line under
     * every row.
     */
    private final class Table: Flow {
        let colWidths: JList<Double>
        let rows: JList<JList<Para>>
        let list: Bool
        /** Whether this is the rest of a table that began on an earlier page. */
        var continued: Bool = false
        var measured: Bool = false
        var rowHeights: JList<Double> = JList<Double>()
        var rowTops: JList<Double> = JList<Double>()
        var height: Double = 0
        var width: Double = 0

        init(_ colWidths: JList<Double>, _ rows: JList<JList<Para>>, _ list: Bool) {
            self.colWidths = colWidths
            self.rows = rows
            self.list = list
        }

        override func wrap(_ w: Double, _ h: Double) -> JList<Double> {
            if !measured {
                measured = true
                rowHeights = JList<Double>(repeating: 0.0, count: rows.size())
                for i in 0..<rows.size() {
                    var tallest: Double = 0
                    let row: JList<Para> = rows.get(i)
                    for j in 0..<row.length {
                        let room: Double = colWidths[j] - ExportsPdf.PAD_X - ExportsPdf.PAD_X
                        var t: Double = row[j].wrap(room, 72000)[1]
                        t += ExportsPdf.PAD_Y + ExportsPdf.PAD_Y
                        if t > tallest {
                            tallest = t
                        }
                    }
                    rowHeights[i] = tallest
                }
                rowTops = JList<Double>(repeating: 0.0, count: rows.size() + 1)
                var total: Double = 0
                var c: Double = 0
                var i: Int = rows.size() - 1
                while i >= 0 {
                    rowTops[i + 1] = total
                    let y: Double = rowHeights[i] - c
                    let t: Double = total + y
                    c = (t - total) - y
                    total = t
                    i -= 1
                }
                rowTops[0] = total
                height = total
                width = 0
                for cw in colWidths {
                    width = width + cw
                }
            }
            return JList<Double>.of(width, height)
        }

        override func shift(_ spare: Double) -> Double {
            return 0.5 * spare
        }

        override func split(_ w: Double, _ availHeight: Double) -> JList<Flow> {
            _ = wrap(w, availHeight)
            var h: Double = 0
            var n = 0
            for rh in rowHeights {
                if h + rh > availHeight {
                    break
                }
                h = h + rh
                n += 1
            }
            let again: Int = list ? 1 : 0
            if n <= again {
                return JList<Flow>()
            }
            if n == rows.size() {
                return JList<Flow>.of(self)
            }
            let first = Table(colWidths, rows.subList(0, n), list)
            let rest: JList<JList<Para>> = rows.subList(0, again)
            rest.addAll(rows.subList(n, rows.size()))
            let second = Table(colWidths, rest, list)
            second.continued = true
            return JList<Flow>.of(first, second)
        }

        override func draw(_ c: Canvas) {
            let nRows: Int = rows.size()
            let wide: String = ExportsPdf.num(width)
            c.save()
            if list {
                c.op(".109804 .392157 .815686 rg")
                let headHeight: String = ExportsPdf.num(rowTops[1] - rowTops[0])
                c.op("n 0 " + ExportsPdf.num(rowTops[0]) + " " + wide + " " + headHeight + " re f*")
                var y0: Double = rowTops[1]
                for i in 1..<Swift.max(1, nRows) {
                    let h: Double = rowHeights[i]
                    c.op((i % 2 == 1 ? "1 1 1" : ".964706 .968627 .972549") + " rg")
                    c.op("n 0 " + ExportsPdf.num(y0) + " " + wide + " " + ExportsPdf.num(-h) + " re f*")
                    y0 = y0 - h
                }
            } else {
                c.op(".941176 .945098 .952941 rg")
                let all: String = ExportsPdf.num(rowTops[nRows] - rowTops[0])
                c.op("n 0 " + ExportsPdf.num(rowTops[0]) + " " + ExportsPdf.num(colWidths[0]) + " " + all + " re f*")
            }
            c.op("0 0 0 rg")
            c.op("BT")
            c.font(ExportsPdf.HELVETICA, 10)
            c.op("12 TL ET")
            for i in 0..<nRows {
                let row: JList<Para> = rows.get(i)
                var x: Double = 0
                for j in 0..<row.length {
                    let p: Para = row[j]
                    var y: Double = rowTops[i + 1] + rowHeights[i] - ExportsPdf.PAD_Y
                    y += p.before()
                    y -= p.before()
                    y -= p.height
                    c.save()
                    c.translate(x + ExportsPdf.PAD_X, y)
                    p.draw(c)
                    c.restore()
                    x = x + colWidths[j]
                }
            }
            c.save()
            c.op("1 J")
            c.op("1 j")
            c.op(ExportsPdf.GRID + " RG")
            c.op(".25 w")
            if list {
                line(c, 0, height, width, height)
                line(c, 0, 0, width, 0)
                line(c, 0, 0, 0, height)
                line(c, width, 0, width, height)
                for i in 1..<Swift.max(1, nRows) {
                    line(c, 0, rowTops[i], width, rowTops[i])
                }
                var x: Double = 0
                for j in 0..<(colWidths.length - 1) {
                    x = x + colWidths[j]
                    line(c, x, 0, x, height)
                }
            } else {
                if continued {
                    line(c, 0, height, width, height)
                }
                for i in 1..<(nRows + 1) {
                    line(c, 0, rowTops[i], width, rowTops[i])
                }
            }
            c.restore()
            c.restore()
        }

        private func line(_ c: Canvas, _ x0: Double, _ y0: Double, _ x1: Double, _ y1: Double) {
            let from: String = ExportsPdf.num(x0) + " " + ExportsPdf.num(y0)
            let to: String = ExportsPdf.num(x1) + " " + ExportsPdf.num(y1)
            c.op("n " + from + " m " + to + " l S")
        }
    }

    // ------------------------------------------------------------------------------- pages
    private static let INCH: Double = 72.0
    private static let PAGE_WIDTH: Double = 11 * INCH
    private static let PAGE_HEIGHT: Double = 8.5 * INCH

    /** Lays the blocks out down the pages and writes the document. */
    private static func build(_ story: JList<Flow>, _ title: String, _ footer: String) throws -> [UInt8] {
        let leftMargin: Double = 0.6 * INCH
        let rightMargin: Double = 0.6 * INCH
        let topMargin: Double = 0.5 * INCH
        let bottomMargin: Double = 0.6 * INCH
        let frameWidth: Double = PAGE_WIDTH - leftMargin - rightMargin
        let frameHeight: Double = PAGE_HEIGHT - topMargin - bottomMargin
        let x2: Double = leftMargin + frameWidth
        let y2: Double = bottomMargin + frameHeight
        let bottom: Double = bottomMargin + 6
        let availWidth: Double = x2 - leftMargin - 6 - 6
        let left: Double = leftMargin + 6
        let top: Double = y2 - 6

        let document = PdfWriter(PAGE_WIDTH, PAGE_HEIGHT, FONT_NAMES)
        document.addTitle(title)
        document.addAuthor(Exports.APPLICATION)
        let canvas = Canvas(document)
        var page = 1
        ExportsPdf.footer(canvas, footer, page)
        var y: Double = top
        var atTop = true
        var prevAfter: Double = 0

        let queue = JList<Flow>(story)
        while !queue.isEmpty() {
            var f: Flow = queue.removeAt(0)
            var newPage = false
            if f is PageBreak {
                newPage = true
            } else {
                let s: Double = atTop ? 0 : jMax(f.before() - prevAfter, 0)
                var placed: Double? = place(f, canvas, y, bottom, s, left, availWidth)
                if placed == nil {
                    let parts: JList<Flow> = f.split(availWidth, y - bottom - s)
                    if !parts.isEmpty() {
                        let first: Flow = parts.get(0)
                        placed = place(first, canvas, y, bottom, s, left, availWidth)
                        if placed == nil {
                            throw IllegalStateException("A block of the report could not be divided on page " + String(page) + ".")
                        }
                        var i: Int = parts.size() - 1
                        while i >= 1 {
                            queue.insert(0, parts.get(i))
                            i -= 1
                        }
                        f = first
                    } else {
                        if f.postponed {
                            throw IllegalStateException("A block of the report is too large for page " + String(page) + ".")
                        }
                        f.postponed = true
                        queue.insert(0, f)
                        newPage = true
                    }
                }
                if let reached = placed {
                    let ny: Double = reached - f.after()
                    prevAfter = f.after()
                    if ny != y {
                        atTop = false
                    }
                    y = ny
                }
            }
            if newPage {
                document.newPage()
                page += 1
                ExportsPdf.footer(canvas, footer, page)
                y = top
                atTop = true
                prevAfter = 0
            }
        }
        return document.close(try Exports.clock())
    }

    /** Draws a block under what is on the page already; null when there is no room for it. */
    // PORT: the place reached, which Java wraps in an array to have null as well.
    private static func place(_ f: Flow, _ canvas: Canvas, _ from: Double, _ bottom: Double, _ s: Double, _ left: Double,
                              _ availWidth: Double) -> Double? {
        var y: Double = from
        var h: Double = y - bottom - s
        if !(h > 0) {
            return nil
        }
        let size: JList<Double> = f.wrap(availWidth, h)
        h = size[1] + s
        y -= h
        if y < bottom - 1e-6 {
            return nil
        }
        canvas.save()
        canvas.translate(left + f.shift(availWidth - size[0]), y)
        f.draw(canvas)
        canvas.restore()
        return y
    }

    private static func footer(_ c: Canvas, _ text: String, _ page: Int) {
        c.save()
        c.op("BT")
        c.font(HELVETICA, 7)
        c.op("8.4 TL ET")
        c.op(".352941 .376471 .411765 rg")
        c.op("BT 1 0 0 1 " + num(0.6 * INCH) + " " + num(0.35 * INCH) + " Tm")
        c.show(text, HELVETICA, 7)
        c.op("T* ET")
        let number: String = "Page " + String(page)
        let x: Double = PAGE_WIDTH - 0.6 * INCH - stringWidth(number, HELVETICA, 7)
        c.op("BT 1 0 0 1 " + num(x) + " " + num(0.35 * INCH) + " Tm")
        c.show(number, HELVETICA, 7)
        c.op("T* ET")
        c.restore()
    }

    // ------------------------------------------------------------------------------ pictures
    // PORT: the 32 bits as a number that is never negative (in Java a length above 2^31 is below 0).
    private static func be32(_ b: [UInt8], _ at: Int) -> Int {
        let high: Int = Int(b[at]) << 24 | Int(b[at + 1]) << 16
        return high | Int(b[at + 2]) << 8 | Int(b[at + 3])
    }

    /**
     * Whether data that cannot be shown still begins like a picture: a PNG whose parts are sound up
     * to the picture data, or the opening of a GIF or BMP file. Such a picture is damaged further
     * on, which nothing can be printed from.
     */
    static func startsAsPicture(_ raw: [UInt8]) -> Bool {
        let png: [UInt8] = [0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A]
        if raw.count >= 8 && [UInt8](raw[0..<8]) == png {
            var at = 8
            var header = false
            while true {
                if at + 8 > raw.count {
                    return false
                }
                let length: Int = be32(raw, at)
                let type = [UInt8](raw[(at + 4)..<(at + 8)])
                if type == jUtf8("IDAT") {
                    return header
                }
                if length > jIntMax || at + 12 + length > raw.count {
                    return false
                }
                let crc: UInt32 = JZip.crc32([UInt8](raw[(at + 4)..<(at + 8 + length)]))
                let critical: Bool = raw[at + 4] & 0x20 == 0
                if critical && Int(crc) != be32(raw, at + 8 + length) {
                    return false
                }
                if type == jUtf8("IHDR") {
                    header = true
                } else if type == jUtf8("IEND") {
                    return false
                }
                at += 12 + length
            }
        }
        if raw.count >= 13 && [UInt8](raw[0..<4]) == jUtf8("GIF8") && (raw[4] == 55 || raw[4] == 57) && raw[5] == 97 {
            return true
        }
        return raw.count >= 26 && raw[0] == 66 && raw[1] == 77            // 'B' 'M'
    }

    // -------------------------------------------------------------------------------- report
    private static func para(_ text: Any?, _ look: Look) -> Para {
        let given: Any? = jValue(text)
        return Para(given == nil ? "" : Exports.str(given), look)
    }

    private static func keyTable(_ rows: JList<PyList>) throws -> Table {
        let cells = JList<JList<Para>>()
        for r in rows {
            let first: Any? = try r.getChecked(0)
            let second: Any? = try r.getChecked(1)
            cells.add(JList<Para>.of(para(first, BODY), para(second, BODY)))
        }
        return Table(JList<Double>.of(2.4 * INCH, 7.2 * INCH), cells, false)
    }

    private static func dataTable(_ header: JList<String>, _ rows: JList<PyList>, _ widths: JList<Double>) -> Table {
        let cells = JList<JList<Para>>()
        let head = JList<Para>()
        for title in header {
            head.add(para(title, TH))
        }
        cells.add(head)
        for r in rows {
            let row = JList<Para>()
            for item in r {
                row.add(para(item, SMALL))
            }
            cells.add(row)
        }
        let cols = JList<Double>()
        for w in widths {
            cols.add(w * INCH)
        }
        return Table(cols, cells, true)
    }

    static func report(_ project: PyDict, _ planIds: Any?, _ units: PyDict?, _ given: PyDict?) throws -> [UInt8] {
        let u = Exports.Units(units)
        let plans: PyList = try Exports.selectedPlans(project, planIds)
        let planMaps: JList<PyDict> = try Py.maps(plans)
        let images: PyDict = given ?? PyDict()
        let name: Any? = Py.or(project.get("name"), "Loading plan")
        let story = JList<Flow>()
        story.add(Para(try Py.s(name), H1))
        let created: String = try "Loading report - created " + Exports.stamp()
        story.add(para(created + " with " + Exports.APPLICATION + " " + Exports.VERSION, BODY))
        story.add(para(Exports.DISCLAIMER, SMALL))
        story.add(Spacer(6))
        if plans.size() > 1 {
            try overview(story, planMaps, u)
        }
        for n in 0..<planMaps.size() {
            let plan: PyDict = planMaps.get(n)
            let truck: PyDict = try Exports.mapAt(plan, "truck")
            if n != 0 || plans.size() > 1 {
                story.add(PageBreak())
            }
            let number: String = try Exports.str(Exports.at(plan, "load_number"))
            let truckName: String = try Exports.str(Exports.at(truck, "name"))
            story.add(Para("Load " + number + ": " + truckName, H2))
            if try !Py.truthy(Exports.at(plan, "valid")) {
                story.add(Para("THIS PLAN FAILED VALIDATION. Do not load from it.", BAD))
            }
            story.add(Para("Truck information", H2))
            story.add(try keyTable(Exports.truckRows(plan, u)))
            story.add(Para("Utilization", H2))
            story.add(try keyTable(Exports.summaryRows(plan, u)))
            let id: Any? = try Exports.at(plan, "id")
            var source: Any? = nil
            if let key = id as? String {
                source = images.get(key)
            }
            if let raw = try Exports.imageBytes(source), raw.count > 0 {
                try picture(story, raw)
            }
            story.add(Para("Validation and warnings", H2))
            var rows = JList<PyList>()
            for c in try Exports.mapsAt(Exports.mapAt(plan, "validation"), "checks") {
                let ok: Bool = try Py.truthy(Exports.at(c, "ok"))
                var state: String = ok ? "not verified" : "FAILED"
                if try Py.truthy(Exports.at(c, "applies")) {
                    state = ok ? "passed" : "FAILED"
                }
                rows.add(Py.listOf(state, try Exports.at(c, "label"), try Exports.checkNote(c)))
            }
            story.add(dataTable(JList<String>.of("Result", "Check", "Details"), rows, JList<Double>.of(1.1, 3.2, 5.3)))
            let warnings: JList<PyDict> = try Exports.mapsAt(plan, "warnings")
            if !warnings.isEmpty() {
                story.add(Spacer(5))
                rows = JList<PyList>()
                for w in warnings.subList(0, Swift.min(120, warnings.size())) {
                    let severity: Any? = try Exports.at(w, "severity")
                    let message: Any? = try Exports.at(w, "message")
                    let step: Any? = try Py.or(Exports.at(w, "step"), "")
                    rows.add(Py.listOf(severity, message, step))
                }
                story.add(dataTable(JList<String>.of("Severity", "Warning", "Step"), rows, JList<Double>.of(0.9, 8.1, 0.6)))
            }
            story.add(PageBreak())
            story.add(Para("Loading instructions - load " + number + ": " + truckName, H2))
            let order: String = "Load in the order of the steps. Positions are measured from the front wall (cab end), from "
                    + "the left wall (left when standing at the doors, looking in) and from the floor."
            story.add(para(order, BODY))
            story.add(Spacer(4))
            let stepWidths: JList<Double> = JList<Double>.of(0.4, 0.9, 1.5, 1.2, 0.7, 0.9, 1.5, 1.6, 0.9)
            story.add(dataTable(Exports.STEP_HEADER, try Exports.stepRows(plan, u), stepWidths))
        }
        let left: JList<PyList> = try Exports.unplacedRows(project, plans, u)
        story.add(PageBreak())
        story.add(Para("Freight not loaded", H2))
        if !left.isEmpty() {
            let header = JList<String>.of("SKU", "Description", "Remaining quantity", "Dimensions", "Weight", "Reason")
            story.add(dataTable(header, left, JList<Double>.of(1.1, 2.3, 0.8, 1.6, 0.9, 2.9)))
        } else {
            story.add(para("Every freight unit is on a truck.", BODY))
        }
        let shown: String = Exports.str(name)
        return try build(story, shown, shown + " - " + Exports.APPLICATION + " " + Exports.VERSION)
    }

    // PORT: helper. The part of `report` for more than one truck load, which stands in it in Java.
    private static func overview(_ story: JList<Flow>, _ plans: JList<PyDict>, _ u: Exports.Units) throws {
        let loaded = PyList()
        let usable = PyList()
        let rows = JList<PyList>()
        for p in plans {
            let s: PyDict = try Exports.mapAt(p, "summary")
            loaded.add(try Exports.at(s, "loaded_volume_m3"))
            usable.add(try Exports.at(s, "usable_volume_m3"))
        }
        let total: Any = try Values.sum(loaded)
        let space: Any = try Values.sum(usable)
        story.add(Para("All truck loads", H2))
        for p in plans {
            let s: PyDict = try Exports.mapAt(p, "summary")
            let number: Any? = try Exports.at(p, "load_number")
            let truck: Any? = try Exports.at(Exports.mapAt(p, "truck"), "name")
            let cube: String = try Exports.pct(Exports.at(s, "cube_utilization"))
            let units: Any? = try Exports.at(s, "loaded_units")
            let volume: String = try u.volText(Exports.at(s, "loaded_volume_m3"))
            var weight: String = "not verified"
            if try Py.eq(Exports.at(s, "weight_status"), "known") {
                weight = try u.wtText(Exports.at(s, "loaded_weight_kg"))
            }
            let state: String = try Py.truthy(Exports.at(p, "valid")) ? "passed" : "FAILED"
            rows.add(Py.listOf(number, truck, cube, units, volume, weight, state))
        }
        let header = JList<String>.of("Load", "Truck", "Cube utilization", "Units loaded", "Loaded volume", "Loaded weight",
                "Validation")
        story.add(dataTable(header, rows, JList<Double>.of(0.6, 2.6, 1.3, 1.1, 1.4, 1.4, 1.2)))
        var share: Double? = nil
        if Py.truthy(space) {
            let a: Double = try Values.dbl(total)
            let b: Double = try Values.dbl(space)
            share = a / b
        }
        let overall: String = try String(plans.size()) + " truck loads, overall cube utilization " + Exports.pct(share)
        story.add(para(overall + ". The number of loads is not the number of vehicles needed.", BODY))
    }

    // PORT: helper. The part of `report` for the picture of a trailer, which stands in it in Java.
    private static func picture(_ story: JList<Flow>, _ raw: [UInt8]) throws {
        var image: PdfImage? = nil
        do {
            image = try PdfImage.getInstance(raw)
        } catch let e as JException {
            if startsAsPicture(raw) {
                throw IllegalStateException("The trailer picture is damaged.", e)
            }
        }
        if let shown = image, shown.width > 0 && shown.height > 0 {
            let w: Double = Double(shown.width)
            let h: Double = Double(shown.height)
            let scale: Double = jMin(9.4 * INCH / w, 4.6 * INCH / h)
            story.add(Para("Trailer view", H2))
            story.add(Picture(shown, w * scale, h * scale))
        } else {
            story.add(para("(The trailer picture could not be read.)", BODY))
        }
    }

    // --------------------------------------------------------------------------------- table
    // PORT: the rows of the resource file `pdf-metrics.txt`, unchanged.
    private static let METRICS: String = """
        # Character widths (thousandths of the font size, by code 0..255) and character codes of the
        # built-in PDF fonts of the loading report. Written by parity/make_io_exports_golden.py.
        font Helvetica WinAnsiEncoding
        widths 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 278 278 355 556 556 889 667 191 333 333 389 584 278 333 278 278 556 556 556 556 556 556 556 556 556 556 278 278 584 584 584 556 1015 667 667 722 722 667 611 778 722 278 500 667 556 833 722 778 667 778 722 667 611 722 667 944 667 667 611 278 278 278 469 556 333 556 556 500 556 556 278 556 556 222 222 500 222 833 556 556 556 556 333 500 278 556 500 722 500 500 500 334 260 334 584 350 556 350 222 556 333 1000 556 556 333 1000 667 333 1000 350 611 350 350 222 222 333 333 350 556 1000 333 1000 500 333 944 350 500 667 278 333 556 556 556 556 260 556 333 737 370 556 584 333 737 333 400 584 333 333 333 556 537 278 333 333 365 556 834 834 834 611 667 667 667 667 667 667 1000 722 667 667 667 667 278 278 278 278 722 722 778 778 778 778 778 584 778 722 722 722 722 667 667 611 556 556 556 556 556 556 889 500 556 556 556 556 278 278 278 278 556 556 556 556 556 556 556 584 611 556 556 556 556 500 556 500
        font Helvetica-Bold WinAnsiEncoding
        widths 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 278 333 474 556 556 889 722 238 333 333 389 584 278 333 278 278 556 556 556 556 556 556 556 556 556 556 333 333 584 584 584 611 975 722 722 722 722 667 611 778 722 278 556 722 611 833 722 778 667 778 722 667 611 722 667 944 667 667 611 333 278 333 584 556 333 556 611 556 611 556 333 611 611 278 278 556 278 889 611 611 611 611 389 556 333 611 556 778 556 556 500 389 280 389 584 350 556 350 278 556 500 1000 556 556 333 1000 667 333 1000 350 611 350 350 278 278 500 500 350 556 1000 333 1000 556 333 944 350 500 667 278 333 556 556 556 556 280 556 333 737 370 556 584 333 737 333 400 584 333 333 333 611 556 278 333 333 365 556 834 834 834 611 722 722 722 722 722 722 1000 722 667 667 667 667 278 278 278 278 722 722 778 778 778 778 778 584 778 722 722 722 722 667 667 611 556 556 556 556 556 556 889 556 556 556 556 556 278 278 278 278 611 611 611 611 611 611 611 584 611 611 611 611 611 556 611 556
        font Symbol SymbolEncoding
        widths 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 250 333 713 500 549 833 778 439 333 333 500 549 250 549 250 278 500 500 500 500 500 500 500 500 500 500 278 278 549 549 549 444 549 722 667 722 612 611 763 603 722 333 631 722 686 889 722 722 768 741 556 592 611 690 439 768 645 795 611 333 863 333 658 500 500 631 549 549 494 439 521 411 603 329 603 549 549 576 521 549 549 521 549 603 439 576 713 686 493 686 494 480 200 480 549 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 750 620 247 549 167 713 500 753 753 753 753 1042 987 603 987 603 400 549 411 549 549 713 494 460 549 549 549 549 1000 603 1000 658 823 686 795 987 768 768 823 768 768 713 713 713 713 713 713 713 768 713 790 790 890 823 549 250 713 603 603 1042 987 603 987 603 494 329 790 790 786 713 384 384 384 384 384 384 494 494 494 494 0 329 274 686 686 686 384 384 384 384 384 384 494 494 494 0
        font ZapfDingbats ZapfDingbatsEncoding
        widths 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 278 974 961 974 980 719 789 790 791 690 960 939 549 855 911 933 911 945 974 755 846 762 761 571 677 763 760 759 754 494 552 537 577 692 786 788 788 790 793 794 816 823 789 841 823 833 816 831 923 744 723 749 790 792 695 776 768 792 759 707 708 682 701 826 815 789 789 707 687 696 689 786 787 713 791 785 791 873 761 762 762 759 759 892 892 788 784 438 138 277 415 392 392 668 668 0 390 390 317 317 276 276 509 509 410 410 234 234 334 334 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 732 544 544 910 667 760 760 776 595 694 626 788 788 788 788 788 788 788 788 788 788 788 788 788 788 788 788 788 788 788 788 788 788 788 788 788 788 788 788 788 788 788 788 788 788 788 788 788 788 788 788 894 838 1016 458 748 924 748 918 927 928 928 834 873 828 924 924 917 930 931 463 883 836 836 867 867 696 696 874 0 874 760 946 771 865 771 888 967 888 831 873 927 970 918 0
        encoding WinAnsiEncoding
        20:20 21:21 22:22 23:23 24:24 25:25 26:26 27:27 28:28 29:29 2a:2a 2b:2b 2c:2c 2d:2d 2e:2e 2f:2f 30:30 31:31 32:32 33:33 34:34 35:35 36:36 37:37 38:38 39:39 3a:3a 3b:3b 3c:3c 3d:3d 3e:3e 3f:3f 40:40 41:41 42:42 43:43 44:44 45:45 46:46 47:47 48:48 49:49 4a:4a 4b:4b 4c:4c 4d:4d 4e:4e 4f:4f 50:50 51:51 52:52 53:53 54:54 55:55 56:56 57:57 58:58 59:59 5a:5a 5b:5b 5c:5c 5d:5d 5e:5e 5f:5f 60:60 61:61 62:62 63:63 64:64 65:65 66:66 67:67 68:68 69:69 6a:6a 6b:6b 6c:6c 6d:6d 6e:6e 6f:6f 70:70 71:71 72:72 73:73 74:74 75:75 76:76 77:77 78:78 79:79 7a:7a 7b:7b 7c:7c 7d:7d 7e:7e a0:20 a1:a1 a2:a2 a3:a3 a4:a4 a5:a5 a6:a6 a7:a7 a8:a8 a9:a9 aa:aa ab:ab ac:ac ad:ad ae:ae af:af b0:b0 b1:b1 b2:b2 b3:b3 b4:b4 b5:b5 b6:b6 b7:b7 b8:b8 b9:b9 ba:ba bb:bb bc:bc bd:bd be:be bf:bf c0:c0 c1:c1 c2:c2 c3:c3 c4:c4 c5:c5 c6:c6 c7:c7 c8:c8 c9:c9 ca:ca cb:cb cc:cc cd:cd ce:ce cf:cf d0:d0 d1:d1 d2:d2 d3:d3 d4:d4 d5:d5 d6:d6 d7:d7 d8:d8 d9:d9 da:da db:db dc:dc dd:dd de:de df:df e0:e0 e1:e1 e2:e2 e3:e3 e4:e4 e5:e5 e6:e6 e7:e7 e8:e8 e9:e9 ea:ea eb:eb ec:ec ed:ed ee:ee ef:ef f0:f0 f1:f1 f2:f2 f3:f3 f4:f4 f5:f5 f6:f6 f7:f7 f8:f8 f9:f9 fa:fa fb:fb fc:fc fd:fd fe:fe ff:ff 152:8c 153:9c 160:8a 161:9a 178:9f 17d:8e 17e:9e 192:83 2c6:88 2dc:98 2013:96 2014:97 2018:91 2019:92 201a:82 201c:93 201d:94 201e:84 2020:86 2021:87 2022:7f 2026:85 2030:89 2039:8b 203a:9b 20ac:80 2122:99
        encoding SymbolEncoding
        20:20 21:21 23:23 25:25 26:26 28:28 29:29 2b:2b 2c:2c 2e:2e 2f:2f 30:30 31:31 32:32 33:33 34:34 35:35 36:36 37:37 38:38 39:39 3a:3a 3b:3b 3c:3c 3d:3d 3e:3e 3f:3f 5b:5b 5d:5d 5f:5f 7b:7b 7c:7c 7d:7d ac:d8 b0:b0 b1:b1 b5:6d d7:b4 f7:b8 192:a6 391:41 392:42 393:47 394:44 395:45 396:5a 397:48 398:51 399:49 39a:4b 39b:4c 39c:4d 39d:4e 39e:58 39f:4f 3a0:50 3a1:52 3a3:53 3a4:54 3a5:55 3a6:46 3a7:43 3a8:59 3a9:57 3b1:61 3b2:62 3b3:67 3b4:64 3b5:65 3b6:7a 3b7:68 3b8:71 3b9:69 3ba:6b 3bb:6c 3bc:6d 3bd:6e 3be:78 3bf:6f 3c0:70 3c1:72 3c2:56 3c3:73 3c4:74 3c5:75 3c6:66 3c7:63 3c8:79 3c9:77 3d1:4a 3d2:a1 3d5:6a 3d6:76 2022:b7 2026:bc 2032:a2 2033:b2 2044:a4 20ac:a0 2111:c1 2118:c3 211c:c2 2126:57 2135:c0 2190:ac 2191:ad 2192:ae 2193:af 2194:ab 21b5:bf 21d0:dc 21d1:dd 21d2:de 21d3:df 21d4:db 2200:22 2202:b6 2203:24 2205:c6 2206:44 2207:d1 2208:ce 2209:cf 220b:27 220f:d5 2211:e5 2212:2d 2217:2a 221a:d6 221d:b5 221e:a5 2220:d0 2227:d9 2228:da 2229:c7 222a:c8 222b:f2 2234:5c 223c:7e 2245:40 2248:bb 2260:b9 2261:ba 2264:a3 2265:b3 2282:cc 2283:c9 2284:cb 2286:cd 2287:ca 2295:c5 2297:c4 22a5:5e 22c5:d7 2320:f3 2321:f5 2329:e1 232a:f1 25ca:e0 2660:aa 2663:a7 2665:a9 2666:a8 f6d9:d3 f6da:d2 f6db:d4 f8e5:60 f8e6:bd f8e7:be f8e8:e2 f8e9:e3 f8ea:e4 f8eb:e6 f8ec:e7 f8ed:e8 f8ee:e9 f8ef:ea f8f0:eb f8f1:ec f8f2:ed f8f3:ee f8f4:ef f8f5:f4 f8f6:f6 f8f7:f7 f8f8:f8 f8f9:f9 f8fa:fa f8fb:fb f8fc:fc f8fd:fd f8fe:fe
        encoding ZapfDingbatsEncoding
        20:20 2192:d5 2194:d6 2195:d7 2460:ac 2461:ad 2462:ae 2463:af 2464:b0 2465:b1 2466:b2 2467:b3 2468:b4 2469:b5 25a0:6e 25b2:73 25bc:74 25c6:75 25cf:6c 25d7:77 2605:48 260e:25 261b:2a 261e:2b 2660:ab 2663:a8 2665:aa 2666:a9 2701:21 2702:22 2703:23 2704:24 2706:26 2707:27 2708:28 2709:29 270c:2c 270d:2d 270e:2e 270f:2f 2710:30 2711:31 2712:32 2713:33 2714:34 2715:35 2716:36 2717:37 2718:38 2719:39 271a:3a 271b:3b 271c:3c 271d:3d 271e:3e 271f:3f 2720:40 2721:41 2722:42 2723:43 2724:44 2725:45 2726:46 2727:47 2729:49 272a:4a 272b:4b 272c:4c 272d:4d 272e:4e 272f:4f 2730:50 2731:51 2732:52 2733:53 2734:54 2735:55 2736:56 2737:57 2738:58 2739:59 273a:5a 273b:5b 273c:5c 273d:5d 273e:5e 273f:5f 2740:60 2741:61 2742:62 2743:63 2744:64 2745:65 2746:66 2747:67 2748:68 2749:69 274a:6a 274b:6b 274d:6d 274f:6f 2750:70 2751:71 2752:72 2756:76 2758:78 2759:79 275a:7a 275b:7b 275c:7c 275d:7d 275e:7e 2761:a1 2762:a2 2763:a3 2764:a4 2765:a5 2766:a6 2767:a7 2768:80 2769:81 276a:82 276b:83 276c:84 276d:85 276e:86 276f:87 2770:88 2771:89 2772:8a 2773:8b 2774:8c 2775:8d 2776:b6 2777:b7 2778:b8 2779:b9 277a:ba 277b:bb 277c:bc 277d:bd 277e:be 277f:bf 2780:c0 2781:c1 2782:c2 2783:c3 2784:c4 2785:c5 2786:c6 2787:c7 2788:c8 2789:c9 278a:ca 278b:cb 278c:cc 278d:cd 278e:ce 278f:cf 2790:d0 2791:d1 2792:d2 2793:d3 2794:d4 2798:d8 2799:d9 279a:da 279b:db 279c:dc 279d:dd 279e:de 279f:df 27a0:e0 27a1:e1 27a2:e2 27a3:e3 27a4:e4 27a5:e5 27a6:e6 27a7:e7 27a8:e8 27a9:e9 27aa:ea 27ab:eb 27ac:ec 27ad:ed 27ae:ee 27af:ef 27b1:f1 27b2:f2 27b3:f3 27b4:f4 27b5:f5 27b6:f6 27b7:f7 27b8:f8 27b9:f9 27ba:fa 27bb:fb 27bc:fc 27bd:fd 27be:fe
        """
}
