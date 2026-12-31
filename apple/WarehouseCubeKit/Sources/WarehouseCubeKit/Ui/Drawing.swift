import Foundation

/**
 * What the 3D view draws of a plan at one moment: which units stand in the trailer, which are
 * only outlined, and the colour of each. Nothing here touches the screen.
 */
public enum Drawing {

    /** The placed units of a plan as plain numbers, in the order of the plan's list. */
    public final class Boxes {
        public let count: Int
        public let x: JList<Double>
        public let y: JList<Double>
        public let z: JList<Double>
        public let l: JList<Double>
        public let w: JList<Double>
        public let h: JList<Double>
        /** The loading step of each unit. */
        public let step: JList<Double>
        /** The index of each unit's freight line, or -1. */
        public let line: JList<Int>

        private init(_ n: Int) {
            count = n
            x = JList<Double>(repeating: 0.0, count: n)
            y = JList<Double>(repeating: 0.0, count: n)
            z = JList<Double>(repeating: 0.0, count: n)
            l = JList<Double>(repeating: 0.0, count: n)
            w = JList<Double>(repeating: 0.0, count: n)
            h = JList<Double>(repeating: 0.0, count: n)
            step = JList<Double>(repeating: 0.0, count: n)
            line = JList<Int>(repeating: 0, count: n)
        }

        public static func of(_ placements: JList<PyDict>) throws -> Boxes {
            let b = Boxes(placements.size())
            for i in 0..<b.count {
                let p: PyDict = placements.get(i)
                b.x[i] = try Docs.num(p, "x", 0)
                b.y[i] = try Docs.num(p, "y", 0)
                b.z[i] = try Docs.num(p, "z", 0)
                b.l[i] = try Docs.num(p, "l", 0)
                b.w[i] = try Docs.num(p, "w", 0)
                b.h[i] = try Docs.num(p, "h", 0)
                b.step[i] = try Docs.num(p, "step", Double.nan)
                let line: Double? = try Docs.num(p, "line")
                if let at = line, !(at < 0), try Js.isInteger(at) {
                    b.line[i] = jInt(at)
                } else {
                    b.line[i] = -1
                }
            }
            return b
        }

        /**
         * The unit a line of sight meets first, among those marked in `shown`; -1 when it
         * meets none.
         */
        public func pick(_ ray: OrbitCamera.Ray, _ shown: JList<Bool>) -> Int {
            var best: Int = -1
            var bestT: Double = Double.infinity
            for i in 0..<count {
                if !shown[i] {
                    continue
                }
                var t0: Double = 0
                var t1: Double = bestT
                var lo: Double = x[i]
                var hi: Double = lo + l[i]
                var o: Double = ray.ox
                var d: Double = ray.dx
                var miss: Bool = false
                var axis: Int = 0
                while axis < 3 && !miss {
                    if axis == 1 {
                        lo = y[i]
                        hi = lo + w[i]
                        o = ray.oy
                        d = ray.dy
                    } else if axis == 2 {
                        lo = z[i]
                        hi = lo + h[i]
                        o = ray.oz
                        d = ray.dz
                    }
                    if abs(d) < 1e-12 {
                        miss = o < lo || o > hi
                    } else {
                        var a: Double = (lo - o) / d
                        var b: Double = (hi - o) / d
                        if a > b {
                            let s: Double = a
                            a = b
                            b = s
                        }
                        t0 = jMax(t0, a)
                        t1 = jMin(t1, b)
                        miss = t0 > t1
                    }
                    axis += 1
                }
                if !miss && t0 < bestT {
                    bestT = t0
                    best = i
                }
            }
            return best
        }
    }

    /**
     * The view of a plan at one moment.
     *
     * - `shown`: drawn as a box
     * - `ghost`: drawn as an outline only: still to load
     * - `colors`: the colour of every unit
     * - `glass`: drawn see-through
     * - `shownCount`: how many are drawn as a box
     */
    public final class State {
        public let shown: JList<Bool>
        public let ghost: JList<Bool>
        public let colors: JList<String>
        public let glass: JList<Bool>
        public let shownCount: Int

