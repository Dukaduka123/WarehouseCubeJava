import Foundation
import XCTest
@testable import WarehouseCubeKit

/**
 * Replays the recorded imports (parity/make_io_importer_golden.py): every file is opened, the
 * recorded choices are applied, and each preview, import and error is compared in full with the
 * reference, without tolerance. Only the session token and the time of import differ between
 * runs; line identities are compared by position.
 */
final class ImporterReferenceTest: XCTestCase {
    private static let GROUPS: [String] = ["suite", "examples", "units", "headers", "cells", "structure",
        "xls", "csv", "validation", "pallets", "apply", "limits"]

    func testCases() throws {
        var failures: [String] = []
        var count = 0
        for group in ImporterReferenceTest.GROUPS {
            let file: PyDict = try Golden.loadMap(ImporterCases.BASE + group + ".json")
            for c in try Py.maps(file.get("cases")) {
                count += 1
                do {
                    try replay(c)
                } catch let e as JException {
                    failures.append(group + "/" + Py.str(c.get("name")) + ": " + e.description)
                }
            }
        }
        XCTAssertTrue(count > 150, "reference cases are missing")
        if !failures.isEmpty {
            XCTFail(String(failures.count) + " of " + String(count) + " cases differ:\n"
                    + failures.joined(separator: "\n"))
        }
    }

    private func check(_ holds: Bool, _ message: String) throws {
        if !holds {
            throw AssertionError(message)
        }
    }

    private func sameMessage(_ expected: String?, _ e: JException, _ place: String) throws {
        let was: String? = e.getMessage()
        try check(jEquals(expected, was), place + ": expected <" + Py.str(expected) + "> but was <" + Py.str(was) + ">")
    }

    private func replay(_ c: PyDict) throws {
        let filename: String? = try Py.sN(c.get("filename"))
        let data: [UInt8] = try ImporterCases.data(c)
        let steps: JList<PyDict> = try Py.maps(c.get("steps"))
        let results: JList<PyDict> = try Py.maps(c.get("results"))
        try check(steps.size() == results.size(), "steps and results differ in number")
        var imp: Importer.Import? = nil
        for i in 0..<steps.size() {
            let step: PyDict = steps.get(i)
            let expected: PyDict = results.get(i)
            let op: String = try Py.s(step.get("op"))
            let place: String = Py.str(c.get("name")) + " step " + String(i) + " (" + op + ")"
            if imp == nil && ["apply", "analyse", "public", "digest", "commit"].contains(op) {
                try check(expected.containsKey("skipped"), place)
                continue
            }
            let actual: PyDict
            do {
                switch op {
                case "open":
                    let opened: Importer.Import = try Importer.Import(filename, data)
                    imp = opened
                    actual = Py.dict("sheet", opened.sheet, "filename", opened.filename,
                            "tables", ImporterCases.tables(opened.sheets))
                case "open_brief":
                    let opened: Importer.Import = try Importer.Import(filename, data)
                    imp = opened
                    let table: Importer.Table = try jNeed(opened.sheets.get(ExactText(opened.sheet)))
                    actual = Py.dict("sheet", opened.sheet, "filename", opened.filename, "rows", table.rows.size())
                case "read":
                    actual = ImporterCases.tables(try Importer.readFile(filename, data))
                case "apply":
                    actual = try applied(jNeed(imp), step)
                case "analyse", "public", "digest":
                    actual = try analysed(jNeed(imp), op, place)
                case "commit":
                    let r: PyDict = try jNeed(imp).commit(Py.b(step.get("skip_invalid")))
                    let at: String = try Py.s(Py.map(r.get("import_info")).get("imported_at"))
                    try check(at.jMatches("\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\d\\+00:00"), place + " imported_at " + at)
                    actual = try ImporterCases.tidy(Py.maps(r.get("lines")), Py.maps(r.get("pallets")), r)
                default:
                    throw IllegalStateException(op)
                }
            } catch let e as AssertionError {
                throw e
            } catch let e as JException {
                try refused(expected, e, place)
                continue
            }
            if expected.containsKey("error") {
                throw AssertionError(place + ": expected " + Py.str(expected.get("error")) + " but got a result")
            }
            let diffs: [String] = Golden.differences(expected.get("result"), actual, 0.0,
                    ignoring: ["token", "imported_at"])
            if !diffs.isEmpty {
                throw AssertionError(place + ": " + diffs.joined(separator: "\n  "))
            }
        }
    }

    private func applied(_ imp: Importer.Import, _ step: PyDict) throws -> PyDict {
        try imp.apply(Py.map(step.get("opts")))
        let overrides = PyDict()
        for e in imp.overrides.entrySet() {
            overrides.put(String(e.key), e.value)
        }
        return Py.dict("sheet", imp.sheet, "length_unit", imp.lengthUnit, "weight_unit", imp.weightUnit,
                "overrides", overrides)
    }

    private func analysed(_ imp: Importer.Import, _ op: String, _ place: String) throws -> PyDict {
        let r: PyDict = try imp.analyse()
        let token: String = try Py.s(r.get("token"))
        try check(token.jMatches("imp-[0-9a-f]{12}"), place + " token " + token)
        try check(imp.token == token, place + " token " + token)
        if op == "public" {
            return Importer.publicResult(r)
        }
        if op != "digest" {
            return r
        }
        r.put("token", "imp-x")
        let text: String = try Json.dumps(r)
        let out = PyDict()
        out.put("sha1", jHexText(jSha1(jUtf8(text))))
        out.put("length", text.jLength())
        out.put("summary", r.get("summary"))
        out.put("rows", try Py.list(r.get("rows")).size())
        out.put("rows_truncated", r.get("rows_truncated"))
        out.put("issues", try Py.list(r.get("issues")).size())
        out.put("issues_truncated", r.get("issues_truncated"))
        return out
    }

    /** A step that threw: the reference must have an error of the same kind and with the same message. */
    private func refused(_ expected: PyDict, _ e: JException, _ place: String) throws {
        guard let error = try Py.mapN(expected.get("error")) else {
            throw AssertionError(place + ": the reference has a result, but this was thrown: " + e.description)
        }
        let type: String = try Py.s(error.get("type"))
        let message: String? = try Py.sN(error.get("message"))
        switch type {
        case "ImportFailure":
            try check(e is Importer.ImportFailure, place + ": expected a refusal with a reason, got " + e.description)
            try sameMessage(message, e, place)
        case "Error":
            try check(e is CsvIo.FormatError, place + ": expected a table format error, got " + e.description)
            try sameMessage(message, e, place)
        case "ValueError":
            try check(e is IllegalArgumentException && !(e is Importer.ImportFailure),
                    place + ": expected a value error, got " + e.description)
            try sameMessage(message, e, place)
        case "OverflowError":
            try check(e is ArithmeticException, place + ": expected an overflow, got " + e.description)
            try sameMessage(message, e, place)
        case "IndexError":
            try check(e is IndexOutOfBoundsException, place + ": expected an index error, got " + e.description)
        default:
            throw AssertionError(place + ": the reference has an error of a kind this test does not know: " + type)
        }
    }
}
