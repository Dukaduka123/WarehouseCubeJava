import Foundation

/**
 * The whole backend, end to end, in the finished program: import, optimize (in the background
 * job), check, save, reopen, export, then packing status, pallets, consolidation and loading by
 * pallet. No window. The result is written as JSON:
 *
 *     {"ok": true, "app_version": "...", "frozen": true, "steps": [{"step": "...", "ok": true, "detail": "..."}]}
 *
 * It works in a temporary folder of its own, preferences and saved trucks included; the user's
 * data folder is not touched.
 */
public final class SelfTest {
    private let steps: PyList = PyList()
    private var ok: Bool = true
    private var api: Api? = nil

    private init() {
    }

    /** Run every step and write the result to `out`. Returns the exit code: 0 when all of it worked. */
    public static func run(_ out: String) -> Int {
        let test = SelfTest()
        let result: PyDict = test.result()
        do {
            try jWriteBytes(out, jUtf8(Json.dumps(result, Json.style().indent(1))))
        } catch {
            return 1
        }
        return test.ok ? 0 : 1
    }

    /** Run every step; the document that `run` writes. */
    public static func runSteps() -> PyDict {
        return SelfTest().result()
    }

    private func result() -> PyDict {
        // PORT: Java's self-test is a run of the program of its own, which ends afterwards. Here the
        // app may go on, so the data folder is the user's again at the end. Nothing else may be asked
        // of the backend while the self-test runs.
        let before: (String) -> String? = Storage.environment
        defer { Storage.environment = before }
        do {
            let work: String = try SelfTest.temporaryFolder("wcapp-selftest-")
            try Storage.useDataDir(work + "/data")
            api = Api(false, work + "/out")
            try everything(work)
        } catch {
            // PORT: whatever was thrown (Java: `Exception | StackOverflowError`); no search runs on this
            // thread that could be told to stop
            let text: String = (error as? JException)?.description ?? String(describing: error)
            step("unexpected error", false, SelfTest.brief(text))
        }
        if let a = api {
            a.shutdown()
        }
        let out = PyDict()
        out.put("ok", ok)
        out.put("app_version", Storage.APP_VERSION)
        // PORT: in Java, whether the packaged program runs; here, whether an app does
        out.put("frozen", Bundle.main.bundlePath.hasSuffix(".app"))
        out.put("steps", steps)
        return out
    }

    // PORT: helper. Java's `Files.createTempDirectory(prefix)`.
    private static func temporaryFolder(_ prefix: String) throws -> String {
        let url: URL = FileManager.default.temporaryDirectory.appendingPathComponent(prefix + jRandomHex())
        do {
            try FileManager.default.createDirectory(atPath: url.path, withIntermediateDirectories: true)
        } catch {
            throw IOException(url.path, error)
        }
        return url.path
    }

    private static func brief(_ text: String) -> String {
        return text.jLength() > 300 ? text.jSubstring(0, 300) : text
    }

    // PORT: Java hands over keys and values one after the other; here they are a document already.
    private func call(_ method: String, _ params: PyDict) throws -> PyDict {
        let a: Api = try jNeed(api)
        let sent: String = try Json.dumps(params)
        return try Py.map(Json.loads(a.call(method, sent)))
    }

    private func step(_ name: String, _ passed: Any?, _ detail: Any?) {
        let good: Bool = Py.truthy(passed)
        ok = ok && good
        steps.add(Py.dict("step", name, "ok", good, "detail", SelfTest.brief(Py.str(detail))))
    }

    private static func error(_ answer: PyDict) -> Any? {
        return answer.containsKey("error") ? answer.get("error") : ""
    }

    private static func large(_ saved: PyDict) throws -> Bool {
        if !Py.truthy(saved.get("saved")) {
            return false
        }
        return try jReadBytes(Py.s(saved.get("saved"))).count > 500
    }

