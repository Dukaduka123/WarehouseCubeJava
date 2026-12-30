import Foundation

/**
 * Where airbags (inflatable dunnage bags) would go in a pallet loading plan: every empty piece
 * of trailer floor inside the load that is wide enough to need filling gets airbags, as many
 * side by side as it takes. Pure geometry on the positions a plan record holds; nothing of the
 * plan is changed.
 *
 * The rule
 *
 * 1. Columns. Every placed unit of the record is a box (`x` from the front wall,
 * `y` from the left wall, `z` above the floor, `l` along the trailer, `w`
 * across it, `h` high; a turned unit already has its sizes swapped). Units that stand on
 * another unit (a double stack, banded or not, and stacked loose freight) are taken together
 * with what carries them as one column: the footprint of the unit at the bottom, from the
 * underside of that unit to the top of the highest unit on it.
 * 2. The floor plan. The floor from the front wall to the rear end of the rear-most
 * freight, between the side walls, less the footprints of the columns and of the truck's
 * built-in structures and keep-clear areas, is the empty floor inside the load. The trailer
 * behind the rear-most freight is free length, not a gap, and space above freight is none
 * either.
 * 3. Voids. The empty floor is cut into rectangles, the largest first: again and again
 * the largest empty rectangle whose smaller side is at least `min_gap_cm` (and whose
 * larger side is at least `MIN_FACE_CM`) is taken out as a void, until none is left.
 * Voids therefore never share floor with each other or with freight, and what remains
 * uncovered is narrower than the smallest gap that gets a bag.
 * 4. Across which way. The bags of a void press across its smaller side: across the
 * trailer ("width") or along it ("length"). A void that reaches the rear end of the load has
 * nothing behind it to press against, so its bags go across the width, and it counts only when
 * it is at least `MIN_FACE_CM` long.
 * 5. Side by side. One bag fills up to `max_gap_cm`. A wider void gets
 * `ceil(gap / max_gap_cm)` bags of equal thickness next to each other.
 * 6. Along the void. A void that runs past several columns is divided where the
 * columns at its two pressing sides begin and end, so that every bag stands between the same
 * two neighbours over its whole length (pieces shorter than `MIN_FACE_CM` go with the
 * piece before them).
 * 7. Height. A bag is as high as the lowest column standing directly at its two
 * pressing sides (within less than the smallest gap). Where a piece has no column there, the
 * lowest at the pressing sides of the whole void counts, and failing that the lowest anywhere
 * around the void. Columns lower than `MIN_FACE_CM` hold no bag and are not counted.
 * Where a unit higher up in a stack reaches out over the void, the bag ends below it; a bag
 * that would be lower than `MIN_FACE_CM` then is left out.
 *
 * Order: voids front to back, then left to right (V1, V2, …); the bags are numbered through
 * them (A1, A2, …), along a void and then across it.
 *
 * The walls are those of the truck's inside (`width_cm`); the plan itself places freight
 * against the same walls. Built-in structures and keep-clear areas are obstacles for the plan's
 * placement, not walls: here their floor is simply not empty, and no bag is sized by them.
 */
public enum Airbags {

    /** A gap is "big" from this width on (about 4 in). */
    public static let DEFAULT_MIN_GAP_CM: Double = 10.0

    /** The thickness one airbag is made to fill (about 18 in). */
    public static let DEFAULT_MAX_GAP_CM: Double = 45.0

    /** A void must be at least this long, and a column at least this high, for a bag to hold against it. */
    public static let MIN_FACE_CM: Double = 30.0

    /** Lengths closer than this are the same length (positions are kept to fractions of a millimetre). */
    private static let EPS: Double = 0.05

    /** Two faces lie along each other when they share more than this. */
    private static let TOUCH: Double = 1.0

    /** No plan has this many voids; the search for them ends here whatever the positions are. */
    private static let MAX_VOIDS: Int = 500

