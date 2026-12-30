import Foundation
import XCTest
@testable import WarehouseCubeKit

/**
 * Replays the cases of `golden/core/palletize_*.json`: a project and a list of steps, with the
 * result of every step. Everything that differs from run to run is fixed the way the reference
 * script fixed it: the clock of the records, the ids of new plans, the clock for run times and
 * deadlines, and the time limits of the pallet builder (a thousand times longer, so that no
 * arrangement search is cut short by the clock).
 */
enum PalletizeCases {

    static let SCALE: Double = 1000.0

    private static var ids: Int = 0
    private static var perfCalls: Int = 0

    // PORT: helper. Java's `"text".equals(v)` for a document value.
    static func isText(_ v: Any?, _ text: String) -> Bool {
        if let s = jValue(v) as? String {
            return s == text
        }
        return false
    }

    // PORT: helper. Java's `((Number) v).intValue()`: null and anything but a number are refused.
    static func intValue(_ v: Any?) throws -> Int {
        return try EngineCases.must(EngineCases.whole(v))
    }

    // PORT: helper. A place in a list that is not there is an IndexOutOfBoundsException in Java, which a
    // case records as a breakdown; in Swift it would stop the tests, so it is thrown here.
    static func inRange(_ list: PyList, _ i: Int) throws -> Int {
        if i < 0 || i >= list.size() {
            throw IndexOutOfBoundsException("Index " + String(i) + " out of bounds for length " + String(list.size()))
        }
        return i
    }

    /** Fixed sources for one case. */
    static func fix(_ perfStep: Double, _ sabotage: Any?) {
        WarehouseCases.resetClock()
        ids = 0
        perfCalls = 0
        Palletize.ids = { () -> String in
            PalletizeCases.ids += 1
            return jHex(PalletizeCases.ids, 10)
        }
        Palletize.perf = { () throws -> Double in
            let k: Int = PalletizeCases.perfCalls
            PalletizeCases.perfCalls += 1
            return perfStep * Double(k)
        }
        Palletize.builder = { (p: Pallets.Packaging, items: JList<ItemType>, mixed: Bool, options: PackOptions,
                               timeLimit: Double) throws -> Pallets.Build in
            let b: Pallets.Build = try Pallets.build(p, items, mixed, options, timeLimit * PalletizeCases.SCALE)
            if PalletizeCases.isText(sabotage, "lift") {              // the last box of every pallet hangs in the air
                for u in b.units {
                    let ps = JList<Placement>(u.placements)
                    let last: Int = ps.size() - 1
                    let lifted: Placement = ps.get(last).withZ(ps.get(last).z + 5.0)
                    ps.set(last, lifted)
                    u.placements = ps
                }
            } else if PalletizeCases.isText(sabotage, "notok") {      // the engine's checker is said to have refused every pallet
                for u in b.units {
                    u.result.validation.put("ok", false)
                }
            }
            return b
        }
    }

    static func unfix() {
        WarehouseCases.systemClock()
        Palletize.ids = { () -> String in
            return Palletize.randomHex()
        }
        Palletize.perf = { () throws -> Double in
            return try Py.perfCounter()
        }
        Palletize.builder = { (p: Pallets.Packaging, items: JList<ItemType>, mixed: Bool, options: PackOptions,
                               timeLimit: Double) throws -> Pallets.Build in
            return try Pallets.build(p, items, mixed, options, timeLimit)
        }
    }

    static func extra() -> JMap<String, Warehouse.Action> {
        let extra = JMap<String, Warehouse.Action>(Palletize.ACTIONS)
        extra.put("x_edit", { (project: PyDict, a: PyDict) throws -> String in
            return try WarehouseCases.edit(project, a)
        })
        return extra
    }

    private static func labels(_ pallets: PyList) throws -> PyList {
        let out = PyList()
        for p in try Py.maps(pallets) {
            out.add(p.get("label"))
        }
        return out
    }

