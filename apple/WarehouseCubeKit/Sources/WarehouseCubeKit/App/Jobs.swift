import Foundation

/**
 * Optimization jobs.
 *
 * A job runs on a thread of its own, so the window stays responsive and a job can be
 * cancelled at once. The worker hands every improved, checked plan to the job as soon as it
 * has one; cancelling stops the worker and keeps what was received.
 */
public final class Jobs {

    /** Receives what a running job reports: `progress`, `truck_done`. */
    // PORT: a functional interface: Java's `emit.accept(kind, payload)` is `try emit(kind, payload)`.
    public typealias Emit = (String, PyDict) throws -> Void

    private let monitor = NSLock()
    private var jobs: JMap<String, Job> = JMap<String, Job>()

    public init() {
    }

    // ------------------------------------------------------------------ preparing a request

    /** Validate a job request and bring it into the shape the worker uses. Throws PlanError. */
    public static func prepare(_ request: PyDict) throws -> PyDict {
        let kind: Any? = request.get("kind")
        if Args.isText(kind, "load_plan") || Args.isText(kind, "consolidate") {
            let project: PyDict = try Warehouse.prepare(Args.project(request.get("project")))
            if Args.isText(kind, "load_plan") {
                _ = try LoadPlan.activeTruck(project)      // fail now, with a message, rather than in the worker
            }
            let job = PyDict()
            job.put("kind", kind)
            job.put("project", project)
            job.put("request", Py.or(request.get("request"), PyDict()))
            job.put("keep", nil)
            job.put("lines", PyList())
            job.put("settings", try Args.required(project, "settings"))
            job.put("trucks", PyList())
            return job
        }
        let settings: PyDict = try Planner.normalizeSettings(Args.record(request.get("settings"), "items"))
        var trucks = PyList()
        for t in try Args.each(request.get("trucks")) {
            trucks.add(try Planner.normalizeTruck(Args.record(t, "items")))
        }
        if trucks.isEmpty() {
            throw Planner.PlanError("Add a truck before optimizing.")
        }
        for t in try Py.maps(trucks) {
            let problems: PyList = try Planner.truckProblems(t)
            if !problems.isEmpty() {
                let name: String = Py.truthy(t.get("name")) ? Py.str(t.get("name")) : "The truck"
                let first: PyDict = try Py.map(problems.get(0))
                throw Planner.PlanError(name + ": " + jStr(first.get("message")))
            }
        }
        let lines = PyList()
        for line in try Args.each(request.get("lines")) {
            lines.add(try Planner.normalizeLine(Args.record(line, "items")))
        }
        // the identifier of a normalized line is always text
        let ids = JSet<String>()
        for line in try Py.maps(lines) {
            ids.add(try Py.s(line.get("id")))
        }
        if ids.size() != lines.size() {
            throw Planner.PlanError("Two freight records have the same identifier. Import the freight again.")
        }
        let quantities = PyList()
        for line in try Py.maps(lines) {
            if try Planner.plannable(line) && Values.gt(line.get("quantity"), 0) {
                quantities.add(line.get("quantity"))
            }
        }
        let units: Any = try Values.sum(quantities)
        if !Py.truthy(units) {
            throw Planner.PlanError("There is no freight that can be planned. Import freight, or correct the records "
                    + "that are marked as invalid.")
        }
        if try Values.gt(units, Planner.MAX_UNITS) {
            throw Planner.PlanError("This freight list has " + grouped(units) + " units. One optimization handles up to "
                    + Py.grouped(Planner.MAX_UNITS) + ".")
        }
        var keep: PyDict? = nil
        let rawKeepValue: Any? = request.get("keep")
        if Py.truthy(rawKeepValue) {
            keep = try prepareKeep(rawKeepValue, settings)
        }
        if Args.isText(settings.get("planning"), "single") && keep == nil {
            trucks = trucks.subList(0, 1)
        }
        let job = PyDict()
        job.put("settings", settings)
        job.put("trucks", trucks)
        job.put("lines", lines)
        job.put("keep", keep)
        job.put("hash", try Planner.inputHash(trucks, lines, settings))
        return job
    }

