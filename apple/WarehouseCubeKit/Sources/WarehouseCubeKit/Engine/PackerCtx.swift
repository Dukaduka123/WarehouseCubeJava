import Foundation

/** An item line prepared for one pass. */
final class PackerCtx: Hashable {
    static let ANYWHERE: Int = 0
    static let FLOOR: Int = 1
    static let TOP: Int = 2

    private static let EPS: Double = Models.EPS
    private static let INF: Double = Models.INF

    let item: ItemType
    let line: Int
    var orients: JList<JList<Double>>
    /**
     * Lines with the same signature can use exactly the same positions; what a line carries on
     * top does not matter here, only what decides where the line itself may stand.
     */
    // PORT: a `List<Object>` is a `PyList`. The pass keeps signatures as keys of a map
    // (`Map<List<Object>, Integer>`); a `PyList` is no key in Swift (compare two with `jEquals`).
    var sig: PyList
    let weight: Double
    let cap: Double
    /** How many units high a stack starting at this item may be; 0 = not limited. */
    let maxStack: Int
    let stop: Double
    var problem: String?
    let maxL: Double
    private let policy: String
    // PORT: a Java `HashMap<Double, ...>` tells 0.0 from -0.0 and finds not-a-number again; the keys
    // here have had 0.0 added (never -0.0), and a width that is not a number is computed anew
    // each time, with the same result.
    private let ocache: JMap<Double, JList<JList<Double>>> = JMap<Double, JList<JList<Double>>>()
    private let byWidth: JMap<Double, JList<JList<Double>>> = JMap<Double, JList<JList<Double>>>()
    private var lastWidth: Double = 0.0
    private var lastOrients: JList<JList<Double>>? = nil
    private let fixed: Bool
    // ---- rules of the item itself
    let category: String
    let placement: Int
    let same: Bool
    let hasHmax: Bool
    let hmax: Double
    let minSupport: Double
    let uprightOnly: Bool
    // ---- rules of the plan that apply to this item
    var hasZone: Bool = false
    var zone0: Double = 0.0
    var zone1: Double = 0.0
    /** (volume of its order, order): set per pass. */
    var groupVolume: Double = Models.INF
    var groupName: String = ""
    /** Categories it may not share a trailer with. */
    // PORT: the Java puts a `TreeSet` (ordered by `Models.compareText`) here; this is a `JSet`
    // that was filled in that order.
    var apart: JSet<String> = JSet<String>()
    /** Categories it keeps a clear distance from, and that distance. */
    var distCats: JList<String> = JList<String>()
    var distGap: JList<Double> = JList<Double>()

    // scratch of the pass that is using this line
    var sigOwner: PackPass? = nil
    var sigId: Int = 0
    var reserve: Double = 0.0

