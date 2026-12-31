import Foundation
import XCTest
@testable import WarehouseCubeKit

final class PlannerModelTest: XCTestCase {
    func testTheCountsUnderThePlanningMode() throws {
        let totals: PyDict = Py.dict("pallets_packed", 6, "pallets_in_packing", 1, "pallets_loaded", 2, "boxes", 86, "on_pallets", 66)
        try WhT.text("6 pallets packed · 1 in packing · 2 loaded · 20 boxes on no pallet yet", PlannerModel.counts(totals))
        try WhT.text("1 pallet packed · 0 in packing · 0 loaded · 0 boxes on no pallet yet",
                PlannerModel.counts(Py.dict("pallets_packed", 1, "pallets_in_packing", 0, "pallets_loaded", 0, "boxes", 5, "on_pallets", 5)))
    }

    func testTheTruckInALine() throws {
        let truck: PyDict = Py.dict("length_cm", 1600.0, "width_cm", 250.0, "height_cm", 270.0, "max_payload_kg", 20000.0)
        try WhT.text(Units.formatDims(1600.0, 250.0, 270.0, "cm") + " inside · carries " + Units.formatWeight(20000.0, "kg"),
                PlannerModel.truckLine(truck, "cm", "kg"))
        truck.put("max_payload_kg", nil)
        try WhT.text(Units.formatDims(1600.0, 250.0, 270.0, "cm") + " inside", PlannerModel.truckLine(truck, "cm", "kg"))
    }

    func testTheModeAction() throws {
        try assertEquals(Py.dict("type", "load_mode", "mode", "by_packed", "reserve", true), PlannerModel.modeAction("by_packed", true))
    }

    func testTheVolumeGoalIsTypedInTheUnitOfTheProject() throws {
        try WhT.null(PlannerModel.goalValue("", "in"))
        try WhT.null(PlannerModel.goalValue("none", "in"))
        try WhT.null(PlannerModel.goalValue("0", "in"))
        try WhT.null(PlannerModel.goalValue("-5", "cm"))
        try WhT.number(60.0, PlannerModel.goalValue("60", "cm"))
        try WhT.number(2000 * PlannerModel.M3_PER_FT3, PlannerModel.goalValue("2000", "in"), 1e-9)
        try WhT.text("", PlannerModel.goalText(nil, "cm"))
        try WhT.text("60", PlannerModel.goalText(60.0, "cm"))
        try WhT.text("2000", PlannerModel.goalText(2000 * PlannerModel.M3_PER_FT3, "in").jReplace(",", ""))
        try WhT.no(PlannerModel.goalChanged(nil, nil))
        try WhT.yes(PlannerModel.goalChanged(nil, 60.0))
        try WhT.yes(PlannerModel.goalChanged(60.0, nil))
        try WhT.no(PlannerModel.goalChanged(60.0, 60.0))
        try WhT.yes(PlannerModel.goalChanged(61.0, 60.0))
    }

    func testWhichPlanIsOnScreen() throws {
        let approved: PyDict = Py.dict("id", "a", "version", 3)
        let pending: PyDict = Py.dict("id", "p")
        try WhT.null(PlannerModel.record(Py.dict("plan", nil, "pending", nil), "pending"))
        try WhT.same(approved, PlannerModel.record(Py.dict("plan", approved, "pending", nil), "pending"))
        try WhT.same(pending, PlannerModel.record(Py.dict("plan", nil, "pending", pending), "approved"))
        try WhT.same(pending, PlannerModel.record(Py.dict("plan", approved, "pending", pending), "pending"))
        try WhT.same(approved, PlannerModel.record(Py.dict("plan", approved, "pending", pending), "approved"))
        try WhT.text("New plan (not approved)", PlannerModel.showLabel("pending", Py.dict("plan", approved)))
        try WhT.text("Approved plan, version 3", PlannerModel.showLabel("approved", Py.dict("plan", approved)))
        try WhT.text("Plan the load", PlannerModel.planButton(false))
        try WhT.text("Replan the load", PlannerModel.planButton(true))
    }

    func testTheReviewNotice() throws {
        let wh: PyDict = Py.dict("review", Py.dict("needs_review", true, "reasons", Py.listOf("a", "b", "c")))
        try WhT.yes(PlannerModel.needsReview(wh, Py.dict("plan", Py.dict("id", "a"), "pending", nil)))
        try WhT.no(PlannerModel.needsReview(wh, Py.dict("plan", Py.dict("id", "a"), "pending", Py.dict("id", "p"))))
        try WhT.no(PlannerModel.needsReview(wh, Py.dict("plan", nil, "pending", nil)))
        try WhT.no(PlannerModel.needsReview(Py.dict("review", Py.dict("needs_review", false)), Py.dict("plan", Py.dict("id", "a"))))
        try WhT.texts(["a", "b"], PlannerModel.reviewReasons(wh, 2))
        try WhT.texts(["a", "b", "c"], PlannerModel.reviewReasons(wh, 6))
    }

