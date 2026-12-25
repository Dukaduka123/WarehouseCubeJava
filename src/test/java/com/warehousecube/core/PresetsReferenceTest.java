package com.warehousecube.core;

import com.warehousecube.testing.Golden;
import com.warehousecube.util.Py;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * The preset tables and the planner's constants against the reference
 * (parity/make_core_planner_golden.py, part "constants"): every key in its order, every number
 * exactly, whole numbers and floats told apart.
 */
class PresetsReferenceTest {

    private static final Map<String, Object> DATA = Golden.loadMap("core/planner_constants.json");

    @Test
    void presetTables() {
        Map<String, Object> actual = Py.dict(
                "IN", Presets.IN, "LB", Presets.LB, "TRAILER_PRESETS", Presets.TRAILER_PRESETS,
                "PRESET_KEYS", Presets.PRESET_KEYS, "PRESETS_BY_KEY", Presets.PRESETS_BY_KEY,
                "FREIGHT_TYPES", Presets.FREIGHT_TYPES, "ROTATIONS", Presets.ROTATIONS, "MODES", Presets.MODES);
        Golden.assertSame(DATA.get("presets"), actual, 0.0);
    }

    @Test
    void plannerConstants() {
        List<Object> checks = new ArrayList<>();
        for (Planner.Check c : Planner.CHECKS) {
            checks.add(Py.listOf(c.key(), c.label(), c.codes()));
        }
        Map<String, Object> actual = Py.dict(
                "FREIGHT_TYPE_KEYS", Planner.FREIGHT_TYPE_KEYS, "ROTATION_KEYS", Planner.ROTATION_KEYS,
                "AXES", Planner.AXES, "STRUCTURE_KINDS", Planner.STRUCTURE_KINDS,
                "SEARCH_MODES", Planner.SEARCH_MODES, "SEARCH_MODE_KEYS", Planner.SEARCH_MODE_KEYS,
                "OBJECTIVES", Planner.OBJECTIVES, "DEFAULT_SETTINGS", Planner.DEFAULT_SETTINGS,
                "MAX_TIME_LIMIT_S", Planner.MAX_TIME_LIMIT_S, "UNPLACED_REASONS", Planner.UNPLACED_REASONS,
                "TRUCK_DEFAULTS", Planner.TRUCK_DEFAULTS, "TRUCK_NUMBERS", Planner.TRUCK_NUMBERS,
                "STRUCTURE_NUMBERS", Planner.STRUCTURE_NUMBERS, "TRUCK_LABELS", Planner.TRUCK_LABELS,
                "LINE_DEFAULTS", Planner.LINE_DEFAULTS, "MAX_DIMENSION_CM", Planner.MAX_DIMENSION_CM,
                "MAX_WEIGHT_KG", Planner.MAX_WEIGHT_KG, "MAX_UNITS_PER_LINE", Planner.MAX_UNITS_PER_LINE,
                "MAX_UNITS", Planner.MAX_UNITS, "HASH_LINE_FIELDS", Planner.HASH_LINE_FIELDS,
                "HASH_TRUCK_FIELDS", Planner.HASH_TRUCK_FIELDS, "CHECKS", checks, "TOL", Checks.TOL);
        Golden.assertSame(DATA.get("planner"), actual, 0.0);
    }
}
