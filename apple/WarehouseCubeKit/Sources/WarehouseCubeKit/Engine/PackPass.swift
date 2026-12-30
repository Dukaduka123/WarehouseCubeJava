import Foundation

// PORT: the Java's `private static final double EPS` and `INF` of the class, at the level of the
// file so that the methods and the nested types can name them as the Java does.
private let EPS: Double = Models.EPS
private let INF: Double = Models.INF

// PORT: helper. Java's `System.arraycopy`, also within one array (as if through a copy).
private func packPassArraycopy<T>(_ src: JList<T>, _ srcPos: Int, _ dst: JList<T>, _ dstPos: Int, _ n: Int) {
    if n <= 0 {
        return
    }
    if src === dst && srcPos < dstPos {
        var k = n - 1
        while k >= 0 {
            let v = src.a[srcPos + k]
            dst.a[dstPos + k] = v
            k -= 1
        }
    } else {
        var k = 0
        while k < n {
            let v = src.a[srcPos + k]
            dst.a[dstPos + k] = v
            k += 1
        }
    }
}

// PORT: helper. A `List<Object>` as the key of a map (Java's `List.equals` and `List.hashCode`):
// a list of document values is not `Hashable` in Swift, so the signature of a line is wrapped.
// Equal by `jEquals` (the same kinds and contents, element by element).
private final class PackPassSigKey: Hashable {
    let sig: PyList

    init(_ sig: PyList) {
        self.sig = sig
    }

    static func == (x: PackPassSigKey, y: PackPassSigKey) -> Bool {
        return jEquals(x.sig, y.sig)
    }

    func hash(into hasher: inout Hasher) {
        PackPassSigKey.mix(sig, &hasher)
    }

    private static func mix(_ v: Any?, _ hasher: inout Hasher) {
        guard let x = jValue(v) else {
            hasher.combine(0)
            return
        }
        if let s = x as? String {
            hasher.combine(s)
        } else if let b = x as? Bool {
            hasher.combine(b)
        } else if let i = x as? Int {
            hasher.combine(i)
        } else if let d = x as? Double {
            hasher.combine(d.isNaN ? UInt64(0x7ff8000000000000) : d.bitPattern)
        } else if let l = x as? AnyJList {
            hasher.combine(l.anyCount)
            for e in l.anyItems() {
                mix(e, &hasher)
            }
        }
    }
}

/** State of one pass: what is loaded, where the free corners are. */
final class PackPass {
    /** Outcome of testing one position. */
    static let OK: Int = 0
    /** Can never become possible (more freight only makes it worse). */
    static let PERM: Int = 1
    /** Not possible now, but freight placed later could change that (e.g. more support). */
    static let FIX: Int = 2
    /** Out of the loader's reach; a position nearer the doors may still work. */
    static let REACH: Int = 3
    /** Too close to freight it must keep a distance from; further toward the doors may work. */
    static let APART: Int = 4

    /** The boxes that reach into one slab of the trailer: six coordinates and the box index each. */
    private final class Slab {
        var d: JList<Double> = JList<Double>(repeating: 0.0, count: 48)
        var idx: JList<Int> = JList<Int>(repeating: 0, count: 8)
        var n: Int = 0

        init() {
        }

        func add(_ x: Double, _ y: Double, _ z: Double, _ x2: Double, _ y2: Double, _ z2: Double, _ i: Int) {
            if n == idx.length {
                idx = idx.copyOf(n * 2, 0)
                d = d.copyOf(n * 12, 0.0)
            }
            let o = n * 6
            d[o] = x
            d[o + 1] = y
            d[o + 2] = z
            d[o + 3] = x2
            d[o + 4] = y2
            d[o + 5] = z2
            idx[n] = i
            n += 1
        }
    }

    /** What was last noted for a (corner, shape) pair: a table of whole numbers by a whole-number key. */
    private final class Memo {
        private var keys: JList<Int> = JList<Int>(repeating: 0, count: 1024)
        private var values: JList<Int> = JList<Int>(repeating: 0, count: 1024)
        private var used: JList<Bool> = JList<Bool>(repeating: false, count: 1024)
        private var size: Int = 0

        init() {
        }

        private static func slot(_ key: Int, _ mask: Int) -> Int {
            // the multiplication wraps around in 64 bits, as Java's `long` does; `>>>` is the shift of the unsigned bits
            let h: UInt64 = UInt64(bitPattern: Int64(key)) &* 0x9E3779B97F4A7C15
            return Int(h >> 40) & mask
        }

        /** The value noted for the key, or `otherwise`. */
        func get(_ key: Int, _ otherwise: Int) -> Int {
            let mask = keys.length - 1
            var i = Memo.slot(key, mask)
            while used[i] {
                if keys[i] == key {
                    return values[i]
                }
                i = (i + 1) & mask
            }
            return otherwise
        }

        func put(_ key: Int, _ value: Int) {
            if size * 2 >= keys.length {
                let oldKeys = keys
                let oldValues = values
                let oldUsed = used
                keys = JList<Int>(repeating: 0, count: oldKeys.length * 2)
                values = JList<Int>(repeating: 0, count: oldKeys.length * 2)
                used = JList<Bool>(repeating: false, count: oldKeys.length * 2)
                size = 0
                for k in 0..<oldKeys.length {
                    if oldUsed[k] {
                        put(oldKeys[k], oldValues[k])
                    }
                }
            }
            let mask = keys.length - 1
            var i = Memo.slot(key, mask)
            while used[i] {
                if keys[i] == key {
                    values[i] = value
                    return
                }
                i = (i + 1) & mask
            }
            used[i] = true
            keys[i] = key
            values[i] = value
            size += 1
        }
    }

    /** A rounded corner position, to recognise corners that were already entered. */
    private final class Corner: Hashable {
        let x: Double
        let y: Double
        let z: Double

        init(_ x: Double, _ y: Double, _ z: Double) {
            self.x = x
            self.y = y
            self.z = z
        }

        static func of(_ x: Double, _ y: Double, _ z: Double) -> Corner {
            return Corner(Py.round(x, 4) + 0.0, Py.round(y, 4) + 0.0, Py.round(z, 4) + 0.0)
        }

        // The equality of a Java record: field by field, a number by its bits.
        func equals(_ o: Corner?) -> Bool {
            guard let c = o else {
                return false
            }
            return jCompare(x, c.x) == 0 && jCompare(y, c.y) == 0 && jCompare(z, c.z) == 0
        }

        // PORT: Java does not say what number a record's hashCode is; nothing depends on it.
        func hashCode() -> Int {
            return jHash(jHashCode(x), jHashCode(y), jHashCode(z))
        }

        static func == (p: Corner, q: Corner) -> Bool {
            return p.equals(q)
        }

        func hash(into hasher: inout Hasher) {
            hasher.combine(x.isNaN ? UInt64(0x7ff8000000000000) : x.bitPattern)
            hasher.combine(y.isNaN ? UInt64(0x7ff8000000000000) : y.bitPattern)
            hasher.combine(z.isNaN ? UInt64(0x7ff8000000000000) : z.bitPattern)
        }
    }

    let truck: Truck
    let v1Points: Bool
    let L: Double
    let W: Double
    let H: Double
    let capH: Double
    let maxWeight: Double
    let hasFloorLimit: Bool
    let floorLimit: Double
    let minSupport: Double
    let centered: Bool
    let access: Bool
    /** Reach and stop order describe the loading sequence, so they need the access rule. */
    let hasReach: Bool
    let reach: Double
    let walk: Double
    let hasGuard: Bool
    // PORT: `guard` is a word of the Swift language: the name is the Java's, written in backticks.
    let `guard`: Double
    let stopRule: Bool
    var limits: Bool

