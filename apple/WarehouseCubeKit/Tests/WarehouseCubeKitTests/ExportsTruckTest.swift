import Foundation
import XCTest
@testable import WarehouseCubeKit

/**
 * The truck loading reports against the recorded reference: the CSV file and the page to print
 * character for character, the workbook cell for cell, the PDF page for page.
 */
final class ExportsTruckTest: XCTestCase {

    override func setUp() {
        super.setUp()
        ExportsFixture.fixClock()
    }

    override func tearDown() {
        ExportsFixture.restore()
        super.tearDown()
    }

    func testCsv() throws {
        try ExportsFixture.eachCase("truck") { (name: String) throws -> Void in
            let c: PyDict = try ExportsFixture.loadMap("truck/" + name + ".json.gz")
            let recorded: PyDict = try Py.map(c.get("csv"))
            let actual: Any? = try ExportsFixture.outcome { () throws -> Any? in
                return try Exports.csvBytes(ExportsFixture.project(c.get("project")), c.get("plan_ids"),
                        ExportsFixture.mapOrNull(c.get("units")))
            }
            if recorded.containsKey("b64") {
                guard let data = ExportsFixture.bytes(actual) else {
                    throw AssertionError(name + ": " + ExportsFixture.brief(actual))
                }
                let expected: [UInt8] = try StorageFixture.b64(recorded.get("b64"))
                if let difference = StorageFixture.difference(expected, data) {
                    throw AssertionError(name + ": " + difference)
                }
            } else {
                try ExportsFixture.sameFailure(recorded, actual, name)
            }
        }
    }

    func testPrintPage() throws {
        try ExportsFixture.eachCase("truck") { (name: String) throws -> Void in
            let c: PyDict = try ExportsFixture.loadMap("truck/" + name + ".json.gz")
            let recorded: PyDict = try Py.map(c.get("html"))
            let actual: Any? = try ExportsFixture.outcome { () throws -> Any? in
                return try Exports.printHtml(ExportsFixture.project(c.get("project")), c.get("plan_ids"),
                        ExportsFixture.mapOrNull(c.get("units")), ExportsFixture.mapOrNull(c.get("images")))
            }
            if recorded.containsKey("text") {
                guard let text = jValue(actual) as? String else {
                    throw AssertionError(name + ": " + ExportsFixture.brief(actual))
                }
                let expected: [UInt8] = try jUtf8(Py.s(recorded.get("text")))
                if let difference = StorageFixture.difference(expected, jUtf8(text)) {
                    throw AssertionError(name + ": " + difference)
                }
            } else {
                try ExportsFixture.sameFailure(recorded, actual, name)
            }
        }
    }

    func testWorkbook() throws {
        try ExportsFixture.eachCase("truck") { (name: String) throws -> Void in
            let c: PyDict = try ExportsFixture.loadMap("truck/" + name + ".json.gz")
            let recorded: PyDict = try Py.map(c.get("xlsx"))
            let actual: Any? = try ExportsFixture.outcome { () throws -> Any? in
                return try Exports.xlsxBytes(ExportsFixture.project(c.get("project")), c.get("plan_ids"),
                        ExportsFixture.mapOrNull(c.get("units")))
            }
            if recorded.containsKey("sheets") {
                guard let data = ExportsFixture.bytes(actual) else {
                    throw AssertionError(name + ": " + ExportsFixture.brief(actual))
                }
                try PackerReferenceTest.assertSameOrThrow(recorded, ExportsFixture.describeWorkbook(data), 0.0)
            } else {
                try ExportsFixture.sameFailure(recorded, actual, name)
            }
        }
    }

    /**
     * The PDF report. The reference records the number of pages, their size and the pictures on
     * them; the text is compared with the original's own PDF file, both read with the same PDF
     * reader, page by page in reading order. Only white space is left out of the comparison: a
     * reader of a PDF reconstructs blanks and line ends from positions, which says nothing about
     * the words.
     */
    func testPdf() throws {
        let originals: JList<String> = try ExportsFixture.names("pdf")
        try ExportsFixture.eachCase("truck") { (name: String) throws -> Void in
            let c: PyDict = try ExportsFixture.loadMap("truck/" + name + ".json.gz")
            let recorded: PyDict = try Py.map(c.get("pdf"))
            let actual: Any? = try ExportsFixture.outcome { () throws -> Any? in
                return try Exports.pdfBytes(ExportsFixture.project(c.get("project")), c.get("plan_ids"),
                        ExportsFixture.mapOrNull(c.get("units")), ExportsFixture.mapOrNull(c.get("images")))
            }
            if !recorded.containsKey("page_count") {
                try ExportsFixture.sameFailure(recorded, actual, name)
                return
            }
            guard let data = ExportsFixture.bytes(actual) else {
                throw AssertionError(name + ": " + ExportsFixture.brief(actual))
            }
            let pages: JList<ExportsFixture.PdfPage> = try ExportsFixture.readPdf(data)
            let expected: PyList = try Py.list(recorded.get("pages"))
            try CoreCases.assertEqualsOrThrow(Py.i(recorded.get("page_count")), pages.size(), name + ": pages")
            for i in 0..<pages.size() {
                let page: PyDict = try Py.map(expected.getChecked(i))
                let size: PyList = try Py.list(page.get("size"))
                let which: String = " of page " + String(i + 1)
                try CoreCases.assertEqualsOrThrow(Py.f(size.getChecked(0)), pages.get(i).width, name + ": width" + which)
                try CoreCases.assertEqualsOrThrow(Py.f(size.getChecked(1)), pages.get(i).height, name + ": height" + which)
                try CoreCases.assertEqualsOrThrow(Py.i(page.get("images")), pages.get(i).images, name + ": pictures" + which)
            }
            if originals.contains(name) {
                let file: [UInt8] = try ExportsFixture.resource("pdf/" + name + ".pdf")
                let original: JList<ExportsFixture.PdfPage> = try ExportsFixture.readPdf(file)
                try CoreCases.assertEqualsOrThrow(original.size(), pages.size(), name)
                for i in 0..<pages.size() {
                    let wanted: [UInt8] = jUtf8(ExportsFixture.squeeze(original.get(i).text))
                    let got: [UInt8] = jUtf8(ExportsFixture.squeeze(pages.get(i).text))
                    if let difference = StorageFixture.difference(wanted, got) {
                        throw AssertionError(name + ": text of page " + String(i + 1) + ": " + difference)
                    }
                }
            }
        }
    }
}
