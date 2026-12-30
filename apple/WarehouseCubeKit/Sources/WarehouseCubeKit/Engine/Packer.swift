import Foundation

/**
 * WarehouseCube packing engine: the constructive extreme-point packer.
 *
 * Plans how to load freight into a trailer so the space is used well, and returns the freight
 * in a loading order a person can actually follow.
 *
 * Coordinates (all in centimetres): x = distance from the front wall (cab end) toward the
 * doors, y = distance from the left wall, z = height above the floor.
 *
 * How one pass works: freight goes into free corners ("extreme points"), nearest the front
 * wall first, then lowest, then leftmost, in the first allowed orientation that fits. That keeps
 * the load tight against the cab and built from the floor up.
 *
 * A pass also applies:
 * - rules that are checked for every placement, whatever the objective: orientation, support
 *   share and centred support, "nothing on top" / fragile freight, stack height, how much weight an
 *   item may carry, heavy-on-light guard, payload, floor loading, door opening;
 * - loading accessibility: a placement is only accepted when the straight path from the doors
 *   to it is free of freight loaded earlier, and the loader does not have to reach further over
 *   product than allowed;
 * - delivery-stop order: freight for a later stop is never put where it would box in freight
 *   for an earlier stop;
 * - a second way of filling ("gap by gap"): take the corner nearest the front wall and put in
 *   the first item that fits, instead of taking the next item and looking for a corner. Gaps are
 *   filled before the load moves on, as a loader would;
 * - a spatial index and failure caches, so thousands of units stay practical.
 *
 * Several passes with different item orderings are run and compared by the optimizer.
 */
public enum Packer {

    /** The default support share. The share in force is an option (`PackOptions.minSupport`). */
    public static let MIN_SUPPORT: Double = 0.75

    private static let EPS: Double = Models.EPS
    private static let INF: Double = Models.INF

    /** An item ordering: the sort key of an item; the smallest key loads first. */
    // PORT: a functional interface is a closure type: where the Java says `ordering.key(it)`,
    // Swift says `ordering(it)`.
    public typealias Ordering = (ItemType) -> JList<Double>

    static func dims(_ it: ItemType) -> JList<Double> {
        let d = JList<Double>.of(it.length, it.width, it.height)
        // Arrays.sort of floats: the order of Double.compare
        d.sort { (a: Double, b: Double) -> Int in
            return jCompare(a, b)
        }
        return d
    }

    private static func max3(_ a: Double, _ b: Double, _ c: Double) -> Double {
        var m = a
        if b > m {
            m = b
        }
        if c > m {
            m = c
        }
        return m
    }

    /** Item orderings. Each returns a sort key; smallest key loads first. */
    public static let STRATEGIES: JMap<String, Ordering> = {
        let m = JMap<String, Ordering>()
        // the four orderings of the first engine version
        m.put("largest volume first", { (it: ItemType) -> JList<Double> in
            return JList<Double>.of(-it.volume(), -Packer.max3(it.length, it.width, it.height))
        })
        m.put("largest base first", { (it: ItemType) -> JList<Double> in
            let base: Double = -Packer.dims(it)[2] * Packer.dims(it)[1]
            return JList<Double>.of(base, -it.volume())
        })
        m.put("tallest first", { (it: ItemType) -> JList<Double> in
            return JList<Double>.of(-it.height, -it.volume())
        })
        m.put("longest side first", { (it: ItemType) -> JList<Double> in
            return JList<Double>.of(-Packer.max3(it.length, it.width, it.height), -it.volume())
        })
        // added later
        m.put("heaviest first", { (it: ItemType) -> JList<Double> in
            return JList<Double>.of(-it.weight, -it.volume())
        })
        m.put("densest first", { (it: ItemType) -> JList<Double> in
            let density: Double = it.volume() != 0.0 ? it.weight / it.volume() : 0.0
            return JList<Double>.of(-density, -it.volume())
        })
        m.put("smallest volume first", { (it: ItemType) -> JList<Double> in
            return JList<Double>.of(it.volume(), it.weight)
        })
        return m
    }()