    /**
     * Spatial index: slabs across the trailer, `S` cm thick. Every box is listed in each
     * slab it reaches into.
     */
    let S: Double
    private let slabs: JList<Slab>
    private let floor: JList<Slab>          // boxes standing on the floor
    var maxSlab: Int = -1
    private let slabVer: JList<Int>         // how many boxes each slab has received

    private var box: JList<Double> = JList<Double>(repeating: 0.0, count: 6 * 64)   // (x, y, z, x2, y2, z2)
    private var nbox: Int = 0
    private var bSlab0: JList<Int> = JList<Int>(repeating: 0, count: 64)          // first slab of each box
    private var bWeight: JList<Double> = JList<Double>(repeating: 0.0, count: 64)
    private var bCap: JList<Double> = JList<Double>(repeating: 0.0, count: 64)      // kg it may carry
    private var bTiers: JList<Double> = JList<Double>(repeating: 0.0, count: 64)    // how many more tiers may go on top of it
    private var bLoad: JList<Double> = JList<Double>(repeating: 0.0, count: 64)     // kg resting on it now
    private var bSupIdx: JList<JList<Int>?> = JList<JList<Int>?>(repeating: nil, count: 64)     // what it rests on: index ...
    private var bSupShare: JList<JList<Double>?> = JList<JList<Double>?>(repeating: nil, count: 64)   // ... and share of its weight
    private var bStop: JList<Double> = JList<Double>(repeating: 0.0, count: 64)
    private var bMinstop: JList<Double> = JList<Double>(repeating: 0.0, count: 64)  // earliest stop of it and everything underneath
    let placed: JList<Placement> = JList<Placement>()
    // ---- stacking, segregation and zone rules
    let opts: PackOptions
    // PORT: the places of a new `String[]` are null in Java until a box is entered; here they are
    // empty texts. A place is always written (in `fix` or `commit`) before it is read.
    private var bCat: JList<String> = JList<String>(repeating: "", count: 64)      // category of each box
    private var bItem: JList<String> = JList<String>(repeating: "", count: 64)     // item id of each box
    private var bSame: JList<Bool> = JList<Bool>(repeating: false, count: 64)   // stacked with its own kind only
    private var bCeil: JList<Double> = JList<Double>(repeating: 0.0, count: 64)     // highest point anything resting on it may reach
    let cats: JSet<String> = JSet<String>()    // categories on the trailer
    private let catBoxes: JMap<String, JList<Int>> = JMap<String, JList<Int>>()
    private let catCount: JMap<String, Int> = JMap<String, Int>()
    private let matrix: Bool
    private let stackOk: JMap<PackOptions.StackKey, Bool> = JMap<PackOptions.StackKey, Bool>()

    // Free corners, kept sorted: (x, z, y, id) = front first, then low, then left.
    private var ptX: JList<Double> = JList<Double>(repeating: 0.0, count: 256)
    private var ptZ: JList<Double> = JList<Double>(repeating: 0.0, count: 256)
    private var ptY: JList<Double> = JList<Double>(repeating: 0.0, count: 256)
    private var ptId: JList<Int> = JList<Int>(repeating: 0, count: 256)
    private var npts: Int = 0
    private let ptSeen: JSet<Corner> = JSet<Corner>()
    private var nextPid: Int = 1

    var weight: Double = 0.0
    var version: Int = 0                         // counts placements
    private let sigIds: JMap<PackPassSigKey, Int> = JMap<PackPassSigKey, Int>()
    private let dead: JList<JBitSet?> = JList<JBitSet?>()     // corners an item shape can never use
    private var failVersion: JList<Int> = JList<Int>(repeating: 0, count: 16)                 // shape failed everywhere at this version
    var minStopPlaced: Double = INF
    var reason: String = "space"
    private var stand: Double = 0.0
    private var apartX: Double = 0.0

    // what the last accepted test found: what the unit rests on, contact area, support share, reach
    private var evalIdx: JList<Int> = JList<Int>(repeating: 0, count: 16)
    private var evalArea: JList<Double> = JList<Double>(repeating: 0.0, count: 16)
    private var evalN: Int = 0
    private var evalAreaSum: Double = 0.0
    private var evalRatio: Double = 1.0
    private var evalReach: Double = 0.0
    private var sup: JList<Int> = JList<Int>(repeating: 0, count: 16)

    // weight a unit adds to everything below it
    private var deltaSet: Bool = false
    private var deltaIdx: JList<Int> = JList<Int>(repeating: 0, count: 16)
    private var deltaN: Int = 0
    private var deltaVal: JList<Double> = JList<Double>(repeating: 0.0, count: 64)
    private var deltaMark: JList<Int> = JList<Int>(repeating: 0, count: 64)
    private var deltaRound: Int = 0
    private var heapKey: JList<Double> = JList<Double>(repeating: 0.0, count: 16)
    private var heapBox: JList<Int> = JList<Int>(repeating: 0, count: 16)
    private var heapN: Int = 0

    // ---- structures built into the trailer. Solid ones are boxes like freight (they come
    // first, so box index = placement index + nfix); areas to keep clear are only tested.
    private var bDeck: JList<Bool> = JList<Bool>(repeating: false, count: 64)   // the top of the box is a floor
    var nfix: Int = 0
    var anyDeck: Bool = false
    private let keepClear: JList<Double>

    // ------------------------------------------------------------------ placing
    /** After `placeAt` found no place: is the corner finished for that item shape for good? */
    private var placePermanent: Bool = false

