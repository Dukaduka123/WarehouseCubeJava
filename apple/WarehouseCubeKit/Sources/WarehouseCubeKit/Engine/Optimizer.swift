import Foundation

/**
 * Runs several packing passes and ranks the resulting plans for the chosen objective.
 *
 * The engine is a heuristic. It builds a number of complete plans, each with a different item
 * ordering and placement preference, checks every one of them with the independent checker in
 * `Verify`, and returns the best few for the objective the user picked. It does not prove
 * that no better plan exists.
 */
public enum Optimizer {

    public static let ENGINE_VERSION: String = "3.0.0"

    private static let EPS: Double = Models.EPS
    private static let INF: Double = Models.INF

    private static func notPositive(_ v: Double) -> Bool {
        return !(v > 0) || v != v || v == INF
    }

    /** Reject input the engine cannot plan with. Callers validate field by field first. */
    public static func checkInputs(_ truck: Truck, _ items: JList<ItemType>) throws {
        let labels = JList<String>.of("length", "width", "height")
        let size = JList<Double>.of(truck.length, truck.width, truck.height)
        for k in 0..<3 {
            if notPositive(size[k]) {
                throw IllegalArgumentException("Trailer " + labels[k] + " must be a positive number.")
            }
        }
        if !(truck.maxWeight > 0) {
            throw IllegalArgumentException("Trailer payload limit must be positive.")
        }
        var i = 1
        while i <= items.size() {
            let it = items.get(i - 1)
            let number: String = String(i)
            let dims = JList<Double>.of(it.length, it.width, it.height)
            for k in 0..<3 {
                if notPositive(dims[k]) {
                    var message: String = "Item " + number + " (" + it.itemId + "): " + labels[k]
                    message += " must be a positive number."
                    throw IllegalArgumentException(message)
                }
            }
            if it.weight < 0 || it.weight != it.weight {
                let message: String = "Item " + number + " (" + it.itemId + "): weight cannot be negative."
                throw IllegalArgumentException(message)
            }
            if it.quantity < 0 {
                var message: String = "Item " + number + " (" + it.itemId
                message += "): quantity must be a whole number, 0 or more."
                throw IllegalArgumentException(message)
            }
            i += 1
        }
        try checkObstacles(truck)
    }

    private static func label(_ o: Obstacle) -> String {
        return o.name != nil && !o.name!.isEmpty ? o.name! : o.kind
    }

    /** Built-in structures must be boxes inside the trailer that do not reach into each other. */
    public static func checkObstacles(_ truck: Truck) throws {
        let obs = JList<Obstacle>(truck.obstacles)
        for o in obs {
            let label: String = Optimizer.label(o)
            for v in JList<Double>.of(o.x, o.y, o.z, o.length, o.width, o.height) {
                if v != v || v == INF || v == -INF {
                    throw IllegalArgumentException(label + ": every measurement must be a number.")
                }
            }
            if !Models.OBSTACLE_KINDS.contains(o.kind) {
                let message: String = label + ": unknown kind of structure '" + o.kind + "'."
                throw IllegalArgumentException(message)
            }
            if o.length <= 0 || o.width <= 0 || o.height <= 0 {
                throw IllegalArgumentException(label + ": length, width and height must be positive.")
            }
            let before: Bool = o.x < -EPS || o.y < -EPS || o.z < -EPS
            let beyondLength: Bool = o.x2() > truck.length + EPS
            let beyondWidth: Bool = o.y2() > truck.width + EPS
            let beyondHeight: Bool = o.z2() > truck.height + EPS
            if before || beyondLength || beyondWidth || beyondHeight {
                throw IllegalArgumentException(label + " reaches outside the trailer.")
            }
            if o.maxLoad != nil && o.maxLoad! < 0 {
                throw IllegalArgumentException(label + ": the load it carries cannot be negative.")
            }
        }
        for i in 0..<obs.size() {
            let a = obs.get(i)
            var j = i + 1
            while j < obs.size() {
                let b = obs.get(j)
                let alongX: Bool = a.x < b.x2() - EPS && a.x2() > b.x + EPS
                let alongY: Bool = a.y < b.y2() - EPS && a.y2() > b.y + EPS
                let alongZ: Bool = a.z < b.z2() - EPS && a.z2() > b.z + EPS
                if alongX && alongY && alongZ {
                    let message: String = Optimizer.label(a) + " and " + Optimizer.label(b) + " reach into each other."
                    throw IllegalArgumentException(message)
                }
                j += 1
            }
        }
    }

    private static func v(_ ordering: String) -> Variant {
        return Variant(ordering)
    }

    private static func v(_ ordering: String, _ orient: String) -> Variant {
        return Variant(ordering).withOrient(orient)
    }

