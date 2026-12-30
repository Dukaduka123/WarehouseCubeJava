import Foundation
import XCTest
@testable import WarehouseCubeKit

/**
 * The warehouse records against the reference results in `golden/core/warehouse_*.json`
 * (written by `parity/make_core_warehouse_golden.py`). Whole documents are compared,
 * exactly: order of keys, whole numbers versus floats, every text. The clock is fixed, so
 * time stamps are compared too.
 */
final class WarehouseReferenceTest: XCTestCase {
    /** Before each test: the fixed clock. */
    override func setUp() {
        super.setUp()
        WarehouseCases.resetClock()
    }

    /** After each test: the real clock. */
    override func tearDown() {
        WarehouseCases.systemClock()
        super.tearDown()
    }

    private static func cases(_ file: String) throws -> JList<PyDict> {
        return try Py.maps(Golden.load("core/warehouse_" + file + ".json"))
    }

    func testConstants() throws {
        let actual = PyDict()
        actual.put("PACKING", Warehouse.PACKING)
        actual.put("LOADING", Warehouse.LOADING)
        actual.put("PACKING_LABELS", Warehouse.PACKING_LABELS)
        actual.put("LOADING_LABELS", Warehouse.LOADING_LABELS)
        actual.put("SOURCES", Warehouse.SOURCES)
        actual.put("EXCEPTIONS", Warehouse.EXCEPTIONS)
        actual.put("STACK_MODES", Warehouse.STACK_MODES)
        actual.put("STRATEGIES", Warehouse.STRATEGIES)
        actual.put("PALLET_SETTINGS", Warehouse.PALLET_SETTINGS)
        actual.put("PALLET_DEFAULTS", Warehouse.PALLET_DEFAULTS)
        actual.put("LOAD_DEFAULTS", Warehouse.LOAD_DEFAULTS)
        actual.put("MAX_PALLETS", Warehouse.MAX_PALLETS)
        actual.put("MAX_VERSIONS", Warehouse.MAX_VERSIONS)
        actual.put("MAX_EVENTS", Warehouse.MAX_EVENTS)
        actual.put("TOL", Warehouse.TOL)
        actual.put("ACTIONS", JList<String>(Warehouse.ACTIONS.keySet()))
        Golden.assertSame(try Golden.load("core/warehouse_constants.json"), actual, 0.0)
    }

    func testClockGivesUniversalTimeToTheSecond() throws {
        WarehouseCases.systemClock()
        XCTAssertTrue(Warehouse.now().jMatches("\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\d\\+00:00"), Warehouse.now())
    }

    func testLabelKeys() throws {
        let all: JList<PyDict> = try WarehouseReferenceTest.cases("text")
        XCTAssertTrue(all.size() > 250)
        for c in all {
            let `where`: String = try "label " + Json.dumps(c.get("in"))
            let key: String = try Warehouse.keyOf(c.get("in"))
            let label: String = try Warehouse.cleanLabel(c.get("in"))
            assertEquals(c.get("key"), key, `where`)
            assertEquals(c.get("label"), label, `where`)
        }
    }

    func testSettings() throws {
        var n: Int = 0
        for c in try WarehouseReferenceTest.cases("settings") {
            let raw: Any? = Py.deepCopy(c.get("raw"))
            let shown: String = WarehouseCases.clip(try Json.dumps(c.get("raw")))
            let res: PyDict = try WarehouseCases.outcome {
                let given: PyDict? = try Py.truthy(raw) ? Py.map(raw) : nil
                return try Warehouse.normalizeSettings(given)
            }
            try WarehouseCases.assertOutcome("settings #" + String(n) + " " + shown, c.get("out"), res)
            n += 1
        }
        XCTAssertTrue(n > 1000)
    }

