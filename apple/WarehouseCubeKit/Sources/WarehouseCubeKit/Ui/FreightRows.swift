import Foundation

/** Which records the freight table shows and in what order, and the words around the table. */
public enum FreightRows {

    /** A column the table is sorted by; `dir` is 1 for ascending and -1 for descending. */
    public final class Sort {
        public let key: String
        public let dir: Int

        public init(_ key: String, _ dir: Int) {
            self.key = key
            self.dir = dir
        }

        public func equals(_ other: Sort?) -> Bool {
            guard let o = other else {
                return false
            }
            return key == o.key && dir == o.dir
        }
    }

    /** What a click on a header does: ascending, then descending, then not sorted. */
    public static func toggle(_ sort: Sort?, _ key: String) -> Sort? {
        guard let s = sort, s.key == key else {
            return Sort(key, 1)
        }
        return s.dir == 1 ? Sort(key, -1) : nil
    }

    /**
     * The messages of the checks, by the record they are about, in the order given.
     * A message about no record is under null, as in Java: the keys are optional.
     */
    public static func byLine(_ problems: JList<PyDict>) -> JMap<String?, JList<PyDict>> {
        let out = JMap<String?, JList<PyDict>>()
        for p in problems {
            let id: String? = Docs.str(p, "line_id")
            out.computeIfAbsent(id, { _ in JList<PyDict>() }).add(p)
        }
        return out
    }

    public static func hasError(_ problems: JList<PyDict>?) -> Bool {
        if let list = problems {
            for p in list {
                if jEquals("error", p.get("severity")) {
                    return true
                }
            }
        }
        return false
    }

    /** The first message about a column: one for the column itself or for the field its name begins with ("weight" for "weight_kg"). */
    public static func fieldProblem(_ problems: JList<PyDict>?, _ key: String) -> PyDict? {
        if let list = problems {
            for p in list {
                let field: String = Docs.str(p, "field") ?? ""
                if !field.isEmpty && (field == key || key.jStartsWith(field + "_")) {
                    return p
                }
            }
        }
        return nil
    }

    /** Every message about a record, one to a line. */
    public static func messages(_ problems: JList<PyDict>?) -> String {
        guard let list = problems else {
            return ""
        }
        let sb = StringBuilder()
        for p in list {
            if sb.length() > 0 {
                sb.append("\n")
            }
            let message: String = Docs.str(p, "message", "")
            sb.append(message)
        }
        return sb.toString()
    }

    private static func truthy(_ v: Any?) -> Bool {
        guard let x = jValue(v) else {
            return false
        }
        if let b = x as? Bool {
            return b
        }
        if Py.isNumber(x) {
            let n: Double = Py.number(x)
            return n != 0 && !n.isNaN
        }
        if let s = x as? String {
            return !s.isEmpty
        }
        return true
    }

    private static let SEARCHED: JList<String> =
        JList<String>.of("sku", "name", "description", "destination", "order_number", "category")

    public static func matches(_ line: PyDict, _ q: String, _ filter: String, _ byLine: JMap<String?, JList<PyDict>>) -> Bool {
        if !q.isEmpty {
            var hit = false
            for key in SEARCHED {
                let t: Any? = jValue(line.get(key))
                let words: String = t == nil ? "" : jStr(t)
                if words.jToLowerCase().jContains(q) {
                    hit = true
                    break
                }
            }
            if !hit {
                return false
            }
        }
        switch filter {
        case "attention":
            let id: String? = Docs.str(line, "id")
            return byLine.containsKey(id)
        case "errors":
            let id: String? = Docs.str(line, "id")
            return hasError(byLine.get(id))
        case "no_weight":
            return jValue(line.get("weight_kg")) == nil
        case "not_stackable":
            return !truthy(line.get("stackable"))
        case "fragile":
            return truthy(line.get("fragile"))
        case "floor_only":
            return truthy(line.get("floor_only"))
        default:
            return true
        }
    }

    /** How two values of a column compare: unknown values last whichever way the column is sorted, numbers and flags by value, texts as a person reads them. */
    public static func compare(_ x: Any?, _ y: Any?, _ dir: Int, _ order: NaturalOrder) throws -> Int {
        let p: Any? = jValue(x)
        let q: Any? = jValue(y)
        if p == nil && q == nil {
            return 0
        }
        guard let a = p else {
            return 1
        }
        guard let b = q else {
            return -1
        }
        if let f = a as? Bool, let g = b as? Bool {
            return ((f ? 1 : 0) - (g ? 1 : 0)) * dir
        }
        if Py.isNumber(a) && Py.isNumber(b) {
            return sign(Py.number(a) - Py.number(b)) * dir
        }
        return order.compare(try FreightColumns.text(a), try FreightColumns.text(b)) * dir
    }

