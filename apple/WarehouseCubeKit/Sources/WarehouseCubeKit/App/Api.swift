import Foundation

/**
 * The one door between the interface and the backend: `call(method, params)`.
 *
 * The interface calls this object directly (no network), from any thread but the interface's own:
 * several calls may run at the same time, also while a job reports its progress.
 */
// PORT: `call` is not `synchronized` in Java, nor is it here: what calls share has locks of its own.
public final class Api: Backend {
    static let MAX_IMPORTS: Int = 4

    /**
     * The methods that exist only for the loader's phone beside the desktop program: the page that is
     * saved for a phone, and the card its camera measures by. The app is on the device itself and has a
     * scanner of its own, so these names are known but answer with `NOT_HERE`.
     */
    static let NOT_ON_THIS_DEVICE: JList<String> = JList<String>.of("phone_page", "measure_card")
    static let NOT_HERE: String = "This is not part of the app on this device."

    /** An imported file that is still open. */
    // PORT: not in the Java, where two calls for the same file at the same moment may get in each
    // other's way without harm; in Swift that could end the app, so they wait for each other.
    private final class OpenImport {
        let imp: Importer.Import
        let lock = NSLock()

        init(_ imp: Importer.Import) {
            self.imp = imp
        }
    }

    // PORT: a field and a method may have one name in Java; the methods keep theirs.
    private let isDesktop: Bool
    private let outputFolder: String?
    private let allJobs: Jobs = Jobs()
    private let imports: JMap<String, OpenImport> = JMap<String, OpenImport>()
    /** Guards `imports`. */
    private let lock = NSLock()

    /** Guards the three below: `volatile` in Java. */
    private let fields = NSLock()
    /** The window's dialogs; set by the screens of the app. */
    private var window: Desktop? = nil
    /** A project file given at the start. */
    private var startupProject: String? = nil
    /** The interface has unsaved changes (asked about on closing). */
    private var unsaved: Bool = false

    /** Java's `static { ... }`: done once, before the first `Api` is there. */
    private static let WIRED: Bool = {
        Api.wire()
        return true
    }()

    // PORT: a method of its own, so that a test can do it again after another one took the wires away.
    static func wire() {
        // opening a project and the pallet workbook ask the pallet arranging and pallet loading rules
        Storage.wire({ (project: PyDict) throws -> Void in
            _ = try Palletize.refresh(project)
        }, { (record: PyDict) throws -> Bool in
            return try LoadPlan.recheck(record)
        })
        Exports.wire({ (project: PyDict) throws -> PyDict in
            return try LoadPlan.results(project)
        })
    }

    /** A backend without a window: files are written to `outputDir` (nil: there is nowhere to save). */
    public init(_ desktop: Bool, _ outputDir: String?) {
        _ = Api.WIRED
        isDesktop = desktop
        if let dir = outputDir, !dir.isEmpty {
            outputFolder = Api.pathOrNil(dir)
        } else {
            outputFolder = nil
        }
    }

    public convenience init(_ desktop: Bool) {
        self.init(desktop, nil)
    }

    public func desktop() -> Bool {
        return isDesktop
    }

    public func setWindow(_ window: Desktop?) {
        fields.lock()
        defer { fields.unlock() }
        self.window = window
    }

    private func currentWindow() -> Desktop? {
        fields.lock()
        defer { fields.unlock() }
        return window
    }

    public func outputDir() -> String? {
        return outputFolder
    }

    public func jobs() -> Jobs {
        return allJobs
    }

    public func setStartupProject(_ path: String?) {
        fields.lock()
        defer { fields.unlock() }
        startupProject = path
    }

    private func currentStartupProject() -> String? {
        fields.lock()
        defer { fields.unlock() }
        return startupProject
    }

    public func dirty() -> Bool {
        fields.lock()
        defer { fields.unlock() }
        return unsaved
    }

    public func setDirty(_ dirty: Bool) {
        fields.lock()
        defer { fields.unlock() }
        unsaved = dirty
    }

    // ------------------------------------------------------------------ entry point

    /** Run a method and answer with JSON text. Never throws. */
    public func call(_ method: String?, _ paramsJson: String?) -> String {
        var result: PyDict
        do {
            var params: Any? = nil
            if let text = paramsJson {
                if Values.strip(text).isEmpty {
                    params = PyDict()
                } else {
                    try Api.checkDepth(text)
                    params = try Json.loads(text)
                }
            }
            let p: PyDict = try Args.isMap(params) ? Py.map(params) : PyDict()
            result = try dispatch(method ?? "None", p)
        } catch let e as Planner.PlanError {
            result = Api.refusal(e.getMessage())
        } catch let e as Importer.ImportFailure {
            result = Api.refusal(e.getMessage())
        } catch let e as Storage.ProjectError {
            result = Api.refusal(e.getMessage())
        } catch let e as JException {
            log(method, e.description)
            result = Api.refusal(Api.badRequest(e) ? "The request could not be handled: " + Api.text(e) + "."
                    : "Something went wrong inside the application: " + Api.text(e))
        } catch {
            // PORT: not in the Java. An error of the system that nobody made a `JException` of; a call
            // runs on no `Py.Stoppable`, so `Py.Stopped` does not come here.
            let words: String = String(describing: error)
            log(method, words)
            result = Api.refusal("Something went wrong inside the application: " + words)
        }
        do {
            return try Json.dumps(result, Json.style().noNan())
        } catch {
            // `Json.NotRepresentable`, the only thing the writer throws; the text is written as it does
            return "{\"ok\": false, \"error\": \"The result contained a number that cannot be shown.\"}"
        }
    }

