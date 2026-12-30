import Foundation
import XCTest
@testable import WarehouseCubeKit

/** Compressing, archives and XML: what the Java program takes from its libraries. */
final class ZipXmlTests: XCTestCase {
    /** The same numbers in every run. */
    private struct Numbers {
        var state: UInt32

        init(_ seed: UInt32) {
            state = seed
        }

        /** A number from 0 up to, not including, `n`. */
        mutating func next(_ n: Int) -> Int {
            state = state &* 1664525 &+ 1013904223
            return Int(state >> 8) % n
        }
    }

    private func samples() -> [[UInt8]] {
        var numbers = Numbers(7)
        var out: [[UInt8]] = [[], [65], [65, 66], [7, 7, 7], jUtf8("hello hello hello hello")]
        out.append([UInt8](repeating: 97, count: 300))
        out.append([UInt8](repeating: 0, count: 70000))
        var noise: [UInt8] = []
        for _ in 0..<70000 {
            noise.append(UInt8(numbers.next(256)))
        }
        out.append(noise)
        var words: [UInt8] = []
        while words.count < 1300000 {
            let word = numbers.next(500)
            words.append(contentsOf: jUtf8("<c r=\"A" + String(word) + "\"><v>"))
            words.append(contentsOf: jUtf8(String(word * 7) + "</v></c>"))
        }
        out.append(words)
        // very uneven use of the bytes: their codes would be longer than the format allows
        var uneven: [UInt8] = []
        var a = 1
        var b = 1
        for k in 0..<24 {
            uneven.append(contentsOf: [UInt8](repeating: UInt8(k), count: a))
            let sum = a + b
            a = b
            b = sum
        }
        for i in 0..<uneven.count {
            uneven.swapAt(i, numbers.next(uneven.count))
        }
        out.append(uneven)
        return out
    }

    /** Whatever is thrown for damaged input is an exception of the kind that the program catches. */
    private func survives(_ what: String, _ body: () throws -> Void) {
        do {
            try body()
        } catch {
            XCTAssertTrue(error is JException, what + ": " + String(describing: error))
        }
    }

    // ------------------------------------------------------------------ compressing

    func testWhatIsCompressedComesBack() throws {
        for data in samples() {
            let packed = JZip.deflate(data)
            XCTAssertTrue(try JZip.inflate(packed, data.count) == data, String(data.count) + " bytes")
            XCTAssertLessThan(packed.count, data.count + data.count / 1000 + 20)
            let wrapped = JZip.zlibDeflate(data)
            XCTAssertTrue(try JZip.zlibInflate(wrapped, data.count) == data, String(data.count) + " bytes with zlib")
            if !data.isEmpty {
                XCTAssertThrowsError(try JZip.inflate(packed, data.count - 1)) { XCTAssertTrue($0 is IOException) }
            }
        }
        XCTAssertLessThan(JZip.deflate([UInt8](repeating: 0, count: 70000)).count, 200)
    }

    func testBlocksOfEachKindAreRead() throws {
        let hello = jUtf8("hello")
        XCTAssertEqual(hello, try JZip.inflate([0xCB, 0x48, 0xCD, 0xC9, 0xC9, 0x07, 0x00], 100))
        XCTAssertEqual(hello, try JZip.inflate([0x01, 0x05, 0x00, 0xFA, 0xFF, 0x68, 0x65, 0x6C, 0x6C, 0x6F], 100))
        // a file that another program has compressed, with dynamic codes
        let path = Golden.url("io/exports/paragraphs.json.gz").path
        let packed = try jReadBytes(path)
        let text = try JZip.gunzip(packed)
        XCTAssertGreaterThan(text.count, packed.count)
        let doc = try Py.map(try Json.loads(String(decoding: text, as: UTF8.self)))
        XCTAssertFalse(try Py.list(doc.get("paragraphs")).isEmpty())
        // two members one after the other
        XCTAssertTrue(try JZip.gunzip(packed + packed) == text + text)
    }

    func testCheckSums() {
        XCTAssertEqual(0, JZip.crc32([]))
        XCTAssertEqual(0xCBF43926, JZip.crc32(jUtf8("123456789")))
        XCTAssertEqual(0x352441C2, JZip.crc32(jUtf8("abc")))
        XCTAssertEqual(1, JZip.adler32([]))
        XCTAssertEqual(0x091E01DE, JZip.adler32(jUtf8("123456789")))
        XCTAssertEqual(0x11E60398, JZip.adler32(jUtf8("Wikipedia")))
    }

