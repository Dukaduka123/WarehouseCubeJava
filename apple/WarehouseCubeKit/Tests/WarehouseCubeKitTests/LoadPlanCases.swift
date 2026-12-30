import Foundation
import XCTest
@testable import WarehouseCubeKit

/**
 * Replays the cases of `golden/core/loadplan_*.json`: a project and a list of steps, with the
 * result of every step. Everything that differs from run to run is fixed the way the reference
 * script fixed it: the clock of the records, the ids of new plans, the clocks for run times, the
 * forecasts remembered between calls (forgotten at the start of every case), and the time limits
 * of the search for floor positions and of the pallet builder (a thousand times longer, so that no
 * search is cut short by the clock).
 *
 * Large documents are compared the way the script recorded them: bulky parts as SHA-1
 * fingerprints, and always with the fingerprint of the whole document.
 */
enum LoadPlanCases {

    static let SCALE: Double = 1000.0

    private static let BULK: JSet<String> = JSet<String>.of("boxes", "steps", "placements", "lines", "snapshot", "positions",
            "estimate", "proposal")
    private static let TINY_UNIT: JList<String> = JList<String>.of("label", "kind", "group", "placed", "step", "tier", "on", "under",
            "stack", "built", "reason", "x", "y", "z", "l", "w", "h")

    private static var ids: Int = 0
    private static var perfCalls: Int = 0
    /** Searches for floor positions that did not run all their strategies: there must be none. */
    static var cut: Int = 0

    /** Fixed sources for one case. */
    static func fix(_ perfStep: Double) {
        PalletizeCases.fix(perfStep, nil)
        ids = 0
        perfCalls = 0
        LoadPlan.FORECASTS.clear()
        LoadPlan.ids = { () -> String in
            LoadPlanCases.ids += 1
            return jHex(LoadPlanCases.ids, 10)
        }
        LoadPlan.perf = { () throws -> Double in
            let k: Int = LoadPlanCases.perfCalls
            LoadPlanCases.perfCalls += 1
            return perfStep * Double(k)
        }
        LoadPlan.planner = { (truck: PyDict, lines: PyList, settings: PyDict, progress: Planner.Progress?,
                              keepRows: PyList?) throws -> PyDict in
            let longer = PyDict(settings)
            let limit: Double = try Py.f(settings.get("time_limit_s"))
            longer.put("time_limit_s", limit * LoadPlanCases.SCALE)
            let draft: PyDict = try LoadPlan.planTruck(truck, lines, longer, progress, keepRows)
            let summary: PyDict = try Py.map(draft.get("summary"))
            let all: Bool = try Values.eq(summary.get("variants_run"), summary.get("variants_total"))
            if !all {
                LoadPlanCases.cut += 1
            }
            return draft
        }
    }

    static func unfix() {
        PalletizeCases.unfix()
        LoadPlan.FORECASTS.clear()
        LoadPlan.ids = { () -> String in
            return LoadPlan.randomHex()
        }
        LoadPlan.perf = { () throws -> Double in
            return try Py.perfCounter()
        }
        LoadPlan.planner = { (truck: PyDict, lines: PyList, settings: PyDict, progress: Planner.Progress?,
                              keepRows: PyList?) throws -> PyDict in
            return try LoadPlan.planTruck(truck, lines, settings, progress, keepRows)
        }
    }

    static func extra() -> JMap<String, Warehouse.Action> {
        let extra = JMap<String, Warehouse.Action>(Palletize.ACTIONS)
        extra.putAll(LoadPlan.ACTIONS)
        extra.put("x_edit", { (project: PyDict, a: PyDict) throws -> String in
            return try LoadPlanCases.edit(project, a)
        })
        return extra
    }