    public static let LEGACY_STRATEGIES: JList<String> =
            JList<String>.of("largest volume first", "largest base first", "tallest first", "longest side first")

    static let ORIENT_POLICIES: JSet<String> = JSet<String>.of("flat", "wall", "tall", "long")

    /**
     * Which orientation to try first. Ties are broken by how well the item fills the free width.
     *
     * - "flat": lowest first, then largest base
     * - "wall": shortest along the trailer first: thin walls across the full width
     * - "tall": tallest first: use the height of the trailer
     * - "long": long freight: lengthwise along the trailer; across it only when lengthwise does not fit
     */
    static func orientKey(_ policy: String, _ d: JList<Double>) throws -> JList<Double> {
        switch policy {
        case "flat":
            return JList<Double>.of(d[2], -d[0] * d[1])
        case "wall":
            return JList<Double>.of(d[0], d[2])
        case "tall":
            return JList<Double>.of(-d[2])
        case "long":
            return JList<Double>.of(-d[0], d[2])
        default:
            throw IllegalArgumentException(Models.quoted(policy))
        }
    }

    /** Order of two keys, element by element. */
    static func compareKeys(_ a: JList<Double>, _ b: JList<Double>) -> Int {
        let n = Swift.min(a.length, b.length)
        for k in 0..<n {
            if a[k] < b[k] {
                return -1
            }
            if a[k] > b[k] {
                return 1
            }
        }
        return jCompare(a.length, b.length)
    }

    // ------------------------------------------------------------- the orientation order of the first engine
    private static let HASH_MODULUS: Int = (1 << 61) - 1

    /** The hash of a number: equal for equal numbers whatever their notation, as the first engine's sets used it. */
    static func numberHash(_ v: Double) -> Int {
        if v.isInfinite {
            return v > 0 ? 314159 : -314159
        }
        if v.isNaN || v == 0.0 {
            return 0
        }
        var sign = 1
        var m = v
        if m < 0 {
            sign = -1
            m = -m
        }
        // m = fraction in [0.5, 1) times two to the power e
        var e = 0
        if m < Double.leastNormalMagnitude {
            m *= 18014398509481984.0    // 0x1p54
            e = -54
        }
        // Math.getExponent(m) + 1, Math.scalb(m, -exp)
        let exp: Int = Int(m.exponent) + 1
        m = scalbn(m, -exp)
        e += exp
        // PORT: x is never negative and stays below two to the power 61, so that Java's `>>>`
        // is `>>` here; `<<` drops the bits that leave the 64, as in Java.
        var x = 0
        while m != 0.0 {
            x = ((x << 28) & HASH_MODULUS) | (x >> (61 - 28))
            m *= 268435456.0       // 2**28
            e -= 28
            let y: Int = jLong(m)  // pull out the integer part
            m -= Double(y)
            x += y
            if x >= HASH_MODULUS {
                x -= HASH_MODULUS
            }
        }
        // adjust for the exponent; first reduce it modulo 61
        e = e >= 0 ? e % 61 : 61 - 1 - ((-1 - e) % 61)
        x = ((x << e) & HASH_MODULUS) | (x >> (61 - e))
        x = x * sign
        if x == -1 {
            x = -2
        }
        return x
    }

    /** The hash of a (length, width, height) triple. */
    static func tripleHash(_ d: JList<Double>) -> Int {
        // PORT: the arithmetic of a Java `long` wraps around in 64 bits: `&+`, `&*`
        let p1: Int = Int(bitPattern: 0x9E3779B185EBCA87 as UInt)    // 11400714785074694791
        let p2: Int = Int(bitPattern: 0xC2B2AE3D27D4EB4F as UInt)    // 14029467366897019727
        let p5: Int = 0x27D4EB2F165667C5    // 2870177450012600261
        var acc: Int = p5
        for v in d {
            let lane: Int = numberHash(v)
            acc = acc &+ (lane &* p2)
            acc = packerRotateLeft(acc, 31)
            acc = acc &* p1
        }
        acc = acc &+ (d.length ^ (p5 ^ 3527539))
        if acc == -1 {
            return 1546275796
        }
        return acc
    }

