import Foundation

/** The rules and the words of Loading Mode, apart from its controls. */
public enum LoadingModel {

    /** What the pallet records say: the loaded pallets, the label each code stands for, the pallets that are packed. */
    public final class State {
        public let loaded: JMap<String, PyDict>
        public let byCode: JMap<String, String>
        public let packed: JSet<String>

        public init(_ loaded: JMap<String, PyDict>, _ byCode: JMap<String, String>, _ packed: JSet<String>) {
            self.loaded = loaded
            self.byCode = byCode
            self.packed = packed
        }
    }

    public static func state(_ pallets: PyList, _ plan: PyDict?) throws -> State {
        let loaded = JMap<String, PyDict>()
        let byCode = JMap<String, String>()
        let packed = JSet<String>()
        for p in try Py.maps(pallets) {
            let label: String = try Vals.str(p, "label")
            let key: String = try Vals.key(label)
            if Vals.truthy(p, "loaded") {
                loaded.put(key, p)
            }
            byCode.put(key, label)
            if Vals.truthy(p, "barcode") {
                byCode.put(try Vals.key(Vals.str(p, "barcode")), label)
            }
            if Vals.has(p, "packing_status", "packed") && !Vals.truthy(p, "exception") {
                packed.add(key)
            }
        }
        // a pallet the plan shows as it will be after a consolidation is not that pallet yet
        for u in try Vals.rows(plan, "units") {
            if Vals.truthy(u, "consolidation") || Vals.truthy(u, "loose") {
                packed.remove(try Vals.key(Vals.str(u, "label")))
            }
        }
        return State(loaded, byCode, packed)
    }

    /** The label a scanned or typed code stands for; null when no pallet has it. */
    public static func labelOf(_ state: State, _ scanned: String?) throws -> String? {
        return state.byCode.get(try Vals.key(scanned))
    }

    /**
     * The loading of one approved plan as it stands: one entry per move. A stack built and
     * banded before loading goes in as one, so its upper pallet is not a step of its own.
     */
    public final class Sequence {
        private let record: PyDict
        private let stateNow: State
        private let placedUnits: JList<PyDict>
        private let moves: JList<PyDict>
        private let nextMove: PyDict?

        init(_ record: PyDict, _ state: State) throws {
            self.record = record
            self.stateNow = state
            let placed = JList<PyDict>()
            for u in try Vals.rows(record, "units") {
                if Vals.truthy(u, "placed") {
                    placed.add(u)
                }
            }
            try placed.sort { (a: PyDict, b: PyDict) throws -> Int in
                let x: Double = try Docs.num(a, "step", 0.0)
                let y: Double = try Docs.num(b, "step", 0.0)
                return jCompare(x, y)
            }
            let steps = JList<PyDict>()
            for u in placed {
                if !(Vals.truthy(u, "built") && Vals.has(u, "tier", "upper")) {
                    steps.add(u)
                }
            }
            var first: PyDict? = nil
            for u in steps {
                if !state.loaded.containsKey(try Vals.key(Vals.str(u, "label"))) {
                    first = u
                    break
                }
            }
            self.placedUnits = placed
            self.moves = steps
            self.nextMove = first
        }

        public func state() -> State {
            return stateNow
        }

        public func placed() -> PyList {
            return PyList(placedUnits.anyItems())
        }

        public func steps() -> PyList {
            return PyList(moves.anyItems())
        }

        public func total() -> Int {
            return moves.size()
        }

        /** The first move that is not confirmed; null when all are. */
        public func next() -> PyDict? {
            return nextMove
        }

        /** The pallet banded on top of this one, loaded with it in one move; null when it goes in alone. */
        public func topOf(_ unit: PyDict?) throws -> PyDict? {
            guard let u = unit else {
                return nil
            }
            if !Vals.truthy(u, "built") || !Vals.truthy(u, "under") {
                return nil
            }
            let under: String = try Vals.str(u, "under")
            for x in placedUnits {
                let label: String = try Vals.str(x, "label")
                if label == under && Vals.truthy(x, "built") {
                    return x
                }
            }
            return nil
        }