    // ------------------------------------------------------------------------------ views
    /** The document with its bulky parts replaced by fingerprints. */
    static func shrink(_ doc: Any?) throws -> Any? {
        if let m = jValue(doc) as? AnyJMap {
            let out = PyDict()
            for k in m.anyKeys() {
                let key: String = (k.base as? String) ?? jStr(k.base)
                let v: Any? = m.anyGet(k)
                var bulky = false
                var n: Int = 0
                if BULK.contains(key) {
                    if let vm = jValue(v) as? AnyJMap {
                        bulky = vm.anyCount > 0
                        n = vm.anyCount
                    } else if let vl = jValue(v) as? AnyJList {
                        bulky = vl.anyCount > 0
                        n = vl.anyCount
                    }
                }
                if bulky {
                    let fingerprint: String = try WarehouseCases.digest(v)
                    out.put(key, Py.dict("#", fingerprint, "n", n))
                } else {
                    out.put(key, try shrink(v))
                }
            }
            return out
        }
        if let l = jValue(doc) as? AnyJList {
            let out = PyList()
            for v in l.anyItems() {
                out.add(try shrink(v))
            }
            return out
        }
        return doc
    }

    /** The figures of a plan record, and the fingerprint of all of it. */
    static func tiny(_ record: PyDict) throws -> PyDict {
        let plan: PyDict = try Py.map(record.get("plan"))
        let warnings: PyList = try Py.list(plan.get("warnings"))
        let units = PyList()
        for u in try Py.maps(record.get("units")) {
            let row = PyList()
            for k in TINY_UNIT {
                row.add(u.get(k))
            }
            units.add(row)
        }
        let out = PyDict()
        out.put("digest", try WarehouseCases.digest(record))
        out.put("id", try need(record, "id"))
        out.put("statement", try need(record, "statement"))
        out.put("metrics", try need(record, "metrics"))
        out.put("notes", try need(record, "notes"))
        out.put("diff", try need(record, "diff"))
        out.put("excluded", try need(record, "excluded"))
        out.put("unverified", try need(record, "unverified"))
        out.put("valid", try need(plan, "valid"))
        out.put("version", record.get("version"))
        out.put("warnings", warnings.subList(0, Swift.min(30, warnings.size())))
        out.put("units", units)
        return out
    }

    private static func need(_ m: PyDict, _ key: String) throws -> Any? {
        if !m.containsKey(key) {
            throw IllegalStateException("no " + key)
        }
        return m.get(key)
    }

    // PORT: `view` may be null, as the Java's `(String) step.get("view")`; it is only looked at when there is a document.
    static func viewOf(_ doc: Any?, _ view: String?) throws -> Any? {
        if jValue(doc) == nil {
            return nil
        }
        guard let which = view else {
            throw NullPointerException("a value that is needed is null")
        }
        switch which {
        case "full":
            return doc
        case "slim":
            let fingerprint: String = try WarehouseCases.digest(doc)
            return Py.dict("digest", fingerprint, "doc", try shrink(doc))
        case "tiny":
            return try tiny(Py.map(doc))
        default:
            throw IllegalArgumentException(which)
        }
    }

    private static func tail(_ list: Any?, _ n: Int) throws -> PyList {
        let all: PyList = try Py.list(list)
        return all.subList(Swift.max(0, all.size() - n), all.size())
    }

    static func state(_ project: PyDict, _ view: String?) throws -> PyDict {
        let load: PyDict = try Py.map(project.get("load"))
        let fingerprint: String = try WarehouseCases.digest(project)
        if view == "light" {
            let last: PyList = try tail(load.get("events"), 2)
            return Py.dict("digest", fingerprint, "events", last)
        }
        let pallets = PyList()
        for p in try Py.maps(project.get("pallets")) {
            pallets.add(Py.listOf(p.get("label"), p.get("packing_status"), p.get("loaded"), p.get("stacked_on"),
                    p.get("exception")))
        }
        let consolidations = PyList()
        for c in try Py.maps(project.get("consolidations")) {
            consolidations.add(Py.listOf(c.get("id"), c.get("status"), c.get("kind")))
        }
        let part = PyDict()
        part.put("mode", load.get("mode"))
        part.put("reserve", load.get("reserve"))
        part.put("plan", try viewOf(load.get("plan"), "tiny"))
        part.put("pending", try viewOf(load.get("pending"), "tiny"))
        part.put("versions", try shrink(load.get("versions")))
        part.put("events", try tail(load.get("events"), 12))
        return Py.dict("digest", fingerprint, "load", part, "pallets", pallets, "consolidations", consolidations)
    }