    // PORT: a part of `prepare` in Java: the units that stay where they are.
    private static func prepareKeep(_ rawKeepValue: Any?, _ settings: PyDict) throws -> PyDict {
        let rawKeep: PyDict = try Args.mustBeRecord(rawKeepValue, "get")
        let plan: PyDict = try Args.recordOrEmpty(rawKeep.get("plan"), "get")
        let steps = PyList()
        for s in try Args.each(rawKeep.get("steps")) {
            steps.add(try Values.toInt(s))
        }
        let keepLines = PyList()
        for line in try Args.each(plan.get("lines")) {
            keepLines.add(try Planner.normalizeLine(Args.record(line, "items")))
        }
        let placements = JList<PyDict>()
        for p in try Args.each(plan.get("placements")) {
            placements.add(try Args.mustBeRecord(p, "get"))
        }
        let sorted = JList<PyDict>(placements)
        try sorted.sort { (a: PyDict, b: PyDict) throws -> Int in
            let x: Any? = a.containsKey("step") ? a.get("step") : 0
            let y: Any? = b.containsKey("step") ? b.get("step") : 0
            return try compareSteps(x, y)
        }
        let rows = PyList()
        for p in sorted {
            if try among(steps, p.get("step")) {
                let row = PyDict()
                row.put("line", try Values.toInt(Args.required(p, "line")))
                row.put("unit", try Values.toInt(Args.required(p, "unit")))
                row.put("locked", true)
                for k in JList<String>.of("x", "y", "z", "l", "w", "h") {
                    row.put(k, try Values.toFloat(Args.required(p, k)))
                }
                rows.add(row)
            }
        }
        // what stays must stand by itself: a locked unit cannot rest on freight that will be moved
        for p in placements {
            if try among(steps, p.get("step")) {
                for below in try Args.each(p.get("on")) {
                    if try !among(steps, below) {
                        throw Planner.PlanError("A locked unit stands on freight that is not locked. Lock the freight it "
                                + "stands on as well, then re-optimize.")
                    }
                }
            }
        }
        let truck: PyDict = try Planner.normalizeTruck(Args.recordOrEmpty(plan.get("truck"), "items"))
        var allPlannable: Bool = true
        for line in try Py.maps(keepLines) {
            let good: Bool = try Planner.plannable(line)
            allPlannable = allPlannable && good
        }
        let truckProblems: PyList = try Planner.truckProblems(truck)
        if !truckProblems.isEmpty() || keepLines.isEmpty() || !allPlannable {
            throw Planner.PlanError("That plan cannot be re-optimized. Optimize the load again.")
        }
        let merged = PyDict(try Args.spread(plan.get("settings")))
        merged.put("mode", settings.get("mode"))
        merged.put("time_limit_s", settings.get("time_limit_s"))
        let keep = PyDict()
        keep.put("truck", truck)
        keep.put("lines", keepLines)
        keep.put("rows", rows)
        let number: Any? = Py.truthy(plan.get("load_number")) ? plan.get("load_number") : 1
        keep.put("load_number", try Values.toInt(number))
        keep.put("offsets", plan.get("unit_offsets"))
        let hash: String = Py.truthy(plan.get("input_hash")) ? Py.str(plan.get("input_hash")) : ""
        keep.put("hash", hash)
        keep.put("settings", try Planner.normalizeSettings(merged))
        return keep
    }