    init(_ truck: Truck, _ opts: PackOptions, _ slab: Double, _ heightCap: Double?, _ limits: Bool,
         _ v1Points: Bool) throws {
        self.truck = truck
        self.v1Points = v1Points
        let L: Double = truck.length
        self.L = L
        self.W = truck.width
        let H: Double = truck.height
        self.H = H
        if heightCap != nil && heightCap! != 0.0 {
            self.capH = heightCap! < H ? heightCap! : H
        } else {
            self.capH = H
        }
        self.maxWeight = truck.maxWeight
        let hasFloorLimit: Bool = truck.floorLoadLimit != nil
        self.hasFloorLimit = hasFloorLimit
        self.floorLimit = hasFloorLimit ? truck.floorLoadLimit! : 0.0
        self.minSupport = opts.minSupport
        self.centered = opts.requireCenteredSupport
        self.access = opts.enforceAccess
        let hasReach: Bool = opts.enforceAccess && opts.reachLimit != nil
        self.hasReach = hasReach
        self.reach = hasReach ? opts.reachLimit! : 0.0
        self.walk = opts.walkWidth
        let hasGuard: Bool = opts.weightGuardRatio != nil
        self.hasGuard = hasGuard
        self.`guard` = hasGuard ? opts.weightGuardRatio! : 0.0
        let stopOrder: Bool = try opts.stopOrder()
        self.stopRule = stopOrder && opts.enforceAccess
        self.limits = limits || hasFloorLimit

        self.S = slab
        let n = jInt(L / slab) + 2
        let slabs = JList<Slab>()
        let floor = JList<Slab>()
        for _ in 0..<n {
            slabs.add(Slab())
            floor.add(Slab())
        }
        self.slabs = slabs
        self.floor = floor
        self.slabVer = JList<Int>(repeating: 0, count: n)

        self.opts = opts
        self.matrix = !opts.stackMatrix.isEmpty()

        // PORT: in the Java the areas to keep clear are gathered after the corners of the zones
        // are entered. Swift wants every field set before a method of the object is called
        // (`insertPoint` below), so they are gathered here; the two do not depend on each other.
        let clear = JList<Obstacle>()
        for o in truck.obstacles {
            if !o.solid {
                clear.add(o)
            }
        }
        let keepClear = JList<Double>(repeating: 0.0, count: clear.size() * 6)
        for k in 0..<clear.size() {
            let o = clear.get(k)
            keepClear[k * 6] = o.x
            keepClear[k * 6 + 1] = o.y
            keepClear[k * 6 + 2] = o.z
            keepClear[k * 6 + 3] = o.x2()
            keepClear[k * 6 + 4] = o.y2()
            keepClear[k * 6 + 5] = o.z2()
        }
        self.keepClear = keepClear

        ptX[0] = 0.0
        ptZ[0] = 0.0
        ptY[0] = 0.0
        ptId[0] = 0
        npts = 1
        ptSeen.add(Corner(0.0, 0.0, 0.0))
        // every loading zone starts with a corner of its own on the floor
        let spans = JList<PackOptions.Span>(opts.zones.values())
        spans.sort { (a: PackOptions.Span, b: PackOptions.Span) -> Int in
            let c = Models.cmp(a.from, b.from)
            return c != 0 ? c : Models.cmp(a.to, b.to)
        }
        for span in spans {
            let start: Double = span.from
            let key = Corner(Py.round(start, 4) + 0.0, 0.0, 0.0)
            if 0 < start && start < L - EPS && !ptSeen.contains(key) {
                ptSeen.add(key)
                insertPoint(start, 0.0, 0.0, nextPid)
                nextPid += 1
            }
        }

        for o in truck.obstacles {
            if o.solid {
                fix(o)
            }
        }
    }

    private func growBoxes() {
        if nbox < bSlab0.length {
            return
        }
        let n = nbox * 2
        box = box.copyOf(n * 6, 0.0)
        bSlab0 = bSlab0.copyOf(n, 0)
        bWeight = bWeight.copyOf(n, 0.0)
        bCap = bCap.copyOf(n, 0.0)
        bTiers = bTiers.copyOf(n, 0.0)
        bLoad = bLoad.copyOf(n, 0.0)
        bSupIdx = bSupIdx.copyOf(n, nil)
        bSupShare = bSupShare.copyOf(n, nil)
        bStop = bStop.copyOf(n, 0.0)
        bMinstop = bMinstop.copyOf(n, 0.0)
        bCat = bCat.copyOf(n, "")
        bItem = bItem.copyOf(n, "")
        bSame = bSame.copyOf(n, false)
        bCeil = bCeil.copyOf(n, 0.0)
        bDeck = bDeck.copyOf(n, false)
        deltaVal = deltaVal.copyOf(n, 0.0)
        deltaMark = deltaMark.copyOf(n, 0)
    }

    /** Enter a built-in structure as a box that is never moved, weighed or unloaded. */
    private func fix(_ o: Obstacle) {
        growBoxes()
        let i = nbox
        let x: Double = o.x
        let y: Double = o.y
        let z: Double = o.z
        let x2: Double = o.x2()
        let y2: Double = o.y2()
        let z2: Double = o.z2()
        let k0 = jInt(x / S)
        let k1 = Swift.min(jInt((x2 - EPS) / S), slabs.length - 1)
        let raised: Bool = o.deck && o.bears
        for k in stride(from: k0, through: k1, by: 1) {
            let at = k < 0 ? k + slabs.length : k
            slabs[at].add(x, y, z, x2, y2, z2, i)
            slabVer[at] += 1
            if z <= EPS && !raised {
                floor[at].add(x, y, z, x2, y2, z2, i)    // a raised floor can be stood on: it is not in the loader's way
            }
        }
        if k1 > maxSlab {
            maxSlab = k1
        }
        let o6 = i * 6
        box[o6] = x
        box[o6 + 1] = y
        box[o6 + 2] = z
        box[o6 + 3] = x2
        box[o6 + 4] = y2
        box[o6 + 5] = z2
        bSlab0[i] = k0
        bWeight[i] = 0.0
        bCap[i] = o.bears ? (o.maxLoad == nil ? INF : o.maxLoad!) : 0.0
        bTiers[i] = INF
        bLoad[i] = 0.0
        bSupIdx[i] = nil
        bSupShare[i] = nil
        bStop[i] = INF
        bMinstop[i] = INF
        bCat[i] = ""
        bItem[i] = ""
        bSame[i] = false
        bCeil[i] = INF
        bDeck[i] = raised
        nbox += 1
        nfix += 1
        if raised {
            anyDeck = true
        }
        if o.bears && o.maxLoad != nil {
            limits = true
        }
        updatePoints(x, y, z, x2, y2, z2, o.bears)
    }

