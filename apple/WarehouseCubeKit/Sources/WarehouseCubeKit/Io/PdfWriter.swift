import Foundation

// PORT: Java writes the report with the library OpenPDF, used as a thin writer: pages, the four
// built-in fonts, pictures. There is no such library in Swift for every system the package is built
// on, so the file is written here by hand, with the parts the library writes: a page per content
// stream (compressed), fonts that are not embedded, pictures as image objects, the information on
// the document, the table of positions and the trailer.

/** A PDF file being written, page by page. */
final class PdfWriter {
    /** The names of the built-in fonts by the number they are asked for with. */
    private let fontNames: JList<String>
    private let width: Double
    private let height: Double
    private var title: String = ""
    private var author: String = ""

    private var out: [UInt8] = []
    /** The place in the file of every object, by its number less one; -1 while it is not written. */
    private let offsets: JList<Int> = JList<Int>()
    /** The object number of every font in use, by the number of the font, in the order of first use. */
    private let fonts: JMap<Int, Int> = JMap<Int, Int>()
    private let pages: JList<Int> = JList<Int>()
    private let pagesObject: Int
    private var pictures: Int = 0

    // the page being written
    private var content: [UInt8] = []
    private let pageFonts: JSet<Int> = JSet<Int>()
    private let pagePictures: JMap<String, Int> = JMap<String, Int>()

    init(_ width: Double, _ height: Double, _ fontNames: JList<String>) {
        self.width = width
        self.height = height
        self.fontNames = fontNames
        self.pagesObject = 1
        offsets.add(-1)
        // the second line has four bytes above 127, so that the file is taken as binary
        PdfWriter.put(&out, "%PDF-1.5\n%")
        out.append(contentsOf: [0xE2, 0xE3, 0xCF, 0xD3, 0x0A])
        startPage()
    }

    func addTitle(_ text: String) {
        title = text
    }

    func addAuthor(_ text: String) {
        author = text
    }

    // ------------------------------------------------------------------- the content of a page
    private static func put(_ to: inout [UInt8], _ text: String) {
        to.append(contentsOf: text.utf8)
    }

    /** Text put into the page as it is. */
    func setLiteral(_ s: String) {
        PdfWriter.put(&content, s)
    }

    private func fontName(_ object: Int) -> String {
        return "/F" + String(fonts.values().firstIndex(of: object).map { $0 + 1 } ?? 1)
    }

    func setFontAndSize(_ font: Int, _ size: Double) {
        let object: Int
        if let known = fonts.get(font) {
            object = known
        } else {
            object = newObject()
            fonts.put(font, object)
        }
        pageFonts.add(object)
        setLiteral(fontName(object) + " " + ExportsPdf.num(size) + " Tf\n")
    }

    /** Draws a picture over the unit square of the coordinates that hold. */
    func addImage(_ image: PdfImage) {
        let object: Int = write(image)
        let name: String = "/img" + String(pictures)
        pictures += 1
        pagePictures.put(name, object)
        setLiteral("q 1 0 0 1 0 0 cm " + name + " Do Q\n")
    }

    private func startPage() {
        content = []
        pageFonts.clear()
        pagePictures.clear()
        // what the library puts before the content of a page
        setLiteral("q\nBT\n0 " + ExportsPdf.num(height) + " Td\nET\nQ\n")
    }

    private func endPage() {
        let stream: Int = newObject()
        writeStream(stream, "/Filter/FlateDecode", JZip.zlibDeflate(content))
        var resources: String = "/Font<<"
        for object in pageFonts.items() {
            resources += fontName(object) + " " + String(object) + " 0 R"
        }
        resources += ">>"
        if !pagePictures.isEmpty() {
            resources += "/XObject<<"
            for e in pagePictures.entrySet() {
                resources += e.key + " " + String(e.value) + " 0 R"
            }
            resources += ">>"
        }
        let page: Int = newObject()
        let box: String = "[0 0 " + ExportsPdf.num(width) + " " + ExportsPdf.num(height) + "]"
        var text: String = "<</Type/Page/Parent " + String(pagesObject) + " 0 R/MediaBox" + box
        text += "/Resources<<" + resources + ">>/Contents " + String(stream) + " 0 R>>"
        writeObject(page, jUtf8(text))
        pages.add(page)
    }

