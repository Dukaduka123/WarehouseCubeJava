import Foundation

/**
 * Reads the sheets of an Excel workbook (.xlsx, .xlsm) as tables of text, from the stored values:
 * a formula gives the value last calculated for it.
 *
 * What a cell gives: text as it is; a whole number written without a decimal point as that
 * whole number, any other number as a float; a truth value as yes or no; a number in a cell
 * formatted as a date, time or duration as that date (`2024-01-15 00:00:00`), time
 * (`13:30:00`) or duration; an error as its code (`#DIV/0!`).
 *
 * A sheet that states its size (the `dimension` entry) is read only within that size, and
 * rows are numbered as the sheet numbers them.
 */
enum ImporterXlsx {

    private static let MAIN_NS = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
    private static let REL_NS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    private static let CONTENT_TYPES = "[Content_Types].xml"
    private static let SHARED_STRINGS =
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sharedStrings+xml"
    private static let XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"
    private static let XLSM = "application/vnd.ms-excel.sheet.macroEnabled.main+xml"
    private static let XLTX = "application/vnd.openxmlformats-officedocument.spreadsheetml.template.main+xml"
    private static let XLTM = "application/vnd.ms-excel.template.macroEnabled.main+xml"
    private static let STYLES = "xl/styles.xml"

    /** The workbook cannot be opened; the message says why. */
    private final class LoadError: JException {
    }

    /** A part of the workbook cannot be understood; reported as a workbook that cannot be read. */
    private final class ValueProblem: JException {
    }

    /** Ends the reading of a part early. */
    private final class Stop: SAXException {
    }

    // ------------------------------------------------------------------ the archive
    private static func open(_ zip: ZipFile, _ name: String) throws -> [UInt8] {
        guard let entry: ZipEntry = zip.getEntry(name) else {
            throw LoadError("\"There is no item named '" + name + "' in the archive\"")
        }
        // PORT: a part is read as a whole, not as a stream. One that is larger than the archive
        // states is refused at the size allowed for the whole workbook; Java reads on.
        return try zip.read(entry, Importer.MAX_UNZIPPED)
    }

    private static func dom(_ zip: ZipFile, _ name: String) throws -> XmlElement {
        return try JXml.dom(try open(zip, name))
    }

    private static func children(_ parent: XmlElement, _ localName: String) -> JList<XmlElement> {
        let out = JList<XmlElement>()
        for e in parent.children {
            if e.localName == localName {
                out.add(e)
            }
        }
        return out
    }

    private static func attr(_ e: XmlElement, _ name: String) -> String? {
        return e.attribute(name)
    }

    // PORT: helper; the value of an attribute without a namespace, as the reader of rows sees it
    private static func value(_ attributes: [XmlAttribute], _ localName: String) -> String? {
        for a in attributes {
            if a.localName == localName && a.uri.isEmpty {
                return a.value
            }
        }
        return nil
    }

    // PORT: helper; the name of a part as the archive has it, without the first slash. The messages
    // are those of Java for a name that is missing or empty.
    private static func partName(_ e: XmlElement) throws -> String {
        guard let name: String = attr(e, "PartName") else {
            throw NullPointerException("Cannot invoke \"String.substring(int)\" because the return value of "
                + "\"com.warehousecube.io.ImporterXlsx.attr(org.w3c.dom.Element, String)\" is null")
        }
        if name.isEmpty {
            throw IndexOutOfBoundsException("begin 1, end 0, length 0")
        }
        return name.jSubstring(1)
    }

    // ------------------------------------------------------------------ paths
    private static func dirname(_ path: String) -> String {
        let at = path.jLastIndexOf("/")
        if at < 0 {
            return ""
        }
        let head = path.jSubstring(0, at + 1)
        let stripped = ImporterText.stripEnd(head, "/")
        return stripped.isEmpty ? head : stripped
    }

    private static func basename(_ path: String) -> String {
        return path.jSubstring(path.jLastIndexOf("/") + 1)
    }

    private static func join(_ a: String, _ b: String) -> String {
        if b.jStartsWith("/") {
            return b
        }
        if a.isEmpty || a.jEndsWith("/") {
            return a + b
        }
        return a + "/" + b
    }