    /** A box in the trailer and what it is called. */
    private final class Box {
        let label: String
        let x: Double
        let y: Double
        let z: Double
        let l: Double
        let w: Double
        let h: Double

        init(_ label: String, _ x: Double, _ y: Double, _ z: Double, _ l: Double, _ w: Double, _ h: Double) {
            self.label = label
            self.x = x
            self.y = y
            self.z = z
            self.l = l
            self.w = w
            self.h = h
        }

        func x1() -> Double {
            return x + l
        }

        func y1() -> Double {
            return y + w
        }

        func z1() -> Double {
            return z + h
        }
    }

    /** A rectangle of empty floor. */
    private final class Rect {
        let x0: Double
        let y0: Double
        let x1: Double
        let y1: Double

        init(_ x0: Double, _ y0: Double, _ x1: Double, _ y1: Double) {
            self.x0 = x0
            self.y0 = y0
            self.x1 = x1
            self.y1 = y1
        }
    }

    /** A column at a side of a void, and the stretch of that side it stands at. */
    private final class Side {
        let box: Box
        let from: Double
        let to: Double

        init(_ box: Box, _ from: Double, _ to: Double) {
            self.box = box
            self.from = from
            self.to = to
        }
    }

    /**
     * The options as they are used: `min_gap_cm` and `max_gap_cm`, the defaults for
     * what is not given.
     *
     * Throws IllegalArgumentException with words for the user when a value is not a length
     * greater than zero, or the second is below the first.
     */
    public static func options(_ given: PyDict?) throws -> PyDict {
        let min: Double = try length(given, "min_gap_cm", DEFAULT_MIN_GAP_CM, "The smallest gap that gets an airbag")
        let max: Double = try length(given, "max_gap_cm", DEFAULT_MAX_GAP_CM, "The largest gap one airbag fills")
        if max < min {
            throw IllegalArgumentException("The largest gap one airbag fills must not be smaller than the smallest gap that gets an airbag.")
        }
        return Py.dict("min_gap_cm", min, "max_gap_cm", max)
    }

    private static func length(_ given: PyDict?, _ key: String, _ fallback: Double, _ what: String) throws -> Double {
        let v: Any? = given == nil ? nil : given!.get(key)
        guard let x = jValue(v) else {
            return fallback
        }
        if !Py.isNumber(x) {
            throw IllegalArgumentException(what + " must be a length greater than 0.")
        }
        let n: Double = Py.number(x)
        if n.isNaN || n.isInfinite || n <= 0 {
            throw IllegalArgumentException(what + " must be a length greater than 0.")
        }
        return n
    }

