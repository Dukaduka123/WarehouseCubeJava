import Foundation
import XCTest
@testable import WarehouseCubeKit

final class WhResultsModelTest: XCTestCase {
    private static let TOTALS: PyDict = Py.dict("boxes", 86, "on_pallets", 66, "packed_not_on_pallet", 20, "in_packing", 0, "packed", 86,
            "pallets", 6, "pallets_packed", 6, "pallets_in_packing", 0, "pallets_loaded", 2, "pallets_exception", 0, "simulated_pallets", 0)

    func testEveryBoxIsAccountedFor() throws {
        try WhT.text("Every box is accounted for: 86 on the manifest = 66 on pallets + 20 packed on no pallet + 0 still in packing.",
                WhResultsModel.accounted(WhResultsModelTest.TOTALS))
    }

    func testPackingAndPallets() throws {
        let f: JList<WhResultsModel.Figure> = try WhResultsModel.packing(WhResultsModelTest.TOTALS)
        try assertEquals(Py.listOf("Boxes", "Packed", "In Packing", "Pallets", "Pallets loaded", "Exceptions"), PyList(f.a.map { (x: WhResultsModel.Figure) -> Any? in x.label }))
        try WhT.record(WhResultsModel.Figure("Boxes", "86", nil, nil, "res-boxes"), f.get(0))
        try WhT.record(WhResultsModel.Figure("Packed", "86", Format.percent(1.0), Tone.SUCCESS, nil), f.get(1))
        try WhT.null(f.get(2).tone)
        try WhT.text("6 packed · 0 in packing", f.get(3).note)
        try WhT.tone(Tone.SUCCESS, f.get(4).tone)
        try WhT.null(f.get(5).tone)
        let other: PyDict = Py.dict("boxes", 0, "packed", 0, "in_packing", 3, "pallets_exception", 1, "pallets_loaded", 0, "simulated_pallets", 2)
        let g: JList<WhResultsModel.Figure> = try WhResultsModel.packing(other)
        try WhT.null(g.get(1).note, "no share of nothing")
        try WhT.tone(Tone.WARNING, g.get(2).tone)
        try WhT.null(g.get(4).tone)
        try WhT.tone(Tone.DANGER, g.get(5).tone)
        try WhT.null(WhResultsModel.simulated(WhResultsModelTest.TOTALS))
        try WhT.text("2 of the pallets are SIMULATED picking, not recorded pallets. Figures that include them describe a simulation.",
                WhResultsModel.simulated(other))
    }

    func testConsolidation() throws {
        let c: PyDict = Py.dict("confirmed_eliminated", 2, "confirmed_plans", 1, "boxes_transferred", 28, "proposed_eliminated", 0,
                "proposed_plans", 0, "boxes_to_transfer", 4, "handling_minutes_estimate", 3)
        let f: JList<WhResultsModel.Figure> = try WhResultsModel.consolidation(c)
        try WhT.record(WhResultsModel.Figure("Pallets eliminated (confirmed)", "2", "1 consolidation(s) carried out · 28 boxes moved", Tone.SUCCESS, nil),
                f.get(0))
        try WhT.record(WhResultsModel.Figure("Pallets that would be eliminated (proposed)", "0", "0 open plan(s) · not carried out", nil, nil), f.get(1))
        try WhT.record(WhResultsModel.Figure("Boxes still to transfer", "4", "about 3 min by hand (assumption)", nil, nil), f.get(2))
        c.put("boxes_to_transfer", 0)
        try WhT.null(WhResultsModel.consolidation(c).get(2).note)
    }

    func testThePlanInWords() throws {
        try WhT.text("Approved plan, version 2", WhResultsModel.planPill(Py.dict("valid", true, "version", 2)))
        try WhT.text("FAILED validation", WhResultsModel.planPill(Py.dict("valid", false, "version", 2)))
        try WhT.text("Plan by Truck", WhResultsModel.planMode(Py.dict("mode", "by_truck")))
        try WhT.text("Plan by Packed Status", WhResultsModel.planMode(Py.dict("mode", "by_packed", "reserve", false)))
        try WhT.text("Plan by Packed Status with reserved space", WhResultsModel.planMode(Py.dict("mode", "by_packed", "reserve", true)))
    }