    /** Ask about a job until it no longer runs (two minutes at most). */
    private func finished(_ started: PyDict) throws -> PyDict {
        var status = PyDict()
        let end = Date(timeIntervalSinceNow: 120.0)
        while Py.truthy(started.get("ok")) && Date() < end {
            status = try call("job_status", Py.dict("job_id", started.get("job_id")))
            if !Args.isText(status.get("state"), "running") {
                break
            }
            Thread.sleep(forTimeInterval: 0.2)
        }
        return status
    }

    private func everything(_ work: String) throws {
        let boot: PyDict = try call("bootstrap", PyDict())
        step("bootstrap", boot.get("ok"), "app " + Py.str(boot.get("app_version")) + ", engine " + Py.str(boot.get("engine_version")))
        // PORT: the step "interface files are bundled" is left out: the screens are a part of the app
        // itself, there is no file of theirs that could be missing.
        let data: String = Data(try Importer.templateXlsx("imperial")).base64EncodedString()
        let prev: PyDict = try call("import_open", Py.dict("filename", "template.xlsx", "data_b64", data))
        step("read Excel workbook", Py.truthy(prev.get("ok")) && !Py.truthy(prev.get("needs")), SelfTest.error(prev))
        let committed: Any? = try call("import_commit", Py.dict("token", prev.get("token"), "skip_invalid", false)).get("lines")
        let lines: PyList = try Py.truthy(committed) ? Py.list(committed) : PyList()
        step("import freight", lines.size() == 4, String(lines.size()) + " records")
        // PORT: Java looks for the class of its library; here the reader is asked for the mark that
        // such a file begins with
        let mark: [UInt8] = [0xD0, 0xCF, 0x11, 0xE0, 0xA1, 0xB1, 0x1A, 0xE1]
        step("legacy .xls reader is bundled", ImporterXls.isCompoundDocument(mark), "")
        let presets: JList<PyDict> = try Py.maps(boot.get("presets"))
        let truck = PyDict(try Py.map(presets.getChecked(0).get("truck")))
        truck.put("id", "t1")
        truck.put("name", "Trailer 1")
        let units: PyDict = Py.dict("length", "in", "weight", "lb")
        let job: PyDict = try call("optimize_start", Py.dict("trucks", Py.listOf(truck), "lines", lines,
                "settings", Py.dict("mode", "quick")))
        step("start optimization", job.get("ok"), SelfTest.error(job))
        let status: PyDict = try finished(job)
        let result: Any? = status.get("result")
        var plans = PyList()
        if Py.truthy(result) {
            let made: Any? = try Py.map(result).get("plans")
            if Py.truthy(made) {
                plans = try Py.list(made)
            }
        }
        step("optimization finished in the background", Args.isText(status.get("state"), "done") && plans.size() == 1,
                Py.or(status.get("error"), status.get("state")))
        let plan: PyDict = try plans.isEmpty() ? PyDict() : Py.map(plans.get(0))
        let summary: Any? = plan.get("summary")
        let cube: Any? = try Args.isMap(summary) ? Py.map(summary).get("cube_utilization") : nil
        let placements: Any? = plan.get("placements")
        let placed: Int = try Args.isList(placements) ? Py.list(placements).size() : 0
        step("plan passed the independent checks", plan.get("valid"), "cube " + Py.str(cube) + ", " + String(placed) + " units")
        let project = PyDict()
        project.put("name", "Self test")
        project.put("units", units)
        project.put("trucks", Py.listOf(truck))
        project.put("active_truck_id", "t1")
        project.put("lines", lines)
        project.put("settings", Py.or(plan.get("settings"), PyDict()))
        project.put("plans", plans)
        project.put("remaining", PyList())
        project.put("import_info", nil)
        let path: String = work + "/selftest.warehousecube"
        let saved: PyDict = try call("project_save", Py.dict("project", project, "path", path))
        let opened: PyDict = try call("project_open", Py.dict("path", path))
        var reopened: Bool = Py.truthy(saved.get("saved")) && Py.truthy(opened.get("ok"))
        if reopened {
            let stored: JList<PyDict> = try Py.maps(Py.map(opened.get("project")).get("plans"))
            reopened = stored.size() == 1 && Py.truthy(stored.get(0).get("valid"))
        }
        step("save and reopen a project", reopened, SelfTest.error(opened))
        for method in JList<String>.of("export_pdf", "export_xlsx", "export_csv") {
            let r: PyDict = try call(method, Py.dict("project", project, "plan_ids", nil, "units", units, "images", PyDict()))
            step(method, try SelfTest.large(r), SelfTest.error(r))
        }
        try pallets(work, truck, units)
    }