    /** A made-up trailer fit, from the number of pallets alone. */
    private static func syntheticFit(_ spec: PyDict, _ chosen: PyList, _ results: PyList?) -> PyDict {
        var n: Int = chosen.size()
        if let r = results {
            n = r.size()
        }
        let sign: Double = isText(spec.get("prefer"), "more") ? -1.0 : 1.0
        if Py.truthy(spec.get("empty")) {
            return PyDict()
        }
        if Py.truthy(spec.get("nones")) {
            let nones = PyDict()
            nones.put("loaded_product_m3", nil)
            nones.put("loaded_boxes", nil)
            nones.put("load_length_cm", nil)
            return nones
        }
        if Py.truthy(spec.get("flat")) {
            let length: Double = 100.0 * Double(n)
            return Py.dict("loaded_product_m3", 5.0, "loaded_boxes", 50, "load_length_cm", length)
        }
        let volume: Double = Py.round(10.0 - sign * 0.5 * Double(n), 3)
        let boxes: Int = 100 - n
        let length: Double = 120.0 * Double(n)
        return Py.dict("loaded_product_m3", volume, "loaded_boxes", boxes, "load_length_cm", length)
    }

    private static func fit(_ specGiven: Any?, _ record: PyList, _ expected: PyList) throws -> Palletize.TrailerFit? {
        if jValue(specGiven) == nil {
            return nil
        }
        let spec: PyDict = try Py.map(specGiven)
        return { (project: PyDict, chosen: PyList, results: PyList?) throws -> PyDict in
            let k: Int = record.size()
            var resultsDigest: Any? = nil
            if let r = results {
                resultsDigest = try WarehouseCases.digest(r)
            }
            let chosenLabels: PyList = try PalletizeCases.labels(chosen)
            let entry: PyDict = Py.dict("results", resultsDigest, "chosen", chosenLabels)
            record.add(entry)
            var exp: PyDict? = nil
            if k < expected.size() {
                exp = try Py.mapN(expected.get(k))
            }
            do {
                if PalletizeCases.isText(spec.get("kind"), "error") {
                    let at: Int = try Py.i(spec.get("at"), 1)
                    if k + 1 >= at {
                        throw Planner.PlanError(try Py.sN(spec.get("message")))
                    }
                }
                if PalletizeCases.isText(spec.get("kind"), "replay") {
                    guard let e = exp else {
                        throw IllegalStateException("the trailer fit was asked more often than in the reference")
                    }
                    // the load planner brings the estimates up to date before it answers
                    let now: String = try WarehouseCases.digest(project)
                    if !jEquals(now, e.get("project")) {
                        _ = try Palletize.refresh(project)
                    }
                    if e.containsKey("error") {
                        throw Planner.PlanError(try Py.sN(e.get("error")))
                    }
                    entry.put("returns", Py.deepCopy(e.get("returns")))
                } else {
                    _ = try Palletize.refresh(project)
                    entry.put("returns", PalletizeCases.syntheticFit(spec, chosen, results))
                }
            } catch let e as Planner.PlanError {
                entry.put("error", e.getMessage())
                entry.put("project", try WarehouseCases.digest(project))
                throw e
            } catch {
                // PORT: Java's `finally`: the project is recorded whatever happened, and the error goes on.
                entry.put("project", try WarehouseCases.digest(project))
                throw error
            }
            entry.put("project", try WarehouseCases.digest(project))
            // PORT: the Java may hand on null here; a trailer fit of the Swift program always answers a document.
            return try Py.map(entry.get("returns"))
        }
    }

