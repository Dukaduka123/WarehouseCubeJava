import Foundation
import XCTest
@testable import WarehouseCubeKit

/**
 * Replays a recorded session of the reference application against an `Api` and compares
 * every answer, every number exactly.
 *
 * What differs from run to run is not compared literally: random identifiers are matched one
 * to one where they first appear (the same recorded identifier must stand for the same
 * identifier ever after), time stamps and run times are left out, and the session's work
 * folder is written `<WORK>` on both sides. In sessions whose freight gets random
 * identifiers from an import, fingerprints that cover those identifiers are matched the same
 * way; everywhere else they must be equal.
 *
 * Where the reference answered with a fault it does not explain itself ("The request could
 * not be handled: ..." with the interpreter's own words, "Something went wrong inside the
 * application: ..."), the kind of answer must be the same; the words behind it are compared and,
 * where they differ, counted in `wordings`, not failed.
 */
// PORT: the sessions were recorded on Windows. Paths in the work folder are written with this
// system's separators on their way in and in the comparison (`Matching.path`); two more things that
// only Windows does are in `real` and in `SYSTEM_WORDS`.
final class ApiReplay {
    static let REQUEST: String = "The request could not be handled: "
    static let STOPPED: String = "The optimization stopped because of an internal error: "
    static let INTERNAL: String = "Something went wrong inside the application: "
    /** Answers whose words behind a fault differ from the reference's: "session step method: expected | actual". */
    static let wordings: JList<String> = JList<String>()
    static let STATUS_KEYS: [String] = ["ok", "job_id", "state", "progress", "stage", "elapsed_s", "best", "error", "result"]

    // PORT: not in the Java. A folder in the place of the file: Windows says that access is denied, the
    // other systems say what is wrong. The words are the system's, the sentence around them is compared.
    private static let SYSTEM_WORDS: JMap<String, String> = {
        let after: String = ". Check that it is not open in another program and that you may write to that folder."
        let m = JMap<String, String>()
        m.put("The file could not be saved: Access is denied" + after, "The file could not be saved: Is a directory" + after)
        return m
    }()

    /** The dialogs of the window, answered by the session. */
    private final class Asked: Desktop {
        private let ask: (String, String, JList<String>) -> String?

        init(_ ask: @escaping (String, String, JList<String>) -> String?) {
            self.ask = ask
        }

        func saveDialog(_ filename: String, _ types: JList<String>) -> String? {
            return ask("SAVE", filename, types)
        }

        func openDialog(_ types: JList<String>) -> String? {
            return ask("OPEN", "", types)
        }
    }

    let doc: PyDict
    let work: String
    let api: Api
    let match: Matching
    let dialogAnswers: JList<PyDict> = JList<PyDict>()
    let dialogsAsked: PyList = PyList()
    let failures: JList<String> = JList<String>()
    var calls: Int = 0
    /** Steps that call a method that is not a part of the app on this device. */
    let skipped: JList<String> = JList<String>()

    static func load(_ name: String) throws -> PyDict {
        let packed: [UInt8] = try jReadBytes(Golden.url("app/" + name + ".json.gz").path)
        let bytes: [UInt8] = try JZip.gunzip(packed)
        return try Py.map(Json.loads(String(decoding: bytes, as: UTF8.self)))
    }

    convenience init(_ name: String) throws {
        try self.init(ApiReplay.load(name))
    }

    init(_ doc: PyDict) throws {
        self.doc = doc
        let folder: String = try StorageFixture.tempDir()
        work = folder
        try Storage.useDataDir(folder + "/data")
        ReportDescriptions.fixClock()
        let desktop: Bool = Py.truthy(doc.get("desktop"))
        api = Api(desktop, Py.truthy(doc.get("output")) ? folder + "/out" : nil)
        match = Matching(Py.truthy(doc.get("random_ids")), folder)
        Api.wire()
        if desktop {
            api.setWindow(Asked({ [unowned self] (kind: String, filename: String, types: JList<String>) -> String? in
                return self.asked(kind, filename, types)
            }))
        }
    }