    func testDamagedDataIsAnErrorAndNeverTheEnd() throws {
        XCTAssertThrowsError(try JZip.inflate([], 10))
        XCTAssertThrowsError(try JZip.inflate([0x07], 10))
        XCTAssertThrowsError(try JZip.gunzip([0x1F, 0x8B]))
        XCTAssertThrowsError(try JZip.zlibInflate([0x78], 10))
        XCTAssertThrowsError(try JZip.zlibInflate([0x78, 0x9D, 0, 0, 0, 0, 0], 10))
        var numbers = Numbers(3)
        var text: [UInt8] = []
        for _ in 0..<500 {
            text.append(UInt8(97 + numbers.next(1 + numbers.next(26))))
        }
        let packed = JZip.deflate(text)
        for n in 0..<packed.count {
            XCTAssertThrowsError(try JZip.inflate([UInt8](packed[0..<n]), 100000), "cut at " + String(n)) {
                XCTAssertTrue($0 is IOException)
            }
            for bit in 0..<8 {
                var bad = packed
                bad[n] ^= UInt8(1 << bit)
                survives("bit " + String(bit) + " of byte " + String(n)) {
                    _ = try JZip.inflate(bad, 100000)
                }
            }
        }
        for _ in 0..<20000 {
            var noise: [UInt8] = []
            for _ in 0..<(1 + numbers.next(60)) {
                noise.append(UInt8(numbers.next(256)))
            }
            survives("noise") {
                _ = try JZip.inflate(noise, 100000)
            }
        }
    }

    // ------------------------------------------------------------------ archives

    private func smallArchive() -> [UInt8] {
        let w = ZipWriter()
        w.add("a.xml", jUtf8("<a>one one one one one</a>"))
        w.add("xl/\u{E9}.xml", jUtf8("<b/>"))
        w.add("empty", [])
        return w.finish()
    }

    func testAnArchiveThatIsWrittenIsRead() throws {
        let data = smallArchive()
        XCTAssertEqual(data, smallArchive())
        let zip = try ZipFile(data)
        XCTAssertEqual(["a.xml", "xl/\u{E9}.xml", "empty"], zip.entries().a.map { $0.name })
        let first = try jNeed(zip.getEntry("a.xml"))
        XCTAssertEqual(26, first.size)
        XCTAssertEqual(8, first.method)
        XCTAssertFalse(first.encrypted)
        XCTAssertFalse(first.isDirectory())
        XCTAssertEqual(jUtf8("<a>one one one one one</a>"), try zip.read(first, 26))
        XCTAssertThrowsError(try zip.read(first, 25)) { XCTAssertTrue($0 is IOException) }
        XCTAssertEqual(jUtf8("<b/>"), try zip.read(try jNeed(zip.getEntry("xl/\u{E9}.xml")), 100))
        XCTAssertEqual([], try zip.read(try jNeed(zip.getEntry("empty")), 0))
        XCTAssertNil(zip.getEntry("b"))
        XCTAssertEqual(0, try ZipFile(ZipWriter().finish()).entries().size())
    }

    func testAnArchiveWithSomethingAroundIt() throws {
        let zip = try ZipFile(jUtf8("something before it") + smallArchive() + jUtf8("and after it"))
        XCTAssertEqual(jUtf8("<b/>"), try zip.read(try jNeed(zip.getEntry("xl/\u{E9}.xml")), 100))
    }

    func testOfTwoEntriesWithOneNameTheFirstIsFound() throws {
        let w = ZipWriter()
        w.add("x", [1])
        w.add("x", [2])
        let zip = try ZipFile(w.finish())
        XCTAssertEqual(2, zip.entries().size())
        XCTAssertEqual([1], try zip.read(try jNeed(zip.getEntry("x")), 10))
        XCTAssertEqual([2], try zip.read(zip.entries().get(1), 10))
    }

    func testTheWorkbooksOfTheReferenceAreRead() throws {
        let folder = Golden.url("io/importer/files").path
        // two of these do not even start as an archive does
        let broken = ["s_garbage_named_xlsm.xlsm", "s_truncated.xlsx", "t_unreadable_0.xlsx", "x_named_xlsx.xlsx"]
        var workbooks = 0
        for name in try FileManager.default.contentsOfDirectory(atPath: folder) {
            if !name.hasSuffix(".xlsx") && !name.hasSuffix(".xlsm") {
                continue
            }
            let data = try jReadBytes(folder + "/" + name)
            if broken.contains(name) {
                XCTAssertThrowsError(try ZipFile(data), name) { XCTAssertTrue($0 is IOException) }
                continue
            }
            let zip = try ZipFile(data)
            XCTAssertFalse(zip.entries().isEmpty(), name)
            guard let entry = zip.getEntry("xl/workbook.xml") else {
                continue
            }
            let content = try zip.read(entry, 10000000)
            XCTAssertEqual(entry.size, content.count, name)
            XCTAssertEqual(entry.crc, JZip.crc32(content), name)
            let root = try JXml.dom(content)
            XCTAssertEqual("workbook", root.localName, name)
            XCTAssertTrue(root.children.contains(where: { $0.localName == "sheets" }), name)
            workbooks += 1
        }
        XCTAssertGreaterThan(workbooks, 50)
    }

