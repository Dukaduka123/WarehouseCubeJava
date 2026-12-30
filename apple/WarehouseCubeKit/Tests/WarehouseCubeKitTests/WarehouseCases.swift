import Foundation
import XCTest
@testable import WarehouseCubeKit

/**
 * What the warehouse reference tests share: the fixed clock, the test action that writes
 * straight into a project, the "fits" rules, and the summary of a project that is compared
 * after every step. The reference files were produced with exactly the same helpers.
 */
enum WarehouseCases {

    private static var ticks: Int = 0

    /** A clock that starts again for every case and moves one second with every reading. */
    static func resetClock() {
        ticks = 0
        Warehouse.clock = {
            WarehouseCases.ticks += 1
            let n: Int = WarehouseCases.ticks
            return "2026-01-31T" + jPad(10 + n / 3600, 2) + ":" + jPad(n / 60 % 60, 2) + ":" + jPad(n % 60, 2) + "+00:00"
        }
    }

    static func systemClock() {
        Warehouse.clock = { Warehouse.systemNow() }
    }

    static func digest(_ doc: Any?) throws -> String {
        let text: String = try Json.dumps(doc, Json.style().sortKeys())
        let hash: [UInt8] = jSha1(jUtf8(text))
        return jHexText(hash)
    }

    /** The result, the message of a refusal, or the fact that the request broke down. */
    // PORT: anything that is no `JException` (a search that was told to stop) passes through, so this is `throws`.
    static func outcome(_ fn: () throws -> Any?) throws -> PyDict {
        do {
            let value: Any? = try fn()
            return Py.dict("ok", value)
        } catch let e as Planner.PlanError {
            let kind: String = e is Warehouse.WarehouseError ? "WarehouseError" : "PlanError"
            return Py.dict("error", e.getMessage(), "kind", kind)
        } catch let e as JException {
            let name: String = String(describing: type(of: e))
            let message: String = e.getMessage() ?? "null"
            return Py.dict("crash", name + ": " + message)
        }
    }

    /** Compares an outcome with the reference; a breakdown only has to be one on both sides. */
    // PORT: Java's AssertionError is thrown here too (an `AssertionError` of `Util/Java.swift`), which ends the test.
    static func assertOutcome(_ `where`: String, _ expected: Any?, _ actual: PyDict) throws {
        let exp = try Py.map(expected)
        do {
            if exp.containsKey("crash") {
                if !actual.containsKey("crash") {
                    let got: String = try Json.dumps(actual)
                    throw AssertionError("expected the request to break down (" + jStr(exp.get("crash")) + ") but got " + got)
                }
                return
            }
            if actual.containsKey("crash") {
                let wanted: String = try Json.dumps(exp)
                throw AssertionError("broke down: " + jStr(actual.get("crash")) + "; expected " + clip(wanted))
            }
            try PackerReferenceTest.assertSameOrThrow(exp, actual, 0.0)
        } catch let e as AssertionError {
            throw AssertionError(`where` + ": " + (e.getMessage() ?? "null"), e)
        }
    }

    static func clip(_ s: String) -> String {
        return s.jLength() > 300 ? s.jSubstring(0, 300) + "..." : s
    }

    static func assertSame(_ `where`: String, _ expected: Any?, _ actual: Any?) throws {
        do {
            try PackerReferenceTest.assertSameOrThrow(expected, actual, 0.0)
        } catch let e as AssertionError {
            throw AssertionError(`where` + ": " + (e.getMessage() ?? "null"), e)
        }
    }

    static func copy(_ doc: Any?) throws -> PyDict {
        return try Py.copyMap(doc)
    }

    static func sortedList(_ values: JSet<String>) -> PyList {
        let out: JList<String> = values.toList()
        out.sort { (a: String, b: String) -> Int in
            return Json.compareCodePoints(a, b)
        }
        let list = PyList()
        for v in out {
            list.add(v)
        }
        return list
    }

    static func units(_ project: PyDict, _ full: Bool) throws -> PyDict {
        var res: PyDict = try outcome { try Warehouse.unitAssignments(project) }
        if res.containsKey("ok") {
            let rows: PyList = try Py.list(res.get("ok"))
            var shown: Any? = nil
            if full || rows.size() <= 30 {
                shown = rows
            }
            let sha1: String = try digest(rows)
            res = Py.dict("ok", Py.dict("n", rows.size(), "sha1", sha1, "rows", shown))
        }
        return res
    }

    static func inspect(_ project: PyDict, _ fullUnits: Bool) throws -> PyDict {
        let out = PyDict()
        out.put("views", try outcome { try Warehouse.views(project) })
        out.put("totals", try outcome { try Warehouse.totals(project) })
        out.put("order_rows", try outcome { try Warehouse.orderRows(project) })
        out.put("account", try outcome { try Warehouse.account(project) })
        out.put("on", try outcome { try Warehouse.onPallets(project) })
        out.put("assigned", try outcome { try sortedList(Warehouse.assignedLabels(project)) })
        out.put("next", try outcome { try Warehouse.nextLabel(project) })
        out.put("next_sim", try outcome { try Warehouse.nextLabel(project, "SIM") })
        out.put("units", try units(project, fullUnits))
        return out
    }

