import Foundation

/** Plain-language loading instructions for one step of a plan. */
public enum Instructions {

    public static let CM_PER_IN: Double = 2.54

    /** One decimal, without a trailing zero or point. */
    static func num(_ v: Double) -> String {
        let s = Py.fixed(v, 1)
        let u = Array(s.utf16)
        var end = u.count
        while end > 0 && u[end - 1] == 48 {                  // '0'
            end -= 1
        }
        while end > 0 && u[end - 1] == 46 {                  // '.'
            end -= 1
        }
        return s.jSubstring(0, end)
    }

    public static func fmtLength(_ cm: Double) -> String {
        return fmtLength(cm, "cm")
    }

    public static func fmtLength(_ cm: Double, _ unit: String) -> String {
        if unit == "in" {
            return num(cm / CM_PER_IN) + " in"
        }
        return Py.fixed(cm, 0) + " cm"
    }

    public static func fmtSize(_ cm: Double) -> String {
        return fmtSize(cm, "cm")
    }

    public static func fmtSize(_ cm: Double, _ unit: String) -> String {
        return unit == "in" ? num(cm / CM_PER_IN) : Py.general(cm)
    }

    public static func describe(_ p: Placement, _ truck: Truck) -> String {
        return describe(p, truck, nil, "cm")
    }

    public static func describe(_ p: Placement, _ truck: Truck, _ placements: JList<Placement>?) -> String {
        return describe(p, truck, placements, "cm")
    }

    /**
     * Instruction for one loading step.
     *
     * `describe(p, truck)` gives three lines: what to load, where, and how it is turned.
     * When the full plan is passed as `placements`, the text names what the item is stacked
     * on, and handling notes are added.
     */
    public static func describe(_ p: Placement, _ truck: Truck, _ placements: JList<Placement>?, _ unit: String) -> String {
        let it = p.item
        let `where`: String
        if p.z < Models.EPS {
            `where` = "on the floor"
        } else if placements != nil && !placements!.isEmpty() && p.on.length > 0 {
            let below = JList<String>()
            for k in 0..<Swift.min(2, p.on.length) {
                let q = placements!.get(p.on[k] - 1)
                below.add(q.item.name + " (#" + String(q.unit) + ")")
            }
            let more: String = p.on.length > 2 ? " and " + String(p.on.length - 2) + " more" : ""
            `where` = "on top of " + jJoin(" and ", below) + more + ", " + fmtLength(p.z, unit) + " up"
        } else {
            `where` = "stacked " + fmtLength(p.z, unit) + " up"
        }
        let side: String
        if p.y < Models.EPS {
            side = "against the left wall"
        } else if abs(p.y2() - truck.width) < Models.EPS {
            side = "against the right wall"
        } else {
            side = fmtLength(p.y, unit) + " from the left wall"
        }
        let front: String = p.x < Models.EPS ? "against the front wall" : fmtLength(p.x, unit) + " from the front wall"
        let turn: String = p.rotated() ? "Turn it so it is" : "It is"
        let sizeUnit: String = unit == "in" ? " (inches)" : ""
        let lines = JList<String>()
        lines.add("Load " + it.name + " (" + it.itemId + ", #" + String(p.unit) + ").")
        lines.add("Place it " + `where` + ", " + front + ", " + side + ".")
        var size: String = turn + " " + fmtSize(p.l, unit) + " long x "
        size += fmtSize(p.w, unit) + " wide x " + fmtSize(p.h, unit)
        size += " high" + sizeUnit + "."
        lines.add(size)
        if placements != nil {
            let notes = handlingNotes(p)
            if !notes.isEmpty() {
                lines.add(jJoin(" ", notes))
            }
        }
        return jJoin("\n", lines)
    }

    public static func handlingNotes(_ p: Placement) -> JList<String> {
        let it = p.item
        let notes = JList<String>()
        if it.fragile {
            notes.add("Fragile: handle with care.")
        }
        if it.topLoadLimit() <= 0 {
            notes.add("Nothing goes on top of it.")
        }
        if it.rotationMode() == "upright" {
            notes.add("Keep it upright.")
        } else if it.rotationMode() == "fixed" {
            notes.add("Do not turn it.")
        }
        if it.freightType == "irregular" {
            notes.add("Odd shape: the plan uses its outer box.")
        }
        if p.flags.contains("tip_risk") {
            notes.add("Tall stack: secure it so it cannot tip.")
        }
        if p.flags.contains("reach_exceeded") {
            notes.add("Out of normal reach by " + Py.fixed(p.reach, 0) + " cm: use a step or a second person.")
        }
        if p.access == "blocked" {
            notes.add("Earlier freight is in the way of this spot.")
        }
        return notes
    }
}