    private static func normpath(_ path: String) -> String {
        if path.isEmpty {
            return "."
        }
        var slashes = 0
        if path.jStartsWith("/") {
            slashes = path.jStartsWith("//") && !path.jStartsWith("///") ? 2 : 1
        }
        let parts = JList<String>()
        for comp in path.jSplit("/", -1) {
            if comp.isEmpty || comp == "." {
                continue
            }
            let lastIsUp: Bool = !parts.isEmpty() && parts.get(parts.size() - 1) == ".."
            if comp != ".." || (slashes == 0 && parts.isEmpty()) || lastIsUp {
                parts.add(comp)
            } else if !parts.isEmpty() {
                parts.removeAt(parts.size() - 1)
            }
        }
        let out: String = "/".jRepeat(slashes) + jJoin("/", parts)
        return out.isEmpty ? "." : out
    }

    /** Where the relationships of a part are kept: `xl/workbook.xml` has `xl/_rels/workbook.xml.rels`. */
    private static func relsPath(_ path: String) -> String {
        return join(join(dirname(path), "_rels"), basename(path) + ".rels")
    }

    private final class Rel {
        let type: String?
        let target: String?

        init(_ type: String?, _ target: String?) {
            self.type = type
            self.target = target
        }
    }

    /** The relationships of a part by id, with targets as paths in the archive. */
    private static func dependents(_ zip: ZipFile, _ filename: String) throws -> JMap<String, Rel> {
        let doc: XmlElement = try dom(zip, filename)
        let folder = dirname(filename)
        let parent = dirname(folder)
        let out = JMap<String, Rel>()
        for r in children(doc, "Relationship") {
            var target: String? = attr(r, "Target")
            let mode: String? = attr(r, "TargetMode")
            if let t = target, mode != "External" {
                if t.jStartsWith("/") {
                    target = t.jSubstring(1)
                } else {
                    target = normpath(join(parent, t))
                }
            }
            // one without an id cannot be asked for
            if let id = attr(r, "Id") {
                out.put(id, Rel(attr(r, "Type"), target))
            }
        }
        return out
    }

    // ------------------------------------------------------------------ number formats
    private static let BUILTIN_FORMATS: JMap<Int, String> = makeBuiltinFormats()

    private static func makeBuiltinFormats() -> JMap<Int, String> {
        let m = JMap<Int, String>()
        m.put(0, "General")
        m.put(1, "0")
        m.put(2, "0.00")
        m.put(3, "#,##0")
        m.put(4, "#,##0.00")
        m.put(5, "\"$\"#,##0_);(\"$\"#,##0)")
        m.put(6, "\"$\"#,##0_);[Red](\"$\"#,##0)")
        m.put(7, "\"$\"#,##0.00_);(\"$\"#,##0.00)")
        m.put(8, "\"$\"#,##0.00_);[Red](\"$\"#,##0.00)")
        m.put(9, "0%")
        m.put(10, "0.00%")
        m.put(11, "0.00E+00")
        m.put(12, "# ?/?")
        m.put(13, "# ??/??")
        m.put(14, "mm-dd-yy")
        m.put(15, "d-mmm-yy")
        m.put(16, "d-mmm")
        m.put(17, "mmm-yy")
        m.put(18, "h:mm AM/PM")
        m.put(19, "h:mm:ss AM/PM")
        m.put(20, "h:mm")
        m.put(21, "h:mm:ss")
        m.put(22, "m/d/yy h:mm")
        m.put(37, "#,##0_);(#,##0)")
        m.put(38, "#,##0_);[Red](#,##0)")
        m.put(39, "#,##0.00_);(#,##0.00)")
        m.put(40, "#,##0.00_);[Red](#,##0.00)")
        m.put(41, "_(* #,##0_);_(* \\(#,##0\\);_(* \"-\"_);_(@_)")
        m.put(42, "_(\"$\"* #,##0_);_(\"$\"* \\(#,##0\\);_(\"$\"* \"-\"_);_(@_)")
        m.put(43, "_(* #,##0.00_);_(* \\(#,##0.00\\);_(* \"-\"??_);_(@_)")
        m.put(44, "_(\"$\"* #,##0.00_)_(\"$\"* \\(#,##0.00\\)_(\"$\"* \"-\"??_)_(@_)")
        m.put(45, "mm:ss")
        m.put(46, "[h]:mm:ss")
        m.put(47, "mmss.0")
        m.put(48, "##0.0E+0")
        m.put(49, "@")
        return m
    }

    /** Anything in quotes, and anything in square brackets except hours, minutes or seconds. */
    private static let STRIP = JPattern.compile("\"[^\\n]*?\"|\\[(?!hh?\\]|mm?\\]|ss?\\])[^\\]]*\\]")
    private static let DATE_LETTER = JPattern.compile("(?<![_\\\\])[dmhysDMHYS]")
    private static let TIMEDELTA = JPattern.compile(
        "\\[hh?\\](:mm(:ss(\\.0*)?)?)?|\\[mm?\\](:ss(\\.0*)?)?|\\[ss?\\](\\.0*)?", JPattern.CASE_INSENSITIVE)