    /** Java's error of that name: only its name is ever seen. */
    final class StackOverflowError: JException {
    }

    /** Lists and records within each other deeper than this are not read. */
    private static let MAX_DEPTH: Int = 200

    // PORT: not in the Java, which ends a request nested too deeply with a StackOverflowError that
    // `call` catches; in Swift it would be the end of the app. The deepest request of the program
    // has a dozen levels. The answer is the one of the Java.
    private static func checkDepth(_ text: String) throws {
        var depth: Int = 0
        var inText: Bool = false
        var skip: Bool = false
        for c in text.utf8 {
            if skip {
                skip = false
            } else if inText {
                if c == 92 {                                 // '\\'
                    skip = true
                } else if c == 34 {                          // '"'
                    inText = false
                }
            } else if c == 34 {
                inText = true
            } else if c == 91 || c == 123 {                  // '[', '{'
                depth += 1
                if depth > MAX_DEPTH {
                    throw StackOverflowError()
                }
            } else if c == 93 || c == 125 {                  // ']', '}'
                depth -= 1
            }
        }
    }

    private static func refusal(_ message: String?) -> PyDict {
        let out = PyDict()
        out.put("ok", false)
        out.put("error", message)
        return out
    }

    /**
     * Is this failure one of a request that cannot be handled as it is (a part that is missing,
     * a value that cannot be read as what it should be), as opposed to a fault inside.
     */
    static func badRequest(_ e: Error) -> Bool {
        return e is Args.BadRequest || e is Values.Refused || e is IllegalArgumentException
                || e is Json.JsonError || e is Json.NotRepresentable || e is NoSuchElementException
                || e is NullPointerException
    }

    private static func text(_ e: JException) -> String {
        return e.getMessage() ?? String(describing: type(of: e))
    }

    private func dispatch(_ method: String, _ p: PyDict) throws -> PyDict {
        switch method {
        case "bootstrap": return try bootstrap()
        case "set_dirty": return setDirty(p)
        case "set_prefs": return try setPrefs(p)
        case "save_custom_truck": return try saveCustomTruck(p)
        case "delete_custom_truck": return try deleteCustomTruck(p)
        case "check_truck": return try checkTruck(p)
        case "import_open": return try importOpen(p)
        case "import_preview": return try importPreview(p)
        case "import_commit": return try importCommit(p)
        case "template": return try template(p)
        case "check_lines": return try checkLines(p)
        case "input_hash": return try inputHash(p)
        case "optimize_start": return try optimizeStart(p)
        case "job_status": return try jobStatus(p)
        case "job_cancel": return try jobCancel(p)
        case "plan_check": return try planCheck(p)
        case "plan_orientations": return try planOrientations(p)
        case "wh_state": return try whState(p)
        case "wh_apply": return try whApply(p)
        case "wh_import": return try whImport(p)
        case "wh_job_start": return try whJobStart(p)
        case "wh_airbags": return try whAirbags(p)
        case "export_pallets_xlsx": return try exportPalletsXlsx(p)
        case "print_pallets": return try printPallets(p)
        case "project_save": return try projectSave(p)
        case "project_open": return try projectOpen(p)
        case "project_open_bytes": return try projectOpenBytes(p)
        case "recent_remove": return try recentRemove(p)
        case "export_pdf": return try exportPdf(p)
        case "export_xlsx": return try exportXlsx(p)
        case "export_csv": return try exportCsv(p)
        case "export_png": return try exportPng(p)
        case "print_html": return try printHtml(p)
        default:
            if Api.NOT_ON_THIS_DEVICE.contains(method) {
                return Api.refusal(Api.NOT_HERE)
            }
            return Api.refusal("Unknown method '" + method + "'.")
        }
    }

    // PORT: the kind and the message of the fault; Swift has no stack to write.
    private func log(_ method: String?, _ stack: String) {
        do {
            let date = Date()
            let offset: Int = TimeZone.current.secondsFromGMT(for: date)
            let seconds: Int = jLong(date.timeIntervalSince1970.rounded(.down)) + offset
            let t: JLocalDateTime = try JLocalDateTime.fromEpochSecond(seconds)
            let day: String = jPad(t.year, 4) + "-" + jPad(t.month, 2) + "-" + jPad(t.day, 2)
            let time: String = jPad(t.hour, 2) + ":" + jPad(t.minute, 2) + ":" + jPad(t.second, 2)
            let entry: String = "\n--- " + day + "T" + time + " " + (method ?? "null") + "\n" + stack + "\n"
            let path: String = Api.child(try Storage.dataDir(), "errors.log")
            if !FileManager.default.fileExists(atPath: path) {
                _ = FileManager.default.createFile(atPath: path, contents: nil)
            }
            guard let file = FileHandle(forWritingAtPath: path) else {
                return
            }
            defer {
                try? file.close()
            }
            _ = try file.seekToEnd()
            try file.write(contentsOf: Data(jUtf8(entry)))
        } catch {
            // the log is a help, not a duty (nothing in here can be told to stop)
        }
    }

    public func shutdown() {
        allJobs.shutdown()
    }

    // --------------------------------------------------------------------- helpers

    static func safeName(_ name: Any?) -> String {
        return safeName(name, "export")
    }

