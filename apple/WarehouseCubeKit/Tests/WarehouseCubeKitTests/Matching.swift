import Foundation
import XCTest
@testable import WarehouseCubeKit

/**
 * Compares a document of this program with a recorded one of the reference, every number
 * exactly, leaving out only what differs from run to run: random identifiers are matched one to
 * one where they first appear (the same recorded identifier stands for the same identifier ever
 * after), time stamps and run times are skipped (the
 * seconds a search took, also where a sentence names them), the work folder is written `<WORK>`.
 */
final class Matching {
    private static let ID_TEXT: String = "(?<![0-9A-Za-z])(?:f|p|job|imp|con|c|lp|t)-[0-9a-f]{8,12}(?![0-9a-f])"
    private static let ID: JPattern = JPattern.compile(ID_TEXT)
    private static let ID_OR_DIGEST: JPattern = JPattern.compile(
            ID_TEXT + "|(?<![0-9a-f])(?:[0-9a-f]{40}|[0-9a-f]{16})(?![0-9a-f])")
    private static let TIME: JPattern = JPattern.compile("\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\d\\+00:00")
    private static let SECONDS: JPattern = JPattern.compile("\\(\\d+\\.\\d s")
    private static let FOUND_IN: JPattern = JPattern.compile("found in \\d+\\.\\d s")
    static let IGNORED: [String] = ["elapsed_s", "runtime_s"]

    let ids: JMap<String, String> = JMap<String, String>()
    /** This run's identifiers that already stand for a recorded one: two recorded identifiers never share one. */
    private let taken: JSet<String> = JSet<String>()
    private let digests: Bool
    private let work: String?

    /**
     * digests: match fingerprints as well (sessions whose freight has random identifiers)
     * work: the work folder of this run, or nil
     */
    init(_ digests: Bool, _ work: String?) {
        self.digests = digests
        self.work = work
    }

    // PORT: helper. Java's loop `while (m.find())` over the identifiers of a text: where each one
    // stands, in UTF-16 units. A text that is too short for one is not searched.
    private func found(_ units: [UInt16], _ text: String) -> [NSRange] {
        if units.count < 10 || !(digests || units.contains(45)) {        // '-'
            return []
        }
        let pattern: JPattern = digests ? Matching.ID_OR_DIGEST : Matching.ID
        let whole = NSRange(location: 0, length: units.count)
        return pattern.regex.matches(in: text, options: [], range: whole).map { $0.range }
    }

    private static func part(_ units: [UInt16], _ from: Int, _ to: Int) -> String {
        return String(decoding: units[from..<to], as: UTF16.self)
    }

    /** A recorded text with every identifier that has been matched replaced by this run's. */
    func translate(_ recorded: String) -> String {
        let units: [UInt16] = Array(recorded.utf16)
        var out: [UInt16] = []
        var from: Int = 0
        for r in found(units, recorded) {
            let end: Int = r.location + r.length
            if let mine = ids.get(Matching.part(units, r.location, end)) {
                out.append(contentsOf: units[from..<r.location])
                out.append(contentsOf: Array(mine.utf16))
                from = end
            }
        }
        if from == 0 {
            return recorded
        }
        out.append(contentsOf: units[from...])
        return String(decoding: out, as: UTF16.self)
    }

    private func learn(_ e: Any?, _ a: Any?) {
        let x: Any? = jValue(e)
        let y: Any? = jValue(a)
        if let em = x as? AnyJMap, let am = y as? AnyJMap {
            let ek: [AnyHashable] = em.anyKeys()
            let ak: [AnyHashable] = am.anyKeys()
            for i in 0..<Swift.min(ek.count, ak.count) {
                learnText(jStr(ek[i].base), jStr(ak[i].base))
                learn(em.anyGet(ek[i]), am.anyGet(ak[i]))
            }
        } else if let el = x as? AnyJList, let al = y as? AnyJList {
            for i in 0..<Swift.min(el.anyCount, al.anyCount) {
                learn(el.anyGet(i), al.anyGet(i))
            }
        } else if let es = x as? String, let s = y as? String {
            learnText(es, s)
        }
    }

