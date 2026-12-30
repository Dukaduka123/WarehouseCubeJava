import Foundation

/**
 * Independent check of a finished loading plan.
 *
 * This class shares no code with the packer on purpose. It replays a plan step by step,
 * exactly as a loader would, and reports every rule that a step breaks. The optimizer runs it on
 * each plan it returns, and the tests run it on thousands of generated loads, so a mistake in the
 * packer shows up as a reported violation instead of a box floating in someone's trailer.
 *
 * It also answers the question the packer cannot answer for a plan built without the access
 * rule: in which order can this arrangement be loaded at all (`sequence`)?
 */
public enum Verify {

    private static let EPS: Double = Models.EPS
    private static let INF: Double = Models.INF
    /** Tolerance when matching a top surface to a base. */
    static let TOL: Double = 1e-5
    static let GEOMETRIC: JSet<String> = JSet<String>.of("out_of_bounds", "overlap", "floating", "off_centre",
            "orientation", "sequence", "obstacle", "on_obstacle")

    /** What a box rests on: index and contact area, in the order they were found. */
    final class Contact {
        var idx: JList<Int> = JList<Int>(repeating: 0, count: 4)
        var area: JList<Double> = JList<Double>(repeating: 0.0, count: 4)
        var n: Int = 0

        init() {
        }

        func put(_ j: Int, _ a: Double) {
            for k in 0..<n {
                if idx[k] == j {
                    area[k] = a
                    return
                }
            }
            if n == idx.length {
                idx = idx.copyOf(n * 2, 0)
                area = area.copyOf(n * 2, 0.0)
            }
            idx[n] = j
            area[n] = a
            n += 1
        }

        func isEmpty() -> Bool {
            return n == 0
        }

        func sum() -> Double {
            let s = Models.Sum()
            for k in 0..<n {
                s.add(area[k])
            }
            return s.value()
        }
    }

    private final class IntList {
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

    static func slabFor(_ placements: JList<Placement>) -> Double {
        if placements.isEmpty() {
            return 100.0
        }
        let lengths = JList<Double>(repeating: 0.0, count: placements.size())
        for i in 0..<lengths.length {
            lengths[i] = placements.get(i).l
        }
        lengths.sort { (a: Double, b: Double) -> Int in
            return jCompare(a, b)
        }
        let mid: Double = lengths[lengths.length / 2]
        let atLeast: Double = mid > 30.0 ? mid : 30.0
        return atLeast < 200.0 ? atLeast : 200.0
    }

    private static func percent(_ share: Double) -> String {
        return Py.fixed(share * 100, 0) + "%"
    }

    private static func label(_ o: Obstacle) -> String {
        return o.name != nil && !o.name!.isEmpty ? o.name! : o.kind
    }

    public static func evaluate(_ truck: Truck, _ placements: JList<Placement>, _ opts: PackOptions) throws -> PyDict {
        return try evaluate(truck, placements, opts, nil)
    }