    // ------------------------------------------------------------------ testing a position
    func check(_ x: Double, _ y: Double, _ z: Double, _ l: Double, _ w: Double, _ h: Double,
               _ ctx: PackerCtx) throws -> Int {
        let x2: Double = x + l
        let y2: Double = y + w
        let z2: Double = z + h
        if x2 > L + EPS || y2 > W + EPS || z2 > capH + EPS {
            return PackPass.PERM
        }
        if ctx.hasZone && (x < ctx.zone0 - EPS || x2 > ctx.zone1 + EPS) {
            return PackPass.PERM
        }
        if ctx.hasHmax && z2 > ctx.hmax + EPS {
            return PackPass.PERM
        }
        if ctx.placement != PackerCtx.ANYWHERE {
            // floor-only freight is not stacked; upper-layer freight is not set on the floor.
            // Above the floor it depends on whether the spot is a raised floor: decided below.
            if z <= EPS {
                if ctx.placement == PackerCtx.TOP {
                    return PackPass.PERM
                }
            } else if !anyDeck && ctx.placement == PackerCtx.FLOOR {
                return PackPass.PERM
            }
        }
        let kc6 = keepClear
        for o in stride(from: 0, to: kc6.length, by: 6) {
            if kc6[o] < x2 - EPS && kc6[o + 3] > x + EPS {
                if kc6[o + 1] < y2 - EPS && kc6[o + 4] > y + EPS {
                    if kc6[o + 2] < z2 - EPS && kc6[o + 5] > z + EPS {
                        return PackPass.PERM        // reaches into an area that must stay clear
                    }
                }
            }
        }
        let xe: Double = x + EPS
        let ye: Double = y + EPS
        let ze: Double = z + EPS
        let x2e: Double = x2 - EPS
        let y2e: Double = y2 - EPS
        let z2e: Double = z2 - EPS
        let k0 = jInt(x / S)
        let k1 = jInt(x2e / S)
        let last = maxSlab
        let kc = k1 < last ? k1 : last
        let access: Bool = self.access
        let slabs = self.slabs
        let stacked: Bool = z > EPS
        var nsup = 0
        // PORT: in the loops over a slab, `d` is the Swift array inside the slab's list (what the
        // list hands out for a loop): the same numbers, read without going through the list each
        // time. Nothing is written to a slab while a position is tested.
        if stacked {
            let slab0 = bSlab0
            let zlo: Double = z - EPS
            for k in stride(from: k0, through: kc, by: 1) {
                let s = slabs[k]
                let d: [Double] = s.d.a
                let n6 = s.n * 6
                for o in stride(from: 0, to: n6, by: 6) {
                    if d[o + 1] < y2e && d[o + 4] > ye && d[o + 2] < z2e {
                        let bz2: Double = d[o + 5]
                        if bz2 > ze {
                            // shares height with the item: in the way, or between it and the doors
                            if d[o + 3] > xe && (access || d[o] < x2e) {
                                return PackPass.PERM
                            }
                        } else if bz2 > zlo && d[o] < x2e && d[o + 3] > xe {
                            // its top is at the item's base: it helps to hold the item up
                            let bi = s.idx[o / 6]
                            let s0 = slab0[bi]
                            if (s0 > k0 ? s0 : k0) == k {
                                if nsup == sup.length {
                                    sup = sup.copyOf(nsup * 2, 0)
                                }
                                sup[nsup] = bi
                                nsup += 1
                            }
                        }
                    }
                }
            }
        } else {
            for k in stride(from: k0, through: kc, by: 1) {
                let s = slabs[k]
                let d: [Double] = s.d.a
                let n6 = s.n * 6
                for o in stride(from: 0, to: n6, by: 6) {
                    if d[o + 1] < y2e && d[o + 4] > ye && d[o + 2] < z2e {
                        if d[o + 3] > xe && (access || d[o] < x2e) {
                            return PackPass.PERM
                        }
                    }
                }
            }
        }
        if access {
            // nothing loaded earlier may stand between the item and the doors
            for k in stride(from: kc + 1, through: last, by: 1) {
                let s = slabs[k]
                let d: [Double] = s.d.a
                let n6 = s.n * 6
                for o in stride(from: 0, to: n6, by: 6) {
                    if d[o + 1] < y2e && d[o + 4] > ye && d[o + 2] < z2e && d[o + 5] > ze {
                        return PackPass.PERM
                    }
                }
            }
        }

        var nparts = 0
        var area: Double = 0.0
        var ratio: Double = 1.0
        deltaSet = false
        let wt: Double = ctx.weight
        if stacked {
            if nsup == 0 {
                return PackPass.FIX
            }
            let box = self.box
            let caps = bCap
            let tiers = bTiers
            let bw = bWeight
            let ceil = bCeil
            let same = bSame
            let ids = bItem
            let itemId: String = ctx.item.itemId
            let nfix = self.nfix
            var sx1: Double = INF
            var sy1: Double = INF
            var sx2: Double = -INF
            var sy2: Double = -INF
            if evalIdx.length < nsup {
                evalIdx = JList<Int>(repeating: 0, count: nsup * 2)
                evalArea = JList<Double>(repeating: 0.0, count: nsup * 2)
            }
            for q in 0..<nsup {
                let bi = sup[q]
                let o = bi * 6
                let bx: Double = box[o]
                let by: Double = box[o + 1]
                let bx2: Double = box[o + 3]
                let by2: Double = box[o + 4]
                let ox1: Double = bx > x ? bx : x
                let ox2: Double = bx2 < x2 ? bx2 : x2
                let oy1: Double = by > y ? by : y
                let oy2: Double = by2 < y2 ? by2 : y2
                let a: Double = (ox2 - ox1) * (oy2 - oy1)
                if a <= 0 {
                    continue
                }
                if caps[bi] <= 0 || tiers[bi] < 1 {
                    return PackPass.PERM            // nothing may be put on it
                }
                if z2 > ceil[bi] + EPS {
                    return PackPass.PERM            // the stack would rise above what the freight below allows
                }
                if bi >= nfix && (ctx.same || same[bi]) && ids[bi] != itemId {
                    return PackPass.PERM            // stacked with its own kind only
                }
                if matrix && bi >= nfix {
                    let may: Bool = try mayStack(bCat[bi], ctx.category)
                    if !may {
                        return PackPass.PERM        // this category may not rest on that one
                    }
                }
                if hasGuard && wt > 0 && bw[bi] > 0 {
                    if wt > self.guard * bw[bi] + EPS {
                        return PackPass.PERM        // too heavy for what it would stand on
                    }
                }
                area += a
                evalIdx[nparts] = bi
                evalArea[nparts] = a
                nparts += 1
                if ox1 < sx1 {
                    sx1 = ox1
                }
                if ox2 > sx2 {
                    sx2 = ox2
                }
                if oy1 < sy1 {
                    sy1 = oy1
                }
                if oy2 > sy2 {
                    sy2 = oy2
                }
            }
            let base: Double = l * w
            if area < ctx.minSupport * base - EPS {
                return PackPass.FIX
            }
            if anyDeck && ctx.placement != PackerCtx.ANYWHERE {
                let deck = bDeck
                var grounded = true
                for q in 0..<nparts {
                    if !deck[evalIdx[q]] {
                        grounded = false
                        break
                    }
                }
                if grounded != (ctx.placement == PackerCtx.FLOOR) {
                    return PackPass.PERM        // floor-only freight stands on a floor, upper-layer freight on freight
                }
            }
            if centered {
                let cx: Double = x + l / 2
                let cy: Double = y + w / 2
                let offX: Bool = cx < sx1 + 0.1 * l - EPS || cx > sx2 - 0.1 * l + EPS
                if offX {
                    return PackPass.FIX
                }
                let offY: Bool = cy < sy1 + 0.1 * w - EPS || cy > sy2 - 0.1 * w + EPS
                if offY {
                    return PackPass.FIX
                }
            }
            if stopRule {
                let ms = bMinstop
                let stop: Double = ctx.stop
                for q in 0..<nparts {
                    if ms[evalIdx[q]] < stop {
                        return PackPass.PERM        // would sit on freight that comes off first
                    }
                }
            }
            if limits && wt > 0 && !bearingOk(nparts, area, wt) {
                return PackPass.FIX
            }
            ratio = area < base ? area / base : 1.0
        } else if hasFloorLimit && wt > 0 {
            if wt / (l * w / 1e4) > floorLimit + EPS {
                return PackPass.PERM
            }
        }

        if ctx.distCats.length > 0 {
            // clear space to freight it must be kept apart from, along the trailer or across it
            let box = self.box
            var clear: Double = -1.0
            for c in 0..<ctx.distCats.length {
                let dd: Double = ctx.distGap[c]
                let found: JList<Int>? = catBoxes.get(ctx.distCats[c])
                if found == nil {
                    continue
                }
                let list: JList<Int> = found!
                let count: Int = catCount.get(ctx.distCats[c])!
                for q in 0..<count {
                    let o = list[q] * 6
                    let bx: Double = box[o]
                    let by: Double = box[o + 1]
                    let bx2: Double = box[o + 3]
                    let by2: Double = box[o + 4]
                    let gx: Double = bx > x2 ? bx - x2 : x - bx2
                    let gy: Double = by > y2 ? by - y2 : y - by2
                    if gx < dd - EPS && gy < dd - EPS && bx2 + dd > clear {
                        clear = bx2 + dd
                    }
                }
            }
            if clear >= 0 {
                apartX = clear       // the nearest spot toward the doors that keeps the distance
                return PackPass.APART
            }
        }

        if stopRule && minStopPlaced < ctx.stop {
            // With a clear path, everything sharing this cross-section stands behind the item.
            // Freight for an earlier stop there would be boxed in by it.
            let st = bStop
            let stop: Double = ctx.stop
            let box = self.box
            for i in stride(from: nbox - 1, through: 0, by: -1) {
                if st[i] < stop {
                    let o = i * 6
                    if box[o + 1] < y2e && box[o + 4] > ye && box[o + 2] < z2e && box[o + 5] > ze {
                        return PackPass.PERM
                    }
                }
            }
        }

        var stand: Double = x2
        if hasReach {
            // The loader stands on clear floor in front of the spot, in a lane at least
            // `walk` wide. Floor freight in that lane pushes the standing place toward the doors.
            var laneW: Double = w > walk ? w : walk
            if laneW > W {
                laneW = W
            }
            var laneY: Double = y + w / 2 - laneW / 2
            if laneY < 0 {
                laneY = 0.0
            } else if laneY > W - laneW {
                laneY = W - laneW
            }
            let ly1: Double = laneY + EPS
            let ly2: Double = laneY + laneW - EPS
            let floor = self.floor
            for k in stride(from: k1, through: last, by: 1) {
                let s = floor[k]
                let d: [Double] = s.d.a
                let n6 = s.n * 6
                for o in stride(from: 0, to: n6, by: 6) {
                    if d[o + 1] < ly2 && d[o + 4] > ly1 && d[o + 3] > stand {
                        stand = d[o + 3]
                    }
                }
            }
            if stand - x2 > reach + EPS {
                self.stand = stand
                return PackPass.REACH
            }
        }

        evalN = nparts
        evalAreaSum = area
        evalRatio = ratio
        evalReach = stand - x2
        return PackPass.OK
    }