    /**
     * The order in which the first engine met a group of distinct triples: it kept them in a hash
     * table (eight slots, growing once it is three fifths full) and read the table front to back.
     * Orientations it rated the same were tried in that order, so plans made "as v1" depend on it.
     */
    static func tableOrder(_ entered: JList<JList<Double>>) -> JList<JList<Double>> {
        var mask = 7
        var keys = JList<JList<Double>?>(repeating: nil, count: 8)
        var hashes = JList<Int>(repeating: 0, count: 8)
        var fill = 0
        for key in entered {
            let hash: Int = tripleHash(key)
            var perturb: Int = hash
            var i: Int = hash & mask
            var placed = false
            var known = false
            while !placed && !known {
                let probes = i + 9 <= mask ? 9 : 0
                var j = 0
                while j <= probes {
                    let at = i + j
                    if keys[at] == nil {
                        keys[at] = key
                        hashes[at] = hash
                        placed = true
                        break
                    }
                    let there: JList<Double> = keys[at]!
                    if hashes[at] == hash && there[0] == key[0] && there[1] == key[1] && there[2] == key[2] {
                        known = true
                        break
                    }
                    j += 1
                }
                perturb = packerShiftRightUnsigned(perturb, 5)
                i = (i * 5 + 1 + perturb) & mask
            }
            if !placed {
                continue
            }
            fill += 1
            if fill * 5 >= mask * 3 {
                var size = 8
                while size <= fill * 4 {
                    size <<= 1
                }
                let newKeys = JList<JList<Double>?>(repeating: nil, count: size)
                let newHashes = JList<Int>(repeating: 0, count: size)
                let newMask = size - 1
                var s = 0
                while s <= mask {
                    if keys[s] == nil {
                        s += 1
                        continue
                    }
                    let h: Int = hashes[s]
                    var pb: Int = h
                    var q: Int = h & newMask
                    while true {
                        if newKeys[q] == nil {
                            break
                        }
                        var found = false
                        if q + 9 <= newMask {
                            var j = 1
                            while j <= 9 {
                                if newKeys[q + j] == nil {
                                    q = q + j
                                    found = true
                                    break
                                }
                                j += 1
                            }
                        }
                        if found {
                            break
                        }
                        pb = packerShiftRightUnsigned(pb, 5)
                        q = (q * 5 + 1 + pb) & newMask
                    }
                    newKeys[q] = keys[s]
                    newHashes[q] = h
                    s += 1
                }
                keys = newKeys
                hashes = newHashes
                mask = newMask
            }
        }
        let out = JList<JList<Double>>()
        for k in keys {
            if k != nil {
                out.add(k!)
            }
        }
        return out
    }

    /** Orientation order exactly as the first engine produced it (equally rated ones in its table order). */
    static func v1Orientations(_ it: ItemType) -> JList<JList<Double>> {
        let l = it.length
        let w = it.width
        let h = it.height
        let mode = it.rotationMode()
        let entered = JList<JList<Double>>()
        if mode == "any" {
            entered.add(JList<Double>.of(l, w, h))
            entered.add(JList<Double>.of(l, h, w))
            entered.add(JList<Double>.of(w, l, h))
            entered.add(JList<Double>.of(w, h, l))
            entered.add(JList<Double>.of(h, l, w))
            entered.add(JList<Double>.of(h, w, l))
        } else if mode == "upright" {
            entered.add(JList<Double>.of(l, w, h))
            entered.add(JList<Double>.of(w, l, h))
        } else {
            entered.add(JList<Double>.of(l, w, h))
        }
        let dims = tableOrder(entered)
        dims.sort { (a: JList<Double>, b: JList<Double>) -> Int in
            let c = Models.cmp(a[2], b[2])
            return c != 0 ? c : Models.cmp(-a[0] * a[1], -b[0] * b[1])
        }
        return dims
    }