    private static func firstSection(_ fmt: String) -> String {
        let at = fmt.jIndexOf(";")
        return at < 0 ? fmt : fmt.jSubstring(0, at)
    }

    /** A number format shows a date or time when its first section has a date or time letter outside quotes and brackets. */
    static func isDateFormat(_ fmt: String?) -> Bool {
        guard let f = fmt else {
            return false
        }
        let bare: String = STRIP.matcher(firstSection(f)).replaceAll("")
        return DATE_LETTER.matcher(bare).find()
    }

    /** A number format shows a duration when it counts hours, minutes or seconds in brackets: `[h]:mm:ss`. */
    static func isTimedeltaFormat(_ fmt: String?) -> Bool {
        guard let f = fmt else {
            return false
        }
        return TIMEDELTA.matcher(firstSection(f)).find()
    }

    // ------------------------------------------------------------------ numbers written as text
    private static let FLOAT = JPattern.compile("[+-]?(?:[0-9]+\\.?[0-9]*|\\.[0-9]+)(?:[eE][+-]?[0-9]+)?")
    private static let WHOLE = JPattern.compile("[+-]?[0-9]+")

    private static func wholeNumber(_ text: String?) throws -> Int {
        guard let t = text else {
            throw NullPointerException("Cannot invoke \"String.length()\" because \"s\" is null")
        }
        guard let n: Int = try ImporterText.wholeNumber(t) else {
            throw ValueProblem("invalid literal for int() with base 10: '" + t + "'")
        }
        return n
    }

    private static func floatNumber(_ text: String) throws -> Double {
        let s = ImporterText.strip(text)
        if FLOAT.matcher(s).matches() {
            return try jParseDouble(s)
        }
        var word = ImporterText.lower(s)
        let negative = word.jStartsWith("-")
        if word.jStartsWith("+") || negative {
            word = word.jSubstring(1)
        }
        if word == "inf" || word == "infinity" {
            return negative ? -Double.infinity : Double.infinity
        }
        if word == "nan" {
            return Double.nan
        }
        throw ValueProblem("could not convert string to float: '" + text + "'")
    }

    // PORT: helper; Java's `new BigInteger(text).toString()` for a sign and digits: no plus sign, no
    // zeros at the front, no minus sign before zero
    private static func bigInteger(_ s: String) -> JBigInt {
        var negative = false
        var digits: [UInt16] = []
        for c in s.utf16 {
            if c == 45 {            // '-'
                negative = true
            } else if c == 43 {     // '+'
                continue
            } else if c != 48 || !digits.isEmpty {
                digits.append(c)
            }
        }
        if digits.isEmpty {
            return JBigInt("0")
        }
        let whole = String(decoding: digits, as: UTF16.self)
        return JBigInt(negative ? "-" + whole : whole)
    }

    /** The number a cell stores: whole when written without a decimal point or exponent, else a float. */
    // PORT: Java's `Number` is a `JBigInt` or a `Double` here
    private static func number(_ text: String) throws -> Any {
        if text.jIndexOf(".") >= 0 || text.jIndexOf("E") >= 0 || text.jIndexOf("e") >= 0 {
            return try floatNumber(text)
        }
        let s = ImporterText.strip(text)
        if WHOLE.matcher(s).matches() {
            return bigInteger(s)
        }
        let n: Int = try wholeNumber(text)
        return JBigInt(String(n))
    }

    /** A float as a cell of the table shows it: whole values without a decimal point, nothing for not-a-number. */
    static func floatText(_ value: Double) throws -> String {
        if value.isNaN {
            return ""
        }
        if value.isInfinite {
            throw ArithmeticException("cannot convert float infinity to integer")
        }
        if value == jRint(value) && abs(value) < 1e15 {
            return String(jLong(value))
        }
        return Py.repr(value)
    }

    // ------------------------------------------------------------------ sheet sizes
    // the groups: 1 first column, 2 first row, 3 the part from the colon, 4 last column, 5 last row
    private static let RANGE = JPattern.compile(
        "^[$]?([A-Za-z]{1,3})?[$]?([0-9]+)?(:[$]?([A-Za-z]{1,3})?[$]?([0-9]+)?)?$")