    /** Ends the page and begins the next. */
    func newPage() {
        endPage()
        startPage()
    }

    // ------------------------------------------------------------------------------- objects
    /** The number of an object that will be written. */
    private func newObject() -> Int {
        offsets.add(-1)
        return offsets.size()
    }

    private func writeObject(_ number: Int, _ body: [UInt8]) {
        offsets[number - 1] = out.count
        PdfWriter.put(&out, String(number) + " 0 obj\n")
        out.append(contentsOf: body)
        PdfWriter.put(&out, "\nendobj\n")
    }

    private func writeStream(_ number: Int, _ entries: String, _ data: [UInt8]) {
        offsets[number - 1] = out.count
        PdfWriter.put(&out, String(number) + " 0 obj\n<<" + entries + "/Length " + String(data.count) + ">>stream\n")
        out.append(contentsOf: data)
        PdfWriter.put(&out, "\nendstream\nendobj\n")
    }

    private func write(_ image: PdfImage) -> Int {
        var entries: String = "/Type/XObject/Subtype/Image/Width " + String(image.width) + "/Height " + String(image.height)
        entries += "/BitsPerComponent " + String(image.bits) + "/Filter" + image.filter
        if let profile = image.profile {
            let object: Int = newObject()
            let alternate: String = "/N " + String(image.components) + "/Alternate" + image.colorSpace
            writeStream(object, alternate + "/Filter/FlateDecode", JZip.zlibDeflate(profile))
            entries += "/ColorSpace[/ICCBased " + String(object) + " 0 R]"
        } else {
            entries += "/ColorSpace" + image.colorSpace
        }
        entries += image.entries
        if let mask = image.mask {
            let object: Int = write(mask)
            entries += "/SMask " + String(object) + " 0 R"
        }
        let number: Int = newObject()
        writeStream(number, entries, image.data)
        return number
    }

    // ------------------------------------------------------------------------------- the end
    /** The characters above 127 of the encoding for texts outside of pages that are not at their own place, from 0x80 on. */
    private static let DOC_ENCODING: JList<Int> = JList<Int>.of(0x2022, 0x2020, 0x2021, 0x2026, 0x2014, 0x2013, 0x0192, 0x2044,
            0x2039, 0x203A, 0x2212, 0x2030, 0x201E, 0x201C, 0x201D, 0x2018, 0x2019, 0x201A, 0x2122, 0xFB01, 0xFB02, 0x0141, 0x0152,
            0x0160, 0x0178, 0x017D, 0x0131, 0x0142, 0x0153, 0x0161, 0x017E)

    /** A text of the information on the document: one byte for a character where all have one, otherwise two. */
    static func docString(_ text: String) -> [UInt8] {
        var bytes: [UInt8] = []
        var simple = true
        for c in text.utf16 {
            let code = Int(c)
            if code < 128 || (code > 160 && code <= 255) {
                bytes.append(UInt8(code))
            } else if code == 0x20AC {
                bytes.append(0xA0)
            } else {
                let at: Int = DOC_ENCODING.indexOf(code)
                if at < 0 {
                    simple = false
                    break
                }
                bytes.append(UInt8(0x80 + at))
            }
        }
        if !simple {
            bytes = [0xFE, 0xFF]
            for c in text.utf16 {
                bytes.append(UInt8(c >> 8))
                bytes.append(UInt8(c & 0xFF))
            }
        }
        var written: [UInt8] = [40]                          // '('
        for b in bytes {
            switch b {
            case 13:
                put(&written, "\\r")
            case 10:
                put(&written, "\\n")
            case 9:
                put(&written, "\\t")
            case 8:
                put(&written, "\\b")
            case 12:
                put(&written, "\\f")
            case 40, 41, 92:                                 // '(' ')' '\'
                written.append(92)
                written.append(b)
            default:
                written.append(b)
            }
        }
        written.append(41)                                   // ')'
        return written
    }

    // PORT: the library takes the time of the system for the date of the file, with its difference
    // from Greenwich. Here it is the program's own clock, which has no such difference, so that a test
    // that fixes the clock gets the same file every time.
    private static func date(_ t: JLocalDateTime) -> String {
        let day: String = jPad(t.year, 4) + jPad(t.month, 2) + jPad(t.day, 2)
        return "(D:" + day + jPad(t.hour, 2) + jPad(t.minute, 2) + jPad(t.second, 2) + ")"
    }

