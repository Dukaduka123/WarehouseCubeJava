import Foundation
import XCTest
@testable import WarehouseCubeKit

/** Boxes put by hand on a pallet that is on the trailer, found by their order number. */
final class HandAddTest: XCTestCase {
    private func apply(_ project: PyDict, _ action: PyDict) throws -> Warehouse.Result {
        let all = JMap<String, Warehouse.Action>(Palletize.ACTIONS)
        all.putAll(LoadPlan.ACTIONS)
        all.putAll(HandAdd.ACTIONS)
        return try Warehouse.apply(project, action, all)
    }

    /** A test load of the app with the first pallet of its plan confirmed as loaded. */
    private func loaded() throws -> (PyDict, String) {
        Api.wire()
        let url = Golden.repository.appendingPathComponent("apple/App/Samples/test-load-2.warehousecube")
        let p: PyDict = try Storage.loadProjectBytes([UInt8](try Data(contentsOf: url))).project
        let plan: PyDict? = try Docs.map(Docs.map(p, "load"), "plan")
        let first: PyDict = try XCTUnwrap(try Docs.maps(plan, "units").a.first { Docs.integer($0, "step", 0) == 1 })
        let label: String = try XCTUnwrap(Docs.str(first, "label"))
        return (try apply(p, Docs.of("type", "confirm_load", "label", label)).project, label)
    }

    private func boxes(_ p: PyDict, _ label: String) throws -> Int {
        return try Docs.maps(try Warehouse.find(p, label), "contents").a.reduce(0) { $0 + Docs.integer($1, "count", 0) }
    }

    func testBoxesOfAnOrderGoOnALoadedPalletAndThePlanIsToBeLookedAtAgain() throws {
        let (p, label) = try loaded()
        XCTAssertFalse(Vals.truthy(try LoadPlan.review(p), "needs_review"))
        let sources = PalletBoxes.ofOrder(try PalletBoxes.sources(p, label), " test-1 ")
        XCTAssertFalse(sources.isEmpty)
        XCTAssertTrue(sources.allSatisfy { Docs.str($0.line, "order_number") == "TEST-1" })
        let source: PalletBoxes.Source = sources[0]
        let from: String = try XCTUnwrap(source.from)

        XCTAssertThrowsError(try apply(p, try XCTUnwrap(try PalletBoxes.action(label, source, "1", false))))
        let done = try apply(p, try XCTUnwrap(try PalletBoxes.action(label, source, "1", true)))
        XCTAssertEqual(try boxes(p, label) + 1, try boxes(done.project, label))
        XCTAssertEqual(try boxes(p, from) - 1, try boxes(done.project, from))
        let pallet: PyDict = try Warehouse.find(done.project, label)
        let was: PyDict = try XCTUnwrap(try Docs.map(try Warehouse.find(p, label), "loaded"))
        let now: PyDict = try XCTUnwrap(try Docs.map(pallet, "loaded"))
        XCTAssertEqual(Docs.num(was, "x"), Docs.num(now, "x"))
        XCTAssertGreaterThanOrEqual(try XCTUnwrap(Docs.num(now, "h")), try XCTUnwrap(Docs.num(was, "h")))
        XCTAssertTrue(done.message.contains("It stays recorded as loaded."), done.message)
        XCTAssertTrue(Vals.truthy(try LoadPlan.review(done.project), "needs_review"))
        XCTAssertNoThrow(try LoadPlan.makePlan(done.project))
    }

    func testANewBoxOfAnOrderGoesOnALoadedPallet() throws {
        let (p, label) = try loaded()
        var t = PalletBoxes.Typed()
        t.order = " TEST-1 "
        t.length = "10"
        t.width = "10"
        t.height = "10"
        let to: String? = try PalletBoxes.destination(p, t.order)
        XCTAssertEqual("Test customer", to)
        let line: PyDict = try XCTUnwrap(try PalletBoxes.line(t, try XCTUnwrap(to), "in", "lb"))
        XCTAssertEqual("TEST-1", Docs.str(line, "order_number"))
        let more: PyDict = Docs.with(p, "lines", Docs.append(try Docs.maps(p, "lines"), line))
        let done = try apply(more, PalletBoxes.handAction(label, Docs.str(line, "id", ""), 1, nil))
        XCTAssertEqual(try boxes(p, label) + 1, try boxes(done.project, label))
        XCTAssertTrue(Py.truthy(try Warehouse.find(done.project, label).get("loaded")))
        // no other pallet changed: the review has to come from the loaded one itself, also after saving
        XCTAssertFalse(Vals.truthy(try LoadPlan.review(more), "needs_review"))
        let kept: PyDict = try Warehouse.prepare(done.project)
        let reasons: [String] = try Vals.texts(try LoadPlan.review(kept), "reasons").a
        XCTAssertEqual(1, reasons.count, reasons.joined(separator: " "))
        XCTAssertTrue(reasons.allSatisfy { $0.contains(label) && $0.contains("changed") }, reasons.joined(separator: " "))
        // the plan the action was given is not touched
        XCTAssertFalse(Vals.truthy(try LoadPlan.review(p), "needs_review"))
    }

    func testItIsSaidWhenTheBoxesDoNotFitOnThePallet() throws {
        let (p, label) = try loaded()
        var t = PalletBoxes.Typed()
        t.length = "20"
        t.width = "16"
        t.height = "12"
        t.count = "60"
        let line: PyDict = try XCTUnwrap(try PalletBoxes.line(t, "", "in", "lb"))
        let more: PyDict = Docs.with(p, "lines", Docs.append(try Docs.maps(p, "lines"), line))
        let done = try apply(more, PalletBoxes.handAction(label, Docs.str(line, "id", ""), 60, nil))
        XCTAssertTrue(done.message.contains("do not fit on it"), done.message)
        XCTAssertEqual(try boxes(p, label) + 60, try boxes(done.project, label))
    }

    func testAMeasurementFromBeforeNoLongerCounts() throws {
        let (p, label) = try loaded()
        try Warehouse.find(p, label).put("measured", Docs.of("gross_kg", 300.0))
        let source: PalletBoxes.Source = try XCTUnwrap(try PalletBoxes.sources(p, label).first)
        let done = try apply(p, try XCTUnwrap(try PalletBoxes.action(label, source, "1", true)))
        XCTAssertNil(try Docs.map(try Warehouse.find(done.project, label), "measured"))
        XCTAssertTrue(done.message.contains("measure it again"), done.message)
    }
}