    private static func grouped(_ n: Any?) -> String {
        let x: Any? = jValue(n)
        if let d = x as? Double {
            return Py.repr(d)
        }
        if let b = x as? JBigInt {
            // PORT: Java's `String.format("%,d", b)`
            var digits: String = b.text
            let negative: Bool = digits.hasPrefix("-")
            if negative {
                digits = digits.jSubstring(1)
            }
            let u: [UInt16] = Array(digits.utf16)
            let out = StringBuilder()
            for i in 0..<u.count {
                if i > 0 && (u.count - i) % 3 == 0 {
                    out.append(",")
                }
                out.append(u[i])
            }
            return (negative ? "-" : "") + out.toString()
        }
        if let i = x as? Int {
            return Py.grouped(i)
        }
        return Py.str(x)
    }

    /** The order of two step numbers of any numeric kind; values that have no order cannot be sorted. */
    private static func compareSteps(_ a: Any?, _ b: Any?) throws -> Int {
        if !Values.isNumeric(a) || !Values.isNumeric(b) {
            if let x = jValue(a) as? String, let y = jValue(b) as? String {
                return Json.compareCodePoints(x, y)
            }
            throw Args.BadRequest("'<' not supported between instances of '" + Args.kind(b) + "' and '" + Args.kind(a) + "'")
        }
        if try Values.lt(a, b) {
            return -1
        }
        return try Values.lt(b, a) ? 1 : 0
    }

    /** Is a step number one of the given whole numbers (3.0 is 3; text and nothing are not). */
    private static func among(_ steps: PyList, _ step: Any?) throws -> Bool {
        if Args.isList(step) || Args.isMap(step) {
            throw Args.BadRequest("unhashable type: '" + Args.kind(step) + "'")
        }
        if !Values.isNumeric(step) {
            return false
        }
        for s in steps {
            if try Values.eq(s, step) {
                return true
            }
        }
        return false
    }

    // ------------------------------------------------------------------------ the work

    /** Do the work of a prepared job. `emit` receives progress; returns the result. */
    public static func run(_ job: PyDict, _ emit: @escaping Emit) throws -> PyDict {
        let stageOnly: Planner.Progress = { (ev: PyDict) throws -> Void in
            let out = PyDict()
            out.put("stage", try Args.required(ev, "stage"))
            out.put("fraction", try Args.required(ev, "fraction"))
            try emit("progress", out)
        }
        if Args.isText(job.get("kind"), "load_plan") {
            let project: PyDict = try Py.map(job.get("project"))
            let record: PyDict = try LoadPlan.makePlan(project, stageOnly)
            try Py.map(project.get("load")).put("pending", record)
            let part = PyDict()
            part.put("pallets", project.get("pallets"))
            part.put("load", project.get("load"))
            let result = PyDict()
            result.put("kind", "load_plan")
            result.put("project", part)
            result.put("plans", PyList())
            result.put("remaining", nil)
            result.put("cancelled", false)
            result.put("message", record.get("statement"))
            return result
        }
        if Args.isText(job.get("kind"), "consolidate") {
            let project: PyDict = try Py.map(job.get("project"))
            var fit: Palletize.TrailerFit? = nil
            if Py.truthy(project.get("trucks")) {
                fit = { (p: PyDict, chosen: PyList, results: PyList?) throws -> PyDict in
                    return try LoadPlan.trailerFit(p, chosen, results)
                }
            }
            let pairs: Palletize.StackPairs = { (p: PyDict, pallets: PyList) throws -> Palletize.Stacking in
                return try LoadPlan.stackPairs(p, pallets)
            }
            let request: PyDict = try Py.map(job.get("request"))
            let plan: PyDict = try Palletize.consolidate(project, request, stageOnly, fit, pairs)
            let consolidations = PyList()
            for c in try Py.maps(project.get("consolidations")) {
                if !Py.eq(c.get("status"), "proposed") {
                    consolidations.add(c)
                }
            }
            consolidations.add(plan)
            project.put("consolidations", consolidations)
            let part = PyDict()
            part.put("pallets", project.get("pallets"))
            part.put("consolidations", project.get("consolidations"))
            let result = PyDict()
            result.put("kind", "consolidate")
            result.put("project", part)
            result.put("plan_id", plan.get("id"))
            result.put("plans", PyList())
            result.put("remaining", nil)
            result.put("cancelled", false)
            result.put("message", plan.get("statement"))
            return result
        }
        let settings: PyDict = try Py.map(job.get("settings"))
        let lines: PyList = try Py.list(job.get("lines"))
        let jobTrucks: PyList = try Py.list(job.get("trucks"))

        if Py.truthy(job.get("keep")) {
            let k: PyDict = try Py.map(job.get("keep"))
            let keptTruck: PyDict = try Py.map(k.get("truck"))
            let progress: Planner.Progress = { (ev: PyDict) throws -> Void in
                let out = PyDict(ev)
                out.put("truck", 1)
                out.put("trucks", 1)
                try emit("progress", out)
            }
            let offsets: PyList? = try Args.isList(k.get("offsets")) ? Py.list(k.get("offsets")) : nil
            let plan: PyDict = try Planner.planTruck(keptTruck, Py.list(k.get("lines")), Py.map(k.get("settings")),
                    progress, Py.i(k.get("load_number")), offsets,
                    Py.s(k.get("hash")), "", Py.list(k.get("rows")), 20240601)
            plan.put("truck_id", keptTruck.get("id"))
            let result = PyDict()
            result.put("plans", Py.listOf(plan))
            result.put("remaining", nil)
            result.put("cancelled", false)
            result.put("message", "The freight that was not locked was planned again around the locked units.")
            return result
        }
        return try runTrucks(job, settings, lines, jobTrucks, emit)
    }

