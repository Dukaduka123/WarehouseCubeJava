import Foundation
import XCTest
@testable import WarehouseCubeKit

/** The self-test of the finished program, run here: every step passes and the result has the form the build reads. */
final class SelfTestTest: XCTestCase {
    override func setUp() {
        super.setUp()
        ApiFixture.remember()
        Api.wire()
    }

    override func tearDown() {
        ApiFixture.restore()
        super.tearDown()
    }

    func testEveryStepPasses() throws {
        let out: String = try StorageFixture.tempDir() + "/result.json"
        let code: Int = SelfTest.run(out)
        let text = String(decoding: try jReadBytes(out), as: UTF8.self)
        let result: PyDict = try Py.map(Json.loads(text))
        var failed: [String] = []
        var names: [String] = []
        for step in try Py.maps(result.get("steps")) {
            XCTAssertEqual(step.keySet(), ["step", "ok", "detail"])
            names.append(jStr(step.get("step")))
            if !jEquals(true, step.get("ok")) {
                failed.append(jStr(step.get("step")) + ": " + jStr(step.get("detail")))
            }
        }
        XCTAssertTrue(failed.isEmpty, "failed steps: " + failed.joined(separator: "; "))
        XCTAssertEqual(result.keySet(), ["ok", "app_version", "frozen", "steps"])
        assertEquals(true, result.get("ok"))
        assertEquals(Storage.APP_VERSION, result.get("app_version"))
        assertEquals(false, result.get("frozen"))
        XCTAssertEqual(code, 0)
        // PORT: without the step "interface files are bundled": see `SelfTest.everything`
        let expected: [String] = ["bootstrap", "read Excel workbook", "import freight",
            "legacy .xls reader is bundled", "start optimization", "optimization finished in the background",
            "plan passed the independent checks", "save and reopen a project", "export_pdf", "export_xlsx", "export_csv",
            "pallets: statuses and totals", "consolidation proposed in the background",
            "consolidation confirmed, every box accounted for", "pallet loading plan made in the background",
            "plan approved and a pallet confirmed as loaded", "save and reopen a project with pallets",
            "export_pallets_xlsx"]
        XCTAssertEqual(names, expected)
        // written with one space of indentation, as the build's reader has always had it
        XCTAssertTrue(text.hasPrefix("{\n \"ok\": true,\n \"app_version\": "), text.jSubstring(0, Swift.min(60, text.jLength())))
    }
}
