import Foundation
import XCTest
@testable import WarehouseCubeKit

/**
 * Single-pallet optimization and consolidation on synthetic scenarios. The recurring assertion
 * is the bookkeeping: every box is accounted for, on at most one pallet, before and after every
 * change. The scenarios are the projects of the reference cases (invented freight, fixed seeds).
 */
final class PalletizeTest: XCTestCase {
    override func setUp() {
        super.setUp()
        PalletizeCases.fix(0.0, nil)      // no arrangement search is cut short by the clock
    }

    override func tearDown() {
        PalletizeCases.unfix()
        super.tearDown()
    }

    /** The project of a reference case, prepared. */
    private static func scenario(_ file: String, _ name: String) throws -> PyDict {
        for c in try Py.maps(Golden.load("core/palletize_" + file + ".json")) {
            if PalletizeCases.isText(c.get("name"), name) {
                return try Warehouse.prepare(Py.copyMap(c.get("project")))
            }
        }
        throw IllegalStateException("no case " + name)
    }

    private static func mixedManifest() throws -> PyDict {
        return try scenario("refresh", "scenario: mixed")
    }

    // PORT: helper. Java's `Py.dict(action)` for values that came as a variable number of arguments,
    // which Swift cannot hand on as such.
    private static func dict(_ kv: [Any?]) -> PyDict {
        let m = PyDict()
        var k = 0
        while k + 1 < kv.count {
            m.put(jValue(kv[k]) as! String, kv[k + 1])
            k += 2
        }
        return m
    }

    // PORT: helper. `act` for an action that is already a list of keys and values.
    private static func acted(_ project: PyDict, _ action: [Any?]) throws -> PyDict {
        return try Warehouse.apply(project, dict(action), PalletizeCases.extra()).project
    }

    private static func act(_ project: PyDict, _ action: Any?...) throws -> PyDict {
        return try acted(project, action)
    }

    // PORT: the message may be null, as in Java; where the Java calls a method on it, the tests take it with `must`.
    private static func refusal(_ project: PyDict, _ action: Any?...) -> String? {
        var message: String? = nil
        XCTAssertThrowsError(try acted(project, action)) { e in
            XCTAssertTrue(e is Warehouse.WarehouseError)
            message = jMessage(e)
        }
        return message
    }

    private static func boxesOn(_ project: PyDict) throws -> JMap<String, Int> {
        return try Warehouse.onPallets(project)
    }

    private static func labels(_ project: PyDict) throws -> PyList {
        let out = PyList()
        for p in try Py.maps(project.get("pallets")) {
            out.add(p.get("label"))
        }
        return out
    }

    private static func contents(_ rows: Any?) throws -> JMap<String, Int> {
        let out = JMap<String, Int>()
        for c in try Py.maps(rows) {
            let lineId: String = try Py.s(c.get("line_id"))
            let count: Int = try Py.i(c.get("count"))
            out.merge(lineId, count) { (x: Int, y: Int) -> Int in
                return x + y
            }
        }
        return out
    }

    // PORT: helper. Java's `Set<Object>.add`: a list that holds every value once.
    private static func addDistinct(_ set: PyList, _ v: Any?) {
        if !set.contains(v) {
            set.add(v)
        }
    }

    // PORT: helper. Java's `Set.equals` for two lists that stand for sets.
    private static func sameSet(_ a: PyList, _ b: PyList) -> Bool {
        let x = PyList()
        for v in a {
            addDistinct(x, v)
        }
        let y = PyList()
        for v in b {
            addDistinct(y, v)
        }
        if x.size() != y.size() {
            return false
        }
        for v in x {
            if !y.contains(v) {
                return false
            }
        }
        return true
    }

    private static func accounted(_ project: PyDict) throws {
        let problems: JList<String> = try Warehouse.account(project)
        assertEquals(JList<String>(), problems, "account")
        var quantity: Int = 0
        for x in try Py.maps(project.get("lines")) {
            quantity += try Py.i(x.get("quantity"))
        }
        let rows: PyList = try Warehouse.unitAssignments(project)
        XCTAssertEqual(quantity, rows.size())
        // PORT: a HashSet in Java; the unit ids are kept by their text here, with the kind of value before it
        let ids = JSet<String>()
        for r in try Py.maps(rows) {
            let id: Any? = r.get("unit_id")
            ids.add((id is String ? "s:" : "o:") + jStr(id))
        }
        XCTAssertEqual(rows.size(), ids.size())                     // no box listed twice
        let t: PyDict = try Warehouse.totals(project)
        let boxes: Int = try Py.i(t.get("boxes"))
        let packed: Int = try Py.i(t.get("packed"))
        let inPacking: Int = try Py.i(t.get("in_packing"))
        let onPallets: Int = try Py.i(t.get("on_pallets"))
        let notOnPallet: Int = try Py.i(t.get("packed_not_on_pallet"))
        XCTAssertEqual(boxes, packed + inPacking)
        XCTAssertEqual(packed, onPallets + notOnPallet)
    }