    /** Ends the last page and the file, and gives its bytes. */
    func close(_ now: JLocalDateTime) -> [UInt8] {
        endPage()
        for e in fonts.entrySet() {
            let name: String = fontNames.get(e.key)
            var text: String = "<</Type/Font/Subtype/Type1/BaseFont/" + name
            // Symbol and ZapfDingbats have an encoding of their own
            if e.key < ExportsPdf.SYMBOL {
                text += "/Encoding/WinAnsiEncoding"
            }
            writeObject(e.value, jUtf8(text + ">>"))
        }
        var kids: String = ""
        for page in pages {
            kids += (kids.isEmpty ? "" : " ") + String(page) + " 0 R"
        }
        writeObject(pagesObject, jUtf8("<</Type/Pages/Count " + String(pages.size()) + "/Kids[" + kids + "]>>"))
        let catalog: Int = newObject()
        writeObject(catalog, jUtf8("<</Type/Catalog/Pages " + String(pagesObject) + " 0 R>>"))
        let info: Int = newObject()
        var about: [UInt8] = jUtf8("<</Title")
        about.append(contentsOf: PdfWriter.docString(title))
        PdfWriter.put(&about, "/Author")
        about.append(contentsOf: PdfWriter.docString(author))
        // PORT: the library names itself and its version here
        PdfWriter.put(&about, "/Producer")
        about.append(contentsOf: PdfWriter.docString(author))
        PdfWriter.put(&about, "/CreationDate" + PdfWriter.date(now) + ">>")
        writeObject(info, about)

        // PORT: the library makes a random identity; this one comes from the content
        let digest: [UInt8] = jSha1(out)
        let id: String = "<" + jHexText([UInt8](digest.prefix(16))) + ">"
        let start: Int = out.count
        let size: String = String(offsets.size() + 1)
        var end: String = "xref\n0 " + size + "\n0000000000 65535 f \n"
        for offset in offsets {
            end += jPad(offset, 10) + " 00000 n \n"
        }
        end += "trailer\n<</Size " + size + "/Root " + String(catalog) + " 0 R/Info " + String(info) + " 0 R/ID[" + id + id + "]>>\n"
        end += "startxref\n" + String(start) + "\n%%EOF\n"
        PdfWriter.put(&out, end)
        return out
    }
}

/** A picture as a PDF holds it. */
final class PdfImage {
    let width: Int
    let height: Int
    let bits: Int
    let components: Int
    /** `/DeviceRGB` or another colour space, as it is written. */
    let colorSpace: String
    let filter: String
    /** Further entries of the image object, as they are written. */
    let entries: String
    let data: [UInt8]
    /** How much every point covers what is under it; nil when all cover it fully. */
    var mask: PdfImage? = nil
    /** The colour profile that came with the picture. */
    var profile: [UInt8]? = nil

    init(_ width: Int, _ height: Int, _ bits: Int, _ components: Int, _ colorSpace: String, _ filter: String, _ entries: String,
         _ data: [UInt8]) {
        self.width = width
        self.height = height
        self.bits = bits
        self.components = components
        self.colorSpace = colorSpace
        self.filter = filter
        self.entries = entries
        self.data = data
    }

    private static let PNG: [UInt8] = [0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A]

    /**
     * Reads a picture. An `IOException` when it is damaged or is no picture at all.
     */
    // PORT: the library also reads GIF, BMP, TIFF, JPEG 2000, JBIG2 and WMF. The pictures of the
    // program are PNG and JPEG; for the beginning of a GIF or BMP file the answer is nil, so that the
    // report says that the picture could not be read, and does not call it damaged.
    static func getInstance(_ raw: [UInt8]) throws -> PdfImage? {
        if raw.count >= 2 && raw[0] == 0xFF && raw[1] == 0xD8 {
            return try jpeg(raw)
        }
        if raw.count >= 4 && [UInt8](raw[0..<4]) == [UInt8](PNG[0..<4]) {
            return try png(raw)
        }
        if raw.count >= 3 && raw[0] == 0x47 && raw[1] == 0x49 && raw[2] == 0x46 {     // "GIF"
            return nil
        }
        if raw.count >= 2 && raw[0] == 0x42 && raw[1] == 0x4D {                      // "BM"
            return nil
        }
        throw IOException("The byte array is not a recognized imageformat.")
    }