    func testADamagedArchiveIsAnErrorAndNeverTheEnd() {
        let data = smallArchive()
        func readAll(_ bytes: [UInt8]) throws {
            let zip = try ZipFile(bytes)
            for entry in zip.entries() {
                survives(entry.name) {
                    _ = try zip.read(entry, 100000)
                }
            }
        }
        for n in 0..<data.count {
            XCTAssertThrowsError(try ZipFile([UInt8](data[0..<n])), "cut at " + String(n)) { XCTAssertTrue($0 is IOException) }
            for change: UInt8 in [0x01, 0x10, 0x80, 0xFF] {
                var bad = data
                bad[n] ^= change
                survives("byte " + String(n)) {
                    try readAll(bad)
                }
            }
        }
    }

    // ------------------------------------------------------------------ XML

    /** Writes down what the parser tells. */
    private final class Recorder: XmlHandler {
        var out = ""

        override func startElement(_ uri: String, _ localName: String, _ qName: String, _ attributes: [XmlAttribute]) throws {
            out += "<{" + uri + "}" + localName + "|" + qName
            for a in attributes {
                out += " {" + a.uri + "}" + a.localName + "|" + a.qName + "=" + a.value
            }
            out += ">"
        }

        override func endElement(_ uri: String, _ localName: String, _ qName: String) throws {
            out += "</" + qName + ">"
        }

        override func characters(_ text: String) throws {
            out += text
        }
    }

    private func eventsOf(_ bytes: [UInt8]) throws -> String {
        let r = Recorder()
        try JXml.parse(bytes, r)
        return r.out
    }

    private func events(_ text: String) throws -> String {
        return try eventsOf(jUtf8(text))
    }

    func testNamespaces() throws {
        XCTAssertEqual("<{u}a|p:a {u}b|p:b=1 {}c|c=2><{u}d|p:d></p:d><{v}q|q {}z|z=1></q><{}e|e></e></p:a>",
                       try events("<p:a xmlns:p=\"u\" p:b=\"1\" c=\"2\"><p:d/><q xmlns=\"v\" z=\"1\"/><e/></p:a>"))
        XCTAssertEqual("<{u}a|a><{}b|b></b></a>", try events("<a xmlns=\"u\"><b xmlns=\"\"/></a>"))
        XCTAssertEqual("<{}a|a {http://www.w3.org/XML/1998/namespace}space|xml:space=preserve></a>", try events("<a xml:space='preserve'/>"))
    }

    func testReferencesAndNormalisation() throws {
        XCTAssertEqual("<{}a|a>&<>\"'AB\u{1F600}</a>", try events("<a>&amp;&lt;&gt;&quot;&apos;&#65;&#x42;&#x1F600;</a>"))
        XCTAssertEqual("<{}a|a {}b|b= x  y  z w \n\t >1\n2\n3\n\r4</a>",
                       try events("<a b=\" x\n y\t z\r\nw &#10;&#9; \">1\r\n2\r3\n&#13;4</a>"))
        XCTAssertEqual("<{}a|a>x<&]]y]</a>", try events("<a><!-- c --><![CDATA[x<&]]y]]]><?p d?></a>"))
        XCTAssertEqual("<{}\u{E9}|\u{E9} {}b|b=\u{FC}></\u{E9}>", try events("<\u{E9} b=\"\u{FC}\"/>"))
    }

