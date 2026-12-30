import Foundation

/**
 * Weight, stability and unloading reports for a finished plan, and the scores used to compare
 * plans.
 *
 * Everything here is an estimate from the entered sizes and weights. Each item is treated as a
 * box of even density. The reports are decision support for the person releasing the load; they
 * do not replace load securement or an axle scale.
 */
public enum Analysis {

    private static let EPS: Double = Models.EPS
    private static let INF: Double = Models.INF

    private static let BINS: Int = 12
    /** Shares of the loaded weight / trailer length at which a warning is raised. */
    public static let LATERAL_WARN: Double = 0.10
    public static let LATERAL_DANGER: Double = 0.20
    public static let LONGITUDINAL_WARN: Double = 0.10
    public static let LONGITUDINAL_DANGER: Double = 0.20
    public static let HIGH_COG_SHARE: Double = 0.55
    /**
     * How much the weight matters. A few cartons at the front of an empty trailer are not an axle
     * problem: balance warnings are only raised once the load is a real share of the payload (or,
     * when no payload limit is known, a real weight).
     */
    public static let LIGHT_SHARE: Double = 0.15
    public static let MEDIUM_SHARE: Double = 0.40
    public static let LIGHT_KG: Double = 1000.0
    public static let MEDIUM_KG: Double = 4000.0

    /** The larger of two numbers; the first when neither is larger. */
    static func larger(_ a: Double, _ b: Double) -> Double {
        return b > a ? b : a
    }

    /** The smaller of two numbers; the first when neither is smaller. */
    static func smaller(_ a: Double, _ b: Double) -> Double {
        return b < a ? b : a
    }

    /** A share as a whole percentage: `0.256` gives `26%`. */
    static func percent(_ share: Double) -> String {
        return Py.fixed(share * 100, 0) + "%"
    }

    /** "light", "medium" or "heavy": how seriously to take the balance of this load. */
    public static func weightClass(_ total: Double, _ limit: Double?) -> String {
        if limit != nil && limit! != 0.0 {
            let share: Double = total / limit!
            return share < LIGHT_SHARE ? "light" : (share < MEDIUM_SHARE ? "medium" : "heavy")
        }
        return total < LIGHT_KG ? "light" : (total < MEDIUM_KG ? "medium" : "heavy")
    }

    private static func overlap(_ a1: Double, _ a2: Double, _ b1: Double, _ b2: Double) -> Double {
        return larger(0.0, smaller(a2, b2) - larger(a1, b1))
    }

    private static func warn(_ warnings: PyList, _ code: String, _ severity: String, _ message: String, _ data: Any?...) {
        // PORT: Swift cannot hand a variable argument list on to `Py.dict`: the document of the
        // alternating keys and values is built here, the way `Py.dict` builds it.
        let d = PyDict()
        var k = 0
        while k + 1 < data.count {
            d.put(jValue(data[k]) as! String, data[k + 1])
            k += 2
        }
        warnings.add(Py.dict("code", code, "severity", severity, "message", message, "data", d))
    }

    /** Never worse than "warning" for a load that is only a moderate share of the payload. */
    private static func grade(_ danger: Bool, _ klass: String) -> String {
        return danger && klass == "heavy" ? "danger" : "warning"
    }