    // PORT: helper. Java's `Long.valueOf(n).equals(Py.map(answer.get(part)).get(key))`.
    private static func counts(_ answer: PyDict, _ part: String, _ key: String, _ n: Int) throws -> Bool {
        return jEquals(n, try Py.map(answer.get(part)).get(key))
    }

    /** Packing status, pallets, consolidation and loading by pallet. */
    private func pallets(_ work: String, _ truck: PyDict, _ units: PyDict) throws {
        let lines = PyList()
        let pallets = PyList()
        for i in 0..<6 {
            let line = PyDict()
            line.put("length_cm", 60.0)
            line.put("width_cm", 50.0)
            line.put("height_cm", 30.0)
            line.put("weight_kg", 12.0)
            line.put("quantity", 12)
            line.put("qty_packed", 12)
            line.put("max_load_kg", 200.0)
            line.put("id", "w" + String(i))
            line.put("sku", "W-" + String(i))
            line.put("order_number", "SO-1")
            lines.add(line)
            let content: PyDict = Py.dict("line_id", "w" + String(i), "count", i < 3 ? 12 : 4)
            pallets.add(Py.dict("label", "PLT-" + jPad(i + 1, 3), "packing_status", "packed", "max_top_load_kg", 400.0,
                    "contents", Py.listOf(content)))
        }
        let project: PyDict = Py.dict("name", "Self test pallets", "trucks", Py.listOf(truck), "active_truck_id", "t1",
                "lines", lines, "pallets", pallets, "pallet_settings", Py.dict("tare_kg", 22.0, "stack_mode", "double"),
                "load", Py.dict("mode", "by_packed"))

        let state: PyDict = try call("wh_state", Py.dict("project", project))
        try SelfTest.merge(project, state)
        var good: Bool = Py.truthy(state.get("ok"))
        if good {
            let views: Int = try Py.list(state.get("views")).size()
            good = try SelfTest.counts(state, "totals", "on_pallets", 48) && views == 6
        }
        step("pallets: statuses and totals", good, SelfTest.error(state))

        var st: PyDict = try runJob(project, "consolidate",
                Py.dict("labels", Py.listOf("PLT-004", "PLT-005", "PLT-006"), "strategy", "min_pallets"))
        var cons = PyDict()
        if Py.truthy(project.get("consolidations")) {
            let all: JList<PyDict> = try Py.maps(project.get("consolidations"))
            cons = try all.getChecked(all.size() - 1)
        }
        var eliminated: Any? = nil
        if Args.isMap(cons.get("metrics")) {
            eliminated = try Py.map(cons.get("metrics")).get("eliminated")
        }
        good = Args.isText(st.get("state"), "done")
        if good {
            good = try Py.isNumber(eliminated) && Py.f(eliminated) >= 1
        }
        step("consolidation proposed in the background", good, Py.or(st.get("error"), cons.get("statement")))
        var done = PyDict()
        let actions = JList<PyDict>()
        actions.add(Py.dict("type", "consolidation_decide", "id", cons.get("id"), "decision", "approve"))
        actions.add(Py.dict("type", "transfer_done", "id", cons.get("id"), "all", true))
        actions.add(Py.dict("type", "consolidation_confirm", "id", cons.get("id")))
        for action in actions {
            done = try call("wh_apply", Py.dict("project", project, "action", action))
            try SelfTest.merge(project, done)
        }
        good = Py.truthy(done.get("ok"))
        if good {
            let accounting: Any? = try Py.map(done.get("results")).get("accounting")
            good = try SelfTest.counts(done, "totals", "on_pallets", 48) && !Py.truthy(accounting)
        }
        step("consolidation confirmed, every box accounted for", good, SelfTest.error(done))

        st = try runJob(project, "load_plan", PyDict())
        var waiting = PyDict()
        if Args.isMap(project.get("load")) {
            let pending: Any? = try Py.map(project.get("load")).get("pending")
            if Py.truthy(pending) {
                waiting = try Py.map(pending)
            }
        }
        good = Args.isText(st.get("state"), "done") && Args.isMap(waiting.get("plan"))
        if good {
            good = Py.truthy(try Py.map(waiting.get("plan")).get("valid"))
        }
        step("pallet loading plan made in the background", good, Py.or(st.get("error"), waiting.get("statement")))
        done = try call("wh_apply", Py.dict("project", project, "action", Py.dict("type", "load_decide", "decision", "approve")))
        try SelfTest.merge(project, done)
        var first: Any? = nil
        let approved: Any? = try Py.map(project.get("load")).get("plan")
        if Py.truthy(approved) {
            let loaded: Any? = try Py.map(approved).get("units")
            if Py.truthy(loaded) {
                for u in try Py.maps(loaded) {
                    if jEquals(1, u.get("step")) {
                        first = u.get("label")
                        break
                    }
                }
            }
        }
        done = try call("wh_apply", Py.dict("project", project, "action", Py.dict("type", "confirm_load", "label", first)))
        try SelfTest.merge(project, done)
        good = Py.truthy(done.get("ok"))
        if good {
            good = try SelfTest.counts(done, "totals", "pallets_loaded", 1)
        }
        step("plan approved and a pallet confirmed as loaded", good, SelfTest.error(done))

        let path: String = work + "/selftest-pallets.warehousecube"
        let whole = PyDict(project)
        whole.put("units", units)
        whole.put("plans", PyList())
        whole.put("remaining", PyList())
        let saved: PyDict = try call("project_save", Py.dict("project", whole, "path", path))
        let opened: PyDict = try call("project_open", Py.dict("path", path))
        var reopened: Bool = Py.truthy(saved.get("saved")) && Py.truthy(opened.get("ok"))
        if reopened {
            let stored: PyDict = try Py.map(opened.get("project"))
            let kept: Int = try Py.list(stored.get("pallets")).size()
            let had: Int = try Py.list(project.get("pallets")).size()
            reopened = kept == had
            if reopened {
                let record: PyDict = try Py.map(Py.map(stored.get("load")).get("plan"))
                reopened = Py.truthy(try Py.map(record.get("plan")).get("valid"))
            }
        }
        step("save and reopen a project with pallets", reopened, SelfTest.error(opened))
        let r: PyDict = try call("export_pallets_xlsx", Py.dict("project", project, "units", units))
        step("export_pallets_xlsx", try SelfTest.large(r), SelfTest.error(r))
    }

    private static func merge(_ project: PyDict, _ answer: PyDict) throws {
        if Py.truthy(answer.get("project")) {
            project.putAll(try Py.map(answer.get("project")))
        }
    }

    // PORT: `job` in Java.
    private func runJob(_ project: PyDict, _ kind: String, _ request: PyDict) throws -> PyDict {
        let started: PyDict = try call("wh_job_start", Py.dict("kind", kind, "project", project, "request", request))
        let st: PyDict = try finished(started)
        if Py.truthy(st.get("result")) {
            try SelfTest.merge(project, Py.map(st.get("result")))
        }
        return st
    }
}