    // -------------------------------------------------------------------------- one pass
    /** Thickness of the index slabs: about the middle size of the freight. */
    public static func slabSize(_ items: JList<ItemType>) -> Double {
        let mids = JList<JList<Double>>()
        for it in items {
            if it.quantity > 0 {
                mids.add(JList<Double>.of(dims(it)[1], Double(it.quantity)))
            }
        }
        if mids.isEmpty() {
            return 100.0
        }
        mids.sort { (a: JList<Double>, b: JList<Double>) -> Int in
            return Packer.compareKeys(a, b)
        }
        var total = 0
        for m in mids {
            total += jLong(m[1])
        }
        let half: Double = Double(total) / 2.0
        var seen = 0
        var size: Double = mids.get(mids.size() - 1)[0]
        for m in mids {
            seen += jLong(m[1])
            if Double(seen) >= half {
                size = m[0]
                break
            }
        }
        let atLeast: Double = size > 30.0 ? size : 30.0
        return atLeast < 200.0 ? atLeast : 200.0
    }

    /** The place of a line in the loading order of a variant. */
    private final class SortKey {
        var negStop: Double = 0.0
        var groupVolume: Double = 0.0
        var groupName: String = ""
        var negPriority: Int = 0
        var zoned: Int = 0
        var zoneStart: Double = 0.0
        var longRank: Int = 0
        var carriesNothing: Bool = false
        var strategy: JList<Double> = JList<Double>()

        init() {
        }
    }

    private static func sorted(_ ctxs: JList<PackerCtx>, _ variant: Variant) throws -> JList<PackerCtx> {
        let found: Ordering? = STRATEGIES.get(variant.ordering)
        if found == nil {
            throw IllegalArgumentException(Models.quoted(variant.ordering))
        }
        let key: Ordering = found!
        // PORT: a line is a key by what it is (see the end of PackerCtx.swift); the map is only read by key
        let keys = JMap<PackerCtx, SortKey>()
        for c in ctxs {
            let it = c.item
            let k = SortKey()
            k.longRank = (variant.longFirst && it.freightType == "long") ? 0 : 1
            // Freight that can carry nothing goes last so it ends up on top / near the doors.
            k.carriesNothing = it.topLoadLimit() <= 0 || it.placement == "top"
            // freight tied to a loading zone goes in first, the zone nearest the front wall first
            k.zoned = c.hasZone ? 0 : 1
            k.zoneStart = c.hasZone ? c.zone0 : 0.0
            k.negPriority = -it.priority
            k.strategy = key(it)
            k.groupVolume = c.groupVolume
            k.groupName = c.groupName
            k.negStop = -c.stop        // last stop first; freight without a stop goes in deepest
            keys.put(c, k)
        }
        let byStop: Bool = variant.byStop
        let byGroup: Bool = variant.byGroup
        let out = JList<PackerCtx>(ctxs)
        out.sort { (ca: PackerCtx, cb: PackerCtx) -> Int in
            let a: SortKey = keys.get(ca)!
            let b: SortKey = keys.get(cb)!
            var c: Int
            if byStop {
                c = Models.cmp(a.negStop, b.negStop)
                if c != 0 {
                    return c
                }
            }
            if byGroup {
                c = Models.cmp(a.groupVolume, b.groupVolume)
                if c != 0 {
                    return c
                }
                c = Models.compareText(a.groupName, b.groupName)
                if c != 0 {
                    return c
                }
            }
            c = jCompare(a.negPriority, b.negPriority)
            if c != 0 {
                return c
            }
            c = jCompare(a.zoned, b.zoned)
            if c != 0 {
                return c
            }
            c = Models.cmp(a.zoneStart, b.zoneStart)
            if c != 0 {
                return c
            }
            c = jCompare(a.longRank, b.longRank)
            if c != 0 {
                return c
            }
            c = jCompare(a.carriesNothing, b.carriesNothing)
            if c != 0 {
                return c
            }
            return Packer.compareKeys(a.strategy, b.strategy)
        }
        return out
    }