    // ---------------------------------------------------------------------------------- JPEG
    private static func u16(_ b: [UInt8], _ at: Int) throws -> Int {
        if at < 0 || at + 2 > b.count {
            throw IOException("Premature EOF while reading JPG.")
        }
        return Int(b[at]) << 8 | Int(b[at + 1])
    }

    private static func u32(_ b: [UInt8], _ at: Int) throws -> Int {
        let high: Int = try u16(b, at)
        let low: Int = try u16(b, at + 2)
        return high << 16 | low
    }

    private static func looking(_ b: [UInt8], _ at: Int, _ what: String) -> Bool {
        let w: [UInt8] = jUtf8(what)
        if at < 0 || at + w.count > b.count {
            return false
        }
        return [UInt8](b[at..<(at + w.count)]) == w
    }

    /** A JPEG picture goes into the file as it is; its size and colours are read from its frame header. */
    private static func jpeg(_ raw: [UInt8]) throws -> PdfImage {
        var at = 2
        var invert = false
        let profiles = JMap<Int, [UInt8]>()
        while true {
            if at >= raw.count {
                throw IOException("Premature EOF while reading JPG.")
            }
            if raw[at] != 0xFF {
                at += 1
                continue
            }
            if at + 1 >= raw.count {
                throw IOException("Premature EOF while reading JPG.")
            }
            let marker = Int(raw[at + 1])
            at += 2
            switch marker {
            case 0xC0, 0xC1, 0xC2:
                let precision: Int = try u16(raw, at + 2) >> 8
                if precision != 8 {
                    throw IOException("Byte array must have 8 bits per component.")
                }
                let height: Int = try u16(raw, at + 3)
                let width: Int = try u16(raw, at + 5)
                if at + 7 >= raw.count {
                    throw IOException("Premature EOF while reading JPG.")
                }
                let components = Int(raw[at + 7])
                return jpegImage(raw, width, height, components, invert, profiles)
            case 0xC3, 0xC5, 0xC6, 0xC7, 0xC8, 0xC9, 0xCA, 0xCB, 0xCD, 0xCE, 0xCF:
                throw IOException("Byte array unsupported JPEG marker: " + String(marker))
            case 0xD0, 0xD1, 0xD2, 0xD3, 0xD4, 0xD5, 0xD6, 0xD7, 0xD8, 0x01:
                continue
            default:
                let length: Int = try u16(raw, at)
                if marker == 0xEE && length - 2 >= 12 && looking(raw, at + 2, "Adobe") {
                    invert = true
                }
                if marker == 0xE2 && length - 2 >= 14 && looking(raw, at + 2, "ICC_PROFILE") && at + length <= raw.count {
                    let order: Int = Swift.max(1, Int(raw[at + 14]))
                    profiles.put(order, [UInt8](raw[(at + 16)..<(at + length)]))
                }
                at += Swift.max(2, length)
            }
        }
    }

    private static func jpegImage(_ raw: [UInt8], _ width: Int, _ height: Int, _ components: Int, _ invert: Bool,
                                  _ profiles: JMap<Int, [UInt8]>) -> PdfImage {
        var space: String = "/DeviceCMYK"
        var n = 4
        var entries: String = ""
        if components == 1 {
            space = "/DeviceGray"
            n = 1
        } else if components == 3 {
            space = "/DeviceRGB"
            n = 3
        } else if invert {
            // Adobe's programs write the inks the other way round
            entries = "/Decode[1 0 1 0 1 0 1 0]"
        }
        let image = PdfImage(width, height, 8, n, space, "/DCTDecode", entries, raw)
        // the profile stands in one or more parts, numbered from 1
        var profile: [UInt8] = []
        var part = 1
        while let bytes = profiles.get(part) {
            profile.append(contentsOf: bytes)
            part += 1
        }
        // PORT: Java's library reads the profile and has the number of colours from it; one that is not
        // sound or is for another number of colours is left out here
        let kind: String = n == 1 ? "GRAY" : (n == 3 ? "RGB " : "CMYK")
        let whole: Bool = part - 1 == profiles.size() && profile.count >= 128
        if whole && looking(profile, 36, "acsp") && looking(profile, 16, kind) {
            image.profile = profile
        }
        return image
    }