    func testWhatARecordIs() throws {
        try WhT.text("New plan — not approved", PlannerModel.stateText(Py.dict("version", 2), true))
        try WhT.text("Approved plan, version 2", PlannerModel.stateText(Py.dict("version", 2), false))
        try WhT.yes(PlannerModel.modeLine(Py.dict("mode", "by_truck", "created_at", "2026-01-02T03:04:05")).hasPrefix("Plan by Truck · "))
        try WhT.yes(PlannerModel.modeLine(Py.dict("mode", "by_packed", "reserve", true, "created_at", "2026-01-02T03:04:05"))
                .hasPrefix("Plan by Packed Status, space reserved for incoming freight · "))
        try WhT.yes(PlannerModel.modeLine(Py.dict("mode", "by_packed", "reserve", false, "created_at", "2026-01-02T03:04:05"))
                .hasPrefix("Plan by Packed Status · "))
        try WhT.text("The 2 loaded pallets stay exactly where they are.", PlannerModel.loadedStay(Py.dict("loaded_pallets", 2)))
        try WhT.text("The 1 loaded pallet stay exactly where they are.", PlannerModel.loadedStay(Py.dict("loaded_pallets", 1)))
    }

    private static func record(_ goal: Bool, _ weightKnown: Bool) -> PyDict {
        let metrics: PyDict = Py.dict("placed_pallets", 5, "planned_pallets", 6, "unplaced_pallets", 1, "stacks", 2, "unverified_stacks", 0,
                "floor_positions", 3, "ready_pallets", 4, "loaded_pallets", 1, "reserved_positions", 0, "floor_utilization", 0.25,
                "remaining_length_cm", 1000.0, "product_volume_m3", Py.dict("actual", 1.0, "loadable_now", 5.0, "forecast_final", 6.0),
                "product_cube", Py.dict("actual", 0.01, "loadable_now", 0.05, "forecast_final", 0.06),
                "envelope_cube", Py.dict("actual", 0.02, "loadable_now", 0.1, "forecast_final", 0.12), "remaining_volume_m3", 88.0,
                "weight_status", weightKnown ? "known" : "unknown", "loaded_weight_kg", 1500.0, "payload_utilization", 0.075,
                "front_rear", Py.dict("front_pct", 57.6, "rear_pct", 42.4))
        if goal {
            metrics.put("volume_goal", Py.dict("goal_m3", 10.0, "planned_m3", 6.0, "reached", 0.6, "met", false, "short_m3", 4.0, "all_freight_m3", 12.0,
                    "trucks_at_goal", 1.2))
        }
        return Py.dict("metrics", metrics, "plan", Py.dict("summary", Py.dict("usable_volume_m3", 100.0), "validation", Py.dict("checks", Py.listOf(
                Py.dict("ok", true, "applies", true, "label", "Inside the truck", "note", ""),
                Py.dict("ok", true, "applies", false, "label", "Weight", "note", "not known"),
                Py.dict("ok", false, "applies", true, "label", "Support", "note", "PLT-001 hangs over")))))
    }

    func testFiguresOfARecord() throws {
        let f: JList<PlannerModel.Figure> = try PlannerModel.figures(PlannerModelTest.record(false, true), "cm", "kg")
        try assertEquals(Py.listOf("Pallets with a position", "Double stacks", "Ready to load now", "Floor used", "Volume used (boxes only)",
                "Volume used (pallet outlines)", "Volume free", "Trailer volume (usable)", "Weight", "Balance front / rear"),
                PyList(f.a.map { (x: PlannerModel.Figure) -> Any? in x.label }))
        try WhT.record(PlannerModel.Figure("Pallets with a position", "5 of 6", nil, Tone.WARNING, "plan-placed"), f.get(0))
        try WhT.record(PlannerModel.Figure("Double stacks", "2", "3 floor positions", nil, "plan-stacks"), f.get(1))
        try WhT.text("1 loaded · 0 reserved", f.get(2).note)
        try WhT.text(Units.formatLength(1000.0, "cm") + " of length left", f.get(3).note)
        try WhT.text(Units.formatVolume(6.0, "cm"), f.get(4).value)
        try WhT.text("plan-product-cube", f.get(4).tid)
        try WhT.text(Units.formatVolume(12.0, "cm"), f.get(5).value)
        try WhT.text(Units.formatVolume(88.0, "cm"), f.get(6).value)
        try WhT.text(Units.formatVolume(100.0, "cm"), f.get(7).value)
        try WhT.text(Units.formatWeight(1500.0, "kg"), f.get(8).value)
        try WhT.null(f.get(8).tone)
        try WhT.text("58 / 42%", f.get(9).value)
    }