    func testPallets() throws {
        var n: Int = 0
        for c in try WarehouseReferenceTest.cases("pallets") {
            let raw: Any? = Py.deepCopy(c.get("raw"))
            let shown: String = WarehouseCases.clip(try Json.dumps(c.get("raw")))
            let res: PyDict = try WarehouseCases.outcome {
                let given: PyDict? = try Py.truthy(raw) ? Py.map(raw) : nil
                return try Warehouse.normalizePallet(given)
            }
            try WarehouseCases.assertOutcome("pallet #" + String(n) + " " + shown, c.get("out"), res)
            n += 1
        }
        XCTAssertTrue(n > 2500)
    }

    func testPrepare() throws {
        let file: PyDict = try Golden.loadMap("core/warehouse_prepare.json")
        for c in try Py.maps(file.get("cases")) {
            let `where`: String = "prepare " + jStr(c.get("name"))
            WarehouseCases.resetClock()
            let raw: Any? = Py.deepCopy(c.get("raw"))
            // PORT: Java's `Py.map` of null is null (a project that is not there), so `Py.mapN`
            let res: PyDict = try WarehouseCases.outcome { try Warehouse.prepare(Py.mapN(raw)) }
            try WarehouseCases.assertOutcome(`where`, c.get("out"), res)
            if res.containsKey("ok") {
                let project: PyDict = try Py.map(res.get("ok"))
                let summary: PyDict = try WarehouseCases.inspect(project, true)
                try WarehouseCases.assertSame(`where` + " (summary)", c.get("inspect"), summary)
                let again: PyDict = try Warehouse.prepare(WarehouseCases.copy(project))
                try WarehouseCases.assertSame(`where` + " (again)", c.get("again"), again)
            }
        }
        var n: Int = 0
        for c in try Py.maps(file.get("normalize")) {
            let `where`: String = "normalize #" + String(n)
            n += 1
            let project: PyDict = try WarehouseCases.copy(c.get("project"))
            let res: PyDict = try WarehouseCases.outcome { try Warehouse.normalize(project) }
            try WarehouseCases.assertOutcome(`where`, c.get("notices"), res)
            if res.containsKey("ok") {
                try WarehouseCases.assertSame(`where` + " (project)", c.get("after"), project)
            }
        }
    }

    private static func applyCases(_ bases: PyDict, _ list: JList<PyDict>, _ messages: JSet<String>) throws {
        for c in list {
            let `where`: String = "action " + jStr(c.get("name"))
            let expected: PyDict = try Py.map(c.get("out"))
            if c.containsKey("gen") {
                continue
            }
            // a name that is no text is the name of no base
            var base: Any? = nil
            if let name = jValue(c.get("base")) as? String {
                base = bases.get(name)
            }
            let raw: PyDict = try WarehouseCases.copy(base)
            if Py.truthy(c.get("edits")) {
                _ = try WarehouseCases.edit(raw, Py.dict("ops", c.get("edits")))
            }
            let actual: PyDict = try WarehouseCases.runApply(raw, c.get("action"), c.get("fits"), c.get("override"),
                    expected.containsKey("inspect"))
            try WarehouseCases.assertOutcome(`where`, expected, actual)
            if actual.containsKey("error") {
                messages.add(try Py.s(actual.get("error")))
            }
        }
    }

    func testActions() throws {
        let file: PyDict = try Golden.loadMap("core/warehouse_actions.json")
        let messages = JSet<String>()
        try WarehouseReferenceTest.applyCases(Py.map(file.get("bases")), Py.maps(file.get("cases")), messages)
        XCTAssertTrue(messages.size() > 50, "error messages seen: " + String(messages.size()))
    }

    private static func collectErrors(_ doc: Any?, _ into: JSet<String>) {
        if let m = jValue(doc) as? PyDict {
            if let e = jValue(m.get("error")) as? String, m.containsKey("kind") {
                into.add(e)
            }
            for v in m.values() {
                collectErrors(v, into)
            }
        } else if let l = jValue(doc) as? PyList {
            for v in l {
                collectErrors(v, into)
            }
        }
    }