        public func numberOf(_ u: PyDict?) -> Int {
            for i in 0..<moves.size() {
                if moves.get(i) === u {
                    return i + 1
                }
            }
            return 0
        }

        public func isLoaded(_ u: PyDict?) throws -> Bool {
            return stateNow.loaded.containsKey(try Vals.key(Vals.str(u, "label")))
        }

        public func isPacked(_ u: PyDict?) throws -> Bool {
            return stateNow.packed.contains(try Vals.key(Vals.str(u, "label")))
        }

        /** The move looked at: null follows the loading. */
        public func viewed(_ at: Int?) -> PyDict? {
            guard let a = at, a > 0 else {
                return nil
            }
            let i: Int = Swift.min(a, total()) - 1
            return i >= 0 && i < moves.size() ? moves.get(i) : nil
        }

        /** The move the panel is about: the one looked at, else the next to load. */
        public func current(_ at: Int?) -> PyDict? {
            return viewed(at) ?? nextMove
        }

        /** The step the slider goes to for a picked pallet: an upper pallet of a banded stack leads to the stack's move; null for none. */
        public func pick(_ picked: String?) throws -> Int? {
            guard let label = picked else {
                return nil
            }
            var of: String = label
            for u in placedUnits {
                let own: String = try Vals.str(u, "label")
                if label == own && Vals.truthy(u, "built") && Vals.has(u, "tier", "upper") {
                    if let on = u.get("on") {
                        of = try Vals.text(on)
                    }
                    break
                }
            }
            for i in 0..<moves.size() {
                let own: String = try Vals.str(moves.get(i), "label")
                if of == own {
                    return i + 1
                }
            }
            return nil
        }

        /** How each unit is drawn while loading goes on. */
        public func kinds() throws -> JMap<String, String> {
            let out = JMap<String, String>()
            for u in try Vals.rows(record, "units") {
                let kind: String = try Vals.str(u, "kind")
                var now: String = kind
                if try isLoaded(u) {
                    now = "loaded"
                } else if kind == "loaded" {
                    now = "ready"
                } else if try kind == "ready" && !isPacked(u) {
                    now = "in_packing"
                }
                out.put(try Vals.str(u, "label"), now)
            }
            return out
        }

        /** How many moves are confirmed. */
        public func done() throws -> Int {
            var n = 0
            for u in moves {
                if try isLoaded(u) {
                    n += 1
                }
            }
            return n
        }

        /** The number of moves the trailer view shows: 0 is the empty truck. */
        public func shown(_ at: Int?) throws -> Int {
            let wanted: Int = try at ?? done()
            return Swift.max(0, Swift.min(wanted, total()))
        }

        /** The step of the plan up to which the trailer is drawn. */
        public func shownStep(_ at: Int?) throws -> Double {
            let n: Int = try shown(at)
            if n <= 0 {
                return 0.0
            }
            let u: PyDict = moves.get(n - 1)
            let own: Double = try Docs.num(u, "step", 0.0)
            var upper: Double = 0.0
            if let top = try topOf(u) {
                upper = try Docs.num(top, "step", 0.0)
            }
            return jMax(own, upper)
        }

        /** The moves that are real: not positions reserved for freight that is not ready. */
        public func realSteps() throws -> Int {
            var n = 0
            for u in moves {
                if try !Vals.truthy(u, "forecast") || isLoaded(u) {
                    n += 1
                }
            }
            return n
        }

        public func nextReady() throws -> Bool {
            guard let u = nextMove else {
                return false
            }
            return try !Vals.truthy(u, "forecast") && isPacked(u)
        }

        /** Is a move not loaded and not loadable yet. */
        public func waiting(_ u: PyDict?) throws -> Bool {
            if try isLoaded(u) {
                return false
            }
            return try Vals.truthy(u, "forecast") || !isPacked(u)
        }