    /** A name that can be a file name: no characters the system refuses, at most 80 long. */
    static func safeName(_ name: Any?, _ fallback: String) -> String {
        var s: String = Py.truthy(name) ? Py.str(name) : ""
        s = s.jReplaceAll("[<>:\"/\\\\|?*\\x00-\\x1f]+", " ")
        let u: [UInt16] = Array(s.utf16)
        var start: Int = 0
        var end: Int = u.count
        while start < end && (u[start] == 32 || u[start] == 46) {        // ' ', '.'
            start += 1
        }
        while end > start && (u[end - 1] == 32 || u[end - 1] == 46) {
            end -= 1
        }
        s = String(decoding: u[start..<end], as: UTF16.self)
        if s.unicodeScalars.count > 80 {
            var first = String.UnicodeScalarView()
            first.append(contentsOf: s.unicodeScalars.prefix(80))
            s = String(first)
        }
        return s.isEmpty ? fallback : s
    }

    /** The bytes of a file sent as base64 text, or as a data URL. */
    static func b64(_ data: Any?) throws -> [UInt8] {
        guard let given = jValue(data) as? String else {
            throw Planner.PlanError("The file could not be read.")
        }
        let s: [UInt8] = Array(given.utf8)
        var from: Int = 0
        if s.starts(with: Array("data:".utf8)) {
            guard let comma = s.firstIndex(of: 44) else {                // ','
                throw IndexOutOfBoundsException("list index out of range")
            }
            from = comma + 1
        }
        for i in from..<s.count {
            if s[i] > 127 {
                throw Planner.PlanError("The file could not be read.")
            }
        }
        var out: [UInt8] = []
        out.reserveCapacity((s.count - from) / 4 * 3 + 3)
        var quad: Int = 0
        var left: Int = 0
        var pads: Int = 0
        var complete: Bool = false
        var i: Int = from
        while i < s.count && !complete {
            let c: UInt8 = s[i]
            i += 1
            if c == 61 {                                                 // '='
                // padding that completes a group ends the data; padding anywhere else is passed over
                if quad >= 2 {
                    pads += 1
                    if quad + pads >= 4 {
                        complete = true
                    }
                }
                continue
            }
            let v: Int = sextet(c)
            if v < 0 {
                continue
            }
            pads = 0
            switch quad {
            case 0:
                quad = 1
                left = v
            case 1:
                quad = 2
                out.append(UInt8(truncatingIfNeeded: (left << 2) | (v >> 4)))
                left = v & 0x0f
            case 2:
                quad = 3
                out.append(UInt8(truncatingIfNeeded: (left << 4) | (v >> 2)))
                left = v & 0x03
            default:
                quad = 0
                out.append(UInt8(truncatingIfNeeded: (left << 6) | v))
                left = 0
            }
        }
        if !complete && quad != 0 {
            throw Planner.PlanError("The file could not be read.")
        }
        return out
    }

    /** The six bits a character of base64 stands for; -1 for any other character. */
    private static func sextet(_ c: UInt8) -> Int {
        let n: Int = Int(c)
        if n >= 65 && n <= 90 {                                          // 'A' to 'Z'
            return n - 65
        }
        if n >= 97 && n <= 122 {                                         // 'a' to 'z'
            return n - 97 + 26
        }
        if n >= 48 && n <= 57 {                                          // '0' to '9'
            return n - 48 + 52
        }
        if n == 43 {                                                     // '+'
            return 62
        }
        return n == 47 ? 63 : -1                                         // '/'
    }

    private static let SLASH: UInt8 = 47                                 // '/'

    // PORT: helper. Java's `Path.of(text).toString()`; nil where Java throws an InvalidPathException.
    // (The same as the private one of `Storage`, like the next three.)
    private static func pathOrNil(_ text: String) -> String? {
        var out: [UInt8] = []
        for c in text.utf8 {
            if c == 0 {
                return nil
            }
            if c == SLASH && out.last == SLASH {
                continue
            }
            out.append(c)
        }
        if out.count > 1 && out.last == SLASH {
            out.removeLast()
        }
        return String(decoding: out, as: UTF8.self)
    }

    // PORT: helper. Java's `Path.of(text)`.
    private static func path(_ text: String) throws -> String {
        guard let p = pathOrNil(text) else {
            throw Storage.InvalidPathException("Nul character not allowed: " + text)
        }
        return p
    }

    // PORT: helper. Java's `folder.resolve(name)` for the name of a file.
    private static func child(_ folder: String, _ name: String) -> String {
        if folder.isEmpty {
            return name
        }
        return folder.utf8.last == SLASH ? folder + name : folder + "/" + name
    }

    // PORT: helper. Java's `path.getFileName()`: nil for the root.
    private static func fileName(_ path: String) -> String? {
        let u: [UInt8] = Array(path.utf8)
        guard let at = u.lastIndex(of: SLASH) else {
            return path
        }
        return u.count > 1 ? String(decoding: u[(at + 1)...], as: UTF8.self) : nil
    }

    // PORT: helper. Java's `path.resolveSibling(name)`.
    private static func sibling(_ path: String, _ name: String) -> String {
        let u: [UInt8] = Array(path.utf8)
        guard let at = u.lastIndex(of: SLASH) else {
            return name
        }
        return String(decoding: u[0...at], as: UTF8.self) + name
    }