        public init(_ shown: JList<Bool>, _ ghost: JList<Bool>, _ colors: JList<String>, _ glass: JList<Bool>, _ shownCount: Int) {
            self.shown = shown
            self.ghost = ghost
            self.colors = colors
            self.glass = glass
            self.shownCount = shownCount
        }
    }

    /**
     * Decide what is drawn.
     *
     * - `upTo`: steps 1..upTo are in the trailer
     * - `current`: the step being loaded now (yellow), or nil
     * - `hidden`: legend keys the user switched off
     * - `scheme`: the colours the user picked
     * - `ghostRemaining`: outline the units of later steps
     * - `cutZ`: units standing higher than this are left out (layer by layer)
     * - `paint`: colours given by the caller instead of the scheme, or nil
     */
    public static func compute(_ placements: JList<PyDict>, _ lines: JList<PyDict>, _ upTo: Double, _ current: Double?, _ hidden: JSet<String>,
                               _ scheme: Colors.ColorScheme, _ ghostRemaining: Bool, _ cutZ: Double, _ paint: ViewerPaint?) throws -> State {
        let n: Int = placements.size()
        let shown = JList<Bool>(repeating: false, count: n)
        let ghost = JList<Bool>(repeating: false, count: n)
        let colors = JList<String>(repeating: "", count: n)
        let glass = JList<Bool>(repeating: false, count: n)
        var count: Int = 0
        for i in 0..<n {
            let p: PyDict = placements.get(i)
            let step: Double = try Docs.num(p, "step", Double.nan)
            let loaded: Bool = step <= upTo
            let key: String = try scheme.keyOf(p)
            let z: Double = try Docs.num(p, "z", Double.nan)
            let visible: Bool = !hidden.contains(key) && z <= cutZ
            if visible && loaded {
                shown[i] = true
                count += 1
            } else if visible && ghostRemaining && !loaded {
                ghost[i] = true
            }
            var now: Bool = false
            if let c = current {
                now = step == c
            }
            // PORT: a colour that is missing (null in the Java) is the empty text here; both are drawn mid grey
            if now {
                colors[i] = Colors.HIGHLIGHT
            } else if let own = paint {
                let given: String? = try own.colorOf(p)
                colors[i] = given ?? ""
            } else {
                let given: String? = try scheme.colorOf(p)
                colors[i] = given ?? ""
            }
            if let own = paint {
                if let test = own.glass {
                    glass[i] = try test(p) && !now
                }
            } else {
                let type: String? = try Docs.str(lineOf(lines, p), "freight_type")
                glass[i] = type == "irregular"
            }
        }
        return State(shown, ghost, colors, glass, count)
    }

    /** The freight line of a placement, or nil. */
    public static func lineOf(_ lines: JList<PyDict>, _ placement: PyDict?) throws -> PyDict? {
        guard let p = placement else {
            return nil
        }
        let found: Double? = try Docs.num(p, "line")
        guard let i = found else {
            return nil
        }
        let whole: Bool = try Js.isInteger(i)
        if i < 0 || i >= Double(lines.size()) || !whole {
            return nil
        }
        return try lines.getChecked(jInt(i))
    }

    /** The placements by their step. Of two with the same step the later one counts. */
    public static func byStep(_ placements: JList<PyDict>) throws -> JMap<Int, PyDict> {
        let m = JMap<Int, PyDict>()
        for p in placements {
            let step: Double? = try Docs.num(p, "step")
            if let s = step {
                m.put(jLong(s), p)
            }
        }
        return m
    }

    /**
     * Layer by layer: the level the view shows, given what the user picked. A pick made for
     * another load (another list, whatever it holds) does not count: everything is shown.
     */
    public static func tier(_ levels: JList<Double>, _ pickedFor: JList<Double>?, _ picked: Int) -> Int {
        if let own = pickedFor, own === levels {
            return Swift.min(picked, levels.size())
        }
        return levels.size()
    }

    /** The height above which units are left out when the load is shown up to a level. */
    public static func cutZ(_ levels: JList<Double>, _ tier: Int) throws -> Double {
        return try tier >= levels.size() ? Double.infinity : levels.getChecked(tier - 1) + 0.05
    }
}
