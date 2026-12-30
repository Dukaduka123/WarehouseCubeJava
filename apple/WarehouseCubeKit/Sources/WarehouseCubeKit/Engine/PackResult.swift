import Foundation

/** One loading plan: what stands where, in loading order, and what was left behind. */
public final class PackResult {

    /** A freight line and how many of its units were left behind. */
    public final class Left {
        public let item: ItemType
        public let count: Int

        public init(_ item: ItemType, _ count: Int) {
            self.item = item
            self.count = count
        }
    }

    public var truck: Truck
    public var placements: JList<Placement> = JList<Placement>()
    /** (item, count left behind) */
    public var unplaced: JList<Left> = JList<Left>()
    public var strategy: String = ""
    public var unplacedDetail: JList<Unplaced> = JList<Unplaced>()
    public var mode: String = ""
    /** e.g. "Best volume", "Shortest load" */
    public var labels: JList<String> = JList<String>()
    public var metrics: PyDict = PyDict()
    /** Weight, stability, unloading reports. */
    public var analysis: PyDict = PyDict()
    /** Result of the independent checker. */
    public var validation: PyDict = PyDict()
    public var totalUnits: Int = 0
    public var totalVolume: Double = 0.0

    public init(_ truck: Truck) {
        self.truck = truck
    }

    public init(_ truck: Truck, _ placements: JList<Placement>) {
        self.truck = truck
        self.placements = placements
    }

    public init(_ truck: Truck, _ placements: JList<Placement>, _ strategy: String, _ mode: String) {
        self.truck = truck
        self.placements = placements
        self.strategy = strategy
        self.mode = mode
    }

    /** Every field, in declaration order. */
    public init(_ truck: Truck, _ placements: JList<Placement>, _ unplaced: JList<Left>, _ strategy: String,
                _ unplacedDetail: JList<Unplaced>, _ mode: String, _ labels: JList<String>, _ metrics: PyDict,
                _ analysis: PyDict, _ validation: PyDict, _ totalUnits: Int,
                _ totalVolume: Double) {
        self.truck = truck
        self.placements = placements
        self.unplaced = unplaced
        self.strategy = strategy
        self.unplacedDetail = unplacedDetail
        self.mode = mode
        self.labels = labels
        self.metrics = metrics
        self.analysis = analysis
        self.validation = validation
        self.totalUnits = totalUnits
        self.totalVolume = totalVolume
    }

    public func usedVolume() -> Double {
        let total = Models.Sum()
        for p in placements {
            total.add(p.l * p.w * p.h)
        }
        return total.value()
    }

    public func usedWeight() -> Double {
        let total = Models.Sum()
        for p in placements {
            total.add(p.item.weight)
        }
        return total.value()
    }

    public func volumeUtilization() -> Double {
        let usable = truck.usableVolume()
        return usable != 0.0 ? usedVolume() / usable : 0.0
    }

    /** How far from the front wall the load reaches (cm of trailer length used). */
    public func loadLength() -> Double {
        if placements.isEmpty() {
            return 0.0
        }
        var best = placements.get(0).x2()
        for p in placements {
            let v = p.x2()
            if v > best {
                best = v
            }
        }
        return best
    }

    /**
     * Identifies the arrangement (not the order), to spot duplicate plans: one row per placement
     * (line, x, y, z, l, w, h rounded to 3 decimals), sorted. Two plans with equal signatures have
     * the same freight in the same places.
     */
    public func signature() -> JList<JList<Double>> {
        // PORT: the optimizer uses a signature as a key of maps and compares two with `equals`:
        // a list of lists of floats is a key and comparable through the extension of `JList` at the
        // end of Models.swift.
        let rows = JList<JList<Double>>()
        for p in placements {
            rows.add(JList<Double>.of(Double(p.line), Py.round(p.x, 3) + 0.0, Py.round(p.y, 3) + 0.0, Py.round(p.z, 3) + 0.0,
                    Py.round(p.l, 3) + 0.0, Py.round(p.w, 3) + 0.0, Py.round(p.h, 3) + 0.0))
        }
        rows.sort { (a: JList<Double>, b: JList<Double>) -> Int in
            for k in 0..<7 {
                let c = Models.cmp(a.get(k), b.get(k))
                if c != 0 {
                    return c
                }
            }
            return 0
        }
        return JList<JList<Double>>(rows)
    }

    /** A copy that shares the lists and reports of this one. */
    public func copy() -> PackResult {
        return PackResult(truck, placements, unplaced, strategy, unplacedDetail, mode, labels, metrics, analysis,
                validation, totalUnits, totalVolume)
    }

    public func withTruck(_ v: Truck) -> PackResult {
        let r = copy()
        r.truck = v
        return r
    }

    public func withPlacements(_ v: JList<Placement>) -> PackResult {
        let r = copy()
        r.placements = v
        return r
    }

    public func withUnplaced(_ v: JList<Left>) -> PackResult {
        let r = copy()
        r.unplaced = v
        return r
    }

    public func withStrategy(_ v: String) -> PackResult {
        let r = copy()
        r.strategy = v
        return r
    }

    public func withUnplacedDetail(_ v: JList<Unplaced>) -> PackResult {
        let r = copy()
        r.unplacedDetail = v
        return r
    }

    public func withMode(_ v: String) -> PackResult {
        let r = copy()
        r.mode = v
        return r
    }

    public func withLabels(_ v: JList<String>) -> PackResult {
        let r = copy()
        r.labels = v
        return r
    }

    public func withMetrics(_ v: PyDict) -> PackResult {
        let r = copy()
        r.metrics = v
        return r
    }

    public func withAnalysis(_ v: PyDict) -> PackResult {
        let r = copy()
        r.analysis = v
        return r
    }

    public func withValidation(_ v: PyDict) -> PackResult {
        let r = copy()
        r.validation = v
        return r
    }

    public func withTotalUnits(_ v: Int) -> PackResult {
        let r = copy()
        r.totalUnits = v
        return r
    }

    public func withTotalVolume(_ v: Double) -> PackResult {
        let r = copy()
        r.totalVolume = v
        return r
    }
}
