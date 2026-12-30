import Foundation

/**
 * Many looks at one box made into one size.
 *
 * Every camera frame gives one `BoxEstimate` or a refusal. The tracker keeps the looks
 * that are of the same box, leaves out those that lie far from the others (a look with a hidden
 * corner, a frame taken while the phone moved), takes the median of the rest for every side, and
 * says when the looks agree well enough for the size to be shown as final. It also says what the
 * user should do next.
 *
 * Not safe for use from several threads at once.
 */
public final class ScanTracker {

    /** Tolerances. Lengths in metres. */
    public final class Params {
        /** Looks that agree before a size is final. */
        public var minLooks: Int = 12
        /** The most looks that are kept; older ones are dropped. */
        public var window: Int = 90
        /** A side is steady when its looks scatter by no more than `stableBase + stableShare × side` (robust standard deviation). */
        public var stableBase: Double = 0.004
        public var stableShare: Double = 0.006
        /** How far around the box the camera must have gone, degrees. */
        public var minSpanDeg: Double = 12
        /** A look is of another box when its centre is further than this from the others: the larger of `sameBase` and `sameShare × shorter side`. */
        public var sameBase: Double = 0.06
        public var sameShare: Double = 0.35
        /** Looks of another box in a row before the tracker starts again with that box. */
        public var switchAfter: Int = 6
        /** A look further than this many robust standard deviations from the median is left out. */
        public var outlierK: Double = 3.0
        /** Frames taken while the phone moves or turns faster than this are not used (m/s, rad/s). */
        public var maxSpeed: Double = 0.7
        public var maxTurn: Double = 1.4
        /** Below this brightness (0..1) the user is asked for more light. */
        public var minLight: Double = 0.12
        /** Distances between which a box is measured well. */
        public var near: Double = 0.30
        public var far: Double = 2.8

        public init() {
        }
    }

    public enum State: CaseIterable {
        /** No box yet. */
        case searching
        /** A box, but more looks are needed: drawn yellow. */
        case scanning
        /** The looks agree: drawn green. */
        case stable
        /** The looks disagree, or the phone has lost its position: drawn red. */
        case unreliable
    }

    private struct Look {
        var a: Double = 0
        var b: Double = 0
        var top: Double = 0
        var support: Double = 0
        var cx: Double = 0
        var cz: Double = 0
        var theta: Double = 0
        var azimuth: Double = 0
        var distance: Double = 0
        var confidence: Double = 0
        var sides: Int = 0
        var supportSeen: Bool = false
    }

    public let params: Params
    // the Java fields looks, misses and grounded: named otherwise here, as methods have those names
    private var kept: [Look] = []
    private var refTheta: Double = 0
    private var strangers: Int = 0
    private var missed: Int = 0
    private var lostFrames: Int = 0
    private var lastFailure: BoxDetector.Failure? = nil
    private var lastDistance: Double = Double.nan
    private var info: FrameInfo = FrameInfo()
    private var latched: Bool = false

    // ---- what the looks say, worked out after every look
    private var inliers: Int = 0
    private var sideLooks: Int = 0
    private var groundedLooks: Int = 0
    private var sidesMost: Int = 0
    private var a: Double = 0
    private var b: Double = 0
    private var top: Double = 0
    private var support: Double = 0
    private var cx: Double = 0
    private var cz: Double = 0
    private var theta: Double = 0
    private var sigmaA: Double = 0
    private var sigmaB: Double = 0
    private var sigmaH: Double = 0
    private var spanDeg: Double = 0
    private var confidence: Double = 0
    private var distance: Double = 0
    private var isGrounded: Bool = false
    private var steady: Bool = false
    private var wild: Bool = false

    public convenience init() {
        self.init(Params())
    }

    public init(_ params: Params) {
        self.params = params
    }

    public func reset() {
        kept.removeAll()
        strangers = 0
        missed = 0
        lostFrames = 0
        lastFailure = nil
        lastDistance = Double.nan
        latched = false
        inliers = 0
        info = FrameInfo()
    }

    /** The looks that are kept. */
    public func looks() -> Int {
        return kept.count
    }

    /** Frames in a row without a box. */
    public func misses() -> Int {
        return missed
    }