    private static func columnIndex(_ letters: String) throws -> Int {
        let units: [UInt16] = Array(letters.utf16)
        let problem = "'" + letters + "' is not a valid column name. Column names are from A to ZZZ"
        if units.isEmpty || units.count > 3 {
            throw ValueProblem(problem)
        }
        var n = 0
        for unit in units {
            var c = Int(unit)
            if c >= 97 && c <= 122 {            // 'a' to 'z'
                c -= 32
            } else if c == 0x0131 {             // Java's upper case of a dotless i is I
                c = 73
            } else if c == 0x017F {             // and that of a long s is S
                c = 83
            }
            if c < 65 || c > 90 {               // 'A', 'Z'
                throw ValueProblem(problem)
            }
            n = n * 26 + (c - 65 + 1)
        }
        if n > 18278 {
            throw ValueProblem(problem)
        }
        return n
    }

    /** The last column and the last row a sheet says it has; either may be nil. */
    private final class Size {
        let maxCol: Int?
        let maxRow: Int?

        init(_ maxCol: Int?, _ maxRow: Int?) {
            self.maxCol = maxCol
            self.maxRow = maxRow
        }
    }

    private static func boundaries(_ ref: String) throws -> Size {
        let msg = ref + " is not a valid coordinate or range"
        let m: JMatcher = RANGE.matcher(ref)
        if !m.matches() {
            throw ValueProblem(msg)
        }
        let minCol: String? = m.group(1)
        let minRow: String? = m.group(2)
        let sep: String? = m.group(3)
        let maxCol: String? = m.group(4)
        let maxRow: String? = m.group(5)
        if sep != nil {
            let cols: Bool = minCol != nil && maxCol != nil
            let rows: Bool = minRow != nil && maxRow != nil
            let anyCols: Bool = minCol != nil || maxCol != nil
            let anyRows: Bool = minRow != nil || maxRow != nil
            let good: Bool = (cols && rows) || (cols && !anyRows) || (rows && !anyCols)
            if !good {
                throw ValueProblem(msg)
            }
        }
        var c1: Int? = nil
        var r1: Int? = nil
        if let t = minCol {
            c1 = try columnIndex(t)
        }
        if let t = minRow {
            r1 = try wholeNumber(t)
        }
        if let t = maxCol {
            c1 = try columnIndex(t)
        }
        if let t = maxRow {
            r1 = try wholeNumber(t)
        }
        return Size(c1, r1)
    }

    private final class SizeHandler: XmlHandler {
        var found: Size?

        override func startElement(_ uri: String, _ localName: String, _ qName: String, _ attributes: [XmlAttribute]) throws {
            if uri == ImporterXlsx.MAIN_NS && localName == "dimension" {
                guard let ref: String = ImporterXlsx.value(attributes, "ref") else {
                    throw LoadError("SheetDimension.__init__() missing 1 required positional argument: 'ref'")
                }
                self.found = try ImporterXlsx.boundaries(ref)
                throw Stop("stop")
            }
        }

        override func endElement(_ uri: String, _ localName: String, _ qName: String) throws {
            if uri == ImporterXlsx.MAIN_NS && localName == "sheetData" {
                throw Stop("stop")
            }
        }
    }

    /** The size a sheet states before its rows, or nil when it states none. */
    private static func statedSize(_ zip: ZipFile, _ path: String) throws -> Size? {
        let data: [UInt8]
        do {
            data = try open(zip, path)
        } catch let e as IOException {
            // PORT: Java reads only the start of the sheet here and meets damaged data further on
            // when it reads the rows; so it is left to that. A part that cannot be read at all
            // (encrypted, compressed in another way) is refused here, as in Java.
            if let entry: ZipEntry = zip.getEntry(path), !entry.encrypted, entry.method == 0 || entry.method == 8 {
                return nil
            }
            throw e
        }
        let handler = SizeHandler()
        do {
            try JXml.parse(data, handler)
        } catch is Stop {
            // enough has been read
        }
        return handler.found
    }

    // ------------------------------------------------------------------ text with formatting
    /**
     * Collects the text of a string entry: its plain text, then the text of each formatted run.
     * Phonetic hints are left out.
     */
    private final class TextCollector {
        private var depth: Int = 0
        private var plain: String?
        private let runs: JList<String> = JList<String>()
        private var runText: String?
        private var inRun: Bool = false
        private var chars: StringBuilder?
        private var charsDepth: Int = 0

        init() {
        }