    private func learnText(_ e: String, _ a: String) {
        if e == a {
            return
        }
        let theirs = JList<String>()
        let mine = JList<String>()
        let skeletonE: String = split(e, theirs)
        let skeletonA: String = split(a, mine)
        if theirs.isEmpty() || theirs.size() != mine.size() || skeletonE != skeletonA {
            return
        }
        for i in 0..<theirs.size() {
            // an identifier keeps its kind: "p-..." never stands for "f-..."
            let te: String = theirs.get(i)
            let ta: String = mine.get(i)
            let kindE: String = te.jContains("-") ? te.jSubstring(0, te.jIndexOf("-")) : ""
            let kindA: String = ta.jContains("-") ? ta.jSubstring(0, ta.jIndexOf("-")) : ""
            if kindE == kindA && te.jLength() == ta.jLength() && !ids.containsKey(te) && taken.add(ta) {
                ids.put(te, ta)
            }
        }
    }

    private func split(_ text: String, _ into: JList<String>) -> String {
        let units: [UInt16] = Array(text.utf16)
        var skeleton: [UInt16] = []
        var from: Int = 0
        for r in found(units, text) {
            let end: Int = r.location + r.length
            skeleton.append(contentsOf: units[from..<r.location])
            skeleton.append(0)
            into.add(Matching.part(units, r.location, end))
            from = end
        }
        skeleton.append(contentsOf: units[from...])
        return String(decoding: skeleton, as: UTF16.self)
    }

    // ------------------------------------------------------------------ comparing

    // PORT: helper. The reference was recorded on Windows: a text that is a path in the work folder
    // is written with this system's separators. (Every text with the work folder in it is such a path.)
    static func path(_ recorded: String) -> String {
        return recorded.jStartsWith("<WORK>") ? recorded.jReplace("\\", "/") : recorded
    }

    /** A document as it is compared: recorded identifiers translated, time stamps, seconds and the work folder neutral. */
    private func settle(_ v: Any?, _ recorded: Bool) -> Any? {
        let x: Any? = jValue(v)
        if let m = x as? AnyJMap {
            let out = PyDict()
            for k in m.anyKeys() {
                let name: String = jStr(k.base)
                let key: String = recorded ? translate(name) : name
                var value: Any? = settle(m.anyGet(k), recorded)
                if key == "result_statement" || key == "statement" || key == "message" {
                    if let s = value as? String {
                        let once: String = Matching.SECONDS.matcher(s).replaceAll("(T s")
                        value = Matching.FOUND_IN.matcher(once).replaceAll("found in T s")
                    }
                }
                out.put(key, value)
            }
            return out
        }
        if let l = x as? AnyJList {
            let out = PyList()
            for item in l.anyItems() {
                out.add(settle(item, recorded))
            }
            return out
        }
        if let s = x as? String {
            var t: String = s
            if recorded {
                t = Matching.path(translate(s))
            } else if let folder = work, s.jContains(folder) {
                t = s.jReplace(folder, "<WORK>")
            }
            // a text without the end of a time stamp has none
            return t.jContains("+00:00") ? Matching.TIME.matcher(t).replaceAll("<time>") : t
        }
        return x
    }

    // PORT: fails by throwing an `AssertionError`, as the Java does: the callers name the step.
    func same(_ expected: Any?, _ actual: Any?) throws {
        learn(expected, actual)
        let diffs: [String] = Golden.differences(settle(expected, true), settle(actual, false), 0.0,
                ignoring: Matching.IGNORED)
        if !diffs.isEmpty {
            throw AssertionError(String(diffs.count) + (diffs.count >= 40 ? "+" : "")
                    + " difference(s) from the reference:\n  " + diffs.joined(separator: "\n  "))
        }
    }
}