    /**
     * Take in what one frame gave.
     *
     * - Parameters:
     *   - result: what the detector found in it; nil when the frame had nothing to look at
     *   - frame: the conditions of the frame
     */
    public func look(_ result: BoxDetector.Result?, _ frame: FrameInfo?) {
        if let given = frame {
            info = given
        } else {
            info = FrameInfo()
        }
        if !info.tracking {
            lostFrames += 1
            return
        }
        lostFrames = 0
        guard let found = result, let e = found.estimate else {
            missed += 1
            if let refused = result {
                lastFailure = refused.failure
                lastDistance = refused.distance
            } else {
                lastFailure = BoxDetector.Failure.noPointsAtTarget
                lastDistance = Double.nan
            }
            return
        }
        lastDistance = found.distance
        if tooFast() {
            return                                     // the box is there, but this frame is not one to measure from
        }
        missed = 0
        lastFailure = nil
        if kept.isEmpty {
            refTheta = e.theta
        }
        // one rectangle has four descriptions: the one whose direction is nearest to the first look's
        let quarter: Int = jRound((e.theta - refTheta) / (Double.pi / 2))
        var l = Look()
        l.theta = e.theta - Double(quarter) * Double.pi / 2
        let swap: Bool = (quarter & 1) != 0
        l.a = swap ? e.b : e.a
        l.b = swap ? e.a : e.b
        l.top = e.topY
        l.support = e.supportY
        l.cx = e.cx
        l.cz = e.cz
        l.azimuth = e.azimuth
        l.distance = e.distance
        l.confidence = e.meanConfidence
        l.sides = e.sidesSeen
        l.supportSeen = e.supportSeen
        if inliers > 0 {
            let sameReach: Double = jMax(params.sameBase, params.sameShare * jMin(a, b))
            let apart: Double = hypot(l.cx - cx, l.cz - cz)
            let topTol: Double = jMax(0.04, 0.02 + 0.02 * l.distance)
            let same: Bool = apart <= sameReach && abs(l.top - top) <= topTol
            if !same {
                strangers += 1
                if strangers >= params.switchAfter {
                    reset()                            // the user aims at another box now
                    refTheta = e.theta
                    l.theta = e.theta
                    l.a = e.a
                    l.b = e.b
                    kept.append(l)
                    work()
                }
                return
            }
        }
        strangers = 0
        kept.append(l)
        if kept.count > params.window {
            kept.removeFirst()
        }
        work()
    }

    private func tooFast() -> Bool {
        return info.speed > params.maxSpeed || info.turn > params.maxTurn
    }

    private func tolerance(_ side: Double) -> Double {
        return params.stableBase + params.stableShare * side
    }

