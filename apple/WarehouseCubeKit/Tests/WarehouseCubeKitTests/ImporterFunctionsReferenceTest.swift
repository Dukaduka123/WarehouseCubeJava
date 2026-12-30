import Foundation
import XCTest
@testable import WarehouseCubeKit

/** The importer's tables and its single functions against the reference (functions.json). */
final class ImporterFunctionsReferenceTest: XCTestCase {

    private func reference() throws -> PyDict {
        return try Golden.loadMap(ImporterCases.BASE + "functions.json")
    }

    private func strings(_ v: Any?) throws -> JList<String> {
        let out = JList<String>()
        for x in try Py.list(v) {
            out.add(try Py.s(x))
        }
        return out
    }

    private func sorted(_ words: JSet<String>) -> JList<String> {
        let tree = JTreeSet<String>()
        tree.addAll(words.items())
        return JList<String>(tree.items())
    }

    func testConstants() throws {
        let ref: PyDict = try reference()
        let ours = PyDict()
        ours.put("LENGTH_TO_CM", Importer.LENGTH_TO_CM)
        ours.put("WEIGHT_TO_KG", Importer.WEIGHT_TO_KG)
        ours.put("MAX_ROWS", Importer.MAX_ROWS)
        ours.put("MAX_ROWS_SHOWN", Importer.MAX_ROWS_SHOWN)
        ours.put("MAX_ISSUES", Importer.MAX_ISSUES)
        ours.put("MAX_FILE_BYTES", Importer.MAX_FILE_BYTES)
        ours.put("MAX_UNZIPPED", Importer.MAX_UNZIPPED)
        ours.put("FIELDS", Importer.FIELDS)
        ours.put("FIELD_KEYS", Importer.FIELD_KEYS)
        ours.put("LENGTH_FIELDS", Importer.LENGTH_FIELDS)
        ours.put("WEIGHT_FIELDS", Importer.WEIGHT_FIELDS)
        ours.put("ALIAS_TABLE", Importer.ALIAS_TABLE)
        ours.put("TYPE_WORDS", Importer.TYPE_WORDS)
        ours.put("ROTATION_WORDS", Importer.ROTATION_WORDS)
        ours.put("PACKED_WORDS", sorted(Importer.PACKED_WORDS))
        ours.put("PACKING_WORDS", sorted(Importer.PACKING_WORDS))
        ours.put("LENGTH_WORDS", Importer.LENGTH_WORDS)
        ours.put("WEIGHT_WORDS", Importer.WEIGHT_WORDS)
        ours.put("SIZE_LABELS", Importer.SIZE_LABELS)
        ours.put("SIZE_UNITS", Importer.SIZE_UNITS)
        ours.put("TEMPLATE_COLUMNS", Importer.TEMPLATE_COLUMNS)
        ours.put("EXAMPLE_ROWS", Importer.EXAMPLE_ROWS)
        Golden.assertSame(ref.get("constants"), ours, 0.0)
    }

    func testParseSize() throws {
        let ref: PyDict = try reference()
        let ours = PyList()
        for c in try Py.maps(ref.get("parse_size")) {
            let text: String? = try Py.sN(c.get("text"))
            ours.add(Py.dict("text", text, "result", try Importer.parseSize(text)))
        }
        Golden.assertSame(ref.get("parse_size"), ours, 0.0)
    }

    func testSuggestMapping() throws {
        let ref: PyDict = try reference()
        let ours = PyList()
        for c in try Py.maps(ref.get("suggest_mapping")) {
            let columns: JList<String> = try strings(c.get("columns"))
            let mapping: JMap<String, String?> = Importer.suggestMapping(columns)
            XCTAssertEqual(Importer.FIELD_KEYS.a, mapping.keySet())
            let matched = PyDict()
            for e in mapping.entrySet() {
                if Py.truthy(e.value) {
                    matched.put(e.key, e.value)
                }
            }
            let norm = PyList()
            let stripped = PyList()
            for x in columns {
                norm.add(Importer.norm(x))
                stripped.add(Importer.stripUnit(Importer.norm(x)))
            }
            ours.add(Py.dict("columns", columns, "matched", matched, "norm", norm, "strip_unit", stripped))
        }
        Golden.assertSame(ref.get("suggest_mapping"), ours, 0.0)
    }

    func testHeaderUnit() throws {
        let ref: PyDict = try reference()
        let ours = PyList()
        for c in try Py.maps(ref.get("header_unit")) {
            let column: String? = try Py.sN(c.get("column"))
            let length: String? = Importer.headerUnit(column, Importer.LENGTH_WORDS)
            let weight: String? = Importer.headerUnit(column, Importer.WEIGHT_WORDS)
            ours.add(Py.dict("column", column, "length", length, "weight", weight))
        }
        Golden.assertSame(ref.get("header_unit"), ours, 0.0)
    }

    func testGroupKeyAndCaseFolding() throws {
        let ref: PyDict = try reference()
        let keys = PyList()
        for c in try Py.maps(ref.get("group_key")) {
            let line: PyDict = try Py.map(c.get("line"))
            keys.add(Py.dict("line", line, "key", try Importer.groupKey(line)))
        }
        Golden.assertSame(ref.get("group_key"), keys, 0.0)
        let folds = PyList()
        for c in try Py.maps(ref.get("casefold")) {
            let text: String = try Py.s(c.get("text"))
            let folded: String = try ImporterText.casefold(text)
            folds.add(Py.dict("text", text, "folded", folded, "lower", ImporterText.lower(text)))
        }
        Golden.assertSame(ref.get("casefold"), folds, 0.0)
    }

    func testAssemble() throws {
        let ref: PyDict = try reference()
        var failures: [String] = []
        for c in try Py.maps(ref.get("assemble")) {
            let name: String = Py.str(c.get("name"))
            do {
                let rows: PyList = try ImporterCases.copyRows(c.get("rows"))
                let done: Importer.Assembled = try Importer.assemble(rows, Py.b(c.get("grouped")))
                let ours: PyDict = Py.dict("lines", done.lines, "pallets", done.pallets, "notes", done.notes)
                try ImporterCases.tidy(Py.maps(done.lines), Py.maps(done.pallets), ours)
                let diffs: [String] = Golden.differences(c.get("result"), ours, 0.0)
                if !diffs.isEmpty {
                    failures.append(name + ": " + diffs.joined(separator: "\n  "))
                }
            } catch let e as JException {
                failures.append(name + ": " + e.description)
            }
        }
        if !failures.isEmpty {
            XCTFail(failures.joined(separator: "\n"))
        }
    }

    func testTemplateTableAndCsv() throws {
        let ref: PyDict = try reference()
        let ours = PyList()
        for c in try Py.maps(ref.get("template_table")) {
            let units: String? = try Py.sN(c.get("units"))
            let t: Importer.TemplateTable = try Importer.templateTable(units, Py.b(c.get("examples")))
            ours.add(Py.dict("units", c.get("units"), "examples", c.get("examples"), "header", t.header,
                    "rows", t.rows))
        }
        Golden.assertSame(ref.get("template_table"), ours, 0.0)
        let first: PyDict = try Py.maps(ref.get("template_table")).getChecked(0)
        Golden.assertSame(first.get("rows"), try Importer.templateTable("imperial").rows, 0.0)
        for c in try Py.maps(ref.get("template_csv")) {
            let units: String? = try Py.sN(c.get("units"))
            let expected: Data = try XCTUnwrap(Data(base64Encoded: try Py.s(c.get("base64"))))
            XCTAssertEqual([UInt8](expected), try Importer.templateCsv(units), "template CSV, " + Py.str(units))
        }
    }
}