    /**
     * How the loaded weight is spread: left and right, front, middle and rear, per slice of the
     * trailer length, the centre of gravity, the floor loading, the share on each support, and
     * the warnings that follow from them.
     */
    public static func weightReport(_ truck: Truck, _ placements: JList<Placement>, _ opts: PackOptions) -> PyDict {
        let L: Double = truck.length
        let W: Double = truck.width
        let H: Double = truck.height
        let limit: Double? = truck.maxWeight == INF ? nil : truck.maxWeight
        let limited: Bool = limit != nil && limit! != 0.0
        var total: Double = 0.0
        var left: Double = 0.0
        var right: Double = 0.0
        let thirds = JList<Double>.of(0.0, 0.0, 0.0)
        let bw: Double = L / Double(BINS)
        let bins = JList<JList<Double>>()               // [left, right] per slice of trailer length
        for _ in 0..<BINS {
            bins.add(JList<Double>(repeating: 0.0, count: 2))
        }
        var mx: Double = 0.0
        var my: Double = 0.0
        var mz: Double = 0.0
        var floorMax: Double = 0.0
        for p in placements {
            let wt: Double = p.item.weight
            if p.z <= EPS {
                let pressure: Double = (wt + p.loadAbove) / (p.l * p.w / 1e4)
                floorMax = larger(floorMax, pressure)
            }
            if wt <= 0 {
                continue
            }
            total += wt
            mx += wt * (p.x + p.l / 2)
            my += wt * (p.y + p.w / 2)
            mz += wt * (p.z + p.h / 2)
            let shareLeft: Double = overlap(p.y, p.y2(), 0.0, W / 2) / p.w
            left += wt * shareLeft
            right += wt * (1.0 - shareLeft)
            for t in 0..<3 {
                let lo: Double = Double(t) * L / 3
                let hi: Double = Double(t + 1) * L / 3
                thirds[t] += wt * overlap(p.x, p.x2(), lo, hi) / p.l
            }
            let first: Int = Swift.max(0, jInt(p.x / bw))
            let last: Int = Swift.min(BINS - 1, jInt((p.x2() - EPS) / bw))
            var b = first
            while b <= last {
                let part: Double = wt * overlap(p.x, p.x2(), Double(b) * bw, Double(b + 1) * bw) / p.l
                let pair: JList<Double> = bins[b]
                pair[0] += part * shareLeft
                pair[1] += part * (1.0 - shareLeft)
                b += 1
            }
        }

        let klass: String = weightClass(total, limit)
        let binDocs = PyList()
        for b in 0..<BINS {
            let from: Double = Py.round(Double(b) * bw, 2)
            let to: Double = Py.round(Double(b + 1) * bw, 2)
            let binLeft: Double = Py.round(bins[b][0], 3)
            let binRight: Double = Py.round(bins[b][1], 3)
            let binWeight: Double = Py.round(bins[b][0] + bins[b][1], 3)
            binDocs.add(Py.dict("from", from, "to", to, "left", binLeft, "right", binRight, "weight", binWeight))
        }
        let warnings = PyList()
        let report = PyDict()
        report.put("total_weight", Py.round(total, 3))
        report.put("payload_limit", limit)
        if limit == nil {
            report.put("remaining_capacity", nil)
        } else {
            report.put("remaining_capacity", Py.round(limit! - total, 3))
        }
        if !limited {
            report.put("payload_utilization", nil)
        } else {
            report.put("payload_utilization", Py.round(total / limit!, 4))
        }
        report.put("left", Py.round(left, 3))
        report.put("right", Py.round(right, 3))
        report.put("front", Py.round(thirds[0], 3))
        report.put("middle", Py.round(thirds[1], 3))
        report.put("rear", Py.round(thirds[2], 3))
        let lateral: Double = total > 0 ? Py.round(abs(left - right) / total, 4) : 0.0
        report.put("lateral_imbalance", lateral)
        report.put("cog", nil)
        report.put("cog_x_share", nil)
        report.put("cog_target_share", opts.cogTarget)
        report.put("weight_class", klass)
        report.put("bins", binDocs)
        report.put("floor_pressure_max", Py.round(floorMax, 1))
        report.put("floor_load_limit", truck.floorLoadLimit)
        report.put("supports", nil)
        report.put("warnings", warnings)

        if total <= 0 {
            if !placements.isEmpty() {
                warn(warnings, "no_weights", "info",
                        "No weights were entered, so weight distribution cannot be assessed.")
            }
            return report
        }

        let cx: Double = mx / total
        let cy: Double = my / total
        let cz: Double = mz / total
        report.put("cog", Py.dict("x", Py.round(cx, 2), "y", Py.round(cy, 2), "z", Py.round(cz, 2)))
        report.put("cog_x_share", Py.round(cx / L, 4))

        let imbalance: Double = abs(left - right) / total
        let heavySide: String = left > right ? "left" : "right"
        if klass != "light" && imbalance > LATERAL_WARN {
            let message: String = "The " + heavySide + " side carries " + percent(larger(left, right) / total)
                    + " of the weight."
            let share: Double = Py.round(larger(left, right) / total, 4)
            warn(warnings, "lateral_imbalance", grade(imbalance > LATERAL_DANGER, klass), message,
                    "side", heavySide, "share", share)
        }

        let dev: Double = cx / L - opts.cogTarget
        if klass != "light" && abs(dev) > LONGITUDINAL_WARN {
            let toward: String = dev < 0 ? "front" : "rear"
            var message: String = "The weight sits toward the " + toward + ": centre of gravity at " + percent(cx / L)
            message += " of the trailer length (target " + percent(opts.cogTarget) + ")."
            let share: Double = Py.round(cx / L, 4)
            warn(warnings, "cog_" + toward, grade(abs(dev) > LONGITUDINAL_DANGER, klass), message,
                    "share", share, "target", opts.cogTarget)
        }
        if klass != "light" && cz > HIGH_COG_SHARE * H {
            warn(warnings, "high_cog", "warning",
                    "The centre of gravity is high (" + Py.fixed(cz, 0) + " cm above the floor).",
                    "height", Py.round(cz, 1))
        }
        if limited && total >= 0.95 * limit! {
            warn(warnings, "payload_near_limit", "info",
                    "The load uses " + percent(total / limit!) + " of the payload limit.",
                    "share", Py.round(total / limit!, 4))
        }

        let xf: Double? = truck.frontSupportX
        let xr: Double? = truck.rearSupportX
        if xf != nil && xr != nil && xr! - xf! > EPS {
            let rear: Double = total * (cx - xf!) / (xr! - xf!)
            let front: Double = total - rear
            report.put("supports", Py.dict("front", Py.round(front, 1), "rear", Py.round(rear, 1),
                    "front_limit", truck.maxFrontLoad, "rear_limit", truck.maxRearLoad))
            if truck.maxFrontLoad != nil && front > truck.maxFrontLoad! + 1e-6 {
                var message: String = "About " + Py.fixed(front, 0) + " kg of the payload rests on the front support (limit "
                message += Py.fixed(truck.maxFrontLoad!, 0) + " kg)."
                warn(warnings, "front_overload", "danger", message,
                        "load", Py.round(front, 1), "limit", truck.maxFrontLoad)
            }
            if truck.maxRearLoad != nil && rear > truck.maxRearLoad! + 1e-6 {
                var message: String = "About " + Py.fixed(rear, 0) + " kg of the payload rests on the rear axle group (limit "
                message += Py.fixed(truck.maxRearLoad!, 0) + " kg)."
                warn(warnings, "rear_overload", "danger", message,
                        "load", Py.round(rear, 1), "limit", truck.maxRearLoad)
            }
            if front < -1e-6 || rear < -1e-6 {
                warn(warnings, "cog_outside_supports", "danger",
                        "The centre of gravity lies outside the supports: one end would lift.")
            }
        }
        return report
    }