    // ----------------------------------------------------------------------------------- PNG
    /** What the parts of a PNG file before its picture data say. */
    private struct Header {
        var width = 0
        var height = 0
        var depth = 0
        var type = 0
        var interlaced = false
        var channels = 1
        var palette: [UInt8] = []
        var transparency: [UInt8] = []

        /** The bytes of a row of `w` points. */
        func rowBytes(_ w: Int) -> Int {
            return (w * channels * depth + 7) / 8
        }
    }

    /** One of the passes a picture is stored in: where its first point lies and the steps to the next. */
    private struct Pass {
        let x0: Int
        let y0: Int
        let dx: Int
        let dy: Int
    }

    private static func header(_ raw: [UInt8], _ at: Int, _ length: Int) throws -> Header {
        if length != 13 || at + 13 > raw.count {
            throw IOException("Bad length for IHDR chunk!")
        }
        var h = Header()
        h.width = try u32(raw, at)
        h.height = try u32(raw, at + 4)
        h.depth = Int(raw[at + 8])
        h.type = Int(raw[at + 9])
        if h.width <= 0 || h.height <= 0 || h.width > jIntMax || h.height > jIntMax {
            throw IOException("Image width or height is not above 0!")
        }
        if h.width > jIntMax / 4 / h.height {
            throw IOException("Dimensions (width=" + String(h.width) + " height=" + String(h.height) + ") are too large")
        }
        let sound: Bool
        switch h.type {
        case 0:
            h.channels = 1
            sound = h.depth == 1 || h.depth == 2 || h.depth == 4 || h.depth == 8 || h.depth == 16
        case 3:
            h.channels = 1
            sound = h.depth == 1 || h.depth == 2 || h.depth == 4 || h.depth == 8
        case 2, 4, 6:
            h.channels = h.type == 2 ? 3 : (h.type == 4 ? 2 : 4)
            sound = h.depth == 8 || h.depth == 16
        default:
            sound = false
        }
        if !sound {
            throw IOException("Bad color type and bit depth in the IHDR chunk!")
        }
        if raw[at + 10] != 0 || raw[at + 11] != 0 || raw[at + 12] > 1 {
            throw IOException("Unknown compression, filter or interlace method!")
        }
        h.interlaced = raw[at + 12] == 1
        return h
    }

    private static func png(_ raw: [UInt8]) throws -> PdfImage {
        if raw.count < 8 || [UInt8](raw[0..<8]) != PNG {
            throw IOException("Bad PNG signature!")
        }
        var found: Header? = nil
        var data: [UInt8] = []
        var inData = false
        var at = 8
        while at + 8 <= raw.count {
            let length: Int = try u32(raw, at)
            let isData: Bool = looking(raw, at + 4, "IDAT")
            if inData && !isData {
                break
            }
            let from: Int = at + 8
            if isData {
                inData = true
                // a file that is cut short gives what is left of it
                data.append(contentsOf: raw[from..<Swift.min(raw.count, from + length)])
            } else {
                if from + length + 4 > raw.count {
                    throw IOException("Error reading PNG metadata")
                }
                if looking(raw, at + 4, "IHDR") {
                    found = try header(raw, from, length)
                } else if looking(raw, at + 4, "PLTE") {
                    found?.palette = [UInt8](raw[from..<(from + Swift.min(length, 768) / 3 * 3)])
                } else if looking(raw, at + 4, "tRNS") {
                    found?.transparency = [UInt8](raw[from..<(from + length)])
                } else if looking(raw, at + 4, "IEND") {
                    break
                }
            }
            at = from + length + 4
        }
        guard let h = found, inData else {
            throw IOException("Error reading PNG metadata")
        }
        if h.type == 3 && h.palette.isEmpty {
            throw IOException("Required PLTE chunk missing")
        }
        return try pngImage(h, data)
    }