    private static func sign(_ d: Double) -> Int {
        return d < 0 ? -1 : d > 0 ? 1 : 0
    }

    /**
     * The records the table shows: those that match the search (SKU, name, description,
     * destination, order number and category, whatever the case) and the filter, sorted by the
     * chosen column. Records that compare the same keep the order of the freight list.
     */
    public static func rows(_ lines: JList<PyDict>, _ query: String, _ filter: String, _ sort: Sort?,
                            _ byLine: JMap<String?, JList<PyDict>>, _ locale: Locale) throws -> JList<PyDict> {
        let trimmed: String = Js.trim(query)
        let q: String = trimmed.jToLowerCase()
        let found = JList<PyDict>()
        for l in lines {
            if matches(l, q, filter, byLine) {
                found.add(l)
            }
        }
        if let s = sort {
            let order = NaturalOrder(locale)
            try found.sort({ (a: PyDict, b: PyDict) throws -> Int in
                try compare(a.get(s.key), b.get(s.key), s.dir, order)
            })
        }
        return found
    }

    /** "28 records · 774 units · 3,842 ft³ · known weight 43,549 lb · 2 records without weight" */
    public static func summary(_ lines: JList<PyDict>, _ lengthUnit: String, _ weightUnit: String) throws -> String {
        let t: Project.FreightTotals = Project.freightTotals(lines)
        let unknown: Bool = t.missingWeightRecords == t.records && t.records > 0
        let weight: String = try unknown ? "unknown" : Units.formatWeight(t.knownWeightKg, weightUnit)
        let records: String = Format.plural(Double(t.records), "record")
        let units: String = Format.plural(Double(t.units), "unit")
        let volume: String = Units.formatVolume(t.volumeM3, lengthUnit)
        var out: String = records + " · " + units + " · " + volume
        out += " · known weight " + weight
        if t.missingWeightRecords > 0 {
            let missing: String = Format.plural(Double(t.missingWeightRecords), "record")
            out += " · " + missing + " without weight"
        }
        return out
    }

    /** The words after the summary. */
    public static func unitsNote(_ lengthUnit: String, _ weightUnit: String) -> String {
        return " Sizes in " + lengthUnit + ", weights in " + weightUnit + ". " + Touch.CLICK + " a cell to change it."
    }

    /** "3 records need attention" / "1 record needs attention" */
    public static func attentionText(_ records: Int) -> String {
        let counted: String = Format.plural(Double(records), "record")
        return counted + " need" + (records == 1 ? "s" : "") + " attention"
    }

    /** "12 of 340 shown", or nothing when every record is shown. */
    public static func shownText(_ shown: Int, _ all: Int) -> String {
        if shown == all {
            return ""
        }
        let some: String = Format.count(Double(shown))
        let every: String = Format.count(Double(all))
        return some + " of " + every + " shown"
    }

    /** What the question before removing all freight says. */
    public static func clearQuestion(_ records: Int, _ hasPlans: Bool) -> String {
        let counted: String = Format.plural(Double(records), "record")
        return counted + " will be removed from this project." + (hasPlans ? " The plan will be outdated." : "")
    }

    /** The name of the remove button of a record, for screen readers. */
    public static func removeLabel(_ line: PyDict) -> String {
        let sku: String = Docs.str(line, "sku", "")
        let name: String = Docs.str(line, "name", "")
        return "Remove " + (!sku.isEmpty ? sku : !name.isEmpty ? name : "this record")
    }

    /** The name of a header's sort button, for screen readers. */
    public static func sortLabel(_ col: FreightColumns.Column, _ sort: Sort?) -> String {
        var state = ""
        if let s = sort, s.key == col.key {
            state = s.dir == 1 ? ", sorted ascending" : ", sorted descending"
        }
        return col.label + state + ". " + Touch.CLICK + " to sort"
    }

    /** The choices of the Type column (key, words): the backend's freight types, or the built-in ones when it names none. */
    public static func typeOptions(_ boot: PyDict?) throws -> JList<JList<String>> {
        let out = JList<JList<String>>()
        for t in try Docs.maps(boot, "freight_types") {
            // PORT: a type without a key or words gives empty texts here, null in Java
            let key: String = Docs.str(t, "key", "")
            let label: String = Docs.str(t, "label", "")
            out.add(JList<String>.of(key, label))
        }
        if out.isEmpty() {
            for e in Colors.TYPE_LABELS.entrySet() {
                out.add(JList<String>.of(e.key, e.value))
            }
        }
        return out
    }
}