    /** The passes to try for a mode, most promising first. */
    public static func buildVariants(_ opts: PackOptions, _ items: JList<ItemType>) throws -> JList<Variant> {
        if opts.strategies != nil && !opts.strategies!.isEmpty() {
            let strategies: JList<String> = opts.strategies!
            for s in strategies {
                if !Packer.STRATEGIES.containsKey(s) {
                    let known = JList<String>()
                    for name in Packer.STRATEGIES.keySet() {
                        known.add(Models.quoted(name))
                    }
                    var message: String = "Unknown strategy " + Models.quoted(s) + ". Known: ["
                    message += jJoin(", ", known) + "]"
                    throw IllegalArgumentException(message)
                }
            }
            let byStop: Bool = opts.mode == "delivery_stop"
            let out = JList<Variant>()
            for s in strategies {
                for fill in JList<String>.of("points", "items") {
                    out.add(Variant(s).withByStop(byStop).withFill(fill))
                }
            }
            return out
        }

        var hasWeight = false
        var hasLong = false
        let stopsSeen = JSet<Int?>()
        for it in items {
            if it.weight > 0 {
                hasWeight = true
            }
            if it.freightType == "long" {
                hasLong = true
            }
            stopsSeen.add(it.stop)
        }
        let hasStops: Bool = stopsSeen.size() > 1
        // Every ordering can be run gap by gap (default) or item by item as the first version did.
        let base = JList<Variant>()
        let baseItems = JList<Variant>()
        for s in Packer.LEGACY_STRATEGIES {
            base.add(v(s))
            baseItems.add(v(s).withFill("items"))
        }
        let tall: JList<Variant> = JList<Variant>.of(v("largest volume first", "tall"), v("largest base first", "tall"))
        let wall: JList<Variant> = JList<Variant>.of(v("largest volume first", "wall"), v("longest side first", "wall"))
        let heavy: JList<Variant> = hasWeight ? JList<Variant>.of(v("heaviest first"), v("densest first")) : JList<Variant>()
        let small: JList<Variant> = JList<Variant>.of(v("smallest volume first"), v("smallest volume first", "tall"),
                v("smallest volume first").withFill("items"))
        let spread: JList<Variant>
        if hasWeight {
            spread = JList<Variant>.of(v("heaviest first").withHeightCap(0.75), v("largest base first").withHeightCap(0.75),
                    v("heaviest first").withHeightCap(0.5), v("largest base first").withHeightCap(0.5))
        } else {
            spread = JList<Variant>()
        }
        let stops = JList<Variant>()
        for s in Packer.LEGACY_STRATEGIES {
            stops.add(v(s).withByStop(true))
        }
        stops.add(v("largest volume first", "tall").withByStop(true))

        let mode: String = opts.mode
        let out = JList<Variant>()
        switch mode {
        case "max_volume":
            out.addAll(base)
            out.addAll(tall)
            out.addAll(baseItems)
            out.addAll(wall)
            out.addAll(heavy)
        case "max_items":
            out.addAll(small)
            out.addAll(base)
            out.addAll(tall)
            out.addAll(baseItems.subList(0, 2))
            out.addAll(wall)
        case "max_priority":
            for b in base {
                out.add(b.withStrictPriority(true))
            }
            out.addAll(base)
            out.addAll(baseItems)
            out.addAll(tall)
            out.addAll(heavy)
        case "min_length":
            out.addAll(tall)
            out.addAll(base)
            out.addAll(wall)
            out.addAll(baseItems)
            out.addAll(heavy)
        case "weight_balance":
            out.addAll(heavy)
            out.addAll(spread)
            out.addAll(base)
            out.addAll(tall)
            out.addAll(baseItems.subList(0, 2))
        case "delivery_stop":
            out.addAll(stops)
            for s in stops.subList(0, 4) {
                out.add(s.withFill("items"))
            }
            out.addAll(base)
        case "max_orders":
            // order by order, the smallest order first: that completes the most orders
            for b in base {
                out.add(b.withByGroup(true))
            }
            out.addAll(base)
            out.addAll(small.subList(0, 1))
            out.addAll(tall)
            out.addAll(baseItems.subList(0, 2))
        case "fast_loading":
            out.addAll(base)
            out.addAll(wall)
            out.addAll(tall)
            out.addAll(baseItems.subList(0, 2))
            out.addAll(heavy)
        default:    // balanced
            out.addAll(base)
            out.addAll(heavy)
            if hasStops {
                out.addAll(stops.subList(0, 2))
            }
            out.addAll(tall)
            out.addAll(baseItems.subList(0, 2))
            out.addAll(spread.subList(0, Swift.min(2, spread.size())))
            out.addAll(wall.subList(0, 1))
        }
        if hasLong {
            let inTurn = JList<Variant>()
            for first in out.subList(0, Swift.min(2, out.size())) {
                inTurn.add(first.withLongFirst(false))
            }
            out.addAll(inTurn)
        }
        if !opts.enforceAccess {
            // Under the first version's rules, also run its four passes unchanged, so the result is
            // never worse than what the first engine found.
            for s in Packer.LEGACY_STRATEGIES {
                out.add(v(s, "v1").withFill("items").withLongFirst(false))
            }
        }
        return JSet<Variant>(out).toList()
    }

    // ------------------------------------------------------------------ ranking
    private static func num(_ v: Any?) throws -> Double {
        return try Py.f(v)
    }

    private static func metric(_ r: PackResult, _ key: String) throws -> Double {
        return try num(r.metrics.get(key))
    }

    private static func scoreOf(_ r: PackResult, _ key: String) throws -> Double {
        return try num(try Py.map(r.metrics.get("scores")).get(key))
    }

    private static func orderCount(_ r: PackResult, _ key: String) throws -> Double {
        return try num(try Py.map(r.metrics.get("orders")).get(key))
    }

    /** The sort key of a plan for a mode: numbers, compared one after another; the larger key ranks first. */
    // PORT: the Java key is an `Object[]` of `Double`s and, for "max_priority", one `double[]`:
    // here a `PyList` whose elements are `Double`s and one `JList<Double>`.
    private static func rankKey(_ mode: String, _ r: PackResult, _ bestVolume: Double) throws -> PyList {
        let vol: Double = try metric(r, "volume")
        let units: Double = try metric(r, "units")
        let length: Double = try metric(r, "load_length")
        switch mode {
        case "max_volume":
            let overall: Double = try scoreOf(r, "overall")
            return PyList.of(vol, -length, overall)
        case "max_items":
            return PyList.of(units, vol, -length)
        case "max_priority":
            let levels: PyList = try Py.list(r.metrics.get("priority"))
            let loaded = JList<Double>(repeating: 0.0, count: levels.size())
            for k in 0..<loaded.length {
                loaded[k] = try num(try Py.map(levels.get(k)).get("loaded"))
            }
            return PyList.of(loaded, vol, -length)
        case "min_length":
            if Py.b(r.metrics.get("all_loaded")) {
                return PyList.of(1.0, -length, vol)
            }
            return PyList.of(0.0, vol, -length)
        case "weight_balance":
            // do not leave freight behind for the sake of balance: stay within 1% of the fullest plan
            if vol >= 0.99 * bestVolume - 1e-9 {
                let balance: Double = try scoreOf(r, "balance")
                return PyList.of(1.0, balance, vol, -length)
            }
            let balance: Double = try scoreOf(r, "balance")
            return PyList.of(0.0, vol, balance, -length)
        case "delivery_stop":
            let unloading: PyDict? = try Py.mapN(r.analysis.get("unloading"))
            let blocked: Double
            if unloading == nil || unloading!.get("blocked_units") == nil {
                blocked = 0.0
            } else {
                blocked = try num(unloading!.get("blocked_units"))
            }
            let overall: Double = try scoreOf(r, "overall")
            return PyList.of(-blocked, vol, -length, overall)
        case "max_orders":
            let complete: Double = try orderCount(r, "complete")
            let partial: Double = try orderCount(r, "partial")
            return PyList.of(complete, -partial, vol, -length)
        case "fast_loading":
            // the quickest plan among those that leave no more behind than the fullest one (within 1%)
            if vol >= 0.99 * bestVolume - 1e-9 {
                let time: Double = try metric(r, "loading_time_s")
                let perUnit: Double = -time / jMax(1.0, units)
                return PyList.of(1.0, perUnit, vol)
            }
            let time: Double = try metric(r, "loading_time_s")
            return PyList.of(0.0, vol, -time)
        default:
            let overall: Double = try scoreOf(r, "overall")
            return PyList.of(overall, vol, -length)
        }
    }