    func testTheDocumentType() throws {
        XCTAssertEqual("<{}a|a {}b|b=v>1<{}b|b>v</b>2</a>",
                       try events("<!DOCTYPE a [<!ENTITY e \"v\"><!ENTITY f \"<b>&e;</b>\">]><a b=\"&e;\">1&f;2</a>"))
        XCTAssertEqual("<{}a|a {}z|z=k j {}x|x=def {}y|y=p></a>",
                       try events("<!DOCTYPE a [<!ATTLIST a x CDATA \"def\" y (p|q) \"p\" z ID #IMPLIED>]><a z=\"  k  j \"/>"))
        // what stands elsewhere is not loaded
        XCTAssertEqual("<{}a|a>12</a>", try events("<!DOCTYPE a [<!ENTITY e SYSTEM \"file:///etc/passwd\">]><a>1&e;2</a>"))
        XCTAssertEqual("<{}a|a></a>", try events("<!DOCTYPE a SYSTEM \"x.dtd\"><a>&foo;</a>"))
        // entities that would grow without end
        var bomb = "<!DOCTYPE a [<!ENTITY e0 \"aaaaaaaaaa\">"
        for i in 1..<10 {
            bomb += "<!ENTITY e" + String(i) + " \"" + String(repeating: "&e" + String(i - 1) + ";", count: 10) + "\">"
        }
        XCTAssertThrowsError(try events(bomb + "]><a>&e9;</a>")) { XCTAssertTrue($0 is SAXException) }
        XCTAssertThrowsError(try events(bomb + "]><a b=\"&e9;\"/>")) { XCTAssertTrue($0 is SAXException) }
        XCTAssertThrowsError(try events("<!DOCTYPE a [<!ENTITY e \"&f;\"><!ENTITY f \"&e;\">]><a>&e;</a>")) {
            XCTAssertTrue($0 is SAXException)
        }
    }

    func testEncodings() throws {
        let want = "<{}a|a {}b|b=\u{E9}>x</a>"
        let body = "<a b=\"\u{E9}\">x</a>"
        XCTAssertEqual(want, try eventsOf([0xEF, 0xBB, 0xBF] + jUtf8(body)))
        for big in [true, false] {
            let text = "<?xml version=\"1.0\" encoding=\"UTF-16\"?>" + body
            var bytes: [UInt8] = []
            for u in text.utf16 {
                let high = UInt8(u >> 8)
                let low = UInt8(u & 255)
                bytes.append(big ? high : low)
                bytes.append(big ? low : high)
            }
            let mark: [UInt8] = big ? [0xFE, 0xFF] : [0xFF, 0xFE]
            XCTAssertEqual(want, try eventsOf(mark + bytes))
            XCTAssertEqual(want, try eventsOf(bytes))
        }
        for name in ["ISO-8859-1", "windows-1252"] {
            let head = jUtf8("<?xml version=\"1.0\" encoding=\"" + name + "\"?><a b=\"")
            XCTAssertEqual(want, try eventsOf(head + [0xE9] + jUtf8("\">x</a>")))
        }
        XCTAssertEqual("<{}a|a>\u{20AC}</a>",
                       try eventsOf(jUtf8("<?xml version=\"1.0\" encoding=\"windows-1252\"?><a>") + [0x80] + jUtf8("</a>")))
        XCTAssertThrowsError(try eventsOf(jUtf8("<?xml version=\"1.0\" encoding=\"US-ASCII\"?><a>") + [0xE9] + jUtf8("</a>")))
        let wrong: [[UInt8]] = [[0xE9], [0xC3], [0xC0, 0x80], [0xED, 0xA0, 0x80], [0xF4, 0x90, 0x80, 0x80], [0xFF], [0xEF, 0xBF, 0xBF]]
        for w in wrong {
            XCTAssertThrowsError(try eventsOf(jUtf8("<a>") + w + jUtf8("</a>")), jHexText(w)) { XCTAssertTrue($0 is SAXException) }
        }
    }

    func testWhatIsNotWellFormedIsAnError() {
        let texts: [String] = [
            "", "  ", "x", "<a>", "<a></b>", "<a><b></a></b>", "<a/><b/>", "<a/>x", "<a", "<a b", "<a b=\"1", "<a b=1/>",
            "<a b=\"1\"c=\"2\"/>", "<a b=\"1\" b=\"2\"/>", "<a b=\"<\"/>", "<a>&#0;</a>", "<a>&#xD800;</a>", "<a>&#x110000;</a>",
            "<a>&#99999999999999999999;</a>", "<a>&#;</a>", "<a>&#65</a>", "<a>& b</a>", "<a>&foo;</a>", "<a>]]></a>", "<a><![CDATA[x</a>",
            "<a><!-- -- --></a>", "<a><?xml version=\"1.0\"?></a>", "<p:a/>", "<a p:b=\"1\"/>", "<a xmlns:p=\"\"/>",
            "<a xmlns:p=\"u\" xmlns:q=\"u\" p:b=\"1\" q:b=\"2\"/>", "<a xmlns:xml=\"u\"/>", "<a>\u{1}</a>", "<1a/>", "< a/>", "</a>",
            "<?xml version=\"2.0\"?><a/>", " <?xml version=\"1.0\"?><a/>", "<!DOCTYPE a [", "<!DOCTYPE a [<!ENTITY e \"<b>\">]><a>&e;</b></a>"
        ]
        for text in texts {
            XCTAssertThrowsError(try events(text), text) { XCTAssertTrue($0 is SAXException, text) }
        }
        XCTAssertThrowsError(try events("<a><b></a>")) {
            XCTAssertEqual("The element type \"b\" must be terminated by the matching end-tag \"</b>\".", jMessage($0))
        }
    }