    private func asked(_ kind: String, _ filename: String, _ types: JList<String>) -> String? {
        let scripted: PyDict? = dialogAnswers.isEmpty() ? nil : dialogAnswers.removeAt(0)
        let seen = PyDict()
        seen.put("kind", kind)
        seen.put("filename", filename)
        seen.put("types", types)
        let returns: Any? = scripted?.get("returns")
        seen.put("returns", returns)
        dialogsAsked.add(seen)
        guard let text = returns as? String else {
            return nil
        }
        return real(text)
    }

    func real(_ text: String) -> String {
        // PORT: "bad|name?" is no name of a file on Windows, but a good one elsewhere. What no system
        // takes is a name with the character 0.
        if !text.jStartsWith("<WORK>") {
            return text
        }
        return Matching.path(text).jReplace("|", "\u{0}").jReplace("<WORK>", work)
    }

    /** Replay every step; fails with the list of what differs. */
    func run() throws {
        defer {
            api.shutdown()
            StorageFixture.deleteTree(work)
        }
        let name: String = jStr(doc.get("name"))
        var n: Int = 0
        for step in try Py.maps(doc.get("steps")) {
            n += 1
            let method: String = step.containsKey("method") ? jStr(step.get("method")) : ""
            let place: String = name + " step " + String(n) + " " + jStr(step.get("op")) + " " + method
            if Api.NOT_ON_THIS_DEVICE.contains(method) {
                skipped.add(place)
                continue
            }
            do {
                try self.step(step, place)
            } catch let e as JException {
                failures.add(place + ": " + ApiReplay.brief(e.getMessage() ?? e.description))
                if failures.size() >= 40 {
                    break
                }
            }
        }
        print("session " + name + ": " + String(calls) + " calls compared, " + String(skipped.size()) + " steps skipped"
                + (skipped.isEmpty() ? "" : ": " + jJoin(", ", skipped)))
        if !failures.isEmpty() {
            XCTFail(String(failures.size()) + " step(s) of session " + name + " differ:\n" + jJoin("\n", failures))
        }
    }

    static func brief(_ s: String) -> String {
        return s.jLength() > 900 ? s.jSubstring(0, 900) + "..." : s
    }

    private func step(_ step: PyDict, _ place: String) throws {
        let op: String = try Py.s(step.get("op"))
        switch op {
        case "write":
            let file: String = real(try Py.s(step.get("path")))
            let folder: String = URL(fileURLWithPath: file).deletingLastPathComponent().path
            try StorageFixture.createFolders(folder)
            // identifiers inside a prepared file are this run's, as everywhere else
            let bytes: [UInt8] = try StorageFixture.b64(step.get("b64"))
            // PORT: Java reads the bytes as ISO 8859-1, one character a byte, and writes them so again
            let content = String(decoding: bytes.map { UInt16($0) }, as: UTF16.self)
            let mine: [UInt8] = match.translate(content).utf16.map { UInt8(truncatingIfNeeded: $0) }
            try jWriteBytes(file, mine)
        case "call":
            try callStep(step, place)
        case "wait":
            let jobId: String = match.translate(try Py.s(step.get("job_id")))
            let asked: String = try Json.dumps(Py.dict("job_id", jobId))
            var status: PyDict
            let end = Date(timeIntervalSinceNow: 900.0)
            while true {
                status = try Py.map(Json.loads(api.call("job_status", asked)))
                if !jEquals("running", status.get("state")) {
                    break
                }
                try ApiReplay.running(status)
                try CoreCases.assertTrueOrThrow(Date() < end, "the job did not finish")
                Thread.sleep(forTimeInterval: 0.02)
            }
            calls += 1
            try sameAnswer(step.get("answer"), status, place)
        default:
            throw IllegalStateException("unknown step " + op)
        }
    }