    /**
     * The airbags of a plan record.
     *
     * `record`: a pallet loading plan as it is made and stored (`units` with their
     * positions, `plan.truck`).
     * `truck`: the truck the plan is for; nil: the truck kept in the plan.
     * `options`: `min_gap_cm`, `max_gap_cm`; nil or without them: the defaults.
     * Returns `bags` (each `id`, `void`, `of`, its box, `gap_cm`,
     * `across`, `between`, `volume_m3`), `count`,
     * `volume_m3`, `voids`, `options`.
     */
    public static func of(_ record: PyDict?, _ truck: PyDict?, _ options: PyDict?) throws -> PyDict {
        let opts: PyDict = try Airbags.options(options)
        let min: Double = try Py.f(opts.get("min_gap_cm"))
        let max: Double = try Py.f(opts.get("max_gap_cm"))
        var plan: PyDict? = nil
        if record != nil && record!.get("plan") is AnyJMap {
            plan = try Py.map(record!.get("plan"))
        }
        var space: PyDict? = nil
        if truck != nil {
            space = truck
        } else if plan != nil && plan!.get("truck") is AnyJMap {
            space = try Py.map(plan!.get("truck"))
        }

        // what takes floor: the columns (freight), and the truck's own structures
        let placed: JList<Box> = try Airbags.placed(record)
        let columns: JList<Box> = Airbags.columns(placed)
        var loadEnd: Double = 0
        var reach: Double = 0
        for c in columns {
            loadEnd = jMax(loadEnd, c.x1())
            reach = jMax(reach, c.y1())
        }
        let inside: Double? = space == nil ? nil : number(space!.get("width_cm"))
        let width: Double = inside != nil && inside! > 0 ? inside! : reach
        let taken = JList<Box>(columns)
        taken.addAll(try structures(space))

        let bagRows = PyList()
        let voidRows = PyList()
        var total: Double = 0
        for r in voids(taken, loadEnd, width, min) {
            let lenX: Double = r.x1 - r.x0
            let lenY: Double = r.y1 - r.y0
            // across the smaller side; at the rear end of the load only the width has something at both ends
            let acrossWidth: Bool = r.x1 >= loadEnd - EPS || lenY <= lenX
            let gap: Double = acrossWidth ? lenY : lenX
            let s0: Double = acrossWidth ? r.x0 : r.y0
            let s1: Double = acrossWidth ? r.x1 : r.y1
            let low: JList<Side> = sides(columns, r, acrossWidth, true, min)
            let high: JList<Side> = sides(columns, r, acrossWidth, false, min)
            var fallback: Double? = lowest(low, high, s0, s1)
            if fallback == nil {
                let otherLow: JList<Side> = sides(columns, r, !acrossWidth, true, min)
                let otherHigh: JList<Side> = sides(columns, r, !acrossWidth, false, min)
                fallback = lowest(otherLow, otherHigh,
                        acrossWidth ? r.y0 : r.x0, acrossWidth ? r.y1 : r.x1)
            }
            if fallback == nil {
                continue   // nothing around it that a bag could hold against
            }
            // the bags stand where the freight around them stands: on the floor, or on a raised floor
            var floor: Double = Double.infinity
            for way in [true, false] {
                for end in [true, false] {
                    for s in sides(columns, r, way, end, min) {
                        floor = jMin(floor, s.box.z)
                    }
                }
            }
            floor = jMin(floor, fallback! - MIN_FACE_CM)
            var lowWall: String? = nil
            if acrossWidth {
                lowWall = r.y0 <= EPS ? "left wall" : nil
            } else {
                lowWall = r.x0 <= EPS ? "front wall" : nil
            }
            let highWall: String? = acrossWidth && r.y1 >= width - EPS ? "right wall" : nil
            let layers: Int = Swift.max(1, jInt(((gap - EPS) / max).rounded(.up)))
            let thick: Double = gap / Double(layers)
            let voidId: String = "V" + String(voidRows.size() + 1)
            var bags: Int = 0
            var volume: Double = 0
            var top: Double = 0
            for piece in pieces(low, high, s0, s1, acrossWidth && r.x1 >= loadEnd - EPS) {
                let own: Double? = lowest(low, high, piece[0], piece[1])
                var height: Double = jMax(own != nil ? own! : fallback!, floor + MIN_FACE_CM) - floor
                // freight that reaches over the void from a stack beside it: the bags end below it
                let x0: Double = acrossWidth ? piece[0] : r.x0
                let x1: Double = acrossWidth ? piece[1] : r.x1
                let y0: Double = acrossWidth ? r.y0 : piece[0]
                let y1: Double = acrossWidth ? r.y1 : piece[1]
                for u in placed {
                    let above: Bool = u.z > floor + TOUCH
                    let overX: Bool = jMin(u.x1(), x1) - jMax(u.x, x0) > TOUCH
                    let overY: Bool = jMin(u.y1(), y1) - jMax(u.y, y0) > TOUCH
                    if above && overX && overY {
                        height = jMin(height, u.z - floor)
                    }
                }
                if height < MIN_FACE_CM - EPS {
                    continue
                }
                let between = PyList()
                between.add(lowWall != nil ? lowWall! : name(low, piece[0], piece[1]))
                between.add(highWall != nil ? highWall! : name(high, piece[0], piece[1]))
                for k in 0..<layers {
                    let at: Double = (acrossWidth ? r.y0 : r.x0) + Double(k) * thick
                    let bl: Double = acrossWidth ? piece[1] - piece[0] : thick
                    let bw: Double = acrossWidth ? thick : piece[1] - piece[0]
                    let m3: Double = bl * bw * height / 1e6
                    let bagId: String = "A" + String(bagRows.size() + 1)
                    let bagX: Double = Py.round(acrossWidth ? piece[0] : at, 2)
                    let bagY: Double = Py.round(acrossWidth ? at : piece[0], 2)
                    let bagZ: Double = Py.round(floor, 2)
                    let bagLength: Double = Py.round(bl, 2)
                    let bagWidth: Double = Py.round(bw, 2)
                    let bagHeight: Double = Py.round(height, 2)
                    let bagGap: Double = Py.round(gap, 2)
                    let bagAcross: String = acrossWidth ? "width" : "length"
                    let bagBetween = PyList(between)
                    let bagVolume: Double = Py.round(m3, 4)
                    bagRows.add(Py.dict("id", bagId, "void", voidId, "of", layers,
                            "x", bagX, "y", bagY, "z", bagZ,
                            "length", bagLength, "width", bagWidth, "height", bagHeight,
                            "gap_cm", bagGap, "across", bagAcross, "between", bagBetween,
                            "volume_m3", bagVolume))
                    bags += 1
                    volume += m3
                    top = jMax(top, height)
                }
            }
            if bags == 0 {
                continue
            }
            total += volume
            let voidX: Double = Py.round(r.x0, 2)
            let voidY: Double = Py.round(r.y0, 2)
            let voidZ: Double = Py.round(floor, 2)
            let voidLength: Double = Py.round(lenX, 2)
            let voidWidth: Double = Py.round(lenY, 2)
            let voidHeight: Double = Py.round(top, 2)
            let voidGap: Double = Py.round(gap, 2)
            let voidAcross: String = acrossWidth ? "width" : "length"
            let voidVolume: Double = Py.round(volume, 4)
            voidRows.add(Py.dict("id", voidId, "x", voidX, "y", voidY, "z", voidZ,
                    "length", voidLength, "width", voidWidth, "height", voidHeight,
                    "gap_cm", voidGap, "across", voidAcross, "side_by_side", layers,
                    "bags", bags, "volume_m3", voidVolume))
        }
        let totalVolume: Double = Py.round(total, 4)
        return Py.dict("bags", bagRows, "count", bagRows.size(), "volume_m3", totalVolume, "voids", voidRows, "options", opts)
    }

