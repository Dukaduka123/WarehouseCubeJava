import Foundation
import XCTest
@testable import WarehouseCubeKit

/**
 * Stopping a long Maximum Cube search: the answer comes at once, says what the reference says
 * (state, stage, the best checked plan found so far, what is left), stays the same afterwards
 * and the search itself ends. The session "cancel" of `ApiSessionsTest` compares the
 * answers of jobs stopped before they had a plan with the reference, word for word.
 */
final class ApiCancelTest: XCTestCase {
    private var backend: Api? = nil

    override func setUpWithError() throws {
        try super.setUpWithError()
        ApiFixture.remember()
        backend = try ApiFixture.api()
    }

    override func tearDown() {
        backend?.shutdown()
        backend = nil
        ApiFixture.restore()
        super.tearDown()
    }

    private func api() throws -> Api {
        return try jNeed(backend)
    }

    private func call(_ method: String, _ params: PyDict) throws -> PyDict {
        return try ApiFixture.call(api(), method, params)
    }

    private static func truck() -> PyDict {
        let t = PyDict()
        t.put("id", "t1")
        t.put("name", "Trailer")
        t.put("length_cm", 1600.2)
        t.put("width_cm", 248.92)
        t.put("height_cm", 279.4)
        t.put("max_payload_kg", 20411.66)
        t.put("door_width_cm", 248.92)
        t.put("door_height_cm", 279.4)
        return t
    }

    /** About 2,400 units in 40 kinds of carton: Maximum Cube works on this for minutes. */
    static func freight() -> PyList {
        let lines = PyList()
        for i in 0..<40 {
            let line = PyDict()
            line.put("id", "f-" + String(i))
            line.put("sku", "C" + String(i))
            line.put("name", "Carton " + String(i))
            line.put("length_cm", 30.0 + Double(5 * (i % 9)))
            line.put("width_cm", 25.0 + Double(5 * (i % 7)))
            line.put("height_cm", 20.0 + Double(5 * (i % 5)))
            line.put("quantity", 60)
            line.put("weight_kg", 4.0 + Double(i % 6))
            lines.add(line)
        }
        return lines
    }

    private func startLong() throws -> PyDict {
        let settings: PyDict = Py.dict("mode", "max_cube", "time_limit_s", 1500)
        let started: PyDict = try call("optimize_start", Py.dict("trucks", Py.listOf(ApiCancelTest.truck()),
                "lines", ApiCancelTest.freight(), "settings", settings))
        assertEquals(true, started.get("ok"), jStr(started))
        return started
    }

    func testALongSearchStopsAtOnceAndKeepsItsBestPlan() throws {
        let id: String = try Py.s(startLong().get("job_id"))
        let ask: PyDict = Py.dict("job_id", id)
        let job: Jobs.Job = try api().jobs().get(id)
        // running: every status has the running shape, until the search has a checked plan
        var status = PyDict()
        let end = Date(timeIntervalSinceNow: 120.0)
        while Date() < end {
            let asked = Date()
            status = try call("job_status", ask)
            XCTAssertTrue(Date().timeIntervalSince(asked) < 1.0, "a status took more than a second")
            try CoreCases.assertEqualsOrThrow("running", status.get("state"), jStr(status.get("error")))
            try ApiReplay.running(status)
            if status.get("best") != nil {
                break
            }
            Thread.sleep(forTimeInterval: 0.05)
        }
        XCTAssertTrue(status.get("best") != nil, "no checked plan within two minutes")

        let asked = Date()
        let cancelled: PyDict = try call("job_cancel", ask)
        let took: Double = Date().timeIntervalSince(asked)
        XCTAssertTrue(took < 1.0, "cancelling took " + String(jLong(took * 1000.0)) + " ms")
        XCTAssertEqual(cancelled.keySet(), ApiReplay.STATUS_KEYS)
        assertEquals("cancelled", cancelled.get("state"))
        assertEquals(1.0, cancelled.get("progress"))
        assertEquals("Cancelled", cancelled.get("stage"))
        XCTAssertTrue(cancelled.get("error") == nil)
        let result: PyDict = try Py.map(cancelled.get("result"))
        XCTAssertEqual(result.keySet(), ["plans", "remaining", "cancelled", "message"])
        assertEquals(true, result.get("cancelled"))
        assertEquals("Optimization cancelled. The best checked plan found so far was kept.", result.get("message"))
        let plans: PyList = try Py.list(result.get("plans"))
        XCTAssertEqual(plans.size(), 1)
        let plan: PyDict = try Py.map(plans.getChecked(0))
        assertEquals(true, plan.get("valid"))
        let best: PyDict = try Py.map(cancelled.get("best"))
        let summary: PyDict = try Py.map(plan.get("summary"))
        assertEquals(plan.get("load_number"), best.get("truck"))
        assertEquals(summary.get("cube_utilization"), best.get("cube_utilization"))
        assertEquals(summary.get("loaded_units"), best.get("loaded_units"))
        // what is left is what the kept plan does not load
        let lines = PyList()
        for line in ApiCancelTest.freight() {
            lines.add(try Planner.normalizeLine(Py.map(line)))
        }
        let left: String = try Json.dumps(Jobs.remainingRows(lines, plans, nil, false))
        XCTAssertEqual(left, try Json.dumps(result.get("remaining")))
        // the kept plan passes the independent check again
        let checked: PyDict = try call("plan_check", Py.dict("plan", plan))
        assertEquals(true, try Py.map(checked.get("plan")).get("valid"))

        // the search itself ends, and nothing it still reports changes the answer
        let until = Date(timeIntervalSinceNow: 10.0)
        while job.working() && Date() < until {
            Thread.sleep(forTimeInterval: 0.02)
        }
        XCTAssertFalse(job.working(), "the search was still working ten seconds after it was cancelled")
        Thread.sleep(forTimeInterval: 0.3)
        let before: String = try Json.dumps(cancelled)
        XCTAssertEqual(before, try Json.dumps(call("job_status", ask)))
        XCTAssertEqual(before, try Json.dumps(call("job_cancel", ask)))
    }

    func testANewOptimizationReplacesTheOneThatRuns() throws {
        let first: String = try Py.s(startLong().get("job_id"))
        let second: String = try Py.s(startLong().get("job_id"))
        assertEquals("cancelled", try call("job_status", Py.dict("job_id", first)).get("state"))
        assertEquals("running", try call("job_status", Py.dict("job_id", second)).get("state"))
        let a: Jobs.Job = try api().jobs().get(first)
        let b: Jobs.Job = try api().jobs().get(second)
        try api().shutdown()
        let until = Date(timeIntervalSinceNow: 10.0)
        while (a.working() || b.working()) && Date() < until {
            Thread.sleep(forTimeInterval: 0.02)
        }
        XCTAssertTrue(!a.working() && !b.working(), "a search outlived the application")
    }
}