    /**
     * Replay the plan in step order and report what it finds.
     *
     * `items` is the freight list the plan was made from. With it, the rules about what
     * must travel together are checked too (complete orders, complete product sets); without it
     * only what can be seen on the trailer is.
     *
     * Fills in the per-step findings on each placement (support share, what it rests on,
     * whether the path from the doors was clear, reach, weight on top) and returns a document:
     *
     *   "ok":            no hard rule is broken,
     *   "geometric_ok":  inside the trailer, no overlaps, properly supported, legal orientation,
     *   "access_checked": true,
     *   "access_ok":     every step had a clear path (and was within reach, when limited),
     *   "blocked_steps", "reach_exceeded", "max_reach",
     *   "violations":    [{"step", "code", "message"}, ...],
     *   "counts":        {code: n}
     */
    public static func evaluate(_ truck: Truck, _ placements: JList<Placement>, _ opts: PackOptions,
                                _ items: JList<ItemType>?) throws -> PyDict {
        let L: Double = truck.length
        let W: Double = truck.width
        let H: Double = truck.height
        let S: Double = slabFor(placements)
        let nslab: Int = try whole(L / S) + 2
        let slabs = JList<IntList>()
        let floorSlabs = JList<IntList>()
        for _ in 0..<nslab {
            slabs.add(IntList())
            floorSlabs.add(IntList())
        }
        var last: Int = -1
        let n: Int = placements.size()
        let pl = JList<Placement>(placements)
        let violations = JList<PyDict>()

        // PORT: the three arrays of objects below are filled in step order, one entry at the end of
        // each step, and read only afterwards: they are lists that grow, not arrays of nulls.
        let contact = JList<Contact>()     // per box: supporter index and contact area
        let tiers = JList<Double>(repeating: 0.0, count: n)
        let ceilings = JList<Double>(repeating: 0.0, count: n)      // highest point anything resting on a box may reach
        var totalWeight: Double = 0.0
        var overweightReported = false
        var blockedSteps: Int = 0
        var reachExceeded: Int = 0
        var maxReach: Double = 0.0
        let `guard`: Double? = opts.weightGuardRatio
        let reachLimit: Double? = opts.reachLimit
        // structures built into the trailer: what rests on each, and how much
        let builtIn = JList<Obstacle>(truck.obstacles)
        let onBuiltIn = JList<Contact>()
        let builtInStep = JList<Int>(repeating: 0, count: builtIn.length)
        let doorW: Double = truck.doorW()
        let doorH: Double = truck.doorH()

        for i in 0..<n {
            let p = pl[i]
            p.step = i + 1
            let it = p.item
            let x: Double = p.x
            let y: Double = p.y
            let z: Double = p.z
            let x2: Double = p.x2()
            let y2: Double = p.y2()
            let z2: Double = p.z2()
            let name: String = it.name + " (" + it.itemId + " #" + String(p.unit) + ")"

            var legal = false
            for d in it.orientations() {
                let dl: Double = abs(d[0] - p.l)
                let dw: Double = abs(d[1] - p.w)
                let dh: Double = abs(d[2] - p.h)
                if dl < 1e-4 && dw < 1e-4 && dh < 1e-4 {
                    legal = true
                    break
                }
            }
            if !legal {
                bad(violations, p.step, "orientation", name + " is turned in a way its handling rules do not allow.")
            }
            let below0: Bool = x < -EPS || y < -EPS || z < -EPS
            if below0 || x2 > L + EPS || y2 > W + EPS || z2 > H + EPS {
                bad(violations, p.step, "out_of_bounds", name + " reaches outside the trailer.")
            }
            if p.w > doorW + EPS || p.h > doorH + EPS {
                bad(violations, p.step, "door", name + " does not pass through the door opening the way it is placed.")
            }
            let zoneName: String? = try opts.zoneOf(it)
            if zoneName != nil && !zoneName!.isEmpty {
                let span: PackOptions.Span? = opts.zones.get(zoneName!)
                if span == nil {
                    bad(violations, p.step, "zone",
                            name + " belongs in loading zone '" + zoneName! + "', which this plan does not have.")
                } else if x < span!.from - TOL || x2 > (L < span!.to ? L : span!.to) + TOL {
                    bad(violations, p.step, "zone", name + " stands outside its loading zone '" + zoneName! + "'.")
                }
            }
            var allowed: JList<String>? = nil
            if it.category != nil && !it.category!.isEmpty {
                allowed = opts.equipmentRules.get(it.category!)
            }
            if allowed != nil && !allowed!.isEmpty() && !allowed!.contains(truck.equipment) {
                bad(violations, p.step, "equipment",
                        name + " (" + it.category! + ") may not be loaded into this kind of equipment.")
            }
            var ownCeiling: Double = INF
            if it.maxStackHeight != nil && it.maxStackHeight! != 0.0 && it.maxStackHeight! > 0 {
                ownCeiling = it.maxStackHeight!
            }
            if z2 > ownCeiling + TOL {
                var message: String = name + " reaches " + Py.fixed(z2, 0)
                message += " cm, above its stacking height of " + Py.fixed(ownCeiling, 0) + " cm."
                bad(violations, p.step, "stack_height", message)
            }

            let k0: Int = try Swift.min(Swift.max(whole(x / S), 0), nslab - 1)
            let k1: Int = try Swift.min(Swift.max(whole((x2 - EPS) / S), 0), nslab - 1)
            var overlap = false
            var blocked = false
            let sup = Contact()
            for k in stride(from: k0, through: last, by: 1) {
                let slab = slabs[k]
                for e in 0..<slab.n {
                    let j: Int = slab.v[e]
                    let q = pl[j]
                    let qy2: Double = q.y + q.w
                    if q.y < y2 - EPS && qy2 > y + EPS {
                        let qz2: Double = q.z + q.h
                        let qx2: Double = q.x + q.l
                        if q.z < z2 - EPS && qz2 > z + EPS {
                            if qx2 > x + EPS {
                                if q.x < x2 - EPS {
                                    overlap = true
                                } else {
                                    blocked = true
                                }
                            }
                        } else if k <= k1 && abs(qz2 - z) < TOL && q.x < x2 - EPS && qx2 > x + EPS {
                            let ax: Double = (x2 < qx2 ? x2 : qx2) - (x > q.x ? x : q.x)
                            let ay: Double = (y2 < qy2 ? y2 : qy2) - (y > q.y ? y : q.y)
                            let a: Double = ax * ay
                            if a > 0 {
                                sup.put(j, a)
                            }
                        }
                    }
                }
            }
            if overlap {
                bad(violations, p.step, "overlap", name + " overlaps freight that is already loaded.")
            }
            let osup = Contact()
            for oi in 0..<builtIn.length {
                let o = builtIn[oi]
                if !(o.y < y2 - EPS && o.y2() > y + EPS) {
                    continue
                }
                if o.z < z2 - EPS && o.z2() > z + EPS {
                    if o.x < x2 - EPS && o.x2() > x + EPS {
                        var message: String = name + " reaches into " + label(o) + ", "
                        message += o.solid ? "which is part of the trailer." : "an area that must stay clear."
                        bad(violations, p.step, "obstacle", message)
                    } else if o.solid && o.x2() > x + EPS {
                        blocked = true
                    }
                } else if o.solid && abs(o.z2() - z) < TOL && o.x < x2 - EPS && o.x2() > x + EPS {
                    let ax: Double = (x2 < o.x2() ? x2 : o.x2()) - (x > o.x ? x : o.x)
                    let ay: Double = (y2 < o.y2() ? y2 : o.y2()) - (y > o.y ? y : o.y)
                    let a: Double = ax * ay
                    if a > 0 {
                        osup.put(oi, a)
                        builtInStep[oi] = p.step
                        if !o.bears {
                            bad(violations, p.step, "on_obstacle",
                                    name + " rests on " + label(o) + ", which must not carry freight.")
                        }
                    }
                }
            }
            onBuiltIn.add(osup)
            var grounded: Bool = z <= EPS
            if !grounded && !osup.isEmpty() && sup.isEmpty() {
                grounded = true
                for k in 0..<osup.n {
                    let o = builtIn[osup.idx[k]]
                    if !(o.deck && o.bears) {
                        grounded = false
                        break
                    }
                }
            }
            if it.placement == "floor" && !grounded {
                bad(violations, p.step, "floor_only", name + " must stand on the trailer floor.")
            } else if it.placement == "top" && grounded {
                bad(violations, p.step, "upper_only", name + " must not be set on the trailer floor.")
            }

            // ---- support
            var myTiers: Double = INF
            if it.maxStack != nil && it.maxStack! > 0 {
                myTiers = Double(it.maxStack! - 1)
            }
            var ratio: Double = 1.0
            if z > EPS {
                let base: Double = p.l * p.w
                let area: Double = sup.sum() + osup.sum()
                if base > 0 {
                    let r: Double = area / base
                    ratio = r < 1.0 ? r : 1.0
                } else {
                    ratio = 0.0
                }
                var need: Double = opts.minSupport
                if it.minSupport != nil && it.minSupport! != 0.0 {
                    need = it.minSupport!
                }
                if area < need * base - 1e-6 {
                    var later = false
                    for j in stride(from: i + 1, to: n, by: 1) {
                        let q = pl[j]
                        let alongX: Bool = abs(q.z2() - z) < TOL && q.x < x2 - EPS && q.x2() > x + EPS
                        if alongX && q.y < y2 - EPS && q.y2() > y + EPS {
                            later = true
                            break
                        }
                    }
                    if later {
                        bad(violations, p.step, "sequence", name + " is loaded before the freight it rests on.")
                    } else {
                        var message: String = name + " has only " + percent(ratio)
                        message += " of its base supported (needs " + percent(need) + ")."
                        bad(violations, p.step, "floating", message)
                    }
                } else if opts.requireCenteredSupport && (!sup.isEmpty() || !osup.isEmpty()) {
                    let count: Int = sup.n + osup.n
                    var sx1: Double = 0
                    var sx2: Double = 0
                    var sy1: Double = 0
                    var sy2: Double = 0
                    for k in 0..<count {
                        let qx: Double
                        let qx2: Double
                        let qy: Double
                        let qy2: Double
                        if k < sup.n {
                            let q = pl[sup.idx[k]]
                            qx = q.x
                            qx2 = q.x2()
                            qy = q.y
                            qy2 = q.y2()
                        } else {
                            let o = builtIn[osup.idx[k - sup.n]]
                            qx = o.x
                            qx2 = o.x2()
                            qy = o.y
                            qy2 = o.y2()
                        }
                        let ax1: Double = qx > x ? qx : x
                        let ax2: Double = qx2 < x2 ? qx2 : x2
                        let ay1: Double = qy > y ? qy : y
                        let ay2: Double = qy2 < y2 ? qy2 : y2
                        if k == 0 || ax1 < sx1 {
                            sx1 = ax1
                        }
                        if k == 0 || ax2 > sx2 {
                            sx2 = ax2
                        }
                        if k == 0 || ay1 < sy1 {
                            sy1 = ay1
                        }
                        if k == 0 || ay2 > sy2 {
                            sy2 = ay2
                        }
                    }
                    let cx: Double = x + p.l / 2
                    let cy: Double = y + p.w / 2
                    let offX: Bool = cx < sx1 + 0.1 * p.l - TOL || cx > sx2 - 0.1 * p.l + TOL
                    let offY: Bool = cy < sy1 + 0.1 * p.w - TOL || cy > sy2 - 0.1 * p.w + TOL
                    if offX || offY {
                        bad(violations, p.step, "off_centre", name + " is not centred over what holds it up.")
                    }
                }
                for k in 0..<sup.n {
                    let j: Int = sup.idx[k]
                    let q = pl[j]
                    let qi = q.item
                    let below: String = qi.name + " (" + qi.itemId + ")"
                    if qi.topLoadLimit() <= 0 {
                        bad(violations, p.step, "on_non_stackable",
                                name + " rests on " + below + ", which must not carry freight.")
                    }
                    if tiers[j] < 1 {
                        bad(violations, p.step, "stack_limit",
                                name + " makes the stack on " + below + " higher than allowed.")
                    }
                    let weighed: Bool = `guard` != nil && it.weight > 0.0 && qi.weight > 0.0
                    if weighed && it.weight > `guard`! * qi.weight + 1e-6 {
                        var message: String = name + " (" + Py.general(it.weight)
                        message += " kg) rests on lighter freight (" + Py.general(qi.weight) + " kg)."
                        bad(violations, p.step, "weight_guard", message)
                    }
                    if tiers[j] - 1 < myTiers {
                        myTiers = tiers[j] - 1
                    }
                    if z2 > ceilings[j] + TOL {
                        var message: String = name + " makes the stack on " + below
                        message += " higher than " + Py.fixed(ceilings[j], 0) + " cm."
                        bad(violations, p.step, "stack_height", message)
                    }
                    if ceilings[j] < ownCeiling {
                        ownCeiling = ceilings[j]
                    }
                    if (it.sameSkuStack || qi.sameSkuStack) && !(qi.itemId == it.itemId) {
                        var message: String = name + " is stacked with " + below
                        message += "; one of them may only be stacked with its own kind."
                        bad(violations, p.step, "mixed_stack", message)
                    }
                    if try !mayStack(opts, qi.category, it.category) {
                        var message: String = name + " (" + orNoCategory(it.category) + ") rests on " + qi.name + " ("
                        message += orNoCategory(qi.category) + "): that combination is not allowed."
                        bad(violations, p.step, "stack_incompatible", message)
                    }
                    if qi.bearsLoad == "upright" && abs(q.h - qi.height) > 1e-4 && qi.topLoadLimit() > 0 {
                        var message: String = name + " rests on " + below
                        message += ", which carries freight only while it stands upright."
                        bad(violations, p.step, "on_turned", message)
                    }
                }
            }
            contact.add(sup)
            tiers[i] = myTiers
            ceilings[i] = ownCeiling
            p.support = ratio
            let on = JList<Int>(repeating: 0, count: sup.n)
            for k in 0..<sup.n {
                on[k] = sup.idx[k] + 1
            }
            on.sort()
            p.on = on

            // ---- access: straight path from the doors, and reach
            let widest: Double = opts.walkWidth > p.w ? opts.walkWidth : p.w
            let laneW: Double = widest < W ? widest : W
            var laneFrom: Double = y + p.w / 2 - laneW / 2
            if !(laneFrom > 0.0) {
                laneFrom = 0.0
            }
            let laneY: Double = W - laneW < laneFrom ? W - laneW : laneFrom
            var stand: Double = x2
            for k in stride(from: k1, through: last, by: 1) {
                let slab = floorSlabs[k]
                for e in 0..<slab.n {
                    let q = pl[slab.v[e]]
                    if q.y < laneY + laneW - EPS && q.y2() > laneY + EPS && q.x2() > stand {
                        stand = q.x2()
                    }
                }
            }
            for o in builtIn {
                // a structure standing on the floor in the lane, level with the spot or nearer the doors
                // (a raised floor is stood on, so it is not in the loader's way)
                if o.solid && o.z <= EPS && !(o.deck && o.bears) {
                    if o.y < laneY + laneW - EPS && o.y2() > laneY + EPS && o.x2() > stand {
                        stand = o.x2()
                    }
                }
            }
            p.reach = stand - x2
            if p.reach > maxReach {
                maxReach = p.reach
            }
            let flags = JList<String>()
            p.access = blocked ? "blocked" : "clear"
            if blocked {
                blockedSteps += 1
                if opts.enforceAccess {
                    bad(violations, p.step, "blocked",
                            name + " cannot be carried straight in: earlier freight is in the way.")
                }
            }
            if reachLimit != nil && p.reach > reachLimit! + 1e-6 {
                reachExceeded += 1
                flags.add("reach_exceeded")
                if opts.enforceAccess {
                    var message: String = name + " is " + Py.fixed(p.reach, 0) + " cm out of reach (limit "
                    message += Py.fixed(reachLimit!, 0) + " cm)."
                    bad(violations, p.step, "reach", message)
                }
            }
            p.flags = JList<String>(flags)

            totalWeight += it.weight
            if totalWeight > truck.maxWeight + 1e-6 && !overweightReported {
                overweightReported = true
                bad(violations, p.step, "overweight",
                        "The payload limit of " + Py.general(truck.maxWeight) + " kg is passed at this step.")
            }

            for k in stride(from: k0, through: k1, by: 1) {
                slabs[k].add(i)
                if grounded {
                    floorSlabs[k].add(i)
                }
            }
            if k1 > last {
                last = k1
            }
        }

        // ---- weight carried by each item and by the floor
        let load = JList<Double>(repeating: 0.0, count: n)
        let builtInLoad = JList<Double>(repeating: 0.0, count: builtIn.length)
        for i in highestFirst(pl) {
            let sup = contact[i]
            let osup = onBuiltIn[i]
            if sup.isEmpty() && osup.isEmpty() {
                continue
            }
            let carried: Double = pl[i].item.weight + load[i]
            let area: Double = sup.sum() + osup.sum()
            for k in 0..<sup.n {
                let at: Int = sup.idx[k]
                load[at] = load[at] + carried * sup.area[k] / area
            }
            for k in 0..<osup.n {
                let at: Int = osup.idx[k]
                builtInLoad[at] = builtInLoad[at] + carried * osup.area[k] / area
            }
        }
        for oi in 0..<builtIn.length {
            let o = builtIn[oi]
            if o.bears && o.maxLoad != nil && builtInLoad[oi] > o.maxLoad! + 1e-6 {
                var message: String = label(o) + " carries " + Py.fixed(builtInLoad[oi], 0)
                message += " kg, more than the " + Py.fixed(o.maxLoad!, 0) + " kg it may carry."
                bad(violations, builtInStep[oi], "overload", message)
            }
        }
        for i in 0..<n {
            let p = pl[i]
            p.loadAbove = load[i]
            let limit: Double = p.item.topLoadLimit()
            let who: String = p.item.name + " (" + p.item.itemId + " #" + String(p.unit) + ")"
            if load[i] > limit + 1e-6 {
                var message: String = who + " carries " + Py.fixed(load[i], 0) + " kg, more than the "
                message += Py.fixed(limit, 0) + " kg it may carry."
                bad(violations, p.step, "overload", message)
            }
            if truck.floorLoadLimit != nil && p.z <= EPS {
                let pressure: Double = (p.item.weight + load[i]) / (p.l * p.w / 1e4)
                if pressure > truck.floorLoadLimit! + 1e-6 {
                    var message: String = who + " loads the floor with " + Py.fixed(pressure, 0)
                    message += " kg/m\u{00b2}, more than the " + Py.fixed(truck.floorLoadLimit!, 0)
                    message += " kg/m\u{00b2} allowed."
                    bad(violations, p.step, "floor_overload", message)
                }
            }
        }

        // ---- freight that must be kept apart
        let byCat = JMap<String, IntList>()
        for i in 0..<n {
            let cat: String? = pl[i].item.category
            if cat != nil && !cat!.isEmpty {
                byCat.computeIfAbsent(cat!, { (_: String) -> IntList in IntList() }).add(i)
            }
        }
        for rule in opts.segregation {
            let first: IntList? = byCat.get(rule.a)
            let second: IntList? = byCat.get(rule.b)
            if first == nil || second == nil || rule.a == rule.b {
                continue
            }
            if rule.kind == "trailer" {
                let later = pl[Swift.max(first!.v[0], second!.v[0])]
                bad(violations, later.step, "segregation",
                        rule.a + " and " + rule.b + " freight may not travel in the same trailer.")
                continue
            }
            for fi in 0..<first!.n {
                let a = pl[first!.v[fi]]
                for si in 0..<second!.n {
                    let b = pl[second!.v[si]]
                    let gx1: Double = b.x - a.x2()
                    let gx2: Double = a.x - b.x2()
                    let gx: Double = gx2 > gx1 ? gx2 : gx1
                    let gy1: Double = b.y - a.y2()
                    let gy2: Double = a.y - b.y2()
                    let gy: Double = gy2 > gy1 ? gy2 : gy1
                    if gx < rule.distance - TOL && gy < rule.distance - TOL {
                        let late = a.step > b.step ? a : b
                        var message: String = a.item.name + " (" + a.item.itemId + " #" + String(a.unit) + ") and "
                        message += b.item.name + " (" + b.item.itemId + " #" + String(b.unit)
                        message += ") are closer than the " + Py.fixed(rule.distance, 0) + " cm that "
                        message += rule.a + " and " + rule.b + " freight must keep."
                        bad(violations, late.step, "separation", message)
                    }
                }
            }
        }

        // ---- freight that must travel together
        if items != nil && (opts.keepGroups || !opts.sets.isEmpty()) {
            let loaded = JMap<Int, Int>()
            let firstStep = JMap<Int, Int>()
            for p in pl {
                loaded.merge(p.line, 1, { (a: Int, b: Int) -> Int in a + b })
                firstStep.putIfAbsent(p.line, p.step)
            }
            if opts.keepGroups {
                for g in incompleteGroups(items!, loaded, firstStep, opts.splitGroups) {
                    var message: String = "Only " + String(g.have) + " of the " + String(g.want) + " units of "
                    message += g.group + " are on this trailer."
                    bad(violations, g.step, "group_split", message)
                }
            }
            for g in try incompleteSets(opts.sets, items!, loaded, firstStep) {
                bad(violations, g.step, "incomplete_set",
                        "The freight of set '" + g.set.name + "' is not in proportion: " + g.detail + ".")
            }
        }

        if try opts.stopOrder() && opts.enforceAccess {
            for i in try unloadBlocked(placements) {
                let p = pl[i]
                var message: String = p.item.name + " (" + p.item.itemId + " #" + String(p.unit)
                message += ") is boxed in by freight for a later stop."
                bad(violations, p.step, "unload_blocked", message)
            }
        }

        let counts = PyDict()
        var geometricOk = true
        for v in violations {
            let code: String = try Py.s(v.get("code"))
            if counts.containsKey(code) {
                let before: Int = try Py.i(counts.get(code))
                counts.put(code, before + 1)
            } else {
                counts.put(code, 1)
            }
            if GEOMETRIC.contains(code) {
                geometricOk = false
            }
        }
        try violations.sort { (a: PyDict, b: PyDict) -> Int in
            let sa: Int = try Py.i(a.get("step"))
            let sb: Int = try Py.i(b.get("step"))
            return jCompare(sa, sb)
        }
        let all = PyList()
        for v in violations {
            all.add(v)
        }
        let out = PyDict()
        out.put("ok", violations.isEmpty())
        out.put("geometric_ok", geometricOk)
        out.put("access_checked", true)
        out.put("access_enforced", opts.enforceAccess)
        out.put("access_ok", blockedSteps == 0 && reachExceeded == 0)
        out.put("blocked_steps", blockedSteps)
        out.put("reach_exceeded", reachExceeded)
        out.put("max_reach", Py.round(maxReach, 2))
        out.put("violations", all)
        out.put("counts", counts)
        return out
    }