    // PORT: helper. Java's `((Number) k).intValue()`: anything but a number is refused.
    private static func index(_ k: Any?) throws -> Int {
        guard let x = jValue(k) else {
            throw NullPointerException("a value that is needed is null")
        }
        if !Py.isNumber(x) {
            throw ClassCastException("a " + String(describing: type(of: x)) + " is not a number")
        }
        return jInt32(try Py.i(x))
    }

    // PORT: helper. A place in a list that is not there is an IndexOutOfBoundsException in Java, which a
    // case records as a breakdown; in Swift it would stop the tests, so it is thrown here.
    private static func inRange(_ list: PyList, _ i: Int) throws -> Int {
        if i < 0 || i >= list.size() {
            throw IndexOutOfBoundsException("Index " + String(i) + " out of bounds for length " + String(list.size()))
        }
        return i
    }

    /** A test action: writes straight into the project, to reach states the real actions refuse. */
    static func edit(_ project: PyDict, _ a: PyDict) throws -> String {
        if Py.truthy(a.get("ops")) {
            for o in try Py.list(a.get("ops")) {
                let op: PyList = try Py.list(o)
                let path: PyList = try Py.list(op.get(1))
                var target: Any? = project
                for k in path.subList(0, path.size() - 1) {
                    target = try step(target, k)
                }
                let lastKey: Any? = path.get(path.size() - 1)
                let kind: String = try Py.s(op.get(0))
                switch kind {
                case "set":
                    if let m = jValue(target) as? PyDict {
                        m.put(try Py.s(lastKey), Py.deepCopy(op.get(2)))
                    } else {
                        let l: PyList = try Py.list(target)
                        let at: Int = try inRange(l, index(lastKey))
                        l.set(at, Py.deepCopy(op.get(2)))
                    }
                case "del":
                    if let m = jValue(target) as? PyDict {
                        m.remove(try Py.s(lastKey))
                    } else {
                        let l: PyList = try Py.list(target)
                        let at: Int = try inRange(l, index(lastKey))
                        l.removeAt(at)
                    }
                case "append":
                    let l: PyList = try Py.list(step(target, lastKey))
                    l.add(Py.deepCopy(op.get(2)))
                default:
                    throw IllegalStateException("unknown edit " + jStr(op.get(0)))
                }
            }
        }
        return try Py.truthy(a.get("message")) ? Py.s(a.get("message")) : "Edited."
    }

    private static func step(_ target: Any?, _ k: Any?) throws -> Any? {
        if let m = jValue(target) as? PyDict {
            // a key that is no text is in no document
            if let key = jValue(k) as? String {
                return m.get(key)
            }
            return nil
        }
        let l: PyList = try Py.list(target)
        let at: Int = try inRange(l, index(k))
        return l.get(at)
    }

    static func fits(_ spec: Any?) throws -> Warehouse.Fits? {
        if jValue(spec) == nil {
            return nil
        }
        let s: PyDict = try Py.map(spec)
        return { (contents: JMap<String, Int>) throws -> Bool in
            if Py.truthy(s.get("never")) {
                for k in try Py.list(s.get("never")) {
                    if let key = jValue(k) as? String, contents.containsKey(key) {
                        return false
                    }
                }
            }
            var sum: Int = 0
            for n in contents.values() {
                sum = sum &+ n
            }
            if jValue(s.get("max_boxes")) != nil {
                let most: Int = try Py.i(s.get("max_boxes"))
                if sum > most {
                    return false
                }
            }
            if jValue(s.get("max_kinds")) == nil {
                return true
            }
            let kinds: Int = try Py.i(s.get("max_kinds"))
            return contents.size() <= kinds
        }
    }

    static func extras(_ fitsSpec: Any?, _ override: Any?) throws -> JMap<String, Warehouse.Action> {
        let extra = JMap<String, Warehouse.Action>()
        let editAction: Warehouse.Action = { (project: PyDict, a: PyDict) throws -> String in
            return try WarehouseCases.edit(project, a)
        }
        extra.put("x_edit", editAction)
        let f: Warehouse.Fits? = try fits(fitsSpec)
        if f != nil {
            let simulate: Warehouse.Action = { (project: PyDict, a: PyDict) throws -> String in
                return try Warehouse.aSimulate(project, a, f)
            }
            extra.put("simulate", simulate)
        }
        if jValue(override) != nil {
            extra.put(try Py.s(override), editAction)
        }
        return extra
    }

    static func resultDoc(_ r: Warehouse.Result) -> PyDict {
        return Py.dict("project", r.project, "message", r.message)
    }

    /** One action on a raw project, as the reference recorded it: the result, and its summary when asked for. */
    static func runApply(_ raw: PyDict, _ action: Any?, _ fitsSpec: Any?, _ override: Any?,
                         _ withInspect: Bool) throws -> PyDict {
        resetClock()
        // PORT: Java's `Py.map` of null is null (no action at all), so `Py.mapN`
        let res: PyDict = try outcome {
            let r: Warehouse.Result = try Warehouse.apply(raw, Py.mapN(Py.deepCopy(action)), extras(fitsSpec, override))
            return resultDoc(r)
        }
        if res.containsKey("ok") && withInspect {
            let project: PyDict = try Py.map(Py.map(res.get("ok")).get("project"))
            res.put("inspect", try inspect(project, false))
        }
        return res
    }
}
