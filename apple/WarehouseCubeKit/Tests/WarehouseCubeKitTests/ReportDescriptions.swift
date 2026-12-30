import Foundation
import XCTest
@testable import WarehouseCubeKit

/**
 * The descriptions of exported files that the reference tests of the reports compare, for tests
 * of other packages (the API sessions save reports as well).
 */
enum ReportDescriptions {

    /** The reports of the reference were made with the clock standing at 2026-01-31 09:05. */
    static func fixClock() {
        ExportsFixture.fixClock()
    }

    /** A workbook as a document: sheets, cells, looks. */
    static func workbook(_ data: [UInt8]) throws -> PyDict {
        return try ExportsFixture.describeWorkbook(data)
    }

    /** The pages of a PDF: `width`, `height`, `images` and the `text` without white space. */
    static func pdf(_ data: [UInt8]) throws -> PyList {
        let out = PyList()
        for page in try ExportsFixture.readPdf(data) {
            let p = PyDict()
            p.put("width", page.width)
            p.put("height", page.height)
            p.put("images", page.images)
            p.put("text", ExportsFixture.squeeze(page.text))
            out.add(p)
        }
        return out
    }
}