    // PORT: `opts.mayStack(lower, upper)` of the Java, for categories that may be null. The ported
    // `PackOptions.mayStack` takes texts only. A null category is no key of the stacking matrix, so
    // the rules that name it cannot be found and the search goes on with the rules for any category,
    // as it does in Java.
    private static func mayStack(_ opts: PackOptions, _ lower: String?, _ upper: String?) throws -> Bool {
        if lower != nil && upper != nil {
            return try opts.mayStack(lower!, upper!)
        }
        let m = opts.stackMatrix
        if m.isEmpty() {
            return true
        }
        var v: Bool? = nil
        if lower != nil {
            v = try m.get(PackOptions.StackKey(lower!, Models.ANY))
        }
        if v == nil && upper != nil {
            v = try m.get(PackOptions.StackKey(Models.ANY, upper!))
        }
        if v == nil {
            v = try m.get(PackOptions.StackKey(Models.ANY, Models.ANY))
        }
        return v == nil || v!
    }

    private static func orNoCategory(_ category: String?) -> String {
        return category != nil && !category!.isEmpty ? category! : "no category"
    }

    private static func bad(_ violations: JList<PyDict>, _ step: Int, _ code: String, _ message: String) {
        let v = PyDict()
        v.put("step", step)
        v.put("code", code)
        v.put("message", message)
        violations.add(v)
    }