    private func work() {
        let n: Int = kept.count
        var va = [Double](repeating: 0, count: n)
        var vb = [Double](repeating: 0, count: n)
        var vh = [Double](repeating: 0, count: n)
        var i = 0
        while i < n {
            let l: Look = kept[i]
            va[i] = l.a
            vb[i] = l.b
            vh[i] = l.top - l.support
            i += 1
        }
        let ma: Double = Stats.median(va, n)
        let mb: Double = Stats.median(vb, n)
        let mh: Double = Stats.median(vh, n)
        let ra: Double = reach(va, n, ma)
        let rb: Double = reach(vb, n, mb)
        let rh: Double = reach(vh, n, mh)
        var inside: [Look] = []
        i = 0
        while i < n {
            let okA: Bool = abs(va[i] - ma) <= ra
            let okB: Bool = abs(vb[i] - mb) <= rb
            let okH: Bool = abs(vh[i] - mh) <= rh
            if okA && okB && okH {
                inside.append(kept[i])
            }
            i += 1
        }
        inliers = inside.count
        let m: Int = inliers
        var xa = [Double](repeating: 0, count: m)
        var xb = [Double](repeating: 0, count: m)
        var xt = [Double](repeating: 0, count: m)
        var xs = [Double](repeating: 0, count: m)
        var xh = [Double](repeating: 0, count: m)
        var xcx = [Double](repeating: 0, count: m)
        var xcz = [Double](repeating: 0, count: m)
        var xth = [Double](repeating: 0, count: m)
        var az = [Double](repeating: 0, count: m)
        var gs = [Double](repeating: 0, count: m)
        var gh = [Double](repeating: 0, count: m)
        var g = 0
        sideLooks = 0
        sidesMost = 0
        var conf: Double = 0
        var dist: Double = 0
        var confN = 0
        i = 0
        while i < m {
            let l: Look = inside[i]
            xa[i] = l.a
            xb[i] = l.b
            xt[i] = l.top
            xs[i] = l.support
            xh[i] = l.top - l.support
            xcx[i] = l.cx
            xcz[i] = l.cz
            xth[i] = l.theta
            az[i] = l.azimuth
            dist += l.distance
            if l.supportSeen {
                gs[g] = l.support
                gh[g] = l.top - l.support
                g += 1
            }
            sideLooks += l.sides > 0 ? 1 : 0
            sidesMost = max(sidesMost, l.sides)
            if !l.confidence.isNaN {
                conf += l.confidence
                confN += 1
            }
            i += 1
        }
        groundedLooks = g
        isGrounded = g >= max(3, m * 3 / 10)
        a = Stats.median(xa, m)
        b = Stats.median(xb, m)
        top = Stats.median(xt, m)
        // where the surface under the box was seen beside it, those looks say where it ends
        support = isGrounded ? Stats.median(gs, g) : Stats.median(xs, m)
        cx = Stats.median(xcx, m)
        cz = Stats.median(xcz, m)
        theta = Stats.median(xth, m)
        sigmaA = Stats.robustSigma(xa, m)
        sigmaB = Stats.robustSigma(xb, m)
        sigmaH = isGrounded ? Stats.robustSigma(gh, g) : Stats.robustSigma(xh, m)
        spanDeg = jToDegrees(Stats.angularSpan(az, m))
        confidence = confN == 0 ? Double.nan : conf / Double(confN)
        distance = m == 0 ? Double.nan : dist / Double(m)

        let h: Double = top - support
        let ta: Double = tolerance(a)
        let tb: Double = tolerance(b)
        let th: Double = tolerance(h)
        // steady: the looks scatter little, there are enough of them for their median to stand, and the newest third says the same as all
        let scatterA: Bool = sigmaA <= 2 * ta
        let scatterB: Bool = sigmaB <= 2 * tb
        let scatterH: Bool = sigmaH <= 2 * th
        let scatter: Bool = scatterA && scatterB && scatterH
        let root: Double = sqrt(Double(max(1, m)))
        let knownA: Bool = 1.25 * sigmaA / root <= ta / 2
        let knownB: Bool = 1.25 * sigmaB / root <= tb / 2
        let knownH: Bool = 1.25 * sigmaH / root <= th / 2
        let known: Bool = knownA && knownB && knownH
        var still = true
        if m >= 9 {
            let from: Int = m - m / 3
            let lastA: Double = Stats.median(ScanTracker.tail(xa, from, m), m - from)
            let lastB: Double = Stats.median(ScanTracker.tail(xb, from, m), m - from)
            let lastH: Double = Stats.median(ScanTracker.tail(xh, from, m), m - from)
            let allH: Double = Stats.median(xh, m)
            let stillA: Bool = abs(lastA - a) <= ta
            let stillB: Bool = abs(lastB - b) <= tb
            let stillH: Bool = abs(lastH - allH) <= th
            still = stillA && stillB && stillH
        }
        steady = m >= params.minLooks && scatter && known && still
        let wildA: Bool = sigmaA > 4 * ta
        let wildB: Bool = sigmaB > 4 * tb
        let wildH: Bool = sigmaH > 4 * th
        let fewInside: Bool = m * 2 < n
        wild = m >= params.minLooks && (wildA || wildB || wildH || fewInside)
        if steady && complete() {
            latched = true
        }
        if wild {
            latched = false
        }
    }

    private static func tail(_ v: [Double], _ from: Int, _ to: Int) -> [Double] {
        return Array(v[from..<to])
    }

    /** How far from the median a look may lie to be kept. */
    private func reach(_ v: [Double], _ n: Int, _ median: Double) -> Double {
        let sigma: Double = Stats.MAD_TO_SIGMA * Stats.mad(v, n, median)
        return jMax(params.outlierK * sigma, 1.5 * tolerance(median))
    }

    /** Seen enough of it: the sides in a good share of the looks, and from more than one place. */
    private func complete() -> Bool {
        return sideLooks >= max(3, inliers * 3 / 10) && spanDeg >= params.minSpanDeg
    }

    // ------------------------------------------------------------------ what is shown

    public func state() -> State {
        if kept.isEmpty || inliers == 0 {
            return State.searching
        }
        if !info.tracking || wild {
            return State.unreliable
        }
        return latched ? State.stable : State.scanning
    }

