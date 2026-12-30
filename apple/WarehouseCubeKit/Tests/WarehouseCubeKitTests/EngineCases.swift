import Foundation
import XCTest
@testable import WarehouseCubeKit

/**
 * Builds engine objects from the plain data of the reference files, and turns what the engine
 * returns back into plain data in the shape the reference files have.
 */
enum EngineCases {

    // PORT: helper. Where the Java hands a `Double` or `Integer` that is null to a parameter that is a
    // `double` or `int`, it stops with a NullPointerException; so does this.
    static func must<T>(_ v: T?) throws -> T {
        guard let x = v else {
            throw NullPointerException("a value that is needed is null")
        }
        return x
    }

    // PORT: helper. Java's `(Boolean) v`: null stays null, anything but a boolean is refused.
    private static func bool(_ v: Any?) throws -> Bool? {
        guard let x = jValue(v) else {
            return nil
        }
        if let b = x as? Bool {
            return b
        }
        throw ClassCastException("a " + String(describing: type(of: x)) + " is not a boolean")
    }

    // PORT: helper. Java's `new ArrayList<Object>(list)` for a list of texts or numbers.
    private static func objects(_ l: AnyJList) -> PyList {
        return PyList(l.anyItems())
    }

    // ------------------------------------------------------------------ inputs
    static func num(_ v: Any?) throws -> Double? {
        return try Py.fN(v)
    }

    static func whole(_ v: Any?) throws -> Int? {
        guard let x = jValue(v) else {
            return nil
        }
        // ((Number) v).intValue(): a float is cut toward zero, a whole number keeps its 32 bits
        if !(x is Bool), let d = x as? Double {
            return jInt(d)
        }
        return jInt32(try Py.i(x))
    }

    static func texts(_ v: Any?) throws -> JList<String>? {
        guard let x = jValue(v) else {
            return nil
        }
        let out = JList<String>()
        for t in try Py.list(x) {
            // PORT: the Java copies the list without looking at what is in it; here each one must be a text
            out.add(try Py.s(t))
        }
        return out
    }

    static func obstacle(_ d: PyDict) throws -> Obstacle {
        return try Obstacle(Py.sN(d.get("name")), must(num(d.get("x"))), must(num(d.get("y"))), must(num(d.get("z"))),
                must(num(d.get("length"))), must(num(d.get("width"))), must(num(d.get("height"))), Py.s(d.get("kind")),
                Py.b(d.get("bears")), num(d.get("max_load")), Py.b(d.get("deck")), Py.b(d.get("solid")))
    }

    static func truck(_ d: PyDict) throws -> Truck {
        let obstacles = JList<Obstacle>()
        for o in try Py.maps(d.get("obstacles")) {
            obstacles.add(try obstacle(o))
        }
        return try Truck(must(num(d.get("length"))), must(num(d.get("width"))), must(num(d.get("height"))),
                d.get("max_weight") == nil ? Models.INF : must(num(d.get("max_weight"))), Py.s(d.get("equipment")),
                num(d.get("door_width")), num(d.get("door_height")), num(d.get("floor_load_limit")),
                num(d.get("front_support_x")), num(d.get("rear_support_x")), num(d.get("max_front_load")),
                num(d.get("max_rear_load")), obstacles)
    }

    static func item(_ d: PyDict) throws -> ItemType {
        return try ItemType(Py.s(d.get("item_id")), Py.s(d.get("name")), must(num(d.get("length"))), must(num(d.get("width"))),
                must(num(d.get("height"))), must(num(d.get("weight"))), must(whole(d.get("quantity"))), Py.b(d.get("rotatable")),
                Py.b(d.get("stackable")), must(whole(d.get("priority"))), Py.sN(d.get("rotation")), Py.s(d.get("freight_type")),
                Py.b(d.get("fragile")), whole(d.get("max_stack")), num(d.get("max_load")), whole(d.get("stop")),
                Py.s(d.get("destination")), Py.sN(d.get("category")), Py.s(d.get("placement")),
                Py.b(d.get("same_sku_stack")), num(d.get("max_stack_height")), num(d.get("min_support")),
                texts(d.get("up_axes")), Py.s(d.get("bears_load")), Py.sN(d.get("group")), Py.sN(d.get("zone")))
    }

    static func items(_ docs: Any?) throws -> JList<ItemType> {
        let out = JList<ItemType>()
        for d in try Py.maps(docs) {
            out.add(try item(d))
        }
        return out
    }

    static func productSets(_ docs: Any?) throws -> JList<ProductSet> {
        let sets = JList<ProductSet>()
        for s in try Py.maps(docs) {
            let parts = JList<ProductSet.Part>()
            for part in try Py.list(s.get("parts")) {
                let p = try Py.list(part)
                parts.add(try ProductSet.Part(Py.s(p.get(0)), must(whole(p.get(1)))))
            }
            sets.add(try ProductSet(Py.s(s.get("name")), parts))
        }
        return sets
    }

