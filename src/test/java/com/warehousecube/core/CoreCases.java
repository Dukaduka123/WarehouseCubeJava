package com.warehousecube.core;

import static org.junit.jupiter.api.Assertions.assertTrue;

import com.warehousecube.engine.ItemType;
import com.warehousecube.engine.Obstacle;
import com.warehousecube.engine.PackOptions;
import com.warehousecube.engine.Truck;
import com.warehousecube.testing.Golden;
import com.warehousecube.util.Json;
import com.warehousecube.util.Py;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Shared by the reference tests of the planner: how an outcome is recorded and compared, and the
 * document forms of the engine's types that the reference files use
 * (parity/make_core_planner_golden.py).
 */
final class CoreCases {
    private CoreCases() {
    }

    /**
     * What a call does, in the form of the reference files: {@code result}, {@code plan_error}
     * (a refusal with a message for the user), {@code value_error} (a refusal by the engine) or
     * {@code crash} (any other failure).
     */
    static Map<String, Object> outcome(Supplier<Object> call) {
        try {
            return Py.dict("result", call.get());
        } catch (Planner.PlanError e) {
            return Py.dict("plan_error", e.getMessage());
        } catch (NumberFormatException e) {
            return Py.dict("crash", "NumberFormatException: " + e.getMessage());
        } catch (IllegalArgumentException e) {
            return Py.dict("value_error", e.getMessage());
        } catch (RuntimeException e) {
            return Py.dict("crash", e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    /**
     * Compares an outcome with the reference, every number exactly. Where the reference failed
     * without a message of its own, any failure of that kind is the same outcome.
     */
    static void assertOutcome(String where, Object expected, Map<String, Object> actual, String... ignoredKeys) {
        Map<String, Object> e = Py.map(expected);
        try {
            if (e.containsKey("crash")) {
                assertTrue(actual.containsKey("crash"), "expected a failure (" + e.get("crash") + ") but was "
                        + brief(actual));
                return;
            }
            Golden.assertSame(e, actual, 0.0, ignoredKeys);
        } catch (AssertionError err) {
            throw new AssertionError(where + ": " + err.getMessage(), err);
        }
    }

    static String brief(Object v) {
        String s = Json.dumps(v);
        return s.length() > 300 ? s.substring(0, 300) + "..." : s;
    }

    static String digest(Object value) {
        return Planner.sha1(Json.dumps(value));
    }

    static List<Map<String, Object>> maps(Object v) {
        return v == null ? null : new ArrayList<>(Py.maps(v));
    }

    static Map<String, Object> truckDoc(Truck t) {
        List<Object> obstacles = new ArrayList<>();
        for (Obstacle o : t.obstacles) {
            obstacles.add(Py.dict("name", o.name(), "x", o.x(), "y", o.y(), "z", o.z(), "length", o.length(),
                    "width", o.width(), "height", o.height(), "kind", o.kind(), "bears", o.bears(),
                    "max_load", o.maxLoad(), "deck", o.deck(), "solid", o.solid()));
        }
        return Py.dict("length", t.length, "width", t.width, "height", t.height, "max_weight", t.maxWeight,
                "equipment", t.equipment, "door_width", t.doorWidth, "door_height", t.doorHeight,
                "floor_load_limit", t.floorLoadLimit, "front_support_x", t.frontSupportX,
                "rear_support_x", t.rearSupportX, "max_front_load", t.maxFrontLoad, "max_rear_load", t.maxRearLoad,
                "obstacles", obstacles);
    }

    private static Object whole(Integer v) {
        return v == null ? null : (Object) (long) v;
    }

    static Map<String, Object> itemDoc(ItemType it) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("item_id", it.itemId);
        d.put("name", it.name);
        d.put("length", it.length);
        d.put("width", it.width);
        d.put("height", it.height);
        d.put("weight", it.weight);
        d.put("quantity", (long) it.quantity);
        d.put("rotatable", it.rotatable);
        d.put("stackable", it.stackable);
        d.put("priority", (long) it.priority);
        d.put("rotation", it.rotation);
        d.put("freight_type", it.freightType);
        d.put("fragile", it.fragile);
        d.put("max_stack", whole(it.maxStack));
        d.put("max_load", it.maxLoad);
        d.put("stop", whole(it.stop));
        d.put("destination", it.destination);
        d.put("category", it.category);
        d.put("placement", it.placement);
        d.put("same_sku_stack", it.sameSkuStack);
        d.put("max_stack_height", it.maxStackHeight);
        d.put("min_support", it.minSupport);
        d.put("up_axes", it.upAxes == null ? null : new ArrayList<Object>(it.upAxes));
        d.put("bears_load", it.bearsLoad);
        d.put("group", it.group);
        d.put("zone", it.zone);
        return d;
    }

    static Map<String, Object> optionsDoc(PackOptions o) {
        List<Object> matrix = new ArrayList<>();
        for (Map.Entry<PackOptions.StackKey, Boolean> e : o.stackMatrix.entrySet()) {
            matrix.add(Py.listOf(e.getKey().lower(), e.getKey().upper(), e.getValue()));
        }
        return Py.dict("mode", o.mode, "min_support", o.minSupport,
                "require_centered_support", o.requireCenteredSupport, "enforce_access", o.enforceAccess,
                "reach_limit", o.reachLimit, "walk_width", o.walkWidth, "weight_guard_ratio", o.weightGuardRatio,
                "cog_target", o.cogTarget, "enforce_stop_order", o.enforceStopOrder, "time_limit", o.timeLimit,
                "max_alternatives", (long) o.maxAlternatives,
                "strategies", o.strategies == null ? null : new ArrayList<Object>(o.strategies),
                "stack_matrix", matrix, "keep_groups", o.keepGroups);
    }
}
