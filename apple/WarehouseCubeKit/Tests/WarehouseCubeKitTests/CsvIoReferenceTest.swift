import Foundation
import XCTest
@testable import WarehouseCubeKit

/**
 * Reading freight lists and writing plans as CSV, against reference results
 * (parity/make_engine_rest_golden.py): every column alias, separators and quoting as they are
 * guessed from the text, every message for a row that cannot be used, and the plan file byte for
 * byte.
 */
final class CsvIoReferenceTest: XCTestCase {

    // PORT: `try!` because a `static let` cannot throw; a reference file that cannot be read stops
    // the tests, as it does in Java (where the class then cannot be loaded).
    private static let DATA: PyDict = try! Golden.loadMap("engine/csvio.json")

    // PORT: helper. JUnit's `@TempDir`: a new, empty folder for one test.
    private static func tempDir() throws -> String {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("warehousecube-csv-" + jRandomHex())
        do {
            try FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        } catch {
            throw UncheckedIOException(url.path, error)
        }
        return url.path
    }

    // PORT: helper. JUnit removes the folder of `@TempDir` after the test.
    private static func removeDir(_ path: String) {
        try? FileManager.default.removeItem(atPath: path)
    }

    private static func outcome(_ read: () throws -> JList<ItemType>) throws -> PyDict {
        let out = PyDict()
        do {
            let items: JList<ItemType> = try read()
            out.put("items", try RestCases.itemDocs(items))
        } catch let e as CsvIo.CsvError {
            let d = PyDict()
            d.put("message", e.getMessage())
            d.put("errors", e.errors)
            out.put("csv_error", d)
        } catch let e as CsvIo.FormatError {
            out.put("format_error", e.getMessage())
        }
        return out
    }

    private static func textOf(_ c: PyDict) throws -> String {
        if c.containsKey("text") {
            return try Py.s(c.get("text"))
        }
        let b = StringBuilder()
        for piece in try Py.list(c.get("pieces")) {
            let p = try Py.list(piece)
            // ((Number) x).intValue()
            let times: Int = try Py.i(p.get(1))
            b.append(try Py.s(p.get(0)).jRepeat(times))
        }
        return b.toString()
    }

    func testReadingText() throws {
        let cases: PyList = try Py.list(CsvIoReferenceTest.DATA.get("read"))
        let n = try RestCases.replay("csvio.json read", cases) { (c: PyDict) throws -> Any? in
            let got: PyDict = try CsvIoReferenceTest.outcome {
                return try CsvIo.readItemsText(CsvIoReferenceTest.textOf(c))
            }
            if try Py.map(c.get("expected")).containsKey("items_sha1") {
                let items: PyList = try Py.list(got.get("items"))
                let d = PyDict()
                let sha1: String = try EngineCases.digest(items)
                d.put("items_sha1", sha1)
                d.put("count", items.size())
                return d
            }
            return got
        }
        XCTAssertTrue(n >= 600, "cases: " + String(n))
    }

    func testReadingFiles() throws {
        let tmp = try CsvIoReferenceTest.tempDir()
        defer {
            CsvIoReferenceTest.removeDir(tmp)
        }
        let cases: PyList = try Py.list(CsvIoReferenceTest.DATA.get("files"))
        let n = try RestCases.replay("csvio.json files", cases) { (c: PyDict) throws -> Any? in
            let path = tmp + "/items.csv"
            // Base64.getDecoder().decode(...)
            guard let bytes = Data(base64Encoded: try Py.s(c.get("bytes"))) else {
                throw IllegalArgumentException("Illegal base64 text")
            }
            try jWriteBytes(path, [UInt8](bytes))
            return try CsvIoReferenceTest.outcome {
                return try CsvIo.readItemsCsv(path)
            }
        }
        XCTAssertTrue(n >= 8)
        XCTAssertThrowsError(try CsvIo.readItemsCsv(tmp + "/no such file.csv")) { e in
            XCTAssertTrue(e is UncheckedIOException)
        }
    }

    func testNumbers() throws {
        let rows: PyList = try Py.list(CsvIoReferenceTest.DATA.get("parse_number"))
        XCTAssertTrue(rows.size() >= 70)
        let wrong = JList<String>()
        for row in rows {
            let r = try Py.list(row)
            let text: String = try Py.s(r.get(0))
            var got: Any? = nil
            do {
                let number: Double = try CsvIo.parseNumber(text)
                got = try EngineCases.clean(number)
            } catch is NumberFormatException {
                let d = PyDict()
                d.put("error", true)
                got = d
            }
            // PORT: the Java catches the AssertionError of `Golden.assertSame` to name the text;
            // here `RestCases.same` says whether it differs and `Golden.assertSame` lists how.
            if !RestCases.same(r.get(1), got, 0.0, []) {
                wrong.add("'" + text + "': differs from the reference")
            }
            Golden.assertSame(r.get(1), got, 0.0)
        }
        XCTAssertTrue(wrong.isEmpty(), jJoin("\n", wrong))
    }