    init(_ item: ItemType, _ line: Int, _ truck: Truck, _ orient: String, _ opts: PackOptions?) throws {
        // PORT: the values are worked out in local variables of the same names and then stored,
        // because Swift lets an object be read only when all of its fields are set.
        let EPS = PackerCtx.EPS
        let INF = PackerCtx.INF
        self.item = item
        self.line = line
        let weight: Double = item.weight != 0.0 ? item.weight : 0.0
        self.weight = weight
        self.cap = item.topLoadLimit()
        self.maxStack = item.maxStack != nil && item.maxStack! > 0 ? item.maxStack! : 0
        let stop: Double = item.stop == nil ? INF : Double(item.stop!)
        self.stop = stop
        let category: String = item.category == nil ? "" : item.category!
        self.category = category
        let placement: Int = item.placement == "floor" ? PackerCtx.FLOOR
                : (item.placement == "top" ? PackerCtx.TOP : PackerCtx.ANYWHERE)
        self.placement = placement
        self.same = item.sameSkuStack
        let hasHmax: Bool = item.maxStackHeight != nil && item.maxStackHeight! != 0.0 && item.maxStackHeight! > 0
        self.hasHmax = hasHmax
        let hmax: Double = hasHmax ? item.maxStackHeight! : 0.0
        self.hmax = hmax
        let minSupport: Double
        if item.minSupport != nil && item.minSupport! != 0.0 {
            minSupport = item.minSupport!
        } else {
            minSupport = opts != nil ? opts!.minSupport : Packer.MIN_SUPPORT
        }
        self.minSupport = minSupport
        self.uprightOnly = item.bearsLoad == "upright"
        var hasZone = false
        var zone0: Double = 0.0
        var zone1: Double = 0.0
        var apart = JSet<String>()
        var distCats = JList<String>()
        var distGap = JList<Double>()
        var ruleProblem: String? = nil
        if opts != nil && opts!.hasRules() {
            let o = opts!
            let allowed: JList<String>? = o.equipmentRules.get(category)
            if allowed != nil && !allowed!.isEmpty() && !allowed!.contains(truck.equipment) {
                ruleProblem = "equipment"
            }
            let name: String = o.zoneOf(item)
            if !name.isEmpty {
                let span: PackOptions.Span? = o.zones.get(name)
                if span == nil || span!.from >= truck.length - EPS {
                    ruleProblem = ruleProblem != nil ? ruleProblem : "zone"
                } else {
                    hasZone = true
                    zone0 = span!.from
                    zone1 = truck.length < span!.to ? truck.length : span!.to
                }
            }
            let apartSet = JTreeSet<String>(Models.compareText)
            let dist = JMap<String, Double>()
            for r in o.segregation {
                let other: String? = r.a == category ? r.b : (r.b == category ? r.a : nil)
                if other == nil || category.isEmpty {
                    continue
                }
                if r.kind == "trailer" {
                    apartSet.add(other!)
                } else {
                    let was: Double = dist.getOrDefault(other!, 0.0)
                    dist.put(other!, r.distance > was ? r.distance : was)
                }
            }
            apart = JSet<String>(apartSet.items())
            let names = JList<String>(dist.keySet())
            names.sort { (a: String, b: String) -> Int in
                return Models.compareText(a, b)
            }
            distCats = JList<String>(names)
            distGap = JList<Double>(repeating: 0.0, count: distCats.length)
            for k in 0..<distCats.length {
                distGap[k] = dist.get(distCats[k])!
            }
        }
        self.hasZone = hasZone
        self.zone0 = zone0
        self.zone1 = zone1
        self.apart = apart
        self.distCats = distCats
        self.distGap = distGap
        let allowed: JList<JList<Double>> = item.orientations()
        let inside = JList<JList<Double>>()
        for d in allowed {
            if d[0] <= truck.length + EPS && d[1] <= truck.width + EPS && d[2] <= truck.height + EPS {
                inside.add(d)
            }
        }
        var through = JList<JList<Double>>()
        let doorW: Double = truck.doorW()
        let doorH: Double = truck.doorH()
        for d in inside {
            if d[1] <= doorW + EPS && d[2] <= doorH + EPS {
                through.add(d)
            }
        }
        if hasHmax && !through.isEmpty() {
            let low = JList<JList<Double>>()
            for d in through {
                if d[2] <= hmax + EPS {
                    low.add(d)
                }
            }
            if !low.isEmpty() {
                through = low
            } else {
                ruleProblem = ruleProblem != nil ? ruleProblem : "size"      // taller than its own stacking height
            }
        }
        if hasZone {
            let room: Double = zone1 - zone0
            let fits = JList<JList<Double>>()
            for d in through {
                if d[0] <= room + EPS {
                    fits.add(d)
                }
            }
            if !through.isEmpty() && fits.isEmpty() {
                ruleProblem = ruleProblem != nil ? ruleProblem : "zone"
            }
            if !fits.isEmpty() {
                through = fits
            }
        }
        var problem: String? = nil
        if inside.isEmpty() {
            problem = "size"
        } else if through.isEmpty() {
            problem = "door"
        } else if ruleProblem != nil {
            problem = ruleProblem
        }
        self.problem = problem
        let fixed: Bool = orient == "v1"
        self.fixed = fixed
        let policy: String
        if fixed {
            // the first-version pass: the orientation order of that engine, at every corner
            policy = "v1"
            let kept = JList<JList<Double>>()
            for d in try Packer.v1Orientations(item) {
                for t in through {
                    if t[0] == d[0] && t[1] == d[1] && t[2] == d[2] {
                        kept.add(d)
                        break
                    }
                }
            }
            self.orients = kept
        } else {
            policy = item.freightType == "long" ? "long" : orient
            if !Packer.ORIENT_POLICIES.contains(policy) {
                throw IllegalArgumentException(Models.quoted(policy))
            }
            let sorted = JList<JList<Double>>(through)
            let p: String = policy
            try sorted.sort { (a: JList<Double>, b: JList<Double>) throws -> Int in
                let ka: JList<Double> = try Packer.orientKey(p, a)
                let kb: JList<Double> = try Packer.orientKey(p, b)
                let c: Int = Packer.compareKeys(ka, kb)
                return c != 0 ? c : Models.cmp(a[0], b[0])
            }
            self.orients = sorted
        }
        self.policy = policy
        var longest: Double = 0.0
        var first = true
        for d in through {
            if first || d[0] > longest {
                longest = d[0]
                first = false
            }
        }
        self.maxL = longest
        let ordered = JList<JList<Double>>(through)
        ordered.sort { (a: JList<Double>, b: JList<Double>) -> Int in
            return Packer.compareKeys(a, b)
        }
        let s = PyList()
        for d in ordered {
            s.add(d[0] + 0.0)
            s.add(d[1] + 0.0)
            s.add(d[2] + 0.0)
        }
        s.add("|")
        s.add(policy)
        s.add(weight + 0.0)
        s.add(stop + 0.0)
        s.add(category)
        s.add(placement)
        if hasHmax {
            s.add(hmax + 0.0)
        } else {
            s.add("none")
        }
        s.add(minSupport + 0.0)
        if hasZone {
            let zone = PyList()
            zone.add(zone0 + 0.0)
            zone.add(zone1 + 0.0)
            s.add(zone)
        } else {
            s.add("none")
        }
        let apartList = PyList()
        for c in apart {
            apartList.add(c)
        }
        s.add(apartList)
        let gaps = PyList()
        for k in 0..<distCats.length {
            gaps.add(distCats[k])
            gaps.add(distGap[k] + 0.0)
        }
        s.add(gaps)
        self.sig = s
    }