    /** A path named in a request. */
    private static func pathOf(_ given: Any?) throws -> String {
        guard let text = jValue(given) as? String else {
            throw Args.BadRequest("argument should be a str or an os.PathLike object where __fspath__ returns a str, not '"
                    + Args.kind(given) + "'")
        }
        return try path(text)
    }

    private static let BAD_NAME: String = "The filename, directory name, or volume label syntax is incorrect"

    private static func notSaved(_ reason: String) -> Planner.PlanError {
        return Planner.PlanError("The file could not be saved: " + reason + ". Check that it is not open in "
                + "another program and that you may write to that folder.")
    }

    /** The reason of a failed write, in the system's words where it gave any. */
    private static func reason(_ e: IOException) -> String {
        if let f = e as? Storage.FileSystemException {
            if let given = f.reason, !given.isEmpty {
                var r: String = given.jStrip()
                while r.jEndsWith(".") {
                    r = r.jSubstring(0, r.jLength() - 1)
                }
                return r
            }
            if f.isAccessDenied {
                // refused while the finished file was moved into place, or before anything was written
                return f.otherFile != nil ? "Access is denied" : "Permission denied"
            }
            if f.isNoSuchFile {
                return "The system cannot find the path specified"
            }
            if f.isFileAlreadyExists {
                return "Cannot create a file when that file already exists"
            }
        }
        return e.getMessage() ?? e.description
    }

    /** The system's dialog for a file to save to or to open; nil when the user chose nothing. */
    private func dialog(_ w: Desktop, _ kind: String, _ filename: String, _ types: JList<String>) -> String? {
        let chosen: String? = kind == "SAVE" ? w.saveDialog(filename, types) : w.openDialog(types)
        guard let path = chosen, !path.isEmpty else {
            return nil
        }
        return path
    }

    /** Write `data` where the user chooses (or to `path`). */
    private func save(_ data: [UInt8], _ name: Any?, _ kind: String, _ ending: String, _ path: Any?) throws -> PyDict {
        let filename: String = Api.safeName(name) + ending
        var target: String
        if Py.truthy(path) {
            do {
                target = try Api.pathOf(path)
            } catch is Storage.InvalidPathException {
                throw Api.notSaved(Api.BAD_NAME)
            }
        } else if isDesktop, let w = currentWindow() {
            let types: JList<String> = JList<String>.of(kind + " (*" + ending + ")", "All files (*.*)")
            guard let chosen = dialog(w, "SAVE", filename, types) else {
                let out = PyDict()
                out.put("ok", true)
                out.put("cancelled", true)
                return out
            }
            target = try Api.path(chosen)
            let last: String = Api.fileName(target) ?? ""
            if Api.suffix(last).jToLowerCase() != ending {
                target = Api.sibling(target, last + ending)
            }
        } else {
            guard let folder = outputFolder else {
                throw Planner.PlanError("There is nowhere to save the file.")
            }
            do {
                try FileManager.default.createDirectory(atPath: folder, withIntermediateDirectories: true)
            } catch {
                throw UncheckedIOException(String(describing: error), error)
            }
            target = Api.child(folder, filename)
        }
        do {
            try Storage.writeAtomic(target, data)
        } catch is Storage.InvalidPathException {
            throw Api.notSaved(Api.BAD_NAME)
        } catch let e as IOException {
            throw Api.notSaved(Api.reason(e))
        }
        let out = PyDict()
        out.put("ok", true)
        out.put("saved", target)
        if !isDesktop {
            out.put("download", "/api/file/" + (Api.fileName(target) ?? "null"))
        }
        return out
    }

    /** The ending of a file name, with its dot ("" when it has none; a leading dot is no ending). */
    static func suffix(_ name: String) -> String {
        let dot: Int = name.jLastIndexOf(UInt16(46))                     // '.'
        return dot > 0 && dot < name.jLength() - 1 ? name.jSubstring(dot) : ""
    }

    /** A file name without its ending. */
    static func stem(_ name: String) -> String {
        let dot: Int = name.jLastIndexOf(UInt16(46))
        return dot > 0 && dot < name.jLength() - 1 ? name.jSubstring(0, dot) : name
    }

    private static func ok() -> PyDict {
        let out = PyDict()
        out.put("ok", true)
        return out
    }

    // ------------------------------------------------------------------- bootstrap

    private func bootstrap() throws -> PyDict {
        let out: PyDict = Api.ok()
        out.put("app_version", Storage.APP_VERSION)
        out.put("engine_version", Engine.ENGINE_VERSION)
        out.put("desktop", isDesktop)
        out.put("presets", try Storage.presets())
        out.put("custom_trucks", try Storage.getCustomTrucks())
        out.put("freight_types", Presets.FREIGHT_TYPES)
        out.put("structure_kinds", Planner.STRUCTURE_KINDS)
        out.put("modes", Planner.SEARCH_MODES)
        out.put("objectives", Planner.OBJECTIVES)
        out.put("import_fields", Importer.FIELDS)
        out.put("length_units", Storage.LENGTH_UNITS)
        out.put("weight_units", Storage.WEIGHT_UNITS)
        out.put("unplaced_reasons", Planner.UNPLACED_REASONS)
        out.put("default_settings", Planner.DEFAULT_SETTINGS)
        let limits = PyDict()
        limits.put("max_units", Planner.MAX_UNITS)
        limits.put("max_import_rows", Importer.MAX_ROWS)
        limits.put("max_time_limit_s", Planner.MAX_TIME_LIMIT_S)
        out.put("limits", limits)
        out.put("stack_modes", Warehouse.STACK_MODES)
        out.put("consolidation_strategies", Warehouse.STRATEGIES)
        out.put("pallet_settings", Warehouse.PALLET_SETTINGS)
        out.put("exception_reasons", Warehouse.EXCEPTIONS)
        out.put("prefs", try Storage.getPrefs())
        out.put("recent", try Storage.getRecent())
        out.put("startup_project", currentStartupProject())
        return out
    }