    /** A line and the number of one of its units. */
    final class CtxUnit {
        let ctx: PackerCtx
        let unit: Int

        init(_ ctx: PackerCtx, _ unit: Int) {
            self.ctx = ctx
            self.unit = unit
        }
    }

    /** Loading order of the units for an item-driven pass. */
    static func orderUnits(_ ctxs: JList<PackerCtx>, _ variant: Variant) throws -> JList<CtxUnit> {
        let out = JList<CtxUnit>()
        for c in try sorted(ctxs, variant) {
            var n = 1
            while n <= c.item.quantity {
                out.add(CtxUnit(c, n))
                n += 1
            }
        }
        return out
    }

    /** Item lines in order of preference, split into groups that are loaded one after another. */
    static func groups(_ ctxs: JList<PackerCtx>, _ variant: Variant) throws -> JList<JList<PackerCtx>> {
        let groups = JList<JList<PackerCtx>>()
        for c in try sorted(ctxs, variant) {
            var together = false
            if !groups.isEmpty() {
                let f: PackerCtx = groups.get(groups.size() - 1).get(0)
                let sameStop: Bool = !variant.byStop || -f.stop == -c.stop
                let samePriority: Bool = !variant.strictPriority || f.item.priority == c.item.priority
                let sameGroup: Bool = !variant.byGroup || (f.groupVolume == c.groupVolume && f.groupName == c.groupName)
                together = sameStop && samePriority && sameGroup
            }
            if together {
                groups.get(groups.size() - 1).add(c)
            } else {
                let g = JList<PackerCtx>()
                g.add(c)
                groups.add(g)
            }
        }
        return groups
    }

    private final class LeftUnit {
        let ctx: PackerCtx
        let unit: Int
        let reason: String

        init(_ ctx: PackerCtx, _ unit: Int, _ reason: String) {
            self.ctx = ctx
            self.unit = unit
            self.reason = reason
        }
    }

    public static func runVariant(_ truck: Truck, _ items: JList<ItemType>, _ opts: PackOptions, _ variant: Variant) throws -> PackResult {
        return try runVariant(truck, items, opts, variant, nil, nil, nil)
    }

    public static func runVariant(_ truck: Truck, _ items: JList<ItemType>, _ opts: PackOptions, _ variant: Variant,
                                  _ slab: Double?, _ deadline: Double?) throws -> PackResult {
        return try runVariant(truck, items, opts, variant, slab, deadline, nil)
    }

