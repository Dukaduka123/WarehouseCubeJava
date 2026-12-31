import Foundation

/**
 * What the two 3D views of the pallet sections draw, worked out from the documents: one
 * pallet with its boxes, and the trailer with the pallets of a plan (every pallet as its deck
 * and the boxes on it, coloured by what the pallet is right now). No controls in here.
 */
public enum PalletScene {

    private static let ARRANGED_SOURCES: JSet<String> = JSet<String>.of("estimate", "arrangement", "forecast", "proposed")
    private static let LEGEND_ORDER: JList<String> = JList<String>.of("loaded", "ready", "consolidated", "in_packing", "forecast", "loose")

    /** One pallet as a small "truck" with one raised floor (the deck) and its boxes as placements. */
    public final class Pallet {
        public let placements: PyList
        public let truck: PyDict

        public init(_ placements: PyList, _ truck: PyDict) {
            self.placements = placements
            self.truck = truck
        }
    }

    /**
     * The pallets of a plan in the trailer: the unit of each step, the outline of each step (the
     * plan's own placement) and the parts that are drawn (decks, boxes, blocks, loose freight).
     */
    // PORT: Java keeps a placement without a step in `outline` under the key null; it is left out
    // here (nothing can ask for it: a picked part always has a step).
    public final class Trailer {
        public let byStep: JMap<Int, PyDict>
        public let outline: JMap<Int, PyDict>
        public let parts: PyList

        public init(_ byStep: JMap<Int, PyDict>, _ outline: JMap<Int, PyDict>, _ parts: PyList) {
            self.byStep = byStep
            self.outline = outline
            self.parts = parts
        }
    }

    /** A placement that carries nothing but its place: what the viewer needs to draw a box. */
    public static func blankPlacement(_ step: Int, _ line: Int, _ unit: Int, _ b: PyDict) -> PyDict {
        let p = PyDict()
        p.put("step", step)
        p.put("line", line)
        p.put("unit", unit)
        p.put("unit_id", String(line) + "#" + String(unit))
        for k in ["x", "y", "z", "l", "w", "h"] {
            p.put(k, b.get(k))
        }
        p.put("turn", "none")
        p.put("support", 1)
        p.put("on", PyList())
        p.put("access", "unchecked")
        p.put("reach", 0)
        p.put("load_above_kg", 0)
        p.put("flags", PyList())
        p.put("locked", false)
        p.put("instruction", "")
        p.put("instruction_parts", PyDict())
        p.put("notes", PyList())
        return p
    }

    /**
     * One pallet with its boxes. A box's step is its place in the build order (from 1), so
     * that the first boxes alone can be shown. Boxes of a line that is not in the project are
     * left out.
     */
    public static func pallet(_ boxes: PyList, _ space: PyDict, _ lines: PyList) throws -> Pallet {
        let index = JMap<String?, Int>()
        let allLines: JList<PyDict> = try Py.maps(lines)
        for i in 0..<allLines.size() {
            index.put(try Docs.str(allLines.get(i), "id"), i)
        }
        let seen = JMap<Int, Int>()
        let placements = PyList()
        let deck: PyDict? = try Docs.map(space, "deck")
        let deckHeight: Double = try Vals.num(deck, "height")
        var top: Double = deckHeight
        let allBoxes: JList<PyDict> = try Py.maps(boxes)
        for i in 0..<allBoxes.size() {
            let b: PyDict = allBoxes.get(i)
            let z: Double = try Vals.num(b, "z")
            let h: Double = try Vals.num(b, "h")
            top = jMax(top, z + h)
            let lineId: String? = try Docs.str(b, "line_id")
            guard let line = index.get(lineId) else {
                continue
            }
            let unit: Int = seen.getOrDefault(line, 0) + 1
            seen.put(line, unit)
            placements.add(blankPlacement(i + 1, line, unit, b))
        }
        let structure = PyDict()
        structure.put("name", "Pallet")
        structure.put("kind", "raised_floor")
        structure.put("x_cm", deck?.get("x"))
        structure.put("y_cm", deck?.get("y"))
        structure.put("z_cm", 0)
        structure.put("length_cm", deck?.get("length"))
        structure.put("width_cm", deck?.get("width"))
        structure.put("height_cm", deck?.get("height"))
        structure.put("bears_load", true)
        structure.put("max_load_kg", nil)
        structure.put("is_floor", true)

        let height: Double = jMax(top, deckHeight + 20)
        let truck = PyDict()
        truck.put("id", "pallet")
        truck.put("name", "Pallet")
        truck.put("preset", nil)
        truck.put("verified", true)
        truck.put("length_cm", space.get("length"))
        truck.put("width_cm", space.get("width"))
        truck.put("height_cm", height)
        truck.put("max_payload_kg", nil)
        truck.put("door_width_cm", nil)
        truck.put("door_height_cm", nil)
        truck.put("clearance_top_cm", 0)
        truck.put("clearance_rear_cm", 0)
        truck.put("front_support_cm", nil)
        truck.put("rear_support_cm", nil)
        truck.put("max_front_kg", nil)
        truck.put("max_rear_kg", nil)
        truck.put("axle_count", nil)
        truck.put("floor_limit_kg_m2", nil)
        truck.put("note", "")
        truck.put("structures", try Docs.listOf(structure))
        return Pallet(placements, truck)
    }

