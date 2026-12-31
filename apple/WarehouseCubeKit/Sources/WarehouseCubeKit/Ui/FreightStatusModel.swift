import Foundation

/**
 * Freight: what was ordered, what is packed, what is still in packing. Statuses come from
 * quantities; a line is Packed when every box of it is.
 */
public enum FreightStatusModel {

    /** No more rows than this are shown at once; the buttons still act on every selected row. */
    public static let MAX_ROWS: Int = 400

    /** How many boxes of each record stand on pallets. Boxes of no record are under null, as in Java: the keys are optional. */
    public static func onPallets(_ pallets: JList<PyDict>) throws -> JMap<String?, Double> {
        let out = JMap<String?, Double>()
        for p in pallets {
            for c in try Docs.maps(p, "contents") {
                let id: String? = Docs.str(c, "line_id")
                let n: Double = Docs.num(c, "count", 0.0)
                out.put(id, (out.get(id) ?? 0.0) + n)
            }
        }
        return out
    }

    /** The labels of the pallets each record stands on, in the order of the pallets. */
    public static func palletsOf(_ pallets: JList<PyDict>) throws -> JMap<String?, JList<String>> {
        let out = JMap<String?, JList<String>>()
        for p in pallets {
            for c in try Docs.maps(p, "contents") {
                let id: String? = Docs.str(c, "line_id")
                let label: String = Docs.str(p, "label", "")
                out.computeIfAbsent(id, { _ in JList<String>() }).add(label)
            }
        }
        return out
    }

    public static func isPacked(_ line: PyDict) -> Bool {
        let packed: Double = Docs.num(line, "qty_packed", 0.0)
        let quantity: Double = Docs.num(line, "quantity", 0.0)
        return packed >= quantity
    }

    private static func has(_ text: Any?, _ q: String) -> Bool {
        let t: Any? = jValue(text)
        let words: String = t == nil ? "" : jStr(t)
        return words.jToLowerCase().jContains(q)
    }

    /** What is searched for: the text typed, without the blanks around it, in lower case. */
    public static func needle(_ query: String) -> String {
        let trimmed: String = Js.trim(query)
        return trimmed.jToLowerCase()
    }

    /** The order lines that match the status filter ("all", "in_packing", "packed") and the search. */
    public static func shownLines(_ lines: JList<PyDict>, _ filter: String, _ q: String) -> JList<PyDict> {
        let out = JList<PyDict>()
        for l in lines {
            let packed: Bool = isPacked(l)
            if filter == "packed" && !packed {
                continue
            }
            if filter == "in_packing" && packed {
                continue
            }
            if q.isEmpty || has(l.get("sku"), q) || has(l.get("name"), q) || has(l.get("order_number"), q)
                || has(l.get("destination"), q) || has(l.get("order_line"), q) {
                out.add(l)
            }
        }
        return out
    }

    /** The orders that match the status filter and the search (order number, destinations). */
    public static func shownOrders(_ wh: PyDict?, _ filter: String, _ q: String) throws -> JList<PyDict> {
        let out = JList<PyDict>()
        for o in try Docs.maps(wh, "orders") {
            if filter != "all" && !jEquals(filter, o.get("status")) {
                continue
            }
            var hit: Bool = q.isEmpty || has(o.get("order_number"), q)
            if !hit {
                for d in try Docs.list(o, "destinations") {
                    if has(d, q) {
                        hit = true
                        break
                    }
                }
            }
            if hit {
                out.add(o)
            }
        }
        return out
    }

    /** What rows are selected by: the record's id for order lines, the order number for orders. */
    public static func ids(_ byLines: Bool, _ shown: JList<PyDict>) -> JList<String> {
        let out = JList<String>()
        for m in shown {
            let id: String = Docs.str(m, byLines ? "id" : "order_number", "")
            out.add(id)
        }
        return out
    }

    /** The shown rows that are selected, in the order shown. */
    public static func chosen(_ ids: JList<String>, _ picked: JSet<String>) -> JList<String> {
        let out = JList<String>()
        for id in ids {
            if picked.contains(id) {
                out.add(id)
            }
        }
        return out
    }

    public static func allPicked(_ ids: JList<String>, _ picked: JSet<String>) -> Bool {
        return !ids.isEmpty() && picked.containsAll(JSet<String>(ids))
    }

    /** The action that marks the chosen rows Packed or In Packing. */
    public static func markAction(_ byLines: Bool, _ chosen: JList<String>, _ status: String) -> PyDict {
        if byLines {
            return Docs.of("type", "set_packed", "line_ids", Docs.objects(chosen), "status", status)
        }
        return Docs.of("type", "order_status", "orders", Docs.objects(chosen), "status", status)
    }

    /** A text as a number: blank is 0, hexadecimal, octal and binary notation are read, anything else is not a number. */
    public static func number(_ text: String) throws -> Double {
        // PORT: Java has the same rules twice (here and in `Vals.toNumber`); here the one reading is used
        return try Vals.toNumber(text)
    }

    /**
     * The quantity typed into a "packed" field, or null when the field goes back to what it
     * showed: nothing typed, not a whole number, or the quantity it had.
     */
    public static func packedEdit(_ text: String, _ qtyPacked: Double) throws -> Int? {
        let n: Double = try number(text)
        let trimmed: String = Js.trim(text)
        let whole: Bool = Js.isInteger(n)
        if trimmed.isEmpty || !whole || n == qtyPacked {
            return nil
        }
        return jLong(n)
    }

    public static func packedAction(_ lineId: String, _ qty: Int) -> PyDict {
        let ids = PyList()
        ids.add(lineId)
        return Docs.of("type", "set_packed", "line_ids", ids, "qty", qty)
    }

    /** The tooltip of a "packed" field of a record that has boxes on pallets; null otherwise. */
    public static func packedTip(_ onPallets: Double) -> String? {
        if !(onPallets > 0) {
            return nil
        }
        let n: String = Js.str(onPallets)
        return n + " on pallets: the packed quantity cannot be lower"
    }

    /** A text, or a dash when there is none. */
    public static func orDash(_ v: Any?) -> String {
        let x: Any? = jValue(v)
        let s: String = x == nil ? "" : jStr(x)
        return s.isEmpty ? "–" : s
    }

    public static func joined(_ values: PyList) -> String {
        let parts = JList<String>()
        for v in values {
            parts.add(jStr(jValue(v)))
        }
        return orDash(jJoin(", ", parts))
    }

    public static func joined(_ values: JList<String>) -> String {
        return orDash(jJoin(", ", values))
    }

    /** "3 selected", or the invitation to select. */
    public static func pickedText(_ picked: Int) -> String {
        if picked > 0 {
            let n: String = Format.count(Double(picked))
            return n + " selected"
        }
        return "Select rows to update them together"
    }

    /** The note under a table that is cut off. */
    public static func cutText(_ rows: Int) -> String {
        let counted: String = Format.plural(Double(rows), "row")
        return "Showing the first " + jStr(MAX_ROWS) + " of " + counted
            + ". Search or filter to narrow the list; the buttons act on every selected row."
    }

    /** The share of the boxes that is packed, or null when there are no boxes. */
    public static func packedShare(_ totals: PyDict?) -> Double? {
        guard let t = totals else {
            return nil
        }
        let boxes: Double = Docs.num(t, "boxes", 0.0)
        if !(boxes > 0) {
            return nil
        }
        let packed: Double = Docs.num(t, "packed", 0.0)
        return packed / boxes
    }
}