    private static func metrics() -> PyDict {
        return Py.dict("boxes", Py.dict("actual", 16, "loadable_now", 86, "forecast_final", 86),
                "product_volume_m3", Py.dict("actual", 1.0, "loadable_now", 5.0, "forecast_final", 6.0),
                "product_cube", Py.dict("actual", 0.011, "loadable_now", 0.05, "forecast_final", 0.06),
                "envelope_cube", Py.dict("actual", 0.02, "loadable_now", 0.1, "forecast_final", 0.12),
                "placed_pallets", 5, "planned_pallets", 5, "unplaced_pallets", 0, "confirmed_loaded_now", 2, "remaining_to_load_now", 3,
                "reserved_positions", 0, "stacks", 1, "unverified_stacks", 0, "forecast_stacks", 0, "floor_positions", 4, "floor_utilization", 0.2,
                "remaining_length_cm", 1200.0, "remaining_volume_m3", 80.0, "weight_status", "known", "loaded_weight_kg", 900.0, "payload_utilization", nil,
                "front_rear", Py.dict("front_pct", 60.4, "rear_pct", 39.6), "left_right", nil)
    }

    func testTheTableOfThree() throws {
        let rows: JList<WhResultsModel.Three> = try WhResultsModel.table(WhResultsModelTest.metrics(), "cm")
        try WhT.record(WhResultsModel.Three("Boxes", nil, "16", "86", "86"), rows.get(0))
        try WhT.record(WhResultsModel.Three("Product volume", "boxes only, each counted once", Units.formatVolume(1.0, "cm"), Units.formatVolume(5.0, "cm"),
                Units.formatVolume(6.0, "cm")), rows.get(1))
        try WhT.text("Product cube utilization", rows.get(2).label)
        try WhT.text(Format.percent(0.011, 1), rows.get(2).actual)
        try WhT.text("Pallet outline cube utilization", rows.get(3).label)
        try WhT.text("pallet outlines ÷ usable trailer volume: includes the pallets themselves and the air inside their outlines", rows.get(3).note)
    }

    func testTheTrailerFigures() throws {
        let f: JList<WhResultsModel.Figure> = try WhResultsModel.trailer(WhResultsModelTest.metrics(), "cm", "kg")
        try assertEquals(Py.listOf("Pallets with a position", "Confirmed loaded", "Reserved positions", "Double stacks", "Floor positions",
                "Length left at the doors", "Weight", "Front / rear", "Left / right"), PyList(f.a.map { (x: WhResultsModel.Figure) -> Any? in x.label }))
        try WhT.record(WhResultsModel.Figure("Pallets with a position", "5 of 5", nil, nil, nil), f.get(0))
        try WhT.record(WhResultsModel.Figure("Confirmed loaded", "2", "3 ready pallets still to load", Tone.SUCCESS, "res-confirmed"), f.get(1))
        try WhT.text("all verified", f.get(3).note)
        try WhT.text(Format.percent(0.2) + " of the floor", f.get(4).note)
        try WhT.text(Units.formatVolume(80.0, "cm") + " free", f.get(5).note)
        try WhT.text("no payload limit entered", f.get(6).note)
        try WhT.text("60 / 40%", f.get(7).value)
        try WhT.text("–", f.get(8).value)
        let m: PyDict = WhResultsModelTest.metrics()
        m.put("unverified_stacks", 1)
        m.put("weight_status", "unknown")
        m.put("unplaced_pallets", 2)
        let g: JList<WhResultsModel.Figure> = try WhResultsModel.trailer(m, "cm", "kg")
        try WhT.tone(Tone.WARNING, g.get(0).tone)
        try WhT.text("1 UNVERIFIED", g.get(3).note)
        try WhT.tone(Tone.DANGER, g.get(3).tone)
        try WhT.text("not verified", g.get(6).value)
        m.put("unverified_stacks", 0)
        m.put("forecast_stacks", 2)
        try WhT.text("2 forecast", WhResultsModel.trailer(m, "cm", "kg").get(3).note)
    }

    func testPalletsWithoutAPosition() throws {
        let plan: PyDict = Py.dict("unplaced", Py.listOf(Py.dict("label", "A", "reason_text", nil), Py.dict("label", "B", "reason_text", "too tall")),
                "excluded", Py.listOf(Py.dict("label", "C", "reason", "on hold")))
        try WhT.yes(WhResultsModel.hasLeftOut(plan))
        try WhT.no(WhResultsModel.hasLeftOut(Py.dict("unplaced", Py.listOf(), "excluded", Py.listOf())))
        let rows: JList<JList<String>> = try WhResultsModel.leftOut(plan)
        try WhT.text("A: no room", rows.get(0).get(0) + rows.get(0).get(1))
        try WhT.text("B: too tall", rows.get(1).get(0) + rows.get(1).get(1))
        try WhT.text("C (not planned): on hold", rows.get(2).get(0) + rows.get(2).get(1))
    }

    func testBoxByBoxPlans() throws {
        try WhT.text("This project also has 1 box-by-box plan: their results are in the ", WhResultsModel.boxPlans(1))
        try WhT.text("This project also has 3 box-by-box plans: their results are in the ", WhResultsModel.boxPlans(3))
    }
}