    // ------------------------------------------------------------------ the empty floor

    /**
     * The empty floor between the front wall and `loadEnd`, between the side walls, as
     * rectangles that share no floor, front to back and left to right. The floor is laid out on
     * the lines where a footprint begins or ends; the largest empty rectangle whose smaller side
     * is at least `min` is taken out, and so on until there is none.
     */
    private static func voids(_ taken: JList<Box>, _ loadEnd: Double, _ width: Double, _ min: Double) -> JList<Rect> {
        let out = JList<Rect>()
        if loadEnd <= EPS || width <= EPS {
            return out
        }
        let xs: JList<Double> = lines(taken, loadEnd, true)
        let ys: JList<Double> = lines(taken, width, false)
        let nx: Int = xs.length - 1
        let ny: Int = ys.length - 1
        let full = JList<JList<Bool>>()
        for _ in 0..<nx {
            full.add(JList<Bool>(repeating: false, count: ny))
        }
        for b in taken {
            for i in 0..<nx {
                let cx: Double = (xs[i] + xs[i + 1]) / 2
                if cx <= b.x || cx >= b.x1() {
                    continue
                }
                let band: JList<Bool> = full[i]
                for j in 0..<ny {
                    let cy: Double = (ys[j] + ys[j + 1]) / 2
                    if cy > b.y && cy < b.y1() {
                        band[j] = true
                    }
                }
            }
        }
        let `open` = JList<Bool>(repeating: false, count: ny)
        while out.size() < MAX_VOIDS {
            var best: Double = 0
            var at: JList<Int>? = nil
            for i in 0..<nx {
                `open`.fill(true)
                for j in i..<nx {
                    var any = false
                    let band: JList<Bool> = full[j]
                    for k in 0..<ny {
                        `open`[k] = `open`[k] && !band[k]
                        any = any || `open`[k]
                    }
                    if !any {
                        break
                    }
                    let lenX: Double = xs[j + 1] - xs[i]
                    // the runs of bands that are empty all the way from line i to line j + 1
                    var k = 0
                    while k < ny {
                        if !`open`[k] {
                            k += 1
                            continue
                        }
                        var end = k
                        while end + 1 < ny && `open`[end + 1] {
                            end += 1
                        }
                        let lenY: Double = ys[end + 1] - ys[k]
                        // at the rear end of the load the bags can only go across the width, so the void must be long enough for that
                        let fits: Bool
                        if j == nx - 1 {
                            fits = lenY >= min - EPS && lenX >= MIN_FACE_CM - EPS
                        } else {
                            fits = jMin(lenX, lenY) >= min - EPS && jMax(lenX, lenY) >= MIN_FACE_CM - EPS
                        }
                        if fits && lenX * lenY > best + 1e-6 {
                            best = lenX * lenY
                            at = JList<Int>.of(i, j, k, end)
                        }
                        k = end
                        k += 1
                    }
                }
            }
            if at == nil {
                break
            }
            let found: JList<Int> = at!
            for i in found[0]...found[1] {
                let band: JList<Bool> = full[i]
                for k in found[2]...found[3] {
                    band[k] = true
                }
            }
            out.add(Rect(xs[found[0]], ys[found[2]], xs[found[1] + 1], ys[found[3] + 1]))
        }
        out.sort { (a: Rect, b: Rect) -> Int in
            let c = jCompare(a.x0, b.x0)
            return c != 0 ? c : jCompare(a.y0, b.y0)
        }
        return out
    }