    private func callStep(_ step: PyDict, _ place: String) throws {
        dialogAnswers.clear()
        dialogsAsked.clear()
        if step.containsKey("dialogs") {
            dialogAnswers.addAll(try Py.maps(step.get("dialogs")))
        }
        let sent: String? = try step.containsKey("raw") ? Py.sN(step.get("raw")) : params(step.get("params"))
        let answer: Any? = try Json.loads(api.call(Py.sN(step.get("method")), sent))
        calls += 1
        try sameAnswer(step.get("answer"), answer, place)
        if step.containsKey("dialogs") {
            let diffs: [String] = Golden.differences(step.get("dialogs"), dialogsAsked, 0.0)
            try CoreCases.assertTrueOrThrow(diffs.isEmpty, "the dialogs differ:\n  " + diffs.joined(separator: "\n  "))
        } else {
            try CoreCases.assertTrueOrThrow(dialogsAsked.isEmpty(), "a file dialog was opened: " + jStr(dialogsAsked))
        }
        if step.containsKey("file") {
            try sameFile(Py.map(step.get("file")), Py.map(answer))
        }
    }

    /** What a status looks like while the job runs. */
    static func running(_ st: PyDict) throws {
        let shown: String = jStr(st)
        try CoreCases.assertTrueOrThrow(st.keySet() == STATUS_KEYS, "the keys of " + shown)
        try CoreCases.assertEqualsOrThrow(true, st.get("ok"), "ok")
        try CoreCases.assertTrueOrThrow(st.get("job_id") is String && st.get("stage") is String, shown)
        let progress: Any? = st.get("progress")
        let share: Double = try Py.isFloat(progress) ? Py.f(progress) : -1.0
        try CoreCases.assertTrueOrThrow(share >= 0.0 && share <= 1.0, "progress " + jStr(progress))
        try CoreCases.assertTrueOrThrow(Py.isFloat(st.get("elapsed_s")), "elapsed_s " + jStr(st.get("elapsed_s")))
        try CoreCases.assertTrueOrThrow(st.get("error") == nil && st.get("result") == nil, shown)
        if st.get("best") != nil {
            let best: PyDict = try Py.map(st.get("best"))
            let keys: [String] = ["truck", "cube_utilization", "loaded_units", "total_units"]
            try CoreCases.assertTrueOrThrow(best.keySet() == keys, "the keys of " + shown)
            let whole: Bool = Py.isInt(best.get("truck")) && Py.isInt(best.get("loaded_units")) && Py.isInt(best.get("total_units"))
            try CoreCases.assertTrueOrThrow(whole && Py.isFloat(best.get("cube_utilization")), shown)
        }
    }

    // ------------------------------------------------------------------ parameters

    // PORT: Java puts the work folder into the finished JSON text. Here it is put into the texts of the
    // document (`given`), where the separators can be changed too.
    private func params(_ recorded: Any?) throws -> String {
        let resolved: Any? = try given(recorded)
        return match.translate(try Json.dumps(resolved))
    }

    /** `{"$file_b64": path}` stands for the content of that file now. */
    private func given(_ v: Any?) throws -> Any? {
        let x: Any? = jValue(v)
        if let m = x as? PyDict {
            if m.size() == 1 && m.containsKey("$file_b64") {
                let file: String = real(try Py.s(m.get("$file_b64")))
                return StorageFixture.encoded(try jReadBytes(file))
            }
            let out = PyDict()
            for e in m.entrySet() {
                out.put(e.key, try given(e.value))
            }
            return out
        }
        if let l = x as? PyList {
            let out = PyList()
            for item in l {
                out.add(try given(item))
            }
            return out
        }
        if let s = x as? String {
            return real(s)
        }
        return x
    }