    private static func pairs(_ specGiven: Any?, _ record: PyList, _ expected: PyList) throws -> Palletize.StackPairs? {
        if jValue(specGiven) == nil {
            return nil
        }
        let spec: PyDict = try Py.map(specGiven)
        return { (project: PyDict, pallets: PyList) throws -> Palletize.Stacking in
            let k: Int = record.size()
            let names: PyList = try PalletizeCases.labels(pallets)
            let state: String = try WarehouseCases.digest(project)
            let entry: PyDict = Py.dict("labels", names, "project", state)
            record.add(entry)
            let got: PyList
            if PalletizeCases.isText(spec.get("kind"), "replay") {
                let at: Int = try PalletizeCases.inRange(expected, k)
                got = try Py.list(Py.deepCopy(Py.map(expected.get(at)).get("returns")))
            } else {
                let pairsGiven: Any? = Py.truthy(spec.get("pairs")) ? spec.get("pairs") : PyList()
                let blockedGiven: Any? = Py.truthy(spec.get("blocked")) ? spec.get("blocked") : PyList()
                got = Py.listOf(Py.deepCopy(pairsGiven), Py.deepCopy(blockedGiven))
            }
            entry.put("returns", got)
            let first: PyList = try Py.list(got.get(0))
            let second: PyList = try Py.list(got.get(1))
            return Palletize.Stacking(first, second)
        }
    }

    /** `{"ref": [step, key, ...]}` stands for a part of the result of an earlier step. */
    private static func resolve(_ v: Any?, _ results: PyList) throws -> Any? {
        if let m = jValue(v) as? PyDict, m.size() == 1, m.containsKey("ref") {
            let path: PyList = try Py.list(m.get("ref"))
            let start: Int = try inRange(results, intValue(path.get(0)))
            var target: Any? = results.get(start)
            for k in path.subList(1, path.size()) {
                if let t = jValue(target) as? PyDict {
                    // a key that is no text is in no document
                    guard let key = jValue(k) as? String, t.containsKey(key) else {
                        throw IllegalStateException("nothing at " + jStr(k))
                    }
                    target = t.get(key)
                } else {
                    let list: PyList = try Py.list(target)
                    let at: Int = try inRange(list, intValue(k))
                    target = list.get(at)
                }
            }
            return Py.deepCopy(target)
        }
        return Py.deepCopy(v)
    }

    private static func baseOf(_ project: PyDict, _ spec: Any?) throws -> PyDict {
        if jValue(spec) == nil {
            return try Warehouse.baseOf(project, PyDict())
        }
        let s: PyDict = try Py.map(spec)
        if s.containsKey("of") {
            return try Warehouse.baseOf(project, Warehouse.find(project, s.get("of")))
        }
        return s
    }

    private static func chosenOf(_ project: PyDict, _ labels: Any?) throws -> PyList {
        let out = PyList()
        for x in try Py.list(labels) {
            out.add(try Warehouse.find(project, x))
        }
        return out
    }

    private static func number(_ v: Any?) throws -> Double? {
        return try Py.fN(v)
    }

