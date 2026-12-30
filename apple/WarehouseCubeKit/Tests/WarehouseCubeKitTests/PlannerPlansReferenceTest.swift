import Foundation
import XCTest
@testable import WarehouseCubeKit

/**
 * Whole searches against reference plans (parity/make_core_planner_golden.py, part "plans"): all
 * search modes and objectives, every setting, trucks with clearances, structures and axle limits,
 * unknown weights, orders, stops and priorities, freight that stays in place, and the stages of
 * Maximum Cube including the seeded stage that tries other loading orders.
 *
 * A search has a time limit, so a result is a reference only when the clock had no hand in
 * it. Every case therefore sets a limit far above what it needs (600 s, or 1500 s for Maximum
 * Cube), and this test requires of every run what the reference script required of its own: all
 * strategies were run (`variants_run == variants_total`), nothing was left behind for lack
 * of time, the run took a small part of its shortest stage, and the stage that tries other orders
 * ended at its cap of 200 rounds or because everything was loaded, not at its time. What cannot be
 * compared, and is not: the run time itself (the figure and its mention in the result statement),
 * the made-up plan identifier, and the fraction reported while other orders are tried, which is
 * read off the clock.
 *
 * Long placement lists are kept in the reference by their first and last rows and a digest of
 * all rows; the digest is compared for every plan, so every coordinate of every unit counts.
 */
final class PlannerPlansReferenceTest: XCTestCase {

    // PORT: a constant in Java, read when the class is loaded. Reading a file can fail, which a
    // `static let` cannot say, so it is a function here; its one user reads it once.
    private static func DATA() throws -> PyDict {
        return try Golden.loadMap("core/planner_plans.json")
    }

    private static func eventDoc(_ ev: PyDict) throws -> PyDict {
        let plan: PyDict? = try Py.mapN(ev.get("plan"))
        let stage: String = try Py.s(ev.get("stage"))
        var seen: PyDict? = nil
        if let p = plan {
            let summary: PyDict = try Py.map(p.get("summary"))
            let digest: String = try CoreCases.digest(p.get("placements"))
            let notes: PyList = PyList(try Py.list(p.get("notes")))
            let d = PyDict()
            d.put("valid", p.get("valid"))
            d.put("strategy", summary.get("strategy"))
            d.put("loaded_units", summary.get("loaded_units"))
            d.put("placements_digest", digest)
            d.put("variants_run", summary.get("variants_run"))
            d.put("notes", notes)
            seen = d
        }
        let out = PyDict()
        out.put("stage", stage)
        if stage.jContains("other loading orders") {
            out.put("fraction", nil)
        } else {
            out.put("fraction", ev.get("fraction"))
        }
        out.put("plan", seen)
        return out
    }

    /** The plan in the form of the reference: without clock and random id, long row lists cut. */
    private static func settle(_ plan: PyDict, _ rowsInFull: Int) throws {
        let id: String = jStr(plan.get("id"))
        try CoreCases.assertTrueOrThrow(id.jMatches("p-[0-9a-f]{10}"), "made-up id " + id)
        plan.put("id", "p-")
        let summary: PyDict = try Py.map(plan.get("summary"))
        summary.put("runtime_s", 0.0)
        let statement: String = try Py.s(summary.get("result_statement"))
        summary.put("result_statement", statement.jReplaceAll("\\(\\d+\\.\\d s", "(T s"))
        let rows: PyList = try Py.list(plan.get("placements"))
        plan.put("placements_digest", try CoreCases.digest(rows))
        plan.put("placements_count", rows.size())
        if rows.size() > rowsInFull + 6 {
            let cut = PyList(rows.subList(0, rowsInFull))
            cut.addAll(rows.subList(rows.size() - 6, rows.size()))
            plan.put("placements", cut)
            plan.put("placements_cut", true)
        } else {
            plan.put("placements_cut", false)
        }
    }

    // PORT: helper. The stage of a recorded event (Java: `(String) Py.map(e).get("stage")`).
    private static func stageOf(_ event: Any?) throws -> String {
        return try Py.s(Py.map(event).get("stage"))
    }