    /** Every refusal the warehouse records can give is in the reference files (and so compared above). */
    func testEveryRefusalIsCovered() throws {
        let seen = JSet<String>()
        for file in JList<String>.of("actions", "simulate", "sequences", "import", "direct", "prepare") {
            WarehouseReferenceTest.collectErrors(try Golden.load("core/warehouse_" + file + ".json"), seen)
        }
        let parts: JList<String> = JList<String>.of(
                "There is no pallet with the label or barcode '", " already exists. Every physical pallet needs its own label.",
                " already belongs to another pallet.", "A project holds up to 2,000 pallets.",
                "unloaded before adding boxes to it.", "unloaded before taking boxes off it.", "unloaded before removing it.",
                "unloaded before renaming it.", "unloaded before reopening it.", "unloaded before rearranging it.",
                " holds 20 of B, not 21.", "The number of boxes must be a whole number.",
                "The number of boxes must be a whole number, 1 or more.", "The number of layers must be a whole number.",
                "That freight record is not in the freight list.", "The packed quantity must be a whole number.",
                ": the packed quantity must be between 0 and ", " boxes are on pallets, so at least that many are packed.",
                "Choose at least one order.", "The packing status is Packed or In Packing.", "A pallet needs a label.",
                " is empty: there is nothing to mark as packed.", "Choose two different pallets.",
                "Another pallet is recorded as loaded on top of ", " is not recorded as loaded.",
                " is recorded as standing on ", "There is no proposed arrangement for ",
                " changed after the arrangement was proposed. Optimize the pallet again.", " is not part of a stack.",
                " is recorded as loaded. Record its unloading first.", "The random seed must be a whole number.",
                "Every box is on a pallet already: there is nothing to simulate.",
                "A simulated pallet is recorded as loaded. Record its unloading first.", "That action is not known.",
                "would break the freight count: Pallet label ", " holds freight that is not in the freight list.",
                " is marked empty but holds boxes.", " boxes are assigned to pallets, but only ",
                " boxes are on pallets, but only ", " boxes are recorded as packed, but only ",
                "That change was not made because it would change the number of boxes.",
                "Pallets of this project are recorded as loaded. Import the file as an update, or record the unloading first.",
                "Duplicate freight assignment: after this update ", " (order SO-",
                "Nothing was imported because the freight count would not add up: ",
                "Only 0 boxes of ", "Only 1 box of A is not on a pallet yet. A box cannot be on two pallets.")
        let messages: [String] = seen.items()
        for part in parts {
            var found: Bool = false
            for m in messages {
                if m.jContains(part) {
                    found = true
                    break
                }
            }
            XCTAssertTrue(found, "no reference case for: " + part)
        }
    }

    private static func manyPallets(_ n: Int) -> PyDict {
        let pallets = PyList()
        var i: Int = 0
        while i < Swift.min(n, 1999) {
            pallets.add(Py.dict("label", "P-" + jPad(i, 4)))
            i += 1
        }
        if n == 2000 {
            pallets.add(Py.dict("label", "last"))
        }
        i = 0
        while i < n - 2000 + 1 && n > 2000 {
            pallets.add(Py.dict("label", "Q-" + String(i)))
            i += 1
        }
        let line = PyDict()
        line.put("id", "f-A")
        line.put("sku", "A")
        line.put("name", "Carton A")
        line.put("length_cm", 60.0)
        line.put("width_cm", 40.0)
        line.put("height_cm", 30.0)
        line.put("weight_kg", 10.0)
        line.put("quantity", 50)
        line.put("qty_packed", 0)
        line.put("destination", "Columbus, OH")
        line.put("order_number", "SO-1")
        return Py.dict("lines", Py.listOf(line), "pallets", pallets)
    }