    private func sameAnswer(_ recorded: Any?, _ actual: Any?, _ place: String) throws {
        var expected: Any? = jValue(recorded)
        guard let e = expected as? PyDict, let text = e.get("error") as? String else {
            try match.same(expected, actual)
            return
        }
        if jEquals(false, e.get("ok")) && (text.hasPrefix(ApiReplay.REQUEST) || text.hasPrefix(ApiReplay.INTERNAL)) {
            let prefix: String = text.hasPrefix(ApiReplay.REQUEST) ? ApiReplay.REQUEST : ApiReplay.INTERNAL
            let a: PyDict = try Py.map(actual)
            let was: String = ApiReplay.brief(try Json.dumps(actual))
            try CoreCases.assertTrueOrThrow(a.keySet() == ["ok", "error"], "expected " + ApiReplay.brief(text) + " but was " + was)
            try CoreCases.assertEqualsOrThrow(false, a.get("ok"), "ok")
            let mine: String = jStr(a.get("error"))
            try CoreCases.assertTrueOrThrow(mine.hasPrefix(prefix),
                    "expected \"" + ApiReplay.brief(text) + "\" but was \"" + ApiReplay.brief(mine) + "\"")
            if match.translate(text) != mine {
                ApiReplay.wordings.add(place + ": " + text + " | " + mine)
            }
            return
        }
        if text.hasPrefix(ApiReplay.STOPPED), let a = jValue(actual) as? PyDict,
                let mine = a.get("error") as? String, mine.hasPrefix(ApiReplay.STOPPED) {
            // a job that failed without a message of its own: everything but the words behind the sentence
            if match.translate(text) != mine {
                ApiReplay.wordings.add(place + ": " + text + " | " + mine)
            }
            let left = PyDict(e)
            let right = PyDict(a)
            left.put("error", ApiReplay.STOPPED)
            right.put("error", ApiReplay.STOPPED)
            try match.same(left, right)
            return
        }
        if let here = ApiReplay.SYSTEM_WORDS.get(text) {
            let changed = PyDict(e)
            changed.put("error", here)
            expected = changed
        }
        try match.same(expected, actual)
    }

    private func sameFile(_ recorded: PyDict, _ answer: PyDict) throws {
        let was: String = ApiReplay.brief(try Json.dumps(answer))
        try CoreCases.assertTrueOrThrow(answer.get("saved") is String, "nothing was saved: " + was)
        let data: [UInt8] = try jReadBytes(Py.s(answer.get("saved")))
        let kind: String = try Py.s(recorded.get("kind"))
        switch kind {
        case "json":
            var ascii: Bool = true
            for b in data {
                ascii = ascii && b < 128
            }
            try CoreCases.assertEqualsOrThrow(recorded.get("ascii"), ascii, "only ASCII in the file")
            try match.same(recorded.get("doc"), Json.loads(String(decoding: data, as: UTF8.self)))
        case "text":
            let theirs = String(decoding: try StorageFixture.b64(recorded.get("b64")), as: UTF8.self)
            if let difference = StorageFixture.difference(jUtf8(match.translate(theirs)), data) {
                throw AssertionError(difference)
            }
        case "xlsx":
            try match.same(recorded.get("doc"), ReportDescriptions.workbook(data))
        case "pdf":
            try samePdf(recorded, data)
        default:
            if let difference = StorageFixture.difference(try StorageFixture.b64(recorded.get("b64")), data) {
                throw AssertionError(difference)
            }
        }
    }

    private func samePdf(_ recorded: PyDict, _ data: [UInt8]) throws {
        let mine: JList<PyDict> = try Py.maps(ReportDescriptions.pdf(data))
        let theirs: JList<PyDict> = try Py.maps(ReportDescriptions.pdf(StorageFixture.b64(recorded.get("b64"))))
        let pages: JList<PyDict> = try Py.maps(recorded.get("pages"))
        try CoreCases.assertEqualsOrThrow(try Py.i(recorded.get("page_count")), mine.size(), "pages")
        for i in 0..<mine.size() {
            let page: String = "page " + String(i + 1)
            let here: PyDict = mine.get(i)
            let there: PyDict = try pages.getChecked(i)
            let size: PyList = try Py.list(there.get("size"))
            let width: Double = try Py.f(size.getChecked(0))
            let height: Double = try Py.f(size.getChecked(1))
            try CoreCases.assertEqualsOrThrow(width, here.get("width"), "width of " + page)
            try CoreCases.assertEqualsOrThrow(height, here.get("height"), "height of " + page)
            try CoreCases.assertEqualsOrThrow(try Py.i(there.get("images")), here.get("images"), "pictures on " + page)
            let text: String = try Py.s(theirs.getChecked(i).get("text"))
            try CoreCases.assertEqualsOrThrow(match.translate(text), here.get("text"), "text of " + page)
        }
    }
}