    private static func passes(_ h: Header) -> JList<Pass> {
        if !h.interlaced {
            return JList<Pass>.of(Pass(x0: 0, y0: 0, dx: 1, dy: 1))
        }
        return JList<Pass>.of(Pass(x0: 0, y0: 0, dx: 8, dy: 8), Pass(x0: 4, y0: 0, dx: 8, dy: 8), Pass(x0: 0, y0: 4, dx: 4, dy: 8),
                Pass(x0: 2, y0: 0, dx: 4, dy: 4), Pass(x0: 0, y0: 2, dx: 2, dy: 4), Pass(x0: 1, y0: 0, dx: 2, dy: 2),
                Pass(x0: 0, y0: 1, dx: 1, dy: 2))
    }

    private static func pngImage(_ h: Header, _ data: [UInt8]) throws -> PdfImage {
        if data.count < 2 || data[0] & 15 != 8 || (Int(data[0]) * 256 + Int(data[1])) % 31 != 0 {
            throw IOException("Error reading PNG image data")
        }
        var expected = 0
        for p in passes(h) {
            let w: Int = (h.width - p.x0 + p.dx - 1) / p.dx
            let rows: Int = (h.height - p.y0 + p.dy - 1) / p.dy
            if w > 0 && rows > 0 {
                expected += (h.rowBytes(w) + 1) * rows
            }
        }
        // data after the picture is left alone, as Java does
        let got: JZip.Inflated = try JZip.inflateFrom(data, 2, data.count, expected + 65536, 0)
        if got.bytes.count < expected {
            throw IOException("Error reading PNG image data")
        }
        if let image = try asItIs(h, data, got, expected) {
            return image
        }
        return try decoded(h, got.bytes)
    }

    /**
     * A picture whose data can go into the file as it is, because a PDF knows the way its rows are
     * stored: not interlaced, nothing transparent, at most 8 bits. Nil when it is not such a picture.
     */
    private static func asItIs(_ h: Header, _ data: [UInt8], _ got: JZip.Inflated, _ expected: Int) throws -> PdfImage? {
        if h.interlaced || h.type > 3 || h.depth > 8 || !h.transparency.isEmpty || got.bytes.count != expected {
            return nil
        }
        let next: Int = got.next
        if data.count - next < 4 {
            return nil
        }
        let sum: Int = try u32(data, next)
        if sum != Int(JZip.adler32(got.bytes)) {
            return nil
        }
        let row: Int = h.rowBytes(h.width)
        for y in 0..<h.height {
            if got.bytes[y * (row + 1)] > 4 {
                throw IOException("Unknown row filter type (= " + String(got.bytes[y * (row + 1)]) + ")!")
            }
        }
        var space: String = h.type == 0 ? "/DeviceGray" : "/DeviceRGB"
        if h.type == 3 {
            // colours that the palette does not have are black
            var palette: [UInt8] = h.palette
            let colors: Int = 1 << h.depth
            while palette.count < colors * 3 {
                palette.append(0)
            }
            palette = [UInt8](palette[0..<(colors * 3)])
            space = "[/Indexed/DeviceRGB " + String(colors - 1) + "<" + jHexText(palette) + ">]"
        }
        let columns: String = "/Columns " + String(h.width)
        let parms: String = "/DecodeParms<</Predictor 15/Colors " + String(h.channels) + "/BitsPerComponent " + String(h.depth)
                + columns + ">>"
        return PdfImage(h.width, h.height, h.depth, h.channels, space, "/FlateDecode", parms, [UInt8](data[0..<(next + 4)]))
    }

    private static func paeth(_ a: Int, _ b: Int, _ c: Int) -> Int {
        let p: Int = a + b - c
        let pa: Int = abs(p - a)
        let pb: Int = abs(p - b)
        let pc: Int = abs(p - c)
        if pa <= pb && pa <= pc {
            return a
        }
        return pb <= pc ? b : c
    }