    /** Indices of the placements, the highest-standing first (equal heights in plan order). */
    private static func highestFirst(_ pl: JList<Placement>) -> JList<Int> {
        let order = JList<Int>(repeating: 0, count: pl.length)
        for i in 0..<order.length {
            order[i] = i
        }
        order.sort { (a: Int, b: Int) -> Int in
            return Models.cmp(-pl[a].z, -pl[b].z)
        }
        let out = JList<Int>(repeating: 0, count: order.length)
        for i in 0..<out.length {
            out[i] = order[i]
        }
        return out
    }

    /** A group of which some, but not all, units are loaded. */
    public final class GroupGap {
        public let group: String
        public let step: Int
        public let have: Int
        public let want: Int

        public init(_ group: String, _ step: Int, _ have: Int, _ want: Int) {
            self.group = group
            self.step = step
            self.have = have
            self.want = want
        }
    }

    public static func incompleteGroups(_ items: JList<ItemType>, _ loaded: JMap<Int, Int>) -> JList<GroupGap> {
        return incompleteGroups(items, loaded, nil, JSet<String>())
    }

    public static func incompleteGroups(_ items: JList<ItemType>, _ loaded: JMap<Int, Int>,
                                        _ firstStep: JMap<Int, Int>?) -> JList<GroupGap> {
        return incompleteGroups(items, loaded, firstStep, JSet<String>())
    }