    /**
     * Run one constructive pass and return its plan.
     *
     * `standing` is freight that is already in place and is not moved: the pass loads the
     * quantities in `items` around and after it. Its placements come first in the result.
     *
     * slab: thickness of the index slabs; null: chosen from the freight
     * deadline: moment on the `Py.perfCounter()` clock after which nothing more is tried; null: no limit
     */
    public static func runVariant(_ truck: Truck, _ items: JList<ItemType>, _ opts: PackOptions, _ variant: Variant,
                                  _ slab: Double?, _ deadline: Double?, _ standing: JList<Placement>?) throws -> PackResult {
        let ctxs = JList<PackerCtx>()
        for i in 0..<items.size() {
            if items.get(i).quantity > 0 {
                ctxs.add(try PackerCtx(items.get(i), i, truck, variant.orient, opts))
            }
        }
        let volumes = JMap<String, Double>()
        for c in ctxs {
            let g: String? = c.item.group
            if g != nil && !g!.isEmpty {
                volumes.put(g!, volumes.getOrDefault(g!, 0.0) + c.item.volume() * Double(c.item.quantity))
            }
        }
        for c in ctxs {
            let g: String? = c.item.group
            if g != nil && !g!.isEmpty {
                c.groupVolume = volumes.get(g!)!
                c.groupName = g!
            }
        }
        var sameSku = false
        for it in items {
            if it.sameSkuStack {
                sameSku = true
                break
            }
        }
        if sameSku {
            // where a unit may stand then depends on which item it is, not only on its shape
            for c in ctxs {
                c.sig.add("#")
                c.sig.add(c.item.itemId)
            }
        }
        let hasStanding: Bool = standing != nil && !standing!.isEmpty()
        var limits = false
        for c in ctxs {
            if c.cap < INF {
                limits = true
                break
            }
        }
        if !limits && standing != nil {
            for p in standing! {
                if items.get(p.line).topLoadLimit() < INF {
                    limits = true
                    break
                }
            }
        }
        var cap: Double? = nil
        if variant.heightCap < 1.0 {
            var tallest: Double = 0.0
            var first = true
            for c in ctxs {
                if c.orients.length == 0 {
                    continue
                }
                var lowest: Double = c.orients[0][2]
                for d in c.orients {
                    if d[2] < lowest {
                        lowest = d[2]
                    }
                }
                if first || lowest > tallest {
                    tallest = lowest
                    first = false
                }
            }
            let share: Double = truck.height * variant.heightCap
            cap = tallest > share ? tallest : share
        }
        let slabUsed: Double = slab != nil && slab! != 0.0 ? slab! : slabSize(items)
        let packer = try PackPass(truck, opts, slabUsed, cap, limits, variant.orient == "v1")
        // Freight that is already in place (`standing`): its lines are in `items` with the
        // quantity still to be loaded, and its units are numbered from 1.
        let firstUnit = JList<Int>(repeating: 0, count: items.size())
        if hasStanding {
            let byLine = JMap<Int, PackerCtx>()
            for c in ctxs {
                byLine.put(c.line, c)
            }
            for p in standing! {
                var found: PackerCtx? = byLine.get(p.line)
                if found == nil {
                    found = try PackerCtx(items.get(p.line), p.line, truck, variant.orient, opts)
                    byLine.put(p.line, found!)
                }
                let c: PackerCtx = found!
                _ = try packer.preload(c, p.unit, p.x, p.y, p.z, p.l, p.w, p.h)
                if p.unit > firstUnit[p.line] {
                    firstUnit[p.line] = p.unit
                }
            }
        }

        var left = JList<LeftUnit>()
        var timedOut = false
        if variant.fill == "points" {
            let remaining = JList<Int>(repeating: 0, count: items.size())
            for c in ctxs {
                remaining[c.line] = c.item.quantity
            }
            for group in try groups(ctxs, variant) {
                if deadline != nil {
                    if try Py.perfCounter() > deadline! {
                        timedOut = true
                        break
                    }
                }
                try packer.fillPoints(group, remaining, firstUnit)
            }
            for c in try sorted(ctxs, variant) {
                let done: Int = c.item.quantity - remaining[c.line]
                let why: String
                if timedOut {
                    why = "time"
                } else if c.problem != nil {
                    why = c.problem!
                } else {
                    let apart: Bool = try packer.keptApart(c)
                    why = apart ? "segregation" : "space"
                }
                var unit = done + 1
                while unit <= c.item.quantity {
                    left.add(LeftUnit(c, unit + firstUnit[c.line], why))
                    unit += 1
                }
            }
        } else {
            var n = 0
            for cu in try orderUnits(ctxs, variant) {
                let ctx: PackerCtx = cu.ctx
                let unit: Int = cu.unit + firstUnit[ctx.line]
                if deadline != nil && (n & 63) == 0 {
                    if try Py.perfCounter() > deadline! {
                        timedOut = true
                    }
                }
                n += 1
                if timedOut {
                    left.add(LeftUnit(ctx, unit, "time"))
                    continue
                }
                let put: Placement? = try packer.tryPlace(ctx, unit)
                if put == nil {
                    left.add(LeftUnit(ctx, unit, packer.reason))
                }
            }
        }

        // Freight placed later creates new surfaces: give what was left behind another chance.
        for _ in 0..<3 {
            if timedOut || left.isEmpty() {
                break
            }
            var progress = false
            let still = JList<LeftUnit>()
            for u in left {
                if u.reason == "size" || u.reason == "door" {
                    still.add(u)
                } else {
                    let put: Placement? = try packer.tryPlace(u.ctx, u.unit)
                    if put == nil {
                        still.add(LeftUnit(u.ctx, u.unit, packer.reason))
                    } else {
                        progress = true
                    }
                }
            }
            left = still
            if !progress {
                break
            }
        }

        let label: String = try variant.label()
        let res = PackResult(truck, packer.placed, label, opts.mode)
        var units = 0
        let volume = Models.Sum()
        for c in ctxs {
            units += c.item.quantity
            volume.add(c.item.volume() * Double(c.item.quantity))
        }
        let standingVolume = Models.Sum()
        if standing != nil {
            for p in standing! {
                standingVolume.add(p.l * p.w * p.h)
            }
        }
        res.totalUnits = units + (standing == nil ? 0 : standing!.size())
        res.totalVolume = volume.value() + standingVolume.value()
        let counts = JTreeMap<Int, JMap<String, Int>>()
        for u in left {
            let byReason: JMap<String, Int> = counts.computeIfAbsent(u.ctx.line) { (k: Int) -> JMap<String, Int> in
                return JMap<String, Int>()
            }
            byReason.merge(u.reason, 1) { (a: Int, b: Int) -> Int in
                return a + b
            }
        }
        for e in counts.entrySet() {
            let line: Int = e.key
            var total = 0
            var reason: String? = nil
            var most = 0
            for r in e.value.entrySet() {
                total += r.value
                if reason == nil || r.value > most {
                    reason = r.key
                    most = r.value
                }
            }
            res.unplaced.add(PackResult.Left(items.get(line), total))
            // PORT: a line is in `counts` with at least one reason, so there is one here
            res.unplacedDetail.add(Unplaced(line, items.get(line), total, reason!))
        }
        return res
    }