        func start(_ localName: String) {
            self.depth += 1
            if self.depth == 1 {
                if localName == "t" {
                    self.chars = StringBuilder()
                    self.charsDepth = self.depth
                } else if localName == "r" {
                    self.inRun = true
                    self.runText = nil
                }
            } else if self.depth == 2 && self.inRun && localName == "t" {
                self.chars = StringBuilder()
                self.charsDepth = self.depth
            }
        }

        func characters(_ text: String) {
            if let b = self.chars, self.depth == self.charsDepth {
                b.append(text)
            }
        }

        /** False when the entry itself has ended. */
        func end() -> Bool {
            if self.depth == 0 {
                return false
            }
            if let b = self.chars, self.depth == self.charsDepth {
                let text: String? = b.length() == 0 ? nil : b.toString()
                if self.depth == 1 {
                    self.plain = text
                } else {
                    self.runText = text
                }
                self.chars = nil
            } else if self.depth == 1 && self.inRun {
                if let t = self.runText {
                    self.runs.add(t)
                }
                self.inRun = false
            }
            self.depth -= 1
            return true
        }

        func content() -> String {
            let b = StringBuilder()
            if let p = self.plain {
                b.append(p)
            }
            for r in self.runs {
                b.append(r)
            }
            return b.toString()
        }
    }

    private final class StringsHandler: XmlHandler {
        let strings: JList<String> = JList<String>()
        private var text: TextCollector?

        override func startElement(_ uri: String, _ localName: String, _ qName: String, _ attributes: [XmlAttribute]) throws {
            if let t = self.text {
                t.start(localName)
            } else if uri == ImporterXlsx.MAIN_NS && localName == "si" {
                self.text = TextCollector()
            }
        }

        override func characters(_ text: String) throws {
            if let t = self.text {
                t.characters(text)
            }
        }

        override func endElement(_ uri: String, _ localName: String, _ qName: String) throws {
            if let t = self.text, !t.end() {
                self.strings.add(t.content().jReplace("x005F_", ""))
                self.text = nil
            }
        }
    }

    private static func sharedStrings(_ zip: ZipFile, _ path: String) throws -> JList<String> {
        let handler = StringsHandler()
        try JXml.parse(try open(zip, path), handler)
        return handler.strings
    }

    // ------------------------------------------------------------------ rows
    /** Takes the number of a row, the columns of its cells and their texts. False to stop reading. */
    private typealias RowSink = (Int, JList<Int>, JList<String>) throws -> Bool

    private final class SheetHandler: XmlHandler {
        private let strings: JList<String>
        private let dateFormats: JSet<Int>
        private let timedeltaFormats: JSet<Int>
        private let epoch1904: Bool
        private let sink: RowSink

        private var depth: Int = 0
        private var rowDepth: Int = -1
        private var rowCounter: Int = 0
        private var colCounter: Int = 0
        private var columns: JList<Int> = JList<Int>()
        private var values: JList<String> = JList<String>()
        // the cell being read
        private var type: String = "n"
        private var coordinate: String?
        private var style: String?
        private var hasValue: Bool = false
        private var value: StringBuilder?
        private var inValue: Bool = false
        private var hasInline: Bool = false
        private var inline: TextCollector?
        private var inlineText: String?

        init(_ strings: JList<String>, _ dateFormats: JSet<Int>, _ timedeltaFormats: JSet<Int>, _ epoch1904: Bool,
             _ sink: @escaping RowSink) {
            self.strings = strings
            self.dateFormats = dateFormats
            self.timedeltaFormats = timedeltaFormats
            self.epoch1904 = epoch1904
            self.sink = sink
            super.init()
        }

        override func startElement(_ uri: String, _ localName: String, _ qName: String, _ attributes: [XmlAttribute]) throws {
            self.depth += 1
            if self.rowDepth < 0 {
                if uri == ImporterXlsx.MAIN_NS && localName == "row" {
                    self.rowDepth = self.depth
                    if let r: String = ImporterXlsx.value(attributes, "r") {
                        if let n: Int = try ImporterText.wholeNumber(r) {
                            self.rowCounter = n
                        } else {
                            let f: Double = try ImporterXlsx.floatNumber(r)
                            if f == jRint(f) && !f.isInfinite {
                                self.rowCounter = jLong(f)
                            } else {
                                throw IllegalArgumentException(r + " is not a valid row number")
                            }
                        }
                    } else {
                        self.rowCounter = self.rowCounter &+ 1
                    }
                    self.colCounter = 0
                    self.columns = JList<Int>()
                    self.values = JList<String>()
                }
                return
            }
            if let t = self.inline {
                t.start(localName)
                return
            }
            if self.depth == self.rowDepth + 1 {
                self.type = ImporterXlsx.value(attributes, "t") ?? "n"
                self.coordinate = ImporterXlsx.value(attributes, "r")
                self.style = ImporterXlsx.value(attributes, "s")
                self.hasValue = false
                self.value = nil
                self.hasInline = false
            } else if self.depth == self.rowDepth + 2 && uri == ImporterXlsx.MAIN_NS {
                if localName == "v" && !self.hasValue {
                    self.hasValue = true
                    self.value = StringBuilder()
                    self.inValue = true
                } else if localName == "is" && !self.hasInline {
                    self.hasInline = true
                    self.inline = TextCollector()
                }
            }
        }