    private static func compareNumbers(_ a: JList<Double>, _ b: JList<Double>) -> Int {
        let n: Int = Swift.min(a.length, b.length)
        for k in 0..<n {
            let c: Int = Models.cmp(a[k], b[k])
            if c != 0 {
                return c
            }
        }
        return jCompare(a.length, b.length)
    }

    /** Order of two keys, element by element; a shorter key that is the start of a longer one comes first. */
    static func compareKeys(_ a: PyList, _ b: PyList) -> Int {
        let n: Int = Swift.min(a.length, b.length)
        for k in 0..<n {
            let c: Int
            if let x = a[k] as? JList<Double> {
                c = compareNumbers(x, b[k] as! JList<Double>)
            } else {
                c = Models.cmp(a[k] as! Double, b[k] as! Double)
            }
            if c != 0 {
                return c
            }
        }
        return jCompare(a.length, b.length)
    }

    /** A plan with its sort key (a record local to `rank` in the Java). */
    private final class Keyed {
        let result: PackResult
        let key: PyList

        init(_ result: PackResult, _ key: PyList) {
            self.result = result
            self.key = key
        }
    }

    /** The plans in order for a mode, best first. Plans that rate the same keep their order. */
    public static func rank(_ mode: String, _ results: JList<PackResult>) throws -> JList<PackResult> {
        if results.isEmpty() {
            return JList<PackResult>()
        }
        var bestVolume: Double = try metric(results.get(0), "volume")
        for r in results {
            let vol: Double = try metric(r, "volume")
            if vol > bestVolume {
                bestVolume = vol
            }
        }
        let keyed = JList<Keyed>()
        for r in results {
            let key: PyList = try rankKey(mode, r, bestVolume)
            keyed.add(Keyed(r, key))
        }
        keyed.sort { (a: Keyed, b: Keyed) -> Int in compareKeys(b.key, a.key) }
        let out = JList<PackResult>()
        for k in keyed {
            out.add(k.result)
        }
        return out
    }

    private static func measure(_ res: PackResult, _ opts: PackOptions) throws {
        res.metrics = Analysis.measure(res, opts)
        res.analysis.put("weight", Analysis.weightReport(res.truck, res.placements, opts))
        res.metrics.put("scores", try Analysis.score(res))
    }

    /**
     * Flip whole cross-walls of the load left-to-right so their side weights even out.
     *
     * The load is cut wherever no item crosses a plane across the trailer. Each slice keeps its
     * own shape (so every support stays as it is) and is only mirrored.
     */
    private static func mirrorWalls(_ res: PackResult, _ opts: PackOptions) -> PackResult? {
        let ps: JList<Placement> = res.placements
        let W: Double = res.truck.width
        let weights = Models.Sum()
        for p in ps {
            weights.add(p.item.weight)
        }
        let total: Double = weights.value()
        if total <= 0 || ps.size() < 2 {
            return nil
        }
        let order = JList<Int>()
        for i in 0..<ps.size() {
            order.add(i)
        }
        order.sort { (a: Int, b: Int) -> Int in Models.cmp(ps.get(a).x, ps.get(b).x) }
        let walls = JList<JList<Int>>()
        var cur = JList<Int>()
        var edge: Double = 0.0
        for i in order {
            let p = ps.get(i)
            if !cur.isEmpty() && p.x >= edge - EPS {
                walls.add(cur)
                cur = JList<Int>()
            }
            cur.add(i)
            edge = Analysis.larger(edge, p.x2())
        }
        walls.add(cur)
        if walls.size() < 2 {
            return nil
        }
        let moments = JList<Double>(repeating: 0.0, count: walls.size())
        let all = Models.Sum()
        for k in 0..<moments.length {
            let m = Models.Sum()
            for i in walls.get(k) {
                let p = ps.get(i)
                m.add(p.item.weight * (p.y + p.w / 2 - W / 2))
            }
            moments[k] = m.value()
            all.add(moments[k])
        }
        let before: Double = abs(all.value())
        var running: Double = 0.0
        let flip = JList<Bool>(repeating: false, count: moments.length)
        let heaviest = JList<Int>()
        for k in 0..<moments.length {
            heaviest.add(k)
        }
        heaviest.sort { (a: Int, b: Int) -> Int in Models.cmp(-abs(moments[a]), -abs(moments[b])) }
        for k in heaviest {
            if abs(running - moments[k]) < abs(running + moments[k]) {
                running -= moments[k]
                flip[k] = true
            } else {
                running += moments[k]
            }
        }
        if abs(running) > before - 0.01 * total * W / 2 {        // not worth it: gain under 1%
            return nil
        }
        let flipped = JList<Bool>(repeating: false, count: ps.size())
        for k in 0..<flip.length {
            if flip[k] {
                for i in walls.get(k) {
                    flipped[i] = true
                }
            }
        }
        let mirrored = JList<Placement>()
        for i in 0..<ps.size() {
            let p = ps.get(i)
            mirrored.add(flipped[i] ? p.withY(W - p.y2()) : p.copy())
        }
        let out: PackResult = res.copy()
        out.placements = mirrored
        out.strategy = res.strategy + ", walls alternated for side balance"
        out.metrics = PyDict()
        out.analysis = PyDict()
        out.validation = PyDict()
        out.labels = JList<String>()
        return out
    }

    public static func planPass(_ truck: Truck, _ items: JList<ItemType>, _ opts: PackOptions, _ variant: Variant) throws -> PackResult {
        return try planPass(truck, items, opts, variant, nil, nil, nil)
    }

