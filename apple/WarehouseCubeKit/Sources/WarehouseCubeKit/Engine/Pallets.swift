import Foundation

/**
 * Building handling units: cartons on a pallet, items in a crate or a carton.
 *
 * A handling unit is planned with the same engine as a trailer. A pallet is a small space whose
 * floor is the pallet's deck (a raised floor in the engine's terms) and whose height is the
 * tallest the finished pallet may be; a crate or carton is a box with its inside dimensions.
 * Whatever is built is replayed by the independent checker, like every trailer plan.
 *
 * Two ways to fill a unit:
 *
 * - One product per unit. Layers are laid out directly: a plain grid, or two blocks
 * turned against each other. `column` stacks identical layers; `interlock` turns
 * every other layer by 180 degrees so that the seams do not line up. Interlocking is only used
 * when the checker accepts it (every carton supported well enough); otherwise the layers are
 * stacked in columns and the result says so.
 * - Mixed. The general packing heuristic fills one unit after another.
 *
 * Both are heuristics. Nothing here is called optimal, and nothing models stretch wrap, straps
 * or corner boards: stability is what the checker measures (support, load limits).
 *
 * Levels nest by repetition: the finished units are freight like any other, so cartons built
 * here can be put on pallets, and pallets into a trailer.
 */
public enum Pallets {

    public static let KINDS: JList<String> = JList<String>.of("pallet", "crate", "carton")
    public static let PATTERNS: JList<String> = JList<String>.of("auto", "column", "interlock")
    public static let EPS: Double = 1e-6
    public static let MAX_UNITS: Int = 2000

    private static let INF: Double = Models.INF

    /** The room inside a crate or carton. */
    public final class Inner {
        public let length: Double
        public let width: Double
        public let height: Double

        public init(_ length: Double, _ width: Double, _ height: Double) {
            self.length = length
            self.width = width
            self.height = height
        }
    }

    /**
     * What freight is built on or into. Lengths in cm, weights in kg.
     *
     * For a pallet `length` x `width` is the deck and `height` its thickness;
     * for a crate or carton they are the outside, and `inner` is the room inside.
     *
     * maxHeight pallet: of the finished unit, deck included
     * maxGross  of the finished unit, tare included
     * overhang  pallet: cm freight may reach over each edge; negative keeps it inside
     */
    public final class Packaging {
        public let name: String
        public let kind: String
        public let length: Double
        public let width: Double
        public let height: Double
        public let inner: Inner?
        public let tare: Double
        public let maxHeight: Double?
        public let maxGross: Double?
        public let overhang: Double
        public let pattern: String

        public init(_ name: String, _ kind: String, _ length: Double, _ width: Double, _ height: Double,
                    _ inner: Inner?, _ tare: Double, _ maxHeight: Double?, _ maxGross: Double?, _ overhang: Double,
                    _ pattern: String) {
            self.name = name
            self.kind = kind
            self.length = length
            self.width = width
            self.height = height
            self.inner = inner
            self.tare = tare
            self.maxHeight = maxHeight
            self.maxGross = maxGross
            self.overhang = overhang
            self.pattern = pattern
        }

        public convenience init(_ name: String, _ kind: String, _ length: Double, _ width: Double, _ height: Double) {
            self.init(name, kind, length, width, height, nil, 0.0, nil, nil, 0.0, "auto")
        }

        public func withName(_ v: String) -> Packaging {
            return Packaging(v, kind, length, width, height, inner, tare, maxHeight, maxGross, overhang, pattern)
        }

        public func withKind(_ v: String) -> Packaging {
            return Packaging(name, v, length, width, height, inner, tare, maxHeight, maxGross, overhang, pattern)
        }

        public func withLength(_ v: Double) -> Packaging {
            return Packaging(name, kind, v, width, height, inner, tare, maxHeight, maxGross, overhang, pattern)
        }

        public func withWidth(_ v: Double) -> Packaging {
            return Packaging(name, kind, length, v, height, inner, tare, maxHeight, maxGross, overhang, pattern)
        }

