import Foundation
import XCTest
@testable import WarehouseCubeKit

/** The words and decisions of the results panel. */
final class ResultsModelTest: XCTestCase {
    private typealias Row = ResultsModel.UnplacedRow
    private typealias Block = ResultsModel.WeightBlock

    private let none = JList<PyDict>()

    private func assertRow(_ expected: Row, _ actual: Row, file: StaticString = #filePath, line: UInt = #line) {
        XCTAssertTrue(expected.equals(actual), [actual.key, actual.sku, actual.description, actual.dims, actual.weight].joined(separator: " "),
                file: file, line: line)
    }

    func testTheTitleNamesTheTruckOfThePlan() throws {
        assertEquals("Results", try ResultsModel.title(nil))
        assertEquals("Results · Truck 2", try ResultsModel.title(Docs.of("load_number", 2)))
        assertEquals("Results · Truck 1", try ResultsModel.title(Docs.of("load_number", 1.0)))
        assertEquals("The optimization is running…", ResultsModel.emptyText(true))
        assertEquals("Add a truck, import the freight and click Optimize Load. The result appears here.", ResultsModel.emptyText(false))
        assertEquals("Cube utilization", ResultsModel.cubeLabel(Docs.of("edited", false)))
        assertEquals("Cube utilization · adjusted by hand", ResultsModel.cubeLabel(Docs.of("edited", true)))
    }

    func testTheWeightBlockFollowsWhatIsKnown() throws {
        XCTAssertEqual(Block.UTILIZATION,
                ResultsModel.weightBlock(Docs.of("payload_utilization", 0.4, "weight_status", "known", "geometry_only", false)))
        XCTAssertEqual(Block.NO_LIMIT,
                ResultsModel.weightBlock(Docs.of("payload_utilization", nil, "weight_status", "known", "geometry_only", false)))
        XCTAssertEqual(Block.GEOMETRY_ONLY,
                ResultsModel.weightBlock(Docs.of("payload_utilization", 0.4, "weight_status", "partial", "geometry_only", true)))
        XCTAssertEqual(Block.GEOMETRY_ONLY,
                ResultsModel.weightBlock(Docs.of("payload_utilization", nil, "weight_status", "unknown", "geometry_only", false)))
        XCTAssertEqual(Block.GEOMETRY_ONLY,
                ResultsModel.weightBlock(Docs.of("payload_utilization", 0.4, "weight_status", "known", "geometry_only", true)))
        XCTAssertTrue(ResultsModel.weightsKnown(Docs.of("weight_status", "known", "geometry_only", false)))
        XCTAssertFalse(ResultsModel.weightsKnown(Docs.of("weight_status", "partial", "geometry_only", false)))
    }

    func testTheGeometryNoticeSaysHowManyWeightsAreMissing() throws {
        assertEquals("No loaded unit has a known weight, so payload, stacking weight and weight distribution were not checked.",
                ResultsModel.geometryText(Docs.of("weight_status", "unknown", "unknown_weight_units", 40)))
        assertEquals("1 loaded unit has no known weight, so payload, stacking weight and weight distribution were not checked.",
                ResultsModel.geometryText(Docs.of("weight_status", "partial", "unknown_weight_units", 1)))
        assertEquals("1,204 loaded units have no known weight, so payload, stacking weight and weight distribution were not checked.",
                ResultsModel.geometryText(Docs.of("weight_status", "partial", "unknown_weight_units", 1204)))
        assertEquals("Geometry-only plan — weights not verified", ResultsModel.GEOMETRY_TITLE)
    }

    func testWeightsAreWrittenInTheUnitOnScreen() throws {
        let sum: PyDict = Docs.of("loaded_weight_kg", 1000, "max_payload_kg", 20411.65665, "weight_status", "known")
        assertEquals("2,205 lb of 45,000 lb payload", try ResultsModel.payloadLine(sum, "lb"))
        assertEquals("2,205 lb", try ResultsModel.loadedWeightText(sum, "lb"))
        assertEquals("unknown", try ResultsModel.loadedWeightText(Docs.of("loaded_weight_kg", nil), "lb"))
        XCTAssertFalse(ResultsModel.knownPartOnly(sum))
        XCTAssertTrue(ResultsModel.knownPartOnly(Docs.of("weight_status", "partial", "loaded_weight_kg", 5)))
        XCTAssertFalse(ResultsModel.knownPartOnly(Docs.of("weight_status", "partial", "loaded_weight_kg", nil)))
    }

