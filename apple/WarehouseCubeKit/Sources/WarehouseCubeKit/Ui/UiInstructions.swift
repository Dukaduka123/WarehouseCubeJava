import Foundation

/**
 * The text of one loading step in the units the user reads.
 *
 * The backend writes each step in centimetres (`instruction`) and in inches
 * (`instruction_in`). Those are shown as they are. For feet, metres and millimetres the
 * same sentences are built here from the plan's own coordinates.
 */
public enum UiInstructions {

    private static let EPS: Double = 1e-4

    private static func text(_ doc: PyDict?, _ key: String) -> String {
        return Docs.str(doc, key) ?? ""
    }

    private static func number(_ v: Any?) -> String {
        if let d = Docs.num(v) {
            return Js.str(d)
        }
        return jStr(v)
    }

    private static func lineAt(_ lines: JList<PyDict>, _ placement: PyDict) -> PyDict? {
        guard let i = Docs.num(placement, "line"), i >= 0, i < Double(lines.size()), Js.isInteger(i) else {
            return nil
        }
        return lines.get(jInt(i))
    }

    /** "on the floor, against the front wall, 12 in from the left wall" from the placement's coordinates. */
    public static func positionText(_ p: PyDict, _ lines: JList<PyDict>, _ truck: PyDict?,
                                    _ byStep: (Int) throws -> PyDict?, _ unit: String?) throws -> String {
        let x: Double = Docs.num(p, "x", 0)
        let y: Double = Docs.num(p, "y", 0)
        let z: Double = Docs.num(p, "z", 0)
        let on: PyList = try Docs.list(p, "on")
        var height: String
        if z < EPS {
            height = "on the floor"
        } else if !on.isEmpty() {
            let below = JList<String>()
            for step in on.subList(0, Swift.min(2, on.size())) {
                let q: PyDict? = try byStep(Py.i(step))
                if let found = q, let l = lineAt(lines, found) {
                    let name: String = text(l, "name")
                    below.add((name.isEmpty ? text(l, "sku") : name) + " #" + number(found.get("unit")))
                } else {
                    below.add("step " + number(step))
                }
            }
            let more: String = on.size() > 2 ? " and " + String(on.size() - 2) + " more" : ""
            height = "on top of " + jJoin(" and ", below) + more + ", "
            height += try Units.formatLength(z, unit) + " up"
        } else {
            height = try Units.formatLength(z, unit) + " above the floor"
        }
        let front: String = try x < EPS ? "against the front wall" : Units.formatLength(x, unit) + " from the front wall"
        var side: String
        if y < EPS {
            side = "against the left wall"
        } else if abs(y + Docs.num(p, "w", 0) - Docs.num(truck, "width_cm", Double.nan)) < EPS {
            side = "against the right wall"
        } else {
            side = try Units.formatLength(y, unit) + " from the left wall"
        }
        return height + ", " + front + ", " + side
    }

    public static func instructionText(_ p: PyDict, _ lines: JList<PyDict>, _ truck: PyDict?,
                                       _ byStep: (Int) throws -> PyDict?, _ unit: String?) throws -> String {
        if unit == "in" && !text(p, "instruction_in").isEmpty {
            return text(p, "instruction_in")
        }
        if unit == "cm" && !text(p, "instruction").isEmpty {
            return text(p, "instruction")
        }
        let decimals: Int = unit == "mm" ? 0 : 2
        var name: String = "the unit"
        var sku: String = ""
        if let line = lineAt(lines, p) {
            sku = text(line, "sku")
            let n: String = text(line, "name")
            name = !n.isEmpty ? n : !sku.isEmpty ? sku : "the unit"
        }
        let num: String = number(p.get("unit"))
        let tag: String = !sku.isEmpty && sku != name ? sku + ", #" + num : "#" + num
        let place: String = try positionText(p, lines, truck, byStep, unit)
        let long: String = try size(p, "l", unit, decimals)
        let wide: String = try size(p, "w", unit, decimals)
        let high: String = try size(p, "h", unit, decimals)
        var out: String = "Load " + name + " (" + tag + ").\n"
        out += "Place it " + place + ".\n"
        out += "It is " + long + " long x " + wide + " wide x " + high + " high (" + (unit ?? "") + ")."
        return out
    }

    private static func size(_ p: PyDict, _ key: String, _ unit: String?, _ decimals: Int) throws -> String {
        return Units.tidy(try Units.fromCm(Docs.num(p, key, Double.nan), unit), decimals)
    }
}