        public func withHeight(_ v: Double) -> Packaging {
            return Packaging(name, kind, length, width, v, inner, tare, maxHeight, maxGross, overhang, pattern)
        }

        public func withInner(_ v: Inner?) -> Packaging {
            return Packaging(name, kind, length, width, height, v, tare, maxHeight, maxGross, overhang, pattern)
        }

        public func withTare(_ v: Double) -> Packaging {
            return Packaging(name, kind, length, width, height, inner, v, maxHeight, maxGross, overhang, pattern)
        }

        public func withMaxHeight(_ v: Double?) -> Packaging {
            return Packaging(name, kind, length, width, height, inner, tare, v, maxGross, overhang, pattern)
        }

        public func withMaxGross(_ v: Double?) -> Packaging {
            return Packaging(name, kind, length, width, height, inner, tare, maxHeight, v, overhang, pattern)
        }

        public func withOverhang(_ v: Double) -> Packaging {
            return Packaging(name, kind, length, width, height, inner, tare, maxHeight, maxGross, v, pattern)
        }

        public func withPattern(_ v: String) -> Packaging {
            return Packaging(name, kind, length, width, height, inner, tare, maxHeight, maxGross, overhang, v)
        }
    }

    /** One finished handling unit, or several identical ones (`copies`). */
    public final class Unit {
        public var placements: JList<Placement>
        /** line -> units inside one copy */
        public var counts: JMap<Int, Int>
        public var length: Double
        public var width: Double
        public var height: Double
        /** gross: contents and tare */
        public var weight: Double
        /** column | interlock | mixed */
        public var pattern: String
        public var layers: Int?
        /** as the independent checker measured it */
        public var result: PackResult
        public var metrics: PyDict
        public var notes: JList<String>
        public var copies: Int = 1

        public init(_ placements: JList<Placement>, _ counts: JMap<Int, Int>, _ length: Double, _ width: Double,
                    _ height: Double, _ weight: Double, _ pattern: String, _ layers: Int?, _ result: PackResult,
                    _ metrics: PyDict, _ notes: JList<String>) {
            self.placements = placements
            self.counts = counts
            self.length = length
            self.width = width
            self.height = height
            self.weight = weight
            self.pattern = pattern
            self.layers = layers
            self.result = result
            self.metrics = metrics
            self.notes = notes
        }
    }

    /** Units of a line that were not packed, and why. */
    public final class Left {
        public let line: Int
        public let count: Int
        public let reason: String

        public init(_ line: Int, _ count: Int, _ reason: String) {
            self.line = line
            self.count = count
            self.reason = reason
        }
    }

    /** What was built: the space the units were planned in, the units, and what was left. */
    public final class Build {
        public var truck: Truck
        public var units: JList<Unit>
        public var left: JList<Left>

        public init(_ truck: Truck, _ units: JList<Unit>, _ left: JList<Left>) {
            self.truck = truck
            self.units = units
            self.left = left
        }
    }

    /** The part of the space freight may occupy. */
    public final class Region {
        public let xFrom: Double
        public let xTo: Double
        public let yFrom: Double
        public let yTo: Double
        public let floor: Double

        public init(_ xFrom: Double, _ xTo: Double, _ yFrom: Double, _ yTo: Double, _ floor: Double) {
            self.xFrom = xFrom
            self.xTo = xTo
            self.yFrom = yFrom
            self.yTo = yTo
            self.floor = floor
        }
    }

    /** The space freight is planned into, and the part of it freight may occupy. */
    public final class Space {
        public let truck: Truck
        public let region: Region

        public init(_ truck: Truck, _ region: Region) {
            self.truck = truck
            self.region = region
        }
    }

    private static func larger(_ a: Double, _ b: Double) throws -> Double {
        return try Analysis.larger(a, b)
    }

    private static func smaller(_ a: Double, _ b: Double) throws -> Double {
        return try Analysis.smaller(a, b)
    }