    /** The step of a placement or a unit as a whole number; null when it has none. */
    public static func step(_ doc: PyDict?) throws -> Int? {
        guard let s = try Docs.num(doc, "step") else {
            return nil
        }
        return jLong(s)
    }

    private static func box(_ x: Double, _ y: Double, _ z: Double, _ l: Double, _ w: Double, _ h: Double) -> PyDict {
        let b = PyDict()
        b.put("x", x)
        b.put("y", y)
        b.put("z", z)
        b.put("l", l)
        b.put("w", w)
        b.put("h", h)
        return b
    }

    /**
     * The trailer with the pallets of a plan. Loose freight has no pallet under it and is one
     * piece. A pallet is its deck and, on it, its boxes as arranged (recorded, estimated or
     * proposed) when that arrangement is what the outline was taken from and it lies inside
     * the outline; otherwise one block on the deck: the size is known, the arrangement is not.
     * A pallet turned a quarter has its boxes turned with it.
     */
    public static func trailer(_ record: PyDict, _ pallets: PyList, _ deckHeight: Double) throws -> Trailer {
        let plan: PyDict? = try Docs.map(record, "plan")
        let byStep = JMap<Int, PyDict>()
        for u in try Vals.rows(record, "units") {
            if let s = try step(u) {
                byStep.put(s, u)
            }
        }
        let recorded = JMap<String, PyDict>()
        for p in try Py.maps(pallets) {
            recorded.put(Vals.lower(try Docs.str(p, "label")), p)
        }
        let outline = JMap<Int, PyDict>()
        let parts = PyList()
        for p in try Vals.rows(plan, "placements") {
            var unit: PyDict? = nil
            if let s = try step(p) {
                outline.put(s, p)
                unit = byStep.get(s)
            }
            guard let u = unit, !Vals.truthy(u, "loose") else {
                parts.add(p)
                continue
            }
            let px: Double = try Vals.num(p, "x")
            let py: Double = try Vals.num(p, "y")
            let pz: Double = try Vals.num(p, "z")
            let pl: Double = try Vals.num(p, "l")
            let pw: Double = try Vals.num(p, "w")
            let ph: Double = try Vals.num(p, "h")
            let deck: Double = jMin(deckHeight, ph / 2)
            parts.add(try Docs.with(p, "h", deck, "flags", Docs.listOf("deck")))

            let own: PyDict? = recorded.get(Vals.lower(try Docs.str(u, "label")))
            var arranged: PyDict? = try Docs.map(u, "arrangement")
            if arranged == nil && !Vals.truthy(u, "consolidation") && own != nil {
                arranged = try Docs.map(own, "arrangement")
                if arranged == nil {
                    arranged = try Docs.map(own, "estimate")
                }
            }
            var boxes = JList<PyDict>()
            let source: String = try Vals.str(u, "dims_source")
            if ARRANGED_SOURCES.contains(source) && arranged != nil {
                boxes = try Vals.rows(arranged, "boxes")
            }
            let turned: Bool = Vals.truthy(u, "rotated")
            let along: Double = turned ? pw : pl
            let drawn = JList<PyDict>()
            var inside: Bool = !boxes.isEmpty()
            for b in boxes {
                let bx: Double = try Vals.num(b, "x")
                let by: Double = try Vals.num(b, "y")
                let bz: Double = try Vals.num(b, "z")
                let bl: Double = try Vals.num(b, "l")
                let bw: Double = try Vals.num(b, "w")
                let bh: Double = try Vals.num(b, "h")
                let x: Double = turned ? px + by : px + bx
                let y: Double = turned ? py + (along - bx - bl) : py + by
                let z: Double = pz + bz
                let l: Double = turned ? bw : bl
                let w: Double = turned ? bl : bw
                drawn.add(box(x, y, z, l, w, bh))
                let fromBelow: Bool = x >= px - 0.6 && y >= py - 0.6
                let lengthwise: Bool = x + l <= px + pl + 0.6
                let across: Bool = y + w <= py + pw + 0.6
                let up: Bool = z + bh <= pz + ph + 0.6
                if !(fromBelow && lengthwise && across && up) {
                    inside = false
                }
            }
            if inside {
                for b in drawn {
                    let part: PyDict = try Docs.merge(p, b)
                    part.put("flags", PyList())
                    parts.add(part)
                }
            } else {
                parts.add(try Docs.with(p, "z", pz + deck, "h", ph - deck, "flags", PyList()))
            }
        }
        return Trailer(byStep, outline, parts)
    }