    func testTheRemainingPayloadSaysWhyItIsMissing() throws {
        assertEquals("1,000 kg", try ResultsModel.remainingPayloadText(Docs.of("remaining_payload_kg", 1000, "max_payload_kg", 5000), "kg"))
        assertEquals("no limit set", try ResultsModel.remainingPayloadText(Docs.of("remaining_payload_kg", nil, "max_payload_kg", nil), "kg"))
        assertEquals("not verified", try ResultsModel.remainingPayloadText(Docs.of("remaining_payload_kg", nil, "max_payload_kg", 5000), "kg"))
    }

    func testSharesAreWholePercentAndTheBarStaysInsideItsTrack() throws {
        assertEquals("48%", ResultsModel.share(48.4))
        assertEquals("53%", ResultsModel.share(52.6))
        XCTAssertEqual(0.484, ResultsModel.shareWidth(48.4), accuracy: 1e-9)
        XCTAssertEqual(1.0, ResultsModel.shareWidth(140.0))
        XCTAssertEqual(0.0, ResultsModel.shareWidth(-3.0))
        assertEquals("Front / rear: Front 48 percent, Rear 52 percent", ResultsModel.splitLabel("Front / rear", "Front", 48.4, "Rear", 51.6))
    }

    func testAnAxleEstimateNamesItsLimitWhenThereIsOne() throws {
        assertEquals("1,000 kg", try ResultsModel.axleText(1000.0, nil, "kg"))
        assertEquals("1,000 kg of 5,400 kg", try ResultsModel.axleText(1000.0, 5400.0, "kg"))
    }

    func testTheRunIsDescribedByItsStrategy() throws {
        assertEquals("–", ResultsModel.strategyText(Docs.of("strategy", "")))
        assertEquals("–", ResultsModel.strategyText(Docs.of()))
        assertEquals("walls, by volume", ResultsModel.strategyText(Docs.of("strategy", "walls, by volume")))
        assertEquals("12 of 1,600", ResultsModel.strategiesTried(Docs.of("variants_run", 12, "variants_total", 1600)))
    }

    func testACheckPassesFailsOrDoesNotApply() throws {
        let pass: PyDict = Docs.of("applies", true, "ok", true, "problems", 0)
        let fail: PyDict = Docs.of("applies", true, "ok", false, "problems", 1203)
        let failNoCount: PyDict = Docs.of("applies", true, "ok", false, "problems", 0)
        let na: PyDict = Docs.of("applies", false, "ok", true, "problems", 0)
        assertEquals("pass", ResultsModel.checkState(pass))
        assertEquals("fail", ResultsModel.checkState(fail))
        assertEquals("na", ResultsModel.checkState(na))
        assertEquals("Pass", ResultsModel.checkWord(pass))
        assertEquals("Fail (1,203)", ResultsModel.checkWord(fail))
        assertEquals("Fail", ResultsModel.checkWord(failNoCount))
        assertEquals("Not applicable", ResultsModel.checkWord(na))
    }

    func testOnlyTheFirstHundredViolationsAreListed() throws {
        let few = JList<PyDict>.of(Docs.of("step", 4, "message", "Overlaps the unit of step 2."), Docs.of("step", nil, "message", "Too heavy."))
        assertEquals(JList<String>.of("Step 4: Overlaps the unit of step 2.", "Too heavy."), try ResultsModel.violationLines(few))
        assertEquals("2 violations", ResultsModel.violationsTitle(few))
        assertEquals("1 violation", ResultsModel.violationsTitle(few.subList(0, 1)))
        let many = JList<PyDict>()
        for i in 0..<1350 {
            many.add(Docs.of("step", i, "message", "m"))
        }
        let lines: JList<String> = try ResultsModel.violationLines(many)
        XCTAssertEqual(101, lines.size())
        assertEquals("Step 99: m", try lines.getChecked(99))
        assertEquals("and 1,250 more", try lines.getChecked(100))
        XCTAssertEqual(100, try ResultsModel.violationLines(many.subList(0, 100)).size())
    }

    func testAWarningLeadsWithItsSeverityAndStep() throws {
        assertEquals("Problem · step 12: ", try ResultsModel.warningLead(Docs.of("severity", "danger", "step", 12)))
        assertEquals("Warning: ", try ResultsModel.warningLead(Docs.of("severity", "warning", "step", nil)))
        assertEquals("Note: ", try ResultsModel.warningLead(Docs.of("severity", "info")))
        assertEquals("Note: ", try ResultsModel.warningLead(Docs.of("severity", "something else")))
        assertEquals("info", ResultsModel.severity(Docs.of()))
        assertEquals("text-danger-fg", ResultsModel.severityClass("danger"))
        assertEquals("text-warning-fg", ResultsModel.severityClass("warning"))
        assertEquals("text-muted-foreground", ResultsModel.severityClass("info"))
    }