    // ------------------------------------------------------------------------------ edits
    private static func index(_ list: PyList, _ k: Any?) throws -> Int {
        let i: Int = try PalletizeCases.intValue(k)
        return try PalletizeCases.inRange(list, i < 0 ? list.size() + i : i)
    }

    private static func at(_ target: Any?, _ k: Any?) throws -> Any? {
        if let m = jValue(target) as? PyDict {
            // a key that is no text is in no document
            guard let key = jValue(k) as? String, m.containsKey(key) else {
                throw IllegalStateException("nothing at " + jStr(k))
            }
            return m.get(key)
        }
        let list: PyList = try Py.list(target)
        let i: Int = try index(list, k)
        return list.get(i)
    }

    private static func put(_ target: Any?, _ k: Any?, _ value: Any?) throws {
        if let m = jValue(target) as? PyDict {
            m.put(try Py.s(k), value)
        } else {
            let list: PyList = try Py.list(target)
            let i: Int = try index(list, k)
            list.set(i, value)
        }
    }

    /** A test action: writes straight into the project, to reach states the real actions refuse. */
    static func edit(_ project: PyDict, _ a: PyDict) throws -> String {
        if Py.truthy(a.get("ops")) {
            for o in try Py.list(a.get("ops")) {
                let op: PyList = try Py.list(o)
                let path: PyList = try Py.list(op.get(1))
                var target: Any? = project
                for k in path.subList(0, path.size() - 1) {
                    target = try at(target, k)
                }
                let last: Any? = path.get(path.size() - 1)
                let kind: String = try Py.s(op.get(0))
                switch kind {
                case "set":
                    try put(target, last, Py.deepCopy(op.get(2)))
                case "del":
                    if let m = jValue(target) as? PyDict {
                        guard let key = jValue(last) as? String, m.containsKey(key) else {
                            throw IllegalStateException("nothing at " + jStr(last))
                        }
                        m.remove(key)
                    } else {
                        let list: PyList = try Py.list(target)
                        let i: Int = try index(list, last)
                        list.removeAt(i)
                    }
                case "append":
                    let list: PyList = try Py.list(at(target, last))
                    list.add(Py.deepCopy(op.get(2)))
                case "copy":
                    var source: Any? = project
                    for k in try Py.list(op.get(2)) {
                        source = try at(source, k)
                    }
                    try put(target, last, Py.deepCopy(source))
                case "add":
                    let sum: Any = try Values.add(at(target, last), op.get(2))
                    try put(target, last, sum)
                default:
                    throw IllegalStateException("unknown edit " + jStr(op.get(0)))
                }
            }
        }
        return try Py.truthy(a.get("message")) ? Py.s(a.get("message")) : "Edited."
    }

    // ------------------------------------------------------------------------------ calls
    /** A loading unit for the direct cases: a pallet of the project with changes, or a written-out one. */
    private static func unitOf(_ project: PyDict, _ given: Any?) throws -> PyDict {
        let spec: PyDict = try Py.map(given)
        if spec.containsKey("raw") {
            return try Py.copyMap(spec.get("raw"))
        }
        _ = try Palletize.refresh(project)
        let pallet: PyDict = try Warehouse.find(project, spec.get("label"))
        let kind: String = try spec.containsKey("kind") ? Py.s(spec.get("kind")) : "ready"
        let unit = PyDict(try LoadPlan.unit(project, pallet, Warehouse.view(project, pallet), kind))
        if Py.truthy(spec.get("ch")) {
            unit.putAll(try Py.copyMap(spec.get("ch")))
        }
        return unit
    }

    private static func truckOf(_ project: PyDict, _ spec: Any?) throws -> PyDict? {
        if PalletizeCases.isText(spec, "active") {
            return try LoadPlan.activeTruck(project)
        }
        if jValue(spec) == nil {
            return nil
        }
        return try Py.copyMap(spec)
    }

