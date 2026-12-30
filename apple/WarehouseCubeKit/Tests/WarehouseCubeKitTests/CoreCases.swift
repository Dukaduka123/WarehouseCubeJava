import Foundation
import XCTest
@testable import WarehouseCubeKit

/**
 * Shared by the reference tests of the planner: how an outcome is recorded and compared, and the
 * document forms of the engine's types that the reference files use
 * (parity/make_core_planner_golden.py).
 */
enum CoreCases {

    // PORT: helper. Java's `"" + e.getMessage()`: the word null for a message that is not there.
    private static func text(_ message: String?) -> String {
        if let m = message {
            return m
        }
        return "null"
    }

    // PORT: helper. JUnit's `assertTrue(condition, message)` where the Java test catches the
    // AssertionError to name the case that failed: thrown here, not reported through XCTFail.
    static func assertTrueOrThrow(_ condition: Bool, _ message: String) throws {
        if !condition {
            throw AssertionError(message)
        }
    }

    // PORT: helper. JUnit's `assertEquals(expected, actual, message)` for values of any kind, where
    // the Java test catches the AssertionError to name the case that failed.
    static func assertEqualsOrThrow(_ expected: Any?, _ actual: Any?, _ message: String) throws {
        if !jEquals(expected, actual) {
            throw AssertionError(message + ": expected <" + Py.str(expected) + "> but was <" + Py.str(actual) + ">")
        }
    }

    // PORT: helper. Java's `Py.copyMap(v)` where null is handed on as null (`Py.copyMap` of the
    // port refuses null): a deep copy of a document, nil for nil.
    static func copyMapN(_ v: Any?) throws -> PyDict? {
        return try Py.mapN(Py.deepCopy(v))
    }

    /**
     * What a call does, in the form of the reference files: `result`, `plan_error`
     * (a refusal with a message for the user), `value_error` (a refusal by the engine) or
     * `crash` (any other failure).
     */
    static func outcome(_ call: () throws -> Any?) throws -> PyDict {
        do {
            let result: Any? = try call()
            return Py.dict("result", result)
        } catch let e as Planner.PlanError {
            return Py.dict("plan_error", e.getMessage())
        } catch let e as NumberFormatException {
            return Py.dict("crash", "NumberFormatException: " + text(e.getMessage()))
        } catch let e as IllegalArgumentException {
            return Py.dict("value_error", e.getMessage())
        } catch let e as JException {
            let kind: String = String(describing: type(of: e))
            return Py.dict("crash", kind + ": " + text(e.getMessage()))
        }
    }

    /**
     * Compares an outcome with the reference, every number exactly. Where the reference failed
     * without a message of its own, any failure of that kind is the same outcome.
     */
    // PORT: fails by throwing an `AssertionError`, as the Java does (`Golden.assertSame` of the
    // port reports through XCTFail and cannot be caught by the loops over the cases).
    static func assertOutcome(_ `where`: String, _ expected: Any?, _ actual: PyDict, _ ignoredKeys: String...) throws {
        let e: PyDict = try Py.map(expected)
        if e.containsKey("crash") {
            let was: String = try brief(actual)
            if !actual.containsKey("crash") {
                throw AssertionError(`where` + ": expected a failure (" + jStr(e.get("crash")) + ") but was " + was)
            }
            return
        }
        let diffs: [String] = Golden.differences(e, actual, 0.0, ignoring: ignoredKeys)
        if !diffs.isEmpty {
            let count: String = String(diffs.count) + (diffs.count >= 40 ? "+" : "")
            throw AssertionError(`where` + ": " + count + " difference(s) from the reference:\n  "
                    + diffs.joined(separator: "\n  "))
        }
    }

    static func brief(_ v: Any?) throws -> String {
        let s: String = try Json.dumps(v)
        return s.jLength() > 300 ? s.jSubstring(0, 300) + "..." : s
    }

    static func digest(_ value: Any?) throws -> String {
        return try Planner.sha1(Json.dumps(value))
    }

