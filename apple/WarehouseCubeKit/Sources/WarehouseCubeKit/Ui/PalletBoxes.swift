import Foundation

/**
 * Where the boxes come from that are put on a pallet: freight that is on no pallet, another pallet, or a
 * box that is not in the freight list yet. Only in the Swift app; the desktop offers the first of the three.
 * What is done are the actions of the program (`pallet_assign`, `pallet_transfer`), and `pallet_hand_add`
 * for a pallet that is already on the trailer.
 */
public enum PalletBoxes {
    /** Boxes of one freight line that can be put on a pallet. */
    public struct Source: Identifiable {
        public let id: String
        public let line: PyDict
        /** The pallet they stand on; null: on none. */
        public let from: String?
        public let count: Int

        /** "MUG-1 · Coffee mugs" */
        public var name: String {
            let sku: String = Docs.str(line, "sku", "")
            let words: String = Docs.str(line, "name", "")
            return sku.isEmpty ? (words.isEmpty ? "Box without a name" : words) : (words.isEmpty ? sku : sku + " · " + words)
        }

        /** "20 on no pallet", "12 on PLT-002", and the order where there is one. */
        public var place: String {
            let order: String = Docs.str(line, "order_number", "")
            return String(count) + (from == nil ? " on no pallet" : " on " + from!) + (order.isEmpty ? "" : " · order " + order)
        }
    }

    /** What can be put on this pallet: first the boxes on no pallet, then those on pallets that are not loaded. */
    public static func sources(_ project: PyDict, _ label: String) throws -> [Source] {
        var out: [Source] = []
        let lines: JList<PyDict> = try Docs.maps(project, "lines")
        let pallets: JList<PyDict> = try Docs.maps(project, "pallets")
        for f in try PalletsModel.freeLines(Docs.objects(lines), Docs.objects(pallets)) {
            out.append(Source(id: "\n" + Docs.str(f.line, "id", ""), line: f.line, from: nil, count: jLong(f.free)))
        }
        for p in pallets {
            let from: String = Docs.str(p, "label", "")
            if from == label || Vals.truthy(p, "loaded") {
                continue
            }
            for c in try Docs.maps(p, "contents") {
                let id: String = Docs.str(c, "line_id", "")
                let count: Int = Docs.integer(c, "count", 0)
                if count > 0, let line = Docs.byKey(lines, "id", id) {
                    out.append(Source(id: from + "\n" + id, line: line, from: from, count: count))
                }
            }
        }
        return out
    }

    /** The boxes of an order, by its number or a part of it: first those of exactly this order. */
    public static func ofOrder(_ sources: [Source], _ typed: String) -> [Source] {
        let wanted: String = Vals.lower(typed.jTrim())
        if wanted.isEmpty {
            return []
        }
        func order(_ s: Source) -> String {
            return Vals.lower(Docs.str(s.line, "order_number", "").jTrim())
        }
        return sources.filter { order($0) == wanted } + sources.filter { order($0) != wanted && order($0).contains(wanted) }
    }

    /** Where an order goes, when all its freight in the list says the same; otherwise null. */
    public static func destination(_ project: PyDict, _ order: String) throws -> String? {
        let wanted: String = Vals.lower(order.jTrim())
        if wanted.isEmpty {
            return nil
        }
        var found: String? = nil
        for l in try Docs.maps(project, "lines") where Vals.lower(Docs.str(l, "order_number", "").jTrim()) == wanted {
            let to: String = Docs.str(l, "destination", "")
            if let f = found, f != to {
                return nil
            }
            found = to
        }
        return found
    }

    /** Put boxes by hand on a pallet that is on the trailer. */
    public static func handAction(_ label: String, _ lineId: String, _ count: Int, _ from: String?) -> PyDict {
        return Docs.of("type", "pallet_hand_add", "label", label, "line_id", lineId, "count", count, "from", from)
    }

    /** Put so many of them on the pallet; null while the typed number is none. */
    public static func action(_ label: String, _ source: Source, _ typed: String, _ onTrailer: Bool) throws -> PyDict? {
        guard let n = try Vals.boxCount(typed) else {
            return nil
        }
        let id: String = Docs.str(source.line, "id", "")
        if onTrailer {
            return handAction(label, id, n, source.from)
        }
        return try source.from == nil ? PalletsModel.assignAction(label, id, n) : PalletsModel.moveAction(source.from!, label, id, n)
    }

    // ------------------------------------------------------------------ a box that is in no list yet

    /** What is typed for a new box, in the user's units. */
    public struct Typed {
        public var order = ""
        public var name = ""
        public var length = ""
        public var width = ""
        public var height = ""
        public var weight = ""
        public var count = "1"

        public init() {
        }
    }

    /** What is still missing or wrong, as a sentence; null when the box can be added. */
    public static func problem(_ t: Typed) throws -> String? {
        for (what, text) in [("length", t.length), ("width", t.width), ("height", t.height)] {
            guard let v = Units.parseNumber(text), v > 0, v.isFinite else {
                return "Enter the " + what + " of the box."
            }
        }
        if !t.weight.jTrim().isEmpty {
            guard let w = Units.parseNumber(t.weight), w >= 0, w.isFinite else {
                return "The weight is not a number. Leave it empty if it is not known."
            }
        }
        return try Vals.boxCount(t.count) == nil ? "Enter how many boxes, 1 or more." : nil
    }

    /** The freight line of a new box: as many as go on the pallet, for the destination the pallet has. Null while something is missing. */
    public static func line(_ t: Typed, _ destination: String, _ lengthUnit: String, _ weightUnit: String) throws -> PyDict? {
        guard try problem(t) == nil, let l = Units.parseNumber(t.length), let w = Units.parseNumber(t.width),
              let h = Units.parseNumber(t.height), let n = try Vals.boxCount(t.count) else {
            return nil
        }
        let kg: Double? = try Units.parseNumber(t.weight).map { try Units.toKg($0, weightUnit) }
        let known: Double? = kg == 0 ? nil : kg
        let name: String = t.name.jTrim()
        return try Project.newLine(Docs.of("sku", name.isEmpty ? "Box" : name, "length_cm", Units.toCm(l, lengthUnit),
                "width_cm", Units.toCm(w, lengthUnit), "height_cm", Units.toCm(h, lengthUnit), "weight_kg", known,
                "quantity", n, "destination", destination, "order_number", t.order.jTrim()))
    }
}

extension Store {
    /** Put a new freight line into the list and all its boxes on a pallet. Refused: the line is taken out again. */
    @discardableResult
    public func addNewBoxes(_ label: String, _ line: PyDict, _ onTrailer: Bool) -> Promise<Bool> {
        let id: String = Docs.str(line, "id", "")
        addLine(line)
        let n: Int = Docs.integer(line, "quantity", 1)
        let action: PyDict = onTrailer ? PalletBoxes.handAction(label, id, n, nil)
                : Docs.of("type", "pallet_assign", "label", label, "line_id", id, "count", n)
        return whAct(action, false).then { (done: Bool) throws -> Bool in
            if !done {
                self.removeLines(JSet<String>.of(id))
            }
            return done
        }
    }
}