    /**
     * Orientations to try at a corner, best first.
     *
     * Among orientations the policy rates the same, the one that fills the free width with the
     * least left over comes first (two crates across beat one crate and a gap), then the one that
     * takes the least trailer length.
     */
    func orientsAt(_ freeWidth: Double) throws -> JList<JList<Double>> {
        let EPS = PackerCtx.EPS
        let INF = PackerCtx.INF
        if fixed {
            return orients
        }
        // the same free width asks for the same list: looked up by the exact width first, since
        // rounding it is the costly part
        if freeWidth == lastWidth && lastOrients != nil {
            return lastOrients!
        }
        let exact: Double = freeWidth + 0.0
        let known: JList<JList<Double>>? = byWidth.get(exact)
        if known != nil {
            lastWidth = freeWidth
            lastOrients = known
            return known!
        }
        let key: Double = Py.round(freeWidth, 3) + 0.0
        var got: JList<JList<Double>>? = ocache.get(key)
        if got == nil {
            let n: Int = orients.length
            // PORT: `new double[n][]` is filled from the first place to the last: the keys are added in turn
            let keys = JList<JList<Double>>()
            let order = JList<Int>(repeating: 0, count: n)
            for i in 0..<n {
                let d: JList<Double> = orients[i]
                let across: Int = jLong((freeWidth + EPS) / d[1])
                let waste: Double = across > 0 ? freeWidth - Double(across) * d[1] : INF
                let base: JList<Double> = try Packer.orientKey(policy, d)
                let k: JList<Double> = base.copyOf(base.length + 2, 0.0)
                k[base.length] = waste
                k[base.length + 1] = d[0]
                keys.add(k)
                order[i] = i
            }
            order.sort { (a: Int, b: Int) -> Int in
                return Packer.compareKeys(keys[a], keys[b])
            }
            let made = JList<JList<Double>>()
            for i in 0..<n {
                made.add(orients[order[i]])
            }
            got = made
            ocache.put(key, made)
        }
        byWidth.put(exact, got!)
        lastWidth = freeWidth
        lastOrients = got
        return got!
    }

    // PORT: the Java class has no `equals` of its own: a line is equal only to itself, and it is
    // a key of a map by what it is, not by what it holds (`Packer.sorted`).
    static func == (a: PackerCtx, b: PackerCtx) -> Bool {
        return a === b
    }

    func hash(into hasher: inout Hasher) {
        hasher.combine(ObjectIdentifier(self))
    }
}