    /** The lines of the floor plan along one axis, from 0 to `end`: where a footprint begins or ends. */
    private static func lines(_ taken: JList<Box>, _ end: Double, _ alongLength: Bool) -> JList<Double> {
        let seen = JTreeSet<Double> { (a: Double, b: Double) -> Int in jCompare(a, b) }
        seen.add(0.0)
        for b in taken {
            for v in [alongLength ? b.x : b.y, alongLength ? b.x1() : b.y1()] {
                if v > EPS && v < end - EPS {
                    seen.add(v)
                }
            }
        }
        // lines closer than a hair are one line
        let kept = JList<Double>()
        for v in seen {
            if kept.isEmpty() || v - kept.get(kept.size() - 1) > EPS {
                kept.add(v)
            }
        }
        kept.add(end)
        let out = JList<Double>(repeating: 0.0, count: kept.size())
        for i in 0..<out.length {
            out[i] = kept.get(i)
        }
        return out
    }

    // ------------------------------------------------------------------ what stands at a void

    /**
     * The columns standing directly at one side of a void (closer than the smallest gap, so that
     * no other void lies between) and sharing more than a touch of that side. `acrossWidth`
     * chooses the two sides that look across the trailer, `low` the one of them towards
     * the left wall (or, of the other two, towards the front wall).
     */
    private static func sides(_ columns: JList<Box>, _ r: Rect, _ acrossWidth: Bool, _ low: Bool, _ min: Double) -> JList<Side> {
        let out = JList<Side>()
        let s0: Double = acrossWidth ? r.x0 : r.y0
        let s1: Double = acrossWidth ? r.x1 : r.y1
        let edge: Double
        if acrossWidth {
            edge = low ? r.y0 : r.y1
        } else {
            edge = low ? r.x0 : r.x1
        }
        for c in columns {
            if c.h < MIN_FACE_CM - EPS {
                continue
            }
            let face: Double
            if acrossWidth {
                face = low ? c.y1() : c.y
            } else {
                face = low ? c.x1() : c.x
            }
            let away: Double = low ? edge - face : face - edge
            if away < -EPS || away >= min - EPS {
                continue
            }
            let from: Double = jMax(s0, acrossWidth ? c.x : c.y)
            let to: Double = jMin(s1, acrossWidth ? c.x1() : c.y1())
            if to - from > TOUCH {
                out.add(Side(c, from, to))
            }
        }
        out.sort { (a: Side, b: Side) -> Int in jCompare(a.from, b.from) }
        return out
    }