    /**
     * Groups of which some, but not all, units are loaded: (group, step, units loaded, units wanted).
     * A line's wanted quantity is what `items` asks for, or what is loaded if that is more
     * (freight that was already on the trailer). Groups in `exempt` may be split and are not
     * reported.
     */
    public static func incompleteGroups(_ items: JList<ItemType>, _ loaded: JMap<Int, Int>,
                                        _ firstStep: JMap<Int, Int>?, _ exempt: JSet<String>) -> JList<GroupGap> {
        let groups = JMap<String, JList<Int>>()
        for line in 0..<items.size() {
            let it = items.get(line)
            if it.group != nil && !it.group!.isEmpty && !exempt.contains(it.group!) {
                groups.computeIfAbsent(it.group!, { (_: String) -> JList<Int> in JList<Int>() }).add(line)
            }
        }
        let steps: Bool = firstStep != nil && !firstStep!.isEmpty()
        let out = JList<GroupGap>()
        for e in groups.entrySet() {
            var have: Int = 0
            var want: Int = 0
            for line in e.value {
                let got: Int = loaded.getOrDefault(line, 0)
                have += got
                want += Swift.max(items.get(line).quantity, got)
            }
            if 0 < have && have < want {
                var step: Int = 0
                if steps {
                    var any = false
                    for line in e.value {
                        if loaded.getOrDefault(line, 0) != 0 {
                            let s: Int = firstStep!.getOrDefault(line, 0)
                            if !any || s < step {
                                step = s
                                any = true
                            }
                        }
                    }
                }
                out.add(GroupGap(e.key, step, have, want))
            }
        }
        return out
    }