    /**
     * The airbags of a plan (the `bags` of the backend's answer) as boxes for the viewer. They belong to no step of the
     * loading sequence and to no freight line: step 0, so that they are there whatever part of the sequence is shown, and line -1.
     */
    public static func airbagParts(_ bags: PyList) throws -> PyList {
        let parts = PyList()
        var i = 0
        for b in try Py.maps(bags) {
            i += 1
            let x: Double = try Vals.num(b, "x")
            let y: Double = try Vals.num(b, "y")
            let z: Double = try Vals.num(b, "z")
            let l: Double = try Vals.num(b, "length")
            let w: Double = try Vals.num(b, "width")
            let h: Double = try Vals.num(b, "height")
            let part: PyDict = blankPlacement(0, -1, i, box(x, y, z, l, w, h))
            part.put("flags", try Docs.listOf("airbag"))
            parts.add(part)
        }
        return parts
    }

    /** The number of every airbag as a text label on top of it, in its middle. */
    public static func airbagMarks(_ bags: PyList) throws -> JList<SceneData.SceneTag> {
        let marks = JList<SceneData.SceneTag>()
        for b in try Py.maps(bags) {
            // PORT: an airbag without an id reads "null" here, where Java's label would have no text
            let id: String = try Docs.str(b, "id", "null")
            let x: Double = try Vals.num(b, "x") + Vals.num(b, "length") / 2
            let y: Double = try Vals.num(b, "y") + Vals.num(b, "width") / 2
            let z: Double = try Vals.num(b, "z") + Vals.num(b, "height")
            marks.add(SceneData.SceneTag("airbag-" + id, x, y, z, id, false))
        }
        return marks
    }

    // PORT: helper. Java's `Docs.list(placement, "flags").contains(flag)`.
    private static func flagged(_ placement: PyDict, _ flag: String) throws -> Bool {
        for f in try Docs.list(placement, "flags") {
            if let s = jValue(f) as? String, s == flag {
                return true
            }
        }
        return false
    }

    /** Is this part an airbag. */
    public static func isAirbag(_ placement: PyDict) throws -> Bool {
        return try flagged(placement, "airbag")
    }

    private static func isDeck(_ placement: PyDict) throws -> Bool {
        return try flagged(placement, "deck")
    }

    /**
     * The colours of the pallets in the trailer and their legend. `kinds` (may be null)
     * gives, by label, the kind a pallet has at this moment where that differs from the plan's.
     * The legend names only what is in the plan; a deck and an unverified upper pallet have
     * entries of their own.
     */
    public static func paint(_ record: PyDict, _ kinds: JMap<String, String>?, _ scene: Trailer) throws -> ViewerPaint {
        return try paint(record, kinds, scene, false)
    }