    /** A growing list of indices. */
    private final class Ints {
        var v: JList<Int> = JList<Int>(repeating: 0, count: 8)
        var n: Int = 0

        init() {
        }

        func add(_ x: Int) {
            if n == v.length {
                v = v.copyOf(n * 2, 0)
            }
            v[n] = x
            n += 1
        }
    }

    /**
     * Which stacks could tip, judged on the finished load.
     *
     * A stack (an item with everything under it) is flagged when it is more than
     * `tipFreeRatio` times as tall as its base and has nothing beside it, or more than
     * `tipLeanRatio` times as tall with something on one side only. Walls and neighbouring
     * freight count as support; the doors do not.
     *
     * Adds the flag "tip_risk" to the placements concerned.
     */
    public static func stabilityReport(_ truck: Truck, _ placements: JList<Placement>, _ opts: PackOptions) throws -> PyDict {
        let n: Int = placements.size()
        let bySide = JList<Int>(repeating: 0, count: 4)     // front, rear, left, right
        var partialSupport: Int = 0
        var minSupport: Double = 1.0
        var risky: Int = 0
        var worst: Double = 0.0
        let notes = PyList()
        if n == 0 {
            return stabilityDoc(n, 0, bySide, 0.0, 0, 1.0, notes)
        }
        let W: Double = truck.width
        let lengths = JList<Double>(repeating: 0.0, count: n)
        for i in 0..<n {
            lengths[i] = placements.get(i).l
        }
        // Arrays.sort of floats: in the order of Double.compare
        lengths.sort { (a: Double, b: Double) -> Int in jCompare(a, b) }
        let S: Double = smaller(larger(lengths[n / 2], 30.0), 200.0)
        let nslab: Int = jInt(truck.length / S) + 3
        let slabs = JList<Ints>()
        for _ in 0..<nslab {
            slabs.add(Ints())
        }
        for i in 0..<n {
            let p = placements.get(i)
            let last: Int = jInt((p.x2() - EPS) / S)
            var k: Int = jInt(p.x / S)
            while k <= last {
                // a slab before the first counts from the end; beyond the last there is none
                let at: Int = k < 0 ? k + nslab : k
                if at < 0 || at >= nslab {
                    throw IndexOutOfBoundsException("list index out of range")
                }
                slabs[at].add(i)
                k += 1
            }
        }

        let tol: Double = 1e-4
        // PORT: the Java array starts with nulls; here every place starts with one empty list
        // that is replaced below before it is read.
        let held = JList<JList<Bool>>(repeating: JList<Bool>(), count: n)     // front, rear, left, right
        let seen = JList<Int>(repeating: -1, count: n)
        for i in 0..<n {
            let p = placements.get(i)
            let zm: Double = p.z + p.h / 2
            let needX: Double = smaller(0.25 * p.w, 40.0)       // contact needed on the front / rear faces
            let needY: Double = smaller(0.25 * p.l, 40.0)       // ... and on the left / right faces
            let got = JList<Double>.of(0.0, 0.0, 0.0, 0.0)
            let from: Int = Swift.max(0, jInt(p.x / S) - 1)
            let to: Int = Swift.min(nslab - 1, jInt((p.x2() - EPS) / S) + 1)
            var k: Int = from
            while k <= to {
                let slab: Ints = slabs[k]
                var e = 0
                while e < slab.n {
                    let j: Int = slab.v[e]
                    e += 1
                    if j == i || seen[j] == i {
                        continue
                    }
                    seen[j] = i
                    let q = placements.get(j)
                    if q.z > zm + tol || q.z2() < zm - tol {
                        continue
                    }
                    let oy: Double = overlap(p.y, p.y2(), q.y, q.y2())
                    let ox: Double = overlap(p.x, p.x2(), q.x, q.x2())
                    if oy > 0 {
                        if abs(q.x2() - p.x) < tol {
                            got[0] += oy
                        } else if abs(q.x - p.x2()) < tol {
                            got[1] += oy
                        }
                    }
                    if ox > 0 {
                        if abs(q.y2() - p.y) < tol {
                            got[2] += ox
                        } else if abs(q.y - p.y2()) < tol {
                            got[3] += ox
                        }
                    }
                }
                k += 1
            }
            let heldFront: Bool = p.x < tol || got[0] >= needX - tol
            let heldRear: Bool = got[1] >= needX - tol
            let heldLeft: Bool = p.y < tol || got[2] >= needY - tol
            let heldRight: Bool = p.y2() > W - tol || got[3] >= needY - tol
            held[i] = JList<Bool>.of(heldFront, heldRear, heldLeft, heldRight)
        }

        let sups = try Verify.supporters(placements)
        let main = JList<Int>(repeating: 0, count: n)
        for i in 0..<n {
            let s = sups[i]
            var best: Int = -1
            var bestArea: Double = 0.0
            var k = 0
            while k < s.n {
                if best < 0 || s.area[k] > bestArea {
                    best = s.idx[k]
                    bestArea = s.area[k]
                }
                k += 1
            }
            main[i] = best
        }
        let free: Double = opts.tipFreeRatio
        let lean: Double = opts.tipLeanRatio
        for i in 0..<n {
            let p = placements.get(i)
            if p.support < 0.999 {
                partialSupport += 1
            }
            minSupport = smaller(minSupport, p.support)
            let top: Double = p.z2()
            // PORT: named `openSide` (Java: `open`), which is a word of the Swift language
            let openSide = JList<Bool>(repeating: false, count: 4)
            let neg = JList<Bool>.of(false, false)
            let pos = JList<Bool>.of(false, false)
            var b: Int = i
            var hops: Int = 0
            while b >= 0 && hops < 64 {
                let q = placements.get(b)
                for axis in 0..<2 {
                    neg[axis] = neg[axis] || held[b][axis * 2]
                    pos[axis] = pos[axis] || held[b][axis * 2 + 1]
                    let base: Double = axis == 0 ? q.l : q.w
                    let height: Double = top - q.z
                    let ratio: Double = base > 0 ? height / base : INF
                    if ratio > worst {
                        worst = ratio
                    }
                    if ratio <= free + 1e-9 {
                        continue
                    }
                    if neg[axis] && pos[axis] {
                        continue
                    }
                    if (neg[axis] || pos[axis]) && ratio <= lean + 1e-9 {
                        continue
                    }
                    if !neg[axis] {
                        openSide[axis * 2] = true
                    }
                    if !pos[axis] {
                        openSide[axis * 2 + 1] = true
                    }
                }
                b = main[b]
                hops += 1
            }
            if openSide[0] || openSide[1] || openSide[2] || openSide[3] {
                risky += 1
                for s in 0..<4 {
                    if openSide[s] {
                        bySide[s] += 1
                    }
                }
                if !p.flags.contains("tip_risk") {
                    let flags = JList<String>(p.flags)
                    flags.add("tip_risk")
                    p.flags = flags
                }
            }
        }
        if bySide[1] != 0 {
            let rearNote: String = "Tall stacks at the rear face are open toward the doors: "
                    + "fit load bars or straps behind the load."
            notes.add(rearNote)
        }
        if bySide[2] != 0 || bySide[3] != 0 {
            notes.add("Some tall stacks have a gap beside them: fill the gap with dunnage or strap them.")
        }
        return stabilityDoc(n, risky, bySide, Py.round(worst, 2), partialSupport, Py.round(minSupport, 4), notes)
    }