    func testDamagedXmlIsAnErrorAndNeverTheEnd() {
        let text = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><!DOCTYPE a [<!ENTITY e \"<b>x</b>\"><!ATTLIST a k (p|q) \"p\">]>"
            + "<a xmlns:n=\"u\" n:c=\"&#65;\u{E9}\"><!--c-->&e;&lt;<![CDATA[y]]><n:d/>\u{1F600}</a>"
        let data = jUtf8(text)
        for n in 0..<data.count {
            XCTAssertThrowsError(try eventsOf([UInt8](data[0..<n])), "cut at " + String(n)) { XCTAssertTrue($0 is SAXException) }
            for bit in 0..<8 {
                var bad = data
                bad[n] ^= UInt8(1 << bit)
                survives("byte " + String(n)) {
                    _ = try JXml.dom(bad)
                }
            }
        }
    }

    func testAnErrorOfTheHandlerEndsTheReading() {
        final class Stop: JException {
        }
        final class Stopper: XmlHandler {
            var seen = 0

            override func startElement(_ uri: String, _ localName: String, _ qName: String, _ attributes: [XmlAttribute]) throws {
                seen += 1
                if localName == "b" {
                    throw Stop("stop")
                }
            }
        }
        let h = Stopper()
        // what comes after it is not looked at
        XCTAssertThrowsError(try JXml.parse(jUtf8("<a><b/><c/></x>"), h)) { XCTAssertTrue($0 is Stop) }
        XCTAssertEqual(2, h.seen)
    }

    func testTheTree() throws {
        let root = try JXml.dom(jUtf8("<r xmlns=\"u\" xmlns:p=\"v\" p:k=\"1\" k=\"2\">a<b>c<c/>d</b>e<!--x-->f<b>g</b><d/>h</r>"))
        XCTAssertEqual("acdefgh", root.text())
        XCTAssertEqual(["b", "b", "d"], root.children.map { $0.localName })
        XCTAssertEqual("cd", root.children[0].text())
        XCTAssertEqual("u", root.children[0].uri)
        XCTAssertTrue(root.children[0].parent === root)
        XCTAssertNil(root.parent)
        XCTAssertEqual("1", root.attribute("p:k"))
        XCTAssertEqual("1", root.attributeNS("v", "k"))
        XCTAssertEqual("2", root.attributeNS("", "k"))
        XCTAssertEqual("u", root.attribute("xmlns"))
        XCTAssertNil(root.attribute("q"))
    }

    func testElementsNestedVeryDeep() throws {
        let depth = 200000
        let text = String(repeating: "<a>", count: depth) + "x" + String(repeating: "</a>", count: depth)
        XCTAssertEqual("x", try JXml.dom(jUtf8(text)).text())
    }

    func testWhatIsEscapedIsReadBack() throws {
        XCTAssertEqual("a&lt;b&gt;&amp;&quot;&#39;?", JXml.escape("a<b>&\"'\u{1}"))
        let text = " a<b>&\"'\n\t\r\n \u{E9}\u{1F600}]]> "
        let root = try JXml.dom(jUtf8("<a b=\"" + JXml.escape(text) + "\">" + JXml.escape(text) + "</a>"))
        XCTAssertEqual(text, root.text())
        XCTAssertEqual(text, root.attribute("b"))
    }

    func testALargeSheetIsReadQuickly() throws {
        var bytes = jUtf8("<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"><sheetData>")
        let row = jUtf8("<row r=\"1\"><c r=\"A1\" s=\"3\" t=\"s\"><v>12</v></c><c r=\"B1\"><v>3.25</v></c></row>\n")
        for _ in 0..<100000 {
            bytes.append(contentsOf: row)
        }
        bytes.append(contentsOf: jUtf8("</sheetData></worksheet>"))
        final class Counter: XmlHandler {
            var cells = 0

            override func startElement(_ uri: String, _ localName: String, _ qName: String, _ attributes: [XmlAttribute]) throws {
                if localName == "c" {
                    cells += 1
                }
            }
        }
        let counter = Counter()
        let start = Date()
        try JXml.parse(try JZip.inflate(JZip.deflate(bytes), bytes.count), counter)
        XCTAssertEqual(200000, counter.cells)
        // far more than it takes even without optimisation
        XCTAssertLessThan(Date().timeIntervalSince(start), 60)
    }
}