    /** How many whole times `b` goes into `a`, rounding toward minus infinity. */
    static func wholeTimes(_ a: Double, _ b: Double) throws -> Double {
        if b == 0.0 {
            throw ArithmeticException("float floor division by zero")
        }
        let mod: Double = a.truncatingRemainder(dividingBy: b)
        var div: Double = (a - mod) / b
        if mod != 0.0 && (b < 0) != (mod < 0) {
            div -= 1.0
        }
        if div != 0.0 {
            var floor: Double = div.rounded(.down)
            if div - floor > 0.5 {
                floor += 1.0
            }
            return floor
        }
        // Math.copySign(0.0, a / b)
        let quotient: Double = a / b
        return quotient.sign == .minus ? -0.0 : 0.0
    }

    public static func checkPackaging(_ p: Packaging) throws {
        if !KINDS.contains(p.kind) {
            throw IllegalArgumentException("unknown kind of packaging '" + p.kind + "'")
        }
        if !PATTERNS.contains(p.pattern) {
            throw IllegalArgumentException("unknown stacking pattern '" + p.pattern + "'")
        }
        if try smaller(p.length, p.width) <= 0 || p.height < 0 || p.tare < 0 {
            throw IllegalArgumentException("the size of the packaging must be positive")
        }
        if p.maxGross != nil && p.maxGross! <= p.tare {
            throw IllegalArgumentException("the maximum gross weight must be more than the tare weight")
        }
        if p.kind == "pallet" {
            if p.maxHeight == nil || p.maxHeight! <= p.height + EPS {
                throw IllegalArgumentException("a pallet needs a maximum height that is more than its deck height")
            }
            if p.overhang < 0 {
                let across: Double = try smaller(p.length, p.width)
                if 2 * -p.overhang >= across - EPS {
                    throw IllegalArgumentException("the underhang leaves no room on the deck")
                }
            }
        } else {
            let `in`: Inner? = p.inner
            if `in` == nil {
                throw IllegalArgumentException("a crate or carton needs its inside dimensions")
            }
            let least: Double = try smaller(smaller(`in`!.length, `in`!.width), `in`!.height)
            if least <= 0 {
                throw IllegalArgumentException("a crate or carton needs its inside dimensions")
            }
            let longer: Bool = `in`!.length > p.length + EPS || `in`!.width > p.width + EPS
            if longer || `in`!.height > p.height + EPS {
                throw IllegalArgumentException(
                        "the inside of a crate or carton cannot be larger than its outside")
            }
        }
    }

    private static func room(_ l: Double, _ w: Double, _ h: Double, _ payload: Double, _ equipment: String,
                             _ obstacles: JList<Obstacle>) -> Truck {
        return Truck(l, w, h, payload, equipment, nil, nil, nil, nil, nil, nil, nil, obstacles)
    }

    /** The space freight is planned into, and the part of it freight may occupy. */
    public static func space(_ p: Packaging) throws -> Space {
        try checkPackaging(p)
        let payload: Double = p.maxGross == nil ? INF : p.maxGross! - p.tare
        if !(p.kind == "pallet") {
            let `in`: Inner = p.inner!
            return Space(room(`in`.length, `in`.width, `in`.height, payload, p.kind, JList<Obstacle>()),
                    Region(0.0, `in`.length, 0.0, `in`.width, 0.0))
        }
        let m: Double = try larger(p.overhang, 0.0)       // the space reaches this far beyond the deck on every side
        let u: Double = try larger(-p.overhang, 0.0)      // freight keeps this far from the deck's edges
        let L: Double = p.length + 2 * m
        let W: Double = p.width + 2 * m
        let H: Double = p.maxHeight!
        let obstacles = JList<Obstacle>()
        if p.height > EPS {
            obstacles.add(Obstacle("Deck", m, m, 0.0, p.length, p.width, p.height, "raised_floor", true,
                    nil, true, true))
        }
        var strips = JList<JList<Double>>()
        if m > EPS && p.height > EPS {          // nothing stands on the ground beside the pallet
            strips = JList<JList<Double>>()
            strips.add(JList<Double>.of(0.0, 0.0, 0.0, m, W, p.height))
            strips.add(JList<Double>.of(m + p.length, 0.0, 0.0, m, W, p.height))
            strips.add(JList<Double>.of(m, 0.0, 0.0, p.length, m, p.height))
            strips.add(JList<Double>.of(m, m + p.width, 0.0, p.length, m, p.height))
        } else if u > EPS {                       // nothing stands on the rim of the deck
            let z: Double = p.height
            let h: Double = H - p.height
            strips = JList<JList<Double>>()
            strips.add(JList<Double>.of(0.0, 0.0, z, u, W, h))
            strips.add(JList<Double>.of(L - u, 0.0, z, u, W, h))
            strips.add(JList<Double>.of(u, 0.0, z, L - 2 * u, u, h))
            strips.add(JList<Double>.of(u, W - u, z, L - 2 * u, u, h))
        }
        for i in 0..<strips.length {
            let s: JList<Double> = strips[i]
            obstacles.add(Obstacle("Clear " + String(i + 1), s[0], s[1], s[2], s[3], s[4], s[5], "keep_clear", false,
                    nil, false, false))
        }
        return Space(room(L, W, H, payload, "pallet", obstacles), Region(u, L - u, u, W - u, p.height))
    }