    private static func metrics(_ plan: PyDict) throws -> PyDict {
        return try Py.map(plan.get("metrics"))
    }

    func testPalletDetailsSeparateMeasuredEstimatedAndUnknown() throws {
        var p: PyDict = try PalletizeTest.mixedManifest()
        _ = try Palletize.refresh(p)
        var v: PyDict = try Warehouse.view(p, Warehouse.find(p, "PLT-001"))
        assertEquals("estimate", v.get("dims_source"), "dims_source")
        XCTAssertTrue(try Py.f(v.get("height_cm")) > 15.24)
        XCTAssertEqual(20 * 12.0 + 22.0, try Py.f(v.get("gross_kg")), accuracy: 1e-9)
        assertEquals("known", v.get("weight_status"), "weight_status")
        let measured: PyDict = Py.dict("length_cm", 122.0, "width_cm", 102.0, "height_cm", 140.0, "gross_kg", 270.0)
        p = try PalletizeTest.act(p, "type", "pallet_update", "label", "PLT-001", "patch", Py.dict("measured", measured))
        v = try Warehouse.view(p, Warehouse.find(p, "PLT-001"))
        assertEquals(Py.listOf("measured", 140.0, 270.0), Py.listOf(v.get("dims_source"), v.get("height_cm"), v.get("gross_kg")),
                "measured")
    }

    func testMissingWeightsAreUnknownNotZero() throws {
        let p: PyDict = try PalletizeTest.scenario("refresh", "scenario: no weights")
        _ = try Palletize.refresh(p)
        let a: PyDict = try Warehouse.view(p, Warehouse.find(p, "P1"))
        let b: PyDict = try Warehouse.view(p, Warehouse.find(p, "P2"))
        XCTAssertNil(a.get("gross_kg"))
        assertEquals("unknown", a.get("weight_status"), "weight_status")
        assertEquals(20, a.get("unknown_weight_boxes"), "unknown_weight_boxes")
        XCTAssertNil(b.get("gross_kg"))                              // tare unknown
        assertEquals(200.0, b.get("known_weight_kg"), "known_weight_kg")
        assertEquals("partial", b.get("weight_status"), "weight_status")
        let plan: PyDict = try Palletize.consolidate(p, Py.dict("labels", Py.listOf("P1", "P2"), "strategy", "min_pallets"))
        let validation: PyDict = try Py.map(plan.get("validation"))
        assertEquals(false, validation.get("weight_validated"), "weight_validated")
        XCTAssertTrue(try Py.s(plan.get("statement")).jContains("NOT validated"))
    }

    func testOptimizePalletProposesAndChangesNothingUntilConfirmed() throws {
        let p: PyDict = try PalletizeTest.scenario("refresh", "scenario: partial 5")
        var label: String? = nil
        var most: Int = -1
        for v in try Py.maps(Warehouse.views(p)) {
            let boxes: Int = try Py.i(v.get("boxes"))
            if boxes > most {
                most = boxes
                label = try Py.sN(v.get("label"))
            }
        }
        let q: PyDict = try PalletizeTest.act(p, "type", "optimize_pallet", "label", label)
        let pallet: PyDict = try Warehouse.find(q, label)
        let pr: PyDict = try Py.map(pallet.get("proposal"))
        XCTAssertNil(pallet.get("arrangement"))
        XCTAssertTrue(try Py.b(Py.map(pr.get("validation")).get("ok")))
        let boxes: JList<PyDict> = try Py.maps(pr.get("boxes"))
        XCTAssertEqual(most, boxes.size())                           // every box of the pallet, once
        let steps: JList<PyDict> = try Py.maps(pr.get("steps"))
        for i in 0..<steps.size() {
            assertEquals(i + 1, steps.get(i).get("n"), "n")
        }
        XCTAssertEqual(boxes.size(), steps.size())
        assertEquals(1, steps.get(0).get("layer"), "layer")
        assertEquals(true, steps.get(0).get("on_deck"), "on_deck")
        let held: JMap<String, Int> = try PalletizeTest.contents(pallet.get("contents"))
        let problems: JList<String> = try Palletize.recheck(q, Warehouse.baseOf(q, pallet), pr, held)
        assertEquals(JList<String>(), problems, "recheck")
        _ = try Palletize.refresh(q)
        let proposed: PyDict = try Warehouse.view(q, pallet)
        assertEquals("estimate", proposed.get("dims_source"), "dims_source")     // a proposal is not a fact
        let done: PyDict = try PalletizeTest.act(q, "type", "arrangement", "label", label, "decision", "confirm")
        _ = try Palletize.refresh(done)
        let v: PyDict = try Warehouse.view(done, Warehouse.find(done, label))
        assertEquals("arrangement", v.get("dims_source"), "dims_source")
        XCTAssertEqual(try Py.f(pr.get("height_cm")), try Py.f(v.get("height_cm")), accuracy: 1e-9)
        let rejected: PyDict = try PalletizeTest.act(q, "type", "arrangement", "label", label, "decision", "reject")
        XCTAssertNil(try Warehouse.find(rejected, label).get("proposal"))
        XCTAssertNil(try Warehouse.find(rejected, label).get("arrangement"))
    }