    private func mayStack(_ lower: String, _ upper: String) throws -> Bool {
        let key = PackOptions.StackKey(lower, upper)
        var ok: Bool? = stackOk.get(key)
        if ok == nil {
            ok = try opts.mayStack(lower, upper)
            stackOk.put(key, ok!)
        }
        return ok!
    }

    /** Is freight on the trailer that this line may not travel with? */
    func keptApart(_ ctx: PackerCtx) -> Bool {
        if ctx.apart.isEmpty() {
            return false
        }
        for c in ctx.apart {
            if cats.contains(c) {
                return true
            }
        }
        return false
    }

    /**
     * Put a unit where it already stands (freight that is on the trailer, or a plan that is being
     * added to). Nothing is checked: the position is a fact. What it rests on and the weight it
     * adds to the freight below are worked out, so that the rules hold for everything placed
     * afterwards.
     */
    func preload(_ ctx: PackerCtx, _ unit: Int, _ x: Double, _ y: Double, _ z: Double, _ l: Double, _ w: Double,
                 _ h: Double) -> Placement {
        let x2: Double = x + l
        let y2: Double = y + w
        var nparts = 0
        var area: Double = 0.0
        if z > EPS {
            let k0 = jInt(x / S)
            let k1 = Swift.min(jInt((x2 - EPS) / S), maxSlab)
            for k in stride(from: k0, through: k1, by: 1) {
                let s = slabs[k]
                for e in 0..<s.n {
                    let o = e * 6
                    let bi = s.idx[e]
                    let bx: Double = s.d[o]
                    let by: Double = s.d[o + 1]
                    let bx2: Double = s.d[o + 3]
                    let by2: Double = s.d[o + 4]
                    let bz2: Double = s.d[o + 5]
                    var seen = false
                    for q in 0..<nparts {
                        if evalIdx[q] == bi {
                            seen = true
                            break
                        }
                    }
                    if seen || abs(bz2 - z) > 1e-4 {
                        continue
                    }
                    let ax: Double = (x2 < bx2 ? x2 : bx2) - (x > bx ? x : bx)
                    let ay: Double = (y2 < by2 ? y2 : by2) - (y > by ? y : by)
                    let a: Double = ax * ay
                    let overX: Bool = bx < x2 - EPS && bx2 > x + EPS
                    let overY: Bool = by < y2 - EPS && by2 > y + EPS
                    if overX && overY && a > 0 {
                        if nparts == evalIdx.length {
                            evalIdx = evalIdx.copyOf(nparts * 2, 0)
                            evalArea = evalArea.copyOf(nparts * 2, 0.0)
                        }
                        evalIdx[nparts] = bi
                        evalArea[nparts] = a
                        nparts += 1
                        area += a
                    }
                }
            }
        }
        deltaSet = false
        if nparts > 0 && ctx.weight > 0 {
            spread(nparts, area, ctx.weight)
        }
        let base: Double = l * w
        evalN = nparts
        evalAreaSum = area
        if nparts > 0 && base != 0.0 {
            let r: Double = area / base
            evalRatio = r < 1.0 ? r : 1.0
        } else {
            evalRatio = 1.0
        }
        evalReach = 0.0
        return commit(ctx, unit, x, y, z, l, w, h)
    }

    // ---- a small heap of boxes, highest first (ties: the box entered first)
    private func heapPush(_ key: Double, _ bi: Int) {
        if heapN == heapKey.length {
            heapKey = heapKey.copyOf(heapN * 2, 0.0)
            heapBox = heapBox.copyOf(heapN * 2, 0)
        }
        var i = heapN
        heapN += 1
        while i > 0 {
            let parent = (i - 1) >> 1
            if heapKey[parent] < key || (heapKey[parent] == key && heapBox[parent] < bi) {
                break
            }
            heapKey[i] = heapKey[parent]
            heapBox[i] = heapBox[parent]
            i = parent
        }
        heapKey[i] = key
        heapBox[i] = bi
    }

    private func heapPop() -> Int {
        let top = heapBox[0]
        heapN -= 1
        if heapN > 0 {
            let key: Double = heapKey[heapN]
            let bi = heapBox[heapN]
            var i = 0
            while true {
                var child = 2 * i + 1
                if child >= heapN {
                    break
                }
                let right = child + 1
                if right < heapN {
                    let rightFirst: Bool = heapKey[right] < heapKey[child]
                            || (heapKey[right] == heapKey[child] && heapBox[right] < heapBox[child])
                    if rightFirst {
                        child = right
                    }
                }
                if key < heapKey[child] || (key == heapKey[child] && bi < heapBox[child]) {
                    break
                }
                heapKey[i] = heapKey[child]
                heapBox[i] = heapBox[child]
                i = child
            }
            heapKey[i] = key
            heapBox[i] = bi
        }
        return top
    }

    private func deltaStart() {
        deltaRound += 1
        deltaN = 0
        heapN = 0
    }

    /** Adds to the weight a box receives; a box met for the first time is queued. */
    private func deltaAdd(_ j: Int, _ v: Double) {
        if deltaMark[j] == deltaRound {
            deltaVal[j] += v
        } else {
            deltaMark[j] = deltaRound
            deltaVal[j] = v
            if deltaN == deltaIdx.length {
                deltaIdx = deltaIdx.copyOf(deltaN * 2, 0)
            }
            deltaIdx[deltaN] = j
            deltaN += 1
            heapPush(-box[j * 6 + 2], j)
        }
    }

    /** Work out the weight a unit adds to everything below it (no limits applied). */
    private func spread(_ nparts: Int, _ area: Double, _ wt: Double) {
        deltaStart()
        for q in 0..<nparts {
            let bi = evalIdx[q]
            // a box listed once: its share by contact area
            deltaMark[bi] = deltaRound
            deltaVal[bi] = wt * evalArea[q] / area
            if deltaN == deltaIdx.length {
                deltaIdx = deltaIdx.copyOf(deltaN * 2, 0)
            }
            deltaIdx[deltaN] = bi
            deltaN += 1
            heapPush(-box[bi * 6 + 2], bi)
        }
        while heapN > 0 {
            let i = heapPop()
            let found: JList<Int>? = bSupIdx[i]
            if found != nil {
                let below: JList<Int> = found!
                let share: JList<Double> = bSupShare[i]!
                for q in 0..<below.length {
                    deltaAdd(below[q], deltaVal[i] * share[q])
                }
            }
        }
        deltaSet = true
    }