    func testOnePlanListsWhatItCouldNotTakeFromItsOwnCopyOfTheFreight() throws {
        let crate: PyDict = Docs.of("sku", "A-1", "name", "", "description", "Crate", "length_cm", 100, "width_cm", 50, "height_cm", 40, "weight_kg", 10)
        let drum: PyDict = Docs.of("sku", "", "name", "Drum", "description", "ignored", "length_cm", 60, "width_cm", 60, "height_cm", 90, "weight_kg", nil)
        let unplaced: PyList = Docs.listOf(
                Docs.of("line", 1, "count", 3, "reason_text", "No room left"),
                Docs.of("line", 0, "count", 2, "reason_text", nil),
                Docs.of("line", 7, "count", 1, "reason_text", "Gone"))
        let plan: PyDict = Docs.of("lines", Docs.listOf(crate, drum), "unplaced", unplaced)
        let rows: JList<Row> = try ResultsModel.unplacedRows(plan, none, none, false, "cm", "kg")
        XCTAssertEqual(3, rows.size())
        assertRow(Row("1|0", "", "Drum", 3.0, "60 × 60 × 90 cm", "unknown", "No room left"), rows.get(0))
        assertEquals("–", ResultsModel.skuText(rows.get(0)))
        assertRow(Row("0|1", "A-1", "Crate", 2.0, "100 × 50 × 40 cm", "10 kg", nil), rows.get(1))
        assertEquals("A-1", ResultsModel.skuText(rows.get(1)))
        assertRow(Row("7|2", "", "", 1.0, "–", "–", "Gone"), rows.get(2))
        XCTAssertEqual(6.0, ResultsModel.unplacedTotal(rows))
        assertEquals("Freight not loaded", ResultsModel.unplacedTitle(false))
    }

    func testSeveralPlansListWhatIsLeftAfterTheLastTruck() throws {
        let lines = JList<PyDict>.of(
                Docs.of("id", "f1", "sku", "A-1", "name", "Crate", "length_cm", 100, "width_cm", 50, "height_cm", 40, "weight_kg", 10))
        let remaining = JList<PyDict>.of(
                Docs.of("line_id", "f1", "count", 4, "reason_text", "No truck left"), Docs.of("line_id", "gone", "count", 2, "reason_text", nil))
        // the plan's own list is not looked at
        let plan: PyDict = Docs.of("lines", PyList(), "unplaced", Docs.listOf(Docs.of("line", 0, "count", 99)))
        let rows: JList<Row> = try ResultsModel.unplacedRows(plan, lines, remaining, true, "cm", "kg")
        XCTAssertEqual(2, rows.size())
        assertRow(Row("f1|0", "A-1", "Crate", 4.0, "100 × 50 × 40 cm", "10 kg", "No truck left"), rows.get(0))
        assertRow(Row("gone|1", "", "Freight no longer in the list", 2.0, "–", "–", nil), rows.get(1))
        XCTAssertEqual(6.0, ResultsModel.leftBehind(remaining))
        XCTAssertEqual(0.0, ResultsModel.leftBehind(none))
        assertEquals("Freight not loaded on any truck", ResultsModel.unplacedTitle(true))
        XCTAssertTrue(try ResultsModel.unplacedRows(Docs.of(), none, none, false, "cm", "kg").isEmpty())
    }

    func testTheAdjustButtonSwitchesBetweenLookingAndAdjusting() throws {
        assertEquals("Adjust manually", ResultsModel.adjustLabel("view"))
        assertEquals("Finish adjusting", ResultsModel.adjustLabel("adjust"))
        assertEquals("adjust", ResultsModel.adjustTarget("view"))
        assertEquals("adjust", ResultsModel.adjustTarget("loading"))
        assertEquals("view", ResultsModel.adjustTarget("adjust"))
        let plan: PyDict = Docs.of("unplaced", Docs.listOf(Docs.of("line", 0, "count", 1)), "lines", Docs.listOf(Docs.of("sku", "x")))
        let rows: JList<Row> = try ResultsModel.unplacedRows(plan, none, none, false, "cm", "kg")
        XCTAssertEqual(1, rows.size())
        XCTAssertNil(rows.get(0).reason)
        assertEquals("Trailer loads are not fleet size: one truck can make several of these trips. This counts the loads needed, not how many vehicles to send.",
                ResultsModel.FLEET_NOTE)
    }
}