    private func setDirty(_ p: PyDict) -> PyDict {
        setDirty(Py.truthy(p.get("dirty")))
        return Api.ok()
    }

    private func setPrefs(_ p: PyDict) throws -> PyDict {
        let out: PyDict = Api.ok()
        out.put("prefs", try Storage.setPrefs(Args.recordOrEmpty(p.get("prefs"), "items")))
        return out
    }

    private func saveCustomTruck(_ p: PyDict) throws -> PyDict {
        let label: Any? = p.get("label")
        if Py.truthy(label) && !(label is String) {
            throw Args.WrongKind(label, "strip")
        }
        let truck: Any? = p.get("truck")
        if Py.truthy(truck) && !Args.isMap(truck) {
            // PORT: Java casts the label to text here. A label that is no text gets this far only when it
            // counts as nothing (0, false, an empty list), and the cast fails.
            if let name = label as? String {
                if !Values.strip(name).isEmpty {
                    throw Args.WrongKind(truck, "items")
                }
            } else if label != nil {
                throw ClassCastException("the label is not text")
            }
        }
        let given: PyDict = try Args.isMap(truck) ? Py.map(truck) : PyDict()
        let out: PyDict = Api.ok()
        out.put("custom_trucks", try Storage.saveCustomTruck(label, given, p.get("key")))
        return out
    }

    private func deleteCustomTruck(_ p: PyDict) throws -> PyDict {
        let out: PyDict = Api.ok()
        out.put("custom_trucks", try Storage.deleteCustomTruck(Py.str(p.get("key"))))
        return out
    }

    private func checkTruck(_ p: PyDict) throws -> PyDict {
        let truck: PyDict = try Planner.normalizeTruck(Args.recordOrEmpty(p.get("truck"), "items"))
        let problems: PyList = try Planner.truckProblems(truck)
        var usable: Double? = nil
        if problems.isEmpty() {
            usable = Py.round(try Planner.effectiveTruck(truck).usableVolume() / 1e6, 4)
        }
        let out: PyDict = Api.ok()
        out.put("problems", problems)
        out.put("usable_volume_m3", usable)
        out.put("truck", truck)
        return out
    }

    // ---------------------------------------------------------------------- import

    private func imported(_ token: Any?) throws -> OpenImport {
        lock.lock()
        defer { lock.unlock() }
        guard let imp = imports.get(Py.str(token)) else {
            throw Importer.ImportFailure("That file is no longer open. Choose the file again.")
        }
        return imp
    }

    private func importOpen(_ p: PyDict) throws -> PyDict {
        let filename: String = Py.truthy(p.get("filename")) ? Py.str(p.get("filename")) : ""
        let data: Any? = p.get("data_b64")
        let bytes: [UInt8] = try Api.b64(Py.truthy(data) ? data : "")
        let imp: Importer.Import = try Importer.Import(filename, bytes)
        let opened = OpenImport(imp)
        remember(opened)
        opened.lock.lock()
        defer { opened.lock.unlock() }
        return try Importer.publicResult(imp.analyse())
    }

    // PORT: the `synchronized` block of `importOpen` in Java.
    private func remember(_ opened: OpenImport) {
        lock.lock()
        defer { lock.unlock() }
        imports.put(opened.imp.token, opened)
        let tokens: [String] = imports.keySet()
        for old in tokens.prefix(Swift.max(0, tokens.count - Api.MAX_IMPORTS)) {
            imports.remove(old)
        }
    }

    private func importPreview(_ p: PyDict) throws -> PyDict {
        let opened: OpenImport = try imported(p.get("token"))
        opened.lock.lock()
        defer { opened.lock.unlock() }
        try opened.imp.apply(p)
        return try Importer.publicResult(opened.imp.analyse())
    }

    private func importCommit(_ p: PyDict) throws -> PyDict {
        let opened: OpenImport = try imported(p.get("token"))
        opened.lock.lock()
        defer { opened.lock.unlock() }
        try opened.imp.apply(p)
        return try opened.imp.commit(Py.truthy(p.get("skip_invalid")))
    }

    private func template(_ p: PyDict) throws -> PyDict {
        let units: String = Args.isText(p.get("units"), "metric") ? "metric" : "imperial"
        if Args.isText(p.get("format"), "csv") {
            return try save(Importer.templateCsv(units), "WarehouseCube-Excel-Template", "CSV file", ".csv", nil)
        }
        return try save(Importer.templateXlsx(units), "WarehouseCube-Excel-Template", "Excel workbook", ".xlsx", nil)
    }

    // --------------------------------------------------------------------- freight

