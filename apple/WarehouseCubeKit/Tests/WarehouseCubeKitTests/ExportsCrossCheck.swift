import Foundation
import XCTest
@testable import WarehouseCubeKit

/**
 * Writes the workbooks and PDF reports of every recorded case into a folder, for
 * `parity/check_io_exports_cross.py`, which reads them with the original's own tools and
 * compares them with the original's files.
 */
// PORT: in Java this is a program with `main(folder to write into)`, not a test. Here it is a test
// that is skipped unless the environment variable WAREHOUSECUBE_EXPORTS_CROSS names the folder:
//     WAREHOUSECUBE_EXPORTS_CROSS=$OUT swift test --filter ExportsCrossCheck
final class ExportsCrossCheck: XCTestCase {

    func testMain() throws {
        let env: [String: String] = ProcessInfo.processInfo.environment
        guard let out = env["WAREHOUSECUBE_EXPORTS_CROSS"], !out.isEmpty else {
            throw XCTSkip("a check with the reference application: set WAREHOUSECUBE_EXPORTS_CROSS to the folder to write into")
        }
        ExportsFixture.fixClock()
        defer {
            ExportsFixture.restore()
        }
        for folder in ["truck", "pallets"] {
            try FileManager.default.createDirectory(atPath: out + "/" + folder, withIntermediateDirectories: true)
        }
        var files = 0
        for name in try ExportsFixture.names("truck") {
            let c: PyDict = try ExportsFixture.loadMap("truck/" + name + ".json.gz")
            let units: PyDict? = try Py.mapN(c.get("units"))
            let images: PyDict? = try Py.mapN(c.get("images"))
            let xlsx: Any? = try ExportsFixture.outcome { () throws -> Any? in
                return try Exports.xlsxBytes(ExportsFixture.project(c.get("project")), c.get("plan_ids"), units)
            }
            if let data = ExportsFixture.bytes(xlsx) {
                try jWriteBytes(out + "/truck/" + name + ".xlsx", data)
                files += 1
            }
            let pdf: Any? = try ExportsFixture.outcome { () throws -> Any? in
                return try Exports.pdfBytes(ExportsFixture.project(c.get("project")), c.get("plan_ids"), units, images)
            }
            if let data = ExportsFixture.bytes(pdf) {
                try jWriteBytes(out + "/truck/" + name + ".pdf", data)
                files += 1
            }
        }
        for name in try ExportsFixture.names("pallets") {
            let c: PyDict = try ExportsFixture.loadMap("pallets/" + name + ".json.gz")
            try ExportsPalletsTest.wire(c)
            let xlsx: Any? = try ExportsFixture.outcome { () throws -> Any? in
                return try Exports.palletsXlsxBytes(ExportsFixture.project(c.get("project")), Py.mapN(c.get("units")))
            }
            if let data = ExportsFixture.bytes(xlsx) {
                try jWriteBytes(out + "/pallets/" + name + ".xlsx", data)
                files += 1
            }
        }
        print("written: " + String(files) + " files to " + out)
    }
}