    // PORT: the rest of `run` in Java: one truck after the other.
    private static func runTrucks(_ job: PyDict, _ settings: PyDict, _ lines: PyList, _ jobTrucks: PyList,
                                  _ emit: @escaping Emit) throws -> PyDict {
        let remaining = PyDict()
        let used = PyDict()
        for line in try Py.maps(lines) {
            let id: String = try Py.s(line.get("id"))
            var left: Any? = 0
            if try Planner.plannable(line) && Values.gt(line.get("quantity"), 0) {
                left = line.get("quantity")
            }
            remaining.put(id, left)
        }
        for line in try Py.maps(lines) {
            used.put(try Py.s(line.get("id")), 0)
        }
        // PORT: a reason that is null is no entry (`remainingRows` treats the two alike)
        let lastReason = JMap<String, String>()
        let queue = PyList(jobTrucks)
        let multi: Bool = Args.isText(settings.get("planning"), "multi")
        var auto: PyDict? = nil
        if multi && Py.truthy(settings.get("auto_allocate")) {
            for t in try Py.maps(jobTrucks) {
                if Py.eq(t.get("id"), settings.get("auto_truck_id")) {
                    auto = t
                    break
                }
            }
            if auto == nil {
                auto = try Py.map(jobTrucks.getChecked(jobTrucks.size() - 1))
            }
        }
        let hash: String = try Py.sN(job.get("hash")) ?? ""
        let plans = PyList()
        var autoCount: Int = 0
        var n: Int = 0
        while anyLeft(remaining) {
            let truck: PyDict
            if !queue.isEmpty() {
                truck = try Py.map(queue.removeAt(0))
            } else if let a = auto, try Values.lt(plans.size(), settings.get("max_trucks")) {
                autoCount += 1
                let added = PyDict(a)
                added.put("id", Py.str(a.get("id")) + "-auto" + String(autoCount))
                let name: String = Py.truthy(a.get("name")) ? Py.str(a.get("name")) : "Truck"
                added.put("name", name + " (added " + String(autoCount) + ")")
                truck = added
            } else {
                break
            }
            n += 1
            let offered = PyList()
            for line in try Py.maps(lines) {
                let left: Any? = remaining.get(try Py.s(line.get("id")))
                if try Values.gt(left, 0) {
                    let copy = PyDict(line)
                    copy.put("quantity", left)
                    offered.add(copy)
                }
            }
            let offsets = PyList()
            for line in try Py.maps(offered) {
                offsets.add(used.get(try Py.s(line.get("id"))))
            }
            var expected: Int = Swift.max(n, jobTrucks.size())
            if let a = auto {
                let volumes = PyList()
                for l in try Py.maps(offered) {
                    let length: Double = try Values.dbl(l.get("length_cm"))
                    let width: Double = try Values.dbl(l.get("width_cm"))
                    let height: Double = try Values.dbl(l.get("height_cm"))
                    let quantity: Double = try Values.dbl(l.get("quantity"))
                    volumes.add(length * width * height * quantity)
                }
                let volume: Double = try Values.dbl(Values.sum(volumes)) / 1e6
                let space: Double = try Planner.effectiveTruck(a).usableVolume() / 1e6
                var other: Int = n
                if space != 0.0 {
                    let more: Int = try ceil(volume / (0.8 * space))
                    other = (n - 1) &+ more
                }
                expected = Swift.max(expected, other)
            }
            let label: String = "Truck " + String(n) + (auto == nil ? " of " + String(expected) : "") + ": "
            let number: Int = n
            let of: Int = expected
            let progress: Planner.Progress = { (ev: PyDict) throws -> Void in
                let out = PyDict(ev)
                out.put("truck", number)
                out.put("trucks", of)
                let share: Double = try Values.dbl(ev.get("fraction"))
                out.put("fraction", (Double(number - 1) + share) / Double(Swift.max(of, number)))
                try emit("progress", out)
            }
            let plan: PyDict = try Planner.planTruck(truck, offered, settings, progress, n, offsets, hash,
                    label, nil, 20240601)
            let loaded = JMap<String, Int>()
            for p in try Py.maps(plan.get("placements")) {
                let lid: String = try lineId(offered, p)
                loaded.merge(lid, 1) { (a: Int, b: Int) -> Int in a + b }
            }
            for u in try Py.maps(plan.get("unplaced")) {
                let lid: String = try lineId(offered, u)
                if let reason = try Py.sN(u.get("reason")) {
                    lastReason.put(lid, reason)
                } else {
                    lastReason.remove(lid)
                }
            }
            let placed: Bool = try !Py.list(plan.get("placements")).isEmpty()
            if !placed && auto != nil && queue.isEmpty() {
                break                      // another truck like this one would take nothing either
            }
            if placed || !multi {
                plans.add(plan)
                let done = PyDict()
                done.put("plan", plan)
                try emit("truck_done", done)
            }
            for e in loaded.entrySet() {
                remaining.put(e.key, try Values.sub(remaining.get(e.key), e.value))
                used.put(e.key, try Values.add(used.get(e.key), e.value))
            }
            if !multi {
                break
            }
        }
        var hitLimit: Bool = false
        if auto != nil && anyLeft(remaining) {
            hitLimit = try Values.ge(plans.size(), settings.get("max_trucks"))
        }
        let result = PyDict()
        result.put("plans", plans)
        result.put("remaining", try remainingRows(lines, plans, lastReason, hitLimit))
        result.put("cancelled", false)
        result.put("message", try finishMessage(lines, plans, multi))
        return result
    }