    private static func perLine(_ placements: JList<Placement>?) -> JMap<Int, Int> {
        let counts = JMap<Int, Int>()
        if placements != nil {
            for p in placements! {
                counts.merge(p.line, 1) { (a: Int, b: Int) -> Int in a + b }
            }
        }
        return counts
    }

    /**
     * One pass that also keeps orders and product sets complete.
     *
     * The constructive pass loads what fits. If that leaves an order half on the trailer, or
     * chairs without their table, the pass is run again with less freight until what is on the
     * trailer is whole: an order that cannot be completed is left out entirely, and a product set
     * is cut back to the number of complete sets that fit. Freight left behind for that reason is
     * reported with the reason "group" or "set".
     *
     * This is a search by trial, not a proof: leaving out a different order might have let
     * more on.
     */
    public static func planPass(_ truck: Truck, _ items: JList<ItemType>, _ opts: PackOptions, _ variant: Variant,
                                _ slab: Double?, _ deadline: Double?, _ standing: JList<Placement>?) throws -> PackResult {
        if !(opts.keepGroups || !opts.sets.isEmpty()) {
            return try Packer.runVariant(truck, items, opts, variant, slab, deadline, standing)
        }
        let already: JMap<Int, Int> = perLine(standing)
        let wanted = JList<ItemType>()
        for i in 0..<items.size() {
            let it = items.get(i)
            wanted.add(it.withQuantity(it.quantity + already.getOrDefault(i, 0)))
        }
        let standingGroups = JSet<String>()
        for i in already.keySet() {
            let g: String? = items.get(i).group
            if g != nil && !g!.isEmpty {
                standingGroups.add(g!)
            }
        }
        let linesOf = JMap<String, JList<Int>>()
        for s in opts.sets {
            for part in s.parts {
                let lines = JList<Int>()
                for i in 0..<items.size() {
                    if part.itemId == items.get(i).itemId {
                        lines.add(i)
                    }
                }
                linesOf.put(part.itemId, lines)
            }
        }
        // complete sets to aim for: at most what is there
        let target = JMap<String, Int>()
        for s in opts.sets {
            var fewest: Int = 0
            var first = true
            for part in s.parts {
                var there: Int = 0
                for i in linesOf.get(part.itemId)! {
                    there += wanted.get(i).quantity
                }
                let sets: Int = jFloorDiv(there, part.units)
                if first || sets < fewest {
                    fewest = sets
                    first = false
                }
            }
            target.put(s.name, fewest)
        }
        let leftOut = JSet<String>()
        let why = JMap<Int, String>()
        var res: PackResult! = nil
        for attempt in 0..<48 {
            let caps = JList<Int>(repeating: 0, count: items.size())
            for i in 0..<caps.length {
                let it = items.get(i)
                let out: Bool = it.group != nil && !it.group!.isEmpty && leftOut.contains(it.group!)
                caps[i] = out ? 0 : it.quantity
            }
            for s in opts.sets {
                for part in s.parts {
                    var there: Int = 0
                    for i in linesOf.get(part.itemId)! {
                        there += already.getOrDefault(i, 0)
                    }
                    var more: Int = Swift.max(0, target.get(s.name)! * part.units - there)
                    for i in linesOf.get(part.itemId)! {
                        let take: Int = Swift.min(caps[i], more)
                        if take < caps[i] {
                            why.putIfAbsent(i, "set")
                        }
                        caps[i] = take
                        more -= take
                    }
                }
            }
            let capped = JList<ItemType>()
            for i in 0..<caps.length {
                capped.add(items.get(i).withQuantity(caps[i]))
            }
            res = try Packer.runVariant(truck, capped, opts, variant, slab, deadline, standing)
            let loaded: JMap<Int, Int> = perLine(res.placements)
            var changed = false
            for s in opts.sets {
                let t: Int = target.get(s.name)!
                let have = JMap<String, Int>()
                for part in s.parts {
                    var n: Int = 0
                    for i in linesOf.get(part.itemId)! {
                        n += loaded.getOrDefault(i, 0)
                    }
                    have.put(part.itemId, n)
                }
                var lacking = false
                for part in s.parts {
                    if have.get(part.itemId)! < t * part.units {
                        lacking = true
                        break
                    }
                }
                if t > 0 && lacking {
                    var complete: Int = 0
                    var first = true
                    for part in s.parts {
                        let sets: Int = jFloorDiv(have.get(part.itemId)!, part.units)
                        if first || sets < complete {
                            complete = sets
                            first = false
                        }
                    }
                    // aim for what was reached; if not even one set came together, try half as many
                    target.put(s.name, 1 <= complete && complete < t ? complete : jFloorDiv(t, 2))
                    changed = true
                }
            }
            if !changed && opts.keepGroups {
                let partial = JList<Verify.GroupGap>()
                for g in try Verify.incompleteGroups(wanted, loaded, nil, opts.splitGroups) {
                    if !leftOut.contains(g.group) && !standingGroups.contains(g.group) {
                        partial.add(g)
                    }
                }
                if !partial.isEmpty() {
                    // one order at a time (the least important, then the one furthest from complete):
                    // leaving it out may be what lets the others on. After a few rounds, all at once.
                    let prio = JMap<String, Int>()
                    for g in partial {
                        var top: Int? = nil
                        for it in items {
                            if it.group != nil && g.group == it.group! && (top == nil || it.priority > top!) {
                                top = it.priority
                            }
                        }
                        // PORT: the Java map would hold null for a group that no line has; every
                        // group here comes from the lines themselves, so there is always a number.
                        prio.put(g.group, top!)
                    }
                    partial.sort { (a: Verify.GroupGap, b: Verify.GroupGap) -> Int in
                        var c: Int = jCompare(prio.get(a.group)!, prio.get(b.group)!)
                        if c == 0 {
                            let shareA: Double = Double(a.have) / Double(a.want)
                            let shareB: Double = Double(b.have) / Double(b.want)
                            c = Models.cmp(shareA, shareB)
                        }
                        return c != 0 ? c : Models.compareText(a.group, b.group)
                    }
                    let leaving: JList<Verify.GroupGap> = attempt >= 8 ? partial : partial.subList(0, 1)
                    for g in leaving {
                        leftOut.add(g.group)
                        for i in 0..<items.size() {
                            let group: String? = items.get(i).group
                            if group != nil && g.group == group! {
                                why.put(i, "group")
                            }
                        }
                        changed = true
                    }
                }
            }
            if !changed {
                break
            }
        }
        // report against what was asked for, not against the reduced quantities
        let loaded = JMap<Int, Int>()
        for p in res.placements {
            loaded.merge(p.line, 1) { (a: Int, b: Int) -> Int in a + b }
            p.item = items.get(p.line)
        }
        let reasons = JMap<Int, String>()
        for u in res.unplacedDetail {
            reasons.put(u.line, u.reason)
        }
        res.unplaced = JList<PackResult.Left>()
        res.unplacedDetail = JList<Unplaced>()
        var asked: Int = 0
        let volume = Models.Sum()
        for i in 0..<items.size() {
            let it = items.get(i)
            let missing: Int = it.quantity - (loaded.getOrDefault(i, 0) - already.getOrDefault(i, 0))
            if missing > 0 {
                res.unplaced.add(PackResult.Left(it, missing))
                var reason: String? = why.get(i)
                if reason == nil || reason!.isEmpty {
                    reason = reasons.getOrDefault(i, "space")
                }
                res.unplacedDetail.add(Unplaced(i, it, missing, reason!))
            }
            asked += it.quantity
            volume.add(it.volume() * Double(it.quantity))
        }
        let standingVolume = Models.Sum()
        if standing != nil {
            for p in standing! {
                standingVolume.add(p.l * p.w * p.h)
            }
        }
        res.totalUnits = asked + (standing == nil ? 0 : standing!.size())
        res.totalVolume = volume.value() + standingVolume.value()
        return res
    }