    private static func run(_ c: PyDict, _ rowsInFull: Int) throws {
        let name: String = try Py.s(c.get("name"))
        let truck: PyDict = try Planner.normalizeTruck(CoreCases.copyMapN(c.get("truck")))
        let lines = PyList()
        for raw in try Py.maps(c.get("lines")) {
            lines.add(try Planner.normalizeLine(Py.copyMap(raw)))
        }
        let settings: PyDict = try Planner.normalizeSettings(CoreCases.copyMapN(c.get("settings")))
        let kw: PyDict = try Py.map(c.get("kwargs"))
        let keep: PyList? = try CoreCases.maps(Py.deepCopy(c.get("keep")))
        let events = PyList()
        let t0: Double = try Py.perfCounter()
        let out: PyDict = try CoreCases.outcome({ () throws -> Any? in
            let progress: Planner.Progress = { (ev: PyDict) throws -> Void in
                let doc: PyDict = try PlannerPlansReferenceTest.eventDoc(ev)
                events.add(doc)
            }
            let loadNumber: Int = try kw.containsKey("load_number") ? Py.i(kw.get("load_number")) : 1
            let offsets: PyList? = try Py.listN(Py.deepCopy(kw.get("offsets")))
            let hashValue: String = try kw.containsKey("hash_value") ? Py.s(kw.get("hash_value")) : ""
            let truckLabel: String = try kw.containsKey("truck_label") ? Py.s(kw.get("truck_label")) : ""
            let seed: Int = try kw.containsKey("seed") ? Py.i(kw.get("seed")) : 20240601
            return try Planner.planTruck(truck, lines, settings, progress, loadNumber, offsets, hashValue,
                    truckLabel, keep, seed)
        })
        let took: Double = try Py.perfCounter() - t0
        if out.containsKey("result") {
            let plan: PyDict = try Py.map(out.get("result"))
            let summary: PyDict = try Py.map(plan.get("summary"))
            // the clock had no hand in this run
            var shortest: Double = Double.infinity
            let stages: JList<Planner.Stage> = try Planner.planStages(settings)
            for s in stages {
                shortest = jMin(shortest, s.seconds)
            }
            try CoreCases.assertTrueOrThrow(took < 0.4 * shortest, name + " took " + jStr(took) + " s")
            try CoreCases.assertEqualsOrThrow(summary.get("variants_total"), summary.get("variants_run"), name)
            for u in try Py.maps(plan.get("unplaced")) {
                try CoreCases.assertTrueOrThrow(!((u.get("reason") as? String) == "time"), name)
            }
            var rounds: Int = 0
            var lastStage: Bool = false
            let lastMark: String = "(" + String(stages.size()) + " of"
            for e in events {
                let stage: String = try stageOf(e)
                if stage.jContains("other loading orders") {
                    rounds += 1
                }
                if stage.jContains(lastMark) {
                    lastStage = true
                }
            }
            if (settings.get("mode") as? String) == "max_cube" && lastStage {
                let objective: String? = settings.get("objective") as? String
                let loadedAll: Bool = try Py.list(plan.get("unplaced")).isEmpty()
                        && (objective == "max_volume" || objective == "max_items")
                try CoreCases.assertTrueOrThrow(rounds == 200 || loadedAll || lines.size() <= 1,
                        name + ": " + String(rounds) + " rounds")
            } else {
                try CoreCases.assertEqualsOrThrow(0, rounds, name)
            }
            try settle(plan, rowsInFull)
        }
        try CoreCases.assertOutcome(name, c.get("out"), out)
        do {
            try PackerReferenceTest.assertSameOrThrow(c.get("events"), events, 0.0)
        } catch let e as AssertionError {
            let message: String = e.getMessage() ?? "null"
            throw AssertionError(name + ", progress: " + message, e)
        }
    }

    func testSearches() throws {
        let data: PyDict = try PlannerPlansReferenceTest.DATA()
        let rowsInFull: Int = try Py.i(data.get("rows_in_full"))
        let failures = JList<String>()
        var n = 0
        for c in try Py.maps(data.get("cases")) {
            do {
                try PlannerPlansReferenceTest.run(c, rowsInFull)
            } catch let e as JException {
                failures.add(jStr(c.get("name")) + ": " + e.description)
            }
            n += 1
        }
        if !failures.isEmpty() {
            XCTFail(String(failures.size()) + " of " + String(n) + " plans differ:\n" + jJoin("\n", failures))
        }
        XCTAssertTrue(n >= 80, "cases: " + String(n))
    }
}