    public static func unitOptions(_ options: PackOptions?) throws -> PackOptions {
        return try unitOptions(options, 2.0)
    }

    /**
     * Engine options for building a unit: it is built from above, so nothing about doors, reach
     * or loading zones applies. Categories that must be kept apart in a trailer, in any way, are
     * not put into the same unit.
     */
    public static func unitOptions(_ options: PackOptions?, _ timeLimit: Double) throws -> PackOptions {
        let base: PackOptions
        if options != nil {
            base = options!
        } else {
            base = try PackOptions()
        }
        let apart = JList<Segregation>()
        for s in base.segregation {
            apart.add(Segregation(s.a, s.b, "trailer", 0.0))
        }
        // PORT: one chain of calls in the Java; the builder answers itself each time, so the chain is
        // cut into a few statements on the same builder.
        let b = try base.toBuilder()
        _ = try b.mode("max_volume").enforceAccess(false).reachLimit(nil).enforceStopOrder(false)
        _ = try b.timeLimit(timeLimit).maxAlternatives(1).strategies(nil).zones(JMap<String, PackOptions.Span>())
        _ = try b.categoryZones(JMap<String, String>()).equipmentRules(JMap<String, JList<String>>()).keepGroups(false)
        _ = try b.splitGroups(JSet<String>()).sets(JList<ProductSet>()).segregation(apart)
        return try b.build()
    }

    // ------------------------------------------------------------------------- one product per unit
    /** One way to lay a layer: rectangles (x, y, l, w) from the layer's own corner, and the layer's height. */
    private final class Layer {
        let rects: JList<JList<Double>>
        let h: Double
        let mixed: Bool
        let bx: Double
        let by: Double

        init(_ rects: JList<JList<Double>>, _ h: Double, _ mixed: Bool) throws {
            self.rects = rects
            self.h = h
            self.mixed = mixed
            var x: Double = rects.get(0)[0] + rects.get(0)[2]
            var y: Double = rects.get(0)[1] + rects.get(0)[3]
            for r in rects {
                x = try Pallets.larger(x, r[0] + r[2])
                y = try Pallets.larger(y, r[1] + r[3])
            }
            self.bx = x
            self.by = y
        }
    }

    private static func compareRows(_ a: JList<Double>, _ b: JList<Double>) -> Int {
        for k in 0..<a.length {
            let c: Int = Models.cmp(a[k], b[k])
            if c != 0 {
                return c
            }
        }
        return 0
    }

    private static func sortedRows(_ rows: JList<JList<Double>>) -> JList<JList<Double>> {
        let out = JList<JList<Double>>(rows)
        out.sort { (a: JList<Double>, b: JList<Double>) -> Int in
            return compareRows(a, b)
        }
        return out
    }

    private static func holds(_ triples: JList<JList<Double>>, _ a: Double, _ b: Double, _ c: Double) -> Bool {
        for t in triples {
            if t[0] == a && t[1] == b && t[2] == c {
                return true
            }
        }
        return false
    }