    static func options(_ d: PyDict) throws -> PackOptions {
        let b: PackOptions.Builder = try Py.b(d.get("legacy")) ? PackOptions.legacy().toBuilder() : PackOptions.builder()
        for e in d.entrySet() {
            let v: Any? = e.value
            switch e.key {
            case "legacy":
                break
            case "mode":
                b.mode(try Py.s(v))
            case "min_support":
                b.minSupport(try must(num(v)))
            case "require_centered_support":
                b.requireCenteredSupport(Py.b(v))
            case "enforce_access":
                b.enforceAccess(Py.b(v))
            case "reach_limit":
                b.reachLimit(try num(v))
            case "walk_width":
                b.walkWidth(try must(num(v)))
            case "weight_guard_ratio":
                b.weightGuardRatio(try num(v))
            case "cog_target":
                b.cogTarget(try must(num(v)))
            case "enforce_stop_order":
                b.enforceStopOrder(try bool(v))
            case "keep_groups":
                b.keepGroups(Py.b(v))
            case "split_groups":
                let split: JList<String> = try must(texts(v))
                b.splitGroups(JSet<String>(split))
            case "stack_matrix":
                let m = JMap<PackOptions.StackKey, Bool>()
                for row in try Py.list(v) {
                    let r = try Py.list(row)
                    try m.put(PackOptions.StackKey(Py.s(r.get(0)), Py.s(r.get(1))), Py.b(r.get(2)))
                }
                b.stackMatrix(m)
            case "segregation":
                let rules = JList<Segregation>()
                for row in try Py.list(v) {
                    let r = try Py.list(row)
                    rules.add(try Segregation(Py.s(r.get(0)), Py.s(r.get(1)), Py.s(r.get(2)), must(num(r.get(3)))))
                }
                b.segregation(rules)
            case "zones":
                let zones = JMap<String, PackOptions.Span>()
                for z in try Py.map(v).entrySet() {
                    let span = try Py.list(z.value)
                    try zones.put(z.key, PackOptions.Span(must(num(span.get(0))), must(num(span.get(1)))))
                }
                b.zones(zones)
            case "category_zones":
                let m = JMap<String, String>()
                for x in try Py.map(v).entrySet() {
                    try m.put(x.key, Py.s(x.value))
                }
                b.categoryZones(m)
            case "equipment_rules":
                let m = JMap<String, JList<String>>()
                for x in try Py.map(v).entrySet() {
                    // PORT: the Java would put a null list into the map; a `JMap` holds none, so it is refused here
                    let allowed: JList<String> = try must(texts(x.value))
                    m.put(x.key, allowed)
                }
                b.equipmentRules(m)
            case "sets":
                b.sets(try productSets(v))
            default:
                throw IllegalArgumentException("option " + e.key)
            }
        }
        return try b.build()
    }

    static func variant(_ d: PyDict) throws -> Variant {
        return try Variant(Py.s(d.get("ordering")), Py.s(d.get("orient")), Py.b(d.get("long_first")),
                must(num(d.get("height_cap"))), Py.b(d.get("by_stop")), Py.s(d.get("fill")), Py.b(d.get("strict_priority")),
                Py.b(d.get("by_group")))
    }

    /** Placements from rows of (line, unit, x, y, z, l, w, h), numbered in order. */
    static func placements(_ rows: Any?, _ items: JList<ItemType>) throws -> JList<Placement> {
        let out = JList<Placement>()
        for row in try Py.list(rows) {
            let r = try Py.list(row)
            let line: Int = try must(whole(r.get(0)))
            out.add(try Placement(out.size() + 1, items.get(line), must(whole(r.get(1))), must(num(r.get(2))), must(num(r.get(3))),
                    must(num(r.get(4))), must(num(r.get(5))), must(num(r.get(6))), must(num(r.get(7))), line))
        }
        return out
    }

    // ------------------------------------------------------------------ outputs
    /** Numbers a reference file cannot carry are written as text. */
    static func clean(_ v: Any?) -> Any? {
        guard let x = jValue(v) else {
            return nil
        }
        if x is Bool {
            return x
        }
        if let d = x as? Double {
            if d == Double.infinity {
                return "inf"
            }
            if d == -Double.infinity {
                return "-inf"
            }
            if d.isNaN {
                return "nan"
            }
            return d
        }
        if let m = x as? AnyJMap {
            let out = PyDict()
            for k in m.anyKeys() {
                out.put((k.base as? String) ?? jStr(k.base), clean(m.anyGet(k)))
            }
            return out
        }
        if let l = x as? AnyJList {
            let out = PyList()
            for item in l.anyItems() {
                out.add(clean(item))
            }
            return out
        }
        return x
    }

    static func longs(_ values: JList<Int>) -> PyList {
        let out = PyList()
        for v in values {
            out.add(v)
        }
        return out
    }

    static func row(_ d: JList<Double>) -> PyList {
        let out = PyList()
        for v in d {
            out.add(v)
        }
        return out
    }

    static func prow(_ p: Placement) -> PyList {
        return Py.listOf(p.step, p.line, p.unit, p.x, p.y, p.z, p.l, p.w, p.h, p.support, longs(p.on),
                p.access, p.reach, p.loadAbove, objects(p.flags), p.turn(), p.rotated())
    }