    private static func stabilityDoc(_ assessed: Int, _ tipRisk: Int, _ bySide: JList<Int>, _ maxSlenderness: Double,
                                     _ partialSupport: Int, _ minSupport: Double, _ notes: PyList) -> PyDict {
        let sides: PyDict = Py.dict("front", bySide[0], "rear", bySide[1], "left", bySide[2], "right", bySide[3])
        return Py.dict("assessed", assessed, "tip_risk", tipRisk,
                "by_side", sides,
                "max_slenderness", maxSlenderness, "partial_support", partialSupport, "min_support", minSupport,
                "notes", notes)
    }

    /** The delivery stops on the trailer and the units that are boxed in when their stop comes. */
    public static func unloadingReport(_ placements: JList<Placement>, _ opts: PackOptions) throws -> PyDict {
        let stops = JTreeSet<Int>()
        for p in placements {
            if p.item.stop != nil {
                stops.add(p.item.stop!)
            }
        }
        let stopList = PyList()
        for s in stops {
            stopList.add(s)
        }
        let blocked: JList<Int> = try Verify.unloadBlocked(placements)
        let steps = PyList()
        for k in 0..<Swift.min(500, blocked.size()) {
            steps.add(placements.get(blocked.get(k)).step)
        }
        let stopOrder: Bool = try opts.stopOrder()
        let enforced: Bool = stopOrder && opts.enforceAccess
        return Py.dict("stops", stopList, "enforced", enforced,
                "blocked_units", blocked.size(), "blocked_steps", steps)
    }