    private static func block(_ x0: Double, _ y0: Double, _ l: Double, _ w: Double, _ nx: Int,
                              _ ny: Int) -> JList<JList<Double>> {
        let out = JList<JList<Double>>()
        for i in stride(from: 0, to: nx, by: 1) {
            for j in stride(from: 0, to: ny, by: 1) {
                out.add(JList<Double>.of(x0 + Double(i) * l, y0 + Double(j) * w, l, w))
            }
        }
        return out
    }

    private static func addLayer(_ out: JList<Layer>, _ seen: JSet<JList<Double>>, _ rects: JList<JList<Double>>,
                                 _ h: Double, _ mixed: Bool) throws {
        if rects.isEmpty() {
            return
        }
        // PORT: a list of floats as a member of a set: equal when the floats are equal as numbers
        // (the Java compares them by their bits, and adds 0.0 so that -0.0 is 0.0 here too).
        let key = JList<Double>()
        key.add(h + 0.0)
        for r in sortedRows(rects) {
            for v in r {
                key.add(v + 0.0)
            }
        }
        if !seen.add(key) {
            return
        }
        let layer = try Layer(rects, h, mixed)
        out.add(layer)
    }

    private static func joined(_ a: JList<JList<Double>>, _ b: JList<JList<Double>>) -> JList<JList<Double>> {
        let out = JList<JList<Double>>(a)
        out.addAll(b)
        return out
    }

    /** Ways to lay one layer of this product, most cartons first. */
    private static func layerPatterns(_ item: ItemType, _ roomL: Double, _ roomW: Double,
                                      _ roomH: Double) throws -> JList<Layer> {
        let allowed = JList<JList<Double>>()
        for o in item.orientations() {
            let l: Double = Py.round(o[0], 6)
            let w: Double = Py.round(o[1], 6)
            let h: Double = Py.round(o[2], 6)
            if !holds(allowed, l, w, h) {
                allowed.add(JList<Double>.of(l, w, h))
            }
        }
        let out = JList<Layer>()
        let seen = JSet<JList<Double>>()
        for t in sortedRows(allowed) {
            let a: Double = t[0]
            let b: Double = t[1]
            let h: Double = t[2]
            if h > roomH + EPS || a > roomL + EPS || b > roomW + EPS {
                continue
            }
            let nx: Int = try jLong(wholeTimes(roomL + EPS, a))
            let ny: Int = try jLong(wholeTimes(roomW + EPS, b))
            try addLayer(out, seen, block(0.0, 0.0, a, b, nx, ny), h, false)
            if abs(a - b) < EPS || !holds(allowed, b, a, h) {
                continue
            }
            for k in stride(from: 1, through: nx, by: 1) {          // k columns as entered, the rest of the length turned
                let nx2: Int = try jLong(wholeTimes(roomL - Double(k) * a + EPS, b))
                let ny2: Int = try jLong(wholeTimes(roomW + EPS, a))
                if nx2 != 0 && ny2 != 0 {
                    let first = block(0.0, 0.0, a, b, k, ny)
                    let turned = block(Double(k) * a, 0.0, b, a, nx2, ny2)
                    try addLayer(out, seen, joined(first, turned), h, true)
                }
            }
            for j in stride(from: 1, through: ny, by: 1) {          // j rows as entered, the rest of the width turned
                let nx2: Int = try jLong(wholeTimes(roomL + EPS, b))
                let ny2: Int = try jLong(wholeTimes(roomW - Double(j) * b + EPS, a))
                if nx2 != 0 && ny2 != 0 {
                    let first = block(0.0, 0.0, a, b, nx, j)
                    let turned = block(0.0, Double(j) * b, b, a, nx2, ny2)
                    try addLayer(out, seen, joined(first, turned), h, true)
                }
            }
        }
        out.sort { (p: Layer, q: Layer) -> Int in
            var c: Int = jCompare(-p.rects.size(), -q.rects.size())
            if c == 0 {
                c = Models.cmp(p.h, q.h)
            }
            return c != 0 ? c : jCompare(p.mixed, q.mixed)
        }
        return out
    }