    /** Undoes the filter of a row, given the row above it. */
    private static func unfilter(_ filter: Int, _ row: inout [UInt8], _ above: [UInt8], _ step: Int) throws {
        switch filter {
        case 0:
            return
        case 1:
            var i = step
            while i < row.count {
                row[i] = row[i] &+ row[i - step]
                i += 1
            }
        case 2:
            for i in 0..<row.count {
                row[i] = row[i] &+ above[i]
            }
        case 3:
            for i in 0..<row.count {
                let left: Int = i >= step ? Int(row[i - step]) : 0
                row[i] = row[i] &+ UInt8((left + Int(above[i])) / 2)
            }
        case 4:
            for i in 0..<row.count {
                let left: Int = i >= step ? Int(row[i - step]) : 0
                let corner: Int = i >= step ? Int(above[i - step]) : 0
                row[i] = row[i] &+ UInt8(paeth(left, Int(above[i]), corner))
            }
        default:
            throw IOException("Unknown row filter type (= " + String(filter) + ")!")
        }
    }

    /** A picture point by point: its colours with 8 bits each, and a mask when a point is not fully covering. */
    // PORT: Java hands gray through its colour management, which makes the middle grays of such
    // pictures lighter; here a gray stays the gray of the file.
    private static func decoded(_ h: Header, _ bytes: [UInt8]) throws -> PdfImage {
        let count: Int = h.width * h.height
        var rgb = [UInt8](repeating: 0, count: count * 3)
        var alpha = [UInt8](repeating: 255, count: count)
        var clear = false
        let step: Int = Swift.max(1, h.channels * h.depth / 8)
        let top: Int = (1 << h.depth) - 1
        let t: [UInt8] = h.transparency
        // the one colour that is transparent, for pictures without a palette
        var key: [Int] = []
        if (h.type == 0 && t.count >= 2) || (h.type == 2 && t.count >= 6) {
            for i in 0..<h.channels {
                key.append((Int(t[i * 2]) << 8 | Int(t[i * 2 + 1])) & top)
            }
        }
        var at = 0
        for p in passes(h) {
            let w: Int = (h.width - p.x0 + p.dx - 1) / p.dx
            let rows: Int = (h.height - p.y0 + p.dy - 1) / p.dy
            if w <= 0 || rows <= 0 {
                continue
            }
            let length: Int = h.rowBytes(w)
            var above = [UInt8](repeating: 0, count: length)
            var v: [Int] = [0, 0, 0, 0]
            for y in 0..<rows {
                let filter = Int(bytes[at])
                var row = [UInt8](bytes[(at + 1)..<(at + 1 + length)])
                at += 1 + length
                try unfilter(filter, &row, above, step)
                for x in 0..<w {
                    for k in 0..<h.channels {
                        let i: Int = x * h.channels + k
                        if h.depth == 8 {
                            v[k] = Int(row[i])
                        } else if h.depth == 16 {
                            v[k] = Int(row[i * 2]) << 8 | Int(row[i * 2 + 1])
                        } else {
                            let bit: Int = i * h.depth
                            v[k] = (Int(row[bit / 8]) >> (8 - h.depth - bit % 8)) & top
                        }
                    }
                    let to: Int = (p.y0 + y * p.dy) * h.width + p.x0 + x * p.dx
                    var a = 255
                    if h.type == 3 {
                        let color: Int = v[0] * 3
                        if color + 2 < h.palette.count {
                            rgb[to * 3] = h.palette[color]
                            rgb[to * 3 + 1] = h.palette[color + 1]
                            rgb[to * 3 + 2] = h.palette[color + 2]
                        }
                        if v[0] < t.count {
                            a = Int(t[v[0]])
                        }
                    } else {
                        let colors: Int = h.type == 0 || h.type == 4 ? 1 : 3
                        if !key.isEmpty {
                            var same = true
                            for k in 0..<colors where v[k] != key[k] {
                                same = false
                            }
                            a = same ? 0 : 255
                        }
                        if h.type >= 4 {
                            a = v[colors] * 255 / top
                        }
                        for k in 0..<3 {
                            rgb[to * 3 + k] = UInt8(v[colors == 1 ? 0 : k] * 255 / top)
                        }
                    }
                    if a != 255 {
                        clear = true
                        alpha[to] = UInt8(a)
                    }
                }
                above = row
            }
        }
        let image = PdfImage(h.width, h.height, 8, 3, "/DeviceRGB", "/FlateDecode", "", JZip.zlibDeflate(rgb))
        if clear {
            image.mask = PdfImage(h.width, h.height, 8, 1, "/DeviceGray", "/FlateDecode", "", JZip.zlibDeflate(alpha))
        }
        return image
    }
}