        override func characters(_ text: String) throws {
            if let t = self.inline {
                t.characters(text)
            } else if self.inValue && self.depth == self.rowDepth + 2 {
                if let b = self.value {
                    b.append(text)
                }
            }
        }

        override func endElement(_ uri: String, _ localName: String, _ qName: String) throws {
            if self.rowDepth < 0 {
                self.depth -= 1
                return
            }
            if let t = self.inline {
                if !t.end() {
                    self.inlineText = t.content()
                    self.inline = nil
                }
                self.depth -= 1
                return
            }
            if self.depth == self.rowDepth + 2 {
                self.inValue = false
            } else if self.depth == self.rowDepth + 1 {
                try self.endCell()
            } else if self.depth == self.rowDepth {
                self.rowDepth = -1
                self.depth -= 1
                if !(try self.sink(self.rowCounter, self.columns, self.values)) {
                    throw Stop("stop")
                }
                return
            }
            self.depth -= 1
        }

        private func endCell() throws {
            var styleId = 0
            if let s = self.style, !s.isEmpty {
                styleId = try SheetHandler.wholeNumberOrFail(s)
            }
            var v: String? = nil
            if self.type != "inlineStr", let b = self.value, b.length() > 0 {
                v = b.toString()
            }
            var column = 0
            if let place = self.coordinate, !place.isEmpty {
                let units: [UInt16] = Array(place.utf16)
                var idx = 0
                var i = 0
                while i < units.count {
                    idx = i
                    if units[i] >= 48 && units[i] <= 57 {       // '0', '9'
                        break
                    }
                    i += 1
                }
                _ = try SheetHandler.wholeNumberOrFail(place.jSubstring(idx))
                column = try SheetHandler.columnIndexOrFail(place.jSubstring(0, idx))
                self.colCounter = column
            } else {
                self.colCounter = self.colCounter &+ 1
                column = self.colCounter
            }
            var text = ""
            if let stored = v {
                switch self.type {
                case "n":
                    text = try self.numberText(stored, styleId)
                case "s":
                    let at: Int = jInt32(try SheetHandler.wholeNumberOrFail(stored))
                    text = ImporterText.strip(try self.strings.getChecked(at))
                case "b":
                    text = try SheetHandler.wholeNumberOrFail(stored) != 0 ? "yes" : "no"
                case "d":
                    text = try ImporterDates.iso(stored)
                default:
                    text = ImporterText.strip(stored)
                }
            } else if self.type == "inlineStr" && self.hasInline {
                text = ImporterText.strip(self.inlineText ?? "")
            }
            self.inlineText = nil
            self.columns.add(column)
            self.values.add(text)
        }

        /** The text of a cell that holds a number. */
        private func numberText(_ stored: String, _ styleId: Int) throws -> String {
            let n: Any
            do {
                n = try ImporterXlsx.number(stored)
            } catch let e as ValueProblem {
                throw IllegalArgumentException(e.message)
            }
            if self.dateFormats.contains(styleId) {
                do {
                    if self.timedeltaFormats.contains(styleId) {
                        return try ImporterDates.duration(n)
                    }
                    return try ImporterDates.dateTime(n, self.epoch1904)
                } catch is ImporterDates.OutOfRange {
                    // marked as a date, but outside what a date can be: taken as an error value
                    return "#VALUE!"
                } catch is IllegalArgumentException {
                    return "#VALUE!"
                }
            }
            if let whole = n as? JBigInt {
                return whole.text
            }
            if let d = n as? Double {
                return try ImporterXlsx.floatText(d)
            }
            return ""
        }

        private static func wholeNumberOrFail(_ text: String) throws -> Int {
            guard let n: Int = try ImporterText.wholeNumber(text) else {
                throw IllegalArgumentException("invalid literal for int() with base 10: '" + text + "'")
            }
            return n
        }