    private static func pallets(_ project: PyDict, _ labels: Any?) throws -> PyList {
        let out = PyList()
        for x in try Py.list(labels) {
            out.add(try Warehouse.find(project, x))
        }
        return out
    }

    private static func number(_ v: Any?) throws -> Double? {
        return try Py.fN(v)
    }

    private static func unitsOf(_ project: PyDict, _ given: Any?) throws -> PyList {
        let units = PyList()
        for u in try Py.list(given) {
            units.add(try unitOf(project, u))
        }
        return units
    }

    private static func call(_ project: PyDict, _ step: PyDict) throws -> Any? {
        let a: PyDict = try Py.copyMap(step)
        let fn: String = try Py.s(a.get("fn"))
        switch fn {
        case "usable_height":
            return try LoadPlan.usableHeight(Py.map(a.get("truck")))
        case "plan_settings":
            return try LoadPlan.planSettings(project, number(a.get("seconds")))
        case "stands_on":
            return try LoadPlan.standsOn(project, Warehouse.find(project, a.get("label")))
        case "unit":
            _ = try Palletize.refresh(project)
            let pallet: PyDict = try Warehouse.find(project, a.get("label"))
            let view: PyDict = try Warehouse.view(project, pallet)
            return try shrink(LoadPlan.unit(project, pallet, view, Py.s(a.get("kind"))))
        case "pair_check":
            let opts: PackOptions = try Planner.packOptions(Py.map(project.get("settings")))
            let truck: PyDict? = try truckOf(project, a.get("truck"))
            let lower: PyDict = try unitOf(project, a.get("lower"))
            let upper: PyDict = try unitOf(project, a.get("upper"))
            return try LoadPlan.pairCheck(project, truck, lower, upper, opts, Py.truthy(a.get("forecast_all")))
        case "match":
            let opts: PackOptions = try Planner.packOptions(Py.map(project.get("settings")))
            let units: PyList = try unitsOf(project, a.get("units"))
            let truck: PyDict? = try truckOf(project, a.get("truck"))
            let got: LoadPlan.Matched = try LoadPlan.match(project, truck, units, opts, Py.truthy(a.get("forecast_all")))
            let pairs = PyList()
            for x in try Py.maps(got.pairs) {
                let lower: Any? = try Py.map(x.get("lower")).get("label")
                let upper: Any? = try Py.map(x.get("upper")).get("label")
                pairs.add(Py.dict("lower", lower, "upper", upper, "status", x.get("status"), "reasons", x.get("reasons"),
                        "spin", x.get("spin")))
            }
            return Py.dict("pairs", pairs, "unverified", got.unverified)
        case "layout", "best_layout":
            let opts: PackOptions = try Planner.packOptions(Py.map(project.get("settings")))
            let truck: PyDict = try LoadPlan.activeTruck(project)
            let units: PyList = try unitsOf(project, a.get("units"))
            let seconds: Double = try Py.f(a.get("seconds"))
            if fn == "layout" {
                let all: PyList = try LoadPlan.match(project, truck, units, opts).pairs
                let count: Int = try PalletizeCases.intValue(a.get("pairs"))
                let pairs: PyList = all.subList(0, Swift.min(all.size(), count))
                let r: LoadPlan.Layout = try LoadPlan.layout(project, truck, JList<LoadPlan.Kept>(), units, pairs, seconds, nil,
                        Py.s(a.get("label")))
                let d = PyDict()
                d.put("digest", try WarehouseCases.digest(r.plan))
                d.put("plan", try shrink(r.plan))
                d.put("info", r.info)
                d.put("units", try labels(r.units))
                d.put("pairs", r.pairs.size())
                return d
            }
            let got: LoadPlan.Best = try LoadPlan.bestLayout(project, truck, JList<LoadPlan.Kept>(), units, seconds, nil,
                    Py.s(a.get("label")), Py.truthy(a.get("forecast_all")), nil)
            let best: LoadPlan.Layout = got.best
            let d = PyDict()
            d.put("digest", try WarehouseCases.digest(best.plan))
            d.put("valid", best.plan.get("valid"))
            d.put("info", best.info)
            d.put("units", try labels(best.units))
            d.put("pairs", best.pairs.size())
            d.put("unverified", got.unverified)
            d.put("notes", got.notes)
            return d
        case "loose_unit":
            let lines: JMap<String, PyDict> = try Warehouse.linesById(project)
            var line: PyDict? = nil
            if let lineId = jValue(a.get("line_id")) as? String {
                line = lines.get(lineId)
            }
            guard let found = line else {
                throw IllegalStateException("no line " + jStr(a.get("line_id")))
            }
            return try LoadPlan.looseUnit(found, Py.i(a.get("n")))
        case "collect":
            return try shrink(LoadPlan.collect(project, Py.s(a.get("mode")), Py.truthy(a.get("reserve")), a.get("truck_id")))
        case "fingerprint":
            let truck: PyDict = try LoadPlan.activeTruck(project)
            let sets: PyDict = try LoadPlan.collect(project, Py.s(a.get("mode")), Py.truthy(a.get("reserve")),
                    truck.get("id"))
            let f: LoadPlan.Fingerprint = try LoadPlan.fingerprint(project, truck, sets)
            return Py.listOf(f.digest, f.snapshot)
        case "diff":
            let old: PyDict? = try Py.mapN(a.get("old"))
            return try LoadPlan.diff(old, Py.map(a.get("new")))
        case "active_truck":
            return try LoadPlan.activeTruck(project).get("id")
        case "stack_pairs":
            _ = try Palletize.refresh(project)
            let s: Palletize.Stacking = try LoadPlan.stackPairs(project, pallets(project, a.get("labels")))
            return Py.listOf(s.pairs, s.blocked)
        case "trailer_fit":
            let chosen: PyList = try pallets(project, a.get("labels"))
            let results: PyList? = try Py.listN(a.get("results"))
            return try LoadPlan.trailerFit(project, chosen, results)
        case "results":
            return try shrink(LoadPlan.results(project))
        case "review":
            return try LoadPlan.review(project)
        default:
            throw IllegalArgumentException("unknown call " + fn)
        }
    }