    /** Order, check and assess a plan. False if the checker found a broken rule. */
    private static func finish(_ res: PackResult, _ opts: PackOptions, _ items: JList<ItemType>?, _ reorder: Bool) throws -> Bool {
        if reorder && !opts.enforceAccess {
            res.placements = try Verify.sequence(res.placements)
        }
        res.validation = try Verify.evaluate(res.truck, res.placements, opts, items)
        try measure(res, opts)
        res.analysis.put("stability", try Analysis.stabilityReport(res.truck, res.placements, opts))
        res.analysis.put("unloading", try Analysis.unloadingReport(res.placements, opts))
        res.metrics.put("scores", try Analysis.score(res))
        return Py.b(res.validation.get("ok"))
    }

    /** Names the plan that leads on a figure, unless all plans are level on it. */
    private static func crown(_ alternatives: JList<PackResult>, _ label: String, _ value: (PackResult) throws -> Double,
                              _ highest: Bool) throws {
        let values = JList<Double>(repeating: 0.0, count: alternatives.size())
        for k in 0..<values.length {
            values[k] = try value(alternatives.get(k))
        }
        var hi: Int = 0
        var lo: Int = 0
        var k = 1
        while k < values.length {
            if values[k] > values[hi] {
                hi = k
            }
            if values[k] < values[lo] {
                lo = k
            }
            k += 1
        }
        if values[hi] == values[lo] {
            return                      // all the same: the label would say nothing
        }
        alternatives.get(highest ? hi : lo).labels.add(label)
    }

    private static func label(_ alternatives: JList<PackResult>, _ opts: PackOptions) throws {
        if alternatives.isEmpty() {
            return
        }
        alternatives.get(0).labels.add("Recommended")
        if alternatives.size() < 2 {
            return
        }
        try crown(alternatives, "Most volume", { (r: PackResult) throws -> Double in try metric(r, "volume") }, true)
        try crown(alternatives, "Most items", { (r: PackResult) throws -> Double in try metric(r, "units") }, true)
        try crown(alternatives, "Shortest load", { (r: PackResult) throws -> Double in try metric(r, "load_length") }, false)
        try crown(alternatives, "Best weight balance", { (r: PackResult) throws -> Double in try scoreOf(r, "balance") }, true)
        try crown(alternatives, "Most stable", { (r: PackResult) throws -> Double in try scoreOf(r, "stability") }, true)
        try crown(alternatives, "Easiest unloading", { (r: PackResult) throws -> Double in try scoreOf(r, "unloading") }, true)
        try crown(alternatives, "Most complete orders", { (r: PackResult) throws -> Double in try orderCount(r, "complete") }, true)
        try crown(alternatives, "Fastest to load", { (r: PackResult) throws -> Double in
            let time: Double = try metric(r, "loading_time_s")
            let units: Double = try metric(r, "units")
            return time / jMax(1.0, units)
        }, false)
    }

    private static func holds(_ list: JList<PackResult>, _ r: PackResult) -> Bool {
        for x in list {
            if x === r {
                return true
            }
        }
        return false
    }

    private static func unitsAsked(_ items: JList<ItemType>) -> Int {
        var n: Int = 0
        for it in items {
            n += it.quantity
        }
        return n
    }

    private static func volumeAsked(_ items: JList<ItemType>) -> Double {
        let v = Models.Sum()
        for it in items {
            v.add(it.volume() * Double(it.quantity))
        }
        return v.value()
    }

    private static func volumeOf(_ placements: JList<Placement>) -> Double {
        let v = Models.Sum()
        for p in placements {
            v.add(p.l * p.w * p.h)
        }
        return v.value()
    }

    public static func optimize(_ truck: Truck, _ items: JList<ItemType>) throws -> Optimization {
        return try optimize(truck, items, nil)
    }

