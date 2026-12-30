import Foundation
import XCTest
@testable import WarehouseCubeKit

/**
 * Everything in the planner that does not search, and the second checker, against reference
 * results (parity/make_core_planner_golden.py): reading numbers, settings, trucks and freight
 * lines from valid, partial, wrong-typed and nonsensical input; every problem message; duplicate
 * keys; totals; fingerprints; engine options; plans built from given rows; plans re-checked after
 * edits; orientations. Whole documents are compared, every number exactly. Only the random
 * identifiers that the code itself makes up are set aside, after their shape is checked.
 */
final class PlannerReferenceTest: XCTestCase {

    private static func cases(_ file: String, _ key: String) throws -> JList<PyDict> {
        return try Py.maps(Golden.loadMap("core/planner_" + file + ".json").get(key))
    }

    private static func failures(_ failures: JList<String>, _ total: Int) {
        if !failures.isEmpty() {
            let first: JList<String> = failures.subList(0, Swift.min(12, failures.size()))
            XCTFail(String(failures.size()) + " of " + String(total) + " cases differ:\n" + jJoin("\n", first))
        }
    }

    private typealias Body = (PyDict) throws -> Void

    private static func replay(_ cases: JList<PyDict>, _ body: Body) throws -> Int {
        let failed = JList<String>()
        var n = 0
        for c in cases {
            do {
                try body(c)
            } catch let e as JException {
                failed.add("case " + String(n) + ": " + e.description)
            }
            n += 1
        }
        PlannerReferenceTest.failures(failed, n)
        return n
    }

    func testNumbersFromAnything() throws {
        let cases = try PlannerReferenceTest.cases("num", "cases")
        let n: Int = try PlannerReferenceTest.replay(cases, { (c: PyDict) throws -> Void in
            let value: Any? = c.get("value")
            let shown: String = try CoreCases.brief(value)
            if c.containsKey("one") {
                let out: PyDict = try CoreCases.outcome({ () throws -> Any? in
                    let got: Double? = try Planner.num(Py.deepCopy(value))
                    return got
                })
                try CoreCases.assertOutcome("num(" + shown + ")", c.get("one"), out)
            } else {
                let out: PyDict = try CoreCases.outcome({ () throws -> Any? in
                    return try Planner.num(Py.deepCopy(value), c.get("default"))
                })
                try CoreCases.assertOutcome("num(" + shown + ", " + jStr(c.get("default")) + ")", c.get("two"), out)
            }
        })
        XCTAssertTrue(n >= 400, "cases: " + String(n))
    }

    func testSettings() throws {
        let cases = try PlannerReferenceTest.cases("settings", "cases")
        let n: Int = try PlannerReferenceTest.replay(cases, { (c: PyDict) throws -> Void in
            let out: PyDict = try CoreCases.outcome({ () throws -> Any? in
                return try Planner.normalizeSettings(CoreCases.copyMapN(c.get("raw")))
            })
            try CoreCases.assertOutcome(CoreCases.brief(c.get("raw")), c.get("out"), out)
        })
        XCTAssertTrue(n >= 400, "cases: " + String(n))
    }

    func testTrucksAndTheirProblems() throws {
        let cases = try PlannerReferenceTest.cases("trucks", "cases")
        let n: Int = try PlannerReferenceTest.replay(cases, { (c: PyDict) throws -> Void in
            let `where`: String = try CoreCases.brief(c.get("raw"))
            let out: PyDict = try CoreCases.outcome({ () throws -> Any? in
                return try Planner.normalizeTruck(CoreCases.copyMapN(c.get("raw")))
            })
            try CoreCases.assertOutcome(`where`, c.get("out"), out)
            if out.containsKey("result") {
                let t: PyDict = try Py.map(out.get("result"))
                let problems: PyDict = try CoreCases.outcome({ () throws -> Any? in
                    return try Planner.truckProblems(Py.copyMap(t))
                })
                try CoreCases.assertOutcome("problems of " + `where`, c.get("problems"), problems)
                if c.containsKey("effective") {
                    let space: PyDict = try CoreCases.outcome({ () throws -> Any? in
                        return try CoreCases.truckDoc(Planner.effectiveTruck(Py.copyMap(t)))
                    })
                    try CoreCases.assertOutcome("space of " + `where`, c.get("effective"), space)
                }
            }
        })
        XCTAssertTrue(n >= 400, "cases: " + String(n))
    }