    /** A product set, the units loaded per item id, and the complete sets those make. */
    public final class SetCount {
        public let set: ProductSet
        public let have: JMap<String, Int>
        public let complete: Int

        public init(_ set: ProductSet, _ have: JMap<String, Int>, _ complete: Int) {
            self.set = set
            self.have = have
            self.complete = complete
        }
    }

    /** For each product set: (set, units loaded per item id, complete sets those make). */
    public static func setCounts(_ sets: JList<ProductSet>, _ items: JList<ItemType>,
                                 _ loaded: JMap<Int, Int>) throws -> JList<SetCount> {
        let byId = JMap<String, Int>()
        for line in 0..<items.size() {
            byId.merge(items.get(line).itemId, loaded.getOrDefault(line, 0), { (a: Int, b: Int) -> Int in a + b })
        }
        let out = JList<SetCount>()
        for s in sets {
            let have = JMap<String, Int>()
            for part in s.parts {
                have.put(part.itemId, byId.getOrDefault(part.itemId, 0))
            }
            if s.parts.isEmpty() {
                throw IllegalArgumentException("min() iterable argument is empty")
            }
            var complete: Int = 0
            var first = true
            for part in s.parts {
                let whole: Int = jFloorDiv(have.get(part.itemId)!, part.units)
                if first || whole < complete {
                    complete = whole
                    first = false
                }
            }
            out.add(SetCount(s, have, complete))
        }
        return out
    }

    /** A product set whose loaded units are not whole sets. */
    public final class SetGap {
        public let set: ProductSet
        public let step: Int
        public let detail: String

        public init(_ set: ProductSet, _ step: Int, _ detail: String) {
            self.set = set
            self.step = step
            self.detail = detail
        }
    }

    public static func incompleteSets(_ sets: JList<ProductSet>, _ items: JList<ItemType>,
                                      _ loaded: JMap<Int, Int>) throws -> JList<SetGap> {
        return try incompleteSets(sets, items, loaded, nil)
    }

    /** Product sets whose loaded units are not whole sets: (set, step, what is wrong). */
    public static func incompleteSets(_ sets: JList<ProductSet>, _ items: JList<ItemType>,
                                      _ loaded: JMap<Int, Int>, _ firstStep: JMap<Int, Int>?) throws -> JList<SetGap> {
        let out = JList<SetGap>()
        for sc in try setCounts(sets, items, loaded) {
            let s = sc.set
            let complete: Int = sc.complete
            let extra = JMap<String, Int>()
            for part in s.parts {
                let have: Int = sc.have.get(part.itemId)!
                if have > complete * part.units {
                    extra.put(part.itemId, have - complete * part.units)
                }
            }
            if !extra.isEmpty() {
                let lines = JList<Int>()
                for line in 0..<items.size() {
                    if extra.containsKey(items.get(line).itemId) && loaded.getOrDefault(line, 0) != 0 {
                        lines.add(line)
                    }
                }
                var step: Int = 0
                if firstStep != nil && !firstStep!.isEmpty() && !lines.isEmpty() {
                    var any = false
                    for line in lines {
                        let at: Int = firstStep!.getOrDefault(line, 0)
                        if !any || at < step {
                            step = at
                            any = true
                        }
                    }
                }
                let skus = JList<String>(extra.keySet())
                skus.sort { (a: String, b: String) -> Int in
                    return Models.compareText(a, b)
                }
                let parts = JList<String>()
                for sku in skus {
                    var text: String = String(extra.get(sku)!) + " " + sku + " too many for " + String(complete)
                    text += " set" + (complete != 1 ? "s" : "")
                    parts.add(text)
                }
                out.add(SetGap(s, step, jJoin(", ", parts)))
            }
        }
        return out
    }