    /** Plan a load: try several passes, check them, and rank them for `options.mode`. */
    public static func optimize(_ truck: Truck, _ items: JList<ItemType>, _ options: PackOptions?) throws -> Optimization {
        let opts: PackOptions
        if options != nil {
            opts = options!
        } else {
            opts = try PackOptions()
        }
        if !Models.MODES.contains(opts.mode) {
            throw IllegalArgumentException("Unknown optimization mode " + Models.quoted(opts.mode) + ".")
        }
        try checkInputs(truck, items)
        let t0: Double = try Py.perfCounter()
        let notes = JList<String>()
        let variants: JList<Variant> = try buildVariants(opts, items)
        let slab: Double = try Packer.slabSize(items)
        let soft: Double = t0 + Analysis.larger(0.2, opts.timeLimit) * 0.7
        let hard: Double = t0 + Analysis.larger(0.2, opts.timeLimit) * 3 + 5

        let candidates = JList<PackResult>()
        let seen = JSet<JList<JList<Double>>>()
        var run: Int = 0
        for v in variants {
            if run != 0 {
                let now: Double = try Py.perfCounter()
                if now > soft {
                    break
                }
            }
            let res: PackResult = try planPass(truck, items, opts, v, slab, hard, nil)
            run += 1
            let sig: JList<JList<Double>> = res.signature()
            if seen.contains(sig) {
                continue
            }
            seen.add(sig)
            try measure(res, opts)
            candidates.add(res)
        }
        if run < variants.size() {
            var note: String = "Tried " + String(run)
            note += " of " + String(variants.size())
            note += " packing variants within the time limit."
            notes.add(note)
        }

        // Shortlist: the leaders for the chosen mode plus the leader for each other objective,
        // so the user can compare real alternatives.
        let ordered: JList<PackResult> = try rank(opts.mode, candidates)
        let shortlist = JList<PackResult>(ordered.subList(0, Swift.min(4, ordered.size())))
        let others = JList<String>(
                JList<String>.of("max_volume", "max_items", "min_length", "weight_balance", "fast_loading"))
        for it in items {
            if it.group != nil && !it.group!.isEmpty {
                others.add("max_orders")
                break
            }
        }
        for other in others {
            let lead: JList<PackResult> = try rank(other, candidates)
            if !lead.isEmpty() && !holds(shortlist, lead.get(0)) {
                shortlist.add(lead.get(0))
            }
        }

        let finished = JList<PackResult>()
        var rejected: Int = 0
        var distanceRule = false
        for r in opts.segregation {
            if r.kind == "distance" {
                distanceRule = true
            }
        }
        for res in shortlist.subList(0, Swift.min(9, shortlist.size())) {
            let pool = JList<PackResult>()
            pool.add(res)
            // mirrored walls would move freight across a separation distance, so not with such rules
            // ...and into built-in structures, so not in a trailer that has any
            let balancing: Bool = opts.mode == "weight_balance" || opts.mode == "balanced"
            if balancing && truck.obstacles.isEmpty() && !distanceRule {
                let mirrored: PackResult? = mirrorWalls(res, opts)
                if mirrored != nil {
                    pool.insert(0, mirrored!)
                }
            }
            for cand in pool {
                if try finish(cand, opts, items, true) {
                    finished.add(cand)
                    break
                }
                rejected += 1
            }
        }
        if rejected != 0 {
            notes.add(String(rejected) + " candidate plan(s) were discarded by the plan checker.")
        }

        let ranked: JList<PackResult> = try rank(opts.mode, finished)
        var alternatives =
                JList<PackResult>(ranked.subList(0, Swift.min(Swift.max(1, opts.maxAlternatives), ranked.size())))
        if alternatives.isEmpty() {
            // Nothing survived the checker (should not happen): return an empty, valid plan.
            let empty = PackResult(truck, JList<Placement>(), "none", opts.mode)
            empty.totalUnits = unitsAsked(items)
            empty.totalVolume = volumeAsked(items)
            _ = try finish(empty, opts, nil, true)    // (an empty plan is checked without the freight list: nothing is on it)
            alternatives = JList<PackResult>()
            alternatives.add(empty)
            notes.add("No candidate plan passed the plan checker.")
        }
        try label(alternatives, opts)
        let best: PackResult = alternatives.get(0)
        for u in best.unplacedDetail {
            if u.reason == "time" {
                let note: String = "Planning stopped at the time limit before every item was tried. "
                        + "Raise the time limit to plan the remaining freight."
                notes.add(note)
                break
            }
        }
        if opts.mode == "delivery_stop" && !opts.enforceAccess {
            notes.add("Delivery-stop order needs the loading-access rule: it is reported but not enforced.")
        }
        let elapsed: Double = try Py.perfCounter() - t0
        return Optimization(best, alternatives, opts.mode, opts, variants.size(), run,
                Py.round(elapsed, 3), notes)
    }

    /**
     * One plan for each objective in `modes`, for a side-by-side comparison.
     *
     * Each plan is the best this engine found for its objective in an equal share of the time
     * limit, and each has been through the independent checker. Two objectives may lead to the
     * same arrangement; it is then returned once, named for both. The plans are ranked for
     * `options.mode`.
     */
    public static func compare(_ truck: Truck, _ items: JList<ItemType>, _ options: PackOptions?,
                               _ modes: JList<String>) throws -> Optimization {
        let opts: PackOptions
        if options != nil {
            opts = options!
        } else {
            opts = try PackOptions()
        }
        let wanted = JList<String>()
        for i in 0..<modes.size() {
            let m: String = modes.get(i)
            if Models.MODES.contains(m) && !modes.subList(0, i).contains(m) {
                wanted.add(m)
            }
        }
        if wanted.isEmpty() {
            return try optimize(truck, items, opts)
        }
        let t0: Double = try Py.perfCounter()
        let share: Double = Analysis.larger(0.3, opts.timeLimit / Double(wanted.size()))
        let found = JMap<JList<JList<Double>>, PackResult>()
        let won = JMap<JList<JList<Double>>, JList<String>>()
        let notes = JList<String>()
        var run: Int = 0
        var total: Int = 0
        for mode in wanted {
            let modeOptions: PackOptions = try opts.toBuilder().mode(mode).timeLimit(share).maxAlternatives(1).build()
            let result: Optimization = try optimize(truck, items, modeOptions)
            let best: PackResult = result.best
            let sig: JList<JList<Double>> = best.signature()
            if !found.containsKey(sig) {
                best.labels = JList<String>()
                best.mode = opts.mode
                found.put(sig, best)
            }
            let names: JList<String> = won.computeIfAbsent(sig) { (_: JList<JList<Double>>) -> JList<String> in
                JList<String>()
            }
            names.add(Models.MODE_LABELS.get(mode)!)
            run += result.variantsRun
            total += result.variantsTotal
            let fresh = JList<String>()
            for n in result.notes {
                if !notes.contains(n) {
                    fresh.add(n)
                }
            }
            notes.addAll(fresh)
        }
        let ranked: JList<PackResult> = try rank(opts.mode, JList<PackResult>(found.values()))
        try label(ranked, opts)
        for res in ranked {
            let labels = JList<String>()
            for name in won.get(res.signature())! {
                labels.add("Best for: " + name)
            }
            labels.addAll(res.labels)
            res.labels = labels
        }
        let objectives: String = String(wanted.size())
        let plans: String = String(ranked.size())
        var summary: String = "One plan was searched for each of " + objectives + " objectives, "
        summary += Py.fixed(share, 1) + " s each. " + plans + " different plan(s) came out."
        notes.insert(0, summary)
        let first: PackResult = ranked.get(0)
        let elapsed: Double = try Py.perfCounter() - t0
        return Optimization(first, ranked, opts.mode, opts, total, run,
                Py.round(elapsed, 3), notes)
    }