    /**
     * Would the freight underneath (and the floor) carry `wt` more kilograms?
     *
     * The weight is shared between the items below in proportion to the contact area, and
     * passed on down the stack the same way.
     */
    private func bearingOk(_ nparts: Int, _ area: Double, _ wt: Double) -> Bool {
        deltaStart()
        let box = self.box
        for q in 0..<nparts {
            let bi = evalIdx[q]
            deltaMark[bi] = deltaRound
            deltaVal[bi] = wt * evalArea[q] / area
            if deltaN == deltaIdx.length {
                deltaIdx = deltaIdx.copyOf(deltaN * 2, 0)
            }
            deltaIdx[deltaN] = bi
            deltaN += 1
            heapPush(-box[bi * 6 + 2], bi)
        }
        let caps = bCap
        let load = bLoad
        while heapN > 0 {
            let i = heapPop()
            let d: Double = deltaVal[i]
            if load[i] + d > caps[i] + EPS {
                return false
            }
            let found: JList<Int>? = bSupIdx[i]
            if found != nil {
                let below: JList<Int> = found!
                let share: JList<Double> = bSupShare[i]!
                for q in 0..<below.length {
                    deltaAdd(below[q], d * share[q])
                }
            } else if hasFloorLimit {
                let o = i * 6
                let m2: Double = (box[o + 3] - box[o]) * (box[o + 4] - box[o + 1]) / 1e4
                if (bWeight[i] + load[i] + d) / m2 > floorLimit + EPS {
                    return false
                }
            }
        }
        deltaSet = true
        return true
    }

    /**
     * Try every orientation of an item at one corner.
     *
     * Returns the placement if one worked; otherwise null, and `placePermanent` tells
     * whether the corner is finished for this item shape for good.
     */
    private func placeAt(_ ctx: PackerCtx, _ unit: Int, _ px: Double, _ py: Double, _ pz: Double) throws -> Placement? {
        var permanent = true
        let orients: JList<JList<Double>> = try ctx.orientsAt(W - py)
        for d in orients {
            let l: Double = d[0]
            let w: Double = d[1]
            let h: Double = d[2]
            var r: Int = try check(px, py, pz, l, w, h, ctx)
            if r == PackPass.OK {
                placePermanent = false
                return commit(ctx, unit, px, py, pz, l, w, h)
            }
            if r == PackPass.REACH {
                // Too deep to reach: try the same spot as far in as the loader can reach.
                r = PackPass.PERM
                let ax: Double = stand - reach - l
                if ax > px + EPS {
                    r = try check(ax, py, pz, l, w, h, ctx)
                    if r == PackPass.OK {
                        placePermanent = false
                        return commit(ctx, unit, ax, py, pz, l, w, h)
                    }
                    if r == PackPass.REACH {
                        r = PackPass.PERM
                    }
                }
            } else if r == PackPass.APART {
                // Too close to freight it must be kept away from: the same spot, moved toward
                // the doors by just enough.
                r = PackPass.PERM
                let ax: Double = apartX
                if ax > px + EPS && ax + l <= L + EPS {
                    r = try check(ax, py, pz, l, w, h, ctx)
                    if r == PackPass.OK {
                        placePermanent = false
                        return commit(ctx, unit, ax, py, pz, l, w, h)
                    }
                    if r == PackPass.REACH || r == PackPass.APART {
                        r = PackPass.PERM
                    }
                }
            }
            if r == PackPass.FIX {
                permanent = false
            }
        }
        placePermanent = permanent
        return nil
    }

    /** The number of a line's shape in this pass: lines with equal signatures share it. */
    private func sigId(_ ctx: PackerCtx) -> Int {
        if ctx.sigOwner !== self {
            let key = PackPassSigKey(ctx.sig)
            var id: Int? = sigIds.get(key)
            if id == nil {
                id = sigIds.size()
                sigIds.put(key, id!)
                dead.add(nil)
                if id! >= failVersion.length {
                    failVersion = failVersion.copyOf(id! * 2, 0)
                }
                failVersion[id!] = -1
            }
            ctx.sigOwner = self
            ctx.sigId = id!
        }
        return ctx.sigId
    }

    /** Item-driven step: put one unit into the first corner it fits. */
    func tryPlace(_ ctx: PackerCtx, _ unit: Int) throws -> Placement? {
        if ctx.problem != nil {
            reason = ctx.problem!
            return nil
        }
        if weight + ctx.weight > maxWeight + EPS {
            reason = "payload"
            return nil
        }
        if keptApart(ctx) {
            reason = "segregation"
            return nil
        }
        reason = "space"
        let sig = sigId(ctx)
        if failVersion[sig] == version {
            return nil                    // nothing has changed since this shape last failed
        }
        var dead: JBitSet? = self.dead.get(sig)
        if dead == nil {
            dead = JBitSet()
            self.dead.set(sig, dead)
        }
        // Fill from the front wall toward the doors, floor first, left to right.
        // PORT: the count of corners is read anew at every step, as the Java's `i < npts` is.
        var i = 0
        while i < npts {
            let pid = ptId[i]
            if dead!.get(pid) {
                i += 1
                continue
            }
            let pl: Placement? = try placeAt(ctx, unit, ptX[i], ptY[i], ptZ[i])
            if pl != nil {
                return pl
            }
            if placePermanent {
                dead!.set(pid)
            }
            i += 1
        }
        failVersion[sig] = version
        return nil
    }