    /** The same; with `airbags` the legend also names the airbags, which are drawn solid in a colour of their own. */
    public static func paint(_ record: PyDict, _ kinds: JMap<String, String>?, _ scene: Trailer, _ airbags: Bool) throws -> ViewerPaint {
        let byStep: JMap<Int, PyDict> = scene.byStep
        let now: JMap<String, String> = kinds?.copy() ?? JMap<String, String>()
        let present = JSet<String>()
        var unverified = false
        var decks = false
        for u in try Vals.rows(record, "units") {
            if !Vals.truthy(u, "placed") {
                continue
            }
            if let kind = try kindOf(u, now) {
                present.add(kind)
            }
            if Vals.has(u, "stack", "unverified") {
                unverified = true
            }
            if !Vals.truthy(u, "loose") {
                decks = true
            }
        }
        let legend = JList<ViewerPaint.Entry>()
        for k in LEGEND_ORDER {
            if present.contains(k) {
                let label: String = WhLabels.KIND_LABEL.get(k) ?? ""
                let color: String = WhLabels.KIND_COLOR.get(k) ?? ""
                let glass: Bool = WhLabels.KIND_GLASS.get(k) ?? false
                legend.add(ViewerPaint.Entry(label, color, glass))
            }
        }
        if unverified {
            legend.add(ViewerPaint.Entry("UNVERIFIED stack (upper pallet)", WhLabels.UNVERIFIED))
        }
        if decks {
            legend.add(ViewerPaint.Entry("Pallet (deck)", WhLabels.DECK_COLOR))
        }
        if airbags {
            legend.add(ViewerPaint.Entry(WhLabels.AIRBAG_LABEL, WhLabels.AIRBAG_COLOR))
        }

        let colorOf: (PyDict) throws -> String? = { (p: PyDict) throws -> String? in
            if try isAirbag(p) {
                return WhLabels.AIRBAG_COLOR
            }
            if try isDeck(p) {
                return WhLabels.DECK_COLOR
            }
            let u: PyDict? = try unitOf(byStep, p)
            if Vals.has(u, "stack", "unverified") && Vals.has(u, "tier", "upper") {
                return WhLabels.UNVERIFIED
            }
            return WhLabels.kindColor(try kindOf(u, now))
        }
        let glassOf: (PyDict) throws -> Bool = { (p: PyDict) throws -> Bool in
            if try isAirbag(p) {
                return false
            }
            let u: PyDict? = try unitOf(byStep, p)
            guard let kind = try kindOf(u, now) else {
                return false
            }
            return WhLabels.KIND_GLASS.get(kind) ?? false
        }
        return ViewerPaint("Pallet status", colorOf, glassOf, legend)
    }

    // PORT: helper. Java's `byStep.get(step(p))`, where the step may be null.
    private static func unitOf(_ byStep: JMap<Int, PyDict>, _ p: PyDict) throws -> PyDict? {
        guard let s = try step(p) else {
            return nil
        }
        return byStep.get(s)
    }

    private static func kindOf(_ unit: PyDict?, _ kinds: JMap<String, String>) throws -> String? {
        guard let u = unit else {
            return "ready"
        }
        guard let label = try Docs.str(u, "label") else {
            return try WhLabels.showKind(u, nil)
        }
        return try WhLabels.showKind(u, kinds.get(label))
    }

    /** The step of the unit with this label, or null. */
    public static func stepOf(_ record: PyDict, _ label: String?) throws -> Int? {
        guard let wanted = label, !wanted.isEmpty else {
            return nil
        }
        for u in try Vals.rows(record, "units") {
            if Vals.has(u, "label", wanted) {
                return try step(u)
            }
        }
        return nil
    }

    /**
     * Java: `PalletTrailer.apply`. What the trailer view draws: the parts of the plan, then those of the airbags.
     */
    public static func drawnParts(_ scene: Trailer, _ airbags: PyList) throws -> PyList {
        if airbags.isEmpty() {
            return scene.parts
        }
        let parts = PyList(scene.parts)
        parts.addAll(try airbagParts(airbags))
        return parts
    }

    /**
     * Java: `PalletTrailer.apply`. Without airbags the count is the plan's own; with them it also
     * covers their boxes, so that the whole picture counts as shown.
     */
    public static func shownUpTo(_ upTo: Double?, _ record: PyDict, _ airbags: PyList) throws -> Double {
        if let step = upTo {
            return step
        }
        let placements: Int = try Docs.list(Docs.map(record, "plan"), "placements").size()
        return Double(placements + airbags.size())
    }
}