    /** 0..1: how far the scan has come. 1 only when the size is final. */
    public func progress() -> Double {
        if inliers == 0 {
            return 0
        }
        if latched {
            return 1
        }
        let h: Double = top - support
        let root: Double = sqrt(Double(inliers))
        let worstA: Double = 1.25 * sigmaA / root / (tolerance(a) / 2)
        let worstB: Double = 1.25 * sigmaB / root / (tolerance(b) / 2)
        let worstH: Double = 1.25 * sigmaH / root / (tolerance(h) / 2)
        let worst: Double = jMax(worstA, jMax(worstB, worstH))
        let p1: Double = 0.45 * jMin(1, Double(inliers) / Double(params.minLooks))
        let p2: Double = 0.2 * jMin(1, spanDeg / params.minSpanDeg)
        let p3: Double = 0.15 * jMin(1, Double(sideLooks) / Double(max(3, inliers * 3 / 10)))
        let p4: Double = 0.2 * jMin(1, worst <= 0 ? 1 : 1 / worst)
        let p: Double = p1 + p2 + p3 + p4
        return jMin(0.97, p)
    }

    public func hint() -> Hint {
        let p: Params = params
        if !info.tracking {
            switch info.trouble {
            case .dark:
                return Hint.light
            case .fast:
                return Hint.slower
            default:
                return Hint.start
            }
        }
        if !info.light.isNaN && info.light < p.minLight {
            return Hint.light
        }
        if info.waiting && (kept.isEmpty || missed >= 4) {
            return Hint.start
        }
        if tooFast() {
            return Hint.slower
        }
        let nothing: Bool = kept.isEmpty || inliers == 0
        if nothing || missed >= 4 {
            guard let failure = lastFailure else {
                return Hint.aim
            }
            switch failure {
            case .tooFewPoints:
                return (!lastDistance.isNaN && lastDistance < 0.8) ? Hint.topAndSides : Hint.closer
            case .cutOff:
                return Hint.farther
            case .topNotFlat:
                return Hint.notABox
            case .notRectangular:
                return Hint.wholeTop
            case .noSupport:
                return Hint.topAndSides
            case .tooSmall:
                return Hint.tooSmall
            case .tooLarge:
                return Hint.tooLarge
            case .noPointsAtTarget:
                return (!lastDistance.isNaN && lastDistance > p.far) ? Hint.closer : Hint.aim
            }
        }
        if wild {
            return Hint.unreliable
        }
        if latched {
            return Hint.done
        }
        if distance < p.near {
            return Hint.farther
        }
        if distance > p.far {
            return Hint.closer
        }
        if sideLooks < max(3, inliers * 3 / 10) {
            return Hint.topAndSides
        }
        if spanDeg < p.minSpanDeg {
            return Hint.around
        }
        return Hint.steady
    }

    /** The box as the looks so far give it, for drawing; nil while there is none. */
    public func box() -> BoxEstimate? {
        if inliers == 0 {
            return nil
        }
        let e = BoxEstimate()
        e.cx = cx
        e.cz = cz
        e.theta = theta
        e.a = a
        e.b = b
        e.topY = top
        e.supportY = support
        e.sidesSeen = sidesMost
        e.supportSeen = isGrounded
        e.distance = distance
        e.meanConfidence = confidence
        return e
    }

    /**
     * The size, once there are enough looks for one that are not wild: with
     * `Measurement.Quality.low` while the looks do not agree well yet. Nil before that, and
     * whenever the measurement is unreliable.
     */
    public func measurement() -> Measurement? {
        if inliers < max(4, params.minLooks / 2) || wild || !info.tracking {
            return nil
        }
        let h: Double = top - support
        var q: Measurement.Quality = Measurement.Quality.low
        if latched {
            let tightA: Bool = sigmaA <= tolerance(a)
            let tightB: Bool = sigmaB <= tolerance(b)
            let tightH: Bool = sigmaH <= tolerance(h)
            let tight: Bool = tightA && tightB && tightH
            let sure: Bool = confidence.isNaN || confidence >= 0.6
            let wide: Bool = spanDeg >= 2 * params.minSpanDeg
            if isGrounded && sidesMost >= 2 && wide && tight && sure {
                q = Measurement.Quality.high
            } else {
                q = Measurement.Quality.medium
            }
        }
        return Measurement(a, b, h, q, [2 * sigmaA, 2 * sigmaB, 2 * sigmaH], inliers)
    }

    /** How far around the box the camera went, degrees. */
    public func spanDegrees() -> Double {
        return inliers == 0 ? 0 : spanDeg
    }

    /** True when the surface under the box was seen beside it in enough looks. */
    public func grounded() -> Bool {
        return isGrounded
    }
}