    func testTheVolumeGoalAndUnknownWeights() throws {
        let f: JList<PlannerModel.Figure> = try PlannerModel.figures(PlannerModelTest.record(true, false), "cm", "kg")
        try WhT.whole(11, f.size())
        let goal: PlannerModel.Figure = try f.get(4)
        try WhT.text("Volume goal " + Units.formatVolume(10.0, "cm"), goal.label)
        try WhT.text("plan-volume-goal", goal.tid)
        try WhT.tone(Tone.WARNING, goal.tone)
        try WhT.yes((goal.note ?? "").hasPrefix(Units.formatVolume(4.0, "cm") + " short · all freight " + Units.formatVolume(12.0, "cm") + " = 1.20 trucks at the goal"))
        try WhT.text("not verified", f.get(9).value)
        try WhT.text("some gross weights are not known", f.get(9).note)
        try WhT.tone(Tone.WARNING, f.get(9).tone)
        try WhT.text("–", PlannerModel.balance(nil, "a", "b"))
    }

    func testTheChecksOfAPlan() throws {
        let checks: JList<PlannerModel.CheckLine> = try PlannerModel.checks(PlannerModelTest.record(false, true))
        try WhT.record(PlannerModel.CheckLine("✓ Inside the truck", "muted"), checks.get(0))
        try WhT.record(PlannerModel.CheckLine("– Weight (not verified): not known", "warning"), checks.get(1))
        try WhT.record(PlannerModel.CheckLine("✗ Support: PLT-001 hangs over", "danger"), checks.get(2))
    }

    func testWarningsWithoutTheMerelyInformative() throws {
        let warnings: PyList = Py.listOf(Py.dict("severity", "info", "message", "i"), Py.dict("severity", "danger", "message", "d"),
                Py.dict("severity", "warning", "message", "w"), Py.dict("severity", "warning", "message", "w2"))
        try WhT.texts(["d", "w"], WhT.each(PlannerModel.warnings(warnings, 2), "message"))
        try WhT.tone(Tone.DANGER, PlannerModel.warningTone(WhT.at(warnings, 1)))
        try WhT.tone(Tone.WARNING, PlannerModel.warningTone(WhT.at(warnings, 2)))
    }

    func testWhatWasLeftOut() throws {
        try WhT.no(PlannerModel.hasLeftOut(Py.dict("excluded", Py.listOf(), "unverified", Py.listOf(), "waiting_in_packing", 0)))
        try WhT.yes(PlannerModel.hasLeftOut(Py.dict("excluded", Py.listOf(), "unverified", Py.listOf(), "waiting_in_packing", 2)))
        try WhT.yes(PlannerModel.hasLeftOut(Py.dict("excluded", Py.listOf(Py.dict("label", "X")), "unverified", Py.listOf())))
        try WhT.text("2 pallets still in packing: not planned in this mode.", PlannerModel.waitingText(Py.dict("waiting_in_packing", 2)))
    }

    func testTheUnitsInLoadingOrder() throws {
        let a: PyDict = Py.dict("label", "A", "step", 2, "kind", "ready", "placed", true)
        let b: PyDict = Py.dict("label", "B", "step", nil, "kind", "ready", "placed", false, "reason_text", nil, "gross_kg", nil)
        let c: PyDict = Py.dict("label", "C", "step", 1, "kind", "loaded", "placed", true)
        try WhT.texts(["C", "A", "B"], WhT.each(PlannerModel.ordered(Py.dict("units", Py.listOf(a, b, c))), "label"))
        try WhT.text("–", PlannerModel.stepText(b))
        try WhT.text("2", PlannerModel.stepText(a))
        try WhT.text("Not placed: no room · " + WhLabels.grossText(nil, "kg"), PlannerModel.unitLine(b, "cm", "kg"))
        b.put("reason_text", "too tall")
        try WhT.text("Not placed: too tall · " + WhLabels.grossText(nil, "kg"), PlannerModel.unitLine(b, "cm", "kg"))
        try WhT.text(WhLabels.KIND_LABEL.get("loaded"), PlannerModel.unitKindText(c))
        let loose: PyDict = Py.dict("label", "L", "loose", true, "kind", "loose", "contents", Py.listOf(Py.dict("sku", "", "name", "Drum")))
        try WhT.text((WhLabels.KIND_LABEL.get("loose") ?? "") + ": Drum", PlannerModel.unitKindText(loose))
        try WhT.texts(["w1", "w2"], PlannerModel.unitWarnings(Py.dict("warnings", Py.listOf("w1", "w2", "w3"))))
    }

    func testAVersionOfTheHistory() throws {
        let v: PyDict = Py.dict("n", 2, "at", "2026-01-02T03:04:05", "reason", "Replanned", "placed_pallets", 5, "planned_pallets", 6,
                "stacks", 1, "summary", "1 pallet moved")
        try WhT.yes(PlannerModel.versionTitle(v).hasPrefix("Version 2 · "))
        try WhT.text("Replanned · 5 of 6 pallets, 1 stacks · 1 pallet moved", PlannerModel.versionLine(v))
    }
}