    func testLinesAndTheirProblems() throws {
        let grouped: PyDict = try Planner.normalizeSettings(Py.dict("keep_orders_together", true))
        let cases = try PlannerReferenceTest.cases("lines", "cases")
        let n: Int = try PlannerReferenceTest.replay(cases, { (c: PyDict) throws -> Void in
            let `where`: String = try CoreCases.brief(c.get("raw"))
            let out: PyDict = try CoreCases.outcome({ () throws -> Any? in
                return try Planner.normalizeLine(CoreCases.copyMapN(c.get("raw")))
            })
            let expected: PyDict = try Py.map(c.get("out"))
            if out.containsKey("result") && Py.b(c.get("random_id")) {
                // an identifier that was made up: its shape is checked, then it is given the reference's
                let line: PyDict = try Py.map(out.get("result"))
                let id: String = try Py.s(line.get("id"))
                try CoreCases.assertTrueOrThrow(id.jMatches("f-[0-9a-f]{10}"), "made-up id " + id)
                line.put("id", try Py.map(expected.get("result")).get("id"))
            }
            try CoreCases.assertOutcome(`where`, expected, out)
            if !out.containsKey("result") {
                return
            }
            let line: PyDict = try Py.map(out.get("result"))
            let problems: PyDict = try CoreCases.outcome({ () throws -> Any? in
                return try Planner.lineProblems(Py.copyMap(line))
            })
            try CoreCases.assertOutcome("problems of " + `where`, c.get("problems"), problems)
            let plannable: PyDict = try CoreCases.outcome({ () throws -> Any? in
                return try Planner.plannable(Py.copyMap(line))
            })
            try CoreCases.assertOutcome("plannable " + `where`, c.get("plannable"), plannable)
            let duplicateKey: PyDict = try CoreCases.outcome({ () throws -> Any? in
                return try Planner.duplicateKey(line).toList()
            })
            try CoreCases.assertOutcome("duplicate key of " + `where`, c.get("duplicate_key"), duplicateKey)
            if c.containsKey("item") {
                let item: PyDict = try CoreCases.outcome({ () throws -> Any? in
                    return try CoreCases.itemDoc(Planner.lineToItem(line, Planner.DEFAULT_SETTINGS))
                })
                try CoreCases.assertOutcome("item of " + `where`, c.get("item"), item)
                let itemGrouped: PyDict = try CoreCases.outcome({ () throws -> Any? in
                    return try CoreCases.itemDoc(Planner.lineToItem(line, grouped))
                })
                try CoreCases.assertOutcome("grouped item of " + `where`, c.get("item_grouped"), itemGrouped)
                let sizes: PyDict = try CoreCases.outcome({ () throws -> Any? in
                    return try PlannerReferenceTest.sortedSizes(line)
                })
                try CoreCases.assertOutcome("sizes of " + `where`, c.get("allowed_sizes"), sizes)
            }
        })
        XCTAssertTrue(n >= 600, "cases: " + String(n))
    }

    private static func sortedSizes(_ line: PyDict) throws -> PyList {
        let sizes = JList<Checks.Size>(try Checks.allowedSizes(line).items())
        sizes.sort { (a: Checks.Size, b: Checks.Size) -> Int in
            if a.l != b.l {
                return jCompare(a.l, b.l)
            }
            if a.w != b.w {
                return jCompare(a.w, b.w)
            }
            return jCompare(a.h, b.h)
        }
        let out = PyList()
        for s in sizes {
            out.add(Py.listOf(s.l, s.w, s.h))
        }
        return out
    }

    func testSummaries() throws {
        let cases = try PlannerReferenceTest.cases("summary", "cases")
        let n: Int = try PlannerReferenceTest.replay(cases, { (c: PyDict) throws -> Void in
            let out: PyDict = try CoreCases.outcome({ () throws -> Any? in
                // PORT: a null list stops the Java inside the planner (a failure of the call); so it does here
                let lines: PyList = try EngineCases.must(CoreCases.maps(Py.deepCopy(c.get("lines"))))
                return try Planner.linesSummary(lines)
            })
            try CoreCases.assertOutcome("summary", c.get("summary"), out)
        })
        XCTAssertTrue(n >= 50, "cases: " + String(n))
    }

    func testFingerprints() throws {
        let cases = try PlannerReferenceTest.cases("hash", "cases")
        let n: Int = try PlannerReferenceTest.replay(cases, { (c: PyDict) throws -> Void in
            let out: PyDict = try CoreCases.outcome({ () throws -> Any? in
                return try Planner.inputHash(Py.list(c.get("trucks")), Py.list(c.get("lines")), Py.map(c.get("settings")))
            })
            try CoreCases.assertOutcome("fingerprint of " + jStr(c.get("text")), c.get("hash"), out)
        })
        XCTAssertTrue(n >= 25, "cases: " + String(n))
    }