    private final class Fault: Hashable {
        let step: Int
        let code: String

        init(_ step: Int, _ code: String) {
            self.step = step
            self.code = code
        }

        // The equality of a Java record: field by field (faults are members of a set).
        static func == (a: Fault, b: Fault) -> Bool {
            return a.step == b.step && a.code == b.code
        }

        func hash(into hasher: inout Hasher) {
            hasher.combine(step)
            hasher.combine(code)
        }
    }

    private static func fault(_ violation: Any?) throws -> Fault {
        let v: PyDict = try Py.map(violation)
        let step: Int = try Py.i(v.get("step"))
        let code: String = try Py.s(v.get("code"))
        return Fault(step, code)
    }

    public static func extend(_ truck: Truck, _ standing: JList<Placement>, _ items: JList<ItemType>) throws -> Optimization {
        return try extend(truck, standing, items, nil)
    }

    /**
     * Add freight to a load without moving what is on it.
     *
     * `standing` are the placements that stay exactly where they are (in loading order).
     * `items` is the whole freight list: the lines of the standing freight (a placement's
     * `line` is its index here) and the lines that could be added. A line's
     * `quantity` is how many more of it may be loaded; give 0 for lines that are only
     * standing.
     *
     * Every candidate is found by actually placing the units, under the same rules as a new
     * plan, and the combined arrangement is replayed by the independent checker. Faults that the
     * standing freight has by itself are reported but do not disqualify an addition; anything the
     * addition causes does.
     */
    public static func extend(_ truck: Truck, _ standing: JList<Placement>, _ items: JList<ItemType>,
                              _ options: PackOptions?) throws -> Optimization {
        let opts: PackOptions
        if options != nil {
            opts = options!
        } else {
            opts = try PackOptions()
        }
        try checkInputs(truck, items)
        for p in standing {
            if !(0 <= p.line && p.line < items.size()) {
                throw IllegalArgumentException(
                        "A standing placement refers to a freight line that is not in the list.")
            }
        }
        let t0: Double = try Py.perfCounter()
        let inPlace = JList<Placement>()
        for p in standing {
            inPlace.add(p.withItem(items.get(p.line)))
        }
        let baseRes = PackResult(truck, inPlace, "", opts.mode)
        let baseline = JSet<Fault>()
        let baseCheck: PyDict = try Verify.evaluate(truck, baseRes.placements, opts)
        for v in try Py.list(baseCheck.get("violations")) {
            let f: Fault = try fault(v)
            baseline.add(f)
        }
        let toAdd = JList<ItemType>()
        for it in items {
            if it.quantity > 0 {
                toAdd.add(it)
            }
        }
        let variants: JList<Variant> = try buildVariants(opts, toAdd.isEmpty() ? items : toAdd)
        let slab: Double = try Packer.slabSize(items)
        let soft: Double = t0 + Analysis.larger(0.2, opts.timeLimit) * 0.7
        let hard: Double = t0 + Analysis.larger(0.2, opts.timeLimit) * 3 + 5
        let kept = JList<PackResult>()
        let seen = JSet<JList<JList<Double>>>()
        var run: Int = 0
        var rejected: Int = 0
        for v in variants {
            if run != 0 {
                let now: Double = try Py.perfCounter()
                if now > soft {
                    break
                }
            }
            let res: PackResult = try planPass(truck, items, opts, v, slab, hard, baseRes.placements)
            run += 1
            let sig: JList<JList<Double>> = res.signature()
            if seen.contains(sig) {
                continue
            }
            seen.add(sig)
            _ = try finish(res, opts, nil, false)
            var caused = false
            for violation in try Py.list(res.validation.get("violations")) {
                let f: Fault = try fault(violation)
                if !baseline.contains(f) {
                    caused = true
                    break
                }
            }
            if caused {
                rejected += 1
                continue
            }
            res.validation.put("standing_faults", baseline.size())
            res.metrics.put("added_units", res.placements.size() - standing.size())
            let added: JList<Placement> = res.placements.subList(
                    Swift.min(standing.size(), res.placements.size()), res.placements.size())
            res.metrics.put("added_volume", Py.round(volumeOf(added) / 1e6, 4))
            kept.add(res)
        }
        let notes = JList<String>()
        if rejected != 0 {
            notes.add(String(rejected) + " candidate addition(s) were discarded by the plan checker.")
        }
        if run < variants.size() {
            var note: String = "Tried " + String(run)
            note += " of " + String(variants.size())
            note += " packing variants within the time limit."
            notes.add(note)
        }
        if kept.isEmpty() {
            let nothing: PackResult = baseRes.copy()
            nothing.placements = JList<Placement>(baseRes.placements)
            nothing.unplacedDetail = JList<Unplaced>()
            nothing.unplaced = JList<PackResult.Left>()
            for i in 0..<items.size() {
                let it = items.get(i)
                if it.quantity != 0 {
                    nothing.unplacedDetail.add(Unplaced(i, it, it.quantity, "space"))
                    nothing.unplaced.add(PackResult.Left(it, it.quantity))
                }
            }
            nothing.totalUnits = standing.size() + unitsAsked(items)
            nothing.totalVolume = volumeOf(standing) + volumeAsked(items)
            _ = try finish(nothing, opts, nil, false)
            nothing.metrics.put("added_units", 0)
            nothing.metrics.put("added_volume", 0.0)
            kept.add(nothing)
        }
        let byUnits: Bool = opts.mode == "max_items"
        try kept.sort { (a: PackResult, b: PackResult) throws -> Int in
            let firstOfB: Double = try metric(b, byUnits ? "added_units" : "added_volume")
            let firstOfA: Double = try metric(a, byUnits ? "added_units" : "added_volume")
            var c: Int = Models.cmp(firstOfB, firstOfA)
            if c == 0 {
                let unitsOfB: Double = try metric(b, "added_units")
                let unitsOfA: Double = try metric(a, "added_units")
                c = Models.cmp(unitsOfB, unitsOfA)
            }
            if c != 0 {
                return c
            }
            let lengthOfB: Double = try metric(b, "load_length")
            let lengthOfA: Double = try metric(a, "load_length")
            return Models.cmp(-lengthOfB, -lengthOfA)
        }
        let alternatives =
                JList<PackResult>(kept.subList(0, Swift.min(Swift.max(1, opts.maxAlternatives), kept.size())))
        try label(alternatives, opts)
        let first: PackResult = alternatives.get(0)
        let elapsed: Double = try Py.perfCounter() - t0
        return Optimization(first, alternatives, opts.mode, opts, variants.size(), run,
                Py.round(elapsed, 3), notes)
    }

