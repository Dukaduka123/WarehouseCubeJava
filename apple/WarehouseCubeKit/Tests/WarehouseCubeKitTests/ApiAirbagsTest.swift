import Foundation
import XCTest
@testable import WarehouseCubeKit

/** `wh_airbags`: the airbags of the pending or the approved pallet loading plan of a project, and every refusal. */
final class ApiAirbagsTest: XCTestCase {
    private var backend: Api? = nil

    override func setUpWithError() throws {
        try super.setUpWithError()
        ApiFixture.remember()
        backend = try ApiFixture.api()
    }

    override func tearDown() {
        backend?.shutdown()
        backend = nil
        ApiFixture.restore()
        super.tearDown()
    }

    private func call(_ method: String, _ params: PyDict) throws -> PyDict {
        return try ApiFixture.call(jNeed(backend), method, params)
    }

    private static func unit(_ label: String, _ y: Double, _ w: Double) -> PyDict {
        return Py.dict("label", label, "placed", true, "x", 0.0, "y", y, "z", 0.0, "l", 120.0, "w", w, "h", 150.0)
    }

    /** Two pallets in one row of a 240 cm wide trailer, with this much between them and the rest at the right wall. */
    private static func record(_ id: String, _ between: Double) -> PyDict {
        let truck: PyDict = Py.dict("id", "t1", "length_cm", 1200.0, "width_cm", 240.0, "height_cm", 260.0)
        let units: PyList = Py.listOf(unit("PLT-001", 0.0, 100.0), unit("PLT-002", 100.0 + between, 100.0))
        return Py.dict("id", id, "plan", Py.dict("truck", truck), "units", units)
    }

    private static func project(_ pending: PyDict?, _ approved: PyDict?) -> PyDict {
        return Py.dict("name", "Airbags", "load", Py.dict("mode", "by_truck", "pending", pending, "plan", approved))
    }

    private static func texts(_ v: Any?) throws -> [String] {
        return try Py.list(v).anyItems().map { jStr($0) }
    }

    func testThePlanThePlannerShowsFirst() throws {
        let project: PyDict = ApiAirbagsTest.project(ApiAirbagsTest.record("lp-new", 25.0), ApiAirbagsTest.record("lp-old", 40.0))
        let answer: PyDict = try call("wh_airbags", Py.dict("project", project))
        assertEquals(true, answer.get("ok"), jStr(answer))
        assertEquals("lp-new", answer.get("plan_id"))
        assertEquals("pending", answer.get("which"))
        let airbags: PyDict = try Py.map(answer.get("airbags"))
        assertEquals(try Airbags.of(ApiAirbagsTest.record("lp-new", 25.0), nil, nil), airbags, "the answer is the document of Airbags.of")
        assertEquals(2, airbags.get("count"))
        let bags: JList<PyDict> = try Py.maps(airbags.get("bags"))
        let first: PyDict = try bags.getChecked(0)
        assertEquals("A1", first.get("id"))
        assertEquals(25.0, first.get("gap_cm"))
        XCTAssertEqual(try ApiAirbagsTest.texts(first.get("between")), ["PLT-001", "PLT-002"])
        XCTAssertEqual(try ApiAirbagsTest.texts(bags.getChecked(1).get("between")), ["PLT-002", "right wall"])
        assertEquals(0.72, airbags.get("volume_m3"))
        assertEquals(Py.dict("min_gap_cm", 10.0, "max_gap_cm", 45.0), airbags.get("options"))

        let approved: PyDict = try call("wh_airbags", Py.dict("project", project, "which", "approved"))
        assertEquals("lp-old", approved.get("plan_id"))
        assertEquals("approved", approved.get("which"))
        // 40 cm between the two pallets leave none at the wall
        assertEquals(1, try Py.map(approved.get("airbags")).get("count"))

        let old: PyDict = ApiAirbagsTest.project(nil, ApiAirbagsTest.record("lp-old", 40.0))
        let only: PyDict = try call("wh_airbags", Py.dict("project", old))
        assertEquals("approved", only.get("which"), "without a pending plan the approved one is shown")
    }