    static func maps(_ v: Any?) throws -> PyList? {
        if jValue(v) == nil {
            return nil
        }
        return PyList(try Py.list(v))
    }

    static func truckDoc(_ t: Truck) -> PyDict {
        let obstacles = PyList()
        for o in t.obstacles {
            let d = PyDict()
            d.put("name", o.name)
            d.put("x", o.x)
            d.put("y", o.y)
            d.put("z", o.z)
            d.put("length", o.length)
            d.put("width", o.width)
            d.put("height", o.height)
            d.put("kind", o.kind)
            d.put("bears", o.bears)
            d.put("max_load", o.maxLoad)
            d.put("deck", o.deck)
            d.put("solid", o.solid)
            obstacles.add(d)
        }
        let d = PyDict()
        d.put("length", t.length)
        d.put("width", t.width)
        d.put("height", t.height)
        d.put("max_weight", t.maxWeight)
        d.put("equipment", t.equipment)
        d.put("door_width", t.doorWidth)
        d.put("door_height", t.doorHeight)
        d.put("floor_load_limit", t.floorLoadLimit)
        d.put("front_support_x", t.frontSupportX)
        d.put("rear_support_x", t.rearSupportX)
        d.put("max_front_load", t.maxFrontLoad)
        d.put("max_rear_load", t.maxRearLoad)
        d.put("obstacles", obstacles)
        return d
    }

    private static func whole(_ v: Int?) -> Any? {
        if let n = v {
            return n
        }
        return nil
    }

    // PORT: helper. Java's `new ArrayList<Object>(texts)`, null for null.
    private static func objects(_ texts: JList<String>?) -> PyList? {
        guard let l = texts else {
            return nil
        }
        let out = PyList()
        for s in l {
            out.add(s)
        }
        return out
    }

    static func itemDoc(_ it: ItemType) -> PyDict {
        let d = PyDict()
        d.put("item_id", it.itemId)
        d.put("name", it.name)
        d.put("length", it.length)
        d.put("width", it.width)
        d.put("height", it.height)
        d.put("weight", it.weight)
        d.put("quantity", it.quantity)
        d.put("rotatable", it.rotatable)
        d.put("stackable", it.stackable)
        d.put("priority", it.priority)
        d.put("rotation", it.rotation)
        d.put("freight_type", it.freightType)
        d.put("fragile", it.fragile)
        d.put("max_stack", whole(it.maxStack))
        d.put("max_load", it.maxLoad)
        d.put("stop", whole(it.stop))
        d.put("destination", it.destination)
        d.put("category", it.category)
        d.put("placement", it.placement)
        d.put("same_sku_stack", it.sameSkuStack)
        d.put("max_stack_height", it.maxStackHeight)
        d.put("min_support", it.minSupport)
        d.put("up_axes", objects(it.upAxes))
        d.put("bears_load", it.bearsLoad)
        d.put("group", it.group)
        d.put("zone", it.zone)
        return d
    }

    static func optionsDoc(_ o: PackOptions) -> PyDict {
        let matrix = PyList()
        for e in o.stackMatrix.entrySet() {
            matrix.add(Py.listOf(e.key.lower, e.key.upper, e.value))
        }
        let d = PyDict()
        d.put("mode", o.mode)
        d.put("min_support", o.minSupport)
        d.put("require_centered_support", o.requireCenteredSupport)
        d.put("enforce_access", o.enforceAccess)
        d.put("reach_limit", o.reachLimit)
        d.put("walk_width", o.walkWidth)
        d.put("weight_guard_ratio", o.weightGuardRatio)
        d.put("cog_target", o.cogTarget)
        d.put("enforce_stop_order", o.enforceStopOrder)
        d.put("time_limit", o.timeLimit)
        d.put("max_alternatives", o.maxAlternatives)
        d.put("strategies", objects(o.strategies))
        d.put("stack_matrix", matrix)
        d.put("keep_groups", o.keepGroups)
        return d
    }
}