        private static func columnIndexOrFail(_ letters: String) throws -> Int {
            do {
                return try ImporterXlsx.columnIndex(letters)
            } catch let e as ValueProblem {
                throw IllegalArgumentException(e.message)
            }
        }
    }

    // ------------------------------------------------------------------ the workbook
    private final class SheetRef {
        let title: String
        let state: String
        let path: String
        let size: Size?

        init(_ title: String, _ state: String, _ path: String, _ size: Size?) {
            self.title = title
            self.state = state
            self.path = path
            self.size = size
        }
    }

    private final class Book {
        var strings: JList<String> = JList<String>()
        var epoch1904: Bool = false
        let dateFormats: JSet<Int> = JSet<Int>()
        let timedeltaFormats: JSet<Int> = JSet<Int>()
        let sheets: JList<SheetRef> = JList<SheetRef>()

        init() {
        }
    }

    private static func flag(_ value: String?) -> Bool {
        guard let v = value else {
            return false
        }
        return !(v == "false" || v == "f" || v == "0" || v.isEmpty)
    }

    /** The path of the workbook in the archive, nil when the list of parts names none. */
    private static func findWorkbook(_ manifest: XmlElement, _ overrides: JList<XmlElement>) throws -> String? {
        for type in [XLTM, XLTX, XLSM, XLSX] {
            for o in overrides {
                if attr(o, "ContentType") == type {
                    return try partName(o)
                }
            }
        }
        // some applications reassign the default for application/xml
        for d in children(manifest, "Default") {
            let type: String? = attr(d, "ContentType")
            if type == XLTM || type == XLTX || type == XLSM || type == XLSX {
                return "xl/workbook.xml"
            }
        }
        return nil
    }

    /** Number formats: which cell styles show dates, times and durations. */
    private static func readStyles(_ zip: ZipFile, _ book: Book) throws {
        let styles: XmlElement = try dom(zip, STYLES)
        // a format without a code hides the built-in one of its number
        let custom = JMap<Int, String>()
        let withoutCode = JSet<Int>()
        for numFmts in children(styles, "numFmts") {
            custom.clear()
            withoutCode.clear()
            for f in children(numFmts, "numFmt") {
                let id: Int = try wholeNumber(attr(f, "numFmtId"))
                if let code = attr(f, "formatCode") {
                    custom.put(id, code)
                    withoutCode.remove(id)
                } else {
                    custom.remove(id)
                    withoutCode.add(id)
                }
            }
        }
        var xfs = JList<XmlElement>()
        for cellXfs in children(styles, "cellXfs") {
            xfs = children(cellXfs, "xf")
        }
        var idx = 0
        for xf in xfs {
            var numFmtId = 0
            if let id = attr(xf, "numFmtId") {
                numFmtId = try wholeNumber(id)
            }
            var fmt: String? = nil
            if !withoutCode.contains(numFmtId) {
                fmt = custom.get(numFmtId) ?? BUILTIN_FORMATS.get(numFmtId)
            }
            if isDateFormat(fmt) {
                book.dateFormats.add(idx)
            }
            if isTimedeltaFormat(fmt) {
                book.timedeltaFormats.add(idx)
            }
            idx += 1
        }
    }

    private static func load(_ zip: ZipFile) throws -> Book {
        let book = Book()
        let names = JSet<String>()
        for e in zip.entries() {
            names.add(e.name)
        }
        // the list of parts and their kinds
        let manifest: XmlElement = try dom(zip, CONTENT_TYPES)
        let overrides: JList<XmlElement> = children(manifest, "Override")
        for o in overrides {
            if attr(o, "ContentType") == SHARED_STRINGS {
                book.strings = try sharedStrings(zip, try partName(o))
                break
            }
        }
        guard let workbookPath: String = try findWorkbook(manifest, overrides) else {
            throw LoadError("File contains no valid workbook part")
        }
        let workbook: XmlElement = try dom(zip, workbookPath)
        for pr in children(workbook, "workbookPr") {
            book.epoch1904 = flag(attr(pr, "date1904"))
        }
        var sheetElements = JList<XmlElement>()
        for sheets in children(workbook, "sheets") {
            sheetElements = children(sheets, "sheet")
        }
        if names.contains(STYLES) {
            try readStyles(zip, book)
        }
        // the sheets, in the order of the workbook
        var known: JMap<String, Rel>? = nil
        for s in sheetElements {
            guard let id: String = s.attributeNS(REL_NS, "id"), !id.isEmpty else {
                continue
            }
            let rels: JMap<String, Rel>
            if let k = known {
                rels = k
            } else {
                rels = try dependents(zip, relsPath(workbookPath))
                known = rels
            }
            guard let rel: Rel = rels.get(id) else {
                throw LoadError("'" + id + "'")
            }
            guard let target: String = rel.target, names.contains(target) else {
                continue
            }
            if let type = rel.type, type.jContains("chartsheet") {
                // a chart sheet holds no table; one without its own relationships cannot be opened at all
                if !names.contains(relsPath(target)) {
                    throw LoadError("'list' object has no attribute 'find'")
                }
                continue
            }
            let state: String = attr(s, "state") ?? "visible"
            // PORT: a sheet without a name has the name null in Java; here it is empty
            let title: String = attr(s, "name") ?? ""
            let size: Size? = try statedSize(zip, target)
            book.sheets.add(SheetRef(title, state, target, size))
        }
        return book
    }