    func testEngineOptionsBudgetsAndStages() throws {
        let cases = try PlannerReferenceTest.cases("options", "cases")
        let n: Int = try PlannerReferenceTest.replay(cases, { (c: PyDict) throws -> Void in
            let s: PyDict = try Py.map(c.get("settings"))
            let `where`: String = try CoreCases.brief(s)
            let budget: PyDict = try CoreCases.outcome({ () throws -> Any? in
                return try Planner.timeBudget(s)
            })
            try CoreCases.assertOutcome("budget " + `where`, c.get("time_budget"), budget)
            let stages: PyDict = try CoreCases.outcome({ () throws -> Any? in
                let out = PyList()
                for stage in try Planner.planStages(s) {
                    out.add(Py.listOf(stage.kind, stage.mode, stage.seconds))
                }
                return out
            })
            try CoreCases.assertOutcome("stages " + `where`, c.get("stages"), stages)
            let options: PyDict = try CoreCases.outcome({ () throws -> Any? in
                return try CoreCases.optionsDoc(Planner.packOptions(s))
            })
            try CoreCases.assertOutcome("options " + `where`, c.get("options"), options)
            let optionsMode: PyDict = try CoreCases.outcome({ () throws -> Any? in
                return try CoreCases.optionsDoc(Planner.packOptions(s, "min_length", 3.25))
            })
            try CoreCases.assertOutcome("options with a mode " + `where`, c.get("options_mode"), optionsMode)
            let optionsEmptyMode: PyDict = try CoreCases.outcome({ () throws -> Any? in
                return try CoreCases.optionsDoc(Planner.packOptions(s, "", nil))
            })
            try CoreCases.assertOutcome("options with an empty mode " + `where`, c.get("options_empty_mode"),
                    optionsEmptyMode)
        })
        XCTAssertTrue(n >= 100, "cases: " + String(n))
    }

    private static func kw(_ kw: PyDict, _ key: String, _ otherwise: Any?) -> Any? {
        return kw.containsKey(key) ? kw.get(key) : otherwise
    }

    private static func build(_ c: PyDict) throws -> PyDict {
        let kwargs: PyDict = try Py.map(c.get("kwargs"))
        let truck: PyDict = try Py.copyMap(c.get("truck"))
        // PORT: a null list stops the Java inside the planner (a failure of the call); so it does here
        let lines: PyList = try EngineCases.must(CoreCases.maps(Py.deepCopy(c.get("lines"))))
        let settings: PyDict = try Py.copyMap(c.get("settings"))
        let rows: PyList = try EngineCases.must(CoreCases.maps(Py.deepCopy(c.get("rows"))))
        let unplaced: PyList = try EngineCases.must(CoreCases.maps(Py.deepCopy(c.get("unplaced"))))
        let strategy: String = try Py.s(kw(kwargs, "strategy", ""))
        let runtimeS: Double = try Py.f(kw(kwargs, "runtime_s", 0.0))
        let variantsRun: Int = try Py.i(kw(kwargs, "variants_run", 0))
        let variantsTotal: Int = try Py.i(kw(kwargs, "variants_total", 0))
        let notes: JList<String>? = try EngineCases.texts(kwargs.get("notes"))
        let loadNumber: Int = try Py.i(kw(kwargs, "load_number", 1))
        let edited: Bool = Py.b(kwargs.get("edited"))
        let offsets: PyList? = try Py.listN(Py.deepCopy(kwargs.get("offsets")))
        let hashValue: String = try Py.s(kw(kwargs, "hash_value", ""))
        let planId: Any? = kwargs.get("plan_id")
        let searchLabel: String? = try Py.sN(kwargs.get("search_label"))
        return try Planner.buildPlan(truck, lines, settings, rows, unplaced, strategy, runtimeS, variantsRun,
                variantsTotal, notes, loadNumber, edited, offsets, hashValue, planId, searchLabel)
    }

    /** A plan identifier that was made up has its shape; it is then replaced by the reference's stand-in. */
    static func settleId(_ out: PyDict, _ standIn: String) throws {
        if out.containsKey("result") {
            let plan: PyDict = try Py.map(out.get("result"))
            let id: String = jStr(plan.get("id"))
            try CoreCases.assertTrueOrThrow(id.jMatches("p-[0-9a-f]{10}"), "made-up id " + id)
            plan.put("id", standIn)
        }
    }

