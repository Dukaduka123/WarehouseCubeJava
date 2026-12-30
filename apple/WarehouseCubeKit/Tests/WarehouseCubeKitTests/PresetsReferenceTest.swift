import Foundation
import XCTest
@testable import WarehouseCubeKit

/**
 * The preset tables and the planner's constants against the reference
 * (parity/make_core_planner_golden.py, part "constants"): every key in its order, every number
 * exactly, whole numbers and floats told apart.
 */
final class PresetsReferenceTest: XCTestCase {

    // PORT: a constant in Java, read when the class is loaded. Reading a file can fail, which a
    // `static let` cannot say, so it is a function here.
    private static func DATA() throws -> PyDict {
        return try Golden.loadMap("core/planner_constants.json")
    }

    func testPresetTables() throws {
        let data: PyDict = try PresetsReferenceTest.DATA()
        let actual = PyDict()
        actual.put("IN", Presets.IN)
        actual.put("LB", Presets.LB)
        actual.put("TRAILER_PRESETS", Presets.TRAILER_PRESETS)
        actual.put("PRESET_KEYS", Presets.PRESET_KEYS)
        actual.put("PRESETS_BY_KEY", Presets.PRESETS_BY_KEY)
        actual.put("FREIGHT_TYPES", Presets.FREIGHT_TYPES)
        actual.put("ROTATIONS", Presets.ROTATIONS)
        actual.put("MODES", Presets.MODES)
        Golden.assertSame(data.get("presets"), actual, 0.0)
    }

    func testPlannerConstants() throws {
        let data: PyDict = try PresetsReferenceTest.DATA()
        let checks = PyList()
        for c in Planner.CHECKS {
            checks.add(Py.listOf(c.key, c.label, c.codes))
        }
        let actual = PyDict()
        actual.put("FREIGHT_TYPE_KEYS", Planner.FREIGHT_TYPE_KEYS)
        actual.put("ROTATION_KEYS", Planner.ROTATION_KEYS)
        actual.put("AXES", Planner.AXES)
        actual.put("STRUCTURE_KINDS", Planner.STRUCTURE_KINDS)
        actual.put("SEARCH_MODES", Planner.SEARCH_MODES)
        actual.put("SEARCH_MODE_KEYS", Planner.SEARCH_MODE_KEYS)
        actual.put("OBJECTIVES", Planner.OBJECTIVES)
        actual.put("DEFAULT_SETTINGS", Planner.DEFAULT_SETTINGS)
        actual.put("MAX_TIME_LIMIT_S", Planner.MAX_TIME_LIMIT_S)
        actual.put("UNPLACED_REASONS", Planner.UNPLACED_REASONS)
        actual.put("TRUCK_DEFAULTS", Planner.TRUCK_DEFAULTS)
        actual.put("TRUCK_NUMBERS", Planner.TRUCK_NUMBERS)
        actual.put("STRUCTURE_NUMBERS", Planner.STRUCTURE_NUMBERS)
        actual.put("TRUCK_LABELS", Planner.TRUCK_LABELS)
        actual.put("LINE_DEFAULTS", Planner.LINE_DEFAULTS)
        actual.put("MAX_DIMENSION_CM", Planner.MAX_DIMENSION_CM)
        actual.put("MAX_WEIGHT_KG", Planner.MAX_WEIGHT_KG)
        actual.put("MAX_UNITS_PER_LINE", Planner.MAX_UNITS_PER_LINE)
        actual.put("MAX_UNITS", Planner.MAX_UNITS)
        actual.put("HASH_LINE_FIELDS", Planner.HASH_LINE_FIELDS)
        actual.put("HASH_TRUCK_FIELDS", Planner.HASH_TRUCK_FIELDS)
        actual.put("CHECKS", checks)
        actual.put("TOL", Checks.TOL)
        Golden.assertSame(data.get("planner"), actual, 0.0)
    }
}