    // --------------------------------------------------------------------------- scores
    /** Numbers that describe a plan. Cheap: computed for every candidate. */
    public static func measure(_ res: PackResult, _ opts: PackOptions) -> PyDict {
        let truck: Truck = res.truck
        let units: Int = res.placements.size()
        let volume: Double = res.usedVolume()
        let weight: Double = res.usedWeight()
        let length: Double = res.loadLength()
        let byPriority = JTreeMap<Int, JList<Int>>()
        let seenLines = JMap<Int, Int>()
        for p in res.placements {
            seenLines.merge(p.line, 1) { (a: Int, b: Int) -> Int in a + b }
            let pair: JList<Int> = byPriority.computeIfAbsent(p.item.priority) { (_: Int) -> JList<Int> in
                JList<Int>(repeating: 0, count: 2)
            }
            pair[0] += 1
        }
        let totals = JMap<Int, Int>()
        for p in res.placements {
            totals.putIfAbsent(p.line, p.item.quantity)
        }
        for u in res.unplacedDetail {
            let loaded: Int = seenLines.getOrDefault(u.line, 0)
            totals.putIfAbsent(u.line, loaded + u.count)
        }
        // every line appears either among the placements or the unplaced freight
        let prioOfLine = JMap<Int, Int>()
        for p in res.placements {
            prioOfLine.put(p.line, p.item.priority)
        }
        for u in res.unplacedDetail {
            prioOfLine.put(u.line, u.item.priority)
        }
        for e in totals.entrySet() {
            let pair: JList<Int> = byPriority.computeIfAbsent(prioOfLine.get(e.key)!) { (_: Int) -> JList<Int> in
                JList<Int>(repeating: 0, count: 2)
            }
            pair[1] += e.value
        }
        let priority = PyList()
        let rank = JMap<Int, Int>()
        for lv in byPriority.keySet() {
            rank.put(lv, rank.size() + 1)
        }
        var want: Int = 0
        var got: Int = 0
        for lv in byPriority.keySet().reversed() {
            let pair: JList<Int> = byPriority.get(lv)!
            priority.add(Py.dict("priority", lv, "loaded", pair[0], "total", pair[1]))
            want += rank.get(lv)! * pair[1]
            got += rank.get(lv)! * pair[0]
        }
        // orders (groups of freight that belong together): how many are on the trailer completely
        let groupOf = JMap<Int, String?>()
        for p in res.placements {
            groupOf.put(p.line, p.item.group)
        }
        for u in res.unplacedDetail {
            groupOf.put(u.line, u.item.group)
        }
        let groups = JMap<String, JList<Int>>()
        for e in groupOf.entrySet() {
            let group: String? = e.value
            if group != nil && !group!.isEmpty {
                let pair: JList<Int> = groups.computeIfAbsent(group!) { (_: String) -> JList<Int> in
                    JList<Int>(repeating: 0, count: 2)
                }
                pair[0] += seenLines.getOrDefault(e.key, 0)
                pair[1] += totals.getOrDefault(e.key, 0)
            }
        }
        var complete: Int = 0
        var partial: Int = 0
        var leftOut: Int = 0
        for pair in groups.values() {
            if pair[0] == pair[1] && pair[1] > 0 {
                complete += 1
            }
            if 0 < pair[0] && pair[0] < pair[1] {
                partial += 1
            }
            if pair[0] == 0 {
                leftOut += 1
            }
        }
        let orders: PyDict = Py.dict("total", groups.size(), "complete", complete, "partial", partial,
                "left_out", leftOut)
        let timing: PyDict = loadingTime(res, opts)
        let loading = PyDict()
        for k in JList<String>.of("seconds", "work_seconds", "loaders", "basis", "counts") {
            loading.put(k, timing.get(k))
        }
        let usable: Double = truck.usableVolume()
        let m = PyDict()
        m.put("orders", orders)
        m.put("loading_time_s", timing.get("seconds"))
        m.put("loading", loading)
        m.put("units", units)
        m.put("total_units", res.totalUnits)
        m.put("volume", Py.round(volume / 1e6, 4))                         // m3
        m.put("total_volume", Py.round(res.totalVolume / 1e6, 4))          // m3 of everything requested
        let volumeUtilization: Double = usable != 0.0 ? Py.round(volume / usable, 4) : 0.0
        m.put("volume_utilization", volumeUtilization)
        let loadedFraction: Double = res.totalVolume != 0.0 ? Py.round(volume / res.totalVolume, 4) : 1.0
        m.put("loaded_fraction", loadedFraction)
        // the weight of nothing is the whole number 0
        if res.placements.isEmpty() {
            m.put("weight", 0)
        } else {
            m.put("weight", Py.round(weight, 3))
        }
        m.put("load_length", Py.round(length, 2))
        let lengthShare: Double = truck.length != 0.0 ? Py.round(length / truck.length, 4) : 0.0
        m.put("length_share", lengthShare)
        m.put("priority", priority)
        let priorityScore: Double = want != 0 ? Py.round(Double(got) / Double(want), 4) : 1.0
        m.put("priority_score", priorityScore)
        m.put("all_loaded", units == res.totalUnits)
        return m
    }