    func testSimulate() throws {
        let bases: PyDict = try Py.map(Golden.loadMap("core/warehouse_actions.json").get("bases"))
        let list: JList<PyDict> = try Py.maps(Golden.loadMap("core/warehouse_simulate.json").get("cases"))
        try WarehouseReferenceTest.applyCases(bases, list, JSet<String>())
        var generated: Int = 0
        for c in list {
            if !c.containsKey("gen") {
                continue
            }
            generated += 1
            let `where`: String = "action " + jStr(c.get("name"))
            let count: Int = try Py.i(Py.map(c.get("gen")).get("pallets"))
            let raw: PyDict = WarehouseReferenceTest.manyPallets(jInt32(count))
            WarehouseCases.resetClock()
            var res: PyDict = try WarehouseCases.outcome {
                let r: Warehouse.Result = try Warehouse.apply(raw, Py.mapN(c.get("action")))
                return WarehouseCases.resultDoc(r)
            }
            if try res.containsKey("ok") && Py.map(Py.map(c.get("out")).get("ok")).containsKey("sha1") {
                let doc: PyDict = try Py.map(res.get("ok"))
                let pallets: PyList = try Py.list(Py.map(doc.get("project")).get("pallets"))
                let sha1: String = try WarehouseCases.digest(doc.get("project"))
                let last: Any? = pallets.get(pallets.size() - 1)
                res = Py.dict("ok", Py.dict("message", doc.get("message"), "n", pallets.size(), "sha1", sha1, "last", last))
            }
            try WarehouseCases.assertOutcome(`where`, c.get("out"), res)
        }
        XCTAssertEqual(3, generated)
    }

    func testSequences() throws {
        var steps: Int = 0
        for seq in try WarehouseReferenceTest.cases("sequences") {
            WarehouseCases.resetClock()
            var project: PyDict = try Warehouse.prepare(WarehouseCases.copy(seq.get("raw")))
            var i: Int = 0
            for step in try Py.maps(seq.get("steps")) {
                let shown: String = WarehouseCases.clip(try Json.dumps(step.get("action")))
                let `where`: String = "sequence '" + jStr(seq.get("name")) + "' step " + String(i) + " " + shown
                i += 1
                let current: PyDict = project
                let res: PyDict = try WarehouseCases.outcome {
                    try Warehouse.apply(current, WarehouseCases.copy(step.get("action")),
                            WarehouseCases.extras(step.get("fits"), nil))
                }
                steps += 1
                if step.containsKey("message") {
                    if !res.containsKey("ok") {
                        throw AssertionError(`where` + ": expected '" + jStr(step.get("message")) + "' but got " + jStr(res))
                    }
                    guard let r = jValue(res.get("ok")) as? Warehouse.Result else {
                        throw ClassCastException(`where` + ": the outcome is no result")
                    }
                    project = r.project
                    assertEquals(step.get("message"), r.message, `where`)
                    if step.containsKey("project") {
                        try WarehouseCases.assertSame(`where` + " (project)", step.get("project"), project)
                        let ins: PyDict = try WarehouseCases.inspect(project, false)
                        for k in JList<String>.of("views", "totals", "account", "order_rows", "units") {
                            try WarehouseCases.assertSame(`where` + " (" + k + ")", step.get(k), ins.get(k))
                        }
                    }
                    let sha1: String = try WarehouseCases.digest(project)
                    assertEquals(step.get("sha1"), sha1, `where` + " (fingerprint of the project)")
                } else {
                    let expected = PyDict(step)
                    expected.remove("action")
                    expected.remove("fits")
                    try WarehouseCases.assertOutcome(`where`, expected, res)
                }
            }
        }
        XCTAssertTrue(steps > 1100, "steps: " + String(steps))
    }

    func testImports() throws {
        for c in try WarehouseReferenceTest.cases("import") {
            let `where`: String = "import " + jStr(c.get("name"))
            WarehouseCases.resetClock()
            let raw: Any? = Py.deepCopy(c.get("raw"))
            let lines: PyList = try Py.list(Py.deepCopy(c.get("lines")))
            let pallets: PyList = try Py.list(Py.deepCopy(c.get("pallets")))
            // PORT: Java hands the mode on as it is, also null, which is any mode but "update" there
            // (`!"update".equals(mode)`); the Swift `mergeImport` takes a text, so null goes in as the empty text.
            let mode: String = try Py.sN(c.get("mode")) ?? ""
            let res: PyDict = try WarehouseCases.outcome {
                let r: Warehouse.Result = try Warehouse.mergeImport(Py.mapN(raw), lines, pallets, mode)
                return WarehouseCases.resultDoc(r)
            }
            try WarehouseCases.assertOutcome(`where`, c.get("out"), res)
            if res.containsKey("ok") {
                let project: PyDict = try Py.map(Py.map(res.get("ok")).get("project"))
                let summary: PyDict = try WarehouseCases.inspect(project, false)
                try WarehouseCases.assertSame(`where` + " (summary)", c.get("inspect"), summary)
            }
        }
    }