    func testYesAndNo() throws {
        let rows: PyList = try Py.list(CsvIoReferenceTest.DATA.get("parse_bool"))
        XCTAssertTrue(rows.size() >= 40)
        for row in rows {
            let r = try Py.list(row)
            let text: String = try Py.s(r.get(0))
            var got: Any? = nil
            do {
                let flag: Bool = try CsvIo.parseBool(text, Py.b(r.get(1)))
                got = flag
            } catch let e as IllegalArgumentException {
                let d = PyDict()
                d.put("error", e.getMessage())
                got = d
            }
            Golden.assertSame(r.get(2), got, 0.0)
        }
    }

    func testLongFreightIsGuessedFromTheSize() throws {
        let rows: PyList = try Py.list(CsvIoReferenceTest.DATA.get("guess_long"))
        XCTAssertTrue(rows.size() >= 13)
        for row in rows {
            let r = try Py.list(row)
            let length: Double = try RestCases.need(EngineCases.num(r.get(0)))
            let width: Double = try RestCases.need(EngineCases.num(r.get(1)))
            let height: Double = try RestCases.need(EngineCases.num(r.get(2)))
            let got: Bool = try CsvIo.guessLong(length, width, height)
            assertEquals(r.get(3), got, jStr(r))
        }
    }

    func testColumnNamesAndWords() throws {
        let aliases = PyDict()
        for e in CsvIo.ALIASES.entrySet() {
            aliases.put(e.key, RestCases.texts(e.value))
        }
        Golden.assertSame(CsvIoReferenceTest.DATA.get("aliases"), aliases, 0.0)
        // new ArrayList<>(new TreeSet<>(words)): the words in their order as texts
        let trueWords: JList<String> = CsvIo.TRUE_WORDS.toList()
        trueWords.sort { (a: String, b: String) -> Int in
            return jCompare(a, b)
        }
        assertEquals(CsvIoReferenceTest.DATA.get("true_words"), RestCases.texts(trueWords), "true words")
        let falseWords: JList<String> = CsvIo.FALSE_WORDS.toList()
        falseWords.sort { (a: String, b: String) -> Int in
            return jCompare(a, b)
        }
        assertEquals(CsvIoReferenceTest.DATA.get("false_words"), RestCases.texts(falseWords), "false words")
        assertEquals(CsvIoReferenceTest.DATA.get("plan_columns"), RestCases.texts(CsvIo.PLAN_COLUMNS), "plan columns")
    }

    func testWritingAPlan() throws {
        let tmp = try CsvIoReferenceTest.tempDir()
        defer {
            CsvIoReferenceTest.removeDir(tmp)
        }
        let cases: PyList = try Py.list(CsvIoReferenceTest.DATA.get("write"))
        XCTAssertTrue(cases.size() >= 12)
        for o in cases {
            let c = try Py.map(o)
            let name: String = try Py.s(c.get("name"))
            let truck: Truck = try EngineCases.truck(Py.map(c.get("truck")))
            let items: JList<ItemType> = try EngineCases.items(c.get("items"))
            let opts: PackOptions = try RestCases.options(Py.map(c.get("options")))
            let placed: JList<Placement> = try EngineCases.placements(c.get("placements"), items)
            let left: JList<Unplaced> = try RestCases.unplaced(c.get("unplaced"), items)
            let res: PackResult = try Optimizer.assess(truck, placed, opts, left, "")
            let rows = PyList()
            for row in try CsvIo.planRows(res) {
                rows.add(row)
            }
            let cleanRows: Any? = try EngineCases.clean(rows)
            // PORT: the Java catches the AssertionError of `Golden.assertSame` and throws it again
            // with the name of the case; here the name is reported beside the differences.
            if !RestCases.same(c.get("rows"), cleanRows, 0.0, []) {
                XCTFail(name + ": the rows differ from the reference")
            }
            Golden.assertSame(c.get("rows"), cleanRows, 0.0)
            let planText: String = try CsvIo.planText(res)
            assertEquals(c.get("expected"), planText, name)
            let path = tmp + "/plan.csv"
            try CsvIo.writePlanCsv(res, path)
            let raw: [UInt8] = try jReadBytes(path)
            let wanted: [UInt8] = jUtf8(try Py.s(c.get("expected")))
            XCTAssertEqual(wanted, raw, name)
            let hex: String = jHexText(jSha1(raw))
            assertEquals(c.get("sha1_of_bytes"), hex, name)
        }
    }
}
