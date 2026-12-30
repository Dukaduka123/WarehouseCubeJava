import Foundation
import XCTest
@testable import WarehouseCubeKit

/**
 * Inputs and outputs of the optimizer, the reports, handling units and the CSV helpers as the
 * plain data of the reference files (parity/make_engine_rest_golden.py).
 */
enum RestCases {

    /** The only value that depends on the clock: how long a search took. */
    static let ELAPSED = "elapsed"

    private static let MEASURES: JSet<String> = JSet<String>.of("length", "width", "height", "max_weight", "weight", "x", "y",
            "z", "max_load")

    // PORT: helper. Java takes a number out of its box where a plain one is asked for
    // (`double x = EngineCases.num(v)`); a null there is a mistake and stops the program.
    static func need<T>(_ v: T?) -> T {
        return v!
    }

    // ------------------------------------------------------------------ inputs
    /** Numbers a reference file cannot carry come back from their names. */
    static func revive(_ d: Any?) -> Any? {
        if let m = jValue(d) as? PyDict {
            let out = PyDict()
            for e in m.entrySet() {
                if MEASURES.contains(e.key) {
                    out.put(e.key, special(e.value))
                } else {
                    out.put(e.key, revive(e.value))
                }
            }
            return out
        }
        if let l = jValue(d) as? PyList {
            let out = PyList()
            for x in l {
                out.add(revive(x))
            }
            return out
        }
        return d
    }

    private static func special(_ v: Any?) -> Any? {
        if let s = jValue(v) as? String {
            if s == "inf" {
                return Double.infinity
            }
            if s == "-inf" {
                return -Double.infinity
            }
            if s == "nan" {
                return Double.nan
            }
        }
        return v
    }

    static func handling(_ d: PyDict) throws -> HandlingRates {
        let baseS: Double = try need(EngineCases.num(d.get("base_s")))
        let palletS: Double = try need(EngineCases.num(d.get("pallet_s")))
        let walkMS: Double = try need(EngineCases.num(d.get("walk_m_s")))
        let stagingM: Double = try need(EngineCases.num(d.get("staging_m")))
        let liftS: Double = try need(EngineCases.num(d.get("lift_s")))
        let liftAboveCm: Double = try need(EngineCases.num(d.get("lift_above_cm")))
        let heavyKg: Double = try need(EngineCases.num(d.get("heavy_kg")))
        let heavyFactor: Double = try need(EngineCases.num(d.get("heavy_factor")))
        let loaders: Int = try need(EngineCases.whole(d.get("loaders")))
        return HandlingRates(baseS, palletS, walkMS, stagingM, liftS, liftAboveCm, heavyKg, heavyFactor, loaders)
    }

    /** Options with every field a reference case may set. */
    static func options(_ d: PyDict) throws -> PackOptions {
        let core = PyDict(d)
        let more = PyDict()
        for k in JList<String>.of("handling", "time_limit", "max_alternatives", "strategies", "tip_free_ratio",
                "tip_lean_ratio") {
            if core.containsKey(k) {
                more.put(k, core.remove(k))
            }
        }
        let made: PackOptions = try EngineCases.options(core)
        let b: PackOptions.Builder = made.toBuilder()
        for e in more.entrySet() {
            let v: Any? = e.value
            switch e.key {
            case "handling":
                let rates: HandlingRates = try handling(Py.map(v))
                b.handling(rates)
            case "time_limit":
                let limit: Double = try need(EngineCases.num(v))
                b.timeLimit(limit)
            case "max_alternatives":
                let count: Int = try need(EngineCases.whole(v))
                b.maxAlternatives(count)
            case "strategies":
                let names: JList<String>? = try EngineCases.texts(v)
                b.strategies(names)
            case "tip_free_ratio":
                let ratio: Double = try need(EngineCases.num(v))
                b.tipFreeRatio(ratio)
            case "tip_lean_ratio":
                let ratio: Double = try need(EngineCases.num(v))
                b.tipLeanRatio(ratio)
            default:
                throw IllegalArgumentException(e.key)
            }
        }
        return try b.build()
    }

    static func optionsOrNull(_ d: Any?) throws -> PackOptions? {
        if jValue(d) == nil {
            return nil
        }
        return try options(Py.map(d))
    }

    static func unplaced(_ rows: Any?, _ items: JList<ItemType>) throws -> JList<Unplaced> {
        let out = JList<Unplaced>()
        for row in try Py.list(rows) {
            let r = try Py.list(row)
            let line: Int = try need(EngineCases.whole(r.get(0)))
            let count: Int = try need(EngineCases.whole(r.get(1)))
            let reason: String = try Py.s(r.get(2))
            out.add(Unplaced(line, items.get(line), count, reason))
        }
        return out
    }