    // PORT: helper. Java's `(String) lines.get(((Number) row.get("line")).intValue()).get("id")`.
    private static func lineId(_ lines: PyList, _ row: PyDict) throws -> String {
        let at: Int = try Py.i(row.get("line"))
        let line: PyDict = try Py.map(lines.getChecked(at))
        return try Py.s(line.get("id"))
    }

    // PORT: `any` in Java, which is a word of the language in Swift.
    private static func anyLeft(_ remaining: PyDict) -> Bool {
        for v in remaining.values() {
            if Py.truthy(v) {
                return true
            }
        }
        return false
    }

    /** The smallest whole number that is not below `x`. */
    private static func ceil(_ x: Double) throws -> Int {
        if x.isNaN {
            throw NumberFormatException("cannot convert float NaN to integer")
        }
        if x.isInfinite {
            throw ArithmeticException("cannot convert float infinity to integer")
        }
        return jLong(x.rounded(.up))
    }

    /** What is on no truck, per freight record: every unit is either on a plan or listed here. */
    public static func remainingRows(_ lines: PyList, _ plans: PyList, _ reasonsGiven: JMap<String, String>?,
                                     _ hitLimit: Bool) throws -> PyList {
        let loaded = JMap<String, Int>()
        let reasons = JMap<String, String>()
        if let given = reasonsGiven {
            reasons.putAll(given)
        }
        for plan in try Py.maps(plans) {
            let planLines: PyList = try Py.list(plan.get("lines"))
            for p in try Py.maps(plan.get("placements")) {
                let lid: String = try lineId(planLines, p)
                loaded.merge(lid, 1) { (a: Int, b: Int) -> Int in a + b }
            }
            for u in try Py.maps(plan.get("unplaced")) {
                let lid: String = try lineId(planLines, u)
                if let reason = try Py.sN(u.get("reason")) {
                    reasons.putIfAbsent(lid, reason)
                }
            }
        }
        let out = PyList()
        for line in try Py.maps(lines) {
            let quantity: Any? = line.get("quantity")
            if try !Planner.plannable(line) {
                var q: Any? = 0
                if try Values.isWholeType(quantity) && Values.gt(quantity, 0) {
                    q = quantity
                }
                let row = PyDict()
                row.put("line_id", line.get("id"))
                row.put("count", q)
                row.put("reason", "missing_info")
                out.add(row)
                continue
            }
            let id: String = try Py.s(line.get("id"))
            let left: Any = try Values.sub(quantity, loaded.getOrDefault(id, 0))
            if try Values.gt(left, 0) {
                var reason: String = reasons.get(id) ?? ""
                if reason.isEmpty {
                    reason = plans.isEmpty() ? "not_planned" : "no_truck"
                }
                if hitLimit && reason == "space" {
                    reason = "no_truck"
                }
                let row = PyDict()
                row.put("line_id", line.get("id"))
                row.put("count", left)
                row.put("reason", reason)
                out.add(row)
            }
        }
        for row in try Py.maps(out) {
            let reason: String = try Py.s(row.get("reason"))
            row.put("reason_text", Planner.UNPLACED_REASONS.getOrDefault(reason, reason))
        }
        return out
    }