    private func checkLines(_ p: PyDict) throws -> PyDict {
        let lines = PyList()
        for line in try Args.each(p.get("lines")) {
            lines.add(try Planner.normalizeLine(Args.record(line, "items")))
        }
        let problems = PyList()
        for line in try Py.maps(lines) {
            problems.addAll(try Planner.lineProblems(line))
        }
        let seen = JSet<Planner.DuplicateKey>()
        for line in try Py.maps(lines) {
            let key: Planner.DuplicateKey = try Planner.duplicateKey(line)
            if Py.truthy(line.get("sku")) && seen.contains(key) {
                let problem = PyDict()
                problem.put("line_id", line.get("id"))
                problem.put("field", "sku")
                problem.put("severity", "warning")
                problem.put("message", "Duplicate record: same SKU, order and destination as another record.")
                problems.add(problem)
            }
            seen.add(key)
        }
        let out: PyDict = Api.ok()
        out.put("problems", problems)
        out.put("summary", try Planner.linesSummary(lines))
        out.put("lines", lines)
        return out
    }

    private func inputHash(_ p: PyDict) throws -> PyDict {
        let given: PyList
        if p.get("trucks") != nil {
            given = try Args.iterate(p.get("trucks"))
        } else {
            given = PyList()
            given.add(Py.or(p.get("truck"), PyDict()))
        }
        let settings: PyDict = try Planner.normalizeSettings(Args.record(p.get("settings"), "items"))
        var trucks = PyList()
        for t in given {
            trucks.add(try Planner.normalizeTruck(Args.record(t, "items")))
        }
        if Args.isText(settings.get("planning"), "single") && trucks.size() > 1 {
            trucks = trucks.subList(0, 1)
        }
        let lines = PyList()
        for line in try Args.each(p.get("lines")) {
            lines.add(try Planner.normalizeLine(Args.record(line, "items")))
        }
        let out: PyDict = Api.ok()
        out.put("hash", try Planner.inputHash(trucks, lines, settings))
        return out
    }

    // ---------------------------------------------------------------- optimization

    private func optimizeStart(_ p: PyDict) throws -> PyDict {
        let out: PyDict = Api.ok()
        out.put("job_id", try allJobs.start(p).id)
        return out
    }

    private func jobStatus(_ p: PyDict) throws -> PyDict {
        return try allJobs.get(Py.str(p.get("job_id"))).status()
    }

    private func jobCancel(_ p: PyDict) throws -> PyDict {
        let job: Jobs.Job = try allJobs.get(Py.str(p.get("job_id")))
        try job.cancel()
        return try job.status()
    }

    private func planCheck(_ p: PyDict) throws -> PyDict {
        let out: PyDict = Api.ok()
        out.put("plan", try Planner.checkPlan(Args.recordOrEmpty(p.get("plan"), "get")))
        return out
    }

    private func planOrientations(_ p: PyDict) throws -> PyDict {
        let given: Any? = p.containsKey("line") ? p.get("line") : -1
        let line: Any = try Values.toInt(given)
        let index: Int
        if let big = line as? JBigInt {
            index = big.text.hasPrefix("-") ? -1 : Int.max
        } else {
            index = try Py.i(line)
        }
        let out: PyDict = Api.ok()
        out.put("orientations", try Planner.orientations(Args.recordOrEmpty(p.get("plan"), "get"), index))
        return out
    }

    // --------------------------------------------- packing status, pallets, pallet loading

    private static let WH_KEYS: JList<String> = JList<String>.of("lines", "pallets", "pallet_settings", "consolidations", "load")

    /**
     * The warehouse part of the project after a change, with everything the interface shows
     * about it worked out here (so the rules live in one place).
     */
    private static func whAnswer(_ project: PyDict, _ message: String?) throws -> PyDict {
        _ = try Palletize.refresh(project)
        let views: PyList = try Warehouse.views(project)
        let pallets: JList<PyDict> = try Py.maps(project.get("pallets"))
        for i in 0..<Swift.min(views.size(), pallets.size()) {
            let v: PyDict = try Py.map(views.get(i))
            v.put("capacity", try Palletize.stackCapacity(project, pallets.get(i), v))
            v.put("eligible", try Palletize.eligible(project, pallets.get(i)))
        }
        let out: PyDict = ok()
        let part = PyDict()
        for k in WH_KEYS {
            part.put(k, try Args.required(project, k))
        }
        out.put("project", part)
        out.put("views", views)
        out.put("totals", try Warehouse.totals(project))
        out.put("orders", try Warehouse.orderRows(project))
        out.put("review", try LoadPlan.review(project))
        out.put("results", try LoadPlan.results(project))
        if let m = message, !m.isEmpty {
            out.put("message", m)
        }
        return out
    }

    /** Every action on the pallets: the warehouse's own, the pallet arranging ones and the pallet loading ones. */
    private static func actions() -> JMap<String, Warehouse.Action> {
        let all = JMap<String, Warehouse.Action>(Palletize.ACTIONS)
        all.putAll(LoadPlan.ACTIONS)
        all.putAll(HandAdd.ACTIONS)         // PORT: only in the Swift app
        return all
    }

    private func whState(_ p: PyDict) throws -> PyDict {
        return try Api.whAnswer(Warehouse.prepare(Args.project(p.get("project"))), nil)
    }

    private func whApply(_ p: PyDict) throws -> PyDict {
        let action: Any? = p.get("action")
        if Py.truthy(action) && !Args.isMap(action) {
            throw Args.WrongKind(action, "get")
        }
        let done: Warehouse.Result = try Warehouse.apply(Args.project(p.get("project")),
                Args.recordOrEmpty(action, "get"), Api.actions())
        return try Api.whAnswer(done.project, done.message)
    }

