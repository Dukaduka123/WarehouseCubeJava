import Foundation

/** Everything one planning run produced. */
public final class Optimization {
    public var best: PackResult
    /** Ranked for the chosen mode, best first (includes `best`). */
    public var alternatives: JList<PackResult>
    public var mode: String
    public var options: PackOptions
    public var variantsTotal: Int = 0
    public var variantsRun: Int = 0
    public var elapsed: Double = 0.0
    public var notes: JList<String> = JList<String>()

    public init(_ best: PackResult, _ alternatives: JList<PackResult>, _ mode: String, _ options: PackOptions) {
        self.best = best
        self.alternatives = alternatives
        self.mode = mode
        self.options = options
    }

    public convenience init(_ best: PackResult, _ alternatives: JList<PackResult>, _ mode: String, _ options: PackOptions,
                            _ variantsTotal: Int, _ variantsRun: Int, _ elapsed: Double, _ notes: JList<String>) {
        self.init(best, alternatives, mode, options)
        self.variantsTotal = variantsTotal
        self.variantsRun = variantsRun
        self.elapsed = elapsed
        self.notes = notes
    }

    /** A copy that shares the lists and results of this one. */
    public func copy() -> Optimization {
        return Optimization(best, alternatives, mode, options, variantsTotal, variantsRun, elapsed, notes)
    }

    public func withBest(_ v: PackResult) -> Optimization {
        let o = copy()
        o.best = v
        return o
    }

    public func withAlternatives(_ v: JList<PackResult>) -> Optimization {
        let o = copy()
        o.alternatives = v
        return o
    }

    public func withMode(_ v: String) -> Optimization {
        let o = copy()
        o.mode = v
        return o
    }

    public func withOptions(_ v: PackOptions) -> Optimization {
        let o = copy()
        o.options = v
        return o
    }

    public func withVariantsTotal(_ v: Int) -> Optimization {
        let o = copy()
        o.variantsTotal = v
        return o
    }

    public func withVariantsRun(_ v: Int) -> Optimization {
        let o = copy()
        o.variantsRun = v
        return o
    }

    public func withElapsed(_ v: Double) -> Optimization {
        let o = copy()
        o.elapsed = v
        return o
    }

    public func withNotes(_ v: JList<String>) -> Optimization {
        let o = copy()
        o.notes = v
        return o
    }
}