    static func findings(_ p: Placement) -> PyList {
        return Py.listOf(p.step, p.support, longs(p.on), p.access, p.reach, p.loadAbove,
                objects(p.flags))
    }

    static func textsOf(_ placements: JList<Placement>, _ truck: Truck) -> PyList {
        let out = PyList()
        for p in placements {
            out.add(Py.listOf(Instructions.describe(p, truck), Instructions.describe(p, truck, placements),
                    Instructions.describe(p, truck, placements, "in"), Instructions.describe(p, truck, nil, "in"),
                    objects(Instructions.handlingNotes(p))))
        }
        return out
    }

    static func digest(_ value: Any?) throws -> String {
        let hash: [UInt8] = jSha1(jUtf8(try Json.dumps(value)))
        return jHexText(hash)
    }

    /**
     * Everything the checker, the sequencer and the instruction writer make of a plan, with the
     * parts the reference result has.
     */
    static func checkOutputs(_ truck: Truck, _ placements: JList<Placement>, _ opts: PackOptions,
                             _ items: JList<ItemType>?, _ expected: PyDict) throws -> PyDict {
        let out = PyDict()
        out.put("evaluate", try Verify.evaluate(truck, placements, opts, items))
        let found = PyList()
        for p in placements {
            found.add(findings(p))
        }
        if expected.containsKey("findings") {
            out.put("findings", found)
        }
        out.put("findings_sha1", try digest(clean(found)))
        let texts: PyList = textsOf(placements, truck)
        if expected.containsKey("texts") {
            out.put("texts", texts)
        }
        out.put("texts_sha1", try digest(texts))
        let boxedIn = PyList()
        for i in try Verify.unloadBlocked(placements) {
            boxedIn.add(i)
        }
        out.put("unload_blocked", boxedIn)
        let copies = JList<Placement>()
        // an IdentityHashMap: the copies by which object they are
        var `where`: [ObjectIdentifier: Int] = [:]
        for p in placements {
            let c = p.copy()
            `where`[ObjectIdentifier(c)] = copies.size()
            copies.add(c)
        }
        let seq = try Verify.sequence(copies)
        let order = PyList()
        for c in seq {
            let at: Int = try must(`where`[ObjectIdentifier(c)])
            order.add(at)
        }
        out.put("sequence", order)
        if expected.containsKey("sequenced_sha1") {
            let ev = try Verify.evaluate(truck, seq, opts)
            let rows = PyList()
            for p in seq {
                rows.add(findings(p))
            }
            let again: Any? = clean(Py.listOf(ev, rows))
            if expected.containsKey("sequenced") {
                out.put("sequenced", again)
            }
            out.put("sequenced_sha1", try digest(again))
        }
        return out
    }

    /** Runs one pass of a reference case and everything that is made of its plan. */
    static func runPackCase(_ c: PyDict) throws -> PyDict {
        let expected = try Py.map(c.get("expected"))
        let truck = try EngineCases.truck(Py.map(c.get("truck")))
        let items = try EngineCases.items(c.get("items"))
        let opts = try EngineCases.options(Py.map(c.get("options")))
        let variant = try EngineCases.variant(Py.map(c.get("variant")))
        let standing: JList<Placement>? = try c.get("standing") != nil ? EngineCases.placements(c.get("standing"), items) : nil
        let res = try Packer.runVariant(truck, items, opts, variant, num(c.get("slab")), num(c.get("deadline")),
                standing)
        let out = PyDict()
        out.put("strategy", res.strategy)
        out.put("mode", res.mode)
        out.put("total_units", res.totalUnits)
        out.put("total_volume", res.totalVolume)
        out.put("used_volume", res.usedVolume())
        out.put("used_weight", res.usedWeight())
        out.put("volume_utilization", res.volumeUtilization())
        out.put("load_length", res.loadLength())
        let rows = PyList()
        let details = PyList()
        for p in res.placements {
            rows.add(Py.listOf(p.line, p.unit, p.x, p.y, p.z, p.l, p.w, p.h))
            details.add(prow(p))
        }
        out.put("placements", rows)
        out.put("details_sha1", try digest(clean(details)))
        let unplaced = PyList()
        for u in res.unplaced {
            unplaced.add(Py.listOf(u.item.itemId, u.count))
        }
        out.put("unplaced", unplaced)
        let detail = PyList()
        for u in res.unplacedDetail {
            detail.add(Py.listOf(u.line, u.item.itemId, u.count, u.reason))
        }
        out.put("unplaced_detail", detail)
        let sig = PyList()
        for r in res.signature() {
            sig.add(objects(r))
        }
        if expected.containsKey("details") {
            out.put("details", details)
            out.put("signature", sig)
        }
        out.put("signature_sha1", try digest(sig))
        out.putAll(try checkOutputs(truck, res.placements, opts, items, expected))
        return try Py.map(clean(out))
    }

    static func none() -> JSet<String> {
        return JSet<String>()
    }
}