    // ------------------------------------------------------------------ outputs
    static func texts(_ v: JList<String>) -> PyList {
        let out = PyList()
        for s in v {
            out.add(s)
        }
        return out
    }

    static func boxed(_ v: Double?) -> Any? {
        if let d = v {
            return d
        }
        return nil
    }

    static func boxed(_ v: Int?) -> Any? {
        if let n = v {
            return n
        }
        return nil
    }

    /** A result as the reference files have it; the rows of the plan only where the reference has them. */
    static func resultDoc(_ res: PackResult, _ expected: Any?) throws -> PyDict {
        let rows = PyList()
        let quantities = PyList()
        for p in res.placements {
            let row: PyList = try EngineCases.prow(p)
            rows.add(row)
            quantities.add(p.item.quantity)
        }
        let cleanRows: Any? = try EngineCases.clean(rows)
        let d = PyDict()
        d.put("strategy", res.strategy)
        d.put("mode", res.mode)
        d.put("labels", texts(res.labels))
        d.put("total_units", res.totalUnits)
        d.put("total_volume", res.totalVolume)
        d.put("used_volume", res.usedVolume())
        d.put("used_weight", res.usedWeight())
        d.put("volume_utilization", res.volumeUtilization())
        d.put("load_length", res.loadLength())
        d.put("units", res.placements.size())
        let placementsSha1: String = try EngineCases.digest(cleanRows)
        d.put("placements_sha1", placementsSha1)
        let unplaced = PyList()
        for u in res.unplaced {
            unplaced.add(Py.listOf(u.item.itemId, u.count))
        }
        d.put("unplaced", unplaced)
        let detail = PyList()
        for u in res.unplacedDetail {
            detail.add(Py.listOf(u.line, u.item.itemId, u.count, u.reason))
        }
        d.put("unplaced_detail", detail)
        let quantitiesSha1: String = try EngineCases.digest(quantities)
        d.put("quantities", quantitiesSha1)
        d.put("metrics", res.metrics)
        d.put("analysis", res.analysis)
        d.put("validation", res.validation)
        let sig = PyList()
        for r in res.signature() {
            let row = PyList()
            for x in r {
                row.add(x)
            }
            sig.add(row)
        }
        let signatureSha1: String = try EngineCases.digest(sig)
        d.put("signature_sha1", signatureSha1)
        if let m = jValue(expected) as? PyDict, m.containsKey("placements") {
            d.put("placements", cleanRows)
        }
        return try Py.map(EngineCases.clean(d))
    }

    static func optimizationDoc(_ o: Optimization, _ expected: Any?) throws -> PyDict {
        let d = PyDict()
        d.put("mode", o.mode)
        d.put("options_mode", o.options.mode)
        d.put("variants_total", o.variantsTotal)
        d.put("variants_run", o.variantsRun)
        d.put("elapsed", o.elapsed)
        d.put("notes", texts(o.notes))
        var best: Int = -1
        let alternatives = PyList()
        var wanted = PyList()
        if let m = jValue(expected) as? PyDict, let l = jValue(m.get("alternatives")) as? PyList {
            wanted = PyList(l)
        }
        for i in 0..<o.alternatives.size() {
            if o.alternatives.get(i) === o.best && best < 0 {
                best = i
            }
            let want: Any? = i < wanted.size() ? wanted.get(i) : nil
            alternatives.add(try resultDoc(o.alternatives.get(i), want))
        }
        d.put("best", best)
        d.put("alternatives", alternatives)
        return d
    }

    /** A refusal as the reference files have it: the kind of error and its message. */
    static func errorDoc(_ e: JException) throws -> PyDict {
        let kind: String
        if e is IndexOutOfBoundsException {
            kind = "IndexError"
        } else if e is IllegalArgumentException {
            kind = "ValueError"
        } else {
            throw e
        }
        let d = PyDict()
        d.put("error", Py.listOf(kind, e.getMessage()))
        return d
    }

    static func obstacleDoc(_ o: Obstacle) -> PyDict {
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
        d.put("max_load", boxed(o.maxLoad))
        d.put("deck", o.deck)
        d.put("solid", o.solid)
        return d
    }