    private func whImport(_ p: PyDict) throws -> PyDict {
        let lines = PyList()
        for line in try Args.each(p.get("lines")) {
            lines.add(try Args.mustBeRecord(line, "get"))
        }
        let pallets = PyList()
        for pallet in try Args.each(p.get("pallets")) {
            pallets.add(try Args.mustBeRecord(pallet, "get"))
        }
        let mode: String = Py.truthy(p.get("mode")) ? Py.str(p.get("mode")) : "replace"
        let done: Warehouse.Result = try Warehouse.mergeImport(Args.project(p.get("project")), lines, pallets, mode)
        return try Api.whAnswer(done.project, done.message)
    }

    private func whJobStart(_ p: PyDict) throws -> PyDict {
        let kind: Any? = p.get("kind")
        if !Args.isText(kind, "load_plan") && !Args.isText(kind, "consolidate") {
            throw Planner.PlanError("That kind of job is not known.")
        }
        let request = PyDict()
        request.put("kind", kind)
        request.put("project", Py.or(p.get("project"), PyDict()))
        request.put("request", Py.or(p.get("request"), PyDict()))
        let out: PyDict = Api.ok()
        out.put("job_id", try allJobs.start(request).id)
        return out
    }

    /**
     * The airbags of a pallet loading plan of the project: the empty floor inside the load
     * that is wide enough for airbags, the bags that fill it, and how much space they take up.
     * `which` is "pending" (the new plan that waits for a decision) or "approved"; without
     * it the plan the Load Planner shows first: the pending one, else the approved one.
     * `min_gap_cm` and `max_gap_cm` are optional. Nothing is changed or stored.
     */
    private func whAirbags(_ p: PyDict) throws -> PyDict {
        let project: PyDict = try Args.project(p.get("project"))
        let load: PyDict = try Args.recordOrEmpty(project.get("load"), "get")
        let which: Any? = p.get("which")
        let wantsPending: Bool = Args.isText(which, "pending")
        let wantsApproved: Bool = Args.isText(which, "approved")
        if which != nil && !wantsPending && !wantsApproved {
            throw Planner.PlanError("That plan is not known: ask for the pending or the approved plan.")
        }
        let pending: PyDict? = try Args.record(load.get("pending"), "get")
        let approved: PyDict? = try Args.record(load.get("plan"), "get")
        let chosen: PyDict? = wantsPending ? pending : (wantsApproved ? approved : (pending ?? approved))
        guard let record = chosen else {
            throw Planner.PlanError(which == nil ? "There is no pallet loading plan yet. Plan the load first."
                    : "There is no " + jStr(which) + " pallet loading plan.")
        }
        let options = PyDict()
        for k in JList<String>.of("min_gap_cm", "max_gap_cm") {
            if p.get(k) != nil {
                options.put(k, p.get(k))
            }
        }
        let airbags: PyDict
        do {
            airbags = try Airbags.of(record, nil, options)
        } catch let e as IllegalArgumentException {
            throw Planner.PlanError(e.getMessage())
        }
        let out: PyDict = Api.ok()
        out.put("plan_id", record.get("id"))
        out.put("which", record === pending ? "pending" : "approved")
        out.put("airbags", airbags)
        return out
    }

    // PORT: `phonePage` and `measureCard` of the Java are left out: see `NOT_ON_THIS_DEVICE`.

    /** The project of a request about pallets: prepared, with the estimate of every pallet up to date. */
    private static func refreshed(_ p: PyDict) throws -> PyDict {
        let project: PyDict = try Warehouse.prepare(Args.project(p.get("project")))
        _ = try Palletize.refresh(project)
        return project
    }

    private func exportPalletsXlsx(_ p: PyDict) throws -> PyDict {
        let project: PyDict = try Api.refreshed(p)
        let data: [UInt8] = try Exports.palletsXlsxBytes(project, Args.record(p.get("units"), "get"))
        let name: String = Py.truthy(project.get("name")) ? Py.str(project.get("name")) : "Load"
        return try save(data, name + " - pallets and loading", "Excel workbook", ".xlsx", nil)
    }

    /**
     * A printable page: `what` is "labels" (pallet labels, optionally only `labels`),
     * "loading" (the pallet loading steps) or "transfers" (a consolidation's transfer list).
     */
    private func printPallets(_ p: PyDict) throws -> PyDict {
        let project: PyDict = try Api.refreshed(p)
        let what: String = Py.truthy(p.get("what")) ? Py.str(p.get("what")) : "labels"
        let out: PyDict = Api.ok()
        out.put("html", try Exports.palletsHtml(project, what, Args.record(p.get("units"), "get"),
                p.get("labels"), p.get("id")))
        return out
    }

    // ----------------------------------------------------------------------- files

    private func projectSave(_ p: PyDict) throws -> PyDict {
        let project: PyDict = try Args.spread(p.get("project"))
        let data: [UInt8] = try Storage.projectBytes(project)
        let name: Any? = Py.or(project.get("name"), "Untitled load")
        let out: PyDict = try save(data, name, "WarehouseCube project", Storage.PROJECT_EXTENSION, p.get("path"))
        if Py.truthy(out.get("saved")) {
            let saved: String = try Py.s(out.get("saved"))
            let shown: String = Py.truthy(project.get("name")) ? Py.str(project.get("name"))
                    : Api.stem(Api.fileName(saved) ?? "")
            out.put("recent", try Storage.addRecent(saved, shown))
        }
        return out
    }