    private static func stack(_ item: ItemType, _ line: Int, _ pattern: Layer, _ layers: Int, _ units: Int,
                              _ interlock: Bool, _ region: Region) -> JList<Placement> {
        let x0: Double = region.xFrom + (region.xTo - region.xFrom - pattern.bx) / 2      // centred on the deck
        let y0: Double = region.yFrom + (region.yTo - region.yFrom - pattern.by) / 2
        let rects = sortedRows(pattern.rects)
        let placements = JList<Placement>()
        for layer in stride(from: 0, to: layers, by: 1) {
            for r in rects {
                if placements.size() >= units {
                    return placements
                }
                var x: Double = r[0]
                var y: Double = r[1]
                let l: Double = r[2]
                let w: Double = r[3]
                if interlock && layer % 2 != 0 {          // turned by 180 degrees
                    x = pattern.bx - x - l
                    y = pattern.by - y - w
                }
                let n: Int = placements.size() + 1
                let z: Double = region.floor + Double(layer) * pattern.h
                placements.add(Placement(n, item, n, x0 + x, y0 + y, z, l, w, pattern.h, line))
            }
        }
        return placements
    }

    private final class Filled {
        let placements: JList<Placement>
        let result: PackResult
        let pattern: String
        let layers: Int?
        let notes: JList<String>

        init(_ placements: JList<Placement>, _ result: PackResult, _ pattern: String, _ layers: Int?,
             _ notes: JList<String>) {
            self.placements = placements
            self.result = result
            self.pattern = pattern
            self.layers = layers
            self.notes = notes
        }
    }

    /** The fullest unit of one product the checker accepts, with at most `want` units. */
    private static func fillSingle(_ p: Packaging, _ truck: Truck, _ region: Region, _ item: ItemType, _ line: Int,
                                   _ want: Int, _ opts: PackOptions) throws -> Filled? {
        let roomH: Double = truck.height - region.floor
        let patterns = try layerPatterns(item, region.xTo - region.xFrom, region.yTo - region.yFrom, roomH)
        if patterns.isEmpty() {
            return nil
        }
        let byWeight: Int
        if item.weight <= 0 || truck.maxWeight == INF {
            byWeight = want
        } else {
            byWeight = try jLong(wholeTimes(truck.maxWeight + EPS, item.weight))
        }
        var best: Filled? = nil
        var tried: Int = 0
        for pattern in patterns {
            let perLayer: Int = pattern.rects.size()
            var layers: Int = try jLong(wholeTimes(roomH + EPS, pattern.h))
            if item.topLoadLimit() <= 0 {
                layers = 1
            }
            if item.maxStack != nil {
                layers = Swift.min(layers, Swift.max(1, item.maxStack!))
            }
            // PORT: `&*` because the product of two longs wraps around in Java and stops the program in Swift.
            let cap: Int = Swift.min(Swift.min(want, byWeight), perLayer &* layers)
            if cap <= 0 || (best != nil && cap <= best!.placements.size()) {
                continue
            }
            tried += 1
            if tried > 6 {
                break
            }
            let wantInterlock: Bool = pattern.mixed && (p.pattern == "auto" || p.pattern == "interlock")
            let notes = JList<String>()
            if p.pattern == "interlock" && !pattern.mixed {
                notes.add("Interlocking is not possible with this layer: every carton lies the same way.")
            }
            var found: Filled? = nil
            var units: Int = cap
            while units > 0 && found == nil {
                let need: Int = -jFloorDiv(-units, perLayer)
                let ways: JList<Bool> = wantInterlock && need > 1 ? JList<Bool>.of(true, false) : JList<Bool>.of(false)
                for interlock in ways {
                    let placed = stack(item, line, pattern, need, units, interlock, region)
                    let res: PackResult = try Optimizer.assess(truck, placed, opts)
                    if Py.truthy(res.validation.get("ok")) {
                        if wantInterlock && need > 1 && !interlock {
                            notes.add("Interlocked layers did not pass the check (not every carton would be "
                                    + "supported well enough), so the layers are stacked in columns.")
                        }
                        found = Filled(res.placements, res, interlock ? "interlock" : "column", jInt32(need),
                                notes)
                        break
                    }
                }
                if found == nil {            // take the top layer off and try again
                    units = (need - 1) * perLayer
                }
            }
            if found != nil && (best == nil || found!.placements.size() > best!.placements.size()) {
                best = found
            }
        }
        return best
    }

