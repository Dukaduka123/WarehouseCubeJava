import Foundation
import XCTest
@testable import WarehouseCubeKit

/**
 * The job runner without the API, against the reference: what a request is prepared into, every
 * event a running job reports (stage, fraction, plan, truck and number of trucks) and its
 * result, for one truck in every mode, several trucks, automatic allocation, re-optimizing
 * around locked units, consolidation and the pallet loading plan.
 *
 * The searches have time limits far above what they need. Only the fraction of the stage
 * that tries other loading orders is read off the clock; it is left out on both sides.
 */
final class JobsReferenceTest: XCTestCase {
    private static var read: PyDict? = nil

    private static func data() throws -> PyDict {
        if let d = read {
            return d
        }
        let d: PyDict = try ApiReplay.load("jobs")
        read = d
        return d
    }

    private static func outcome(_ call: () throws -> PyDict) throws -> PyDict {
        let out = PyDict()
        do {
            out.put("result", try call())
        } catch let e as Planner.PlanError {
            out.put("refused", e.getMessage())
        } catch let e as JException {
            out.put("fault", Api.badRequest(e) ? "request" : "internal")
            out.put("message", e.getMessage() ?? "null")
        }
        return out
    }

    /** Same result, same refusal, or a fault of the same kind (its words are the interpreter's own). */
    private static func sameOutcome(_ match: Matching, _ expected: Any?, _ actual: PyDict) throws {
        let e: PyDict = try Py.map(expected)
        if e.containsKey("fault") {
            let words: String = jStr(e.get("type")) + ": " + jStr(e.get("message"))
            try CoreCases.assertEqualsOrThrow(e.get("fault"), actual.get("fault"),
                    "expected a fault (" + words + ") but was " + brief(actual))
            return
        }
        try CoreCases.assertTrueOrThrow(!actual.containsKey("fault"), "a fault where the reference has none: " + brief(actual))
        try match.same(e, actual)
    }

    private static func brief(_ v: Any?) -> String {
        let s: String = jStr(v)
        return s.jLength() > 400 ? s.jSubstring(0, 400) + "..." : s
    }

    private static func check(_ c: PyDict) throws {
        let match = Matching(false, nil)
        let prepared: PyDict = try outcome { () throws -> PyDict in
            return try Jobs.prepare(Py.map(Py.deepCopy(c.get("request"))))
        }
        try sameOutcome(match, c.get("prepared"), prepared)
        if !c.containsKey("ran") {
            return
        }
        let events = PyList()
        let ran: PyDict = try outcome { () throws -> PyDict in
            return try Jobs.run(Py.map(prepared.get("result")), { (kind: String, payload: PyDict) throws -> Void in
                let event = PyDict()
                event.put("kind", kind)
                event.putAll(try Py.copyMap(payload))
                if kind == "progress" && jStr(event.get("stage")).jContains("other loading orders") {
                    event.put("fraction", nil)
                }
                events.add(event)
            })
        }
        try sameOutcome(match, c.get("ran"), ran)
        let expected: PyList = try Py.list(c.get("events"))
        try CoreCases.assertEqualsOrThrow(expected.size(), events.size(), "number of events")
        for i in 0..<expected.size() {
            do {
                try match.same(expected.get(i), events.get(i))
            } catch let e as AssertionError {
                throw AssertionError("event " + String(i + 1) + ": " + (e.getMessage() ?? "null"), e)
            }
        }
    }

    func testCases() throws {
        var n: Int = 0
        for c in try Py.maps(JobsReferenceTest.data().get("cases")) {
            n += 1
            do {
                try JobsReferenceTest.check(c)
            } catch let e as JException {
                XCTFail(jStr(c.get("name")) + ": " + (e.getMessage() ?? e.description))
            }
        }
        XCTAssertEqual(n, 26)
    }

    func testWhatIsLeftAndTheClosingSentence() throws {
        let f: PyDict = try Py.map(JobsReferenceTest.data().get("functions"))
        let lines: PyList = try Py.list(f.get("lines"))
        let plan: PyDict = try Py.map(f.get("plan"))
        let one: PyList = Py.listOf(plan)
        let reasons = JMap<String, String>()
        reasons.put("f-CTN", "space")
        reasons.put("f-TALL", "payload")
        let space = JMap<String, String>()
        space.put("f-CTN", "space")
        let rows = PyList()
        rows.add(try Jobs.remainingRows(lines, PyList(), nil, false))
        rows.add(try Jobs.remainingRows(lines, one, nil, false))
        rows.add(try Jobs.remainingRows(lines, one, reasons, true))
        rows.add(try Jobs.remainingRows(lines, PyList(), space, true))
        try Matching(false, nil).same(f.get("remaining_rows"), rows)
        let many: PyDict = try Planner.normalizeLine(Py.dict("id", "f-M", "sku", "M", "name", "M", "length_cm", 10,
                "width_cm", 10, "height_cm", 10, "quantity", 12345, "weight_kg", nil))
        let texts = PyList()
        texts.add(try Jobs.finishMessage(lines, PyList(), false))
        texts.add(try Jobs.finishMessage(lines, one, false))
        texts.add(try Jobs.finishMessage(lines, one, true))
        texts.add(try Jobs.finishMessage(lines, Py.listOf(plan, plan), true))
        texts.add(try Jobs.finishMessage(Py.listOf(many), PyList(), true))
        assertEquals(f.get("finish_message"), texts)
    }
}