    private func opened(_ data: [UInt8], _ path: String?) throws -> PyDict {
        let cleaned: Storage.Cleaned = try Storage.loadProjectBytes(data)
        let out: PyDict = Api.ok()
        out.put("project", cleaned.project)
        out.put("path", path)
        out.put("notices", cleaned.notices)
        if let file = path, !file.isEmpty {
            out.put("recent", try Storage.addRecent(file, cleaned.project.get("name")))
        } else {
            out.put("recent", try Storage.getRecent())
        }
        return out
    }

    // PORT: helper. Java's `Files.size(file)`; a folder is refused here, where Java refuses to read it.
    private static func fileSize(_ file: String) throws -> Int {
        let real: String = Storage.resolved(file)
        do {
            let about: [FileAttributeKey: Any] = try FileManager.default.attributesOfItem(atPath: real)
            var folder: ObjCBool = false
            if FileManager.default.fileExists(atPath: real, isDirectory: &folder) && folder.boolValue {
                throw IOException(file + ": Is a directory")
            }
            // the kind of number differs between the systems
            let size: Any? = about[.size]
            if let n = size as? Int {
                return n
            }
            if let n = size as? UInt64 {
                return Int(clamping: n)
            }
            return (size as? NSNumber)?.intValue ?? 0
        } catch let e as IOException {
            throw e
        } catch {
            throw IOException(file, error)
        }
    }

    private func projectOpen(_ p: PyDict) throws -> PyDict {
        var path: Any? = p.get("path")
        if !Py.truthy(path) {
            guard isDesktop, let w = currentWindow() else {
                throw Storage.ProjectError("Choose a project file to open.")
            }
            let types: JList<String> = JList<String>.of("WarehouseCube project (*" + Storage.PROJECT_EXTENSION + ")",
                    "All files (*.*)")
            guard let chosen = dialog(w, "OPEN", "", types) else {
                let out: PyDict = Api.ok()
                out.put("cancelled", true)
                return out
            }
            path = chosen
        }
        var data: [UInt8] = []
        var file: String = ""
        var tooLarge: Bool = false
        do {
            file = try Api.pathOf(path)
            tooLarge = try Api.fileSize(file) > Storage.MAX_PROJECT_BYTES
            data = try tooLarge ? [] : jReadBytes(file)
        } catch let e as JException where e is IOException || e is UncheckedIOException || e is Storage.InvalidPathException {
            _ = try Storage.removeRecent(Py.str(path))
            throw Storage.ProjectError("The project file could not be found or read. It may have been moved or "
                    + "deleted.")
        }
        if tooLarge {
            throw Storage.ProjectError("The project file is too large.")
        }
        return try opened(data, Storage.resolved(file))
    }

    private func projectOpenBytes(_ p: PyDict) throws -> PyDict {
        let data: Any? = p.get("data_b64")
        return try opened(Api.b64(Py.truthy(data) ? data : ""), nil)
    }

    private func recentRemove(_ p: PyDict) throws -> PyDict {
        let out: PyDict = Api.ok()
        out.put("recent", try Storage.removeRecent(Py.str(p.get("path"))))
        return out
    }

    /** The project of a report: cleaned and with every plan checked again, whatever the interface sent. */
    private func reportProject(_ p: PyDict) throws -> PyDict {
        let raw = PyDict(try Args.spread(p.get("project")))
        raw.put("format", Storage.PROJECT_FORMAT)
        raw.put("version", Storage.PROJECT_VERSION)
        return try Storage.cleanProject(raw, true).project
    }

    private func exportPdf(_ p: PyDict) throws -> PyDict {
        let project: PyDict = try reportProject(p)
        let data: [UInt8] = try Exports.pdfBytes(project, p.get("plan_ids"), Args.record(p.get("units"), "get"),
                Args.record(p.get("images"), "get"))
        return try save(data, Py.str(project.get("name")) + " - loading report", "PDF document", ".pdf", nil)
    }

    private func exportXlsx(_ p: PyDict) throws -> PyDict {
        let project: PyDict = try reportProject(p)
        let data: [UInt8] = try Exports.xlsxBytes(project, p.get("plan_ids"), Args.record(p.get("units"), "get"))
        return try save(data, Py.str(project.get("name")) + " - loading report", "Excel workbook", ".xlsx", nil)
    }

    private func exportCsv(_ p: PyDict) throws -> PyDict {
        let project: PyDict = try reportProject(p)
        let data: [UInt8] = try Exports.csvBytes(project, p.get("plan_ids"), Args.record(p.get("units"), "get"))
        return try save(data, Py.str(project.get("name")) + " - freight assignment", "CSV file", ".csv", nil)
    }

    private func exportPng(_ p: PyDict) throws -> PyDict {
        let image: Any? = p.get("image")
        let data: [UInt8] = try Api.b64(Py.truthy(image) ? image : "")
        let magic: [UInt8] = [0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]
        if data.count < 8 || !data.starts(with: magic) {
            throw Planner.PlanError("The picture of the trailer could not be made.")
        }
        return try save(data, Py.or(p.get("suggested_name"), "trailer"), "PNG image", ".png", nil)
    }

    private func printHtml(_ p: PyDict) throws -> PyDict {
        let project: PyDict = try reportProject(p)
        let out: PyDict = Api.ok()
        out.put("html", try Exports.printHtml(project, p.get("plan_ids"), Args.record(p.get("units"), "get"),
                Args.record(p.get("images"), "get")))
        return out
    }
}