    public static func finishMessage(_ lines: PyList, _ plans: PyList, _ multi: Bool) throws -> String {
        let quantities = PyList()
        for line in try Py.maps(lines) {
            if try Planner.plannable(line) {
                quantities.add(line.get("quantity"))
            }
        }
        let total: Any = try Values.sum(quantities)
        var loaded: Int = 0
        for p in try Py.maps(plans) {
            loaded += try Py.list(p.get("placements")).size()
        }
        let share: String = Py.grouped(loaded) + " of " + grouped(total)
        if !multi {
            return share + " units are on the truck."
        }
        return share + " units are on " + String(plans.size()) + " truck load"
                + (plans.size() != 1 ? "s" : "") + ". "
                + "The number of loads is not the number of vehicles needed: one vehicle can make several trips."
    }

    // ------------------------------------------------------------------------- one job

    /** One running or finished job. */
    public final class Job {
        public let id: String
        private let job: PyDict
        private var state: String = "running"
        private var stage: String = "Starting"
        private var fraction: Any? = 0.0
        private let started: Double = Job.clock()
        private var ended: Double? = nil
        private var error: String? = nil
        // PORT: `trace` in Java, where a field and a method may have one name; the method keeps it.
        private var traceText: String? = nil
        private var result: PyDict? = nil
        /** Trucks that are finished. */
        private let donePlans: PyList = PyList()
        /** Best checked plan of the truck being planned. */
        private var current: PyDict? = nil
        /** Guards every field above that changes, and `alive`: Java's monitor `lock`. */
        private let lock = NSLock()
        private var alive: Bool = true
        private let worker: Py.Stoppable