    /** The top of the lowest column at the two sides along `from`..`to`; nil when none stands there. */
    private static func lowest(_ low: JList<Side>, _ high: JList<Side>, _ from: Double, _ to: Double) -> Double? {
        var best: Double? = nil
        for side in JList<JList<Side>>.of(low, high) {
            for s in side {
                if jMin(to, s.to) - jMax(from, s.from) > TOUCH && (best == nil || s.box.z1() < best!) {
                    best = s.box.z1()
                }
            }
        }
        return best
    }

    /** The column that takes most of a side along `from`..`to`; "empty floor" when none stands there. */
    private static func name(_ side: JList<Side>, _ from: Double, _ to: Double) -> String {
        var best: String = "empty floor"
        var most: Double = TOUCH
        for s in side {
            let shared: Double = jMin(to, s.to) - jMax(from, s.from)
            if shared > most {
                most = shared
                best = s.box.label
            }
        }
        return best
    }

    /**
     * A void along its length, divided where a column at one of its pressing sides begins or
     * ends. A piece shorter than `MIN_FACE_CM` goes with the piece before it (the first
     * one with the piece after it). With `open`, the void ends at the rear end of the load:
     * a short end there that no column stands at is left without a bag, so that no bag sticks out
     * behind the freight it holds.
     */
    private static func pieces(_ low: JList<Side>, _ high: JList<Side>, _ s0: Double, _ to: Double, _ `open`: Bool) -> JList<JList<Double>> {
        let cuts = JTreeSet<Double> { (a: Double, b: Double) -> Int in jCompare(a, b) }
        for side in JList<JList<Side>>.of(low, high) {
            for s in side {
                cuts.add(s.from)
                cuts.add(s.to)
            }
        }
        var s1: Double = to
        if `open` && !cuts.isEmpty() {
            let last: Double = cuts.last()!
            if to - last < MIN_FACE_CM - EPS && last - s0 >= MIN_FACE_CM - EPS {
                s1 = last
            }
        }
        let marks = JList<Double>()
        marks.add(s0)
        for c in cuts {
            if c - marks.get(marks.size() - 1) >= MIN_FACE_CM - EPS && s1 - c >= MIN_FACE_CM - EPS {
                marks.add(c)
            }
        }
        marks.add(s1)
        let out = JList<JList<Double>>()
        var i = 0
        while i + 1 < marks.size() {
            out.add(JList<Double>.of(marks.get(i), marks.get(i + 1)))
            i += 1
        }
        return out
    }

    // ------------------------------------------------------------------ reading the record

    /** Every unit of the record that has a position, with the sizes it has in the trailer. */
    private static func placed(_ record: PyDict?) throws -> JList<Box> {
        let units = JList<Box>()
        if record != nil, let rows = jValue(record!.get("units")) as? AnyJList {
            for `each` in rows.anyItems() {
                if !(`each` is AnyJMap) {
                    continue
                }
                let u: PyDict = try Py.map(`each`)
                let x: Double? = number(u.get("x"))
                let y: Double? = number(u.get("y"))
                let z: Double? = number(u.get("z"))
                let l: Double? = number(u.get("l"))
                let w: Double? = number(u.get("w"))
                let h: Double? = number(u.get("h"))
                let missing: Bool = x == nil || y == nil || z == nil || l == nil || w == nil || h == nil
                if !Py.truthy(u.get("placed")) || missing {
                    continue
                }
                if l! <= 0 || w! <= 0 || h! <= 0 {
                    continue
                }
                let label: String = u.get("label") == nil ? "" : Py.str(u.get("label"))
                units.add(Box(label, x!, y!, z!, l!, w!, h!))
            }
        }
        return units
    }