    private static func defaultRates(_ r: HandlingRates) -> Bool {
        let d = HandlingRates()
        if !(r.baseS == d.baseS && r.palletS == d.palletS && r.walkMS == d.walkMS) {
            return false
        }
        if !(r.stagingM == d.stagingM && r.liftS == d.liftS && r.liftAboveCm == d.liftAboveCm) {
            return false
        }
        return r.heavyKg == d.heavyKg && r.heavyFactor == d.heavyFactor && r.loaders == d.loaders
    }

    /**
     * An estimate of how long loading takes, from the handling rates in the options.
     *
     * For every unit: a handling time (by hand, or by pallet jack for pallets and crates;
     * longer for a heavy unit carried by hand), the walk from the staging area to where it stands
     * and back, and an allowance for setting it down above shoulder height. The sum is divided by
     * the number of people loading at the same time.
     *
     * It is a planning estimate from stated assumptions. It is not a measurement, and it says
     * nothing about waiting, searching for freight, or paperwork.
     */
    public static func loadingTime(_ res: PackResult, _ opts: PackOptions) -> PyDict {
        let rates: HandlingRates = opts.handling
        let L: Double = res.truck.length
        var total: Double = 0.0
        var lifts: Int = 0
        var heavy: Int = 0
        var wheeled: Int = 0
        for p in res.placements {
            let it: ItemType = p.item
            var t: Double
            if it.freightType == "pallet" || it.freightType == "crate" {
                t = rates.palletS
                wheeled += 1
            } else {
                t = rates.baseS
                if it.weight >= rates.heavyKg && rates.heavyKg > 0 {
                    t *= rates.heavyFactor
                    heavy += 1
                }
            }
            let distanceM: Double = rates.stagingM + larger(0.0, L - (p.x + p.l / 2)) / 100.0
            t += rates.walkMS > 0 ? 2 * distanceM / rates.walkMS : 0.0
            if p.z >= rates.liftAboveCm {
                t += rates.liftS
                lifts += 1
            }
            total += t
        }
        let loaders: Int = Swift.max(1, rates.loaders)
        let seconds: Double = total / Double(loaders)
        let assumptions = PyList()
        let byHand: String = Py.general(rates.baseS) + " s to pick up, carry in and set down a unit by hand; "
                + Py.general(rates.palletS) + " s for a pallet or crate moved with equipment."
        assumptions.add(byHand)
        let heavyUnit: String = "A unit of " + Py.general(rates.heavyKg) + " kg or more carried by hand takes "
                + Py.general(rates.heavyFactor) + " times as long."
        assumptions.add(heavyUnit)
        let walking: String = "Walking at " + Py.general(rates.walkMS) + " m/s from a staging area "
                + Py.general(rates.stagingM) + " m from the doors to where the unit stands, and back."
        assumptions.add(walking)
        let lifting: String = Py.general(rates.liftS) + " s more for a unit set down " + Py.general(rates.liftAboveCm)
                + " cm or more above the floor."
        assumptions.add(lifting)
        let who: String = loaders == 1 ? "person loads" : "people load"
        let count: String = String(loaders)
        let together: String = count + " " + who
                + " at the same time, without waiting for each other."
        assumptions.add(together)
        assumptions.add("Waiting, looking for freight, wrapping and paperwork are not included.")
        let basis: String = defaultRates(rates) ? "default handling rates" : "this organization's handling rates"
        let counts: PyDict = Py.dict("moved_with_equipment", wheeled, "heavy_by_hand", heavy, "set_down_high", lifts)
        return Py.dict("seconds", Py.round(seconds, 1), "work_seconds", Py.round(total, 1),
                "units", res.placements.size(), "loaders", loaders,
                "basis", basis,
                "counts", counts,
                "assumptions", assumptions)
    }