    private static func finish(_ p: Packaging, _ truck: Truck, _ region: Region, _ placements: JList<Placement>,
                               _ res: PackResult, _ pattern: String, _ layers: Int?,
                               _ notes: JList<String>) throws -> Unit {
        let counts = JMap<Int, Int>()
        let weights = Models.Sum()
        let volumes = Models.Sum()
        for q in placements {
            counts.merge(q.line, 1, { (a: Int, b: Int) -> Int in a + b })
            weights.add(q.item.weight)
            volumes.add(q.l * q.w * q.h)
        }
        let contents: Double = weights.value()
        let volume: Double = volumes.value()
        let room: Double = (region.xTo - region.xFrom) * (region.yTo - region.yFrom)
                * (truck.height - region.floor)
        let length: Double
        let width: Double
        var height: Double
        let over: Double
        if p.kind == "pallet" {
            let m: Double = try larger(p.overhang, 0.0)
            let q0 = placements.get(0)
            var minX: Double = q0.x
            var maxX: Double = q0.x + q0.l
            var minY: Double = q0.y
            var maxY: Double = q0.y + q0.w
            height = q0.z + q0.h
            for q in placements {
                minX = try smaller(minX, q.x)
                maxX = try larger(maxX, q.x + q.l)
                minY = try smaller(minY, q.y)
                maxY = try larger(maxY, q.y + q.w)
                height = try larger(height, q.z + q.h)
            }
            let x1: Double = minX - m
            let x2: Double = maxX - m
            let y1: Double = minY - m
            let y2: Double = maxY - m
            length = try larger(p.length, x2) - smaller(0.0, x1)
            width = try larger(p.width, y2) - smaller(0.0, y1)
            over = try larger(larger(larger(larger(0.0, -x1), x2 - p.length), -y1), y2 - p.width)
        } else {
            length = p.length
            width = p.width
            height = p.height
            over = 0.0
        }
        let gross: Double = contents + p.tare
        let metrics = PyDict()
        metrics.put("units", placements.size())
        metrics.put("contents_volume", volume)
        metrics.put("volume_utilization", room != 0.0 ? volume / room : 0.0)
        metrics.put("contents_weight", contents)
        metrics.put("gross_weight", gross)
        var weightUtilization: Any? = nil
        if p.maxGross != nil && p.maxGross! != 0.0 {
            weightUtilization = gross / p.maxGross!
        }
        metrics.put("weight_utilization", weightUtilization)
        metrics.put("height", height)
        var heightUtilization: Any? = nil
        if p.maxHeight != nil && p.maxHeight! != 0.0 {
            heightUtilization = height / p.maxHeight!
        }
        metrics.put("height_utilization", heightUtilization)
        metrics.put("overhang", Py.round(over, 4))
        var layersValue: Any? = nil
        if layers != nil {
            layersValue = layers!
        }
        metrics.put("layers", layersValue)
        return Unit(placements, counts, Py.round(length, 4), Py.round(width, 4), Py.round(height, 4), gross,
                pattern, layers, res, metrics, JSet<String>(notes).toList())
    }

    private static func whyNot(_ p: Packaging, _ truck: Truck, _ region: Region, _ item: ItemType) -> String {
        let roomL: Double = region.xTo - region.xFrom
        let roomW: Double = region.yTo - region.yFrom
        let roomH: Double = truck.height - region.floor
        var fits = false
        for o in item.orientations() {
            if o[0] <= roomL + EPS && o[1] <= roomW + EPS && o[2] <= roomH + EPS {
                fits = true
                break
            }
        }
        if !fits {
            return "size"
        }
        if item.weight > truck.maxWeight + EPS {
            return "weight"
        }
        return "space"
    }

    private static func copiesOf(_ units: JList<Unit>) -> Int {
        var n: Int = 0
        for u in units {
            n += u.copies
        }
        return n
    }