    /**
     * Point-driven fill: corner by corner from the front wall, first item that fits.
     *
     * `order` lists the item lines in order of preference; `remaining` holds the
     * units still to load per line and is counted down. A gap gets whatever fits into it before
     * the load moves on toward the doors, so little space is walled in.
     */
    func fillPoints(_ order: JList<PackerCtx>, _ remaining: JList<Int>, _ firstUnit: JList<Int>) throws {
        var active = JList<PackerCtx>()
        for c in order {
            if remaining[c.line] > 0 && c.problem == nil {
                active.add(c)
            }
        }
        let finished = JBitSet()             // corners nothing in this group can ever use
        let memo = Memo()                     // (corner, shape) -> surroundings when it last failed
        let S: Double = self.S
        let ver = slabVer
        let nslab = ver.length
        let maxWeight: Double = self.maxWeight
        let limited: Bool = maxWeight < INF
        while !active.isEmpty() {
            // weight still to come from more important freight: its payload is not for fillers
            if limited {
                let levels = JList<Int>()
                for c in active {
                    if !levels.contains(c.item.priority) {
                        levels.add(c.item.priority)
                    }
                }
                levels.sort { (a: Int, b: Int) -> Int in jCompare(b, a) }
                var ahead: Double = 0.0
                for lv in levels {
                    let coming = Models.Sum()
                    for c in active {
                        if c.item.priority == lv {
                            c.reserve = ahead
                            coming.add(c.weight * Double(remaining[c.line]))
                        }
                    }
                    ahead += coming.value()
                }
            }
            var placedCtx: PackerCtx? = nil
            var i = 0
            while i < npts {
                let pid = ptId[i]
                if finished.get(pid) {
                    i += 1
                    continue
                }
                let px: Double = ptX[i]
                let py: Double = ptY[i]
                let pz: Double = ptZ[i]
                var permanent = true
                let k0 = jInt(px / S)
                for c in active {
                    if !c.apart.isEmpty() && keptApart(c) {
                        continue            // may not travel with freight that is on the trailer now
                    }
                    if limited {
                        if weight + c.weight > maxWeight + EPS {
                            continue        // can never be loaded any more (dropped below)
                        }
                        if weight + c.weight + c.reserve > maxWeight + EPS {
                            permanent = false
                            continue
                        }
                    }
                    let sig = sigId(c)
                    var dead: JBitSet? = self.dead.get(sig)
                    if dead == nil {
                        dead = JBitSet()
                        self.dead.set(sig, dead)
                    } else if dead!.get(pid) {
                        continue
                    }
                    var k1 = jInt((px + c.maxL) / S) + 1
                    if k1 > nslab {
                        k1 = nslab
                    }
                    var stamp = 0
                    for k in stride(from: k0, to: k1, by: 1) {
                        stamp += ver[k]
                    }
                    let mkey: Int = (pid << 24) | sig
                    if memo.get(mkey, -1) == stamp {
                        permanent = false
                        continue            // failed here before and nothing nearby has changed
                    }
                    var unit: Int = c.item.quantity - remaining[c.line] + 1
                    unit += firstUnit[c.line]
                    let pl: Placement? = try placeAt(c, unit, px, py, pz)
                    if pl != nil {
                        placedCtx = c
                        break
                    }
                    if placePermanent {
                        dead!.set(pid)
                    } else {
                        memo.put(mkey, stamp)
                        permanent = false
                    }
                }
                if placedCtx != nil {
                    break
                }
                if permanent {
                    finished.set(pid)
                }
                i += 1
            }
            if placedCtx == nil {
                break
            }
            let placedLine: Int = placedCtx!.line
            remaining[placedLine] -= 1
            if remaining[placedLine] <= 0 || limited {
                let still = JList<PackerCtx>()
                for c in active {
                    if remaining[c.line] > 0 && weight + c.weight <= maxWeight + EPS {
                        still.add(c)
                    }
                }
                active = still
            }
        }
    }

    private func commit(_ ctx: PackerCtx, _ unit: Int, _ x: Double, _ y: Double, _ z: Double, _ l: Double, _ w: Double,
                        _ h: Double) -> Placement {
        let nparts = evalN
        let area: Double = evalAreaSum
        growBoxes()
        let i = nbox
        let x2: Double = x + l
        let y2: Double = y + w
        let z2: Double = z + h
        let k0 = jInt(x / S)
        let k1 = jInt((x2 - EPS) / S)
        for k in stride(from: k0, through: k1, by: 1) {
            slabs[k].add(x, y, z, x2, y2, z2, i)
            slabVer[k] += 1
        }
        var grounded: Bool = z <= EPS
        if !grounded && anyDeck && nparts > 0 {
            grounded = true                      // it stands on a raised floor
            for q in 0..<nparts {
                if !bDeck[evalIdx[q]] {
                    grounded = false
                    break
                }
            }
        }
        if grounded {
            for k in stride(from: k0, through: k1, by: 1) {
                floor[k].add(x, y, z, x2, y2, z2, i)
            }
        }
        if k1 > maxSlab {
            maxSlab = k1
        }
        let o6 = i * 6
        box[o6] = x
        box[o6 + 1] = y
        box[o6 + 2] = z
        box[o6 + 3] = x2
        box[o6 + 4] = y2
        box[o6 + 5] = z2
        bSlab0[i] = k0
        bWeight[i] = ctx.weight
        // freight that carries a load only while it stands as entered carries none when turned
        let turned: Bool = ctx.uprightOnly && abs(h - ctx.item.height) > EPS
        let cap: Double = !turned ? ctx.cap : 0.0
        bCap[i] = cap
        bLoad[i] = 0.0
        bStop[i] = ctx.stop
        var tiers: Double = ctx.maxStack != 0 ? Double(ctx.maxStack - 1) : INF
        var minstop: Double = ctx.stop
        var ceiling: Double = ctx.hasHmax ? ctx.hmax : INF
        let on: JList<Int>
        if nparts > 0 {
            let supIdx = JList<Int>(repeating: 0, count: nparts)
            let supShare = JList<Double>(repeating: 0.0, count: nparts)
            var above = 0
            for q in 0..<nparts {
                let bi = evalIdx[q]
                supIdx[q] = bi
                supShare[q] = evalArea[q] / area
                if bi >= nfix {
                    above += 1
                }
            }
            bSupIdx[i] = supIdx
            bSupShare[i] = supShare
            for q in 0..<nparts {
                let bi = supIdx[q]
                let t: Double = bTiers[bi] - 1
                if t < tiers {
                    tiers = t
                }
                if bMinstop[bi] < minstop {
                    minstop = bMinstop[bi]
                }
                if bCeil[bi] < ceiling {
                    ceiling = bCeil[bi]
                }
            }
            on = JList<Int>(repeating: 0, count: above)
            var a = 0
            for q in 0..<nparts {
                if supIdx[q] >= nfix {
                    on[a] = supIdx[q] + 1 - nfix
                    a += 1
                }
            }
        } else {
            bSupIdx[i] = nil
            bSupShare[i] = nil
            on = JList<Int>(repeating: 0, count: 0)
        }
        bTiers[i] = tiers
        bMinstop[i] = minstop
        bCeil[i] = ceiling
        bCat[i] = ctx.category
        bItem[i] = ctx.item.itemId
        bSame[i] = ctx.same
        bDeck[i] = false
        nbox += 1
        if !ctx.category.isEmpty {
            cats.add(ctx.category)
            var list: JList<Int>? = catBoxes.get(ctx.category)
            let count: Int = list == nil ? 0 : catCount.get(ctx.category)!
            if list == nil {
                list = JList<Int>(repeating: 0, count: 8)
                catBoxes.put(ctx.category, list!)
            } else if count == list!.length {
                list = list!.copyOf(count * 2, 0)
                catBoxes.put(ctx.category, list!)
            }
            list![count] = i
            catCount.put(ctx.category, count + 1)
        }
        if deltaSet && deltaN > 0 {
            let load = bLoad
            for q in 0..<deltaN {
                let j = deltaIdx[q]
                load[j] += deltaVal[j]
            }
        }
        deltaSet = false
        weight += ctx.weight
        version += 1
        if ctx.stop < minStopPlaced {
            minStopPlaced = ctx.stop
        }
        let pl = Placement(placed.size() + 1, ctx.item, unit, x, y, z, l, w, h)
        pl.line = ctx.line
        pl.support = evalRatio
        pl.on = on
        pl.access = access ? "clear" : "unchecked"
        pl.reach = hasReach ? evalReach : 0.0
        placed.add(pl)
        updatePoints(x, y, z, x2, y2, z2, cap > 0 && tiers >= 1 && z2 < ceiling - EPS)
        return pl
    }

    // ------------------------------------------------------------------ free corners
    /** Index of the first corner whose distance from the front wall is at least `v`. */
    private func firstAt(_ v: Double) -> Int {
        var lo = 0
        var hi = npts
        while lo < hi {
            let mid = (lo + hi) >> 1
            if ptX[mid] < v {
                lo = mid + 1
            } else {
                hi = mid
            }
        }
        return lo
    }

