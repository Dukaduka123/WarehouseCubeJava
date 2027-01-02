import Foundation
import XCTest
@testable import WarehouseCubeKit

/** The loads that come with the phone app open without a remark, and their plans are valid and belong to them. */
final class TestLoadsTest: XCTestCase {
    func testLoadsOfTheAppAreSound() throws {
        Api.wire()      // as the app does when it starts
        for i in 1...3 {
            let name: String = "test-load-\(i)"
            let url = Golden.repository.appendingPathComponent("apple/App/Samples/" + name + ".warehousecube")
            let opened: Storage.Cleaned = try Storage.loadProjectBytes([UInt8](try Data(contentsOf: url)))
            XCTAssertTrue(opened.notices.isEmpty(), name)
            let project: PyDict = opened.project

            let plan: PyDict = try XCTUnwrap(try Docs.maps(project, "plans").a.first, name)
            let checked: PyDict = try Planner.checkPlan(plan)
            XCTAssertTrue(Py.truthy(checked.get("valid")), name)
            let trucks = try XCTUnwrap(project.get("trucks") as? PyList, name)
            let lines = try XCTUnwrap(project.get("lines") as? PyList, name)
            let settings = try XCTUnwrap(try Docs.map(project, "settings"), name)
            XCTAssertEqual(Docs.str(plan, "input_hash"), try Planner.inputHash(trucks, lines, settings), name)

            let load = try XCTUnwrap(try Docs.map(project, "load"), name)
            let approved = try XCTUnwrap(try Docs.map(load, "plan"), name)
            XCTAssertTrue(try PlannerModel.hasAirbags(Airbags.of(approved, nil, nil)), name + " has a gap for airbags")
            let pallets = try XCTUnwrap(try Docs.map(approved, "plan"), name)
            XCTAssertTrue(Py.truthy(pallets.get("valid")), name)
            XCTAssertEqual(try Docs.maps(pallets, "placements").a.count, try Docs.maps(project, "pallets").a.count, name)
        }
    }
}