    private static func describe(_ e: JException) -> String {
        return e.message ?? String(describing: type(of: e))
    }

    /** Passes the rows of a sheet on to a table: only what lies within the size that the sheet states. */
    private final class Rows {
        private let builder: Importer.TableBuilder
        private let maxCol: Int?
        private let maxRow: Int?
        private var counter: Int = 1

        init(_ builder: Importer.TableBuilder, _ size: Size?) {
            self.builder = builder
            self.maxCol = size?.maxCol
            self.maxRow = size?.maxRow
        }

        func row(_ index: Int, _ columns: JList<Int>, _ values: JList<String>) throws -> Bool {
            if let m = self.maxRow, index > m {
                return false
            }
            if self.counter > index {
                return true        // a row number that was already passed
            }
            self.counter = index &+ 1
            let stated: Int = self.maxCol ?? 0
            if columns.isEmpty() && stated == 0 {
                return true
            }
            var width: Int = stated
            if stated == 0 {
                width = try columns.getChecked(columns.size() - 1)
            }
            // only the cells within the width count; a later cell replaces an earlier one in its column
            let byColumn = JMap<Int, String>()
            for i in 0..<columns.size() {
                let c: Int = columns.get(i)
                if c >= 1 && c <= width {
                    byColumn.put(c, values.get(i))
                }
            }
            var last = 0
            for e in byColumn {
                if !e.value.isEmpty {
                    last = Swift.max(last, e.key)
                }
            }
            let cells = JList<String>()
            var c = 1
            while c <= last {
                cells.add(byColumn.get(c) ?? "")
                c += 1
            }
            try self.builder.add(index, cells)
            return true
        }
    }

    /** {sheet name: table, or why the sheet cannot be used}, for the visible sheets in workbook order. */
    static func read(_ data: [UInt8]) throws -> JMap<ExactText, Importer.Table> {
        let zip: ZipFile
        do {
            zip = try ZipFile(data)
        } catch is JException {
            throw Importer.ImportFailure("This is not an Excel workbook (.xlsx). If it is an old .xls file, check its "
                + "extension.")
        }
        var total = 0
        for e in zip.entries() {
            total = total &+ Swift.max(0, e.size)
        }
        if total > Importer.MAX_UNZIPPED {
            throw Importer.ImportFailure("The workbook is too large to open.")
        }
        let book: Book
        do {
            book = try load(zip)
        } catch is ValueProblem {
            throw Importer.ImportFailure("The workbook could not be opened: Unable to read workbook: could not read "
                + "worksheets from None.\nThis is most probably because the workbook source files contain "
                + "some invalid XML.\nPlease see the exception for more details.")
        } catch let e as JException {
            throw Importer.ImportFailure("The workbook could not be opened: " + describe(e))
        }
        let out = JMap<ExactText, Importer.Table>()
        for sheet in book.sheets {
            if sheet.state != "visible" {
                continue
            }
            let builder = Importer.TableBuilder()
            let rows = Rows(builder, sheet.size)
            let sink: RowSink = { (index: Int, columns: JList<Int>, values: JList<String>) throws -> Bool in
                return try rows.row(index, columns, values)
            }
            let handler = SheetHandler(book.strings, book.dateFormats, book.timedeltaFormats, book.epoch1904, sink)
            do {
                try JXml.parse(try open(zip, sheet.path), handler)
            } catch is Stop {
                // the stated last row has been passed
            } catch let e as SAXException {
                throw IllegalStateException(describe(e), e)
            } catch let e as IOException {
                throw UncheckedIOException(e.description, e)
            }
            out.put(ExactText(sheet.title), try builder.finish())
        }
        if out.isEmpty() {
            throw Importer.ImportFailure("The workbook has no visible sheet.")
        }
        return out
    }
}