    /** Enters a corner at its place in the order, after any equal one. */
    private func insertPoint(_ px: Double, _ pz: Double, _ py: Double, _ pid: Int) {
        var lo = 0
        var hi = npts
        while lo < hi {
            let mid = (lo + hi) >> 1
            let before: Bool         // is the new corner before corner `mid`?
            if px != ptX[mid] {
                before = px < ptX[mid]
            } else if pz != ptZ[mid] {
                before = pz < ptZ[mid]
            } else if py != ptY[mid] {
                before = py < ptY[mid]
            } else {
                before = pid < ptId[mid]
            }
            if before {
                hi = mid
            } else {
                lo = mid + 1
            }
        }
        if npts == ptId.length {
            let n = npts * 2
            ptX = ptX.copyOf(n, 0.0)
            ptZ = ptZ.copyOf(n, 0.0)
            ptY = ptY.copyOf(n, 0.0)
            ptId = ptId.copyOf(n, 0)
        }
        let tail = npts - lo
        packPassArraycopy(ptX, lo, ptX, lo + 1, tail)
        packPassArraycopy(ptZ, lo, ptZ, lo + 1, tail)
        packPassArraycopy(ptY, lo, ptY, lo + 1, tail)
        packPassArraycopy(ptId, lo, ptId, lo + 1, tail)
        ptX[lo] = px
        ptZ[lo] = pz
        ptY[lo] = py
        ptId[lo] = pid
        npts += 1
    }

    private func updatePoints(_ x: Double, _ y: Double, _ z: Double, _ x2: Double, _ y2: Double, _ z2: Double,
                              _ topUsable: Bool) {
        // Corners swallowed by the new box. With the access rule a corner is also finished
        // as soon as the box stands between it and the doors.
        let hi = firstAt(x2 - EPS)
        let lo = access ? 0 : firstAt(x - EPS)
        if hi > lo {
            let ylo: Double = y - EPS
            let yhi: Double = y2 - EPS
            let zlo: Double = z - EPS
            let zhi: Double = z2 - EPS
            var keep = lo
            for i in lo..<hi {
                let insideY: Bool = ylo <= ptY[i] && ptY[i] < yhi
                let inside: Bool = insideY && zlo <= ptZ[i] && ptZ[i] < zhi
                if !inside {
                    if keep != i {
                        ptX[keep] = ptX[i]
                        ptZ[keep] = ptZ[i]
                        ptY[keep] = ptY[i]
                        ptId[keep] = ptId[i]
                    }
                    keep += 1
                }
            }
            if keep != hi {
                let tail = npts - hi
                packPassArraycopy(ptX, hi, ptX, keep, tail)
                packPassArraycopy(ptZ, hi, ptZ, keep, tail)
                packPassArraycopy(ptY, hi, ptY, keep, tail)
                packPassArraycopy(ptId, hi, ptId, keep, tail)
                npts -= hi - keep
            }
        }

        let fresh = JList<Double>(repeating: 0.0, count: 12)
        var nf = 0
        fresh[0] = x2
        fresh[1] = y
        fresh[2] = z
        fresh[3] = x
        fresh[4] = y2
        fresh[5] = z
        nf = 2
        if topUsable {
            fresh[6] = x
            fresh[7] = y
            fresh[8] = z2
            nf = 3
        }
        // The corner between this box's right face and whatever stands behind that spot.
        if !v1Points {
            let back: Double = self.back(x, y2, z)
            if back < x - EPS {
                fresh[nf * 3] = back
                fresh[nf * 3 + 1] = y2
                fresh[nf * 3 + 2] = z
                nf += 1
            }
        }
        let Lm: Double = L - EPS
        let Wm: Double = W - EPS
        let Hm: Double = capH - EPS
        for f in 0..<nf {
            let fx: Double = fresh[f * 3]
            let fy: Double = fresh[f * 3 + 1]
            let fz: Double = fresh[f * 3 + 2]
            // also drop each corner onto the surface below it, so freight does not float in gaps
            let dropZ: Double = drop(fx, fy, fz)
            for pass in 0..<2 {
                let pz: Double = pass == 0 ? fz : dropZ
                if fx >= Lm || fy >= Wm || pz >= Hm {
                    continue
                }
                let key = Corner.of(fx, fy, pz)
                if ptSeen.contains(key) {
                    continue
                }
                ptSeen.add(key)
                if buried(fx, fy, pz) {
                    continue
                }
                insertPoint(fx, pz, fy, nextPid)
                nextPid += 1
            }
        }
    }

    /** Drop a point onto the highest surface beneath it: the height it comes to rest at. */
    private func drop(_ x: Double, _ y: Double, _ z: Double) -> Double {
        if z <= EPS {
            return z
        }
        var top: Double = 0.0
        let k = jInt(x / S)
        if k <= maxSlab {
            let zl: Double = z + EPS
            let s = slabs[k]
            let d: [Double] = s.d.a
            let n6 = s.n * 6
            for o in stride(from: 0, to: n6, by: 6) {
                let bz2: Double = d[o + 5]
                if d[o] - EPS <= x && x < d[o + 3] - EPS {
                    if d[o + 1] - EPS <= y && y < d[o + 4] - EPS {
                        if top < bz2 && bz2 <= zl {
                            top = bz2
                        }
                    }
                }
            }
        }
        return top
    }

    /** How far toward the front wall the point can slide before it meets freight. */
    private func back(_ x: Double, _ y: Double, _ z: Double) -> Double {
        var k = jInt(x / S)
        if k > maxSlab {
            k = maxSlab
        }
        let xl: Double = x + EPS
        while k >= 0 {
            var best: Double = -1.0
            let s = slabs[k]
            let d: [Double] = s.d.a
            let n6 = s.n * 6
            for o in stride(from: 0, to: n6, by: 6) {
                let bx2: Double = d[o + 3]
                if bx2 <= xl && d[o + 1] - EPS <= y && y < d[o + 4] - EPS {
                    if d[o + 2] - EPS <= z && z < d[o + 5] - EPS {
                        if bx2 > best {
                            best = bx2
                        }
                    }
                }
            }
            if best >= 0 {
                return best
            }
            k -= 1
        }
        return 0.0
    }

    /** Is the point inside a box, or (with the access rule) walled in behind one? */
    private func buried(_ x: Double, _ y: Double, _ z: Double) -> Bool {
        let k = jInt(x / S)
        let last = maxSlab
        if !access {
            if k > last {
                return false
            }
            let s = slabs[k]
            let d: [Double] = s.d.a
            let n6 = s.n * 6
            for o in stride(from: 0, to: n6, by: 6) {
                if d[o] - EPS <= x && x < d[o + 3] - EPS {
                    if d[o + 1] - EPS <= y && y < d[o + 4] - EPS {
                        if d[o + 2] - EPS <= z && z < d[o + 5] - EPS {
                            return true
                        }
                    }
                }
            }
            return false
        }
        for kk in stride(from: k, through: last, by: 1) {
            let s = slabs[kk]
            let d: [Double] = s.d.a
            let n6 = s.n * 6
            for o in stride(from: 0, to: n6, by: 6) {
                if d[o + 1] - EPS <= y && y < d[o + 4] - EPS {
                    if d[o + 2] - EPS <= z && z < d[o + 5] - EPS {
                        if d[o + 3] - EPS > x {
                            return true
                        }
                    }
                }
            }
        }
        return false
    }
}