        /** "loaded", "next", "waiting" or "todo". */
        public func stepState(_ u: PyDict) throws -> String {
            if try isLoaded(u) {
                return "loaded"
            }
            if u === nextMove {
                return "next"
            }
            return try waiting(u) ? "waiting" : "todo"
        }

        public func stepTitle(_ u: PyDict) throws -> String {
            let label: String = try Vals.str(u, "label")
            guard let top = try topOf(u) else {
                return label
            }
            return try label + " + " + Vals.str(top, "label")
        }

        public func stepLine(_ u: PyDict) throws -> String {
            let destination: String = try Vals.str(u, "destination")
            var place: String = "floor"
            if try topOf(u) != nil {
                place = "banded stack of two, one move"
            } else if Vals.truthy(u, "on") {
                place = try "on top of " + Vals.text(u.get("on"))
            }
            return place + " · " + (destination.isEmpty ? "no destination" : destination)
        }

        public func progressTail() throws -> String {
            let real: Int = try realSteps()
            let reserved: Int = moves.size() - real
            return " of " + String(real) + " moves confirmed loaded"
                    + (reserved > 0 ? " · " + String(reserved) + " positions reserved for freight that is not ready" : "")
        }

        public func shownText(_ at: Int?) throws -> String {
            let n: Int = try shown(at)
            return n == 0 ? "Empty truck" : "Step " + String(n) + " of " + String(total())
        }

        /** The small line above the label of the panel. */
        public func panelHead(_ current: PyDict) throws -> String {
            let what: String = try isLoaded(current) ? "Loaded" : (current === nextMove ? "Load now" : "Selected")
            return what + " · step " + String(numberOf(current)) + " of " + String(moves.size())
        }

        public func dimsLine(_ current: PyDict, _ lengthUnit: String) throws -> String {
            let riding: PyDict? = try topOf(current)
            var h: Double = try Docs.num(current, "h", 0.0)
            if let top = riding {
                h += try Docs.num(top, "h", 0.0)
            }
            let dims: String = try Units.formatDims(Docs.num(current, "l"), Docs.num(current, "w"), h, lengthUnit)
            return (Vals.truthy(current, "rotated") ? "Turn it a quarter: " : "Straight in: ")
                    + dims + " (length along the trailer × width × height"
                    + (riding != nil ? " of the stack" : "") + ")"
        }

        public func grossLine(_ current: PyDict, _ weightUnit: String) throws -> String {
            var gross: Double? = try Docs.num(current, "gross_kg")
            var boxes: Double = try Vals.num(current, "boxes")
            if let riding = try topOf(current) {
                let other: Double? = try Docs.num(riding, "gross_kg")
                if let a = gross, let b = other {
                    gross = a + b
                } else {
                    gross = nil
                }
                boxes += try Vals.num(riding, "boxes")
            }
            let destination: String = try Vals.str(current, "destination")
            let weight: String = try WhLabels.grossText(gross, weightUnit)
            let count: String = try Format.plural(boxes, "box", "boxes")
            return "Gross weight: " + weight + " · " + count + (destination.isEmpty ? "" : " · " + destination)
        }

        public func kindLine(_ current: PyDict) throws -> String? {
            if Vals.truthy(current, "loose") {
                let contents: JList<PyDict> = try Vals.rows(current, "contents")
                let first: PyDict? = contents.isEmpty() ? nil : contents.get(0)
                let sku: String = try Vals.str(first, "sku")
                let name: String = try Vals.str(first, "name")
                return "Loose freight, not on a pallet: " + sku + " " + name
            }
            if Vals.truthy(current, "consolidation") {
                return "After consolidation: this pallet is not built yet"
            }
            let kind: String? = try kinds().get(Vals.str(current, "label"))
            return WhLabels.kindLabel(try kind ?? Vals.str(current, "kind"))
        }