    static func truckDoc(_ t: Truck) throws -> PyDict {
        let d = PyDict()
        d.put("length", t.length)
        d.put("width", t.width)
        d.put("height", t.height)
        d.put("max_weight", t.maxWeight)
        d.put("equipment", t.equipment)
        d.put("door_width", boxed(t.doorWidth))
        d.put("door_height", boxed(t.doorHeight))
        d.put("floor_load_limit", boxed(t.floorLoadLimit))
        d.put("front_support_x", boxed(t.frontSupportX))
        d.put("rear_support_x", boxed(t.rearSupportX))
        d.put("max_front_load", boxed(t.maxFrontLoad))
        d.put("max_rear_load", boxed(t.maxRearLoad))
        let obstacles = PyList()
        for o in t.obstacles {
            obstacles.add(obstacleDoc(o))
        }
        d.put("obstacles", obstacles)
        return try Py.map(EngineCases.clean(d))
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
        d.put("max_stack", boxed(it.maxStack))
        d.put("max_load", boxed(it.maxLoad))
        d.put("stop", boxed(it.stop))
        d.put("destination", it.destination)
        d.put("category", it.category)
        d.put("placement", it.placement)
        d.put("same_sku_stack", it.sameSkuStack)
        d.put("max_stack_height", boxed(it.maxStackHeight))
        d.put("min_support", boxed(it.minSupport))
        if let axes = it.upAxes {
            d.put("up_axes", texts(axes))
        } else {
            d.put("up_axes", nil)
        }
        d.put("bears_load", it.bearsLoad)
        d.put("group", it.group)
        d.put("zone", it.zone)
        return d
    }

    static func itemDocs(_ items: JList<ItemType>) -> PyList {
        let out = PyList()
        for it in items {
            out.add(itemDoc(it))
        }
        return out
    }

    static func variantDoc(_ v: Variant) -> PyDict {
        let d = PyDict()
        d.put("ordering", v.ordering)
        d.put("orient", v.orient)
        d.put("long_first", v.longFirst)
        d.put("height_cap", v.heightCap)
        d.put("by_stop", v.byStop)
        d.put("fill", v.fill)
        d.put("strict_priority", v.strictPriority)
        d.put("by_group", v.byGroup)
        return d
    }

    static func optionsDoc(_ o: PackOptions) throws -> PyDict {
        let d = PyDict()
        d.put("mode", o.mode)
        d.put("min_support", o.minSupport)
        d.put("require_centered_support", o.requireCenteredSupport)
        d.put("enforce_access", o.enforceAccess)
        d.put("reach_limit", boxed(o.reachLimit))
        d.put("walk_width", o.walkWidth)
        d.put("weight_guard_ratio", boxed(o.weightGuardRatio))
        d.put("cog_target", o.cogTarget)
        if let stopOrder = o.enforceStopOrder {
            d.put("enforce_stop_order", stopOrder)
        } else {
            d.put("enforce_stop_order", nil)
        }
        d.put("time_limit", o.timeLimit)
        d.put("max_alternatives", o.maxAlternatives)
        if let strategies = o.strategies {
            d.put("strategies", texts(strategies))
        } else {
            d.put("strategies", nil)
        }
        d.put("tip_free_ratio", o.tipFreeRatio)
        d.put("tip_lean_ratio", o.tipLeanRatio)
        let matrix = PyList()
        for e in o.stackMatrix.entrySet() {
            matrix.add(Py.listOf(e.key.lower, e.key.upper, e.value))
        }
        d.put("stack_matrix", matrix)
        let rules = PyList()
        for s in o.segregation {
            rules.add(Py.listOf(s.a, s.b, s.kind, s.distance))
        }
        d.put("segregation", rules)
        let zones = PyDict()
        for e in o.zones.entrySet() {
            zones.put(e.key, Py.listOf(e.value.from, e.value.to))
        }
        d.put("zones", zones)
        let categoryZones = PyDict()
        for e in o.categoryZones.entrySet() {
            categoryZones.put(e.key, e.value)
        }
        d.put("category_zones", categoryZones)
        let equipment = PyDict()
        for e in o.equipmentRules.entrySet() {
            equipment.put(e.key, texts(e.value))
        }
        d.put("equipment_rules", equipment)
        d.put("keep_groups", o.keepGroups)
        let split: JList<String> = o.splitGroups.toList()
        try split.sort { (a: String, b: String) -> Int in
            return try Models.compareText(a, b)
        }
        d.put("split_groups", texts(split))
        let sets = PyList()
        for s in o.sets {
            let parts = PyList()
            for p in s.parts {
                parts.add(Py.listOf(p.itemId, p.units))
            }
            sets.add(Py.listOf(s.name, parts))
        }
        d.put("sets", sets)
        let h: HandlingRates = o.handling
        let rates = PyDict()
        rates.put("base_s", h.baseS)
        rates.put("pallet_s", h.palletS)
        rates.put("walk_m_s", h.walkMS)
        rates.put("staging_m", h.stagingM)
        rates.put("lift_s", h.liftS)
        rates.put("lift_above_cm", h.liftAboveCm)
        rates.put("heavy_kg", h.heavyKg)
        rates.put("heavy_factor", h.heavyFactor)
        rates.put("loaders", h.loaders)
        d.put("handling", rates)
        return try Py.map(EngineCases.clean(d))
    }