    private static func set(_ list: Any?) throws -> JSet<String> {
        let out = JSet<String>()
        for v in try Py.list(list) {
            out.add(try Py.s(v))
        }
        return out
    }

    func testDirect() throws {
        let file: PyDict = try Golden.loadMap("core/warehouse_direct.json")
        let rich: PyDict = try Warehouse.prepare(WarehouseCases.copy(file.get("base")))
        var n: Int = 0
        for c in try Py.maps(file.get("cases")) {
            let args: PyDict = try Py.map(c.get("args"))
            let name: String = try Py.s(c.get("name"))
            let `where`: String = try "direct #" + String(n) + " " + name + " " + Json.dumps(args)
            n += 1
            WarehouseCases.resetClock()
            let p: PyDict = try WarehouseCases.copy(rich)
            let pallets: JList<PyDict> = try Py.maps(p.get("pallets"))
            var at: PyDict? = nil
            if args.containsKey("index") {
                at = pallets.get(try Py.i(args.get("index")))
            } else if args.containsKey("pallet") {
                at = try Py.mapN(args.get("pallet"))
            }
            let res: PyDict = try WarehouseCases.outcome { () throws -> Any? in
                // PORT: where the Java hands on a pallet that is null and stops with a NullPointerException
                // inside, `EngineCases.must` throws it here.
                switch name {
                case "find":
                    return try Warehouse.find(p, args.get("label")).get("label")
                case "base_of":
                    return try Warehouse.baseOf(p, EngineCases.must(at))
                case "contents_key":
                    return try Warehouse.contentsKey(p, EngineCases.must(at))
                case "view":
                    return try Warehouse.view(p, EngineCases.must(at))
                case "view_assigned":
                    return try Warehouse.view(p, EngineCases.must(at), nil, WarehouseReferenceTest.set(args.get("assigned")))
                case "loading_status":
                    return try Warehouse.loadingStatus(EngineCases.must(at), WarehouseReferenceTest.set(args.get("assigned")))
                case "next_label":
                    return try Warehouse.nextLabel(p, Py.s(args.get("prefix")))
                case "new_pallet":
                    return try Warehouse.newPallet(p, args.get("label"), WarehouseCases.copy(args.get("fields")))
                case "count":
                    return try Warehouse.count(args.get("value"))
                case "count_what":
                    return try Warehouse.count(args.get("value"), Py.s(args.get("what")))
                case "line":
                    return try Warehouse.line(p, args.get("line_id")).get("id")
                case "event":
                    try Warehouse.event(p, Py.s(args.get("kind")), Py.s(args.get("text")), Py.mapN(args.get("more")))
                    return nil
                case "lines_by_id":
                    return JList<String>(try Warehouse.linesById(p).keySet())
                case "assigned_labels":
                    return try WarehouseCases.sortedList(Warehouse.assignedLabels(p))
                case "unit_assignments":
                    return try Warehouse.unitAssignments(p)
                case "order_rows":
                    return try Warehouse.orderRows(p)
                case "totals":
                    return try Warehouse.totals(p)
                case "account":
                    return try Warehouse.account(p)
                case "on_pallets":
                    return try Warehouse.onPallets(p)
                default:
                    throw IllegalStateException("unknown case " + name)
                }
            }
            try WarehouseCases.assertOutcome(`where`, c.get("out"), res)
            if Py.b(c.get("changed")) {
                try WarehouseCases.assertSame(`where` + " (project)", c.get("project"), p)
            } else {
                try WarehouseCases.assertSame(`where` + " (project unchanged)", rich, p)
            }
        }
        XCTAssertTrue(n > 150)
    }
}