    func testAProposalGoesStaleWhenThePalletChanges() throws {
        let p: PyDict = try PalletizeTest.act(PalletizeTest.mixedManifest(), "type", "optimize_pallet", "label", "PLT-004")
        let q: PyDict = try PalletizeTest.act(p, "type", "pallet_unassign", "label", "PLT-004", "line_id", "f-B", "count", 3)
        let why: String = try EngineCases.must(
                PalletizeTest.refusal(q, "type", "arrangement", "label", "PLT-004", "decision", "confirm"))
        XCTAssertTrue(why.jContains("changed after"))
    }

    func testConsolidationConservesEveryBox() throws {
        let p: PyDict = try PalletizeTest.scenario("consolidate", "12 partial pallets: min_pallets")
        let none: Palletize.StackPairs = { (project: PyDict, pallets: PyList) throws -> Palletize.Stacking in
            return Palletize.Stacking(PyList(), PyList())
        }
        for s in try Py.maps(Warehouse.STRATEGIES) {
            let strategy: String = try Py.s(s.get("key"))
            let request: PyDict = Py.dict("labels", try PalletizeTest.labels(p), "strategy", strategy)
            let plan: PyDict = try Palletize.consolidate(p, request, nil, nil, none)
            let after = JMap<String, Int>()
            for r in try Py.maps(plan.get("result")) {
                for e in try PalletizeTest.contents(r.get("contents")).entrySet() {
                    after.merge(e.key, e.value) { (x: Int, y: Int) -> Int in
                        return x + y
                    }
                }
            }
            let before: JMap<String, Int> = try PalletizeTest.boxesOn(p)
            assertEquals(before, after, strategy)
            let m: PyDict = try PalletizeTest.metrics(plan)
            assertEquals(12, m.get("original_pallets"), "original_pallets")
            XCTAssertTrue(try Py.i(m.get("proposed_pallets")) <= 12)
            var moved: Int = 0
            for t in try Py.maps(plan.get("transfers")) {
                if !PalletizeCases.isText(t.get("kind"), "stack") {       // a stacked pallet moves no box
                    moved += try Py.i(t.get("count"))
                }
            }
            assertEquals(moved, m.get("boxes_to_transfer"), "boxes_to_transfer")
            let statement: String = try Py.s(plan.get("statement"))
            XCTAssertTrue(statement.jContains(strategy == "stack_pallets" ? "not a proven maximum" : "not a proven minimum"),
                    strategy)
            if strategy == "min_pallets" {
                XCTAssertTrue(try Py.i(m.get("eliminated")) >= 3)
            }
            let limit: Double = try Py.f(Py.map(p.get("pallet_settings")).get("max_height_cm")) + 1e-6
            for r in try Py.maps(plan.get("result")) {
                if !Py.b(r.get("unchanged")) {
                    XCTAssertTrue(try Py.b(Py.map(r.get("validation")).get("ok")))
                    XCTAssertTrue(try Py.f(r.get("height_cm")) <= limit)
                }
            }
        }
    }