    func testTheRangeOfTheRequest() throws {
        let project: PyDict = ApiAirbagsTest.project(ApiAirbagsTest.record("lp-new", 25.0), nil)
        let answer: PyDict = try call("wh_airbags", Py.dict("project", project, "which", "pending",
                "min_gap_cm", 20, "max_gap_cm", 22.5))
        assertEquals(true, answer.get("ok"), jStr(answer))
        let airbags: PyDict = try Py.map(answer.get("airbags"))
        assertEquals(Py.dict("min_gap_cm", 20.0, "max_gap_cm", 22.5), airbags.get("options"))
        assertEquals(2, airbags.get("count"),
                "15 cm at the wall is below the range; the 25 cm between the pallets take two bags of 12.5 cm")
        let voids: JList<PyDict> = try Py.maps(airbags.get("voids"))
        XCTAssertEqual(voids.size(), 1)
        assertEquals(2, try voids.getChecked(0).get("side_by_side"))
        assertEquals(12.5, try Py.maps(airbags.get("bags")).getChecked(0).get("width"))
        assertEquals(0.45, airbags.get("volume_m3"))
    }

    private func refused(_ words: String, _ params: PyDict) throws {
        let answer: PyDict = try call("wh_airbags", params)
        assertEquals(false, answer.get("ok"), jStr(answer))
        assertEquals(words, answer.get("error"))
        XCTAssertFalse(answer.containsKey("airbags"))
    }

    func testWithoutAPlanThereIsNothingToWorkOut() throws {
        let none: String = "There is no pallet loading plan yet. Plan the load first."
        let new: PyDict = ApiAirbagsTest.project(ApiAirbagsTest.record("lp-new", 25.0), nil)
        let old: PyDict = ApiAirbagsTest.project(nil, ApiAirbagsTest.record("lp-old", 40.0))
        try refused(none, PyDict())
        try refused(none, Py.dict("project", Py.dict("name", "Empty")))
        try refused(none, Py.dict("project", ApiAirbagsTest.project(nil, nil)))
        try refused("There is no pending pallet loading plan.", Py.dict("project", old, "which", "pending"))
        try refused("There is no approved pallet loading plan.", Py.dict("project", new, "which", "approved"))
        try refused("That plan is not known: ask for the pending or the approved plan.", Py.dict("project", new, "which", "next"))
    }

    func testOptionsThatAreNoRangeAreRefusedInWords() throws {
        let project: PyDict = ApiAirbagsTest.project(ApiAirbagsTest.record("lp-new", 25.0), nil)
        let smallest: String = "The smallest gap that gets an airbag must be a length greater than 0."
        try refused(smallest, Py.dict("project", project, "min_gap_cm", 0))
        try refused(smallest, Py.dict("project", project, "min_gap_cm", -3.5))
        try refused("The largest gap one airbag fills must be a length greater than 0.",
                Py.dict("project", project, "max_gap_cm", "wide"))
        try refused("The largest gap one airbag fills must not be smaller than the smallest gap that gets an airbag.",
                Py.dict("project", project, "min_gap_cm", 30, "max_gap_cm", 20))
    }

    func testAProjectThatIsNoRecordCannotBeHandled() throws {
        let answer: PyDict = try call("wh_airbags", Py.dict("project", Py.listOf(1)))
        assertEquals(false, answer.get("ok"))
        XCTAssertTrue(jStr(answer.get("error")).hasPrefix("Something went wrong inside the application"), jStr(answer))
    }

    func testNothingIsStoredAndTheOtherMethodsAreAsTheyWere() throws {
        let project: PyDict = ApiAirbagsTest.project(ApiAirbagsTest.record("lp-new", 25.0), nil)
        _ = try call("wh_airbags", Py.dict("project", project))
        XCTAssertFalse(try jNeed(backend).dirty(), "asking for airbags is no change of the project")
        assertEquals("Unknown method 'wh_airbag'.", try call("wh_airbag", PyDict()).get("error"))
    }
}