        // PORT: not in the Java. What the thread of the job holds on to. The thread needs the job, and
        // the job must stay until its thread has ended (see `Py.Stoppable.start`); the two would keep
        // each other for ever. When the thread has ended, the job is let go here.
        private final class Link {
            var job: Job? = nil
        }

        init(_ job: PyDict) {
            let name: String = "job-" + jRandomHex().jSubstring(0, 10)
            let link = Link()
            self.id = name
            self.job = job
            self.worker = Py.Stoppable({ () -> Void in
                guard let running = link.job else {
                    return
                }
                running.work()
                DispatchQueue.global().async {
                    running.worker.join()
                    link.job = nil
                }
            }, "optimization-" + name)
            link.job = self
            worker.start()
        }

        // PORT: not `Py.perfCounter()`, which ends a worker that was told to stop.
        private static func clock() -> Double {
            return Double(DispatchTime.now().uptimeNanoseconds) / 1e9
        }

        /** The worker: does the job and hands over what comes out of it. */
        private func work() {
            defer {
                lock.lock()
                alive = false
                lock.unlock()
            }
            do {
                let done: PyDict = try Jobs.run(job, { (kind: String, payload: PyDict) throws -> Void in
                    try self.receive(kind, payload)
                })
                finish(done)
            } catch is Py.Stopped {
                // cancelled: what was received so far has been kept
            } catch let e as Planner.PlanError {
                fail(e.getMessage(), nil)
            } catch let e as AssertionError {
                // PORT: in Java this is no exception but an `Error`: the case of the last handler
                fail("The optimization process stopped unexpectedly.", e.description)
            } catch let e as JException {               // a fault in the engine or here: say so, do not hang
                fail("The optimization stopped because of an internal error: " + (e.getMessage() ?? e.description),
                        e.description)
            } catch {
                fail("The optimization process stopped unexpectedly.", String(describing: error))
            }
        }

        // PORT: the `synchronized` block of `work` in Java.
        private func finish(_ done: PyDict) {
            lock.lock()
            defer { lock.unlock() }
            if state != "running" {
                return
            }
            result = done
            state = "done"
            fraction = 1.0
            ended = Job.clock()
        }

        private func fail(_ message: String?, _ stack: String?) {
            lock.lock()
            defer { lock.unlock() }
            if state != "running" {
                return
            }
            state = "error"
            error = message
            traceText = stack
            ended = Job.clock()
        }

        /** What the worker reports while it runs. A job that is no longer running takes nothing and ends its worker. */
        private func receive(_ kind: String, _ payload: PyDict) throws {
            lock.lock()
            defer { lock.unlock() }
            if state != "running" {
                throw Py.Stopped()
            }
            if kind == "progress" {
                stage = try Py.s(payload.get("stage"))
                fraction = payload.get("fraction")
                if Py.truthy(payload.get("plan")) {
                    // PORT: a copy of the plan and of its summary. The worker still writes the final
                    // figures into both after it has reported them, while other threads read them
                    // here: harmless in Java, the end of the app in Swift.
                    let plan = PyDict(try Py.map(payload.get("plan")))
                    if Args.isMap(plan.get("summary")) {
                        plan.put("summary", PyDict(try Py.map(plan.get("summary"))))
                    }
                    current = plan
                }
            } else if kind == "truck_done" {
                donePlans.add(try Py.map(payload.get("plan")))
                current = nil
            }
        }

        public func cancel() throws {
            if try cancelled() {
                kill()
            }
        }