    // ------------------------------------------------------------------ running cases
    // PORT: helper. In Java `Golden.assertSame` throws, and the tests catch that to count the
    // cases that differ and to name them. Here `Golden.assertSame` reports a failure itself and
    // does not say whether it did, so this answers the question it asks: the same comparison
    // (deep, lists in order, keys in order, whole number versus float, floats to `relTol`),
    // without the list of differences.
    static func same(_ expected: Any?, _ actual: Any?, _ relTol: Double, _ ignoredKeys: [String]) -> Bool {
        let e0 = jValue(expected)
        let a0 = jValue(actual)
        guard let e = e0, let a = a0 else {
            return e0 == nil && a0 == nil
        }
        if let em = e as? AnyJMap {
            guard let am = a as? AnyJMap else {
                return false
            }
            for key in em.anyKeys() {
                if ignoredKeys.contains(jStr(key.base)) {
                    continue
                }
                if !am.anyHas(key) {
                    return false
                }
                if !same(em.anyGet(key), am.anyGet(key), relTol, ignoredKeys) {
                    return false
                }
            }
            for key in am.anyKeys() {
                if !em.anyHas(key) && !ignoredKeys.contains(jStr(key.base)) {
                    return false
                }
            }
            var ek: [String] = []
            for key in em.anyKeys() {
                if am.anyHas(key) {
                    ek.append(jStr(key.base))
                }
            }
            var ak: [String] = []
            for key in am.anyKeys() {
                if em.anyHas(key) {
                    ak.append(jStr(key.base))
                }
            }
            return ek == ak
        }
        if let el = e as? AnyJList {
            guard let al = a as? AnyJList else {
                return false
            }
            if el.anyCount != al.anyCount {
                return false
            }
            for i in 0..<el.anyCount {
                if !same(el.anyGet(i), al.anyGet(i), relTol, ignoredKeys) {
                    return false
                }
            }
            return true
        }
        if Py.isNumber(e) {
            if !Py.isNumber(a) || Py.isInt(e) != Py.isInt(a) {
                return false
            }
            if Py.isInt(e) {
                return jEquals(e, a)
            }
            let x: Double = Py.number(e)
            let y: Double = Py.number(a)
            if x == y || (x.isNaN && y.isNaN) {
                return true
            }
            return abs(x - y) <= relTol * Swift.max(1.0, Swift.max(abs(x), abs(y)))
        }
        return jEquals(e, a)
    }

    /**
     * Runs every case; a case passes when what `run` makes of it is the reference result,
     * with every number equal to the last digit. Only the time a search took is not compared.
     */
    static func replay(_ what: String, _ cases: PyList, _ run: (PyDict) throws -> Any?) throws -> Int {
        let failures = JList<String>()
        var failed = 0
        for o in cases {
            let c = try Py.map(o)
            let name: String = jStr(c.getOrDefault("name", c.get("argv")))
            do {
                let got: Any? = try run(c)
                // PORT: the Java catches the AssertionError of `Golden.assertSame`; here the case
                // is counted with `same`, and `Golden.assertSame` lists the differences of the
                // first four cases itself (and looks at every case that `same` lets through).
                if same(c.get("expected"), got, 0.0, [ELAPSED]) {
                    Golden.assertSame(c.get("expected"), got, 0.0, ignoring: [ELAPSED])
                } else {
                    failed += 1
                    if failures.size() < 4 {
                        failures.add(name + ": differs from the reference")
                        Golden.assertSame(c.get("expected"), got, 0.0, ignoring: [ELAPSED])
                    }
                }
            } catch let e as JException {
                failed += 1
                if failures.size() < 4 {
                    failures.add(name + ": " + e.description)
                }
            }
        }
        if failed > 0 {
            XCTFail(String(failed) + " of " + String(cases.size()) + " cases of " + what + " differ:\n" + jJoin("\n", failures))
        }
        return cases.size()
    }
}