    // ------------------------------------------------------------- entry point of the first version, kept working
    public static func pack(_ truck: Truck, _ items: JList<ItemType>) throws -> PackResult {
        return try Optimizer.pack(truck, items, nil, nil)
    }

    public static func pack(_ truck: Truck, _ items: JList<ItemType>, _ strategies: JList<String>?) throws -> PackResult {
        return try Optimizer.pack(truck, items, strategies, nil)
    }

    /** Try several orderings and return the best plan (see `Optimizer.optimize`). */
    public static func pack(_ truck: Truck, _ items: JList<ItemType>, _ strategies: JList<String>?,
                            _ options: PackOptions?) throws -> PackResult {
        return try Optimizer.pack(truck, items, strategies, options)
    }

    /** An item and the number of one of its units. */
    public final class ItemUnit {
        public let item: ItemType
        public let unit: Int

        public init(_ item: ItemType, _ unit: Int) {
            self.item = item
            self.unit = unit
        }
    }

    /** Units in loading order for a sort key, the way the first engine version ordered them. */
    static func expand(_ items: JList<ItemType>, _ key: Ordering) -> JList<ItemUnit> {
        let ordered = JList<ItemType>(items)
        ordered.sort { (a: ItemType, b: ItemType) -> Int in
            var c: Int = jCompare(-a.priority, -b.priority)
            if c != 0 {
                return c
            }
            c = jCompare(!a.stackable, !b.stackable)
            if c != 0 {
                return c
            }
            return Packer.compareKeys(key(a), key(b))
        }
        let out = JList<ItemUnit>()
        for it in ordered {
            var n = 1
            while n <= it.quantity {
                out.add(ItemUnit(it, n))
                n += 1
            }
        }
        return out
    }
}

// PORT: helper. Java's `Long.rotateLeft(v, n)`.
private func packerRotateLeft(_ v: Int, _ n: Int) -> Int {
    let u = UInt(bitPattern: v)
    return Int(bitPattern: (u << UInt(n)) | (u >> UInt(64 - n)))
}

// PORT: helper. Java's `v >>> n` of a `long`: zeros come in from the left.
private func packerShiftRightUnsigned(_ v: Int, _ n: Int) -> Int {
    return Int(bitPattern: UInt(bitPattern: v) >> UInt(n))
}