    func testConsolidationIsAppliedOnlyAfterTheTransfersAreConfirmed() throws {
        let p: PyDict = try PalletizeTest.scenario("flows", "approve, tick, confirm")
        let chosen: PyList = try PalletizeTest.labels(p)
        let plan: PyDict = try Palletize.consolidate(p, Py.dict("labels", chosen, "strategy", "min_pallets"))
        try Py.list(p.get("consolidations")).add(plan)
        let id: Any? = plan.get("id")
        let untouched = PyList()
        for x in try Py.maps(p.get("pallets")) {
            untouched.add(Py.deepCopy(x.get("contents")))
        }
        let early: String = try EngineCases.must(PalletizeTest.refusal(p, "type", "transfer_done", "id", id, "all", true))
        XCTAssertTrue(early.jContains("Approve"))
        let unapproved: String = try EngineCases.must(PalletizeTest.refusal(p, "type", "consolidation_confirm", "id", id))
        XCTAssertTrue(unapproved.jContains("approved"))
        var q: PyDict = try PalletizeTest.act(p, "type", "consolidation_decide", "id", id, "decision", "approve")
        let now = PyList()
        for x in try Py.maps(q.get("pallets")) {
            now.add(x.get("contents"))
        }
        assertEquals(untouched, now, "approval moves nothing")      // approval moves nothing
        let open: String = try EngineCases.must(PalletizeTest.refusal(q, "type", "consolidation_confirm", "id", id))
        XCTAssertTrue(open.jContains("not ticked off"))
        q = try PalletizeTest.act(q, "type", "transfer_done", "id", id, "index", 0)
        q = try PalletizeTest.act(q, "type", "transfer_done", "id", id, "all", true)
        let done: PyDict = try PalletizeTest.act(q, "type", "consolidation_confirm", "id", id)
        let before: JMap<String, Int> = try PalletizeTest.boxesOn(p)
        let after: JMap<String, Int> = try PalletizeTest.boxesOn(done)
        assertEquals(before, after, "boxes on pallets")
        try PalletizeTest.accounted(done)
        let emptied = PyList()
        var active: Int = 0
        for x in try Py.maps(done.get("pallets")) {
            if PalletizeCases.isText(x.get("state"), "empty") {
                PalletizeTest.addDistinct(emptied, x.get("label"))
                continue
            }
            active += 1
            var want: JMap<String, Int>? = nil
            for r in try Py.maps(plan.get("result")) {
                if jEquals(r.get("label"), x.get("label")) {
                    want = try PalletizeTest.contents(r.get("contents"))
                }
            }
            let have: JMap<String, Int> = try PalletizeTest.contents(x.get("contents"))
            if let wanted = want {
                assertEquals(wanted, have, "contents of " + jStr(x.get("label")))
            } else {
                XCTFail("contents of " + jStr(x.get("label")) + ": expected <null>")
            }
        }
        assertEquals(try PalletizeTest.metrics(plan).get("proposed_pallets"), active, "proposed_pallets")
        // original labels are kept, as empty
        XCTAssertTrue(PalletizeTest.sameSet(try Py.list(plan.get("eliminated")), emptied))
        for t in try Py.maps(plan.get("transfers")) {
            // where the boxes came from
            XCTAssertFalse(try Py.list(Warehouse.find(done, t.get("to")).get("origin")).isEmpty())
        }
        let stored: JList<PyDict> = try Py.maps(done.get("consolidations"))
        assertEquals("confirmed", stored.get(stored.size() - 1).get("status"), "status")
        XCTAssertNotNil(PalletizeTest.refusal(done, "type", "consolidation_confirm", "id", id))    // never applied twice
    }

    func testAConsolidationPlanGoesStaleWhenAPalletChanges() throws {
        let p: PyDict = try PalletizeTest.scenario("flows", "stale: contents changed")
        let plan: PyDict = try Palletize.consolidate(p, Py.dict("all", true, "strategy", "min_pallets"))
        try Py.list(p.get("consolidations")).add(plan)
        let first: Any? = try Py.list(plan.get("labels")).get(0)
        let lineId: Any? = try Py.maps(Warehouse.find(p, first).get("contents")).get(0).get("line_id")
        let q: PyDict = try PalletizeTest.act(p, "type", "pallet_unassign", "label", first, "line_id", lineId, "count", 1)
        let why: String = try EngineCases.must(
                PalletizeTest.refusal(q, "type", "consolidation_decide", "id", plan.get("id"), "decision", "approve"))
        XCTAssertTrue(why.jContains("new consolidation plan"))
    }