    /** What is left of a trailer: the clear block at the doors, and volume and payload overall. */
    public static func freeSpace(_ truck: Truck, _ placements: JList<Placement>) -> PyDict {
        var length: Double = 0.0
        // PORT: named `anyYet` (Java: `any`), which is a word of the Swift language
        var anyYet = false
        for p in placements {
            if !anyYet || p.x2() > length {
                length = p.x2()
                anyYet = true
            }
        }
        for o in truck.obstacles {
            if !anyYet || o.x2() > length {
                length = o.x2()
                anyYet = true
            }
        }
        let used: Double = volumeOf(placements)
        let weights = Models.Sum()
        let freight = Models.Sum()
        for p in placements {
            weights.add(p.item.weight)
            if p.z <= EPS {
                freight.add(p.l * p.w)
            }
        }
        let built = Models.Sum()
        for o in truck.obstacles {
            if o.z <= EPS {
                built.add(o.length * o.width)
            }
        }
        let weight: Double = weights.value()
        let floor: Double = freight.value() + built.value()
        let clear: Double = Analysis.larger(0.0, truck.length - length)
        let out = PyDict()
        out.put("clear_length", Py.round(clear, 2))        // full width and height, at the doors
        out.put("clear_width", Py.round(truck.width, 2))
        out.put("clear_height", Py.round(truck.height, 2))
        out.put("clear_volume", Py.round(clear * truck.width * truck.height / 1e6, 4))
        // everything not filled, gaps included
        out.put("free_volume", Py.round(Analysis.larger(0.0, truck.usableVolume() - used) / 1e6, 4))
        out.put("free_floor", Py.round(Analysis.larger(0.0, truck.length * truck.width - floor) / 1e4, 4))
        if truck.maxWeight == INF {
            out.put("payload_left", nil)
        } else {
            out.put("payload_left", Py.round(Analysis.larger(0.0, truck.maxWeight - weight), 3))
        }
        return out
    }

    public static func assess(_ truck: Truck, _ placements: JList<Placement>) throws -> PackResult {
        return try assess(truck, placements, nil, nil, "")
    }

    public static func assess(_ truck: Truck, _ placements: JList<Placement>, _ options: PackOptions?) throws -> PackResult {
        return try assess(truck, placements, options, nil, "")
    }

    /**
     * Check and measure an arrangement exactly as given, in the order given.
     *
     * `optimize` builds its own plans. This is for an arrangement that comes from
     * somewhere else: freight that is already on the trailer followed by a new plan for the rest,
     * or a stored plan that is checked again before it is used. Nothing is moved or re-ordered;
     * the independent checker replays the steps and reports what it finds.
     */
    public static func assess(_ truck: Truck, _ placements: JList<Placement>, _ options: PackOptions?,
                              _ unplaced: JList<Unplaced>?, _ strategy: String) throws -> PackResult {
        let opts: PackOptions
        if options != nil {
            opts = options!
        } else {
            opts = try PackOptions()
        }
        let res = PackResult(truck, JList<Placement>(placements), strategy, opts.mode)
        res.unplacedDetail = unplaced == nil ? JList<Unplaced>() : JList<Unplaced>(unplaced!)
        res.unplaced = JList<PackResult.Left>()
        var left: Int = 0
        let leftVolume = Models.Sum()
        for u in res.unplacedDetail {
            res.unplaced.add(PackResult.Left(u.item, u.count))
            left += u.count
            leftVolume.add(u.item.volume() * Double(u.count))
        }
        res.totalUnits = res.placements.size() + left
        res.totalVolume = volumeOf(res.placements) + leftVolume.value()
        res.validation = try Verify.evaluate(truck, res.placements, opts)
        try measure(res, opts)
        res.analysis.put("stability", try Analysis.stabilityReport(truck, res.placements, opts))
        res.analysis.put("unloading", try Analysis.unloadingReport(res.placements, opts))
        res.metrics.put("scores", try Analysis.score(res))
        return res
    }

    public static func pack(_ truck: Truck, _ items: JList<ItemType>) throws -> PackResult {
        return try pack(truck, items, nil, nil)
    }

    public static func pack(_ truck: Truck, _ items: JList<ItemType>, _ strategies: JList<String>?) throws -> PackResult {
        return try pack(truck, items, strategies, nil)
    }

    /**
     * The entry point of the first engine version: try several orderings and keep the plan that
     * loads the most volume.
     *
     * With `options` the full rule set and objectives are available; without, the plan
     * is the fullest one found (then the shortest), under the current safety rules.
     */
    public static func pack(_ truck: Truck, _ items: JList<ItemType>, _ strategies: JList<String>?,
                            _ options: PackOptions?) throws -> PackResult {
        var opts: PackOptions
        if options != nil {
            opts = options!
        } else {
            opts = try PackOptions.builder().mode("max_volume").build()
        }
        if strategies != nil && !strategies!.isEmpty() {
            opts = try opts.withStrategies(JList<String>(strategies!))
        }
        return try optimize(truck, items, opts).best
    }
}