        // PORT: the `synchronized` block of `cancel` in Java; false when the job was not running.
        private func cancelled() throws -> Bool {
            lock.lock()
            defer { lock.unlock() }
            if state != "running" {
                return false
            }
            state = "cancelled"
            ended = Job.clock()
            let plans = PyList(donePlans)
            if let c = current {
                plans.add(c)
            }
            let keep: Any? = job.get("keep")
            let r = PyDict()
            if Py.truthy(job.get("kind")) {
                r.put("kind", job.get("kind"))
                r.put("plans", PyList())
                r.put("remaining", nil)
                r.put("cancelled", true)
                r.put("message", "Cancelled. Nothing was changed.")
            } else {
                r.put("plans", plans)
                var rows: PyList? = nil
                if !Py.truthy(keep) {
                    rows = try Jobs.remainingRows(Py.list(job.get("lines")), plans, nil, false)
                }
                r.put("remaining", rows)
                r.put("cancelled", true)
                let kept: String = !plans.isEmpty() ? "The best checked plan found so far was kept."
                        : "No plan had been found yet."
                r.put("message", "Optimization cancelled. " + kept)
            }
            result = r
            return true
        }

        /** Stop the worker: it ends where it next reports or looks at the clock. */
        public func kill() {
            worker.stopWork()
        }

        /** Is the worker still at it (it may run on for a moment after a cancellation). */
        public func working() -> Bool {
            lock.lock()
            defer { lock.unlock() }
            return alive
        }

        /** What is known of the fault that ended the job, when there was one. */
        // PORT: the kind and the message of the fault; Swift has no stack to show.
        public func trace() -> String? {
            lock.lock()
            defer { lock.unlock() }
            return traceText
        }

        public func status() throws -> PyDict {
            lock.lock()
            defer { lock.unlock() }
            var best: PyDict? = nil
            var shown: PyDict? = nil
            if let c = current, !c.isEmpty() {
                shown = c
            } else if !donePlans.isEmpty() {
                shown = try Py.map(donePlans.get(donePlans.size() - 1))
            }
            if let plan = shown, !plan.isEmpty() {
                let s: PyDict = try Py.map(plan.get("summary"))
                let b = PyDict()
                b.put("truck", plan.get("load_number"))
                b.put("cube_utilization", s.get("cube_utilization"))
                b.put("loaded_units", s.get("loaded_units"))
                b.put("total_units", s.get("total_units"))
                best = b
            }
            let running: Bool = state == "running"
            let progress: Any? = running ? fraction : 1.0
            let title: String = state.jSubstring(0, 1).uppercased() + state.jSubstring(1)
            var end: Double = Job.clock()
            if let e = ended, e != 0.0 {
                end = e
            }
            let out = PyDict()
            out.put("ok", true)
            out.put("job_id", id)
            out.put("state", state)
            out.put("progress", try Values.round(progress, 4))
            out.put("stage", running ? stage : title)
            out.put("elapsed_s", Py.round(end - started, 2))
            out.put("best", best)
            out.put("error", error)
            out.put("result", state == "done" || state == "cancelled" ? result : nil)
            return out
        }
    }

    // ------------------------------------------------------------------------ all jobs

    public func start(_ request: PyDict) throws -> Job {
        let prepared: PyDict = try Jobs.prepare(request)
        monitor.lock()
        defer { monitor.unlock() }
        let job = Job(prepared)
        // one optimization at a time: a new one replaces what is still running
        for other in jobs.values() {
            try other.cancel()
        }
        let entries: [(key: String, value: Job)] = jobs.entrySet()
        let kept = JMap<String, Job>()
        for e in entries.suffix(3) {
            kept.put(e.key, e.value)
        }
        kept.put(job.id, job)
        jobs = kept
        return job
    }

    public func get(_ jobId: String) throws -> Job {
        monitor.lock()
        defer { monitor.unlock() }
        guard let job = jobs.get(jobId) else {
            throw Planner.PlanError("That optimization is no longer available.")
        }
        return job
    }

    public func shutdown() {
        monitor.lock()
        defer { monitor.unlock() }
        for job in jobs.values() {
            job.kill()
        }
    }
}