    public static func build(_ p: Packaging, _ items: JList<ItemType>, _ mixed: Bool) throws -> Build {
        return try build(p, items, mixed, nil, 2.0)
    }

    public static func build(_ p: Packaging, _ items: JList<ItemType>, _ mixed: Bool,
                             _ options: PackOptions?) throws -> Build {
        return try build(p, items, mixed, options, 2.0)
    }

    /**
     * Build handling units from `items` (line = index in the list). With `mixed` the
     * products share units; without, every unit holds one product.
     */
    public static func build(_ p: Packaging, _ items: JList<ItemType>, _ mixed: Bool, _ options: PackOptions?,
                             _ timeLimit: Double) throws -> Build {
        let space: Space = try Pallets.space(p)
        let truck: Truck = space.truck
        let region: Region = space.region
        let opts: PackOptions = try unitOptions(options, timeLimit)
        let units = JList<Unit>()
        let left = JList<Left>()
        if !mixed {
            for line in 0..<items.size() {
                let item = items.get(line)
                var remaining: Int = item.quantity
                while remaining > 0 && copiesOf(units) < MAX_UNITS {
                    let found: Filled? = try fillSingle(p, truck, region, item, line, remaining, opts)
                    if found == nil {
                        break
                    }
                    let unit: Unit = try finish(p, truck, region, found!.placements, found!.result, found!.pattern,
                            found!.layers, found!.notes)
                    let n: Int = unit.placements.size()
                    unit.copies = n < remaining ? jFloorDiv(remaining, n) : 1      // full units are all alike
                    remaining -= n * unit.copies
                    units.add(unit)
                }
                if remaining > 0 {
                    left.add(Left(line, remaining, whyNot(p, truck, region, item)))
                }
            }
            return Build(truck, units, left)
        }

        let remaining = JList<Int>(repeating: 0, count: items.size())
        for i in 0..<remaining.length {
            remaining[i] = items.get(i).quantity
        }
        var reasons = JMap<Int, String>()
        while anyLeft(remaining) && copiesOf(units) < MAX_UNITS {
            let rest = JList<ItemType>()
            for i in 0..<remaining.length {
                rest.add(items.get(i).withQuantity(remaining[i]))
            }
            let best: PackResult = try Optimizer.optimize(truck, rest, opts).best
            reasons = JMap<Int, String>()
            for u in best.unplacedDetail {
                reasons.put(u.line, u.reason)
            }
            if best.placements.isEmpty() || !Py.truthy(best.validation.get("ok")) {
                break
            }
            let unit: Unit = try finish(p, truck, region, best.placements, best, "mixed", nil, JList<String>())
            for e in unit.counts.entrySet() {
                remaining[e.key] = remaining[e.key] - e.value
            }
            let last: Unit? = units.isEmpty() ? nil : units.get(units.size() - 1)
            var same = false
            if last != nil && palletsSameCounts(last!.counts, unit.counts) {
                // PORT: two signatures are equal when their floats are equal as numbers (the Java
                // compares them by their bits; a signature holds no -0.0).
                same = last!.result.signature().equals(best.signature())
            }
            if same {
                last!.copies += 1
            } else {
                units.add(unit)
            }
        }
        for line in 0..<remaining.length {
            if remaining[line] > 0 {
                let why: String = whyNot(p, truck, region, items.get(line))
                left.add(Left(line, remaining[line],
                        !(why == "space") ? why : reasons.getOrDefault(line, "space")))
            }
        }
        return Build(truck, units, left)
    }

    private static func anyLeft(_ remaining: JList<Int>) -> Bool {
        for n in remaining {
            if n != 0 {
                return true
            }
        }
        return false
    }
}

// PORT: helper. Java's `Map.equals` for two maps of whole numbers: the same keys with the same
// values, in whatever order they were put in.
private func palletsSameCounts(_ a: JMap<Int, Int>, _ b: JMap<Int, Int>) -> Bool {
    if a.size() != b.size() {
        return false
    }
    for e in a.entrySet() {
        let other: Int? = b.get(e.key)
        if other == nil || other! != e.value {
            return false
        }
    }
    return true
}