    func testPlansBuiltFromRows() throws {
        let data: PyDict = try Golden.loadMap("core/planner_build.json")
        let n: Int = try PlannerReferenceTest.replay(Py.maps(data.get("cases")), { (c: PyDict) throws -> Void in
            let out: PyDict = try CoreCases.outcome({ () throws -> Any? in
                return try PlannerReferenceTest.build(c)
            })
            if try !Py.map(c.get("kwargs")).containsKey("plan_id") {
                try PlannerReferenceTest.settleId(out, "p-")
            }
            try CoreCases.assertOutcome(Py.s(c.get("name")), c.get("out"), out)
        })
        XCTAssertTrue(n >= 20, "cases: " + String(n))
        let truck: Truck = try Planner.effectiveTruck(Py.map(data.get("truck")))
        for r in try Py.maps(data.get("reasons")) {
            let reason: String = try Planner.refineReason(Py.s(r.get("reason")), Py.map(r.get("line")), truck)
            let shown: String = try CoreCases.brief(r)
            assertEquals(r.get("out"), reason, shown)
        }
    }

    // PORT: helper. Java's `((Number) key).intValue()`: the place in a list.
    private static func place(_ key: Any?) throws -> Int {
        return try EngineCases.must(EngineCases.whole(key))
    }

    private static func applyOps(_ base: Any?, _ ops: PyList) throws -> Any? {
        let plan: Any? = Py.deepCopy(base)
        for entry in ops {
            let op: PyList = try Py.list(entry)
            let kind: String = try Py.s(op.get(0))
            let tail: Int = kind == "set" || kind == "add" || kind == "swap" ? 2 : 1
            var target: Any? = plan
            for k in op.subList(1, op.size() - tail) {
                if let l = jValue(target) as? PyList {
                    target = l.get(try place(k))
                } else {
                    // a key that is no text is in no document
                    let m: PyDict = try Py.map(target)
                    if let name = jValue(k) as? String {
                        target = m.get(name)
                    } else {
                        target = nil
                    }
                }
            }
            let last: Any? = op.get(op.size() - 1)
            let before: Any? = op.get(op.size() - 2)
            switch kind {
            case "set":
                try put(target, before, Py.deepCopy(last))
            case "add":
                let old: Any? = try get(target, before)
                try put(target, before, Values.add(old, last))
            case "del":
                if let l = jValue(target) as? PyList {
                    l.removeAt(try place(last))
                } else {
                    let m: PyDict = try Py.map(target)
                    if let name = jValue(last) as? String {
                        m.remove(name)
                    }
                }
            case "append":
                try Py.list(target).add(Py.deepCopy(last))
            case "swap":
                let a: Any? = try get(target, before)
                let b: Any? = try get(target, last)
                try put(target, before, b)
                try put(target, last, a)
            default:
                throw IllegalStateException(kind)
            }
        }
        return plan
    }

    private static func get(_ target: Any?, _ key: Any?) throws -> Any? {
        if let l = jValue(target) as? PyList {
            return l.get(try place(key))
        }
        let m: PyDict = try Py.map(target)
        if let name = jValue(key) as? String {
            return m.get(name)
        }
        return nil
    }

    private static func put(_ target: Any?, _ key: Any?, _ value: Any?) throws {
        if let l = jValue(target) as? PyList {
            l.set(try place(key), value)
        } else {
            try Py.map(target).put(Py.s(key), value)
        }
    }

    func testPlansCheckedAgainAfterEdits() throws {
        let data: PyDict = try Golden.loadMap("core/planner_check.json")
        let bases: PyDict = try Py.map(data.get("bases"))
        let n: Int = try PlannerReferenceTest.replay(Py.maps(data.get("cases")), { (c: PyDict) throws -> Void in
            let base: Any? = bases.get(try Py.s(c.get("base")))
            let edited: PyDict = try Py.map(PlannerReferenceTest.applyOps(base, Py.list(c.get("ops"))))
            let out: PyDict = try CoreCases.outcome({ () throws -> Any? in
                return try Planner.checkPlan(edited)
            })
            if Py.b(c.get("random_id")) {
                try PlannerReferenceTest.settleId(out, "p-")
            }
            let ops: String = try CoreCases.brief(c.get("ops"))
            try CoreCases.assertOutcome(jStr(c.get("base")) + " " + ops, c.get("out"), out)
        })
        XCTAssertTrue(n >= 120, "cases: " + String(n))
    }

    func testOrientations() throws {
        let cases = try PlannerReferenceTest.cases("orientations", "cases")
        let n: Int = try PlannerReferenceTest.replay(cases, { (c: PyDict) throws -> Void in
            let out: PyDict = try CoreCases.outcome({ () throws -> Any? in
                return try Planner.orientations(Py.copyMap(c.get("plan")), Py.i(c.get("index")))
            })
            try CoreCases.assertOutcome("line " + jStr(c.get("index")), c.get("out"), out)
        })
        XCTAssertTrue(n >= 20, "cases: " + String(n))
    }
}