    /**
     * The placed units of a record as columns: a unit that stands on another (its underside
     * above the floor, its middle over the footprint of a column that begins lower) joins
     * that column; every other unit starts one. A column of two is called by both, from the
     * bottom up ("PLT-001 + PLT-002"); a higher one by the unit at the bottom and how many stand
     * on it ("LOOSE-004 + 3 more").
     */
    private static func columns(_ placed: JList<Box>) -> JList<Box> {
        let units = JList<Box>(placed)
        // from the floor up, so that what carries is there before what it carries; equal heights keep the record's order
        units.sort { (a: Box, b: Box) -> Int in jCompare(a.z, b.z) }
        let columns = JList<Box>()
        let bottoms = JList<String>()
        let carried = JList<Int>()
        for u in units {
            var under: Int = -1
            if u.z > EPS {
                let cx: Double = u.x + u.l / 2
                let cy: Double = u.y + u.w / 2
                for i in 0..<columns.size() {
                    let c: Box = columns.get(i)
                    // units do not reach into each other, so whatever begins lower under the middle of this one carries it,
                    // directly or through what stands between them; several pieces may stand side by side on one
                    let over: Bool = cx > c.x && cx < c.x1() && cy > c.y && cy < c.y1()
                    if over && c.z < u.z - EPS && (under < 0 || c.z > columns.get(under).z) {
                        under = i
                    }
                }
            }
            if under < 0 {
                columns.add(u)
                bottoms.add(u.label)
                carried.add(0)
            } else {
                let c: Box = columns.get(under)
                let n: Int = carried.get(under) + 1
                carried.set(under, n)
                let label: String = bottoms.get(under) + " + " + (n == 1 ? u.label : String(n) + " more")
                columns.set(under, Box(label, c.x, c.y, c.z, c.l, c.w, jMax(c.z1(), u.z1()) - c.z))
            }
        }
        return columns
    }

    /**
     * The built-in structures and keep-clear areas of the truck that take floor, as boxes; one
     * without all its measurements is left out, and so is a raised floor, which freight stands on.
     */
    private static func structures(_ truck: PyDict?) throws -> JList<Box> {
        let out = JList<Box>()
        guard let doc = truck, let list = jValue(doc.get("structures")) as? AnyJList else {
            return out
        }
        for `each` in list.anyItems() {
            if !(`each` is AnyJMap) {
                continue
            }
            let s: PyDict = try Py.map(`each`)
            let x: Double? = number(s.get("x_cm"))
            let y: Double? = number(s.get("y_cm"))
            let z: Double? = number(s.get("z_cm"))
            let l: Double? = number(s.get("length_cm"))
            let w: Double? = number(s.get("width_cm"))
            let h: Double? = number(s.get("height_cm"))
            let missing: Bool = x == nil || y == nil || z == nil || l == nil || w == nil || h == nil
            if missing || z! >= TOUCH || Py.truthy(s.get("is_floor")) {
                continue
            }
            let label: String = Py.truthy(s.get("name")) ? Py.str(s.get("name")) : "structure"
            out.add(Box(label, x!, y!, z!, l!, w!, h!))
        }
        return out
    }

    private static func number(_ v: Any?) -> Double? {
        guard let x = jValue(v), Py.isNumber(x) else {
            return nil
        }
        let n: Double = Py.number(x)
        return !n.isNaN && !n.isInfinite ? n : nil
    }
}
