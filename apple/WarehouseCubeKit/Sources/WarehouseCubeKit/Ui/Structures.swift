import Foundation

/**
 * Structures built into a trailer (wheel wells, a refrigeration unit, raised floors, areas
 * to keep clear): what each kind is, and the checks the form makes before the backend does.
 *
 * A structure while it is being entered is the same document with its size
 * (`length_cm, width_cm, height_cm`) empty (null) until somebody types it.
 */
public enum Structures {

    /** A kind of structure: whether it usually carries freight and whether it is a floor. */
    public final class Kind {
        public let key: String
        public let label: String
        public let bears: Bool
        public let floor: Bool
        public let note: String

        public init(_ key: String, _ label: String, _ bears: Bool, _ floor: Bool, _ note: String) {
            self.key = key
            self.label = label
            self.bears = bears
            self.floor = floor
            self.note = note
        }
    }

    public static let STRUCTURE_KINDS: JList<Kind> = JList<Kind>.of(
            Kind("wheel_well", "Wheel well", true, false, "A box over a wheel, at the floor along a side wall."),
            Kind("refrigeration_unit", "Refrigeration unit", false, false, "What reaches into the body from the front wall."),
            Kind("beam", "Support beam", false, false, "A beam or post inside the body."),
            Kind("shelf", "Shelf", true, false, "Freight goes on it and under it. Enter what it carries."),
            Kind("raised_floor", "Raised floor", true, true, "A step in the floor: the upper deck of a step deck, a platform."),
            Kind("obstruction", "Other obstruction", false, false, "Anything else that is fixed in the body."),
            Kind("keep_clear", "Area to keep clear", false, false, "No freight is placed here. It can be carried through."))

    public static let STRUCTURE_LABELS: JMap<String, String> = {
        let m = JMap<String, String>()
        for k in STRUCTURE_KINDS {
            m.put(k.key, k.label)
        }
        return m
    }()

    private static func kind(_ key: String) throws -> Kind {
        for k in STRUCTURE_KINDS {
            if k.key == key {
                return k
            }
        }
        throw IllegalArgumentException("Unknown kind of structure: " + key)
    }

    // PORT: a structure without a name and of an unknown kind is null in Java, which its messages
    // show as "null".
    public static func structureName(_ s: PyDict) -> String {
        let name: String = Js.trim(Docs.str(s, "name"))
        return name.isEmpty ? STRUCTURE_LABELS.getOrDefault(Docs.str(s, "kind", ""), "null") : name
    }

    /** A new structure of a kind: no size yet, standing in the front left corner on the floor. */
    public static func newStructure(_ kind: String) throws -> PyDict {
        let k: Kind = try Structures.kind(kind)
        return Docs.of(
                "name", "", "kind", kind, "x_cm", 0, "y_cm", 0, "z_cm", 0, "length_cm", nil, "width_cm", nil, "height_cm", nil,
                "bears_load", k.bears, "max_load_kg", nil, "is_floor", k.floor)
    }

    /** Changing the kind sets what that kind usually is; position, size and name stay. */
    public static func withKind(_ s: PyDict, _ kind: String) throws -> PyDict {
        let k: Kind = try Structures.kind(kind)
        let load: Any? = k.bears ? s.get("max_load_kg") : nil
        return Docs.with(s, "kind", kind, "bears_load", k.bears, "is_floor", k.floor, "max_load_kg", load)
    }

    private static let TOL: Double = 1e-6

    private static func given(_ v: Double?) -> Double? {
        guard let d = v, d != 0, !d.isNaN else {
            return nil
        }
        return d
    }

    /** The first thing wrong with the structures of a trailer, in words, or null. The same rules as the backend. */
    public static func structureProblems(_ list: JList<PyDict>?, _ L: Double?, _ W: Double?, _ H: Double?) -> String? {
        let all: JList<PyDict> = list ?? JList<PyDict>()
        for s in all {
            let name: String = structureName(s)
            guard let l = Docs.num(s, "length_cm"), let w = Docs.num(s, "width_cm"), let h = Docs.num(s, "height_cm"),
                  l > 0, w > 0, h > 0 else {
                return name + ": enter its length, width and height."
            }
            let x: Double = Docs.num(s, "x_cm", 0)
            let y: Double = Docs.num(s, "y_cm", 0)
            let z: Double = Docs.num(s, "z_cm", 0)
            if x < 0 || y < 0 || z < 0 {
                return name + ": its position cannot be negative."
            }
            if let tl = given(L), let tw = given(W), let th = given(H) {
                if x + l > tl + TOL || y + w > tw + TOL || z + h > th + TOL {
                    return name + " reaches outside the trailer."
                }
            }
        }
        for i in 0..<all.size() {
            for j in (i + 1)..<Swift.max(i + 1, all.size()) {
                let a: PyDict = all.get(i)
                let b: PyDict = all.get(j)
                if overlap(a, b, "x_cm", "length_cm") && overlap(a, b, "y_cm", "width_cm") && overlap(a, b, "z_cm", "height_cm") {
                    return structureName(a) + " and " + structureName(b) + " reach into each other."
                }
            }
        }
        return nil
    }

    /** Do two structures share more than a hair along one direction? */
    private static func overlap(_ a: PyDict, _ b: PyDict, _ at: String, _ size: String) -> Bool {
        let p: Double = Docs.num(a, at, 0)
        let q: Double = Docs.num(b, at, 0)
        return p < q + Docs.num(b, size, 0) - TOL && q < p + Docs.num(a, size, 0) - TOL
    }

    /** Volume the structures take, in cubic metres (they never overlap, so it is a plain sum). */
    public static func structureVolumeM3(_ list: JList<PyDict>?) -> Double {
        var sum: Double = 0
        for s in list ?? JList<PyDict>() {
            let l: Double = Docs.num(s, "length_cm", Double.nan)
            let w: Double = Docs.num(s, "width_cm", Double.nan)
            let h: Double = Docs.num(s, "height_cm", Double.nan)
            sum = sum + (l * w * h) / 1e6
        }
        return sum
    }
}