        public func confirmText() throws -> String {
            let top: PyDict? = try topOf(nextMove)
            var s: String = try Vals.str(nextMove, "label")
            if let t = top {
                s += try " + " + Vals.str(t, "label")
            }
            return s + " " + (top != nil ? "are" : "is") + " loaded as shown"
        }

        /** May another position be recorded for this move: it is not loaded, packed and no forecast. */
        public func mayGoElsewhere(_ current: PyDict?) throws -> Bool {
            guard let u = current else {
                return false
            }
            let loaded: Bool = try isLoaded(u)
            let packed: Bool = try isPacked(u)
            return !loaded && packed && !Vals.truthy(u, "forecast")
        }

        /** The loaded pallets that stand on the floor: another pallet can be recorded on top of them. */
        public func floorLoaded() throws -> JList<String> {
            let out = JList<String>()
            for p in stateNow.loaded.values() {
                if let loaded = try Docs.map(p, "loaded") {
                    let z: Double = try Docs.num(loaded, "z", 0.0)
                    if z < 0.01 {
                        out.add(try Vals.str(p, "label"))
                    }
                }
            }
            return out
        }
    }

    public static func sequence(_ record: PyDict, _ pallets: PyList) throws -> Sequence {
        return try Sequence(record, state(pallets, record))
    }

    /** The pallet that was loaded last; null when none is loaded. */
    public static func lastLoaded(_ pallets: PyList) throws -> PyDict? {
        var last: PyDict? = nil
        var seq: Double = 0.0
        for p in try Py.maps(pallets) {
            if !Vals.truthy(p, "loaded") {
                continue
            }
            let s: Double = try Docs.num(Docs.map(p, "loaded"), "seq", 0.0)
            if last == nil || s > seq {
                last = p
                seq = s
            }
        }
        return last
    }

    public static func warningTone(_ warning: String) -> Tone {
        return warning.hasPrefix("UNVERIFIED") ? Tone.DANGER : Tone.WARNING
    }

    /** What a scan leads to. */
    public enum ScanKind {
        /** No pallet has this code: the backend is asked and says why. */
        case UNKNOWN
        /** A pallet of the sequence that is not the next: it is shown, and the backend refuses it. */
        case OUT_OF_ORDER
        /** The pallet is confirmed. */
        case CONFIRM
    }

    public final class Scan: Equatable {
        public let kind: ScanKind
        public let label: String

        public init(_ kind: ScanKind, _ label: String) {
            self.kind = kind
            self.label = label
        }

        public static func == (_ a: Scan, _ b: Scan) -> Bool {
            return a.kind == b.kind && a.label == b.label
        }
    }

    public static func scan(_ seq: Sequence, _ typed: String) throws -> Scan {
        guard let label = try labelOf(seq.state(), typed) else {
            return Scan(ScanKind.UNKNOWN, typed)
        }
        var unit: PyDict? = nil
        for u in try Py.maps(seq.steps()) {
            let own: String = try Vals.str(u, "label")
            if label == own {
                unit = u
                break
            }
        }
        if let u = unit, let next = seq.next() {
            let own: String = try Vals.str(u, "label")
            let due: String = try Vals.str(next, "label")
            if own != due {
                return Scan(ScanKind.OUT_OF_ORDER, label)
            }
        }
        return Scan(ScanKind.CONFIRM, label)
    }

    /** The action that records a pallet at another place than planned. */
    public static func actualAction(_ label: String, _ x: Double?, _ y: Double?, _ rotated: Bool, _ on: String?) throws -> PyDict {
        let actual: PyDict = try Docs.of("x_cm", x, "y_cm", y, "rotated", rotated, "on", on)
        return try Docs.of("type", "confirm_load", "label", label, "actual", actual)
    }

    public static func reviewText(_ review: PyDict?) throws -> String {
        let reasons: JList<String> = try Vals.texts(review, "reasons")
        return jJoin(" ", reasons.subList(0, Swift.min(3, reasons.size())))
    }
}