    private static func labels(_ pallets: PyList) throws -> PyList {
        let out = PyList()
        for p in try Py.maps(pallets) {
            out.add(p.get("label"))
        }
        return out
    }

    /** Runs a case and compares every step with the reference; returns what differed (nothing when all is well). */
    static func run(_ c: PyDict) throws -> String? {
        let perfStep: Double = try Py.f(c.get("perf_step"), 0.0)
        fix(perfStep)
        defer {
            unfix()
        }
        let raw: Any?
        if c.containsKey("source") {
            raw = try Golden.loadMap("io/storage/projects/" + jStr(c.get("source"))).get("project")
        } else {
            raw = c.get("project")
        }
        let start: PyDict = try Py.copyMap(raw)
        if c.get("patch") != nil {       // settings changed: each part is laid over that part of the project
            for e in try Py.map(c.get("patch")).entrySet() {
                let part: PyDict = try Py.truthy(start.get(e.key)) ? PyDict(Py.map(start.get(e.key))) : PyDict()
                part.putAll(try Py.copyMap(e.value))
                start.put(e.key, part)
            }
        }
        var project: PyDict = try Py.truthy(c.get("prepare")) ? Warehouse.prepare(start) : start
        let steps: JList<PyDict> = try Py.maps(c.get("steps"))
        let expected: PyList = try Py.list(c.get("results"))
        for i in 0..<steps.size() {
            let step: PyDict = steps.get(i)
            let exp: PyDict = try Py.map(expected.get(i))
            let op: String = try Py.s(step.get("op"))
            var res: PyDict
            switch op {
            case "plan":
                let events = PyList()
                var reporter: Planner.Progress? = nil
                if Py.truthy(step.get("progress")) {
                    reporter = { (ev: PyDict) throws -> Void in
                        _ = events.add(PyDict(ev))
                    }
                }
                let progress: Planner.Progress? = reporter
                res = try WarehouseCases.outcome {
                    return try LoadPlan.makePlan(project, progress)
                }
                if res.containsKey("ok") {
                    let record: Any? = res.get("ok")
                    if Py.truthy(step.get("store")) {
                        let load: PyDict = try Py.map(project.get("load"))
                        load.put("pending", record)
                    }
                    let shown: Any? = try viewOf(record, Py.sN(step.get("view")))
                    res = Py.dict("ok", shown)
                }
                res.put("events", events)
                res.put("project", try WarehouseCases.digest(project))
            case "apply":
                res = try WarehouseCases.outcome {
                    let action: PyDict = try Py.copyMap(step.get("action"))
                    let result: Warehouse.Result = try Warehouse.apply(project, action, LoadPlanCases.extra())
                    return WarehouseCases.resultDoc(result)
                }
                if res.containsKey("ok") {
                    let ok: PyDict = try Py.map(res.get("ok"))
                    project = try Py.map(ok.get("project"))
                    let doc: PyDict = Py.dict("message", ok.get("message"))
                    doc.putAll(try state(project, Py.sN(step.get("view"))))
                    res = Py.dict("ok", doc)
                }
            case "edit":
                res = try WarehouseCases.outcome {
                    return try LoadPlanCases.edit(project, step)
                }
            case "call":
                res = try WarehouseCases.outcome {
                    return try LoadPlanCases.call(project, step)
                }
            case "recheck":
                res = try WarehouseCases.outcome {
                    let load: PyDict = try Py.map(project.get("load"))
                    let which: String = try Py.s(step.get("which"))
                    let record: Any? = load.get(which)
                    let passed: Bool = try LoadPlan.recheck(Py.map(record))
                    let shown: Any? = try LoadPlanCases.viewOf(record, Py.sN(step.get("view")))
                    return Py.dict("passed", passed, "record", shown)
                }
            case "digest":
                let fingerprint: String = try WarehouseCases.digest(project)
                res = Py.dict("ok", fingerprint)
            case "consolidate":
                let fits = PyList()
                let pairCalls = PyList()
                var fit: Palletize.TrailerFit? = nil
                if Py.truthy(step.get("fit")) {
                    fit = { (p: PyDict, chosen: PyList, results: PyList?) throws -> PyDict in
                        let got: PyDict = try LoadPlan.trailerFit(p, chosen, results)
                        let names: PyList = try LoadPlanCases.labels(chosen)
                        var resultsDigest: Any? = nil
                        if let r = results {
                            resultsDigest = try WarehouseCases.digest(r)
                        }
                        fits.add(Py.dict("chosen", names, "results", resultsDigest, "returns", Py.deepCopy(got)))
                        return got
                    }
                }
                var pairs: Palletize.StackPairs? = nil
                if Py.truthy(step.get("pairs")) {
                    pairs = { (p: PyDict, pallets: PyList) throws -> Palletize.Stacking in
                        let got: Palletize.Stacking = try LoadPlan.stackPairs(p, pallets)
                        let names: PyList = try LoadPlanCases.labels(pallets)
                        pairCalls.add(Py.dict("labels", names, "returns", Py.deepCopy(Py.listOf(got.pairs, got.blocked))))
                        return got
                    }
                }
                let fitGiven: Palletize.TrailerFit? = fit
                let pairsGiven: Palletize.StackPairs? = pairs
                res = try WarehouseCases.outcome {
                    return try Palletize.consolidate(project, Py.copyMap(step.get("request")), nil, fitGiven, pairsGiven)
                }
                if res.containsKey("ok") {
                    let plan: Any? = res.get("ok")
                    if Py.truthy(step.get("store")) {
                        let kept = PyList()
                        for x in try Py.maps(project.get("consolidations")) {
                            if !PalletizeCases.isText(x.get("status"), "proposed") {
                                kept.add(x)
                            }
                        }
                        kept.add(plan)
                        project.put("consolidations", kept)
                    }
                    let shown: Any? = try viewOf(plan, "slim")
                    res = Py.dict("ok", shown)
                }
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