    func testDestinationsAreNotCombinedUnlessPermitted() throws {
        let p: PyDict = try PalletizeTest.scenario("consolidate", "two destinations: min_pallets")
        let plan: PyDict = try Palletize.consolidate(p, Py.dict("all", true, "strategy", "min_pallets"))
        let byId: JMap<String, PyDict> = try Warehouse.linesById(p)
        for r in try Py.maps(plan.get("result")) {
            let destinations = PyList()
            for k in try PalletizeTest.contents(r.get("contents")).keySet() {
                let line: PyDict = try EngineCases.must(byId.get(k))
                PalletizeTest.addDistinct(destinations, line.get("destination"))
            }
            XCTAssertEqual(1, destinations.size())
        }
        let only: PyDict = try Palletize.consolidate(p,
                Py.dict("all", true, "destination", "dayton, oh", "strategy", "min_pallets"))
        for label in try Py.list(only.get("labels")) {
            let view: PyDict = try Warehouse.view(p, Warehouse.find(p, label))
            assertEquals("Dayton, OH", view.get("destination"), "destination")
        }
        let q: PyDict = try PalletizeTest.act(p, "type", "settings", "patch", Py.dict("allow_mixed_destinations", true))
        let mixed: PyDict = try Palletize.consolidate(q, Py.dict("all", true, "strategy", "min_pallets"))
        let mixedCount: Int = try Py.i(PalletizeTest.metrics(mixed).get("proposed_pallets"))
        let apartCount: Int = try Py.i(PalletizeTest.metrics(plan).get("proposed_pallets"))
        XCTAssertTrue(mixedCount <= apartCount)
    }

    func testTargetPalletCount() throws {
        let p: PyDict = try PalletizeTest.scenario("consolidate", "12 partial pallets: min_pallets")
        let freest: PyDict = try Palletize.consolidate(p, Py.dict("all", true, "strategy", "min_pallets"))
        let least: Int = try Py.i(PalletizeTest.metrics(freest).get("proposed_pallets"))
        let plan: PyDict = try Palletize.consolidate(p, Py.dict("all", true, "strategy", "min_pallets", "target", least + 2))
        XCTAssertTrue(try Py.i(PalletizeTest.metrics(plan).get("proposed_pallets")) <= least + 2)
        let low: PyDict = try Palletize.consolidate(p, Py.dict("all", true, "strategy", "min_pallets", "target", 1))
        assertEquals(false, low.get("target_met"), "target_met")
        var said = false
        for n in try Py.list(low.get("notes")) {
            if try Py.s(n).jContains("not reached") {
                said = true
                break
            }
        }
        XCTAssertTrue(said)
    }

    func testCategorySeparationIsKeptOnConsolidatedPallets() throws {
        let p: PyDict = try PalletizeTest.scenario("refresh", "scenario: categories")
        let plan: PyDict = try Palletize.consolidate(p, Py.dict("all", true, "strategy", "min_pallets"))
        let byId: JMap<String, PyDict> = try Warehouse.linesById(p)
        for r in try Py.maps(plan.get("result")) {
            let categories = PyList()
            for k in try PalletizeTest.contents(r.get("contents")).keySet() {
                let line: PyDict = try EngineCases.must(byId.get(k))
                PalletizeTest.addDistinct(categories, line.get("category"))
            }
            XCTAssertEqual(1, categories.size())
        }
        assertEquals(2, try PalletizeTest.metrics(plan).get("proposed_pallets"), "proposed_pallets")
    }

    func testSimulatedPickingMakesOnlyPalletsThatCanBeBuiltAndLeavesOversizeFreightLoose() throws {
        let raw: PyDict = try PalletizeTest.scenario("optimize", "simulated picking builds only what fits")
        let result: Warehouse.Result = try Warehouse.apply(raw, Py.dict("type", "simulate", "seed", 4), PalletizeCases.extra())
        let p: PyDict = result.project
        _ = try Palletize.refresh(p)
        let limit: Double = try Py.f(Py.map(p.get("pallet_settings")).get("max_height_cm")) + 0.01
        for v in try Py.maps(Warehouse.views(p)) {
            var ok: Bool = Py.b(v.get("fits"))
            if ok {
                ok = try Py.f(v.get("height_cm")) <= limit
            }
            XCTAssertTrue(ok)
        }
        let on: JMap<String, Int> = try Warehouse.onPallets(p)
        XCTAssertEqual(0, on.getOrDefault("f-long", 0))
        XCTAssertEqual(30, on.get("f-a"))
        XCTAssertEqual(6, on.get("f-b"))
        let long: PyDict = try EngineCases.must(Warehouse.linesById(p).get("f-long"))
        assertEquals(0, long.get("qty_packed"), "qty_packed")
        XCTAssertTrue(try Warehouse.account(p).isEmpty())
        XCTAssertTrue(result.message.jContains("left off pallets"))
    }
}