    /** 1 = centred and on target, 0 = badly out. Plans without weights count as neutral. */
    public static func balanceScore(_ weight: PyDict?) throws -> Double {
        guard let weight = weight else {
            return 1.0
        }
        if weight.isEmpty() || !Py.truthy(weight.get("total_weight")) || weight.get("cog_x_share") == nil {
            return 1.0
        }
        let imbalance: Double = try Py.f(weight.get("lateral_imbalance"))
        let lateral: Double = smaller(1.0, imbalance / 0.30)
        let share: Double = try Py.f(weight.get("cog_x_share"))
        let target: Double = try Py.f(weight.get("cog_target_share"))
        let longitudinal: Double = smaller(1.0, abs(share - target) / 0.30)
        return Py.round(1.0 - 0.5 * lateral - 0.5 * longitudinal, 4)
    }

    public static let SCORE_WEIGHTS: JMap<String, Double> = {
        let w = JMap<String, Double>()
        w.put("fill", 0.45)
        w.put("priority", 0.15)
        w.put("compact", 0.10)
        w.put("balance", 0.12)
        w.put("stability", 0.10)
        w.put("unloading", 0.08)
        return w
    }()

    /** Component scores (0..1) and the weighted overall score used by the balanced mode. */
    public static func score(_ res: PackResult) throws -> PyDict {
        let m: PyDict = res.metrics
        let a: PyDict = res.analysis
        let unitCount: Int = try Py.i(m.get("units"), 0)
        let units: Double = Double(Swift.max(1, unitCount))
        let stability: PyDict? = try Py.mapN(a.get("stability"))
        let unloading: PyDict? = try Py.mapN(a.get("unloading"))
        let parts = JMap<String, Double>()
        let fill: Double = try Py.f(m.get("loaded_fraction"), 0.0)
        parts.put("fill", fill)
        let priority: Double = try Py.f(m.get("priority_score"), 0.0)
        parts.put("priority", priority)
        let lengthShare: Double = try Py.f(m.get("length_share"), 0.0)
        parts.put("compact", 1.0 - lengthShare)
        let weight: PyDict
        if a.get("weight") == nil {
            weight = Py.dict()
        } else {
            weight = try Py.map(a.get("weight"))
        }
        parts.put("balance", try balanceScore(weight))
        if stability != nil && !stability!.isEmpty() {
            let tipRisk: Double = try Py.f(stability!.get("tip_risk"))
            parts.put("stability", 1.0 - tipRisk / units)
        } else {
            parts.put("stability", 1.0)
        }
        if unloading != nil && !unloading!.isEmpty() {
            let blockedUnits: Double = try Py.f(unloading!.get("blocked_units"))
            parts.put("unloading", 1.0 - blockedUnits / units)
        } else {
            parts.put("unloading", 1.0)
        }
        let overall = Models.Sum()
        let out = PyDict()
        for e in parts.entrySet() {
            overall.add(SCORE_WEIGHTS.get(e.key)! * e.value)
            out.put(e.key, Py.round(e.value, 4))
        }
        out.put("overall", Py.round(overall.value(), 4))
        return out
    }
}