    /**
     * The whole number of a quotient, towards zero. A quotient that is not a number cannot be
     * placed in a slab or a cell and is refused; an infinite one overflows.
     */
    static func whole(_ q: Double) throws -> Int {
        if q.isNaN {
            throw NumberFormatException("cannot convert float NaN to integer")
        }
        if q.isInfinite {
            throw ArithmeticException("cannot convert float infinity to integer")
        }
        return jInt(q)
    }

    private static func cellKey(_ cy: Int, _ cz: Int) -> Int {
        return (cy << 32) ^ (cz & 0xffffffff)
    }

    private static func yzGrid(_ placements: JList<Placement>, _ cell: Double) throws -> JMap<Int, IntList> {
        let grid = JMap<Int, IntList>()
        for i in 0..<placements.size() {
            let p = placements.get(i)
            let cy1: Int = try whole((p.y2() - EPS) / cell)
            let cz1: Int = try whole((p.z2() - EPS) / cell)
            let cy0: Int = try whole(p.y / cell)
            for cy in stride(from: cy0, through: cy1, by: 1) {
                let cz0: Int = try whole(p.z / cell)
                for cz in stride(from: cz0, through: cz1, by: 1) {
                    grid.computeIfAbsent(cellKey(cy, cz), { (_: Int) -> IntList in IntList() }).add(i)
                }
            }
        }
        return grid
    }

    private static func cellFor(_ placements: JList<Placement>) -> Double {
        let sizes = JList<Double>(repeating: 0.0, count: placements.size())
        for i in 0..<sizes.length {
            let p = placements.get(i)
            sizes[i] = p.h < p.w ? p.h : p.w
        }
        sizes.sort { (a: Double, b: Double) -> Int in
            return jCompare(a, b)
        }
        let mid: Double = sizes[sizes.length / 2]
        let atLeast: Double = mid > 20.0 ? mid : 20.0
        return atLeast < 120.0 ? atLeast : 120.0
    }

    /** For every box, what it rests on: index and contact area. */
    static func supporters(_ placements: JList<Placement>) throws -> JList<Contact> {
        let byTop = JMap<Int, IntList>()
        for i in 0..<placements.size() {
            let top: Int = try Py.round(placements.get(i).z2() * 1000)
            byTop.computeIfAbsent(top, { (_: Int) -> IntList in IntList() }).add(i)
        }
        // PORT: the Java fills an array of the size of the plan, one entry after the other; here the
        // list grows by one entry for each box, which gives the same list.
        let out = JList<Contact>()
        for i in 0..<placements.size() {
            let p = placements.get(i)
            let sup = Contact()
            if p.z > EPS {
                let base: Int = try Py.round(p.z * 1000)
                let tops: IntList? = byTop.get(base)
                if tops != nil {
                    let px2: Double = p.x2()
                    let py2: Double = p.y2()
                    for e in 0..<tops!.n {
                        let j: Int = tops!.v[e]
                        let q = placements.get(j)
                        let qx2: Double = q.x2()
                        let qy2: Double = q.y2()
                        if q.x < px2 - EPS && qx2 > p.x + EPS && q.y < py2 - EPS && qy2 > p.y + EPS {
                            let ax: Double = (px2 < qx2 ? px2 : qx2) - (p.x > q.x ? p.x : q.x)
                            let ay: Double = (py2 < qy2 ? py2 : qy2) - (p.y > q.y ? p.y : q.y)
                            sup.put(j, ax * ay)
                        }
                    }
                }
            }
            out.add(sup)
        }
        return out
    }

    /** For every box, the boxes that stand between it and the doors. */
    static func doorSide(_ placements: JList<Placement>) throws -> JList<JList<Int>> {
        if placements.isEmpty() {
            return JList<JList<Int>>()
        }
        let cell: Double = cellFor(placements)
        let grid = try yzGrid(placements, cell)
        let n: Int = placements.size()
        // PORT: as in `supporters`, the array of the Java is a list that grows by one entry for each box.
        let out = JList<JList<Int>>()
        let mark = JList<Int>(repeating: 0, count: n)
        mark.fill(-1)
        let found = IntList()
        for i in 0..<n {
            let p = placements.get(i)
            found.n = 0
            let px2: Double = p.x2()
            let py2: Double = p.y2()
            let pz2: Double = p.z2()
            let cy1: Int = try whole((py2 - EPS) / cell)
            let cz1: Int = try whole((pz2 - EPS) / cell)
            let cy0: Int = try whole(p.y / cell)
            for cy in stride(from: cy0, through: cy1, by: 1) {
                let cz0: Int = try whole(p.z / cell)
                for cz in stride(from: cz0, through: cz1, by: 1) {
                    let here: IntList? = grid.get(cellKey(cy, cz))
                    if here == nil {
                        continue
                    }
                    for e in 0..<here!.n {
                        let j: Int = here!.v[e]
                        if j == i || mark[j] == i {
                            continue
                        }
                        let q = placements.get(j)
                        let acrossY: Bool = q.x >= px2 - EPS && q.y < py2 - EPS && q.y2() > p.y + EPS
                        if acrossY && q.z < pz2 - EPS && q.z2() > p.z + EPS {
                            mark[j] = i
                            found.add(j)
                        }
                    }
                }
            }
            let sorted = found.v.copyOf(found.n, 0)
            sorted.sort()
            out.add(sorted)
        }
        return out
    }