    private static func call(_ project: PyDict, _ step: PyDict, _ results: PyList) throws -> Any? {
        let a = PyDict()
        for e in step.entrySet() {
            a.put(e.key, try resolve(e.value, results))
        }
        let fn: String = try Py.s(a.get("fn"))
        // PORT: the Java holds null here when a step has no boxes, and breaks down where they are used; so does this (`must`).
        let boxes: PyList? = try Py.listN(a.get("boxes"))
        switch fn {
        case "widest_gap":
            let spans = JList<JList<Double>>()
            for s in try Py.list(a.get("spans")) {
                let pair: PyList = try Py.list(s)
                let from: Double = try EngineCases.must(number(pair.get(0)))
                let to: Double = try EngineCases.must(number(pair.get(1)))
                spans.add(JList<Double>.of(from, to))
            }
            let lo: Double = try EngineCases.must(number(a.get("lo")))
            let hi: Double = try EngineCases.must(number(a.get("hi")))
            return Palletize.widestGap(spans, lo, hi)
        case "top_coverage":
            let base: PyDict = try baseOf(project, a.get("base"))
            return try Palletize.topCoverage(EngineCases.must(boxes), base)
        case "bears_evenly":
            let base: PyDict = try baseOf(project, a.get("base"))
            return try Palletize.bearsEvenly(EngineCases.must(boxes), base)
        case "spread_top":
            let base: PyDict = try baseOf(project, a.get("base"))
            let need: Double = try EngineCases.must(number(a.get("need")))
            let given: PyList = try EngineCases.must(boxes)
            let out: PyList = try Palletize.spreadTop(given, base, need)
            return Py.dict("same", out === given, "boxes", out)
        case "measure":
            let base: PyDict = try baseOf(project, a.get("base"))
            return try Palletize.measure(project, base, EngineCases.must(boxes))
        case "build_steps":
            let base: PyDict = try baseOf(project, a.get("base"))
            return try Palletize.buildSteps(project, base, EngineCases.must(boxes))
        case "derived_capacity":
            let base: PyDict = try baseOf(project, a.get("base"))
            let need: Double = try EngineCases.must(number(a.get("need")))
            let c: Palletize.Capacity = try Palletize.derivedCapacity(project, base, boxes, need)
            return Py.listOf(RestCases.boxed(c.kg), c.why)
        case "recheck":
            let base: PyDict = try baseOf(project, a.get("base"))
            let problems: JList<String> = try Palletize.recheck(project, base, Py.map(a.get("arrangement")),
                    Py.map(a.get("contents")))
            return PyList(problems.anyItems())
        case "validation":
            let base: PyDict = try baseOf(project, a.get("base"))
            return try Palletize.validation(project, base, Py.map(a.get("arrangement")), Py.map(a.get("contents")))
        case "carrying_lines":
            let lines: JSet<String> = try Palletize.carryingLines(EngineCases.must(boxes))
            return WarehouseCases.sortedList(lines)
        case "restrictions":
            return try Palletize.restrictions(project, Py.map(a.get("contents")))
        case "arrange":
            let base: PyDict = try baseOf(project, a.get("base"))
            let contents: PyDict = try Py.map(a.get("contents"))
            let maxHeight: Double? = try number(a.get("max_height"))
            let timeLimit: Double = try a.containsKey("time_limit") ? EngineCases.must(number(a.get("time_limit"))) : 0.5
            let got: Palletize.Arranged = try Palletize.arrange(project, base, contents, maxHeight, timeLimit)
            return Py.dict("pallets", got.pallets, "left", got.left)
        case "lowest":
            let base: PyDict = try baseOf(project, a.get("base"))
            let contents: PyDict = try Py.map(a.get("contents"))
            let start: PyDict = try Py.map(a.get("start"))
            let rounds: Int = try intValue(a.get("rounds"))
            let timeLimit: Double = try EngineCases.must(number(a.get("time_limit")))
            return try Palletize.lowest(project, base, contents, start, rounds, timeLimit)
        case "packaging":
            let base: PyDict = try baseOf(project, a.get("base"))
            let maxHeight: Double? = try number(a.get("max_height"))
            let name: String = try a.containsKey("name") ? Py.s(a.get("name")) : "Pallet"
            let p: Pallets.Packaging = try Palletize.packaging(base, maxHeight, name)
            let d = PyDict()
            d.put("name", p.name)
            d.put("kind", p.kind)
            d.put("length", p.length)
            d.put("width", p.width)
            d.put("height", p.height)
            d.put("tare", p.tare)
            d.put("max_height", RestCases.boxed(p.maxHeight))
            d.put("max_gross", RestCases.boxed(p.maxGross))
            d.put("overhang", p.overhang)
            d.put("pattern", p.pattern)
            if let inner = p.inner {
                d.put("inner", inner)
            } else {
                d.put("inner", nil)
            }
            return d
        case "engine_options":
            let o: PackOptions = try Palletize.engineOptions(project)
            let rules = PyList()
            for s in o.segregation {
                rules.add(Py.listOf(s.a, s.b, s.kind, s.distance))
            }
            return Py.dict("segregation", rules, "keep_groups", o.keepGroups, "mode", o.mode, "min_support", o.minSupport)
        case "group_of":
            let byId: JMap<String, PyDict> = try Warehouse.linesById(project)
            var line: PyDict? = nil
            if let lineId = jValue(a.get("line_id")) as? String {
                line = byId.get(lineId)
            }
            let g: Palletize.Group = try Palletize.groupOf(project, EngineCases.must(line))
            return Py.listOf(g.destination, g.order)
        case "eligible":
            let why: String? = try Palletize.eligible(project, Warehouse.find(project, a.get("label")))
            if let text = why {
                return text
            }
            return nil
        case "stack_capacity":
            let p: PyDict = try Warehouse.find(project, a.get("label"))
            var view: PyDict? = nil
            if Py.truthy(a.get("with_view")) {
                view = try Warehouse.view(project, p)
            }
            return try Palletize.stackCapacity(project, p, view)
        case "optimize_pallet":
            return try Palletize.optimizePallet(project, a.get("label"))
        case "label_results":
            let rs: PyList? = try Py.listN(a.get("results"))
            let chosen: PyList = try chosenOf(project, a.get("labels"))
            let rows: PyList = try EngineCases.must(rs)
            try Palletize.labelResults(project, chosen, rows)
            return rows
        case "transfers":
            let chosen: PyList = try chosenOf(project, a.get("labels"))
            let rows: PyList = try EngineCases.must(Py.listN(a.get("results")))
            return try Palletize.transfers(project, chosen, rows)
        case "conserved":
            let chosen: PyList = try chosenOf(project, a.get("labels"))
            let rows: PyList = try EngineCases.must(Py.listN(a.get("results")))
            return try Palletize.conserved(chosen, rows)
        case "merge_whole":
            let base: PyDict = try baseOf(project, a.get("base"))
            let chosen: PyList = try chosenOf(project, a.get("labels"))
            let deadline: Double = try EngineCases.must(number(a.get("deadline")))
            return try Palletize.mergeWhole(project, base, chosen, deadline)
        case "unchanged_since":
            let plans: PyList = try Py.list(project.get("consolidations"))
            let at: Int = try inRange(plans, intValue(a.get("plan")))
            let why: String? = try Palletize.unchangedSince(project, Py.map(plans.get(at)))
            if let text = why {
                return text
            }
            return nil
        default:
            throw IllegalArgumentException("unknown call " + fn)
        }
    }

