import Foundation
import XCTest
@testable import WarehouseCubeKit

/**
 * Ten thousand units: a manifest is imported, checked and optimized in the Quick mode, and
 * while the optimization runs every other method still answers at once.
 */
final class ApiLargeLoadTest: XCTestCase {
    override func setUp() {
        super.setUp()
        ApiFixture.remember()
    }

    override func tearDown() {
        ApiFixture.restore()
        super.tearDown()
    }

    func testTenThousandUnitsWhileTheInterfaceStaysResponsive() throws {
        let api: Api = try ApiFixture.api()
        defer { api.shutdown() }
        let csv = StringBuilder("SKU,Description,Quantity,Length (cm),Width (cm),Height (cm),Weight (kg)\n")
        for i in 0..<50 {
            let n: String = String(i)
            csv.append("C" + n + ",Carton " + n + ",200,")
            csv.append(String(30 + 5 * (i % 9)) + "," + String(25 + 5 * (i % 7)) + ",")
            csv.append(String(20 + 5 * (i % 5)) + "," + String(4 + i % 6) + "\n")
        }
        let data: String = StorageFixture.encoded(jUtf8(csv.toString()))
        let preview: PyDict = try ApiFixture.call(api, "import_open", Py.dict("filename", "ten-thousand.csv", "data_b64", data))
        assertEquals(true, preview.get("ok"), jStr(preview.get("error")))
        let committed: PyDict = try ApiFixture.call(api, "import_commit",
                Py.dict("token", preview.get("token"), "skip_invalid", false))
        assertEquals(true, committed.get("ok"), jStr(committed.get("error")))
        let lines: PyList = try Py.list(committed.get("lines"))
        XCTAssertEqual(lines.size(), 50)
        var units: Int = 0
        for line in try Py.maps(lines) {
            units += try Py.i(line.get("quantity"))
        }
        XCTAssertEqual(units, 10_000)
        let checked: PyDict = try ApiFixture.call(api, "check_lines", Py.dict("lines", lines))
        assertEquals(true, checked.get("ok"), jStr(checked.get("error")))

        let boot: PyDict = try ApiFixture.call(api, "bootstrap", PyDict())
        let truck: PyDict = try Py.map(Py.maps(boot.get("presets")).getChecked(0).get("truck"))
        let started: PyDict = try ApiFixture.call(api, "optimize_start", Py.dict("trucks", Py.listOf(truck), "lines", lines,
                "settings", Py.dict("mode", "quick")))
        assertEquals(true, started.get("ok"), jStr(started.get("error")))
        let few: PyList = lines.subList(0, Swift.min(5, lines.size()))
        var status: PyDict
        var slowest: Double = 0.0
        var answered: Int = 0
        let end = Date(timeIntervalSinceNow: 300.0)
        while true {
            let asked = Date()
            status = try ApiFixture.call(api, "job_status", Py.dict("job_id", started.get("job_id")))
            assertEquals(true, try ApiFixture.call(api, "bootstrap", PyDict()).get("ok"))
            assertEquals(true, try ApiFixture.call(api, "check_truck", Py.dict("truck", truck)).get("ok"))
            assertEquals(true, try ApiFixture.call(api, "check_lines", Py.dict("lines", few)).get("ok"))
            assertEquals(true, try ApiFixture.call(api, "set_dirty", Py.dict("dirty", true)).get("ok"))
            slowest = Swift.max(slowest, Date().timeIntervalSince(asked))
            answered += 1
            if !jEquals("running", status.get("state")) {
                break
            }
            try ApiReplay.running(status)
            try CoreCases.assertTrueOrThrow(Date() < end, "the optimization did not finish")
            Thread.sleep(forTimeInterval: 0.025)
        }
        assertEquals("done", status.get("state"), jStr(status.get("error")))
        XCTAssertTrue(answered > 3, "the optimization was over before anything else was asked")
        XCTAssertTrue(slowest < 2.0, "five calls took " + String(jLong(slowest * 1000.0)) + " ms while the optimization ran")
        let plan: PyDict = try Py.maps(Py.map(status.get("result")).get("plans")).getChecked(0)
        assertEquals(true, plan.get("valid"))
        let summary: PyDict = try Py.map(plan.get("summary"))
        assertEquals(10_000, summary.get("total_units"))
        let placed: Int = try Py.list(plan.get("placements")).size()
        assertEquals(placed, summary.get("loaded_units"))
        XCTAssertTrue(placed > 1000, "only " + String(placed) + " units were loaded")
    }
}