    private final class SeqKey {
        let x: Double
        let z: Double
        let y: Double
        let i: Int

        init(_ x: Double, _ z: Double, _ y: Double, _ i: Int) {
            self.x = x
            self.z = z
            self.y = y
            self.i = i
        }

        func compareTo(_ o: SeqKey) -> Int {
            var c: Int = Models.cmp(x, o.x)
            if c == 0 {
                c = Models.cmp(z, o.z)
            }
            if c == 0 {
                c = Models.cmp(y, o.y)
            }
            return c != 0 ? c : jCompare(i, o.i)
        }
    }

    /**
     * Put a finished arrangement into an order it can be loaded in.
     *
     * A box comes after everything that holds it up, and before everything that stands between
     * it and the doors. Among the boxes that are free to go next, the one nearest the front wall
     * goes first, then lowest, then leftmost. If the arrangement has no fully workable order, the
     * remaining boxes follow in the same front-to-doors order (the checker then reports them as
     * blocked).
     */
    public static func sequence(_ placements: JList<Placement>) throws -> JList<Placement> {
        let n: Int = placements.size()
        if n == 0 {
            return JList<Placement>()
        }
        let after = JList<IntList>()
        for _ in 0..<n {
            after.add(IntList())
        }
        let indeg = JList<Int>(repeating: 0, count: n)
        let sups = try supporters(placements)
        for i in 0..<n {
            for k in 0..<sups[i].n {
                after[sups[i].idx[k]].add(i)
                indeg[i] = indeg[i] + 1
            }
        }
        let blockers = try doorSide(placements)
        for i in 0..<n {
            for j in blockers[i] {
                after[i].add(j)
                indeg[j] = indeg[j] + 1
            }
        }

        let key = JList<SeqKey>()
        for i in 0..<n {
            let p = placements.get(i)
            key.add(SeqKey(Py.round(p.x, 4), Py.round(p.z, 4), Py.round(p.y, 4), i))
        }
        let heap = JPriorityQueue<SeqKey>({ (a: SeqKey, b: SeqKey) -> Int in a.compareTo(b) })
        let waiting = JList<SeqKey>()
        for i in 0..<n {
            if indeg[i] == 0 {
                heap.add(key[i])
            } else {
                waiting.add(key[i])
            }
        }
        waiting.sort { (a: SeqKey, b: SeqKey) -> Int in
            return a.compareTo(b)
        }
        let done = JList<Bool>(repeating: false, count: n)
        let order = JList<Int>()
        var w: Int = 0
        while order.size() < n {
            if heap.isEmpty() {
                // no workable next step: take the front-most remaining box and carry on
                while w < waiting.size() && done[waiting.get(w).i] {
                    w += 1
                }
                heap.add(waiting.get(w))
                indeg[waiting.get(w).i] = 0
            }
            let i: Int = heap.poll()!.i
            if done[i] {
                continue
            }
            done[i] = true
            order.add(i)
            for k in 0..<after[i].n {
                let j: Int = after[i].v[k]
                if !done[j] {
                    indeg[j] = indeg[j] - 1
                    if indeg[j] == 0 {
                        heap.add(key[j])
                    }
                }
            }
        }
        let out = JList<Placement>()
        var step: Int = 0
        for i in order {
            let p = placements.get(i)
            step += 1
            p.step = step
            out.add(p)
        }
        return out
    }

    /**
     * Indices of placements that are boxed in by freight for a later delivery stop.
     *
     * Freight for stop 1 comes off first. A box is boxed in when something that is still on the
     * trailer at its stop rests on it, or stands between it and the doors. Freight without a stop
     * number stays on until the end.
     */
    public static func unloadBlocked(_ placements: JList<Placement>) throws -> JList<Int> {
        let n: Int = placements.size()
        let blocked = JList<Int>()
        if n == 0 {
            return blocked
        }
        let stops = JList<Double>(repeating: 0.0, count: n)
        var differ = false
        for i in 0..<n {
            let stop: Int? = placements.get(i).item.stop
            stops[i] = stop == nil ? INF : Double(stop!)
            if stops[i] != stops[0] {
                differ = true
            }
        }
        if !differ {
            return blocked
        }
        // latest stop of anything resting on each box, directly or through other boxes
        let above = JList<Double>(repeating: 0.0, count: n)
        above.fill(-INF)
        let sups = try supporters(placements)
        for i in highestFirst(JList<Placement>(placements)) {
            let top: Double = above[i] > stops[i] ? above[i] : stops[i]
            for k in 0..<sups[i].n {
                let j: Int = sups[i].idx[k]
                if top > above[j] {
                    above[j] = top
                }
            }
        }
        let blockers = try doorSide(placements)
        for i in 0..<n {
            var boxed: Bool = above[i] > stops[i]
            if !boxed {
                for j in blockers[i] {
                    if stops[j] > stops[i] {
                        boxed = true
                        break
                    }
                }
            }
            if boxed {
                blocked.add(i)
            }
        }
        return blocked
    }
}