    static func inspect(_ project: PyDict) throws -> PyList {
        let out = PyList()
        for p in try Py.maps(project.get("pallets")) {
            let v: PyDict = try Warehouse.view(project, p)
            let capacity: PyDict = try Palletize.stackCapacity(project, p, v)
            let eligible: String? = try Palletize.eligible(project, p)
            let row = PyDict()
            row.put("label", p.get("label"))
            row.put("view", v)
            row.put("capacity", capacity)
            if let why = eligible {
                row.put("eligible", why)
            } else {
                row.put("eligible", nil)
            }
            out.add(row)
        }
        return out
    }

    /** Runs a case and compares every step with the reference; returns what differed (nothing when all is well). */
    static func run(_ c: PyDict) throws -> String? {
        let perfStep: Double = try Py.f(c.get("perf_step"), 0.0)
        fix(perfStep, c.get("sabotage"))
        defer {
            unfix()
        }
        let raw: Any?
        if c.containsKey("source") {
            raw = try Golden.loadMap("io/storage/projects/" + jStr(c.get("source"))).get("project")
        } else {
            raw = c.get("project")
        }
        var project: PyDict = try Py.truthy(c.get("prepare")) ? Warehouse.prepare(Py.copyMap(raw)) : Py.copyMap(raw)
        let steps: JList<PyDict> = try Py.maps(c.get("steps"))
        let expected: PyList = try Py.list(c.get("results"))
        let brief: Bool = Py.truthy(c.get("brief"))
        for i in 0..<steps.size() {
            let step: PyDict = steps.get(i)
            let exp: PyDict = try Py.map(expected.get(i))
            let op: String = try Py.s(step.get("op"))
            var res: PyDict
            switch op {
            case "refresh":
                var wanted: JSet<String>? = nil
                if step.get("labels") != nil {
                    let set = JSet<String>()
                    for x in try Py.list(step.get("labels")) {
                        // PORT: the Java casts each one to a text and would keep a null; here each one must be a text
                        set.add(try Py.s(x))
                    }
                    wanted = set
                }
                let labels: JSet<String>? = wanted
                res = try WarehouseCases.outcome {
                    let done: Int = try Palletize.refresh(project, labels)
                    return Py.dict("done", done, "pallets", project.get("pallets"))
                }
                if brief && res.containsKey("ok") {
                    // the pallets of the big samples are compared by fingerprint, the estimates in full
                    let keys: PyList = try Py.list(steps.get(1).get("labels"))
                    let ok: PyDict = try Py.map(res.get("ok"))
                    let estimates = PyList()
                    for p in try Py.maps(ok.get("pallets")) {
                        let key: String = try Warehouse.keyOf(p.get("label"))
                        if keys.contains(key) {
                            estimates.add(p.get("estimate"))
                        }
                    }
                    let fingerprint: String = try WarehouseCases.digest(ok.get("pallets"))
                    res = Py.dict("ok", Py.dict("done", ok.get("done"), "digest", fingerprint, "estimates", estimates))
                }
            case "inspect":
                res = try WarehouseCases.outcome {
                    return try PalletizeCases.inspect(project)
                }
            case "apply":
                res = try WarehouseCases.outcome {
                    let action: PyDict = try Py.copyMap(step.get("action"))
                    let result: Warehouse.Result = try Warehouse.apply(project, action, PalletizeCases.extra())
                    return WarehouseCases.resultDoc(result)
                }
                if res.containsKey("ok") {
                    let ok: PyDict = try Py.map(res.get("ok"))
                    project = try Py.map(ok.get("project"))
                    if Py.truthy(step.get("brief")) {
                        let fingerprint: String = try WarehouseCases.digest(project)
                        res = Py.dict("ok", Py.dict("digest", fingerprint, "message", ok.get("message")))
                    }
                }
            case "edit":
                res = try WarehouseCases.outcome {
                    return try WarehouseCases.edit(project, step)
                }
            case "call":
                res = try WarehouseCases.outcome {
                    return try PalletizeCases.call(project, step, expected)
                }
            case "consolidate":
                let events = PyList()
                let fits = PyList()
                let pairCalls = PyList()
                var reporter: Planner.Progress? = nil
                if Py.truthy(step.get("progress")) {
                    reporter = { (ev: PyDict) throws -> Void in
                        _ = events.add(PyDict(ev))
                    }
                }
                let progress: Planner.Progress? = reporter
                res = try WarehouseCases.outcome {
                    let request: PyDict = try Py.copyMap(step.get("request"))
                    // PORT: the Java hands on a null list when the reference has none; here it is an empty one
                    let fitExpected: PyList = try Py.listN(exp.get("fit_calls")) ?? PyList()
                    let fit: Palletize.TrailerFit? = try PalletizeCases.fit(step.get("fit"), fits, fitExpected)
                    let pairExpected: PyList = try Py.listN(exp.get("pair_calls")) ?? PyList()
                    let pairs: Palletize.StackPairs? = try PalletizeCases.pairs(step.get("pairs"), pairCalls, pairExpected)
                    return try Palletize.consolidate(project, request, progress, fit, pairs)
                }
                if res.containsKey("ok") && Py.truthy(step.get("store")) {
                    let kept = PyList()
                    for x in try Py.maps(project.get("consolidations")) {
                        if !isText(x.get("status"), "proposed") {
                            kept.add(x)
                        }
                    }
                    kept.add(res.get("ok"))
                    project.put("consolidations", kept)
                }
                res.put("events", events)
                res.put("fit_calls", fits)
                res.put("pair_calls", pairCalls)
                res.put("project", try WarehouseCases.digest(project))
            default:
                throw IllegalArgumentException("unknown step " + op)
            }
            do {
                let fn: String = step.containsKey("fn") ? " " + jStr(step.get("fn")) : ""
                try WarehouseCases.assertOutcome("step " + String(i) + " (" + op + fn + ")", exp, res)
            } catch let e as AssertionError {
                return jStr(c.get("name")) + ": " + (e.getMessage() ?? "null")
            }
        }
        return nil
    }
}
