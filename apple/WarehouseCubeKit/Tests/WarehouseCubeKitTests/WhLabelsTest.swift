import Foundation
import XCTest
@testable import WarehouseCubeKit

final class WhLabelsTest: XCTestCase {
    func testStatusesHaveTheirWords() throws {
        try WhT.text("In Packing", WhLabels.PACKING_LABEL.get("in_packing"))
        try WhT.text("Packed", WhLabels.PACKING_LABEL.get("packed"))
        try WhT.tone(Tone.SUCCESS, WhLabels.LOADING_TONE.get("loaded"))
        try WhT.tone(Tone.DANGER, WhLabels.LOADING_TONE.get("exception"))
        XCTAssertEqual(WhLabels.LOADING_LABEL.keySet(), WhLabels.LOADING_TONE.keySet())
    }

    func testKindsHaveAColourALabelAndALook() throws {
        try WhT.texts(["loaded", "ready", "in_packing", "forecast", "loose", "consolidated"], JList<String>(WhLabels.KIND_COLOR.keySet()))
        XCTAssertEqual(WhLabels.KIND_COLOR.keySet(), WhLabels.KIND_LABEL.keySet())
        XCTAssertEqual(WhLabels.KIND_COLOR.keySet(), WhLabels.KIND_GLASS.keySet())
        try WhT.text("#2f9e6b", WhLabels.KIND_COLOR.get("loaded"))
        try WhT.text("Packed, ready to load", WhLabels.KIND_LABEL.get("ready"))
        try WhT.text("Consolidated pallet (confirm the transfers before loading)", WhLabels.KIND_LABEL.get("consolidated"))
        try assertEquals(true, WhLabels.KIND_GLASS.get("forecast"))
        try assertEquals(false, WhLabels.KIND_GLASS.get("loose"))
        try WhT.text("#b08a5a", WhLabels.DECK_COLOR)
        try WhT.text("#c2410c", WhLabels.UNVERIFIED)
    }

    func testWhatAUnitIsShownAs() throws {
        try WhT.text("ready", WhLabels.showKind(Py.dict("kind", "ready")))
        try WhT.text("loose", WhLabels.showKind(Py.dict("kind", "ready", "loose", true)))
        try WhT.text("consolidated", WhLabels.showKind(Py.dict("kind", "ready", "consolidation", Py.dict("id", "c1"))))
        try WhT.text("loaded", WhLabels.showKind(Py.dict("kind", "loaded", "loose", true)))
        try WhT.text("loaded", WhLabels.showKind(Py.dict("kind", "ready", "loose", true), "loaded"))
        try WhT.text("in_packing", WhLabels.showKind(Py.dict("kind", "ready"), "in_packing"))
        try WhT.text("loose", WhLabels.showKind(Py.dict("kind", "ready", "loose", true, "consolidation", "c1"), "forecast"))
    }

    func testPositionsInTheLoadersWords() throws {
        try WhT.text("No position", WhLabels.positionText(Py.dict("placed", false, "x", 100.0, "y", 0.0), "cm"))
        try WhT.text("No position", WhLabels.positionText(Py.dict("placed", true, "x", nil, "y", 0.0), "cm"))
        try WhT.text("On the floor, 100 cm from the front wall, 20 cm from the left wall",
                WhLabels.positionText(Py.dict("placed", true, "x", 100.0, "y", 20.0), "cm"))
        try WhT.text("ON TOP OF PLT-001 (100 cm from the front wall, 20 cm from the left wall)",
                WhLabels.positionText(Py.dict("placed", true, "x", 100.0, "y", 20.0, "on", "PLT-001"), "cm"))
    }

    func testGrossWeights() throws {
        try WhT.text("not known", WhLabels.grossText(nil, "kg"))
        try WhT.text("250 kg", WhLabels.grossText(250.0, "kg"))
    }

    func testWordsOfACalculation() throws {
        try WhT.text("Planning the load…", PlannerLogic.jobText(WhJob("j", "plan", Py.dict(), false)))
        try WhT.text("Consolidating…", PlannerLogic.jobText(WhJob("j", "consolidate", Py.dict("progress", 0.0), false)))
        try WhT.text("Placing pallets (42%)", PlannerLogic.jobText(WhJob("j", "plan", Py.dict("stage", "Placing pallets", "progress", 0.42), false)))
        try WhT.text("Consolidating… (100%)", PlannerLogic.jobText(WhJob("j", "consolidate", Py.dict("stage", "", "progress", 1.0), false)))
    }
}
